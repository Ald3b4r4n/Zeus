package zeus.desktop.remote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface as SkSurface
import zeus.core.DeviceIdentity
import zeus.core.Format
import zeus.core.Peer
import zeus.core.ZeusNode
import zeus.core.collectLocalSources
import zeus.core.remote.HostMsg
import zeus.core.remote.RemoteProtocol
import zeus.core.remote.RemoteSecret
import zeus.core.remote.RemoteViewer
import zeus.core.remote.SavedRemoteKey
import zeus.core.remote.ViewerMsg
import zeus.core.remote.Vk
import zeus.desktop.DesktopSettings
import java.awt.Cursor
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyEvent
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlin.math.min

/** Pedido para abrir uma janela de acesso remoto. */
data class ViewerRequest(val id: Long, val peerId: String, val name: String, val host: String, val port: Int, val password: String?)

enum class Quality(val label: String, val jpeg: Int, val fps: Int, val maxWidth: Int?) {
    HIGH("Qualidade", 85, 30, null),
    BALANCED("Equilibrado", 70, 30, null),
    SAVER("Economia de dados", 50, 15, 1280),
}

/** Estado de uma conexão a outro PC, compartilhado entre a rede (threads) e a janela (EDT). */
class DesktopViewerSession(
    val request: ViewerRequest,
    me: DeviceIdentity,
    private val settings: DesktopSettings,
    secret: RemoteSecret,
) : RemoteViewer.Listener {
    val viewer = RemoteViewer(me, request.host, request.port, secret, this)
    val frameVersion = MutableStateFlow(0)
    val info = MutableStateFlow<HostMsg.Info?>(null)
    val cursor = MutableStateFlow<HostMsg.Cursor?>(null)
    val status = MutableStateFlow<HostMsg.Status?>(null)
    val bytesPerSecond = MutableStateFlow(0L)

    /** Só tocada na thread da interface (EDT). */
    var surface: SkSurface? = null
        private set

    @Volatile var clipboardFromHost: String? = null
    private var bytesWindow = 0L
    private var windowStart = System.currentTimeMillis()

    fun start() = viewer.start()

    fun close() {
        viewer.close()
        SwingUtilities.invokeLater { surface?.close(); surface = null }
    }

    override fun onAuthenticated(hostId: String, hostName: String, key: SavedRemoteKey) {
        settings.saveRemoteKey(hostId, key)
        if (request.peerId != hostId) settings.saveRemoteKey(request.peerId, key)
    }

    override fun onMessage(msg: HostMsg) {
        when (msg) {
            is HostMsg.Frame -> {
                // Decodifica aqui (thread de rede) e só desenha na EDT.
                val images = msg.rects.map { r -> Triple(r.x, r.y, Image.makeFromEncoded(r.data)) }
                synchronized(this) {
                    bytesWindow += msg.rects.sumOf { it.data.size.toLong() }
                    val now = System.currentTimeMillis()
                    if (now - windowStart >= 1000) {
                        bytesPerSecond.value = bytesWindow * 1000 / (now - windowStart)
                        bytesWindow = 0
                        windowStart = now
                    }
                }
                SwingUtilities.invokeLater {
                    val s = surface?.takeIf { it.width == msg.width && it.height == msg.height }
                        ?: SkSurface.makeRasterN32Premul(msg.width, msg.height).also { surface?.close(); surface = it }
                    for ((x, y, img) in images) {
                        s.canvas.drawImage(img, x.toFloat(), y.toFloat())
                        img.close()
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
                SwingUtilities.invokeLater { runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(msg.text), null) } }
            }
            else -> Unit
        }
    }
}

private val viewerScheme = darkColorScheme(
    primary = Color(0xFFFFC531),
    background = Color(0xFF0D1120),
    surface = Color(0xFF151B2E),
)

/** Tecla do AWT -> tecla virtual do Windows (a maioria é igual). */
internal fun awtToWin(code: Int): Int = when (code) {
    KeyEvent.VK_ENTER -> Vk.RETURN
    KeyEvent.VK_DELETE -> Vk.DELETE
    KeyEvent.VK_INSERT -> Vk.INSERT
    KeyEvent.VK_WINDOWS, KeyEvent.VK_META -> Vk.LWIN
    KeyEvent.VK_CONTEXT_MENU -> Vk.APPS
    KeyEvent.VK_PRINTSCREEN -> Vk.SNAPSHOT
    KeyEvent.VK_SEMICOLON -> 0xBA
    KeyEvent.VK_EQUALS -> 0xBB
    KeyEvent.VK_COMMA -> 0xBC
    KeyEvent.VK_MINUS -> 0xBD
    KeyEvent.VK_PERIOD -> 0xBE
    KeyEvent.VK_SLASH -> 0xBF
    KeyEvent.VK_BACK_QUOTE -> 0xC0
    KeyEvent.VK_OPEN_BRACKET -> 0xDB
    KeyEvent.VK_BACK_SLASH -> 0xDC
    KeyEvent.VK_CLOSE_BRACKET -> 0xDD
    KeyEvent.VK_QUOTE -> 0xDE
    KeyEvent.VK_DEAD_ACUTE -> 0xDB
    KeyEvent.VK_DEAD_TILDE -> 0xDE
    else -> code
}

private val modifierVks = setOf(Vk.SHIFT, Vk.CONTROL, Vk.MENU, Vk.LWIN)

/**
 * Janela que mostra e controla outro PC. Teclas com caractere vão como texto (acentos certos em
 * qualquer layout); atalhos (Ctrl/Alt + tecla) e teclas especiais vão como teclas.
 */
@Composable
fun RemoteViewerWindow(
    request: ViewerRequest,
    me: DeviceIdentity,
    node: ZeusNode,
    settings: DesktopSettings,
    onClose: () -> Unit,
) {
    var attempt by remember { mutableStateOf(0) }
    var password by remember { mutableStateOf(request.password) }
    val session = remember(attempt) {
        val saved = settings.remoteKey(request.peerId)
        val secret = password?.let { RemoteSecret.Password(it) } ?: saved?.let { RemoteSecret.Saved(it) } ?: RemoteSecret.Password("")
        DesktopViewerSession(request, me, settings, secret).also { it.start() }
    }
    DisposableEffect(session) { onDispose { session.close() } }

    val windowState = rememberWindowState(size = DpSize(1280.dp, 800.dp))
    val state by session.viewer.state.collectAsState()
    val info by session.info.collectAsState()
    val title = when (val s = state) {
        is RemoteViewer.State.Connected -> "${s.hostName} — Zeus (acesso remoto)"
        else -> "${request.name} — Zeus (acesso remoto)"
    }

    Window(onCloseRequest = onClose, state = windowState, title = title, icon = zeus.desktop.appLogo()) {
        val window = this.window
        var quality by remember { mutableStateOf(Quality.HIGH) }
        var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
        var hovering by remember { mutableStateOf(false) }

        // Configuração enviada ao PC: tamanho máximo e qualidade.
        LaunchedEffect(quality, session) {
            val screen = Toolkit.getDefaultToolkit().screenSize
            val maxW = quality.maxWidth ?: maxOf(screen.width, 1920) * 2
            session.viewer.config = ViewerMsg.Config(maxW, maxW, quality.jpeg, quality.fps)
        }

        // Área de transferência deste PC -> PC remoto.
        LaunchedEffect(session) {
            var last: String? = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull()
            while (true) {
                delay(800)
                if (!window.isFocused) continue
                val now = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull() ?: continue
                if (now != last) {
                    last = now
                    if (now != session.clipboardFromHost) session.viewer.send(ViewerMsg.Clipboard(now))
                }
            }
        }

        // Teclado: captura tudo que vai para esta janela (inclusive Tab).
        DisposableEffect(session, window) {
            window.focusTraversalKeysEnabled = false
            val pressed = HashSet<Int>()
            var ctrl = false
            var alt = false
            val dispatcher = KeyEventDispatcher { e ->
                val w = SwingUtilities.getWindowAncestor(e.component) ?: (e.component as? java.awt.Window)
                if (w !== window) return@KeyEventDispatcher false
                if (session.viewer.state.value !is RemoteViewer.State.Connected) return@KeyEventDispatcher false
                when (e.id) {
                    KeyEvent.KEY_PRESSED -> {
                        if (e.keyCode == KeyEvent.VK_F11 && e.isControlDown) return@KeyEventDispatcher false
                        when (e.keyCode) {
                            KeyEvent.VK_CONTROL -> ctrl = true
                            KeyEvent.VK_ALT -> alt = true
                        }
                        if (e.keyCode == KeyEvent.VK_ALT_GRAPH) {
                            // AltGr: o Windows simula um Ctrl junto; desfaz e deixa o caractere vir como texto.
                            if (Vk.CONTROL in pressed) { session.viewer.send(ViewerMsg.Key(Vk.CONTROL, false)); pressed -= Vk.CONTROL }
                            return@KeyEventDispatcher true
                        }
                        val vk = awtToWin(e.keyCode)
                        val printable = e.keyChar != KeyEvent.CHAR_UNDEFINED && e.keyChar >= ' ' && e.keyChar != '\u007f'
                        val shortcut = (ctrl || alt) && !e.isAltGraphDown
                        if (vk in modifierVks || !printable || shortcut) {
                            if (vk !in pressed || vk !in modifierVks) {
                                pressed += vk
                                session.viewer.send(ViewerMsg.Key(vk, true))
                            }
                        }
                        e.consume()
                        true
                    }
                    KeyEvent.KEY_RELEASED -> {
                        when (e.keyCode) {
                            KeyEvent.VK_CONTROL -> ctrl = false
                            KeyEvent.VK_ALT -> alt = false
                        }
                        val vk = awtToWin(e.keyCode)
                        if (vk in pressed) {
                            pressed -= vk
                            session.viewer.send(ViewerMsg.Key(vk, false))
                        }
                        e.consume()
                        true
                    }
                    KeyEvent.KEY_TYPED -> {
                        val c = e.keyChar
                        val shortcut = (ctrl || alt) && !e.isAltGraphDown
                        if (c != KeyEvent.CHAR_UNDEFINED && c >= ' ' && c != '\u007f' && !shortcut) {
                            session.viewer.send(ViewerMsg.Text(c.toString()))
                        }
                        e.consume()
                        true
                    }
                    else -> false
                }
            }
            val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            kfm.addKeyEventDispatcher(dispatcher)
            val focusListener = object : java.awt.event.WindowAdapter() {
                override fun windowLostFocus(e: java.awt.event.WindowEvent?) {
                    // Solta o que ficou apertado (ex.: Alt+Tab para sair da janela).
                    pressed.forEach { session.viewer.send(ViewerMsg.Key(it, false)) }
                    pressed.clear()
                    ctrl = false
                    alt = false
                }
            }
            window.addWindowFocusListener(focusListener)
            onDispose {
                kfm.removeKeyEventDispatcher(dispatcher)
                window.removeWindowFocusListener(focusListener)
            }
        }

        MaterialTheme(colorScheme = viewerScheme) {
            Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    if (windowState.placement != WindowPlacement.Fullscreen) {
                        Toolbar(
                            session = session, node = node, quality = quality, onQuality = { quality = it },
                            fullscreen = false,
                            onFullscreen = { windowState.placement = WindowPlacement.Fullscreen },
                            onClose = onClose, window = window,
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewSize = it }) {
                        RemoteCanvas(session, viewSize, onHover = { hovering = it })
                        val st = state
                        val status by session.status.collectAsState()
                        when {
                            st is RemoteViewer.State.Failed -> FailedOverlay(st, request) { pw ->
                                password = pw
                                attempt++
                            }
                            st !is RemoteViewer.State.Connected -> ConnectingOverlay(st, request)
                            status != null -> Text(
                                status!!.message, color = Color.White,
                                modifier = Modifier.align(Alignment.Center).background(Color(0xCC000000)).padding(24.dp),
                            )
                        }
                        if (windowState.placement == WindowPlacement.Fullscreen) {
                            IconButton(
                                onClick = { windowState.placement = WindowPlacement.Floating },
                                modifier = Modifier.align(Alignment.TopCenter).background(Color(0x88000000)),
                            ) { Icon(Icons.Filled.FullscreenExit, "Sair da tela cheia", tint = Color.White) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Toolbar(
    session: DesktopViewerSession,
    node: ZeusNode,
    quality: Quality,
    onQuality: (Quality) -> Unit,
    fullscreen: Boolean,
    onFullscreen: () -> Unit,
    onClose: () -> Unit,
    window: java.awt.Window,
) {
    val info by session.info.collectAsState()
    val rtt by session.viewer.rtt.collectAsState()
    val bps by session.bytesPerSecond.collectAsState()
    var screensOpen by remember { mutableStateOf(false) }
    var qualityOpen by remember { mutableStateOf(false) }
    var powerOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF151B2E)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val screens = info?.screens.orEmpty()
        if (screens.size > 1) {
            Box {
                TextButton(onClick = { screensOpen = true }) {
                    Icon(Icons.Filled.Monitor, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(screens.getOrNull(info?.current ?: 0)?.name ?: "Tela")
                }
                DropdownMenu(screensOpen, onDismissRequest = { screensOpen = false }) {
                    screens.forEach { s ->
                        DropdownMenuItem(text = { Text("${s.name} (${s.width}×${s.height})" + if (s.primary) " · principal" else "") }, onClick = {
                            screensOpen = false
                            session.viewer.send(ViewerMsg.SelectScreen(s.index))
                        })
                    }
                }
            }
        }
        Box {
            TextButton(onClick = { qualityOpen = true }) {
                Icon(Icons.Filled.Tune, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(quality.label)
            }
            DropdownMenu(qualityOpen, onDismissRequest = { qualityOpen = false }) {
                Quality.entries.forEach { q -> DropdownMenuItem(text = { Text(q.label) }, onClick = { qualityOpen = false; onQuality(q) }) }
            }
        }
        TextButton(onClick = {
            session.viewer.send(ViewerMsg.Key(Vk.LWIN, true)); session.viewer.send(ViewerMsg.Key(Vk.LWIN, false))
        }) { Text("Iniciar ⊞") }
        TextButton(onClick = {
            // Ctrl+Shift+Esc abre o Gerenciador de Tarefas (Ctrl+Alt+Del só funciona com serviço do sistema).
            listOf(Vk.CONTROL, Vk.SHIFT, Vk.ESCAPE).forEach { session.viewer.send(ViewerMsg.Key(it, true)) }
            listOf(Vk.ESCAPE, Vk.SHIFT, Vk.CONTROL).forEach { session.viewer.send(ViewerMsg.Key(it, false)) }
        }) { Text("Gerenciador de Tarefas") }
        TextButton(onClick = {
            val text = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull()
            if (!text.isNullOrEmpty()) session.viewer.send(ViewerMsg.Text(text))
        }) { Icon(Icons.Filled.ContentPaste, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Digitar o copiado") }
        TextButton(onClick = {
            val chooser = JFileChooser().apply {
                dialogTitle = "Enviar para o PC remoto"
                fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                isMultiSelectionEnabled = true
            }
            if (chooser.showDialog(window, "Enviar") == JFileChooser.APPROVE_OPTION) {
                session.viewer.send(ViewerMsg.UploadTo("")) // pasta de recebidos do PC remoto
                val files = chooser.selectedFiles.toList().ifEmpty { listOfNotNull(chooser.selectedFile) }
                val hostId = session.viewer.hostId ?: session.request.peerId
                val peer = Peer(hostId, session.request.name, "windows", session.request.host, session.request.port)
                Thread {
                    runCatching { collectLocalSources(files) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { node.send(peer, it) }
                }.start()
            }
        }) { Icon(Icons.Filled.UploadFile, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Enviar arquivos") }
        Box {
            TextButton(onClick = { powerOpen = true }) { Text("Energia") }
            DropdownMenu(powerOpen, onDismissRequest = { powerOpen = false }) {
                listOf(
                    Triple("Bloquear o PC", RemoteProtocol.ACTION_LOCK, "Para voltar, você digita a senha ou o PIN do Windows pelo Zeus, com o \"Acesso antes do login\" ligado naquele PC. Sem ele, alguém precisa desbloquear no próprio PC."),
                    Triple("Reiniciar", RemoteProtocol.ACTION_RESTART, "O PC reinicia em 5 segundos. Com o \"Acesso antes do login\" ligado naquele PC, o acesso volta já na tela de login. Sem ele, só depois que alguém entrar na conta do Windows."),
                    Triple("Desligar", RemoteProtocol.ACTION_SHUTDOWN, "O PC desliga em 5 segundos e não dá para ligar de novo pelo Zeus."),
                    Triple("Sair da conta", RemoteProtocol.ACTION_SIGN_OUT, "Os programas abertos no PC serão fechados (o que não foi salvo se perde)."),
                ).forEach { (label, code, warning) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        powerOpen = false
                        val ok = javax.swing.JOptionPane.showConfirmDialog(
                            window, warning, "$label (${session.request.name})?",
                            javax.swing.JOptionPane.OK_CANCEL_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE,
                        ) == javax.swing.JOptionPane.OK_OPTION
                        if (ok) session.viewer.send(ViewerMsg.Action(code))
                    })
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            buildString {
                if (rtt >= 0) append("${rtt} ms · ")
                append(Format.speed(bps.toDouble()))
            },
            color = Color(0xFF8D96B5), fontSize = 12.sp,
        )
        IconButton(onClick = onFullscreen) { Icon(Icons.Filled.Fullscreen, "Tela cheia") }
        IconButton(onClick = onClose) { Icon(Icons.Filled.PowerSettingsNew, "Desconectar", tint = Color(0xFFF87171)) }
    }
}

@Composable
private fun RemoteCanvas(session: DesktopViewerSession, viewSize: IntSize, onHover: (Boolean) -> Unit) {
    val version by session.frameVersion.collectAsState()
    val cursor by session.cursor.collectAsState()
    var hovering by remember { mutableStateOf(false) }

    // Área ocupada pela imagem (centralizada, proporcional) numa área de w x h.
    fun layout(w: Float, h: Float): Triple<Float, Float, Float>? {
        val s = session.surface ?: return null
        val scale = min(w / s.width, h / s.height)
        val ox = (w - s.width * scale) / 2
        val oy = (h - s.height * scale) / 2
        return Triple(scale, ox, oy)
    }

    val icon = remember(cursor?.shape) {
        PointerIcon(
            Cursor.getPredefinedCursor(
                when (cursor?.shape) {
                    RemoteProtocol.CURSOR_TEXT -> Cursor.TEXT_CURSOR
                    RemoteProtocol.CURSOR_HAND -> Cursor.HAND_CURSOR
                    RemoteProtocol.CURSOR_WAIT -> Cursor.WAIT_CURSOR
                    RemoteProtocol.CURSOR_RESIZE_H -> Cursor.E_RESIZE_CURSOR
                    RemoteProtocol.CURSOR_RESIZE_V -> Cursor.N_RESIZE_CURSOR
                    RemoteProtocol.CURSOR_RESIZE_D1 -> Cursor.NW_RESIZE_CURSOR
                    RemoteProtocol.CURSOR_RESIZE_D2 -> Cursor.NE_RESIZE_CURSOR
                    RemoteProtocol.CURSOR_MOVE -> Cursor.MOVE_CURSOR
                    RemoteProtocol.CURSOR_CROSS -> Cursor.CROSSHAIR_CURSOR
                    else -> Cursor.DEFAULT_CURSOR
                },
            ),
        )
    }

    Canvas(
        Modifier.fillMaxSize().pointerHoverIcon(icon).pointerInput(session) {
            var buttons = BooleanArray(3)
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    val change = ev.changes.firstOrNull() ?: continue
                    val l = layout(size.width.toFloat(), size.height.toFloat()) ?: continue
                    val s = session.surface ?: continue
                    val (scale, ox, oy) = l
                    val x = ((change.position.x - ox) / scale).toInt().coerceIn(0, s.width - 1)
                    val y = ((change.position.y - oy) / scale).toInt().coerceIn(0, s.height - 1)
                    when (ev.type) {
                        PointerEventType.Enter -> { hovering = true; onHover(true) }
                        PointerEventType.Exit -> { hovering = false; onHover(false) }
                        PointerEventType.Scroll -> {
                            val d = change.scrollDelta
                            session.viewer.send(ViewerMsg.Wheel((d.x * 120).toInt(), (-d.y * 120).toInt()))
                            change.consume()
                            continue
                        }
                        else -> Unit
                    }
                    session.viewer.send(ViewerMsg.MouseMove(x, y))
                    val now = booleanArrayOf(ev.buttons.isPrimaryPressed, ev.buttons.isSecondaryPressed, ev.buttons.isTertiaryPressed)
                    for (b in 0..2) {
                        if (now[b] != buttons[b]) {
                            val btn = when (b) { 1 -> RemoteProtocol.BTN_RIGHT; 2 -> RemoteProtocol.BTN_MIDDLE; else -> RemoteProtocol.BTN_LEFT }
                            session.viewer.send(ViewerMsg.MouseButton(btn, now[b]))
                        }
                    }
                    buttons = now
                    change.consume()
                }
            }
        },
    ) {
        @Suppress("UNUSED_EXPRESSION") version // redesenha a cada quadro
        val s = session.surface ?: return@Canvas
        val (scale, ox, oy) = layout(size.width, size.height) ?: return@Canvas
        drawIntoCanvas { c ->
            val img = s.makeImageSnapshot()
            c.nativeCanvas.drawImageRect(
                img, Rect.makeWH(s.width.toFloat(), s.height.toFloat()),
                Rect.makeXYWH(ox, oy, s.width * scale, s.height * scale),
                if (scale < 1f) SamplingMode.MITCHELL else SamplingMode.LINEAR, null, true,
            )
            img.close()
        }
        // Cursor do PC remoto quando o mouse daqui não está sobre a imagem (alguém mexendo lá).
        val c = cursor
        if (c != null && c.visible && !hovering) {
            val cx = ox + c.x * scale
            val cy = oy + c.y * scale
            drawCircle(Color(0xFFFFC531), radius = 6f, center = androidx.compose.ui.geometry.Offset(cx, cy))
            drawCircle(Color.Black, radius = 6f, center = androidx.compose.ui.geometry.Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
        }
    }
}

@Composable
private fun ConnectingOverlay(state: RemoteViewer.State, request: ViewerRequest) {
    Column(Modifier.fillMaxSize().background(Color(0xFF0D1120)), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(
            when (state) {
                is RemoteViewer.State.Reconnecting -> "Reconectando a ${request.name}… (${state.reason})"
                else -> "Conectando a ${request.name} (${request.host})…"
            },
            color = Color.White,
        )
    }
}

@Composable
private fun FailedOverlay(state: RemoteViewer.State.Failed, request: ViewerRequest, onRetry: (String?) -> Unit) {
    var pw by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(Color(0xFF0D1120)), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Não foi possível acessar ${request.name}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Text(state.reason, color = Color(0xFF8D96B5))
        Spacer(Modifier.height(20.dp))
        if (state.needPassword) {
            OutlinedTextField(
                value = pw, onValueChange = { pw = it }, singleLine = true,
                label = { Text("Senha de acesso de ${request.name}") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (pw.isNotEmpty()) onRetry(pw) }),
                modifier = Modifier.width(360.dp),
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = { onRetry(pw) }, enabled = pw.isNotEmpty()) { Text("Entrar") }
        } else {
            Button(onClick = { onRetry(null) }) { Text("Tentar de novo") }
        }
    }
}
