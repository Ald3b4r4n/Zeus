package zeus.desktop.remote

import zeus.core.remote.AudioChunks
import zeus.core.remote.RemoteProtocol
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

/**
 * Microfone do celular no PC. O Windows só mostra um microfone aos programas se houver um driver, então
 * a voz é tocada na entrada do VB-CABLE e os programas a ouvem no "CABLE Output". Enquanto o
 * microfone do celular está ligado, o "CABLE Output" fica como microfone padrão; depois o anterior volta.
 */
object MicBridge {
    const val INSTALL_URL = "https://vb-audio.com/Cable/"
    private const val DRIVER = "VB-Audio Virtual Cable"

    /** A entrada do cabo pode se chamar "CABLE Input" ou "Alto-falantes", conforme o Windows; a de 16 canais não serve. */
    private fun isPlayback(name: String) = DRIVER in name && "16" !in name
    private fun isCapture(name: String) = DRIVER in name

    private val format = AudioFormat(RemoteProtocol.MIC_RATE.toFloat(), 16, 1, true, false)
    private val lock = Any()
    private var active: Session? = null

    /** Microfones padrão de antes, gravados em disco: se o Zeus cair no meio, são devolvidos ao abrir de novo. */
    private val saved: Path = Paths.get(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Zeus", "microfone-anterior.txt")

    val installed: Boolean get() = playbackMixer() != null

    private fun playbackMixer() = runCatching {
        val info = DataLine.Info(SourceDataLine::class.java, format)
        AudioSystem.getMixerInfo().firstOrNull { isPlayback(it.name) && AudioSystem.getMixer(it).isLineSupported(info) }
    }.getOrNull()

    /**
     * Liga o microfone para [owner], a conexão do aparelho [viewerId]. Se o mesmo aparelho reconectou antes de
     * o PC perceber a queda, a conexão nova assume.
     * Devolve null se deu certo, ou o motivo para mostrar a quem acessa.
     */
    fun start(owner: Any, viewerId: String): String? = synchronized(lock) {
        active?.let {
            if (it.viewerId != viewerId) return "Outro aparelho já está usando o microfone neste PC"
            it.owner = owner
            return null
        }
        val mixer = playbackMixer() ?: return "Falta o microfone virtual no PC. Instale o VB-CABLE (gratuito) em vb-audio.com/Cable e reinicie o PC."
        val line = runCatching {
            (AudioSystem.getMixer(mixer).getLine(DataLine.Info(SourceDataLine::class.java, format)) as SourceDataLine)
                .apply { open(format, RemoteProtocol.MIC_RATE * 2 / 4); start() } // 250 ms
        }.getOrElse { return "O PC não conseguiu abrir o microfone virtual (${it.message})" }
        active = Session(owner, viewerId, line)
        useVirtualMic()
        null
    }

    fun write(owner: Any, pcm: ByteArray) {
        val s = synchronized(lock) { active?.takeIf { it.owner === owner } } ?: return
        s.chunks.offer(pcm)
    }

    fun stop(owner: Any) = synchronized(lock) {
        val s = active?.takeIf { it.owner === owner } ?: return@synchronized
        active = null
        s.close()
        restoreMic()
    }

    /** Ao abrir o Zeus: devolve o microfone se a última vez terminou sem desligar. */
    fun recover() = synchronized(lock) { if (active == null) restoreMic() }

    private fun useVirtualMic() {
        val cable = AudioDevices.microphones().firstOrNull { isCapture(it.name) } ?: return
        val before = AudioDevices.defaultMicrophones()
        // Já era o padrão (escolha da pessoa): não há o que trocar nem devolver.
        if (before.all { it == cable.id }) return
        val kept = runCatching {
            Files.createDirectories(saved.parent)
            Files.write(saved, before.map { it.orEmpty() })
        }.isSuccess
        if (kept) repeat(AudioDevices.ROLES) { AudioDevices.setDefault(cable.id, it) }
    }

    private fun restoreMic() {
        val before = runCatching { Files.readAllLines(saved) }.getOrNull() ?: return
        val mics = AudioDevices.microphones()
        val cable = mics.firstOrNull { isCapture(it.name) }?.id
        val now = AudioDevices.defaultMicrophones()
        before.take(AudioDevices.ROLES).forEachIndexed { role, id ->
            // Se a pessoa escolheu outro microfone no meio do caminho, a escolha dela fica.
            if (now[role] == cable && mics.any { it.id == id }) AudioDevices.setDefault(id, role)
        }
        runCatching { Files.deleteIfExists(saved) }
    }

    private class Session(@Volatile var owner: Any, val viewerId: String, private val line: SourceDataLine) {
        val chunks = AudioChunks()
        @Volatile private var open = true
        private val player = thread(name = "zeus-mic", isDaemon = true) {
            try {
                while (open) {
                    val pcm = chunks.take(200) ?: continue
                    line.write(pcm, 0, pcm.size and 1.inv())
                }
            } catch (_: InterruptedException) {
            } finally {
                runCatching { line.stop(); line.close() }
            }
        }

        fun close() {
            open = false
            player.interrupt()
            player.join(1_000)
        }
    }
}
