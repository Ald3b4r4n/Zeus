package zeus.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import zeus.core.DeviceIdentity
import zeus.core.NodeSettings
import zeus.core.Platforms
import zeus.core.Protocol
import zeus.core.ZeusNode
import java.util.UUID

class ZeusApplication : Application() {
    lateinit var settings: AndroidSettings
        private set
    lateinit var node: ZeusNode
        private set

    override fun onCreate() {
        super.onCreate()
        settings = AndroidSettings(this)
        node = ZeusNode(
            identity = DeviceIdentity(settings.deviceId, settings.deviceName, Platforms.ANDROID),
            sinks = MediaStoreSinkProvider(this),
            settings = settings,
        )
        SendPreparer.clearCache(this)
        createChannels()
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_STATUS, "Zeus em execução", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Mostra que o Zeus está pronto para receber e o progresso das transferências"
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_OFFERS, "Pedidos de envio", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Quando outro aparelho quer enviar arquivos"
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Transferências concluídas", NotificationManager.IMPORTANCE_DEFAULT))
    }

    companion object {
        const val CHANNEL_STATUS = "status"
        const val CHANNEL_OFFERS = "offers"
        const val CHANNEL_DONE = "done"
    }
}

val Context.zeus: ZeusApplication get() = applicationContext as ZeusApplication

class AndroidSettings(context: Context) : NodeSettings {
    private val prefs = context.getSharedPreferences("zeus", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    init {
        if (prefs.getString("deviceId", null).isNullOrBlank()) {
            prefs.edit().putString("deviceId", UUID.randomUUID().toString()).apply()
        }
    }

    val deviceId: String get() = prefs.getString("deviceId", null)!!

    var deviceName: String
        get() = prefs.getString("deviceName", null)?.takeIf { it.isNotBlank() } ?: defaultName()
        set(v) = edit { putString("deviceName", v.trim()) }

    override var streams: Int
        get() = prefs.getInt("streams", Protocol.DEFAULT_STREAMS).coerceIn(1, Protocol.MAX_STREAMS)
        set(v) = edit { putInt("streams", v.coerceIn(1, Protocol.MAX_STREAMS)) }

    var trusted: Map<String, String>
        get() = prefs.getStringSet("trusted", emptySet()).orEmpty().filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        set(v) = edit { putStringSet("trusted", v.map { "${it.key}=${it.value}" }.toSet()) }

    var manualPeers: Set<String>
        get() = prefs.getStringSet("manualPeers", emptySet()).orEmpty()
        set(v) = edit { putStringSet("manualPeers", v) }

    override fun isTrusted(deviceId: String): Boolean = trusted.containsKey(deviceId)
    fun trust(id: String, name: String) { trusted = trusted + (id to name) }
    fun untrust(id: String) { trusted = trusted - id }

    private fun edit(block: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _version.value++
    }

    private fun defaultName(): String {
        val global = runCatching { Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        return global?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    }
}
