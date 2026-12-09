package zeus.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameFlowTest {
    private var nowMs = 0L
    private fun flow() = FrameFlow { nowMs * 1_000_000 }

    @Test
    fun sempreDeixaDoisQuadrosAntesDeMedir() {
        val f = flow()
        assertTrue(f.canSend()); f.onSent(1, 200_000)
        assertTrue(f.canSend()); f.onSent(2, 200_000)
        assertFalse(f.canSend(), "sem medição, não passa de 2")
    }

    @Test
    fun latenciaAltaComQuadrosPequenosDeixaMaisQuadrosACaminho() {
        val f = flow()
        // Rede com 140 ms de ida e volta, quadros de 6 KB (digitação, mouse).
        var seq = 0
        repeat(20) {
            f.onSent(++seq, 6_000); f.onSent(++seq, 6_000)
            nowMs += 140
            f.onAck(seq)
        }
        f.onSent(++seq, 6_000); f.onSent(++seq, 6_000)
        assertTrue(f.canSend(), "quadros pequenos cabem no mínimo de bytes em trânsito")
        f.onSent(++seq, 6_000)
        assertTrue(f.inFlight() > FrameFlow.MIN_IN_FLIGHT)
    }

    @Test
    fun quadrosGrandesEmRedeLentaFicamEmDois() {
        val f = flow()
        // 300 KB por quadro, rede de ~1 MB/s: cada quadro leva ~300 ms para chegar.
        var seq = 0
        repeat(10) {
            f.onSent(++seq, 300_000)
            nowMs += 300
            f.onAck(seq)
        }
        f.onSent(++seq, 300_000); f.onSent(++seq, 300_000)
        assertFalse(f.canSend())
    }

    @Test
    fun filaCrescendoIndicaCongestionamento() {
        val f = flow()
        var seq = 0
        repeat(5) { f.onSent(++seq, 10_000); nowMs += 50; f.onAck(seq) }
        assertFalse(f.congested())
        assertTrue(f.relaxed())
        repeat(10) { f.onSent(++seq, 10_000); nowMs += 400; f.onAck(seq) }
        assertTrue(f.congested())
        assertFalse(f.relaxed())
        f.onSent(++seq, 1); f.onSent(++seq, 1)
        assertFalse(f.canSend(), "congestionado: não passa do mínimo")
        assertEquals(2, f.inFlight())
    }
}
