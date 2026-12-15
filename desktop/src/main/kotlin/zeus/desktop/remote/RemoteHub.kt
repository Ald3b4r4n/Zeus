package zeus.desktop.remote

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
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
class RemoteHub(private val node: ZeusNode, private val settings: DesktopSettings, sinks: LocalDirSinkProvider, scope: CoroutineScope) {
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
    }) { ScreenHost(it, fileActions) }

    private val _tailscale = MutableStateFlow<TailscaleStatus?>(null)
    val tailscale: StateFlow<TailscaleStatus?> = _tailscale.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) { MicBridge.recover() }
        node.remoteHandler = server::handle
        settings.extraTrust = { server.isViewerActive(it) }
        // Envio de quem está acessando, com uma pasta escolhida no gerenciador de arquivos, vai para ela.
        sinks.dirFor = { id -> uploadDirs[id]?.takeIf { server.isViewerActive(id) } }
        scope.launch(Dispatchers.IO) {
            val fmt = SimpleDateFormat("dd/MM HH:mm")
            server.events.collect { e ->
                val time = fmt.format(Date(e.time))
                val line = when (e) {
                    is RemoteAccessEvent.Connected -> "$time · ${e.viewer.name} entrou (${e.viewer.address})"
                    is RemoteAccessEvent.Disconnected -> {
                        if (!server.isViewerActive(e.viewer.viewerId)) uploadDirs.remove(e.viewer.viewerId)
                        "$time · ${e.viewer.name} saiu" + (e.reason?.let { " ($it)" } ?: "")
                    }
                    is RemoteAccessEvent.Refused -> "$time · Recusado: ${e.name} (${e.address}) · ${e.reason}"
                }
                settings.logRemote(line)
            }
        }
        scope.launch(Dispatchers.IO) {
            while (true) {
                val st = Tailscale.status()
                _tailscale.value = st
                node.setExtraProbeTargets(st.peers.filter { it.online }.map { it.ip })
                delay(if (st.installed) 20_000 else 120_000)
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
}
