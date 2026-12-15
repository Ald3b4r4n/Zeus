package zeus.core.remote

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class ViewerMsgTest {
    @Test
    fun acaoDeSistemaIdaEVolta() {
        val (type, data) = ViewerMsg.Action(RemoteProtocol.ACTION_LOCK).encode()
        assertEquals(ViewerMsg.Action(RemoteProtocol.ACTION_LOCK), ViewerMsg.decode(type, data))
    }

    @Test
    fun pastasIdaEVolta() {
        val list = HostMsg.DirList(
            7, "C:\\Users", "C:\\",
            listOf(RemoteFile("Fotos", "C:\\Users\\Fotos", true, 0, 1), RemoteFile("a.txt", "C:\\Users\\a.txt", false, 12, 2)),
            null,
        )
        val (t, d) = list.encode()
        assertEquals(list, HostMsg.decode(t, d))
        val err = HostMsg.DirList(8, "X:\\", null, emptyList(), "Sem acesso")
        val (t2, d2) = err.encode()
        assertEquals(err, HostMsg.decode(t2, d2))
        for (m in listOf(ViewerMsg.ListDir(3, ""), ViewerMsg.Fetch(listOf("a", "b")), ViewerMsg.OpenPath("c"), ViewerMsg.UploadTo("d"), ViewerMsg.GetClipboard(true), ViewerMsg.GetClipboard(false), ViewerMsg.PasteText("olá\nção 😀"))) {
            val (mt, md) = m.encode()
            assertEquals(m, ViewerMsg.decode(mt, md))
        }
    }

    @Test
    fun microfoneIdaEVolta() {
        for (m in listOf(ViewerMsg.Mic(true), ViewerMsg.Mic(false))) {
            val (t, d) = m.encode()
            assertEquals(m, ViewerMsg.decode(t, d))
        }
        val pcm = ByteArray(640) { it.toByte() }
        val (t, d) = ViewerMsg.Audio(pcm).encode()
        assertContentEquals(pcm, (ViewerMsg.decode(t, d) as ViewerMsg.Audio).pcm)
        assertFails { ViewerMsg.decode(39, ByteArray(RemoteProtocol.MAX_AUDIO + 2)) }
        for (s in listOf(HostMsg.MicState(true, null), HostMsg.MicState(false, "Falta o microfone virtual"))) {
            val (st, sd) = s.encode()
            assertEquals(s, HostMsg.decode(st, sd))
        }
    }

    @Test
    fun tipoDesconhecidoEIgnorado() {
        assertNull(ViewerMsg.decode(99, ByteArray(4)))
    }
}
