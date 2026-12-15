package zeus.desktop.remote

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/**
 * Microfones do Windows (Core Audio por COM, via JNA): listar, ler e trocar o padrão.
 * A troca usa IPolicyConfig, a mesma interface do painel de Som; ela não é documentada, então toda
 * falha aqui é tolerada: sem a troca, a pessoa escolhe o microfone virtual no próprio programa.
 */
object AudioDevices {
    data class Mic(val id: String, val name: String)

    /** Papéis do Windows: console, multimídia e comunicações. Cada um tem o seu microfone padrão. */
    const val ROLES = 3

    private const val CAPTURE = 1
    private const val ACTIVE = 1
    private const val CLSCTX_ALL = 23
    private const val VT_LPWSTR = 31

    private val enumeratorClass = Guid.CLSID("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    private val enumeratorId = Guid.IID("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    private val policyClass = Guid.CLSID("{870AF99C-171D-4F9E-AF0D-E63DF40C2BC9}")
    private val policyId = Guid.IID("{F8679F50-850A-41CF-9C72-430F290290C8}")
    private val friendlyName = Memory(20).apply {
        write(0, Guid.GUID("{A45C254E-DF1C-4EFD-8020-67D146A850E0}").also { it.write() }.pointer.getByteArray(0, 16), 0, 16)
        setInt(16, 14)
    }

    fun microphones(): List<Mic> = withEnumerator { en ->
        val coll = out { call(en, 3, CAPTURE, ACTIVE, it) }
        try {
            val n = IntByReference()
            check(call(coll, 3, n) == 0)
            (0 until n.value).mapNotNull { i -> runCatching { using(out { call(coll, 4, i, it) }) { Mic(idOf(it), nameOf(it)) } }.getOrNull() }
        } finally {
            call(coll, 2)
        }
    }.orEmpty()

    /** Id do microfone padrão de cada papel (null = nenhum). */
    fun defaultMicrophones(): List<String?> = withEnumerator { en ->
        (0 until ROLES).map { role -> runCatching { using(out { call(en, 4, CAPTURE, role, it) }) { idOf(it) } }.getOrNull() }
    } ?: List(ROLES) { null }

    fun setDefault(id: String, role: Int): Boolean = com {
        using(create(policyClass, policyId)) { call(it, 13, WString(id), role) == 0 }
    } ?: false

    // ------------------------------------------------------------------ COM

    private fun <T> withEnumerator(block: (Pointer) -> T): T? = com { using(create(enumeratorClass, enumeratorId), block) }

    private fun <T> com(block: () -> T): T? {
        val hr = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED)
        try {
            return runCatching(block).getOrNull()
        } finally {
            if (hr.toInt() >= 0) Ole32.INSTANCE.CoUninitialize()
        }
    }

    private fun create(clsid: Guid.CLSID, iid: Guid.IID): Pointer =
        out { Ole32.INSTANCE.CoCreateInstance(clsid, null, CLSCTX_ALL, iid, it).toInt() }

    private fun out(block: (PointerByReference) -> Int): Pointer {
        val ref = PointerByReference()
        val hr = block(ref)
        return ref.value?.takeIf { hr >= 0 } ?: throw IllegalStateException("COM 0x%08x".format(hr))
    }

    private fun <T> using(p: Pointer, block: (Pointer) -> T): T = try { block(p) } finally { call(p, 2) }

    /** Chama o método [index] da tabela virtual do objeto COM. */
    private fun call(obj: Pointer, index: Int, vararg args: Any?): Int {
        val method = obj.getPointer(0).getPointer(index.toLong() * com.sun.jna.Native.POINTER_SIZE)
        return Function.getFunction(method, Function.ALT_CONVENTION).invokeInt(arrayOf(obj, *args))
    }

    private fun idOf(device: Pointer): String {
        val p = out { call(device, 5, it) }
        return try { p.getWideString(0) } finally { Ole32.INSTANCE.CoTaskMemFree(p) }
    }

    private fun nameOf(device: Pointer): String = using(out { call(device, 4, 0, it) }) { store ->
        val value = Memory(24).apply { clear() }
        check(call(store, 5, friendlyName, value) == 0 && value.getShort(0).toInt() == VT_LPWSTR)
        val text = value.getPointer(8)
        try { text.getWideString(0) } finally { Ole32.INSTANCE.CoTaskMemFree(text) }
    }
}
