package zeus.core.remote

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class PadKind { BUTTON, FACE, LT, RT, LEFT_STICK, RIGHT_STICK, DPAD, EXIT }

/** Um controle na tela: centro e meia largura/altura, em pixels. [round] = círculo. */
class PadKey(val kind: PadKind, val label: String, val bit: Int, val cx: Float, val cy: Float, val hw: Float, val hh: Float = hw, val round: Boolean = true) {
    /** Distância do ponto até a borda; 0 ou menos = dentro. */
    fun distance(x: Float, y: Float): Float =
        if (round) hypot(x - cx, y - cy) - hw
        else hypot(max(abs(x - cx) - hw, 0f), max(abs(y - cy) - hh, 0f))
}

/**
 * Posição dos comandos como num controle de Xbox: analógico esquerdo em cima e direcional embaixo;
 * A/B/X/Y em cima e analógico direito embaixo; gatilhos e LB/RB no alto. [dp] = pixels por dp; os
 * recuos (câmera, cantos arredondados) vêm em pixels.
 */
class PadLayout(width: Float, height: Float, dp: Float, left: Float = 0f, top: Float = 0f, right: Float = 0f, bottom: Float = 0f) {
    private val w = width - left - right
    private val h = height - top - bottom

    /** Pixels por unidade do desenho (pensado para 760 x 372). */
    val unit: Float = min(min(w / 760f, h / 372f), dp * 1.35f).coerceAtLeast(0.1f)
    val keys: List<PadKey>

    init {
        val u = unit
        val l = left + 12 * u
        val r = left + w - 12 * u
        val t = top + 6 * u
        val b = top + h - 6 * u
        val mid = left + w / 2
        val face = 44 * u
        val fx = r - 78 * u
        val fy = t + 180 * u
        fun face(bit: Int, label: String, dx: Float, dy: Float) = PadKey(PadKind.FACE, label, bit, fx + dx, fy + dy, 27 * u)
        fun pill(kind: PadKind, label: String, bit: Int, slot: Float) = PadKey(kind, label, bit, mid + slot * 64 * u, t + 17 * u, 28 * u, 16 * u, round = false)
        keys = listOf(
            PadKey(PadKind.LT, "LT", 0, l + 48 * u, t + 23 * u, 46 * u, 22 * u, round = false),
            PadKey(PadKind.BUTTON, "LB", Pad.LB, l + 48 * u, t + 73 * u, 46 * u, 20 * u, round = false),
            PadKey(PadKind.RT, "RT", 0, r - 48 * u, t + 23 * u, 46 * u, 22 * u, round = false),
            PadKey(PadKind.BUTTON, "RB", Pad.RB, r - 48 * u, t + 73 * u, 46 * u, 20 * u, round = false),
            PadKey(PadKind.LEFT_STICK, "L", 0, l + 78 * u, fy, 62 * u),
            PadKey(PadKind.DPAD, "", 0, l + 208 * u, b - 64 * u, 60 * u),
            PadKey(PadKind.BUTTON, "L3", Pad.L3, l + 40 * u, b - 56 * u, 24 * u),
            face(Pad.Y, "Y", 0f, -face), face(Pad.X, "X", -face, 0f), face(Pad.B, "B", face, 0f), face(Pad.A, "A", 0f, face),
            PadKey(PadKind.RIGHT_STICK, "R", 0, r - 212 * u, b - 64 * u, 62 * u),
            PadKey(PadKind.BUTTON, "R3", Pad.R3, r - 40 * u, b - 56 * u, 24 * u),
            pill(PadKind.EXIT, "✕ Sair", 0, -1.5f),
            pill(PadKind.BUTTON, "VIEW", Pad.VIEW, -0.5f),
            pill(PadKind.BUTTON, "HOME", Pad.GUIDE, 0.5f),
            pill(PadKind.BUTTON, "MENU", Pad.MENU, 1.5f),
        )
    }

    /** O comando sob o dedo, com uma folga em volta (menos no Sair, para não sair sem querer). */
    fun hit(x: Float, y: Float): PadKey? = keys.minByOrNull { it.distance(x, y) }
        ?.takeIf { it.distance(x, y) <= if (it.kind == PadKind.EXIT) 0f else 12 * unit }
}

/** Junta os dedos na tela num único estado do controle; vários comandos ao mesmo tempo. */
class PadTouches(private val layout: PadLayout) {
    private class Finger(val key: PadKey, val x0: Float, val y0: Float) { var x = x0; var y = y0 }

    private val fingers = LinkedHashMap<Long, Finger>()

    /** Dedo na tela. Devolve o comando tocado, ou null se foi num espaço vazio. */
    fun down(id: Long, x: Float, y: Float): PadKey? {
        val key = layout.hit(x, y) ?: return null
        fingers[id] = Finger(key, x, y)
        return key
    }

    fun move(id: Long, x: Float, y: Float) { fingers[id]?.let { it.x = x; it.y = y } }

    /** Dedo fora da tela. True = soltou em cima do Sair. */
    fun up(id: Long, x: Float, y: Float): Boolean {
        val f = fingers.remove(id) ?: return false
        return f.key.kind == PadKind.EXIT && f.key.distance(x, y) <= 0f
    }

    fun clear() = fingers.clear()

    /** Deslocamento do botão do analógico ([kind]) na tela, limitado ao curso. */
    fun knob(kind: PadKind): Pair<Float, Float> {
        val f = fingers.values.lastOrNull { it.key.kind == kind } ?: return 0f to 0f
        val dx = f.x - f.x0
        val dy = f.y - f.y0
        val d = hypot(dx, dy)
        val k = if (d > travel(f.key)) travel(f.key) / d else 1f
        return dx * k to dy * k
    }

    fun state(): PadState {
        var s = PadState.NEUTRAL
        for (f in fingers.values) s = when (f.key.kind) {
            PadKind.BUTTON -> s.copy(buttons = s.buttons or f.key.bit)
            PadKind.FACE -> s.copy(buttons = s.buttons or faces(f))
            PadKind.DPAD -> s.copy(buttons = s.buttons or Pad.dpad(f.x - f.key.cx, f.y - f.key.cy, f.key.hw))
            PadKind.LT -> s.copy(lt = Pad.trigger(f.y - f.y0, layout.unit * 70))
            PadKind.RT -> s.copy(rt = Pad.trigger(f.y - f.y0, layout.unit * 70))
            PadKind.LEFT_STICK -> Pad.stick(f.x - f.x0, f.y - f.y0, travel(f.key)).let { (x, y) -> s.copy(lx = x, ly = y) }
            PadKind.RIGHT_STICK -> Pad.stick(f.x - f.x0, f.y - f.y0, travel(f.key)).let { (x, y) -> s.copy(rx = x, ry = y) }
            PadKind.EXIT -> s
        }
        return s
    }

    private fun travel(k: PadKey) = k.hw * 0.75f

    /** O polegar desliza entre A/B/X/Y sem levantar, e entre dois botões aperta os dois. */
    private fun faces(f: Finger): Int {
        val faces = layout.keys.filter { it.kind == PadKind.FACE }
        val near = faces.filter { it.distance(f.x, f.y) <= it.hw * 0.28f }
        if (near.isNotEmpty()) return near.fold(0) { a, k -> a or k.bit }
        return faces.minByOrNull { it.distance(f.x, f.y) }!!.takeIf { it.distance(f.x, f.y) <= it.hw }?.bit ?: 0
    }
}
