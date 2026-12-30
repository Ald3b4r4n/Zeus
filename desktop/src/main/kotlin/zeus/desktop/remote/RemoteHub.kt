package zeus.desktop.remote

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import zeus.core.LocalDirSinkProvider
import zeus.core.Peer
import zeus.core.Protocol
import zeus.core.ZeusNode
import zeus.core.collectLocalSources
import zeus.core.remote.RemoteViewerInfo
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import zeus.core.remote.RemoteAccessEvent
import zeus.core.remote.RemoteCredentials
import zeus.core.remote.RemoteHostConfig
import zeus.core.remote.RemoteHostServer
import zeus.desktop.DesktopSettings
import zeus.desktop.Json
import zeus.desktop.service.AgentLink
import zeus.desktop.service.AgentState
import zeus.desktop.service.LoginServiceSetup
import zeus.desktop.service.accessLine
import java.io.File
import java.util.concurrent.TimeUnit

data class TailscalePeer(val name: String, val ip: String, val os: String, val online: Boolean)

data class TailscaleStatus(
    val installed: Boolean,
    val running: Boolean = false,
    val selfIp: String? = null,
    val selfName: String? = null,
    val peers: List<TailscalePeer> = emptyList(),
)

/** Lê o estado do Tailscale pela linha de comando dele (`tailscale status --json`). */
object Tailscale {
    fun exe(): String? {
        val candidates = listOfNotNull(
            System.getenv("ProgramFiles")?.let { "$it\\Tailscale\\tailscale.exe" },
            "C:\\Program Files\\Tailscale\\tailscale.exe",
        )
        candidates.firstOrNull { File(it).isFile }?.let { return it }
        return System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
            .map { File(it, "tailscale.exe") }.firstOrNull { it.isFile }?.path
    }

    fun status(): TailscaleStatus {
        val exe = exe() ?: return TailscaleStatus(installed = false)
        return runCatching {
            val p = ProcessBuilder(exe, "status", "--json").redirectErrorStream(false).start()
            val text = p.inputStream.bufferedReader(Charsets.UTF_8).readText()
            p.waitFor(5, TimeUnit.SECONDS)
            @Suppress("UNCHECKED_CAST")
            val root = Json.parse(text) as Map<String, Any?>
            val running = root["BackendState"] == "Running"
            @Suppress("UNCHECKED_CAST")
            val self = root["Self"] as? Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val peers = (root["Peer"] as? Map<String, Any?>).orEmpty().values.mapNotNull { v ->
                val m = v as? Map<String, Any?> ?: return@mapNotNull null
                val ip = (m["TailscaleIPs"] as? List<*>)?.filterIsInstance<String>()?.firstOrNull { '.' in it } ?: return@mapNotNull null
                TailscalePeer(
                    name = (m["HostName"] as? String)?.takeIf { it.isNotBlank() } ?: ip,
                    ip = ip,
                    os = m["OS"] as? String ?: "",
                    online = m["Online"] == true,
                )
            }
            TailscaleStatus(
                installed = true,
                running = running,
                selfIp = (self?.get("TailscaleIPs") as? List<*>)?.filterIsInstance<String>()?.firstOrNull { '.' in it },
                selfName = (self?.get("DNSName") as? String)?.substringBefore('.')?.takeIf { it.isNotBlank() } ?: self?.get("HostName") as? String,
                peers = peers.sortedBy { it.name.lowercase() },
            )
        }.getOrElse { TailscaleStatus(installed = true) }
    }

    /** O Tailscale fica conectado sem ninguém na conta do Windows ("Run unattended"). Null = não deu para saber. */
    fun unattended(): Boolean? = runCatching {
        @Suppress("UNCHECKED_CAST")
        (Json.parse(command("debug", "prefs") ?: return null) as Map<String, Any?>)["ForceDaemon"] as? Boolean
    }.getOrNull()

    fun setUnattended(on: Boolean): Boolean = command("set", "--unattended=$on") != null

    /** Saída do comando. Null = falhou. */
    private fun command(vararg args: String): String? = runCatching {
        val p = ProcessBuilder(exe() ?: return null, *args).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader(Charsets.UTF_8).readText()
        text.takeIf { p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 }
    }.getOrNull()
}

/** "Iniciar com o Windows": valor em HKCU\...\Run que abre o Zeus minimizado na bandeja. */
object Startup {
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "Zeus"

    /** Caminho do Zeus.exe instalado (null rodando pelo Gradle). */
    fun exe(): String? {
        val cmd = ProcessHandle.current().info().command().orElse(null) ?: return null
        return cmd.takeIf { File(it).name.equals("Zeus.exe", ignoreCase = true) }
    }

    val available: Boolean get() = exe() != null

    fun isEnabled(): Boolean = runCatching { Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, NAME) }.getOrDefault(false)

    fun set(on: Boolean): Boolean = runCatching {
        if (on) {
            val exe = exe() ?: return false
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, NAME, "\"$exe\" --tray")
        } else if (isEnabled()) {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, NAME)
        }
        true
    }.getOrDefault(false)
}

/**
 * Acesso remoto no app desktop: o servidor que atende quem acessa este PC, o registro de acessos
 * e o Tailscale (aparelhos fora da rede local aparecem na lista como se estivessem no Wi-Fi).
 */
class RemoteHub(private val node: ZeusNode, private val settings: DesktopSettings, sinks: LocalDirSinkProvider, scope: CoroutineScope, val link: AgentLink) {
    /** Pasta escolhida no gerenciador de arquivos por quem está acessando (envios dele vão para lá). */
    private val uploadDirs = ConcurrentHashMap<String, Path>()

    private val fileActions = object : RemoteFileActions {
        override fun fetch(viewer: RemoteViewerInfo, paths: List<String>): String {
            val items = paths.map(::File).filter { it.exists() }
            if (items.isEmpty()) return "Nada para enviar"
            val sources = runCatching { collectLocalSources(items) }.getOrElse { return "Erro ao ler os arquivos: ${it.message}" }
            if (sources.isEmpty()) return "As pastas escolhidas estão vazias"
            node.send(Peer(viewer.viewerId, viewer.name, viewer.platform, viewer.address, Protocol.TCP_PORT), sources)
            val what = if (items.size == 1) "\"${items[0].name}\"" else "${items.size} itens"
            return "Enviando $what para ${viewer.name}…"
        }

        override fun uploadTo(viewer: RemoteViewerInfo, path: String?) {
            val dir = path?.let { runCatching { Paths.get(it) }.getOrNull() }?.takeIf { java.nio.file.Files.isDirectory(it) }
            if (dir == null) uploadDirs.remove(viewer.viewerId) else uploadDirs[viewer.viewerId] = dir
        }
    }

    val server = RemoteHostServer(object : RemoteHostConfig {
        override val enabled get() = settings.remoteEnabled
        override val credentials get() = settings.remoteCredentials
        override val hostId get() = settings.deviceId
        override val hostName get() = settings.deviceName
    }) { ScreenHost(it, fileActions, handOver = { handOver(it.viewer) }) }

    /**
     * Quem passou deste app para o serviço numa tela protegida do Windows. Para o usuário é o mesmo
     * acesso: a saída só vale se o aparelho não voltar até [until].
     */
    private class Away(@Volatile var until: Long, @Volatile var left: RemoteAccessEvent.Disconnected? = null)
    private val away = ConcurrentHashMap<String, Away>()

    private val _events = MutableSharedFlow<RemoteAccessEvent>(extraBufferCapacity = 64)
    /** Entradas e saídas de quem acessa, sem as passagens entre o app e o serviço. */
    val events: SharedFlow<RemoteAccessEvent> = _events.asSharedFlow()

    private val _tailscale = MutableStateFlow<TailscaleStatus?>(null)
    val tailscale: StateFlow<TailscaleStatus?> = _tailscale.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) { MicBridge.recover() }
        node.remoteHandler = { ch, address -> if (!(canRelay() && link.relay(ch, address))) server.handle(ch, address) }
        settings.extraTrust = { server.isViewerActive(it) || away.containsKey(it) }
        // Envio de quem está acessando, com uma pasta escolhida no gerenciador de arquivos, vai para ela.
        sinks.dirFor = { id -> uploadDirs[id]?.takeIf { server.isViewerActive(id) || away.containsKey(id) } }
        scope.launch(Dispatchers.IO) {
            server.events.collect { e ->
                when (e) {
                    is RemoteAccessEvent.Connected -> if (away.remove(e.viewer.viewerId) != null) return@collect
                    is RemoteAccessEvent.Disconnected -> away[e.viewer.viewerId]?.let { it.left = e; return@collect }
                    is RemoteAccessEvent.Refused -> Unit
                }
                publish(e)
            }
        }
        scope.launch(Dispatchers.IO) { followSecureDesktop() }
        scope.launch(Dispatchers.IO) {
            while (true) {
                val st = Tailscale.status()
                _tailscale.value = st
                node.setExtraProbeTargets(st.peers.filter { it.online }.map { it.ip })
                delay(if (st.installed) 20_000 else 120_000)
            }
        }
    }

    /** O serviço está pronto e o Windows está com uma tela que este app não alcança. */
    private fun canRelay(): Boolean = link.state == AgentState.READY && !server.ending && !Win.inputDesktopAvailable()

    private fun handOver(viewer: RemoteViewerInfo): Boolean {
        if (!canRelay()) return false
        away[viewer.viewerId] = Away(System.currentTimeMillis() + AWAY_MS)
        return true
    }

    private fun publish(e: RemoteAccessEvent) {
        if (e is RemoteAccessEvent.Disconnected && !server.isViewerActive(e.viewer.viewerId)) uploadDirs.remove(e.viewer.viewerId)
        settings.logRemote(accessLine(e))
        _events.tryEmit(e)
    }

    /** Traz de volta quem está no serviço quando a tela do usuário reaparece e dá baixa em quem não voltou. */
    private suspend fun followSecureDesktop() {
        var visible = 0
        while (true) {
            delay(500)
            val now = System.currentTimeMillis()
            if (link.relaying) {
                away.values.forEach { it.until = now + AWAY_MS }
                visible = if (Win.inputDesktopAvailable()) visible + 1 else 0
                if (visible >= 2) link.closeRelays() // duas vezes: ao desbloquear, a tela pisca entre uma e outra
            } else {
                visible = 0
            }
            away.entries.filter { it.value.until < now }.forEach { (id, a) ->
                if (away.remove(id, a)) a.left?.let(::publish)
            }
        }
    }

    fun refreshTailscale() {
        Thread { _tailscale.value = Tailscale.status() }.apply { isDaemon = true }.start()
    }

    fun setPassword(password: String) {
        settings.remoteCredentials = RemoteCredentials.create(password)
        server.unlock()
    }

    /** Instala (ou atualiza) e remove o serviço do "Acesso antes do login". Demora. Null = deu certo. */
    fun setLoginAccess(on: Boolean): String? {
        LoginServiceSetup.request(on, settings.file)?.let { return it }
        if (on) {
            Startup.set(true) // depois do login, quem atende é o app
            if (Tailscale.unattended() == false && Tailscale.setUnattended(true)) settings.tailscaleUnattended = true
        } else if (settings.tailscaleUnattended && Tailscale.setUnattended(false)) {
            settings.tailscaleUnattended = false
        }
        return null
    }

    private companion object {
        /** Tempo para o aparelho reconectar do outro lado. */
        const val AWAY_MS = 15_000L
    }
}
