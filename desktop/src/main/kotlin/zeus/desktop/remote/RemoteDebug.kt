package zeus.desktop.remote

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import zeus.core.DeviceIdentity
import zeus.core.LocalDirSinkProvider
import zeus.core.NodeSettings
import zeus.core.ZeusNode
import zeus.core.remote.HostMsg
import zeus.core.remote.RemoteCredentials
import zeus.core.remote.RemoteHostConfig
import zeus.core.remote.RemoteHostServer
import zeus.core.remote.RemoteSecret
import zeus.core.remote.RemoteViewer
import zeus.core.remote.ViewerMsg
import java.io.File
import java.nio.file.Files

/**
 * Teste local do acesso remoto sem interface: o PC acessa a si mesmo numa porta separada,
 * mede quadros e bytes e grava a imagem recebida.
 *   java -cp ... zeus.desktop.remote.RemoteDebug <saida.png> [segundos] [larguraMax] [qualidade] [moverMouse]
 */
object RemoteDebug {
    /** Toca [wav] (16 kHz, mono, 16 bits) pelo Zeus, no ritmo do celular, e grava o microfone padrão do PC em [recorded]. */
    private fun micTest(v: RemoteViewer, wav: File, recorded: File) {
        fun mics() = AudioDevices.defaultMicrophones().map { id -> AudioDevices.microphones().firstOrNull { it.id == id }?.name }
        println("Microfones: ${AudioDevices.microphones().map { it.name }}")
        println("Padrão antes: ${mics()}")
        val pcm = javax.sound.sampled.AudioSystem.getAudioInputStream(wav).use { it.readAllBytes() }
        v.send(ViewerMsg.Mic(true))
        Thread.sleep(2_000)
        println("Padrão ligado: ${mics()}")
        val format = javax.sound.sampled.AudioFormat(16_000f, 16, 1, true, false)
        val mixer = javax.sound.sampled.AudioSystem.getMixerInfo().first { "CABLE Output" in it.name && javax.sound.sampled.AudioSystem.getMixer(it).targetLineInfo.any { l -> l.lineClass == javax.sound.sampled.TargetDataLine::class.java } }
        val line = javax.sound.sampled.AudioSystem.getTargetDataLine(format, mixer)
        line.open(format, 32_000)
        line.start()
        val heard = java.io.ByteArrayOutputStream()
        val total = pcm.size + 32_000
        val rec = kotlin.concurrent.thread { val b = ByteArray(640); while (heard.size() < total) heard.write(b, 0, line.read(b, 0, b.size)) }
        val t0 = System.nanoTime()
        for (i in 0 until pcm.size / 640) {
            v.send(ViewerMsg.Audio(pcm.copyOfRange(i * 640, (i + 1) * 640)))
            val wait = (i + 1) * 20L - (System.nanoTime() - t0) / 1_000_000
            if (wait > 0) Thread.sleep(wait)
        }
        rec.join()
        line.close()
        val bytes = heard.toByteArray()
        javax.sound.sampled.AudioSystem.write(javax.sound.sampled.AudioInputStream(bytes.inputStream(), format, bytes.size / 2L), javax.sound.sampled.AudioFileFormat.Type.WAVE, recorded)
        v.send(ViewerMsg.Mic(false))
        Thread.sleep(1_500)
        println("Padrão desligado: ${mics()}")
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val out = File(args.getOrElse(0) { "remote-debug.png" })
        val seconds = args.getOrNull(1)?.toIntOrNull() ?: 5
        val maxW = args.getOrNull(2)?.toIntOrNull() ?: 1920
        val quality = args.getOrNull(3)?.toIntOrNull() ?: 70
        val moveMouse = args.getOrNull(4) == "mouse"
        val creds = RemoteCredentials.create("teste-local-123", iterations = 20_000)
        val settings = object : NodeSettings {
            override val streams = 1
            override fun isTrusted(deviceId: String) = false
        }
        val node = ZeusNode(DeviceIdentity("debug-host", "Debug", "windows"), LocalDirSinkProvider { Files.createTempDirectory("zd") }, settings, tcpPort = 0, enableDiscovery = false)
        val server = RemoteHostServer(object : RemoteHostConfig {
            override val enabled = true
            override val credentials = creds
            override val hostId = "debug-host"
            override val hostName = "Debug"
        }) { ScreenHost(it) }
        node.remoteHandler = server::handle
        node.start()

        var surface: Surface? = null
        var frames = 0
        var rects = 0
        var bytes = 0L
        var lastCursor: HostMsg.Cursor? = null
        var viewer: RemoteViewer? = null
        val v = RemoteViewer(DeviceIdentity("debug-viewer", "Debug viewer", "windows"), "127.0.0.1", node.boundPort, RemoteSecret.Password("teste-local-123"), object : RemoteViewer.Listener {
            override fun onMessage(msg: HostMsg) {
                when (msg) {
                    is HostMsg.Frame -> {
                        val s = surface?.takeIf { it.width == msg.width && it.height == msg.height } ?: Surface.makeRasterN32Premul(msg.width, msg.height).also { surface = it }
                        for (r in msg.rects) {
                            val img = Image.makeFromEncoded(r.data)
                            s.canvas.drawImage(img, r.x.toFloat(), r.y.toFloat())
                            img.close()
                            bytes += r.data.size
                        }
                        frames++
                        rects += msg.rects.size
                        viewer?.ack(msg.seq)
                    }
                    is HostMsg.Info -> println("Info: $msg")
                    is HostMsg.Cursor -> lastCursor = msg
                    is HostMsg.Status -> println("Status: $msg")
                    is HostMsg.DirList -> {
                        println("Pasta '${msg.path}' (acima: ${msg.parent}): ${msg.entries.size} itens, erro=${msg.error}, primeiros=${msg.entries.take(5).map { (if (it.dir) "[d] " else "") + it.name }}")
                        if (msg.req == 1) msg.entries.firstOrNull()?.let { viewer?.send(ViewerMsg.ListDir(2, it.path)) }
                    }
                    is HostMsg.Clipboard -> println("Texto copiado recebido: ${msg.text.length} caracteres")
                    else -> println("Msg: $msg")
                }
            }
        })
        viewer = v
        v.config = ViewerMsg.Config(maxW, maxW * 9 / 16, quality, 30)
        val t0 = System.currentTimeMillis()
        v.start()
        while (v.state.value !is RemoteViewer.State.Connected) {
            if (v.state.value is RemoteViewer.State.Failed) { println("Falhou: ${v.state.value}"); return }
            Thread.sleep(20)
        }
        println("Conectado em ${System.currentTimeMillis() - t0} ms")
        if (args.getOrNull(4) == "mic") {
            micTest(v, File(args[5]), File(args[6]))
            v.close(); node.stop()
            println("Depois de sair: ${AudioDevices.defaultMicrophones().map { id -> AudioDevices.microphones().firstOrNull { it.id == id }?.name }}")
            System.exit(0)
        }
        if (args.getOrNull(4) == "clip") v.send(ViewerMsg.GetClipboard(copyFirst = false))
        if (args.getOrNull(4) == "files") {
            v.send(ViewerMsg.ListDir(1, ""))
            v.send(ViewerMsg.ListDir(3, "C:/Windows/System32"))
            v.send(ViewerMsg.ListDir(4, "Z:/nao-existe"))
        }
        val end = System.currentTimeMillis() + seconds * 1000L
        var step = 0
        while (System.currentTimeMillis() < end) {
            if (moveMouse) {
                step++
                v.send(ViewerMsg.MouseMove(200 + (step * 7) % 400, 300 + (step * 3) % 200))
            }
            Thread.sleep(50)
        }
        println("Quadros: $frames, retângulos: $rects, bytes: ${bytes / 1024} KB em $seconds s (${bytes * 8 / 1000 / seconds} kbit/s), rtt ${v.rtt.value} ms, cursor $lastCursor")
        surface?.makeImageSnapshot()?.encodeToData(EncodedImageFormat.PNG)?.bytes?.let { out.writeBytes(it) }
        v.close()
        node.stop()
        println("Imagem: ${out.absolutePath}")
    }
}

/** Abre a janela de acesso remoto apontando para um servidor local de teste (o PC vendo a si mesmo). */
object RemoteDebugUi {
    @JvmStatic
    fun main(args: Array<String>) {
        val creds = RemoteCredentials.create("teste-local-123", iterations = 20_000)
        val settings = zeus.desktop.DesktopSettings()
        val nodeSettings = object : NodeSettings {
            override val streams = 1
            override fun isTrusted(deviceId: String) = false
        }
        val node = ZeusNode(DeviceIdentity("debug-host", "Debug", "windows"), LocalDirSinkProvider { Files.createTempDirectory("zd") }, nodeSettings, tcpPort = 0, enableDiscovery = false)
        val server = RemoteHostServer(object : RemoteHostConfig {
            override val enabled = true
            override val credentials = creds
            override val hostId = "debug-host"
            override val hostName = "PC de teste"
        }) { ScreenHost(it) }
        node.remoteHandler = server::handle
        node.start()
        val req = ViewerRequest(1, "debug-host", "PC de teste", "127.0.0.1", node.boundPort, "teste-local-123")
        androidx.compose.ui.window.application {
            RemoteViewerWindow(req, DeviceIdentity("debug-viewer", "Debug viewer", "windows"), node, settings, onClose = ::exitApplication)
        }
    }
}
