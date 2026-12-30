package zeus.desktop.remote

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import zeus.core.remote.FrameFlow
import zeus.core.remote.HostMsg
import zeus.core.remote.ImageRect
import zeus.core.remote.RemoteHostBackend
import zeus.core.remote.RemoteHostSession
import zeus.core.remote.RemoteProtocol
import zeus.core.remote.RemoteScreen
import zeus.core.remote.ViewerMsg
import zeus.core.remote.Vk
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** O que o gerenciador de arquivos remoto pode fazer além de listar (implementado pelo [RemoteHub]). */
interface RemoteFileActions {
    /** Manda os arquivos/pastas para quem acessa pela transferência do Zeus; devolve um aviso para mostrar. */
    fun fetch(viewer: zeus.core.remote.RemoteViewerInfo, paths: List<String>): String
    /** Próximos arquivos recebidos desse aparelho vão para [path] (null = pasta de recebidos). */
    fun uploadTo(viewer: zeus.core.remote.RemoteViewerInfo, path: String?)
}

/**
 * Transmite a tela do PC e aplica o mouse e o teclado de quem está acessando.
 *
 * Imagem: captura por GDI, compara em blocos de [TILE] px com o último quadro enviado e manda só os
 * retângulos que mudaram, em JPEG. Quantos quadros ficam sem confirmação depende da rede ([FrameFlow]):
 * em rede lenta os quadros intermediários são pulados em vez de acumular atraso, e a qualidade do JPEG
 * baixa enquanto a rede estiver congestionada. Com a tela parada, os blocos enviados em qualidade baixa
 * são reenviados nítidos.
 *
 * [login]: transmitindo pelo serviço do Windows, que alcança a tela de login, a de bloqueio e a do UAC.
 * Ali só existem imagem, mouse, teclado e energia: o resto depende da conta de quem usa o PC.
 *
 * [handOver]: chamado no app quando o Windows esconde a tela dele. True = o serviço assume, e esta sessão
 * fecha para quem está acessando reconectar já nele.
 */
class ScreenHost(
    private val session: RemoteHostSession,
    private val files: RemoteFileActions? = null,
    private val login: Boolean = false,
    private val handOver: () -> Boolean = { false },
) : RemoteHostBackend {
    companion object {
        const val TILE = 64
        const val SHARP_QUALITY = 92
        const val MIN_QUALITY = 25
        private const val AFTER_LOGIN = "fica disponível depois de entrar no Windows, com o Zeus aberto no PC"
    }

    @Volatile private var config = ViewerMsg.Config(1920, 1080, 70, 30)
    @Volatile private var screens: List<RemoteScreen> = Win.screens()
    @Volatile private var screenIndex = 0
    @Volatile private var forceFull = true
    @Volatile private var sendInfo = true
    @Volatile private var running = true
    @Volatile private var lastInputAt = 0L
    @Volatile private var frameW = 1
    @Volatile private var frameH = 1
    private val sent = AtomicInteger(0)
    private val flow = FrameFlow()
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val wakeLock = Object()
    private val heldKeys = ConcurrentHashMap.newKeySet<Int>()
    private val heldButtons = ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var clipboardFromViewer: String? = null
    private val micLock = Any()
    @Volatile private var micWanted = false
    private val padLock = Any()
    @Volatile private var padWanted = false

    private val screen: RemoteScreen get() = screens.getOrElse(screenIndex) { screens.first() }

    init {
        if (login) runCatching { Win.nudge() } // no login o Windows apaga a tela depressa
        thread(name = "zeus-remote-capture", isDaemon = true) { guarded { captureLoop() } }
        thread(name = "zeus-remote-cursor", isDaemon = true) { guarded { cursorLoop() } }
        if (!login) thread(name = "zeus-remote-clipboard", isDaemon = true) { guarded { clipboardLoop() } }
    }

    private inline fun guarded(block: () -> Unit) {
        try { block() } catch (_: Throwable) { session.close() }
    }

    private fun wake() = synchronized(wakeLock) { wakeLock.notifyAll() }

    private fun sleep(ms: Long) {
        if (ms <= 0) return
        synchronized(wakeLock) { wakeLock.wait(ms) }
    }

    // ------------------------------------------------------------------ mensagens do visualizador

    override fun onMessage(msg: ViewerMsg) {
        if (login && onLoginMessage(msg)) return
        when (msg) {
            is ViewerMsg.Config -> {
                config = msg.copy(
                    maxWidth = msg.maxWidth.coerceIn(320, 7680), maxHeight = msg.maxHeight.coerceIn(240, 4320),
                    quality = msg.quality.coerceIn(10, 100), fps = msg.fps.coerceIn(1, 60),
                )
                forceFull = true
                sendInfo = true
                wake()
            }
            is ViewerMsg.Ack -> { flow.onAck(msg.seq); wake() }
            is ViewerMsg.MouseMove -> {
                // Centro do pixel da imagem (reduzida) -> pixel da tela.
                val s = screen
                val x = s.x + ((msg.x * 2L + 1) * s.width / (frameW * 2L)).toInt().coerceIn(0, s.width - 1)
                val y = s.y + ((msg.y * 2L + 1) * s.height / (frameH * 2L)).toInt().coerceIn(0, s.height - 1)
                Win.moveTo(x, y)
                input()
            }
            is ViewerMsg.MouseButton -> {
                if (msg.down) heldButtons += msg.button else heldButtons -= msg.button
                Win.button(msg.button, msg.down)
                input()
            }
            is ViewerMsg.Wheel -> { Win.wheel(msg.dx, msg.dy); input() }
            is ViewerMsg.Key -> {
                if (msg.down) heldKeys += msg.vk else heldKeys -= msg.vk
                Win.key(msg.vk, msg.down)
                input()
            }
            is ViewerMsg.Text -> { Win.text(msg.text); input() }
            is ViewerMsg.Clipboard -> setClipboard(msg.text)
            is ViewerMsg.PasteText -> paste(msg.text)
            is ViewerMsg.GetClipboard -> {
                val before = Win.clipboardSequence()
                if (msg.copyFirst) ctrlCombo('C'.code)
                background { replyClipboard(if (msg.copyFirst) before else null) }
            }
            is ViewerMsg.SelectScreen -> {
                screens = Win.screens()
                screenIndex = msg.index.coerceIn(0, screens.lastIndex)
                forceFull = true
                sendInfo = true
                wake()
            }
            ViewerMsg.Refresh -> { forceFull = true; wake() }
            is ViewerMsg.Action -> systemAction(msg.code)
            is ViewerMsg.ListDir -> background { session.send(RemoteFiles.list(msg.req, msg.path)) }
            is ViewerMsg.OpenPath -> background {
                session.send(HostMsg.Notice(if (RemoteFiles.open(msg.path)) "Aberto no PC" else "Não foi possível abrir no PC"))
            }
            is ViewerMsg.Fetch -> background {
                val f = files
                session.send(HostMsg.Notice(if (f == null) "Este PC não envia arquivos" else f.fetch(session.viewer, msg.paths)))
            }
            is ViewerMsg.Mic -> { micWanted = msg.on; background { applyMic() } }
            is ViewerMsg.Audio -> MicBridge.write(this, msg.pcm)
            is ViewerMsg.Gamepad -> { padWanted = msg.on; background { applyPad() } }
            is ViewerMsg.PadInput -> { GamepadBridge.input(this, session.viewer.viewerId, msg.state); input() }
            is ViewerMsg.UploadTo -> files?.uploadTo(session.viewer, msg.path.ifBlank { null })
            else -> Unit
        }
    }

    /** O que muda no serviço do Windows ([login]). False = segue o caminho normal. */
    private fun onLoginMessage(msg: ViewerMsg): Boolean {
        when (msg) {
            is ViewerMsg.PasteText -> { Win.text(msg.text); input() }
            is ViewerMsg.GetClipboard -> session.send(HostMsg.Notice("Copiar do PC $AFTER_LOGIN"))
            is ViewerMsg.ListDir -> session.send(HostMsg.DirList(msg.req, msg.path, if (msg.path.isEmpty()) null else "", emptyList(), "O gerenciador de arquivos $AFTER_LOGIN"))
            is ViewerMsg.OpenPath, is ViewerMsg.Fetch -> session.send(HostMsg.Notice("O gerenciador de arquivos $AFTER_LOGIN"))
            // Continuam ligados para quem acessa: voltam sozinhos quando o app do Zeus reassumir a tela.
            is ViewerMsg.Mic -> {
                session.send(HostMsg.MicState(msg.on, null))
                if (msg.on) session.send(HostMsg.Notice("O microfone $AFTER_LOGIN"))
            }
            is ViewerMsg.Gamepad -> {
                session.send(HostMsg.GamepadState(msg.on, null))
                if (msg.on) session.send(HostMsg.Notice("O gamepad $AFTER_LOGIN"))
            }
            is ViewerMsg.Clipboard, is ViewerMsg.Audio, is ViewerMsg.PadInput, is ViewerMsg.UploadTo -> Unit
            else -> return false
        }
        return true
    }

    /** Fora da thread de leitura (abrir o dispositivo de som pode demorar); vale sempre o último pedido. */
    private fun applyMic() = synchronized(micLock) {
        if (!micWanted || !running) { MicBridge.stop(this); session.send(HostMsg.MicState(false, null)); return@synchronized }
        val error = MicBridge.start(this, session.viewer.viewerId)
        session.send(HostMsg.MicState(error == null, error))
    }

    /** Conectar um controle leva até alguns segundos; vale sempre o último pedido. */
    private fun applyPad() = synchronized(padLock) {
        val id = session.viewer.viewerId
        if (!padWanted || !running) { GamepadBridge.stop(this, id); session.send(HostMsg.GamepadState(false, null)); return@synchronized }
        val error = GamepadBridge.start(this, id)
        session.send(HostMsg.GamepadState(error == null, error))
    }

    /** Tarefas que podem demorar (pastas grandes, disco lento) não seguram o mouse e o teclado. */
    private fun background(block: () -> Unit) {
        thread(name = "zeus-remote-files", isDaemon = true) { runCatching(block) }
    }

    /** Bloquear, reiniciar, desligar ou sair da conta, pedido por quem está acessando. */
    private fun systemAction(code: Int) {
        val note = "Pedido pelo acesso remoto do Zeus"
        val shutdown = (System.getenv("SystemRoot") ?: "C:\\Windows") + "\\System32\\shutdown.exe"
        when (code) {
            RemoteProtocol.ACTION_LOCK -> {
                val ok = runCatching { com.sun.jna.platform.win32.User32.INSTANCE.LockWorkStation().booleanValue() }.getOrDefault(false)
                if (!ok) session.send(HostMsg.Notice("O Windows não deixou bloquear agora"))
            }
            RemoteProtocol.ACTION_RESTART -> runCatching { ProcessBuilder(shutdown, "/r", "/t", "5", "/c", note).start() }
            RemoteProtocol.ACTION_SHUTDOWN -> runCatching { ProcessBuilder(shutdown, "/s", "/t", "5", "/c", note).start() }
            // O serviço roda como SYSTEM: o "/l" sairia da conta errada.
            RemoteProtocol.ACTION_SIGN_OUT -> if (login) {
                if (!Win.signOut()) session.send(HostMsg.Notice("Ninguém entrou no Windows ainda"))
            } else {
                runCatching { ProcessBuilder(shutdown, "/l").start() }
            }
        }
    }

    private fun input() {
        lastInputAt = System.currentTimeMillis()
        wake()
    }

    override fun stop() {
        running = false
        // Nada fica "preso" apertado no PC se a conexão cair no meio de um atalho ou arrasto.
        runCatching { heldKeys.forEach { Win.key(it, false) } }
        runCatching { heldButtons.forEach { Win.button(it, false) } }
        heldKeys.clear()
        heldButtons.clear()
        if (!login) {
            background { synchronized(micLock) { MicBridge.stop(this) } }
            background { synchronized(padLock) { GamepadBridge.stop(this, session.viewer.viewerId) } }
        }
        wake()
    }

    // ------------------------------------------------------------------ imagem

    private class Rgn(val x: Int, val y: Int, val w: Int, var h: Int)

    private fun captureLoop() {
        Win.dpiAware()
        Win.keepAwake(true)
        val capture = GdiCapture()
        var raw = ByteArray(0)
        var cur = ByteArray(0)
        var prev = ByteArray(0)
        var prevValid = false
        var blurry = BooleanArray(0) // blocos enviados com qualidade baixa
        var lastCapture = 0L
        var lastChange = System.currentTimeMillis()
        var secure: Boolean? = null // null = quem acessa ainda não sabe (pode vir de outra sessão)
        var scaler: Scaler? = null
        // Qualidade ajustada à rede: cai quando a fila cresce, volta quando esvazia.
        var adaptive = config.quality
        var adaptiveFor = config
        var lastAdjust = 0L
        var lastScreensCheck = System.currentTimeMillis()
        try {
            while (running && session.isOpen) {
                // Controle de fluxo: espera o visualizador confirmar quadros se a rede não escoa mais.
                if (!flow.canSend()) { sleep(50); continue }

                val now = System.currentTimeMillis()
                val cfg = config
                if (cfg !== adaptiveFor) { adaptiveFor = cfg; adaptive = cfg.quality }
                if (now - lastAdjust > 400 && flow.congested() && adaptive > MIN_QUALITY) {
                    adaptive = maxOf(MIN_QUALITY, adaptive - 8); lastAdjust = now
                } else if (now - lastAdjust > 1500 && flow.relaxed() && adaptive < cfg.quality) {
                    adaptive = minOf(cfg.quality, adaptive + 5); lastAdjust = now
                }
                val interval = 1000L / cfg.fps
                val idle = now - lastChange > 2_000 && now - lastInputAt > 2_000
                val wait = lastCapture + (if (idle) maxOf(interval, 120L) else interval) - now
                if (wait > 0 && !forceFull) { sleep(wait); continue }
                lastCapture = System.currentTimeMillis()

                if (!Win.inputDesktopAvailable()) {
                    if (handOver()) return session.close()
                    if (secure != true) {
                        secure = true
                        session.send(HostMsg.Status(RemoteProtocol.STATUS_SECURE_DESKTOP, "O PC está na tela de bloqueio ou numa janela de permissão do Windows (UAC). Para o Zeus alcançar essa tela, confira \"Acesso antes do login\" no Zeus do PC, em Acesso remoto."))
                    }
                    sleep(500)
                    continue
                }
                if (secure != false) {
                    secure = false
                    forceFull = true
                    session.send(HostMsg.Status(RemoteProtocol.STATUS_OK, ""))
                }

                // Resolução mudou ou monitor ligado/desligado: passa a capturar com as medidas novas.
                if (lastCapture - lastScreensCheck > 2_000) {
                    lastScreensCheck = lastCapture
                    val fresh = runCatching { Win.screens() }.getOrNull()?.takeIf { it.isNotEmpty() }
                    if (fresh != null && fresh != screens) {
                        val keep = screen
                        screens = fresh
                        screenIndex = fresh.indexOfFirst { it.x == keep.x && it.y == keep.y }.takeIf { it >= 0 }
                            ?: fresh.indexOfFirst { it.primary }.coerceAtLeast(0)
                        sendInfo = true
                        forceFull = true
                    }
                }

                val s = screen
                if (raw.size != s.width * s.height * 4) raw = ByteArray(s.width * s.height * 4)
                if (!capture.grab(s.x, s.y, s.width, s.height, raw)) { sleep(300); continue }

                val scale = minOf(1.0, cfg.maxWidth.toDouble() / s.width, cfg.maxHeight.toDouble() / s.height)
                val fw = (s.width * scale).roundToInt().coerceAtLeast(1)
                val fh = (s.height * scale).roundToInt().coerceAtLeast(1)
                if (cur.size != fw * fh * 4) {
                    cur = ByteArray(fw * fh * 4)
                    prev = ByteArray(fw * fh * 4)
                    prevValid = false
                }
                if (fw == s.width && fh == s.height) {
                    System.arraycopy(raw, 0, cur, 0, raw.size)
                } else {
                    val sc = scaler?.takeIf { it.matches(s.width, s.height, fw, fh) } ?: Scaler(s.width, s.height, fw, fh).also { scaler?.close(); scaler = it }
                    sc.scale(raw, cur)
                }

                if (sendInfo || fw != frameW || fh != frameH) {
                    sendInfo = false
                    frameW = fw
                    frameH = fh
                    session.send(HostMsg.Info(System.getenv("COMPUTERNAME") ?: "PC", screens, screenIndex, fw, fh))
                    prevValid = false
                }

                val cols = (fw + TILE - 1) / TILE
                val rows = (fh + TILE - 1) / TILE
                if (blurry.size != cols * rows) blurry = BooleanArray(cols * rows)
                val dirty = BooleanArray(cols * rows)
                val full = forceFull || !prevValid
                forceFull = false
                val count = if (full) { dirty.fill(true); dirty.size } else diff(prev, cur, fw, fh, cols, rows, dirty)

                var quality = minOf(cfg.quality, adaptive)
                if (count == 0) {
                    // Tela parada: deixa nítido o que foi enviado com qualidade baixa.
                    if (quality < SHARP_QUALITY && System.currentTimeMillis() - lastChange > 700 && blurry.any { it }) {
                        System.arraycopy(blurry, 0, dirty, 0, dirty.size)
                        blurry.fill(false)
                        quality = SHARP_QUALITY
                    } else {
                        continue
                    }
                } else {
                    lastChange = System.currentTimeMillis()
                    for (i in dirty.indices) if (dirty[i]) blurry[i] = quality < SHARP_QUALITY
                }

                val regions = if (count > dirty.size * 6 / 10) listOf(Rgn(0, 0, fw, fh)) else merge(dirty, cols, rows, fw, fh)
                val rects = regions.map { r -> ImageRect(r.x, r.y, r.w, r.h, RemoteProtocol.IMG_JPEG, encode(cur, fw, r, quality)) }
                val seq = sent.incrementAndGet()
                flow.onSent(seq, rects.sumOf { it.data.size })
                session.send(HostMsg.Frame(seq, fw, fh, rects))
                val t = prev; prev = cur; cur = t
                prevValid = true
            }
        } finally {
            capture.close()
            scaler?.close()
            Win.keepAwake(false)
        }
    }

    /** Marca em [out] os blocos diferentes entre [a] e [b]. Devolve quantos. */
    private fun diff(a: ByteArray, b: ByteArray, w: Int, h: Int, cols: Int, rows: Int, out: BooleanArray): Int {
        var count = 0
        for (ty in 0 until rows) {
            val y0 = ty * TILE
            val th = minOf(TILE, h - y0)
            for (tx in 0 until cols) {
                val x0 = tx * TILE
                val bytes = minOf(TILE, w - x0) * 4
                var y = y0
                var changed = false
                while (y < y0 + th) {
                    val off = (y * w + x0) * 4
                    if (Arrays.mismatch(a, off, off + bytes, b, off, off + bytes) >= 0) { changed = true; break }
                    y++
                }
                if (changed) { out[ty * cols + tx] = true; count++ }
            }
        }
        return count
    }

    /** Junta blocos vizinhos em retângulos (faixas horizontais que se repetem nas linhas de baixo). */
    private fun merge(dirty: BooleanArray, cols: Int, rows: Int, w: Int, h: Int): List<Rgn> {
        val result = ArrayList<Rgn>()
        var open = HashMap<Long, Rgn>()
        for (ty in 0 until rows) {
            val th = minOf(TILE, h - ty * TILE)
            val next = HashMap<Long, Rgn>()
            var tx = 0
            while (tx < cols) {
                if (!dirty[ty * cols + tx]) { tx++; continue }
                val start = tx
                while (tx < cols && dirty[ty * cols + tx]) tx++
                val key = (start.toLong() shl 32) or tx.toLong()
                val r = open.remove(key)?.also { it.h += th }
                    ?: Rgn(start * TILE, ty * TILE, minOf(tx * TILE, w) - start * TILE, th)
                next[key] = r
            }
            result += open.values
            open = next
        }
        result += open.values
        return result
    }

    private fun encode(frame: ByteArray, fw: Int, r: Rgn, quality: Int): ByteArray {
        val tmp = ByteArray(r.w * r.h * 4)
        for (row in 0 until r.h) System.arraycopy(frame, ((r.y + row) * fw + r.x) * 4, tmp, row * r.w * 4, r.w * 4)
        val img = Image.makeRaster(ImageInfo(r.w, r.h, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), tmp, r.w * 4)
        try {
            return img.encodeToData(EncodedImageFormat.JPEG, quality)?.bytes ?: throw IllegalStateException("JPEG falhou")
        } finally {
            img.close()
        }
    }

    /** Reduz a imagem com filtro de qualidade (texto legível no celular). */
    private class Scaler(val sw: Int, val sh: Int, val dw: Int, val dh: Int) : AutoCloseable {
        private val dstInfo = ImageInfo(dw, dh, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        private val surface = Surface.makeRaster(dstInfo)
        private val bitmap = Bitmap().apply { allocPixels(dstInfo) }

        fun matches(a: Int, b: Int, c: Int, d: Int) = a == sw && b == sh && c == dw && d == dh

        fun scale(src: ByteArray, dst: ByteArray) {
            val img = Image.makeRaster(ImageInfo(sw, sh, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), src, sw * 4)
            try {
                surface.canvas.drawImageRect(img, Rect.makeWH(sw.toFloat(), sh.toFloat()), Rect.makeWH(dw.toFloat(), dh.toFloat()), SamplingMode.MITCHELL, null, true)
            } finally {
                img.close()
            }
            surface.readPixels(bitmap, 0, 0)
            val px = bitmap.readPixels(dstInfo, dw * 4, 0, 0) ?: return
            System.arraycopy(px, 0, dst, 0, minOf(px.size, dst.size))
        }

        override fun close() {
            surface.close()
            bitmap.close()
        }
    }

    // ------------------------------------------------------------------ cursor e área de transferência

    private fun cursorLoop() {
        Win.dpiAware()
        var last: HostMsg.Cursor? = null
        while (running && session.isOpen) {
            val c = Win.cursor()
            if (c != null) {
                val s = screen
                val inside = c.x >= s.x && c.y >= s.y && c.x < s.x + s.width && c.y < s.y + s.height
                val msg = HostMsg.Cursor(
                    ((c.x - s.x).toLong() * frameW / s.width).toInt(),
                    ((c.y - s.y).toLong() * frameH / s.height).toInt(),
                    c.shape, c.visible && inside,
                )
                if (msg != last) { session.send(msg); last = msg }
            }
            Thread.sleep(33)
        }
    }

    private fun readClipboard(): String? = runCatching {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        if (cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) cb.getData(DataFlavor.stringFlavor) as? String else null
    }.getOrNull()

    private fun setClipboard(text: String) {
        clipboardFromViewer = text
        SwingUtilities.invokeLater { runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }
    }

    /** Ctrl+[vk], sem as teclas que quem acessa deixou presas (Shift preso viraria Ctrl+Shift+V). */
    private fun ctrlCombo(vk: Int) {
        val held = heldKeys.toList()
        held.forEach { Win.key(it, false) }
        Win.key(Vk.CONTROL, true)
        Win.key(vk, true)
        Win.key(vk, false)
        Win.key(Vk.CONTROL, false)
        held.forEach { Win.key(it, true) }
        input()
    }

    private fun paste(text: String) {
        if (text.isEmpty()) return
        clipboardFromViewer = text
        // Outro programa pode estar usando a área de transferência por um instante.
        val ok = (1..10).any {
            runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }.isSuccess
                .also { done -> if (!done) Thread.sleep(30) }
        }
        if (ok) ctrlCombo('V'.code) else { Win.text(text); input() }
    }

    /** Responde com o texto copiado. [before] != null: espera a cópia que acabou de ser pedida terminar. */
    private fun replyClipboard(before: Int?) {
        if (before != null) {
            val end = System.currentTimeMillis() + 1_500
            while (Win.clipboardSequence() == before && System.currentTimeMillis() < end) Thread.sleep(30)
            if (Win.clipboardSequence() == before) {
                session.send(HostMsg.Notice("Nada selecionado no PC para copiar"))
                return
            }
            Thread.sleep(80) // alguns programas gravam a cópia em etapas
        }
        var text: String? = null
        for (i in 1..8) {
            text = readClipboard()
            if (!text.isNullOrEmpty()) break
            Thread.sleep(50)
        }
        when {
            text.isNullOrEmpty() -> session.send(HostMsg.Notice("O que está copiado no PC não é texto"))
            text.length > RemoteProtocol.MAX_TEXT / 4 -> session.send(HostMsg.Notice("O texto copiado no PC é grande demais"))
            else -> session.send(HostMsg.Clipboard(text))
        }
    }

    private fun clipboardLoop() {
        var lastSeen = readClipboard()
        while (running && session.isOpen) {
            Thread.sleep(800)
            val now = readClipboard() ?: continue
            if (now == lastSeen) continue
            lastSeen = now
            if (now == clipboardFromViewer || now.length > RemoteProtocol.MAX_TEXT / 4) continue
            session.send(HostMsg.Clipboard(now))
        }
    }
}
