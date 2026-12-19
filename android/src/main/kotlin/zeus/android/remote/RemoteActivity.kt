package zeus.android.remote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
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
import androidx.compose.runtime.key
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
import zeus.android.ZeusService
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
    /** Última resposta de pasta do PC (o painel de arquivos filtra pelo número do pedido). */
    val dirList = MutableStateFlow<HostMsg.DirList?>(null)
    /** Resposta do PC ao ligar o microfone do celular. */
    val mic = MutableStateFlow<HostMsg.MicState?>(null)
    /** Resposta do PC ao ligar o gamepad. */
    val pad = MutableStateFlow<HostMsg.GamepadState?>(null)
    /** Avisos curtos do PC, mostrados como Toast. */
    val notices = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Texto copiado no PC que acabou de entrar na área de transferência do celular. */
    val clipboardTexts = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Pasta aberta por último no gerenciador de arquivos (reabre nela). */
    var lastDir = ""
    private var reqCounter = 0
    fun nextReq(): Int = ++reqCounter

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

    /** Salva na Galeria (Imagens/Zeus) a tela inteira do PC, sem a barra do Zeus. Chamar na thread principal. */
    fun saveScreenshot() {
        val shot = runCatching { frame?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        if (shot == null) { notices.tryEmit("A imagem do PC ainda não chegou"); return }
        Thread({
            val ok = runCatching { writeScreenshot(shot) }.isSuccess
            shot.recycle()
            notices.tryEmit(if (ok) "Print salvo na Galeria do celular (Imagens/Zeus)" else "Não foi possível salvar o print no celular")
        }, "zeus-screenshot").start()
    }

    private fun writeScreenshot(shot: Bitmap) {
        val resolver = context.contentResolver
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS", java.util.Locale.ROOT).format(java.util.Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Zeus_$stamp.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Zeus")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw java.io.IOException("Galeria indisponível")
        try {
            resolver.openOutputStream(uri)!!.use { if (!shot.compress(Bitmap.CompressFormat.PNG, 100, it)) throw java.io.IOException("PNG falhou") }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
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
            is HostMsg.DirList -> dirList.value = msg
            is HostMsg.MicState -> mic.value = msg
            is HostMsg.GamepadState -> pad.value = msg
            is HostMsg.Notice -> notices.tryEmit(msg.text)
            is HostMsg.Clipboard -> {
                clipboardFromHost = msg.text
                main.post {
                    runCatching {
                        context.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("Zeus", msg.text))
                    }.onSuccess { clipboardTexts.tryEmit(msg.text) }
                        .onFailure { notices.tryEmit("O celular não aceitou o texto copiado (grande demais?)") }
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
    /** O que continua igual ao voltar para o app: zoom, painel aberto e barras. */
    private val ui = RemoteUiState()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // O serviço do Zeus recebe os arquivos baixados do PC.
        ZeusService.start(this)
        password = intent.getStringExtra(EXTRA_PASSWORD)
        intent.removeExtra(EXTRA_PASSWORD)
        setContent {
            MaterialTheme(colorScheme = scheme) {
                val s by sessionState
                Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
                    // Cada conexão tem a sua tela: gestos, teclado e painéis guardam a sessão em que nasceram e,
                    // sem isto, continuariam falando com a conexão antiga depois de sair do app e voltar.
                    s?.let { key(it) { RemoteScreen(this, it, ui, onPassword = { pw -> password = pw; reconnect() }, onExit = { finish() }) } }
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
        sessionState.value?.let { s.lastDir = it.lastDir } // reabre os Arquivos na mesma pasta
        session = s
        sessionState.value = s
        s.start()
    }

    fun reconnect() {
        session?.close()
        connect()
    }

    // Botões de volume do celular -> volume do PC (opção em Mais).
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val s = session
        if (s != null && zeus.settings.remoteVolumeKeys && s.viewer.state.value is RemoteViewer.State.Connected) {
            val vk = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> Vk.VOLUME_UP
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> Vk.VOLUME_DOWN
                else -> 0
            }
            if (vk != 0) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    s.viewer.send(ViewerMsg.Key(vk, true))
                    s.viewer.send(ViewerMsg.Key(vk, false))
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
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

@Composable
internal fun ConnectingPanel(state: RemoteViewer.State, name: String) {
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
internal fun FailedPanel(state: RemoteViewer.State.Failed, name: String, onPassword: (String) -> Unit, onRetry: () -> Unit, onExit: () -> Unit) {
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
