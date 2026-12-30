package zeus.desktop.remote

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.BaseTSD
import com.sun.jna.platform.win32.GDI32
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinGDI
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import zeus.core.remote.RemoteProtocol
import zeus.core.remote.RemoteScreen
import zeus.core.remote.Vk
import java.util.concurrent.ConcurrentHashMap

/** Funções do user32/gdi32 que o jna-platform não traz. */
@Suppress("FunctionName")
internal interface User32Extra : StdCallLibrary {
    fun SetThreadDpiAwarenessContext(ctx: Pointer?): Pointer?
    fun GetCursorInfo(info: CursorInfo): Boolean
    fun LoadCursorW(instance: Pointer?, id: Pointer?): Pointer?
    fun OpenInputDesktop(flags: Int, inherit: Boolean, access: Int): Pointer?
    fun CloseDesktop(desktop: Pointer?): Boolean
    fun MapVirtualKeyW(code: Int, mapType: Int): Int
    fun GetClipboardSequenceNumber(): Int
    fun SetThreadDesktop(desktop: Pointer?): Boolean
    fun GetUserObjectInformationW(handle: Pointer?, index: Int, info: Pointer?, length: Int, needed: IntByReference?): Boolean
    fun GetKeyState(vk: Int): Short
    fun GetKeyboardLayout(thread: Int): Pointer?
    fun VkKeyScanExW(ch: Char, layout: Pointer?): Short
    fun ToUnicodeEx(vk: Int, scan: Int, state: ByteArray, out: CharArray, size: Int, flags: Int, layout: Pointer?): Int

    companion object {
        val I: User32Extra = Native.load("user32", User32Extra::class.java, W32APIOptions.DEFAULT_OPTIONS)
    }
}

@Suppress("FunctionName")
internal interface Gdi32Extra : StdCallLibrary {
    fun GdiFlush(): Boolean

    companion object {
        val I: Gdi32Extra = Native.load("gdi32", Gdi32Extra::class.java, W32APIOptions.DEFAULT_OPTIONS)
    }
}

@Suppress("FunctionName")
internal interface Wtsapi32Extra : StdCallLibrary {
    fun WTSQueryUserToken(session: Int, token: WinNT.HANDLEByReference): Boolean
    fun WTSLogoffSession(server: Pointer?, session: Int, wait: Boolean): Boolean

    companion object {
        val I: Wtsapi32Extra = Native.load("wtsapi32", Wtsapi32Extra::class.java, W32APIOptions.DEFAULT_OPTIONS)
    }
}

@Suppress("PropertyName")
@Structure.FieldOrder("cbSize", "flags", "hCursor", "ptScreenPos")
internal class CursorInfo : Structure() {
    @JvmField var cbSize: Int = size()
    @JvmField var flags: Int = 0
    @JvmField var hCursor: Pointer? = null
    @JvmField var ptScreenPos: WinDef.POINT = WinDef.POINT()
}

/**
 * Acesso ao Windows para o acesso remoto: monitores, captura (GDI), cursor e entrada (SendInput).
 * Toda thread que usa estas funções trabalha em pixels físicos (consciente de DPI por monitor).
 */
internal object Win {
    private val dpiReady = ThreadLocal.withInitial { false }

    fun dpiAware() {
        if (dpiReady.get()) return
        dpiReady.set(true)
        // DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = -4
        runCatching { User32Extra.I.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L)) }
    }

    // ------------------------------------------------------------------ área de trabalho

    /**
     * Ligado só no serviço, que roda como SYSTEM: cada thread passa para a área de trabalho que está
     * na frente, inclusive a do login, a de bloqueio e a do UAC, que o Windows separa dos programas.
     */
    @Volatile var followDesktop = false
    private val desktops = ConcurrentHashMap<String, Pointer>()
    private val attached = ThreadLocal<String>()

    /** Põe esta thread na área de trabalho da frente e devolve o nome dela. Null = o Windows não deixou. */
    fun attach(): String? {
        val h = User32Extra.I.OpenInputDesktop(0, false, 0x10000000) ?: return null // GENERIC_ALL
        val name = desktopName(h)
        val known = name?.let { desktops.putIfAbsent(it, h) }
        if (name == null || known != null) User32Extra.I.CloseDesktop(h)
        if (name == null || attached.get() == name) return name
        if (!User32Extra.I.SetThreadDesktop(known ?: h)) return null
        attached.set(name)
        return name
    }

    private fun desktopName(h: Pointer): String? {
        val buf = Memory(512)
        val ok = User32Extra.I.GetUserObjectInformationW(h, 2, buf, buf.size().toInt(), IntByReference()) // UOI_NAME
        return if (ok) buf.getWideString(0) else null
    }

    private fun follow() { if (followDesktop) attach() }

    /** Sai da conta aberta na tela do PC (só funciona como SYSTEM). False = não há conta aberta. */
    fun signOut(): Boolean {
        val session = IntByReference()
        if (!Kernel32.INSTANCE.ProcessIdToSessionId(Kernel32.INSTANCE.GetCurrentProcessId(), session)) return false
        val token = WinNT.HANDLEByReference()
        if (!Wtsapi32Extra.I.WTSQueryUserToken(session.value, token)) return false
        Kernel32.INSTANCE.CloseHandle(token.value)
        return Wtsapi32Extra.I.WTSLogoffSession(null, session.value, false)
    }

    fun screens(): List<RemoteScreen> {
        dpiAware()
        follow()
        val found = ArrayList<Pair<WinUser.MONITORINFOEX, Int>>()
        User32.INSTANCE.EnumDisplayMonitors(null, null, { hMonitor, _, _, _ ->
            val info = WinUser.MONITORINFOEX()
            if (User32.INSTANCE.GetMonitorInfo(hMonitor, info).booleanValue()) found += info to found.size
            1
        }, WinDef.LPARAM(0))
        val list = found.map { (m, _) ->
            val r = m.rcMonitor
            Triple(r, (m.dwFlags and 1) != 0, Native.toString(m.szDevice))
        }.sortedWith(compareBy({ !it.second }, { it.first.left }, { it.first.top }))
        return list.mapIndexed { i, (r, primary, _) ->
            RemoteScreen(i, "Tela ${i + 1}", r.left, r.top, r.right - r.left, r.bottom - r.top, primary)
        }
    }

    /** False na tela de bloqueio, no UAC e em outras telas protegidas do Windows. */
    fun inputDesktopAvailable(): Boolean {
        if (followDesktop) return attach() != null
        val h = User32Extra.I.OpenInputDesktop(0, false, 0x0100) ?: return false // DESKTOP_SWITCHDESKTOP
        User32Extra.I.CloseDesktop(h)
        return true
    }

    fun keepAwake(on: Boolean) {
        // ES_CONTINUOUS | ES_SYSTEM_REQUIRED | ES_DISPLAY_REQUIRED (vale para a thread que chamou)
        val flags = if (on) (0x80000000.toInt() or 0x1 or 0x2) else 0x80000000.toInt()
        runCatching { Kernel32.INSTANCE.SetThreadExecutionState(flags) }
    }

    // ------------------------------------------------------------------ cursor

    private val standardCursors: Map<Pointer, Int> by lazy {
        val ids = mapOf(
            32512 to RemoteProtocol.CURSOR_ARROW, 32513 to RemoteProtocol.CURSOR_TEXT, 32514 to RemoteProtocol.CURSOR_WAIT,
            32515 to RemoteProtocol.CURSOR_CROSS, 32642 to RemoteProtocol.CURSOR_RESIZE_D1, 32643 to RemoteProtocol.CURSOR_RESIZE_D2,
            32644 to RemoteProtocol.CURSOR_RESIZE_H, 32645 to RemoteProtocol.CURSOR_RESIZE_V, 32646 to RemoteProtocol.CURSOR_MOVE,
            32649 to RemoteProtocol.CURSOR_HAND, 32650 to RemoteProtocol.CURSOR_WAIT,
        )
        val out = HashMap<Pointer, Int>()
        for ((id, shape) in ids) User32Extra.I.LoadCursorW(null, Pointer.createConstant(id.toLong()))?.let { out[it] = shape }
        out
    }

    class CursorState(val x: Int, val y: Int, val shape: Int, val visible: Boolean)

    fun cursor(): CursorState? {
        dpiAware()
        follow()
        val info = CursorInfo()
        if (!User32Extra.I.GetCursorInfo(info)) return null
        val shape = info.hCursor?.let { standardCursors[it] } ?: RemoteProtocol.CURSOR_ARROW
        return CursorState(info.ptScreenPos.x, info.ptScreenPos.y, shape, (info.flags and 1) != 0)
    }

    // ------------------------------------------------------------------ entrada

    private const val MOUSEEVENTF_MOVE = 0x0001
    private const val MOUSEEVENTF_LEFTDOWN = 0x0002
    private const val MOUSEEVENTF_LEFTUP = 0x0004
    private const val MOUSEEVENTF_RIGHTDOWN = 0x0008
    private const val MOUSEEVENTF_RIGHTUP = 0x0010
    private const val MOUSEEVENTF_MIDDLEDOWN = 0x0020
    private const val MOUSEEVENTF_MIDDLEUP = 0x0040
    private const val MOUSEEVENTF_WHEEL = 0x0800
    private const val MOUSEEVENTF_HWHEEL = 0x1000
    private const val MOUSEEVENTF_VIRTUALDESK = 0x4000
    private const val MOUSEEVENTF_ABSOLUTE = 0x8000
    private const val KEYEVENTF_EXTENDEDKEY = 0x1
    private const val KEYEVENTF_KEYUP = 0x2
    private const val KEYEVENTF_UNICODE = 0x4

    private val extendedKeys = setOf(
        Vk.INSERT, Vk.DELETE, Vk.HOME, Vk.END, Vk.PRIOR, Vk.NEXT, Vk.LEFT, Vk.UP, Vk.RIGHT, Vk.DOWN,
        Vk.LWIN, 0x5C, Vk.APPS, 0xA3, 0xA5, 0x90, 0x6F, Vk.SNAPSHOT,
    )

    private fun mouse(flags: Int, dx: Int = 0, dy: Int = 0, data: Int = 0): WinUser.INPUT {
        val input = WinUser.INPUT()
        input.type = WinDef.DWORD(WinUser.INPUT.INPUT_MOUSE.toLong())
        input.input.setType("mi")
        input.input.mi.dx = WinDef.LONG(dx.toLong())
        input.input.mi.dy = WinDef.LONG(dy.toLong())
        input.input.mi.mouseData = WinDef.DWORD(data.toLong() and 0xffffffffL)
        input.input.mi.dwFlags = WinDef.DWORD(flags.toLong())
        input.input.mi.time = WinDef.DWORD(0)
        input.input.mi.dwExtraInfo = BaseTSD.ULONG_PTR(0)
        return input
    }

    private fun keyboard(vk: Int, scan: Int, flags: Int): WinUser.INPUT {
        val input = WinUser.INPUT()
        input.type = WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
        input.input.setType("ki")
        input.input.ki.wVk = WinDef.WORD(vk.toLong())
        input.input.ki.wScan = WinDef.WORD(scan.toLong())
        input.input.ki.dwFlags = WinDef.DWORD(flags.toLong())
        input.input.ki.time = WinDef.DWORD(0)
        input.input.ki.dwExtraInfo = BaseTSD.ULONG_PTR(0)
        return input
    }

    private fun sendOne(input: WinUser.INPUT) {
        follow()
        input.write()
        User32.INSTANCE.SendInput(WinDef.DWORD(1), arrayOf(input), input.size())
    }

    /** Move o cursor para (x, y) em pixels físicos da área de trabalho. */
    fun moveTo(x: Int, y: Int) {
        dpiAware()
        follow()
        val vx = User32.INSTANCE.GetSystemMetrics(76)
        val vy = User32.INSTANCE.GetSystemMetrics(77)
        val vw = User32.INSTANCE.GetSystemMetrics(78).coerceAtLeast(2)
        val vh = User32.INSTANCE.GetSystemMetrics(79).coerceAtLeast(2)
        val nx = (((x - vx) * 65536L + 32768) / vw).toInt().coerceIn(0, 65535)
        val ny = (((y - vy) * 65536L + 32768) / vh).toInt().coerceIn(0, 65535)
        sendOne(mouse(MOUSEEVENTF_MOVE or MOUSEEVENTF_ABSOLUTE or MOUSEEVENTF_VIRTUALDESK, nx, ny))
    }

    /** Um passo de ida e volta, só para acender a tela que o Windows apagou. */
    fun nudge() {
        sendOne(mouse(MOUSEEVENTF_MOVE, 1))
        sendOne(mouse(MOUSEEVENTF_MOVE, -1))
    }

    fun button(button: Int, down: Boolean) {
        val flag = when (button) {
            RemoteProtocol.BTN_RIGHT -> if (down) MOUSEEVENTF_RIGHTDOWN else MOUSEEVENTF_RIGHTUP
            RemoteProtocol.BTN_MIDDLE -> if (down) MOUSEEVENTF_MIDDLEDOWN else MOUSEEVENTF_MIDDLEUP
            else -> if (down) MOUSEEVENTF_LEFTDOWN else MOUSEEVENTF_LEFTUP
        }
        sendOne(mouse(flag))
    }

    fun wheel(dx: Int, dy: Int) {
        if (dy != 0) sendOne(mouse(MOUSEEVENTF_WHEEL, data = dy))
        if (dx != 0) sendOne(mouse(MOUSEEVENTF_HWHEEL, data = dx))
    }

    fun key(vk: Int, down: Boolean) {
        val scan = User32Extra.I.MapVirtualKeyW(vk, 0) // MAPVK_VK_TO_VSC
        var flags = if (down) 0 else KEYEVENTF_KEYUP
        if (vk in extendedKeys) flags = flags or KEYEVENTF_EXTENDEDKEY
        sendOne(keyboard(vk, scan, flags))
    }

    /** Muda a cada cópia feita em qualquer programa. */
    fun clipboardSequence(): Int = User32Extra.I.GetClipboardSequenceNumber()

    /** Digita o texto como caracteres Unicode (acentos e símbolos saem iguais em qualquer layout). */
    fun text(s: String) {
        for (ch in s) {
            when (ch) {
                '\n' -> { key(Vk.RETURN, true); key(Vk.RETURN, false) }
                '\r' -> Unit
                '\t' -> { key(Vk.TAB, true); key(Vk.TAB, false) }
                else -> if (!followDesktop || !typeAsKeys(ch)) {
                    sendOne(keyboard(0, ch.code, KEYEVENTF_UNICODE))
                    sendOne(keyboard(0, ch.code, KEYEVENTF_UNICODE or KEYEVENTF_KEYUP))
                }
            }
        }
    }

    /**
     * Digita [ch] pelas teclas do layout em uso, como num teclado de verdade: nem todo campo de senha
     * do Windows aceita caracteres Unicode avulsos. False = não existe tecla simples para ele.
     */
    private fun typeAsKeys(ch: Char): Boolean {
        follow()
        val thread = User32.INSTANCE.GetForegroundWindow()?.let { User32.INSTANCE.GetWindowThreadProcessId(it, null) } ?: 0
        val layout = User32Extra.I.GetKeyboardLayout(thread) ?: return false
        val found = User32Extra.I.VkKeyScanExW(ch, layout).toInt()
        val vk = found and 0xFF
        val modifiers = (found shr 8) and 0xFF
        if (found == -1 || modifiers > 1) return false // sem tecla, ou só com AltGr
        val state = ByteArray(256)
        if (modifiers == 1) state[Vk.SHIFT] = 0x80.toByte()
        val out = CharArray(8)
        // 4 = não mexe no estado do teclado. Negativo = tecla morta (acento), que sai sozinha com o espaço.
        val made = User32Extra.I.ToUnicodeEx(vk, User32Extra.I.MapVirtualKeyW(vk, 0), state, out, out.size, 4, layout)
        if (made >= 0 && (made != 1 || out[0] != ch)) return false
        val caps = (User32Extra.I.GetKeyState(Vk.CAPITAL).toInt() and 1) != 0
        val shift = (modifiers == 1) != (caps && ch.isLetter())
        if (shift) key(Vk.SHIFT, true)
        key(vk, true)
        key(vk, false)
        if (shift) key(Vk.SHIFT, false)
        if (made < 0) { key(Vk.SPACE, true); key(Vk.SPACE, false) }
        return true
    }
}

/** Captura de uma região da tela por GDI (BitBlt) para um buffer BGRA. */
internal class GdiCapture : AutoCloseable {
    private var width = 0
    private var height = 0
    private var memDc: WinDef.HDC? = null
    private var bitmap: WinDef.HBITMAP? = null
    private var previous: WinNT.HANDLE? = null
    private var bits: Pointer? = null
    private var desktop: String? = null

    private fun ensure(w: Int, h: Int) {
        if (w == width && h == height && memDc != null) return
        close()
        val screen = User32.INSTANCE.GetDC(null)
        try {
            val dc = GDI32.INSTANCE.CreateCompatibleDC(screen)
            val info = WinGDI.BITMAPINFO()
            info.bmiHeader.biWidth = w
            info.bmiHeader.biHeight = -h // de cima para baixo
            info.bmiHeader.biPlanes = 1
            info.bmiHeader.biBitCount = 32
            info.bmiHeader.biCompression = WinGDI.BI_RGB
            val ptr = PointerByReference()
            val bmp = GDI32.INSTANCE.CreateDIBSection(dc, info, WinGDI.DIB_RGB_COLORS, ptr, null, 0)
                ?: throw IllegalStateException("CreateDIBSection falhou")
            previous = GDI32.INSTANCE.SelectObject(dc, bmp)
            memDc = dc
            bitmap = bmp
            bits = ptr.value
            width = w
            height = h
        } finally {
            User32.INSTANCE.ReleaseDC(null, screen)
        }
    }

    /** Copia a região para [dst] (w*h*4 bytes, BGRA). False se o Windows não deixar (tela protegida). */
    fun grab(x: Int, y: Int, w: Int, h: Int, dst: ByteArray): Boolean {
        Win.dpiAware()
        if (Win.followDesktop) {
            val now = Win.attach() ?: return false
            if (now != desktop) { close(); desktop = now }
        }
        ensure(w, h)
        val screen = User32.INSTANCE.GetDC(null) ?: return false
        val ok = try {
            GDI32.INSTANCE.BitBlt(memDc, 0, 0, w, h, screen, x, y, 0x00CC0020) // SRCCOPY
        } finally {
            User32.INSTANCE.ReleaseDC(null, screen)
        }
        if (!ok) return false
        Gdi32Extra.I.GdiFlush()
        bits!!.read(0, dst, 0, w * h * 4)
        return true
    }

    override fun close() {
        val dc = memDc ?: return
        previous?.let { GDI32.INSTANCE.SelectObject(dc, it) }
        bitmap?.let { GDI32.INSTANCE.DeleteObject(it) }
        GDI32.INSTANCE.DeleteDC(dc)
        memDc = null
        bitmap = null
        bits = null
        previous = null
        width = 0
        height = 0
    }
}
