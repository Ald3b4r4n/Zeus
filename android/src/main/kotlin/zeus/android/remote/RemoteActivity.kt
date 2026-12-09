package zeus.android.remote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import zeus.android.SendPreparer
import zeus.android.ui.Bad
import zeus.android.ui.Gold
import zeus.android.ui.Muted
import zeus.android.ui.scheme
import zeus.android.zeus
import zeus.core.DeviceIdentity
import zeus.core.Format
import zeus.core.Peer
import zeus.core.Platforms
import zeus.core.Protocol
import zeus.core.remote.HostMsg
import zeus.core.remote.RemoteProtocol
import zeus.core.remote.RemoteSecret
import zeus.core.remote.RemoteViewer
import zeus.core.remote.SavedRemoteKey
import zeus.core.remote.ViewerMsg
import zeus.core.remote.Vk
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Estado de uma conexão com o PC: rede (threads do núcleo) e imagem (thread principal). */
class AndroidViewerSession(
    private val context: Context,
    val peerId: String,
    host: String,
    port: Int,
    secret: RemoteSecret,
    me: DeviceIdentity,
) : RemoteViewer.Listener {
    private val main = Handler(Looper.getMainLooper())
    val viewer = RemoteViewer(me, host, port, secret, this)
    val frameVersion = MutableStateFlow(0)
    val info = MutableStateFlow<HostMsg.Info?>(null)
    val cursor = MutableStateFlow<HostMsg.Cursor?>(null)
    val status = MutableStateFlow<HostMsg.Status?>(null)
    val bytesPerSecond = MutableStateFlow(0L)

    /** Imagem do PC. Só tocada na thread principal. */
    var frame: Bitmap? = null
        private set
    var frameImage: androidx.compose.ui.graphics.ImageBitmap? = null
        private set

    @Volatile var clipboardFromHost: String? = null
    private var bytesWindow = 0L
    private var windowStart = System.currentTimeMillis()
    private val decodeOptions = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }

    fun start() = viewer.start()

    fun close() {
        viewer.close()
        main.post { frame?.recycle(); frame = null; frameImage = null }
    }

    override fun onAuthenticated(hostId: String, hostName: String, key: SavedRemoteKey) {
        context.zeus.settings.saveRemoteKey(hostId, key)
        if (peerId != hostId) context.zeus.settings.saveRemoteKey(peerId, key)
    }

    override fun onMessage(msg: HostMsg) {
        when (msg) {
            is HostMsg.Frame -> {
                val decoded = msg.rects.mapNotNull { r -> BitmapFactory.decodeByteArray(r.data, 0, r.data.size, decodeOptions)?.let { Triple(r.x, r.y, it) } }
                synchronized(this) {
                    bytesWindow += msg.rects.sumOf { it.data.size.toLong() }
                    val now = System.currentTimeMillis()
                    if (now - windowStart >= 1000) {
                        bytesPerSecond.value = bytesWindow * 1000 / (now - windowStart)
                        bytesWindow = 0
                        windowStart = now
                    }
                }
                main.post {
                    var fb = frame
                    if (fb == null || fb.width != msg.width || fb.height != msg.height) {
                        fb?.recycle()
                        fb = Bitmap.createBitmap(msg.width, msg.height, Bitmap.Config.ARGB_8888)
                        frame = fb
                        frameImage = fb.asImageBitmap()
                    }
                    val canvas = android.graphics.Canvas(fb!!)
                    for ((x, y, bmp) in decoded) {
                        canvas.drawBitmap(bmp, x.toFloat(), y.toFloat(), null)
                        bmp.recycle()
                    }
                    frameVersion.value++
                    viewer.ack(msg.seq)
                }
            }
            is HostMsg.Info -> info.value = msg
            is HostMsg.Cursor -> cursor.value = msg
            is HostMsg.Status -> status.value = msg.takeIf { it.code != RemoteProtocol.STATUS_OK }
            is HostMsg.Clipboard -> {
                clipboardFromHost = msg.text
                main.post {
                    runCatching {
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Zeus", msg.text))
                    }
                }
            }
            else -> Unit
        }
    }
}

/** Tela cheia com o PC. Extras: peerId, name, host, port e (opcional) password. */
class RemoteActivity : ComponentActivity() {
    private var session: AndroidViewerSession? = null
    private val sessionState = mutableStateOf<AndroidViewerSession?>(null)
    private var password: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        password = intent.getStringExtra(EXTRA_PASSWORD)
        intent.removeExtra(EXTRA_PASSWORD)
        setContent {
            MaterialTheme(colorScheme = scheme) {
                val s by sessionState
                Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
                    s?.let { RemoteScreen(this, it, onPassword = { pw -> password = pw; reconnect() }, onExit = { finish() }) }
                }
            }
        }
    }

    private val peerId get() = intent.getStringExtra(EXTRA_PEER_ID) ?: "?"
    val peerName get() = intent.getStringExtra(EXTRA_NAME) ?: "PC"
    val host get() = intent.getStringExtra(EXTRA_HOST) ?: ""
    val port get() = intent.getIntExtra(EXTRA_PORT, Protocol.TCP_PORT)

    private fun connect() {
        val app = zeus
        val saved = app.settings.remoteKey(peerId)
        val secret = password?.let { RemoteSecret.Password(it) } ?: saved?.let { RemoteSecret.Saved(it) } ?: RemoteSecret.Password("")
        password = null // depois de entrar, a chave salva substitui a senha
        val me = DeviceIdentity(app.settings.deviceId, app.settings.deviceName, Platforms.ANDROID)
        val s = AndroidViewerSession(this, peerId, host, port, secret, me)
        session = s
        sessionState.value = s
        s.start()
    }

    fun reconnect() {
        session?.close()
        connect()
    }

    // Conecta só com o app na frente: ao voltar, reconecta rápido com a chave salva.
    override fun onStart() {
        super.onStart()
        if (session == null) connect()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            session?.close()
            session = null
        }
    }

    companion object {
        const val EXTRA_PEER_ID = "peerId"
        const val EXTRA_NAME = "name"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_PASSWORD = "password"

        fun open(context: Context, peer: Peer, password: String?) {
            context.startActivity(Intent(context, RemoteActivity::class.java).apply {
                putExtra(EXTRA_PEER_ID, peer.id)
                putExtra(EXTRA_NAME, peer.name)
                putExtra(EXTRA_HOST, peer.host)
                putExtra(EXTRA_PORT, peer.port)
                if (password != null) putExtra(EXTRA_PASSWORD, password)
            })
        }

        /** Sem Wi-Fi (só dados móveis): começa em economia de dados. */
        fun onMobileData(context: Context): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            @Suppress("DEPRECATION")
            val nets = cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }
            val wifi = nets.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
            val cell = nets.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
            return cell && !wifi
        }
    }
}

private enum class Mods(val vk: Int, val label: String) { CTRL(Vk.CONTROL, "Ctrl"), ALT(Vk.MENU, "Alt"), SHIFT(Vk.SHIFT, "Shift"), WIN(Vk.LWIN, "Win") }

@Composable
private fun RemoteScreen(activity: RemoteActivity, session: AndroidViewerSession, onPassword: (String) -> Unit, onExit: () -> Unit) {
    val context = LocalContext.current
    val settings = context.zeus.settings
    val state by session.viewer.state.collectAsState()
    val status by session.status.collectAsState()
    var direct by remember { mutableStateOf(settings.remoteDirectTouch) }
    var quality by remember { mutableStateOf(settings.remoteQuality) }
    var toolbar by remember { mutableStateOf(true) }
    var keysBar by remember { mutableStateOf(false) }
    val sticky = remember { mutableStateListOf<Mods>() }
    var keyboard by remember { mutableStateOf<KeyboardCaptureView?>(null) }

    // Qualidade: no Wi-Fi a imagem cheia; nos dados móveis, menor e com menos quadros.
    LaunchedEffect(quality, session) {
        val saver = quality == "saver" || (quality == "auto" && RemoteActivity.onMobileData(context))
        session.viewer.config = if (saver) ViewerMsg.Config(1280, 1280, 45, 12) else ViewerMsg.Config(1920, 1920, 70, 30)
    }

    fun sendKey(vk: Int) {
        val mods = sticky.toList()
        mods.forEach { session.viewer.send(ViewerMsg.Key(it.vk, true)) }
        session.viewer.send(ViewerMsg.Key(vk, true))
        session.viewer.send(ViewerMsg.Key(vk, false))
        mods.reversed().forEach { session.viewer.send(ViewerMsg.Key(it.vk, false)) }
        sticky.clear()
    }

    fun sendText(text: String) {
        if (sticky.isEmpty()) { session.viewer.send(ViewerMsg.Text(text)); return }
        // Com Ctrl/Alt/Win marcados, letras e números viram atalhos (Ctrl+C, Win+R...).
        for (c in text) {
            val vk = when (c) {
                in 'a'..'z' -> c.uppercaseChar().code
                in 'A'..'Z', in '0'..'9' -> c.code
                ' ' -> Vk.SPACE
                else -> null
            }
            if (vk != null) sendKey(vk) else session.viewer.send(ViewerMsg.Text(c.toString()))
        }
    }

    // Área de transferência do celular -> PC enquanto a tela está aberta.
    DisposableEffect(session) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
            if (!text.isNullOrEmpty() && text != session.clipboardFromHost) session.viewer.send(ViewerMsg.Clipboard(text))
        }
        cm?.addPrimaryClipChangedListener(listener)
        onDispose { cm?.removePrimaryClipChangedListener(listener) }
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val hostId = session.viewer.hostId ?: return@rememberLauncherForActivityResult
        val peer = Peer(hostId, activity.peerName, Platforms.WINDOWS, activity.host, activity.port)
        Thread {
            runCatching {
                val prepared = SendPreparer.fromUris(context, uris)
                if (prepared.sources.isEmpty()) prepared.cleanup() else context.zeus.node.send(peer, prepared.sources) { prepared.cleanup() }
            }
        }.start()
        Toast.makeText(context, "Enviando para ${activity.peerName}…", Toast.LENGTH_SHORT).show()
    }

    Box(Modifier.fillMaxSize().imePadding()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                RemoteView(session, direct)
                AndroidView(
                    factory = { ctx -> KeyboardCaptureView(ctx, onText = { sendText(it) }, onKey = { sendKey(it) }).also { keyboard = it } },
                    modifier = Modifier.size(1.dp),
                )
                val st = state
                when {
                    st is RemoteViewer.State.Failed -> FailedPanel(st, activity.peerName, onPassword, onRetry = { activity.reconnect() }, onExit = onExit)
                    st !is RemoteViewer.State.Connected -> ConnectingPanel(st, activity.peerName)
                    status != null -> Text(
                        status!!.message, color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp).background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(16.dp),
                    )
                }
            }
            if (keysBar) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF151B2E)).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Mods.entries.forEach { m ->
                        val on = m in sticky
                        TextButton(onClick = { if (on) sticky.remove(m) else sticky.add(m) }) {
                            Text(m.label, color = if (on) Color.Black else Color.White, modifier = if (on) Modifier.background(Gold, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp) else Modifier)
                        }
                    }
                    listOf(
                        "Esc" to Vk.ESCAPE, "Tab" to Vk.TAB, "Del" to Vk.DELETE, "←" to Vk.LEFT, "↑" to Vk.UP, "↓" to Vk.DOWN, "→" to Vk.RIGHT,
                        "Home" to Vk.HOME, "End" to Vk.END, "PgUp" to Vk.PRIOR, "PgDn" to Vk.NEXT,
                    ).forEach { (label, vk) -> TextButton(onClick = { sendKey(vk) }) { Text(label, color = Color.White) } }
                    (1..12).forEach { n -> TextButton(onClick = { sendKey(Vk.F1 + n - 1) }) { Text("F$n", color = Color.White) } }
                }
            }
        }

        // Barra de ferramentas recolhível.
        if (toolbar) {
            Toolbar(
                session = session, direct = direct, quality = quality,
                onDirect = { direct = it; settings.remoteDirectTouch = it },
                onQuality = { quality = it; settings.remoteQuality = it },
                onKeyboard = { keyboard?.show(); keysBar = true },
                onKeys = { keysBar = !keysBar },
                onPaste = {
                    val text = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
                    if (text.isNullOrEmpty()) Toast.makeText(context, "Nada copiado no celular", Toast.LENGTH_SHORT).show() else session.viewer.send(ViewerMsg.Text(text))
                },
                onTaskManager = {
                    listOf(Vk.CONTROL, Vk.SHIFT, Vk.ESCAPE).forEach { session.viewer.send(ViewerMsg.Key(it, true)) }
                    listOf(Vk.ESCAPE, Vk.SHIFT, Vk.CONTROL).forEach { session.viewer.send(ViewerMsg.Key(it, false)) }
                },
                onSendFiles = { pickFiles.launch(arrayOf("*/*")) },
                onHide = { toolbar = false },
                onExit = onExit,
            )
        } else {
            Text(
                "☰", color = Color.White, fontSize = 20.sp,
                modifier = Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(8.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xAA151B2E))
                    .pointerInput(Unit) { detectTapOnly { toolbar = true } }.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectTapOnly(onTap: () -> Unit) {
    awaitPointerEventScope {
        while (true) {
            val ev = awaitPointerEvent()
            if (ev.changes.all { !it.pressed } && ev.changes.any { it.previousPressed }) onTap()
        }
    }
}

@Composable
private fun Toolbar(
    session: AndroidViewerSession,
    direct: Boolean,
    quality: String,
    onDirect: (Boolean) -> Unit,
    onQuality: (String) -> Unit,
    onKeyboard: () -> Unit,
    onKeys: () -> Unit,
    onPaste: () -> Unit,
    onTaskManager: () -> Unit,
    onSendFiles: () -> Unit,
    onHide: () -> Unit,
    onExit: () -> Unit,
) {
    val info by session.info.collectAsState()
    val rtt by session.viewer.rtt.collectAsState()
    val bps by session.bytesPerSecond.collectAsState()
    var more by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().systemBarsPadding().background(Color(0xE6151B2E)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onExit) { Text("Sair", color = Bad) }
        TextButton(onClick = { onDirect(!direct) }) { Text(if (direct) "Toque" else "Touchpad", color = Color.White) }
        TextButton(onClick = onKeyboard) { Text("Teclado", color = Color.White) }
        Spacer(Modifier.weight(1f))
        Text(
            buildString { if (rtt >= 0) append("${rtt} ms · "); append(Format.speed(bps.toDouble())) },
            color = Muted, fontSize = 11.sp,
        )
        Box {
            TextButton(onClick = { more = true }) { Text("Mais", color = Gold) }
            DropdownMenu(more, onDismissRequest = { more = false }) {
                DropdownMenuItem(text = { Text("Teclas especiais (Ctrl, Alt, F1…)") }, onClick = { more = false; onKeys() })
                DropdownMenuItem(text = { Text("Colar o texto copiado no celular") }, onClick = { more = false; onPaste() })
                DropdownMenuItem(text = { Text("Enviar arquivos para o PC") }, onClick = { more = false; onSendFiles() })
                DropdownMenuItem(text = { Text("Gerenciador de Tarefas") }, onClick = { more = false; onTaskManager() })
                DropdownMenuItem(text = { Text("Menu Iniciar") }, onClick = {
                    more = false
                    session.viewer.send(ViewerMsg.Key(Vk.LWIN, true)); session.viewer.send(ViewerMsg.Key(Vk.LWIN, false))
                })
                val screens = info?.screens.orEmpty()
                if (screens.size > 1) screens.forEach { s ->
                    DropdownMenuItem(text = { Text("Ver ${s.name}" + if (s.index == info?.current) " ✓" else "") }, onClick = { more = false; session.viewer.send(ViewerMsg.SelectScreen(s.index)) })
                }
                listOf("auto" to "Qualidade automática", "high" to "Melhor qualidade", "saver" to "Economia de dados").forEach { (k, label) ->
                    DropdownMenuItem(text = { Text(label + if (quality == k) " ✓" else "") }, onClick = { more = false; onQuality(k) })
                }
                DropdownMenuItem(text = { Text("Esconder esta barra") }, onClick = { more = false; onHide() })
            }
        }
    }
}

/**
 * A imagem do PC com os gestos.
 * Touchpad: arrastar move o cursor, toque = clique, dois dedos tocando = botão direito,
 * dois dedos arrastando = rolar, pinça = zoom, toque e depois arrastar = arrastar segurando.
 * Toque direto: toca onde clica, segurar = botão direito, arrastar = arrastar segurando,
 * dois dedos = rolar (ou mover a imagem com zoom).
 */
@Composable
private fun RemoteView(session: AndroidViewerSession, direct: Boolean) {
    val version by session.frameVersion.collectAsState()
    val hostCursor by session.cursor.collectAsState()
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    // Cursor local (pixels da imagem do PC), para o touchpad responder sem esperar a rede.
    var cursor by remember { mutableStateOf(Offset(-1f, -1f)) }
    var touching by remember { mutableStateOf(false) }

    LaunchedEffect(hostCursor) {
        val c = hostCursor ?: return@LaunchedEffect
        if (!touching || cursor.x < 0) cursor = Offset(c.x.toFloat(), c.y.toFloat())
    }

    fun frameSize(): IntSize? = session.frame?.let { IntSize(it.width, it.height) }
    fun baseScale(f: IntSize) = min(size.width.toFloat() / f.width, size.height.toFloat() / f.height)
    fun scale(f: IntSize) = baseScale(f) * zoom
    fun origin(f: IntSize): Offset {
        val s = scale(f)
        val cx = (size.width - f.width * s) / 2
        val cy = (size.height - f.height * s) / 2
        return Offset(if (f.width * s <= size.width) cx else cx + pan.x, if (f.height * s <= size.height) cy else cy + pan.y)
    }
    fun clampPan(f: IntSize) {
        val s = scale(f)
        val mx = max(0f, (f.width * s - size.width) / 2)
        val my = max(0f, (f.height * s - size.height) / 2)
        pan = Offset(pan.x.coerceIn(-mx, mx), pan.y.coerceIn(-my, my))
    }
    fun toFrame(p: Offset, f: IntSize): Offset {
        val o = origin(f); val s = scale(f)
        return Offset(((p.x - o.x) / s).coerceIn(0f, f.width - 1f), ((p.y - o.y) / s).coerceIn(0f, f.height - 1f))
    }
    fun moveTo(p: Offset) {
        cursor = p
        session.viewer.send(ViewerMsg.MouseMove(p.x.toInt(), p.y.toInt()))
    }
    fun click(button: Int) {
        session.viewer.send(ViewerMsg.MouseButton(button, true))
        session.viewer.send(ViewerMsg.MouseButton(button, false))
    }
    /** Com zoom, a imagem acompanha o cursor. */
    fun follow(f: IntSize) {
        if (zoom <= 1.01f) return
        val o = origin(f); val s = scale(f)
        val sx = o.x + cursor.x * s
        val sy = o.y + cursor.y * s
        val margin = 60f
        var dx = 0f; var dy = 0f
        if (sx < margin) dx = margin - sx else if (sx > size.width - margin) dx = size.width - margin - sx
        if (sy < margin) dy = margin - sy else if (sy > size.height - margin) dy = size.height - margin - sy
        if (dx != 0f || dy != 0f) { pan += Offset(dx, dy); clampPan(f) }
    }

    var lastTapUp by remember { mutableStateOf(0L) }

    Canvas(
        Modifier.fillMaxSize().onSizeChanged { size = it }.pointerInput(direct) {
            val slop = viewConfiguration.touchSlop
            awaitPointerEventScope {
                while (true) {
                    // Espera o primeiro dedo.
                    var ev = awaitPointerEvent(PointerEventPass.Main)
                    val first = ev.changes.firstOrNull { it.pressed && !it.previousPressed } ?: continue
                    val f = frameSize() ?: continue
                    touching = true
                    val downAt = System.currentTimeMillis()
                    val start = first.position
                    var moved = false
                    var maxFingers = 1
                    var longDone = false
                    var dragging = false
                    var lastCentroid: Offset? = null
                    var lastSpan = 0f
                    var scrollAcc = Offset.Zero
                    val tapThenDrag = !direct && downAt - lastTapUp < 300
                    if (direct) moveTo(toFrame(start, f))

                    while (true) {
                        val next = withTimeoutOrNull(60) { awaitPointerEvent(PointerEventPass.Main) }
                        val now = System.currentTimeMillis()
                        if (next == null) {
                            // Segurar sem mexer = botão direito.
                            if (!moved && !longDone && maxFingers == 1 && now - downAt > 550) {
                                longDone = true
                                click(RemoteProtocol.BTN_RIGHT)
                            }
                            continue
                        }
                        ev = next
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        maxFingers = max(maxFingers, pressed.size)
                        if (pressed.size == 1 && maxFingers == 1) {
                            val c = pressed[0]
                            val d = c.positionChange()
                            if (!moved && (c.position - start).getDistance() > slop) moved = true
                            if (moved && !longDone) {
                                if (direct) {
                                    if (!dragging) { dragging = true; session.viewer.send(ViewerMsg.MouseButton(RemoteProtocol.BTN_LEFT, true)) }
                                    moveTo(toFrame(c.position, f))
                                } else {
                                    if (tapThenDrag && !dragging) { dragging = true; session.viewer.send(ViewerMsg.MouseButton(RemoteProtocol.BTN_LEFT, true)) }
                                    // Touchpad: um pouco mais rápido que o dedo, com aceleração nos movimentos rápidos.
                                    val speed = 1.4f + min(2f, d.getDistance() / 25f)
                                    val s = scale(f)
                                    val p = Offset(
                                        (cursor.x + d.x * speed / s).coerceIn(0f, f.width - 1f),
                                        (cursor.y + d.y * speed / s).coerceIn(0f, f.height - 1f),
                                    )
                                    moveTo(p)
                                    follow(f)
                                }
                            }
                        } else if (pressed.size >= 2) {
                            moved = true
                            val centroid = Offset(pressed.map { it.position.x }.average().toFloat(), pressed.map { it.position.y }.average().toFloat())
                            val span = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y)
                            val lc = lastCentroid
                            if (lc != null && lastSpan > 0f) {
                                val factor = span / lastSpan
                                val d = centroid - lc
                                if (abs(factor - 1f) > 0.01f || zoom > 1f) {
                                    // Pinça: zoom em torno dos dedos.
                                    val old = zoom
                                    zoom = (zoom * factor).coerceIn(1f, 5f)
                                    val o = origin(f)
                                    val k = zoom / old
                                    pan += (centroid - o) * (1 - k) + if (zoom > 1f) d else Offset.Zero
                                    clampPan(f)
                                }
                                if (zoom <= 1.01f || !direct) {
                                    // Rolagem (natural, como no celular).
                                    scrollAcc += d
                                    val wy = (scrollAcc.y * 3).toInt()
                                    val wx = (-scrollAcc.x * 3).toInt()
                                    if (abs(wy) >= 30 || abs(wx) >= 30) {
                                        session.viewer.send(ViewerMsg.Wheel(if (abs(wx) >= 30) wx else 0, if (abs(wy) >= 30) wy else 0))
                                        scrollAcc = Offset.Zero
                                    }
                                }
                            }
                            lastCentroid = centroid
                            lastSpan = span
                        }
                        ev.changes.forEach { it.consume() }
                    }

                    // Dedo levantou.
                    if (dragging) session.viewer.send(ViewerMsg.MouseButton(RemoteProtocol.BTN_LEFT, false))
                    else if (!moved && !longDone) {
                        when (maxFingers) {
                            1 -> { click(RemoteProtocol.BTN_LEFT); lastTapUp = System.currentTimeMillis() }
                            2 -> click(RemoteProtocol.BTN_RIGHT)
                            else -> click(RemoteProtocol.BTN_MIDDLE)
                        }
                    }
                    touching = false
                }
            }
        },
    ) {
        @Suppress("UNUSED_EXPRESSION") version
        val img = session.frameImage ?: return@Canvas
        val f = IntSize(img.width, img.height)
        val s = scale(f)
        val o = origin(f)
        drawImage(
            img,
            srcOffset = IntOffset.Zero, srcSize = f,
            dstOffset = IntOffset(o.x.toInt(), o.y.toInt()),
            dstSize = IntSize((f.width * s).toInt(), (f.height * s).toInt()),
            filterQuality = if (s < 1f) FilterQuality.Medium else FilterQuality.Low,
        )
        // Cursor do PC (no touchpad, a posição local para responder na hora).
        val c = if (!direct && cursor.x >= 0) cursor else hostCursor?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        if (c != null && (hostCursor?.visible != false || !direct)) {
            translate(o.x + c.x * s, o.y + c.y * s) {
                val arrow = Path().apply {
                    moveTo(0f, 0f); lineTo(0f, 26f); lineTo(7f, 19f); lineTo(12f, 30f); lineTo(16f, 28f); lineTo(11f, 18f); lineTo(20f, 18f); close()
                }
                drawPath(arrow, Color.White)
                drawPath(arrow, Color.Black, style = Stroke(2f))
            }
        }
    }
}

@Composable
private fun ConnectingPanel(state: RemoteViewer.State, name: String) {
    Column(Modifier.fillMaxSize().background(Color(0xFF0D1120)), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(
            when (state) {
                is RemoteViewer.State.Reconnecting -> "Reconectando a $name…\n${state.reason}"
                else -> "Conectando a $name…"
            },
            color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun FailedPanel(state: RemoteViewer.State.Failed, name: String, onPassword: (String) -> Unit, onRetry: () -> Unit, onExit: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF0D1120)).padding(24.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Não foi possível acessar $name", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Text(state.reason, color = Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        if (state.needPassword) {
            OutlinedTextField(
                value = pw, onValueChange = { pw = it }, singleLine = true,
                label = { Text("Senha de acesso do PC") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (pw.isNotEmpty()) onPassword(pw) }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = { onPassword(pw) }, enabled = pw.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Entrar") }
        } else {
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Tentar de novo") }
        }
        TextButton(onClick = onExit) { Text("Voltar", color = Muted) }
    }
}

/** Pede a senha antes da primeira conexão (depois o celular lembra). */
@Composable
fun RemotePasswordDialog(name: String, onConnect: (String) -> Unit, onCancel: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Acessar $name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Digite a senha de acesso remoto definida no Zeus do PC (botão \"Acesso remoto\").", fontSize = 13.sp)
                OutlinedTextField(
                    value = pw, onValueChange = { pw = it }, singleLine = true,
                    label = { Text("Senha") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (pw.isNotEmpty()) onConnect(pw) }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { Button(onClick = { onConnect(pw) }, enabled = pw.isNotEmpty()) { Text("Conectar") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } },
    )
}
