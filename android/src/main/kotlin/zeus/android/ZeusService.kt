package zeus.android

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import zeus.core.Direction
import zeus.core.Format
import zeus.core.NetworkInfo
import zeus.core.NodeEvent
import zeus.core.TransferSnapshot
import zeus.core.TransferStatus

/**
 * Serviço em primeiro plano que mantém o Zeus ouvindo na rede (para o PC poder enviar
 * a qualquer momento) e segura Wi-Fi/CPU acordados durante as transferências.
 */
class ZeusService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wifiLock: WifiManager.WifiLock? = null
    private var lowLatencyLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastProgressUpdate = 0L
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notification = statusNotification(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_STATUS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_STATUS, notification)
        }
        val wifi = applicationContext.getSystemService(WifiManager::class.java)
        multicastLock = wifi.createMulticastLock("zeus:discovery").apply { setReferenceCounted(false); acquire() }

        val node = zeus.node
        _state.value = State.STARTING
        scope.launch(Dispatchers.IO) {
            val error = runCatching { node.start() }.exceptionOrNull()
            _state.value = if (error == null) State.RUNNING else State.ERROR
            _error.value = error?.message
            zeus.settings.manualPeers.forEach { node.addManualPeer(it) }
        }

        scope.launch { node.events.collect { onEvent(it) } }
        scope.launch {
            combine(node.transfers, node.offers) { t, _ -> t }.collect { transfers ->
                val active = transfers.filter { !it.status.finished }
                holdLocks(active.isNotEmpty())
                val now = System.currentTimeMillis()
                if (now - lastProgressUpdate >= 1000 || active.isEmpty()) {
                    lastProgressUpdate = now
                    nm.notify(NOTIF_STATUS, statusNotification(active))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_ACCEPT, ACTION_REJECT -> {
                val id = intent.getLongExtra(EXTRA_OFFER, 0)
                zeus.node.respond(id, intent.action == ACTION_ACCEPT)
                nm.cancel(offerNotificationId(id))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _state.value = State.STOPPED
        scope.cancel()
        zeus.node.stop()
        holdLocks(false)
        runCatching { multicastLock?.release() }
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    @Suppress("DEPRECATION")
    private fun holdLocks(hold: Boolean) {
        if (hold) {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zeus:transfer").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
            }
            if (wifiLock == null) {
                val wifi = applicationContext.getSystemService(WifiManager::class.java)
                wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "zeus:transfer").apply { setReferenceCounted(false); acquire() }
                lowLatencyLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "zeus:lowlatency").apply { setReferenceCounted(false); acquire() }
            }
        } else {
            runCatching { wakeLock?.release() }
            runCatching { wifiLock?.release() }
            runCatching { lowLatencyLock?.release() }
            wakeLock = null; wifiLock = null; lowLatencyLock = null
        }
    }

    private fun onEvent(e: NodeEvent) {
        when (e) {
            is NodeEvent.OfferReceived -> {
                val o = e.offer
                val n = NotificationCompat.Builder(this, ZeusApplication.CHANNEL_OFFERS)
                    .setSmallIcon(R.drawable.ic_stat_zeus)
                    .setContentTitle("${o.senderName} quer enviar")
                    .setContentText("${o.title} · ${Format.bytes(o.totalBytes)}")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setContentIntent(openAppIntent())
                    .setAutoCancel(true)
                    .addAction(0, "Recusar", serviceIntent(ACTION_REJECT, o.id))
                    .addAction(0, "Aceitar", serviceIntent(ACTION_ACCEPT, o.id))
                    .build()
                nm.notify(offerNotificationId(o.id), n)
            }
            is NodeEvent.OfferClosed -> nm.cancel(offerNotificationId(e.offerId))
            is NodeEvent.TransferFinished -> {
                val t = e.transfer
                val (title, text) = when (t.status) {
                    TransferStatus.DONE -> (if (t.direction == Direction.SEND) "Enviado para ${t.peerName}" else "Recebido de ${t.peerName}") to
                        "${t.title} · ${Format.bytes(t.totalBytes)} · média ${Format.speed(t.averageSpeed)}"
                    TransferStatus.FAILED -> "Falha na transferência" to (t.error ?: t.title)
                    else -> return
                }
                val n = NotificationCompat.Builder(this, ZeusApplication.CHANNEL_DONE)
                    .setSmallIcon(R.drawable.ic_stat_zeus)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text + (t.savedTo?.let { "\nSalvo em $it" } ?: "")))
                    .setContentIntent(openAppIntent())
                    .setAutoCancel(true)
                    .build()
                nm.notify((t.id and 0x3fffffff).toInt() + 1000, n)
            }
        }
    }

    private fun statusNotification(active: List<TransferSnapshot>?): Notification {
        val b = NotificationCompat.Builder(this, ZeusApplication.CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_zeus)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "Parar Zeus", serviceIntent(ACTION_STOP, 0))
        if (active.isNullOrEmpty()) {
            val ip = NetworkInfo.localAddresses().firstOrNull()?.address
            b.setContentTitle("Zeus pronto para receber")
            b.setContentText(if (ip != null) "${zeus.settings.deviceName} · $ip" else "Conecte-se a uma rede Wi-Fi")
        } else {
            val total = active.sumOf { it.totalBytes }
            val done = active.sumOf { it.bytesDone }
            val speed = active.sumOf { it.speed }
            val first = active.first()
            val verb = if (first.direction == Direction.SEND) "Enviando" else "Recebendo"
            b.setContentTitle(if (active.size == 1) "$verb ${first.title}" else "${active.size} transferências")
            b.setContentText("${Format.bytes(done)} de ${Format.bytes(total)} · ${Format.speed(speed)}")
            val pct = if (total > 0) (done * 100 / total).toInt() else 0
            b.setProgress(100, pct, first.status == TransferStatus.WAITING)
        }
        return b.build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun serviceIntent(action: String, offerId: Long): PendingIntent = PendingIntent.getService(
        this, (action.hashCode() xor offerId.hashCode()),
        Intent(this, ZeusService::class.java).setAction(action).putExtra(EXTRA_OFFER, offerId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    enum class State { STOPPED, STARTING, RUNNING, ERROR }

    companion object {
        private const val NOTIF_STATUS = 1
        const val ACTION_STOP = "zeus.STOP"
        const val ACTION_ACCEPT = "zeus.ACCEPT"
        const val ACTION_REJECT = "zeus.REJECT"
        const val EXTRA_OFFER = "offer"

        private val _state = MutableStateFlow(State.STOPPED)
        val state: StateFlow<State> = _state.asStateFlow()
        private val _error = MutableStateFlow<String?>(null)
        val error: StateFlow<String?> = _error.asStateFlow()

        private fun offerNotificationId(id: Long) = (id and 0x3fffffff).toInt() + 500_000

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ZeusService::class.java)) }
                .onFailure { _error.value = it.message; _state.value = State.ERROR }
        }
    }
}
