package zeus.core.remote

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GamepadTest {
    @Test
    fun analogicoTemCursoCompletoESentidoDoXbox() {
        assertEquals(0 to 0, Pad.stick(0f, 0f, 50f))
        assertEquals(32767 to 0, Pad.stick(50f, 0f, 50f))
        assertEquals(0 to 32767, Pad.stick(0f, -80f, 50f)) // dedo para cima = positivo, sem passar do limite
        assertEquals(0 to -32767, Pad.stick(0f, 50f, 50f))
        val (x, y) = Pad.stick(500f, 500f, 50f)
        assertTrue(abs(x - 23170) < 3 && abs(y + 23170) < 3, "$x $y") // diagonal no círculo
        assertEquals(16384, Pad.stick(25f, 0f, 50f).first)
    }

    @Test
    fun direcionalEmOitoDirecoes() {
        assertEquals(0, Pad.dpad(2f, 2f, 50f))
        assertEquals(Pad.UP, Pad.dpad(0f, -30f, 50f))
        assertEquals(Pad.DOWN, Pad.dpad(0f, 30f, 50f))
        assertEquals(Pad.LEFT, Pad.dpad(-30f, 1f, 50f))
        assertEquals(Pad.RIGHT, Pad.dpad(30f, 0f, 50f))
        assertEquals(Pad.UP or Pad.RIGHT, Pad.dpad(30f, -30f, 50f))
        assertEquals(Pad.DOWN or Pad.LEFT, Pad.dpad(-30f, 30f, 50f))
        assertEquals(Pad.UP or Pad.LEFT, Pad.dpad(-30f, -30f, 50f))
        assertEquals(Pad.DOWN or Pad.RIGHT, Pad.dpad(30f, 30f, 50f))
    }

    @Test
    fun gatilhoEncostaNoFundoEAliviaArrastando() {
        assertEquals(255, Pad.trigger(0f, 60f))
        assertTrue(Pad.trigger(40f, 60f) in 100..150)
        assertTrue(Pad.trigger(500f, 60f) in 1..20)
    }

    @Test
    fun mensagensIdaEVolta() {
        val s = PadState(Pad.A or Pad.Y or Pad.GUIDE, 255, 1, -32768, 32767, -1, 0)
        for (m in listOf(ViewerMsg.Gamepad(true), ViewerMsg.Gamepad(false), ViewerMsg.PadInput(s))) {
            val (t, d) = m.encode()
            assertEquals(m, ViewerMsg.decode(t, d))
        }
        for (m in listOf(HostMsg.GamepadState(true, null), HostMsg.GamepadState(false, "Falta o driver"))) {
            val (t, d) = m.encode()
            assertEquals(m, HostMsg.decode(t, d))
        }
    }
}
