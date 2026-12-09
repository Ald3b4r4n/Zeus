package zeus.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import zeus.core.NodeSettings
import zeus.core.Protocol
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Properties
import java.util.UUID

/** Preferências do app desktop, salvas em %APPDATA%\Zeus\settings.properties. */
class DesktopSettings : NodeSettings {
    private val dir: Path = Paths.get(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Zeus")
    private val file: Path = dir.resolve("settings.properties")
    /** Estado das transferências pausadas, para continuar depois de fechar ou atualizar o Zeus. */
    val resumeDir: Path get() = dir.resolve("resume")
    private val props = Properties()

    private val _version = MutableStateFlow(0)
    /** Muda a cada alteração, para a interface se redesenhar. */
    val version: StateFlow<Int> = _version.asStateFlow()

    init {
        runCatching { Files.newInputStream(file).use { props.load(it) } }
        if (props.getProperty("deviceId").isNullOrBlank()) {
            props.setProperty("deviceId", UUID.randomUUID().toString())
            save()
        }
    }

    val deviceId: String get() = props.getProperty("deviceId")

    var deviceName: String
        get() = props.getProperty("deviceName")?.takeIf { it.isNotBlank() } ?: defaultName()
        set(v) = set("deviceName", v.trim())

    var downloadDir: Path
        get() = props.getProperty("downloadDir")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
            ?: Paths.get(System.getProperty("user.home"), "Downloads", "Zeus")
        set(v) = set("downloadDir", v.toString())

    override var streams: Int
        get() = props.getProperty("streams")?.toIntOrNull()?.coerceIn(1, Protocol.MAX_STREAMS) ?: Protocol.DEFAULT_STREAMS
        set(v) = set("streams", v.coerceIn(1, Protocol.MAX_STREAMS).toString())

    var trusted: Map<String, String>
        get() = props.getProperty("trusted").orEmpty().split('\n').filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        set(v) = set("trusted", v.entries.joinToString("\n") { "${it.key}=${it.value.replace('\n', ' ')}" })

    var manualPeers: List<String>
        get() = props.getProperty("manualPeers").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = set("manualPeers", v.distinct().joinToString(","))

    var firewallBannerDismissed: Boolean
        get() = props.getProperty("firewallBannerDismissed") == "true"
        set(v) = set("firewallBannerDismissed", v.toString())

    var trayHintShown: Boolean
        get() = props.getProperty("trayHintShown") == "true"
        set(v) = set("trayHintShown", v.toString())

    override fun isTrusted(deviceId: String): Boolean = trusted.containsKey(deviceId)

    fun trust(deviceId: String, name: String) {
        trusted = trusted + (deviceId to name)
    }

    fun untrust(deviceId: String) {
        trusted = trusted - deviceId
    }

    private fun set(key: String, value: String) {
        props.setProperty(key, value)
        save()
    }

    @Synchronized
    private fun save() {
        runCatching {
            Files.createDirectories(dir)
            Files.newOutputStream(file).use { props.store(it, "Zeus") }
        }
        _version.value++
    }

    private fun defaultName(): String =
        System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() }
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
            ?: "Meu PC"
}
