package zeus.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zeus.android.update.ReleaseInfo
import zeus.android.update.SemVer
import zeus.android.update.UpdateChecker
import zeus.android.update.UpdateDownloads
import zeus.android.update.UpdateInstaller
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

    val updateInstaller by lazy { UpdateInstaller(this) }
    val updateDownloads by lazy { UpdateDownloads(this, updateInstaller) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _update = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val update: StateFlow<UpdateUiState> = _update.asStateFlow()
    private var checkedAt = 0L

    /** Estado das transferências pausadas (continua depois de fechar ou atualizar o app). */
    val resumeDir: java.io.File get() = java.io.File(filesDir, "resume")

    override fun onCreate() {
        super.onCreate()
        settings = AndroidSettings(this)
        node = ZeusNode(
            identity = DeviceIdentity(settings.deviceId, settings.deviceName, Platforms.ANDROID),
            sinks = RoutingSinkProvider(this),
            settings = settings,
            stateDir = resumeDir.toPath(),
            sourceResolver = AndroidSourceResolver(this),
        )
        SendPreparer.clearCache(this)
        createChannels()
        updateDownloads.restore()
    }

    /**
     * Abre o instalador da atualização. Antes pausa as transferências em andamento e salva onde
     * pararam: depois de atualizar (ou se a instalação for cancelada) elas continuam sozinhas.
     */
    suspend fun installUpdate(apk: java.io.File) {
        if (node.busy) withContext(Dispatchers.IO) { node.pauseAll() }
        updateInstaller.install(apk)
    }

    /**
     * Procura versão nova no GitHub. [silent] = checagem automática ao abrir o app: não mostra
     * "verificando" nem erro (sem internet fica quieto) e roda no máximo a cada 6 horas.
     */
    fun checkForUpdates(silent: Boolean = false) {
        if (_update.value is UpdateUiState.Checking) return
        val now = System.currentTimeMillis()
        if (silent && (now - checkedAt < 6 * 3600_000L || _update.value is UpdateUiState.Available)) return
        checkedAt = now
        appScope.launch {
            if (!silent) _update.value = UpdateUiState.Checking
            val current = SemVer.parse(BuildConfig.VERSION_NAME)
            val latest = withContext(Dispatchers.IO) { runCatching { UpdateChecker.latest() }.getOrNull() }
            _update.value = when {
                latest != null && current != null && latest.version > current -> UpdateUiState.Available(latest)
                silent -> UpdateUiState.Idle
                latest == null -> UpdateUiState.Failed
                else -> UpdateUiState.UpToDate
            }
        }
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

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data object Failed : UpdateUiState
    data class Available(val release: ReleaseInfo) : UpdateUiState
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

    /** Pasta de recebidos escolhida (uri da árvore do SAF); null = Download/Zeus. */
    var downloadTree: String?
        get() = prefs.getString("downloadTree", null)?.takeIf { it.isNotBlank() }
        set(v) = edit { if (v == null) remove("downloadTree") else putString("downloadTree", v) }

    /** Chave para entrar num PC sem digitar a senha de acesso remoto de novo. */
    fun remoteKey(peerId: String): zeus.core.remote.SavedRemoteKey? = zeus.core.remote.SavedRemoteKey.decode(prefs.getString("remoteKey.$peerId", null))
    fun saveRemoteKey(peerId: String, key: zeus.core.remote.SavedRemoteKey) = edit { putString("remoteKey.$peerId", key.encode()) }
    fun forgetRemoteKey(peerId: String) = edit { remove("remoteKey.$peerId") }

    /** Acesso remoto: "follow" (ponteiro junto do dedo, padrão), "direct" (arrastar segura o botão) ou "pad" (touchpad). */
    var remoteTouchMode: String
        get() = prefs.getString("remoteTouchMode", null) ?: if (prefs.getBoolean("remoteDirectTouch", false)) "direct" else "follow"
        set(v) = edit { putString("remoteTouchMode", v) }

    /** Acesso remoto: os botões de volume do celular mudam o volume do PC. */
    var remoteVolumeKeys: Boolean
        get() = prefs.getBoolean("remoteVolumeKeys", false)
        set(v) = edit { putBoolean("remoteVolumeKeys", v) }

    /** Já mostrou a dica de que o Voltar do celular volta no PC. */
    var remoteBackHintShown: Boolean
        get() = prefs.getBoolean("remoteBackHint", false)
        set(v) = edit { putBoolean("remoteBackHint", v) }

    /** Qualidade do acesso remoto: "auto", "high" ou "saver". */
    var remoteQuality: String
        get() = prefs.getString("remoteQuality", "auto") ?: "auto"
        set(v) = edit { putString("remoteQuality", v) }

    /** PCs com acesso remoto aberto agora: o que eles mandarem entra sem perguntar. Não é salvo. */
    @Volatile var remoteTrust: Set<String> = emptySet()

    override fun isTrusted(deviceId: String): Boolean = trusted.containsKey(deviceId) || deviceId in remoteTrust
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
