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
    fun tipoDesconhecidoEIgnorado() {
        assertNull(ViewerMsg.decode(99, ByteArray(4)))
    }
}
