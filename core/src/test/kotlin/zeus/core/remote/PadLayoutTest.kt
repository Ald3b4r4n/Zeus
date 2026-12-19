package zeus.core.remote

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PadLayoutTest {
    private val sizes = listOf(Triple(2772f, 1280f, 3.25f), Triple(2400f, 1080f, 2.75f), Triple(1280f, 720f, 2f), Triple(2000f, 1200f, 1.5f), Triple(1080f, 2400f, 2.75f))
    private fun layouts() = sizes.map { (w, h, d) -> Triple(w, h, PadLayout(w, h, d, left = 100f, top = 12f, right = 24f)) }
    private fun PadLayout.key(label: String) = keys.first { it.label == label }

    @Test
    fun temTodosOsBotoesDoXbox() {
        val bits = layouts().first().third.keys.fold(0) { a, k -> a or k.bit }
        assertEquals(Pad.A or Pad.B or Pad.X or Pad.Y or Pad.LB or Pad.RB or Pad.L3 or Pad.R3 or Pad.MENU or Pad.VIEW or Pad.GUIDE, bits)
        for (k in PadKind.entries) assertTrue(layouts().first().third.keys.any { it.kind == k }, "$k")
    }

    @Test
    fun nadaSobrepostoNemForaDaTela() {
        for ((w, h, l) in layouts()) for (a in l.keys) {
            assertTrue(a.cx - a.hw >= 100f && a.cx + a.hw <= w - 24f && a.cy - a.hh >= 12f && a.cy + a.hh <= h, "${a.label} fora em $w x $h")
            for (b in l.keys) if (a !== b) {
                val gap = when {
                    a.round && b.round -> hypot(a.cx - b.cx, a.cy - b.cy) - a.hw - b.hw
                    a.round -> b.distance(a.cx, a.cy) - a.hw
                    b.round -> a.distance(b.cx, b.cy) - b.hw
                    else -> maxOf(abs(a.cx - b.cx) - a.hw - b.hw, abs(a.cy - b.cy) - a.hh - b.hh)
                }
                assertTrue(gap > 0f, "${a.kind} ${a.label} x ${b.kind} ${b.label} em $w x $h: $gap")
            }
        }
    }

    @Test
    fun variosDedosAoMesmoTempo() {
        val l = layouts().first().third
        val t = PadTouches(l)
        val stick = l.keys.first { it.kind == PadKind.LEFT_STICK }
        t.down(1, stick.cx, stick.cy)
        t.move(1, stick.cx, stick.cy - 900f)
        t.down(2, l.key("A").cx, l.key("A").cy)
        t.down(3, l.key("RT").cx, l.key("RT").cy)
        t.down(4, l.key("LB").cx, l.key("LB").cy)
        assertEquals(PadState(Pad.A or Pad.LB, rt = 255, ly = 32767), t.state())
        assertEquals(stick.hw * 0.75f, -t.knob(PadKind.LEFT_STICK).second, 0.5f)
        // desliza o polegar de A para B sem levantar; no meio, os dois
        t.move(2, (l.key("A").cx + l.key("B").cx) / 2, (l.key("A").cy + l.key("B").cy) / 2)
        assertEquals(Pad.A or Pad.B or Pad.LB, t.state().buttons)
        t.move(2, l.key("B").cx, l.key("B").cy)
        assertEquals(Pad.B or Pad.LB, t.state().buttons)
        for (id in 1L..4L) t.up(id, 0f, 0f)
        assertEquals(PadState.NEUTRAL, t.state())
    }

    @Test
    fun sairSoQuandoSoltaEmCima() {
        val l = layouts().first().third
        val t = PadTouches(l)
        val exit = l.key("✕ Sair")
        t.down(1, exit.cx, exit.cy)
        assertEquals(PadState.NEUTRAL, t.state())
        assertEquals(false, t.up(1, exit.cx + 500f, exit.cy))
        t.down(2, exit.cx, exit.cy)
        assertEquals(true, t.up(2, exit.cx, exit.cy))
        assertNull(t.down(3, 1386f, 640f)) // meio da tela
    }
}
