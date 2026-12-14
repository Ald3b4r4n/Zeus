package zeus.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun tipoDesconhecidoEIgnorado() {
        assertNull(ViewerMsg.decode(99, ByteArray(4)))
    }
}
