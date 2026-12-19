package zeus.desktop.remote

import com.sun.jna.Memory
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.SetupApi
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import zeus.core.remote.PadState

/**
 * Controle de Xbox virtual pelo driver ViGEmBus: o Windows e os jogos veem um controle de Xbox 360 com
 * fio. Fala direto com o driver (formato em BusShared.h do ViGEmClient). Se o Zeus fechar ou cair, o
 * driver desconecta o controle sozinho.
 */
internal class VirtualPad private constructor(private val bus: WinNT.HANDLE, private val serial: Int) : AutoCloseable {
    private var open = true

    /** Envia o estado completo. Chamadas repetidas são baratas. */
    @Synchronized
    fun submit(s: PadState): Boolean {
        if (!open) return false
        val m = Memory(20)
        m.setInt(0, 20)
        m.setInt(4, serial)
        m.setShort(8, s.buttons.toShort())
        m.setByte(10, s.lt.coerceIn(0, 255).toByte())
        m.setByte(11, s.rt.coerceIn(0, 255).toByte())
        m.setShort(12, s.lx.toShort())
        m.setShort(14, s.ly.toShort())
        m.setShort(16, s.rx.toShort())
        m.setShort(18, s.ry.toShort())
        return control(bus, SUBMIT, m)
    }

    @Synchronized
    override fun close() {
        if (!open) return
        submit(PadState.NEUTRAL)
        open = false
        control(bus, UNPLUG, header(8, serial))
        Kernel32.INSTANCE.CloseHandle(bus)
    }

    companion object {
        // CTL_CODE(FILE_DEVICE_BUS_EXTENDER, função, METHOD_BUFFERED, FILE_WRITE_DATA)
        private fun code(function: Int) = (0x2A shl 16) or (2 shl 14) or (function shl 2)
        private val PLUGIN = code(0x801)
        private val UNPLUG = code(0x802)
        private val CHECK_VERSION = code(0x803)
        private val WAIT_READY = code(0x804)
        private val SUBMIT = code(0xA02)
        private const val MAX_PADS = 16
        private val busId = Guid.GUID("{96E42B22-F5E9-42F8-B043-ED0F932F014F}")

        private fun header(size: Int, value: Int) = Memory(size.toLong()).apply { clear(); setInt(0, size); setInt(4, value) }

        private fun control(bus: WinNT.HANDLE, code: Int, m: Memory): Boolean =
            Kernel32.INSTANCE.DeviceIoControl(bus, code, m, m.size().toInt(), m, m.size().toInt(), IntByReference(), null)

        private fun busPath(): String? {
            val api = SetupApi.INSTANCE
            val set = api.SetupDiGetClassDevs(busId, null, null, SetupApi.DIGCF_PRESENT or SetupApi.DIGCF_DEVICEINTERFACE)
            if (set == null || set == WinBase.INVALID_HANDLE_VALUE) return null
            try {
                val itf = SetupApi.SP_DEVICE_INTERFACE_DATA()
                if (!api.SetupDiEnumDeviceInterfaces(set, null, busId, 0, itf)) return null
                val need = IntByReference()
                api.SetupDiGetDeviceInterfaceDetail(set, itf, null, 0, need, null)
                if (need.value <= 4) return null
                val detail = Memory(need.value.toLong()).apply { clear(); setInt(0, if (com.sun.jna.Native.POINTER_SIZE == 8) 8 else 6) }
                if (!api.SetupDiGetDeviceInterfaceDetail(set, itf, detail, need.value, null, null)) return null
                return detail.getWideString(4)
            } finally {
                api.SetupDiDestroyDeviceInfoList(set)
            }
        }

        val driverInstalled: Boolean get() = runCatching { busPath() != null }.getOrDefault(false)

        /** Conecta um controle. Lança [IllegalStateException] com o motivo para mostrar à pessoa. */
        fun plug(): VirtualPad {
            val path = runCatching { busPath() }.getOrNull()
                ?: error("Falta o driver do controle no PC (ViGEmBus, gratuito). No Zeus do PC, abra Acesso remoto → Gamepad do celular → Baixar o ViGEmBus, instale e tente de novo.")
            val bus = Kernel32.INSTANCE.CreateFile(
                path, WinNT.GENERIC_READ or WinNT.GENERIC_WRITE, WinNT.FILE_SHARE_READ or WinNT.FILE_SHARE_WRITE,
                null, WinNT.OPEN_EXISTING, WinNT.FILE_ATTRIBUTE_NORMAL, null,
            )
            check(bus != null && bus != WinBase.INVALID_HANDLE_VALUE) { "O driver do controle (ViGEmBus) não abriu. Reinicie o PC e tente de novo." }
            try {
                check(control(bus, CHECK_VERSION, header(8, 1))) { "A versão do ViGEmBus deste PC não serve. Instale a 1.22." }
                for (serial in 1..MAX_PADS) {
                    val target = header(16, serial).apply { setShort(12, 0x045E); setShort(14, 0x028E) } // tipo 0 = Xbox 360 com fio
                    if (!control(bus, PLUGIN, target)) continue // número em uso por outro programa
                    control(bus, WAIT_READY, header(8, serial))
                    return VirtualPad(bus, serial)
                }
                error("O Windows não aceitou mais um controle. Desconecte outros e tente de novo.")
            } catch (e: Throwable) {
                Kernel32.INSTANCE.CloseHandle(bus)
                throw e
            }
        }
    }
}

/** Um controle por aparelho que acessa. Se ele reconecta, o mesmo controle continua (o jogo nem percebe). */
internal object GamepadBridge {
    const val INSTALL_URL = "https://github.com/nefarius/ViGEmBus/releases/latest"

    /** Sem notícias do celular por este tempo com algo apertado (rede travada): solta tudo. */
    private const val SILENCE_MS = 1_500L

    private class Entry(var owner: Any, val pad: VirtualPad) {
        var last = PadState.NEUTRAL
        var at = 0L

        fun set(s: PadState) { if (s != last) { last = s; pad.submit(s) } }
    }

    private val pads = HashMap<String, Entry>()

    val installed: Boolean get() = VirtualPad.driverInstalled

    /** Devolve null se conectou, ou o motivo. */
    @Synchronized
    fun start(owner: Any, viewerId: String): String? {
        pads[viewerId]?.let { it.owner = owner; it.set(PadState.NEUTRAL); return null }
        return try {
            pads[viewerId] = Entry(owner, VirtualPad.plug())
            watch()
            null
        } catch (e: Throwable) {
            e.message ?: "Não foi possível criar o controle no PC"
        }
    }

    @Synchronized
    fun input(owner: Any, viewerId: String, state: PadState) {
        val e = pads[viewerId]?.takeIf { it.owner === owner } ?: return
        e.at = System.currentTimeMillis()
        e.set(state)
    }

    private var watcher: Thread? = null

    private fun watch() {
        if (watcher != null) return
        watcher = kotlin.concurrent.thread(name = "zeus-gamepad", isDaemon = true) {
            while (true) {
                Thread.sleep(250)
                val done = synchronized(this) {
                    val now = System.currentTimeMillis()
                    pads.values.forEach { if (now - it.at > SILENCE_MS) it.set(PadState.NEUTRAL) }
                    if (pads.isEmpty()) watcher = null
                    pads.isEmpty()
                }
                if (done) break
            }
        }
    }

    @Synchronized
    fun stop(owner: Any, viewerId: String) {
        if (pads[viewerId]?.owner === owner) pads.remove(viewerId)?.pad?.close()
    }
}
