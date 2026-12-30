package zeus.android.remote

import android.content.ClipboardManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import zeus.android.SendPreparer
import zeus.android.ui.Bad
import zeus.android.ui.Gold
import zeus.android.ui.Muted
import zeus.android.zeus
import zeus.core.Format
import zeus.core.Peer
import zeus.core.Platforms
import zeus.core.remote.PadLayout
import zeus.core.remote.PadState
import zeus.core.remote.RemoteProtocol
import zeus.core.remote.RemoteViewer
import zeus.core.remote.ViewerMsg
import zeus.core.remote.Vk
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Afasta da câmera frontal e dos cantos arredondados. Em tela cheia as barras do sistema somem e o
 * recuo delas vira zero, por isso o recorte da tela entra na conta, com um mínimo para os cantos.
 */
@Composable
internal fun Modifier.screenEdgePadding(): Modifier =
    windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets(left = 8.dp, top = 12.dp, right = 8.dp)))

internal enum class Mods(val vk: Int, val label: String) { CTRL(Vk.CONTROL, "Ctrl"), ALT(Vk.MENU, "Alt"), SHIFT(Vk.SHIFT, "Shift"), WIN(Vk.LWIN, "Win") }

/** Modificador na barra: vale só para a próxima tecla ([ONCE]) ou fica segurado no PC ([LOCKED]). */
internal enum class ModState { ONCE, LOCKED }

/** Zoom e posição da imagem do PC na tela do celular. */
internal class Viewport {
    var view by mutableStateOf(IntSize(1, 1))
    var zoom by mutableFloatStateOf(1f)
        private set
    /** Canto superior esquerdo da imagem na tela; null = centralizada. */
    private var origin by mutableStateOf<Offset?>(null)

    fun scale(f: IntSize) = min(view.width.toFloat() / f.width, view.height.toFloat() / f.height) * zoom

    fun originOf(f: IntSize): Offset {
        val s = scale(f)
        return clamp(f, origin ?: Offset((view.width - f.width * s) / 2, (view.height - f.height * s) / 2))
    }

    /** Onde a imagem é maior que a tela, ela cobre a tela; onde é menor, fica inteira à vista. */
    private fun clamp(f: IntSize, o: Offset): Offset {
        val s = scale(f)
        val w = f.width * s
        val h = f.height * s
        val x = if (w <= view.width) o.x.coerceIn(0f, view.width - w) else o.x.coerceIn(view.width - w, 0f)
        val y = if (h <= view.height) o.y.coerceIn(0f, view.height - h) else o.y.coerceIn(view.height - h, 0f)
        return Offset(x, y)
    }

    /** Pinça: o ponto da imagem sob os dedos ([focus]) continua sob os dedos. */
    fun zoomAt(f: IntSize, focus: Offset, factor: Float, pan: Offset) {
        val o = originOf(f)
        val old = scale(f)
        zoom = (zoom * factor).coerceIn(1f, 6f)
        if (zoom <= 1.001f) { reset(); return }
        val k = scale(f) / old
        origin = clamp(f, focus - (focus - o) * k + pan)
    }

    fun panBy(f: IntSize, d: Offset) {
        if (zoom > 1.001f) origin = clamp(f, originOf(f) + d)
    }

    fun reset() { zoom = 1f; origin = null }

    fun toFrame(p: Offset, f: IntSize): Offset {
        val o = originOf(f)
        val s = scale(f)
        return Offset(((p.x - o.x) / s).coerceIn(0f, f.width - 1f), ((p.y - o.y) / s).coerceIn(0f, f.height - 1f))
    }

    /** [p] (na tela) está sobre a imagem do PC, com folga de [slack]? */
    fun contains(p: Offset, f: IntSize, slack: Float): Boolean {
        val o = originOf(f)
        val s = scale(f)
        return p.x >= o.x - slack && p.y >= o.y - slack && p.x <= o.x + f.width * s + slack && p.y <= o.y + f.height * s + slack
    }

    /** Com zoom, a imagem acompanha o cursor ([c] em pixels do PC) quando ele chega perto da borda. */
    fun follow(f: IntSize, c: Offset, margin: Float) {
        if (zoom <= 1.001f) return
        val o = originOf(f)
        val s = scale(f)
        val sx = o.x + c.x * s
        val sy = o.y + c.y * s
        var dx = 0f
        var dy = 0f
        if (sx < margin) dx = margin - sx else if (sx > view.width - margin) dx = view.width - margin - sx
        if (sy < margin) dy = margin - sy else if (sy > view.height - margin) dy = view.height - margin - sy
        if (dx != 0f || dy != 0f) panBy(f, Offset(dx, dy))
    }
}

/** O que um dedo faz na imagem do PC. [key] é o valor salvo nas configurações. */
internal enum class TouchMode(val key: String, val label: String, val short: String, val hint: String) {
    FOLLOW("follow", "Ponteiro no dedo", "Dedo", "O ponteiro vai para onde você toca e anda com o dedo. Para arrastar algo: toque e, logo em seguida, toque de novo e arraste."),
    DIRECT("direct", "Arrastar ao tocar", "Arrastar", "O ponteiro vai para onde você toca, e arrastar o dedo já arrasta o item (botão esquerdo apertado)."),
    PAD("pad", "Touchpad", "Touchpad", "O dedo empurra o ponteiro de onde ele está. Segure Esquerdo e arraste na tela para arrastar.");

    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: FOLLOW }
}

internal enum class Panel { NONE, MOUSE, SHORTCUTS, TEXT, FILES }

/** Arquivos escolhidos no celular, à espera da conexão voltar ([dir] = pasta do PC; "" = recebidos). */
internal class PendingUpload(val dir: String, val uris: List<android.net.Uri>)

/** Estado da tela que sobrevive à troca de conexão (sair do app e voltar, escolher arquivos...). */
internal class RemoteUiState {
    val viewport = Viewport()
    var toolbar by mutableStateOf(true)
    var keysBar by mutableStateOf(false)
    var panel by mutableStateOf(Panel.NONE)
    /** Pedido pela pessoa; religa sozinho quando a conexão volta. */
    var gamepadWanted by mutableStateOf(false)
    /** O controle está na tela (fica durante uma reconexão, para a tela não girar à toa). */
    var gamepadShown by mutableStateOf(false)
    var uploadDir = ""
    var pendingUpload by mutableStateOf<PendingUpload?>(null)
}

/** Atalho de teclado; [altTab] = Alt preso + Tab (troca de janela com vários toques). */
private class Shortcut(val label: String, vararg val vks: Int, val altTab: Boolean = false)

private val ALT_TAB = Shortcut("Alt+Tab (trocar janela)", altTab = true)

private val catalog: List<Pair<String, List<Shortcut>>> = listOf(
    "Navegar (pastas, navegador)" to listOf(
        Shortcut("← Voltar", Vk.MENU, Vk.LEFT),
        Shortcut("Avançar →", Vk.MENU, Vk.RIGHT),
        Shortcut("↑ Pasta acima", Vk.MENU, Vk.UP),
        Shortcut("Atualizar", Vk.F1 + 4),
        Shortcut("Renomear", Vk.F1 + 1),
        Shortcut("Propriedades", Vk.MENU, Vk.RETURN),
        Shortcut("Barra de endereço", Vk.CONTROL, 'L'.code),
        Shortcut("Nova pasta", Vk.CONTROL, Vk.SHIFT, 'N'.code),
        Shortcut("Excluir", Vk.DELETE),
    ),
    "Editar" to listOf(
        Shortcut("Copiar", Vk.CONTROL, 'C'.code),
        Shortcut("Colar", Vk.CONTROL, 'V'.code),
        Shortcut("Recortar", Vk.CONTROL, 'X'.code),
        Shortcut("Desfazer", Vk.CONTROL, 'Z'.code),
        Shortcut("Refazer", Vk.CONTROL, 'Y'.code),
        Shortcut("Selecionar tudo", Vk.CONTROL, 'A'.code),
        Shortcut("Salvar", Vk.CONTROL, 'S'.code),
        Shortcut("Localizar", Vk.CONTROL, 'F'.code),
        Shortcut("Imprimir", Vk.CONTROL, 'P'.code),
    ),
    "Janelas" to listOf(
        ALT_TAB,
        Shortcut("Visão de tarefas", Vk.LWIN, Vk.TAB),
        Shortcut("Área de trabalho", Vk.LWIN, 'D'.code),
        Shortcut("Maximizar", Vk.LWIN, Vk.UP),
        Shortcut("Minimizar", Vk.LWIN, Vk.DOWN),
        Shortcut("Encaixar à esquerda", Vk.LWIN, Vk.LEFT),
        Shortcut("Encaixar à direita", Vk.LWIN, Vk.RIGHT),
        Shortcut("Outro monitor", Vk.LWIN, Vk.SHIFT, Vk.RIGHT),
        Shortcut("Fechar janela", Vk.MENU, Vk.F1 + 3),
    ),
    "Navegador" to listOf(
        Shortcut("Nova aba", Vk.CONTROL, 'T'.code),
        Shortcut("Fechar aba", Vk.CONTROL, 'W'.code),
        Shortcut("Reabrir aba", Vk.CONTROL, Vk.SHIFT, 'T'.code),
        Shortcut("Próxima aba", Vk.CONTROL, Vk.TAB),
        Shortcut("Aba anterior", Vk.CONTROL, Vk.SHIFT, Vk.TAB),
        Shortcut("Tela cheia", Vk.F1 + 10),
        Shortcut("Zoom +", Vk.CONTROL, Vk.OEM_PLUS),
        Shortcut("Zoom −", Vk.CONTROL, Vk.OEM_MINUS),
        Shortcut("Zoom 100%", Vk.CONTROL, '0'.code),
    ),
    "Sistema" to listOf(
        Shortcut("Menu Iniciar", Vk.LWIN),
        Shortcut("Pesquisar", Vk.LWIN, 'S'.code),
        Shortcut("Executar", Vk.LWIN, 'R'.code),
        Shortcut("Explorador", Vk.LWIN, 'E'.code),
        Shortcut("Configurações", Vk.LWIN, 'I'.code),
        Shortcut("Gerenciador de Tarefas", Vk.CONTROL, Vk.SHIFT, Vk.ESCAPE),
        Shortcut("Recorte de tela", Vk.LWIN, Vk.SHIFT, 'S'.code),
        Shortcut("Print Screen", Vk.SNAPSHOT),
        Shortcut("Histórico de cópias", Vk.LWIN, 'V'.code),
        Shortcut("Emojis", Vk.LWIN, Vk.OEM_PERIOD),
        Shortcut("Notificações", Vk.LWIN, 'N'.code),
        Shortcut("Projetar (monitores)", Vk.LWIN, 'P'.code),
    ),
    "Mídia" to listOf(
        Shortcut("⏯ Tocar/pausar", Vk.MEDIA_PLAY_PAUSE),
        Shortcut("⏮ Anterior", Vk.MEDIA_PREV),
        Shortcut("⏭ Próxima", Vk.MEDIA_NEXT),
        Shortcut("🔇 Mudo", Vk.VOLUME_MUTE),
        Shortcut("🔉 Vol −", Vk.VOLUME_DOWN),
        Shortcut("🔊 Vol +", Vk.VOLUME_UP),
    ),
)

/** Atalhos da segunda linha da barra de teclas (os mais usados). */
private val favorites: List<Shortcut> = listOf(
    Shortcut("Copiar", Vk.CONTROL, 'C'.code),
    Shortcut("Colar", Vk.CONTROL, 'V'.code),
    Shortcut("Recortar", Vk.CONTROL, 'X'.code),
    Shortcut("Desfazer", Vk.CONTROL, 'Z'.code),
    Shortcut("Selec. tudo", Vk.CONTROL, 'A'.code),
    Shortcut("Salvar", Vk.CONTROL, 'S'.code),
    ALT_TAB,
    Shortcut("Fechar janela", Vk.MENU, Vk.F1 + 3),
    Shortcut("Área de trabalho", Vk.LWIN, 'D'.code),
    Shortcut("Executar", Vk.LWIN, 'R'.code),
)

private class PowerAction(val label: String, val title: String, val code: Int, val question: String)

private val powerActions = listOf(
    PowerAction("🔒 Bloquear o PC", "Bloquear o PC", RemoteProtocol.ACTION_LOCK,
        "Para voltar, você digita a senha ou o PIN do Windows pelo Zeus, com o \"Acesso antes do login\" ligado no Zeus do PC. Sem ele, alguém precisa desbloquear no próprio PC."),
    PowerAction("↻ Reiniciar", "Reiniciar o PC", RemoteProtocol.ACTION_RESTART,
        "O PC reinicia em 5 segundos. Com o \"Acesso antes do login\" ligado no Zeus do PC, o acesso volta já na tela de login. Sem ele, só depois que alguém entrar na conta do Windows."),
    PowerAction("⏻ Desligar", "Desligar o PC", RemoteProtocol.ACTION_SHUTDOWN,
        "O PC desliga em 5 segundos. Não dá para ligar de novo pelo Zeus."),
    PowerAction("Sair da conta", "Sair da conta do Windows", RemoteProtocol.ACTION_SIGN_OUT,
        "Os programas abertos no PC serão fechados (o que não foi salvo se perde)."),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteScreen(activity: RemoteActivity, session: AndroidViewerSession, ui: RemoteUiState, onPassword: (String) -> Unit, onExit: () -> Unit) {
    val context = LocalContext.current
    val settings = context.zeus.settings
    val state by session.viewer.state.collectAsState()
    val status by session.status.collectAsState()
    var touchMode by remember { mutableStateOf(TouchMode.of(settings.remoteTouchMode)) }
    fun changeTouch(m: TouchMode) {
        touchMode = m
        settings.remoteTouchMode = m.key
        Toast.makeText(context, m.hint, Toast.LENGTH_LONG).show()
    }
    var quality by remember { mutableStateOf(settings.remoteQuality) }
    var volumeKeys by remember { mutableStateOf(settings.remoteVolumeKeys) }
    var toolbar by ui::toolbar
    var keysBar by ui::keysBar
    var panel by ui::panel
    var nextRight by remember { mutableStateOf(false) }
    var waitingText by remember(session) { mutableStateOf(false) }
    var lastPcText by remember(session) { mutableStateOf<String?>(null) }
    var showText by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<PowerAction?>(null) }
    val mods = remember { mutableStateMapOf<Mods, ModState>() }
    var keyboard by remember { mutableStateOf<KeyboardCaptureView?>(null) }
    val viewport = ui.viewport
    val imeVisible = WindowInsets.isImeVisible
    var netTick by remember { mutableIntStateOf(0) }

    // Troca de rede no meio da sessão (Wi-Fi <-> dados móveis) reavalia a qualidade automática.
    DisposableEffect(Unit) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { main.post { netTick++ } }
            override fun onLost(network: Network) { main.post { netTick++ } }
        }
        runCatching { cm?.registerDefaultNetworkCallback(cb) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(cb) } }
    }

    // Qualidade: Wi-Fi com imagem cheia; dados móveis um pouco menor; economia bem menor. O PC ainda
    // baixa a qualidade sozinho enquanto a rede estiver congestionada.
    LaunchedEffect(quality, session, netTick) {
        val wanted = when {
            quality == "high" -> ViewerMsg.Config(1920, 1920, 80, 30)
            quality == "saver" -> ViewerMsg.Config(1280, 1280, 40, 12)
            RemoteActivity.onMobileData(context) -> ViewerMsg.Config(1600, 1600, 55, 24)
            else -> ViewerMsg.Config(1920, 1920, 70, 30)
        }
        if (wanted != session.viewer.config) session.viewer.config = wanted
    }

    fun send(m: ViewerMsg) = session.viewer.send(m)

    fun tapMod(m: Mods) {
        when (mods[m]) {
            null -> mods[m] = ModState.ONCE
            ModState.ONCE -> { mods[m] = ModState.LOCKED; send(ViewerMsg.Key(m.vk, true)) }
            ModState.LOCKED -> { mods.remove(m); send(ViewerMsg.Key(m.vk, false)) }
        }
    }

    fun clearOnce() = mods.filterValues { it == ModState.ONCE }.keys.toList().forEach { mods.remove(it) }

    fun sendKey(vk: Int) {
        val once = mods.filterValues { it == ModState.ONCE }.keys.toList()
        once.forEach { send(ViewerMsg.Key(it.vk, true)) }
        send(ViewerMsg.Key(vk, true))
        send(ViewerMsg.Key(vk, false))
        once.reversed().forEach { send(ViewerMsg.Key(it.vk, false)) }
        clearOnce()
    }

    fun combo(vararg vks: Int) {
        vks.forEach { send(ViewerMsg.Key(it, true)) }
        vks.reversed().forEach { send(ViewerMsg.Key(it, false)) }
        clearOnce()
    }

    /** Alt fica segurado: toque Tab para passar de janela e Alt para escolher. */
    fun altTab() {
        if (mods[Mods.ALT] != ModState.LOCKED) {
            mods[Mods.ALT] = ModState.LOCKED
            send(ViewerMsg.Key(Vk.MENU, true))
        }
        send(ViewerMsg.Key(Vk.TAB, true))
        send(ViewerMsg.Key(Vk.TAB, false))
        keysBar = true
    }

    fun shortcut(s: Shortcut) = if (s.altTab) altTab() else combo(*s.vks)

    fun sendText(text: String) {
        if (mods.isEmpty()) { send(ViewerMsg.Text(text)); return }
        // Com Ctrl/Alt/Win marcados, letras e números viram atalhos (Ctrl+C, Win+R...).
        for (c in text) {
            val vk = when (c) {
                in 'a'..'z' -> c.uppercaseChar().code
                in 'A'..'Z', in '0'..'9' -> c.code
                ' ' -> Vk.SPACE
                else -> null
            }
            if (vk != null) sendKey(vk) else send(ViewerMsg.Text(c.toString()))
        }
    }

    fun goBack() {
        combo(Vk.MENU, Vk.LEFT)
        if (!settings.remoteBackHintShown) {
            settings.remoteBackHintShown = true
            Toast.makeText(context, "O Voltar do celular volta no PC (pasta ou página anterior). Para sair do acesso, toque em ✕ Sair.", Toast.LENGTH_LONG).show()
        }
    }

    val connected = state is RemoteViewer.State.Connected

    // Quando a conexão cai, o PC solta as teclas presas: a barra acompanha.
    LaunchedEffect(connected) { if (!connected) mods.clear() }

    // Botão/gesto Voltar do celular: fecha o painel aberto ou volta no PC (Alt+←), sem sair do acesso.
    BackHandler(enabled = connected) {
        when {
            panel != Panel.NONE -> panel = Panel.NONE
            keysBar -> keysBar = false
            else -> goBack()
        }
    }

    // Ao sair, solta no PC o que ficou preso.
    DisposableEffect(session) {
        onDispose { mods.filterValues { it == ModState.LOCKED }.keys.forEach { send(ViewerMsg.Key(it.vk, false)) } }
    }

    // Microfone do celular no PC. Sair do app ou perder a conexão desliga; só volta a ligar na mesma sessão.
    var micOn by remember { mutableStateOf(false) }
    var micLive by remember { mutableStateOf(false) }
    val micGate = remember { Mutex() }
    var micLevel by remember { mutableFloatStateOf(0f) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) micOn = true
        else Toast.makeText(context, "Sem a permissão do microfone o PC não ouve o celular. Dá para liberar em Configurações do Android → Apps → Zeus → Permissões.", Toast.LENGTH_LONG).show()
    }
    fun toggleMic() {
        when {
            micOn -> micOn = false
            context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED -> micOn = true
            else -> askMic.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(micOn, connected) {
        if (!micOn || !connected) return@LaunchedEffect
        // Desligar e ligar rápido: espera o anterior terminar, senão o "desligar" dele chegaria por último.
        micGate.withLock {
            session.mic.value = null
            send(ViewerMsg.Mic(true))
            try {
                // Um "desligado" sem motivo é a resposta atrasada de quando desligou antes.
                val answer = withTimeoutOrNull(6_000) { session.mic.first { it != null && (it.on || it.error != null) } }
                if (answer == null || !answer.on) {
                    micOn = false
                    Toast.makeText(context, answer?.error ?: "O PC não respondeu. Atualize o Zeus do PC para a versão 2.4.0 ou mais nova.", Toast.LENGTH_LONG).show()
                    return@withLock
                }
                micLive = true
                val job = coroutineContext[Job]
                val failure = withContext(Dispatchers.IO) {
                    runCatching { MicStream.run(session.viewer, keep = { job?.isActive != false }, onLevel = { micLevel = it }) }.exceptionOrNull()
                }
                if (failure != null) {
                    micOn = false
                    Toast.makeText(context, "Não foi possível usar o microfone do celular: ${failure.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                micLive = false
                micLevel = 0f
                send(ViewerMsg.Mic(false))
            }
        }
    }

    // Gamepad: o PC cria um controle de Xbox e só então a tela gira. Perder a conexão desconecta o
    // controle no PC (nada fica apertado) e, ao voltar, ele é religado.
    var padLive by remember { mutableStateOf(false) }
    var padError by remember { mutableStateOf<String?>(null) }
    var padState by remember { mutableStateOf(PadState.NEUTRAL) }
    val padGate = remember { Mutex() }
    LaunchedEffect(ui.gamepadWanted, connected) {
        if (!ui.gamepadWanted) { ui.gamepadShown = false; return@LaunchedEffect }
        if (!connected) return@LaunchedEffect
        padGate.withLock {
            session.pad.value = null
            send(ViewerMsg.Gamepad(true))
            try {
                val answer = withTimeoutOrNull(8_000) { session.pad.first { it != null && (it.on || it.error != null) } }
                if (answer == null || !answer.on) {
                    ui.gamepadWanted = false
                    padError = answer?.error ?: "O PC não respondeu. Atualize o Zeus do PC para a versão 2.5.0 ou mais nova."
                    return@withLock
                }
                keyboard?.hide()
                keysBar = false
                panel = Panel.NONE
                viewport.reset()
                ui.gamepadShown = true
                padLive = true
                // Repete enquanto algo está apertado: se parar de chegar, o PC solta tudo sozinho.
                while (true) { delay(300); if (padState != PadState.NEUTRAL) send(ViewerMsg.PadInput(padState)) }
            } finally {
                padLive = false
                padState = PadState.NEUTRAL
                send(ViewerMsg.Gamepad(false))
            }
        }
    }
    LaunchedEffect(ui.gamepadShown) {
        activity.requestedOrientation =
            if (ui.gamepadShown) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
    }
    // Um Voltar sem querer (gesto na borda) não pode desligar o controle no meio do teste.
    var padBackAt by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = ui.gamepadShown && state !is RemoteViewer.State.Failed) {
        val now = SystemClock.uptimeMillis()
        if (now - padBackAt < 2_500) ui.gamepadWanted = false
        else { padBackAt = now; Toast.makeText(context, "Volte de novo para sair do gamepad", Toast.LENGTH_SHORT).show() }
    }

    // Área de transferência do celular -> PC enquanto a tela está aberta.
    DisposableEffect(session) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
            if (!text.isNullOrEmpty() && text != session.clipboardFromHost) send(ViewerMsg.Clipboard(text))
        }
        cm?.addPrimaryClipChangedListener(listener)
        onDispose { cm?.removePrimaryClipChangedListener(listener) }
    }

    // Enquanto o acesso está aberto, o que este PC mandar (Baixar no gerenciador de arquivos) entra sem perguntar.
    val hostId = session.viewer.hostId
    DisposableEffect(hostId, connected) {
        if (connected && hostId != null) settings.remoteTrust = settings.remoteTrust + hostId
        onDispose { if (hostId != null) settings.remoteTrust = settings.remoteTrust - hostId }
    }

    // Avisos do PC ("Enviando 3 itens…", "Aberto no PC").
    LaunchedEffect(session) {
        session.notices.collect { waitingText = false; Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    LaunchedEffect(session) {
        session.clipboardTexts.collect {
            lastPcText = it
            if (waitingText) {
                waitingText = false
                Toast.makeText(context, "Texto copiado para o celular", Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(waitingText) {
        if (waitingText) {
            delay(6_000)
            waitingText = false
            Toast.makeText(context, "O PC não respondeu. Confira se o Zeus do PC está na versão 2.2.0 ou mais nova.", Toast.LENGTH_LONG).show()
        }
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) ui.pendingUpload = PendingUpload(ui.uploadDir, uris)
    }

    // Escolher arquivos tira o Zeus da frente e derruba a conexão, e o PC esquece a pasta de destino:
    // espera reconectar, informa a pasta de novo e só então envia.
    LaunchedEffect(connected, ui.pendingUpload) {
        val up = ui.pendingUpload ?: return@LaunchedEffect
        val id = session.viewer.hostId
        if (!connected || id == null) return@LaunchedEffect
        ui.pendingUpload = null
        send(ViewerMsg.UploadTo(up.dir))
        val settleMs = session.viewer.rtt.value.toLong().coerceIn(0L, 2000L) + 400L
        val peer = Peer(id, activity.peerName, Platforms.WINDOWS, activity.host, activity.port)
        Thread {
            runCatching {
                Thread.sleep(settleMs) // a pasta precisa chegar antes do primeiro arquivo
                val prepared = SendPreparer.fromUris(context, up.uris)
                if (prepared.sources.isEmpty()) prepared.cleanup() else context.zeus.node.send(peer, prepared.sources) { prepared.cleanup() }
            }
        }.start()
        Toast.makeText(context, "Enviando para ${activity.peerName}…", Toast.LENGTH_SHORT).show()
    }

    fun phoneText(use: (String) -> Unit) {
        val text = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
        when {
            text.isNullOrEmpty() -> Toast.makeText(context, "Nada copiado no celular", Toast.LENGTH_SHORT).show()
            text.length > RemoteProtocol.MAX_TEXT / 4 -> Toast.makeText(context, "O texto copiado é grande demais", Toast.LENGTH_SHORT).show()
            else -> use(text)
        }
    }

    fun togglePanel(p: Panel) {
        panel = if (panel == p) Panel.NONE else p
        if (panel == Panel.MOUSE) keysBar = false // os dois juntos espremem a imagem do PC
    }

    /** [dir] = pasta do PC onde os arquivos vão cair ("" = pasta de recebidos do PC). */
    fun upload(dir: String) {
        ui.uploadDir = dir
        pickFiles.launch(arrayOf("*/*"))
    }

    Box(Modifier.fillMaxSize().imePadding()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                RemoteView(session, touchMode, viewport, tapButton = {
                    if (nextRight) { nextRight = false; RemoteProtocol.BTN_RIGHT } else RemoteProtocol.BTN_LEFT
                })
                AndroidView(
                    factory = { ctx -> KeyboardCaptureView(ctx, onText = { sendText(it) }, onKey = { sendKey(it) }).also { keyboard = it } },
                    modifier = Modifier.size(1.dp),
                )
                val st = state
                when {
                    st is RemoteViewer.State.Failed -> FailedPanel(st, activity.peerName, onPassword, onRetry = { activity.reconnect() }, onExit = onExit)
                    st !is RemoteViewer.State.Connected -> ConnectingPanel(st, activity.peerName)
                    status != null -> Text(
                        status!!.message, color = Color.White, textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp).background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(16.dp),
                    )
                }
                if (micOn && connected) {
                    Row(
                        Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xE6151B2E))
                            .clickable { micOn = false }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(if (micLive) "🎤 O PC está ouvindo" else "🎤 Ligando…", color = Color.White, fontSize = 12.sp)
                        Box(Modifier.width(56.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF2A3350))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(micLevel).background(Gold))
                        }
                        Text("✕", color = Muted, fontSize = 12.sp)
                    }
                }
                if (nextRight && connected) {
                    Text(
                        "Próximo toque = botão direito", color = Color.Black, fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp).background(Gold, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            if (connected && panel == Panel.MOUSE) {
                MousePanel(
                    touchMode = touchMode, nextRight = nextRight,
                    onTouchMode = { changeTouch(it) },
                    onNextRight = { nextRight = !nextRight },
                    onButton = { b, down -> send(ViewerMsg.MouseButton(b, down)) },
                    onWheel = { send(ViewerMsg.Wheel(0, it)) },
                )
            }
            if (connected && panel == Panel.SHORTCUTS) {
                ShortcutsPanel(
                    onShortcut = { shortcut(it) },
                    onText = { showText = true },
                    onPower = { confirm = it },
                    onClose = { panel = Panel.NONE },
                )
            }
            if (connected && panel == Panel.TEXT) {
                TextPanel(
                    waiting = waitingText, lastPcText = lastPcText,
                    onCopySelection = { waitingText = true; send(ViewerMsg.GetClipboard(copyFirst = true)) },
                    onGetCopied = { waitingText = true; send(ViewerMsg.GetClipboard(copyFirst = false)) },
                    onPaste = { phoneText { send(ViewerMsg.PasteText(it)) } },
                    onType = { phoneText { send(ViewerMsg.Text(it)) } },
                    onWrite = { showText = true },
                )
            }
            if (connected && (keysBar || imeVisible)) {
                KeysBar(
                    mods = mods, compact = panel == Panel.MOUSE,
                    onMod = { tapMod(it) },
                    onKey = { sendKey(it) },
                    onShortcut = { shortcut(it) },
                    onClose = { keysBar = false; keyboard?.hide() },
                )
            }
        }

        if (connected && panel == Panel.FILES) {
            RemoteFilesPanel(session, onUpload = { upload(it) }, onClose = { panel = Panel.NONE })
        }

        if (ui.gamepadShown) {
            if (state !is RemoteViewer.State.Failed) {
                val view = LocalView.current
                val density = LocalDensity.current
                val dir = LocalLayoutDirection.current
                val edge = WindowInsets.displayCutout.union(WindowInsets(left = 8.dp, top = 4.dp, right = 8.dp, bottom = 4.dp))
                val (el, et, er, eb) = listOf(edge.getLeft(density, dir), edge.getTop(density), edge.getRight(density, dir), edge.getBottom(density)).map { it.toFloat() }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val layout = remember(constraints, density, el, et, er, eb) {
                        PadLayout(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), density.density, el, et, er, eb)
                    }
                    GamepadOverlay(
                        layout,
                        onState = { padState = it; if (padLive) send(ViewerMsg.PadInput(it)) },
                        onPress = { view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP) },
                        onExit = { ui.gamepadWanted = false },
                    )
                }
            }
        } else if (toolbar && panel != Panel.FILES) {
            Hud(
                session = session, touchMode = touchMode, quality = quality, volumeKeys = volumeKeys,
                zoomed = viewport.zoom > 1.01f, panel = panel, keyboardOpen = imeVisible, micOn = micOn && connected,
                onExit = onExit,
                onBack = { goBack() },
                onKeyboard = { if (imeVisible) keyboard?.hide() else { keyboard?.show(); keysBar = true } },
                onMic = { if (connected) toggleMic() },
                padStarting = ui.gamepadWanted,
                onGamepad = { if (connected) ui.gamepadWanted = !ui.gamepadWanted },
                onPanel = { togglePanel(it) },
                onFit = { viewport.reset() },
                onTouchMode = { changeTouch(it) },
                onQuality = { quality = it; settings.remoteQuality = it },
                onVolumeKeys = { volumeKeys = it; settings.remoteVolumeKeys = it },
                onKeys = { keysBar = !keysBar },
                onText = { showText = true },
                onScreenshot = { session.saveScreenshot() },
                onSendFiles = { upload("") },
                onHide = { toolbar = false },
            )
        } else {
            Text(
                "☰", color = Color.White, fontSize = 20.sp,
                modifier = Modifier.align(Alignment.TopEnd).screenEdgePadding()
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xAA151B2E))
                    .clickable { toolbar = true }.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }

    padError?.let { msg ->
        AlertDialog(
            onDismissRequest = { padError = null },
            title = { Text("Gamepad") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { padError = null }) { Text("OK") } },
        )
    }

    if (showText) {
        SendTextDialog(
            onSend = { text, enter ->
                showText = false
                if (text.isNotEmpty()) send(ViewerMsg.Text(text))
                if (enter) combo(Vk.RETURN)
            },
            onDismiss = { showText = false },
        )
    }
    confirm?.let { a ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("${a.title} (${activity.peerName})?") },
            text = { Text(a.question) },
            confirmButton = { Button(onClick = { confirm = null; send(ViewerMsg.Action(a.code)) }) { Text("Confirmar") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun HudButton(glyph: String, label: String, active: Boolean = false, color: Color = Color.White, onClick: () -> Unit) {
    val tint = if (active) Gold else color
    Column(
        Modifier.clip(RoundedCornerShape(10.dp))
            .background(if (active) Color(0x33FFC531) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(glyph, color = tint, fontSize = 17.sp)
        Text(label, color = if (active) Gold else Color(0xFFB8C0D8), fontSize = 10.sp, maxLines = 1)
    }
}

/** Barra de cima: as ações mais usadas à mão, o resto em Mais. */
@Composable
private fun Hud(
    session: AndroidViewerSession,
    touchMode: TouchMode,
    quality: String,
    volumeKeys: Boolean,
    zoomed: Boolean,
    panel: Panel,
    keyboardOpen: Boolean,
    micOn: Boolean,
    onExit: () -> Unit,
    onBack: () -> Unit,
    onKeyboard: () -> Unit,
    onMic: () -> Unit,
    padStarting: Boolean,
    onGamepad: () -> Unit,
    onPanel: (Panel) -> Unit,
    onFit: () -> Unit,
    onTouchMode: (TouchMode) -> Unit,
    onQuality: (String) -> Unit,
    onVolumeKeys: (Boolean) -> Unit,
    onKeys: () -> Unit,
    onText: () -> Unit,
    onScreenshot: () -> Unit,
    onSendFiles: () -> Unit,
    onHide: () -> Unit,
) {
    val info by session.info.collectAsState()
    val rtt by session.viewer.rtt.collectAsState()
    val bps by session.bytesPerSecond.collectAsState()
    var more by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Color(0xE6151B2E)).screenEdgePadding().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Em telas estreitas (ou com letra grande) os botões rolam para o lado; Mais fica sempre à vista.
        // A borda some aos poucos quando há mais botões, em vez de cortar uma letra no meio.
        val scroll = rememberScrollState()
        Row(
            Modifier.weight(1f).drawWithContent {
                drawContent()
                val w = 26.dp.toPx()
                val bar = Color(0xFF151B2E)
                if (scroll.canScrollForward) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, bar), size.width - w, size.width), Offset(size.width - w, 0f))
                if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(bar, Color.Transparent), 0f, w), size = androidx.compose.ui.geometry.Size(w, size.height))
            }.horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        HudButton("✕", "Sair", color = Bad, onClick = onExit)
        HudButton("←", "Voltar", onClick = onBack)
        HudButton("⌨", "Teclado", active = keyboardOpen, onClick = onKeyboard)
        HudButton("🎤", if (micOn) "Ligado" else "Microfone", active = micOn, onClick = onMic)
        // Alterna entre os dois jeitos de mover o ponteiro; o rótulo mostra o que está valendo.
        HudButton(if (touchMode == TouchMode.PAD) "↔" else "👆", if (touchMode == TouchMode.PAD) "Touchpad" else "Dedo") {
            onTouchMode(if (touchMode == TouchMode.PAD) TouchMode.FOLLOW else TouchMode.PAD)
        }
        HudButton("🖱", "Mouse", active = panel == Panel.MOUSE) { onPanel(Panel.MOUSE) }
        HudButton("🎮", if (padStarting) "Ligando…" else "Gamepad", active = padStarting, onClick = onGamepad)
        HudButton("⚡", "Atalhos", active = panel == Panel.SHORTCUTS) { onPanel(Panel.SHORTCUTS) }
        HudButton("📋", "Texto", active = panel == Panel.TEXT) { onPanel(Panel.TEXT) }
        HudButton("📷", "Print", onClick = onScreenshot)
        HudButton("📁", "Arquivos", active = panel == Panel.FILES) { onPanel(Panel.FILES) }
        }
        if (zoomed) HudButton("⤢", "Ajustar", onClick = onFit)
        Box {
            HudButton("⋮", "Mais") { more = true }
            DropdownMenu(more, onDismissRequest = { more = false }) {
                DropdownMenuItem(
                    text = { Text(buildString { if (rtt >= 0) append("Atraso $rtt ms · "); append(Format.speed(bps.toDouble())) }, color = Muted, fontSize = 12.sp) },
                    onClick = {}, enabled = false,
                )
                TouchMode.entries.forEach { m ->
                    DropdownMenuItem(text = { Text("Toque: ${m.label}" + if (m == touchMode) " ✓" else "") }, onClick = { more = false; onTouchMode(m) })
                }
                DropdownMenuItem(text = { Text("Usar o microfone do celular no PC" + if (micOn) " ✓" else "") }, onClick = { more = false; onMic() })
                DropdownMenuItem(text = { Text("Gamepad (controle de Xbox no PC)") }, onClick = { more = false; onGamepad() })
                DropdownMenuItem(text = { Text("Digitar ou ditar um texto") }, onClick = { more = false; onText() })
                DropdownMenuItem(text = { Text("Copiar e colar texto (PC ↔ celular)") }, onClick = { more = false; onPanel(Panel.TEXT) })
                DropdownMenuItem(text = { Text("Print da tela do PC (salva no celular)") }, onClick = { more = false; onScreenshot() })
                DropdownMenuItem(text = { Text("Teclas especiais (Ctrl, Alt, F1…)") }, onClick = { more = false; onKeys() })
                DropdownMenuItem(text = { Text("Arquivos do PC (baixar, abrir, enviar)") }, onClick = { more = false; onPanel(Panel.FILES) })
                DropdownMenuItem(text = { Text("Enviar arquivos para a pasta de recebidos do PC") }, onClick = { more = false; onSendFiles() })
                val screens = info?.screens.orEmpty()
                if (screens.size > 1) screens.forEach { s ->
                    DropdownMenuItem(text = { Text("Ver ${s.name}" + if (s.index == info?.current) " ✓" else "") }, onClick = { more = false; session.viewer.send(ViewerMsg.SelectScreen(s.index)) })
                }
                listOf("auto" to "Qualidade automática", "high" to "Melhor qualidade", "saver" to "Economia de dados").forEach { (k, label) ->
                    DropdownMenuItem(text = { Text(label + if (quality == k) " ✓" else "") }, onClick = { more = false; onQuality(k) })
                }
                DropdownMenuItem(text = { Text("Volume do celular controla o PC" + if (volumeKeys) " ✓" else "") }, onClick = { more = false; onVolumeKeys(!volumeKeys) })
                DropdownMenuItem(text = { Text("Esconder esta barra") }, onClick = { more = false; onHide() })
            }
        }
    }
}

/** Texto entre os aparelhos: copiar do PC para o celular e colar o do celular em qualquer campo do PC. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextPanel(
    waiting: Boolean,
    lastPcText: String?,
    onCopySelection: () -> Unit,
    onGetCopied: () -> Unit,
    onPaste: () -> Unit,
    onType: () -> Unit,
    onWrite: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF151B2E)).heightIn(max = 330.dp).verticalScroll(rememberScrollState()).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Do PC para o celular", color = Gold, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyChip("Copiar o selecionado no PC") { onCopySelection() }
            KeyChip("Pegar o que já foi copiado") { onGetCopied() }
        }
        Text(
            when {
                waiting -> "Pedindo ao PC…"
                lastPcText != null -> "No celular: " + lastPcText.take(300)
                else -> "Selecione um texto no PC e toque em Copiar. Depois é só colar em qualquer app do celular."
            },
            color = if (lastPcText != null && !waiting) Color.White else Muted, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        Text("Do celular para o PC", color = Gold, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyChip("Colar no PC") { onPaste() }
            KeyChip("Digitar no PC") { onType() }
            KeyChip("Escrever ou ditar…") { onWrite() }
        }
        Text(
            "Antes, clique no campo do PC onde o texto vai entrar. Use Digitar se o programa não aceitar colar (no Digitar, cada linha nova vira um Enter).",
            color = Muted, fontSize = 12.sp,
        )
    }
}

/** Botão que segura enquanto o dedo está nele (para arrastar segurando o botão do mouse). */
@Composable
private fun HoldButton(label: String, modifier: Modifier, onPress: (Boolean) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (pressed) Gold else Color(0xFF232B45))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    pressed = true
                    onPress(true)
                    tryAwaitRelease()
                    onPress(false)
                    pressed = false
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (pressed) Color.Black else Color.White, fontSize = 14.sp)
    }
}

@Composable
private fun MousePanel(
    touchMode: TouchMode,
    nextRight: Boolean,
    onTouchMode: (TouchMode) -> Unit,
    onNextRight: () -> Unit,
    onButton: (Int, Boolean) -> Unit,
    onWheel: (Int) -> Unit,
) {
    // Compacto para sobrar tela: duas linhas em pé, uma só com o celular deitado.
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color(0xFF151B2E)).padding(horizontal = 8.dp, vertical = 5.dp)) {
        val wide = maxWidth >= 600.dp
        val buttons: @Composable RowScope.() -> Unit = {
            HoldButton("Esquerdo", Modifier.weight(1.5f).fillMaxHeight()) { onButton(RemoteProtocol.BTN_LEFT, it) }
            HoldButton("▲", Modifier.weight(0.7f).fillMaxHeight()) { if (it) onWheel(120) }
            HoldButton("Meio", Modifier.weight(0.9f).fillMaxHeight()) { onButton(RemoteProtocol.BTN_MIDDLE, it) }
            HoldButton("▼", Modifier.weight(0.7f).fillMaxHeight()) { if (it) onWheel(-120) }
            HoldButton("Direito", Modifier.weight(1.5f).fillMaxHeight()) { onButton(RemoteProtocol.BTN_RIGHT, it) }
        }
        val options: @Composable RowScope.() -> Unit = {
            PanelOption("Clique duplo", false, Modifier.weight(1f)) {
                repeat(2) { onButton(RemoteProtocol.BTN_LEFT, true); onButton(RemoteProtocol.BTN_LEFT, false) }
            }
            PanelOption("Tocar = direito", nextRight, Modifier.weight(1.15f)) { onNextRight() }
            PanelOption("Modo: ${touchMode.short}", false, Modifier.weight(1.15f)) { onTouchMode(TouchMode.entries[(touchMode.ordinal + 1) % TouchMode.entries.size]) }
        }
        if (wide) {
            Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { buttons(); options() }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth().height(46.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), content = buttons)
                Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), content = options)
            }
        }
    }
}

/** Opção que divide a linha por igual e nunca sai da tela. */
@Composable
private fun PanelOption(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier.fillMaxHeight().clip(shape).background(if (active) Gold else Color(0xFF1C2338))
            .border(1.dp, if (active) Gold else Color(0xFF35406A), shape)
            .clickable(onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) Color.Black else Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutsPanel(onShortcut: (Shortcut) -> Unit, onText: () -> Unit, onPower: (PowerAction) -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = 330.dp).background(Color(0xFF151B2E))
            .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Atalhos", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            KeyChip("✎ Digitar texto") { onText() }
            KeyChip("✕") { onClose() }
        }
        catalog.forEach { (title, items) ->
            Text(title, color = Muted, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach { s -> KeyChip(s.label) { onShortcut(s) } }
            }
        }
        Text("Energia", color = Muted, fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            powerActions.forEach { a -> KeyChip(a.label) { onPower(a) } }
        }
        Text("Ctrl+Alt+Del não pode ser enviado por nenhum app; use o Gerenciador de Tarefas.", color = Muted, fontSize = 11.sp)
    }
}

/** Texto digitado ou ditado (microfone do teclado) no celular, enviado de uma vez. */
@Composable
private fun SendTextDialog(onSend: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var enter by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enviar texto para o PC") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Digite ou dite pelo microfone do teclado. O texto é digitado onde estiver o cursor no PC.", fontSize = 13.sp)
                OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { enter = !enter }) {
                    Checkbox(checked = enter, onCheckedChange = { enter = it })
                    Text("Apertar Enter no final")
                }
            }
        },
        confirmButton = { Button(onClick = { onSend(text, enter) }, enabled = text.isNotEmpty() || enter) { Text("Enviar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private val keys: List<Pair<String, Int>> = listOf(
    "Esc" to Vk.ESCAPE, "Tab" to Vk.TAB, "Enter" to Vk.RETURN, "⌫" to Vk.BACK, "Del" to Vk.DELETE,
    "←" to Vk.LEFT, "↑" to Vk.UP, "↓" to Vk.DOWN, "→" to Vk.RIGHT,
    "Home" to Vk.HOME, "End" to Vk.END, "PgUp" to Vk.PRIOR, "PgDn" to Vk.NEXT, "Ins" to Vk.INSERT, "PrtSc" to Vk.SNAPSHOT,
) + (1..12).map { "F$it" to Vk.F1 + it - 1 }

/**
 * Barra de teclas em duas linhas: modificadores e teclas especiais em cima, atalhos embaixo.
 * Ctrl/Alt/Shift/Win: um toque vale para a próxima tecla, dois toques prendem (segurado no PC).
 */
@Composable
private fun KeysBar(
    mods: Map<Mods, ModState>,
    compact: Boolean,
    onMod: (Mods) -> Unit,
    onKey: (Int) -> Unit,
    onShortcut: (Shortcut) -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF151B2E)).padding(vertical = 3.dp)) {
        if (mods.isNotEmpty()) {
            val locked = mods.filterValues { it == ModState.LOCKED }.keys.joinToString("+") { it.label }
            val once = mods.filterValues { it == ModState.ONCE }.keys.joinToString("+") { it.label }
            Text(
                listOfNotNull(
                    once.takeIf { it.isNotEmpty() }?.let { "$it na próxima tecla (toque de novo para prender)" },
                    locked.takeIf { it.isNotEmpty() }?.let { "$it preso (toque para soltar)" },
                ).joinToString(" · "),
                color = Gold, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (compact) KeyChip("✕") { onClose() }
            Mods.entries.forEach { m -> KeyChip(m.label, mods[m]) { onMod(m) } }
            Spacer(Modifier.width(6.dp))
            keys.forEach { (label, vk) -> KeyChip(label) { onKey(vk) } }
        }
        if (!compact) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KeyChip("✕") { onClose() }
            favorites.forEach { s -> KeyChip(s.label) { onShortcut(s) } }
        }
    }
}

@Composable
internal fun KeyChip(label: String, state: ModState? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val bg = when (state) { ModState.LOCKED -> Gold; ModState.ONCE -> Color(0xFF3A3220); null -> Color(0xFF232B45) }
    val fg = when (state) { ModState.LOCKED -> Color.Black; ModState.ONCE -> Gold; null -> Color.White }
    Text(
        label, color = fg, fontSize = 13.sp,
        modifier = Modifier.clip(shape).background(bg)
            .then(if (state == ModState.ONCE) Modifier.border(1.dp, Gold, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp),
    )
}

private fun centroid(ps: List<PointerInputChange>) =
    Offset(ps.map { it.position.x }.average().toFloat(), ps.map { it.position.y }.average().toFloat())

private fun span(ps: List<PointerInputChange>) =
    hypot(ps[0].position.x - ps[1].position.x, ps[0].position.y - ps[1].position.y)

/**
 * A imagem do PC com os gestos.
 * [TouchMode.FOLLOW]: o ponteiro vai para onde o dedo toca e anda junto dele; toque = clique,
 * tocar e em seguida arrastar = arrastar segurando. [TouchMode.DIRECT]: igual, mas arrastar já segura
 * o botão. [TouchMode.PAD]: touchpad, o dedo empurra o ponteiro a partir de onde ele está.
 * Em todos: segurar ou dois dedos tocando = botão direito, três = meio; pinça = zoom no ponto dos
 * dedos (arrastando os dois dedos junto move a imagem); dois dedos arrastando = rolar, com inércia
 * (fora do touchpad, com zoom, move a imagem).
 */
@Composable
private fun RemoteView(session: AndroidViewerSession, touchMode: TouchMode, vp: Viewport, tapButton: () -> Int) {
    val version by session.frameVersion.collectAsState()
    val hostCursor by session.cursor.collectAsState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    // Cursor local (pixels da imagem do PC), para o touchpad responder sem esperar a rede.
    var cursor by remember { mutableStateOf(Offset(-1f, -1f)) }
    var touching by remember { mutableStateOf(false) }
    var lastTapUp by remember { mutableLongStateOf(0L) }
    val wheelAcc = remember { FloatArray(2) }

    var localAt by remember { mutableLongStateOf(0L) }

    // As posições que voltam do PC chegam atrasadas: logo depois de um toque elas ainda são de antes
    // dele e puxariam o cursor para trás. Espera a rede assentar e só então confere com o PC.
    LaunchedEffect(hostCursor, touching) {
        val c = hostCursor ?: return@LaunchedEffect
        if (cursor.x >= 0) {
            if (touching) return@LaunchedEffect
            val settle = (session.viewer.rtt.value * 2L + 200L).coerceIn(300L, 1500L)
            delay((localAt + settle - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        }
        cursor = Offset(c.x.toFloat(), c.y.toFloat())
    }

    fun frameSize(): IntSize? = session.frame?.let { IntSize(it.width, it.height) }
    fun moveTo(p: Offset) {
        cursor = p
        localAt = SystemClock.uptimeMillis()
        session.viewer.send(ViewerMsg.MouseMove(p.x.toInt(), p.y.toInt()))
    }
    fun click(button: Int) {
        session.viewer.send(ViewerMsg.MouseButton(button, true))
        session.viewer.send(ViewerMsg.MouseButton(button, false))
    }
    /** Rolagem natural: 40 dp de dedo = um "dente" da roda (120). */
    fun scrollBy(d: Offset) {
        wheelAcc[0] += -d.x / density * 3f
        wheelAcc[1] += d.y / density * 3f
        val wx = wheelAcc[0].toInt().takeIf { abs(it) >= 20 } ?: 0
        val wy = wheelAcc[1].toInt().takeIf { abs(it) >= 20 } ?: 0
        if (wx != 0 || wy != 0) {
            session.viewer.send(ViewerMsg.Wheel(wx, wy))
            wheelAcc[0] -= wx
            wheelAcc[1] -= wy
        }
    }

    Canvas(
        Modifier.fillMaxSize().onSizeChanged { vp.view = it }.pointerInput(touchMode) { gestures(touchMode, vp, haptic, density, ::frameSize, ::moveTo, ::click, { b, down -> session.viewer.send(ViewerMsg.MouseButton(b, down)) }, tapButton, ::scrollBy, { cursor }, { touching = it }, { lastTapUp }, { lastTapUp = it }) },
    ) {
        @Suppress("UNUSED_EXPRESSION") version
        val img = session.frameImage ?: return@Canvas
        val f = IntSize(img.width, img.height)
        val s = vp.scale(f)
        val o = vp.originOf(f)
        drawImage(
            img,
            srcOffset = IntOffset.Zero, srcSize = f,
            dstOffset = IntOffset(o.x.toInt(), o.y.toInt()),
            dstSize = IntSize((f.width * s).toInt().coerceAtLeast(1), (f.height * s).toInt().coerceAtLeast(1)),
            filterQuality = if (s < 1f) FilterQuality.Medium else FilterQuality.Low,
        )
        // Cursor na posição local (fora do touchpad, a ponta da seta fica exatamente sob o dedo, sem esperar
        // a rede), com contorno para aparecer em qualquer fundo.
        val c = cursor.takeIf { it.x >= 0 }
        if (c != null && (touchMode == TouchMode.PAD || touching || hostCursor?.visible != false)) {
            val k = 22.dp.toPx() / 30f
            translate(o.x + c.x * s, o.y + c.y * s) {
                if (hostCursor?.shape == RemoteProtocol.CURSOR_TEXT) {
                    val h = 11f * k
                    val w = 4f * k
                    for ((color, width) in listOf(Color.Black to 4.5f * k, Color.White to 2f * k)) {
                        drawLine(color, Offset(0f, -h), Offset(0f, h), width, StrokeCap.Round)
                        drawLine(color, Offset(-w, -h), Offset(w, -h), width, StrokeCap.Round)
                        drawLine(color, Offset(-w, h), Offset(w, h), width, StrokeCap.Round)
                    }
                } else {
                    scale(k, pivot = Offset.Zero) {
                        val arrow = Path().apply {
                            moveTo(0f, 0f); lineTo(0f, 26f); lineTo(7f, 19f); lineTo(12f, 30f); lineTo(16f, 28f); lineTo(11f, 18f); lineTo(20f, 18f); close()
                        }
                        drawPath(arrow, Color.Black, style = Stroke(4f))
                        drawPath(arrow, Color.White)
                        drawPath(arrow, Color.Black, style = Stroke(1.5f))
                    }
                }
            }
        }
    }
}

private suspend fun PointerInputScope.gestures(
    touchMode: TouchMode,
    vp: Viewport,
    haptic: androidx.compose.ui.hapticfeedback.HapticFeedback,
    density: Float,
    frameSize: () -> IntSize?,
    moveTo: (Offset) -> Unit,
    click: (Int) -> Unit,
    button: (Int, Boolean) -> Unit,
    tapButton: () -> Int,
    scrollBy: (Offset) -> Unit,
    cursor: () -> Offset,
    setTouching: (Boolean) -> Unit,
    lastTapUp: () -> Long,
    setLastTapUp: (Long) -> Unit,
) = coroutineScope {
    val slop = viewConfiguration.touchSlop
    val atFinger = touchMode != TouchMode.PAD
    var lastTapPos = Offset.Zero
    var fling: Job? = null
    awaitPointerEventScope {
        while (true) {
            var ev = awaitPointerEvent()
            val first = ev.changes.firstOrNull { it.pressed && !it.previousPressed } ?: continue
            fling?.cancel()
            val f = frameSize() ?: continue
            setTouching(true)
            val downAt = first.uptimeMillis
            val start = first.position
            var moved = false
            var maxFingers = 1
            var longDone = false
            var dragging = false
            // Dois dedos: 0 = ainda decidindo, 1 = pinça (zoom), 2 = rolar, 3 = mover a imagem.
            var mode = 0
            var startSpan = 0f
            var startCentroid = Offset.Zero
            var lastSpan = 0f
            var lastCentroid = Offset.Zero
            val tracker = VelocityTracker()
            // Segundo toque no mesmo lugar: mantém o ponteiro no ponto do primeiro, senão o Windows não
            // reconhece o clique duplo (o dedo nunca cai no mesmo pixel).
            val again = downAt - lastTapUp() < 350 && (!atFinger || (start - lastTapPos).getDistance() < 16f * density)
            val tapThenDrag = touchMode != TouchMode.DIRECT && again
            // Tocar nas faixas pretas em volta da imagem não vira clique na borda do PC.
            val inside = !atFinger || vp.contains(start, f, 12f * density)
            if (atFinger && inside && !again) moveTo(vp.toFrame(start, f))

            while (true) {
                val next = withTimeoutOrNull(50) { awaitPointerEvent() }
                if (next == null) {
                    // Segurar sem mexer = botão direito.
                    if (inside && !moved && !longDone && maxFingers == 1 && SystemClock.uptimeMillis() - downAt > 500) {
                        longDone = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        click(RemoteProtocol.BTN_RIGHT)
                    }
                    continue
                }
                ev = next
                val pressed = ev.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size > maxFingers) {
                    maxFingers = pressed.size
                    if (pressed.size >= 2) {
                        startSpan = span(pressed); lastSpan = startSpan
                        startCentroid = centroid(pressed); lastCentroid = startCentroid
                        tracker.resetTracking()
                        mode = 0
                    }
                }
                if (maxFingers == 1) {
                    val c = pressed[0]
                    val d = c.positionChange()
                    if (!moved && (c.position - start).getDistance() > slop) moved = true
                    if (moved && !longDone && inside) {
                        if (atFinger) {
                            if (!dragging && (touchMode == TouchMode.DIRECT || tapThenDrag)) {
                                dragging = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                button(RemoteProtocol.BTN_LEFT, true)
                            }
                            moveTo(vp.toFrame(c.position, f))
                        } else {
                            if (tapThenDrag && !dragging) {
                                dragging = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                button(RemoteProtocol.BTN_LEFT, true)
                            }
                            // Touchpad: mais rápido nos movimentos rápidos, preciso nos lentos.
                            val v = d.getDistance() / density
                            val speed = 1.2f + min(2.5f, v / 6f)
                            val s = vp.scale(f)
                            val cur = cursor()
                            val p = Offset(
                                (cur.x + d.x * speed / s).coerceIn(0f, f.width - 1f),
                                (cur.y + d.y * speed / s).coerceIn(0f, f.height - 1f),
                            )
                            moveTo(p)
                            vp.follow(f, p, 48f * density)
                        }
                    }
                } else if (pressed.size >= 2) {
                    val c = centroid(pressed)
                    val sp = span(pressed)
                    if (mode == 0) {
                        if (abs(sp - startSpan) > slop * 1.5f) mode = 1
                        else if ((c - startCentroid).getDistance() > slop) mode = if (atFinger && vp.zoom > 1.01f) 3 else 2
                        if (mode != 0) moved = true
                    }
                    when (mode) {
                        1 -> if (lastSpan > 1f) vp.zoomAt(f, c, sp / lastSpan, c - lastCentroid)
                        2 -> { scrollBy(c - lastCentroid); tracker.addPosition(ev.changes.first().uptimeMillis, c) }
                        3 -> vp.panBy(f, c - lastCentroid)
                    }
                    lastCentroid = c
                    lastSpan = sp
                }
                ev.changes.forEach { it.consume() }
            }

            // Dedos levantaram.
            if (dragging) button(RemoteProtocol.BTN_LEFT, false)
            else if (!moved && !longDone && inside) {
                when (maxFingers) {
                    1 -> {
                        val b = tapButton()
                        click(b)
                        if (b == RemoteProtocol.BTN_LEFT) {
                            setLastTapUp(SystemClock.uptimeMillis())
                            if (!again) lastTapPos = start
                        }
                    }
                    2 -> click(RemoteProtocol.BTN_RIGHT)
                    else -> click(RemoteProtocol.BTN_MIDDLE)
                }
            }
            if (mode == 2) {
                // Inércia: a rolagem continua e vai parando, como no celular.
                val v = tracker.calculateVelocity()
                if (hypot(v.x, v.y) > 500f) {
                    fling = launch {
                        var vx = v.x
                        var vy = v.y
                        while (abs(vx) + abs(vy) > 80f) {
                            delay(16)
                            scrollBy(Offset(vx * 0.016f, vy * 0.016f))
                            vx *= 0.93f
                            vy *= 0.93f
                        }
                    }
                }
            }
            setTouching(false)
        }
    }
}
