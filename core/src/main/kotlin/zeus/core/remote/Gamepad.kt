package zeus.core.remote

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Estado do controle no formato do XInput (Xbox 360): é exatamente o que o jogo lê no PC. */
data class PadState(
    val buttons: Int = 0,
    /** Gatilhos, 0..255. */
    val lt: Int = 0,
    val rt: Int = 0,
    /** Analógicos, -32768..32767; positivo = direita e para cima. */
    val lx: Int = 0,
    val ly: Int = 0,
    val rx: Int = 0,
    val ry: Int = 0,
) {
    companion object { val NEUTRAL = PadState() }
}

/** Botões do XInput e as contas do controle na tela. */
object Pad {
    const val UP = 0x0001
    const val DOWN = 0x0002
    const val LEFT = 0x0004
    const val RIGHT = 0x0008
    const val MENU = 0x0010
    const val VIEW = 0x0020
    const val L3 = 0x0040
    const val R3 = 0x0080
    const val LB = 0x0100
    const val RB = 0x0200
    const val GUIDE = 0x0400
    const val A = 0x1000
    const val B = 0x2000
    const val X = 0x4000
    const val Y = 0x8000

    /** Deslocamento do dedo ([dy] para baixo, como na tela) -> analógico. [travel] = fim do curso. */
    fun stick(dx: Float, dy: Float, travel: Float): Pair<Int, Int> {
        val d = hypot(dx, dy)
        if (d < 0.5f || travel <= 0f) return 0 to 0
        val k = minOf(1f, d / travel) / d
        return axis(dx * k) to axis(-dy * k)
    }

    private fun axis(v: Float) = (v * 32767).roundToInt().coerceIn(-32768, 32767)

    /** Direcional em 8 direções, a partir do centro; perto do centro não aperta nada. */
    fun dpad(dx: Float, dy: Float, radius: Float): Int {
        if (hypot(dx, dy) < radius * 0.22f) return 0
        val eighth = ((atan2(-dy, dx) / (PI / 4)).roundToInt() + 8) % 8 // 0 = direita, anti-horário
        return when (eighth) {
            0 -> RIGHT
            1 -> RIGHT or UP
            2 -> UP
            3 -> UP or LEFT
            4 -> LEFT
            5 -> LEFT or DOWN
            6 -> DOWN
            else -> DOWN or RIGHT
        }
    }

    /** Gatilho: encostar = fundo; arrastar o dedo para baixo alivia aos poucos. */
    fun trigger(dy: Float, travel: Float): Int =
        ((1f - ((dy - travel * 0.15f) / travel)).coerceIn(0.05f, 1f) * 255).roundToInt()
}
