package zeus.android.remote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import zeus.core.remote.Pad
import zeus.core.remote.PadKey
import zeus.core.remote.PadKind
import zeus.core.remote.PadLayout
import zeus.core.remote.PadState
import zeus.core.remote.PadTouches

private val padGold = Color(0xFFFFC531)

/**
 * Controle de Xbox por cima da imagem do PC. Uma superfície só recebe todos os dedos, para apertar
 * vários comandos juntos. [onState] a cada mudança; [onPress] quando um dedo encosta num comando.
 */
@Composable
internal fun GamepadOverlay(layout: PadLayout, onState: (PadState) -> Unit, onPress: () -> Unit, onExit: () -> Unit) {
    val touches = remember(layout) { PadTouches(layout) }
    var tick by remember { mutableIntStateOf(0) }
    val text = rememberTextMeasurer(64)
    val state by rememberUpdatedState(onState)
    val press by rememberUpdatedState(onPress)
    val exit by rememberUpdatedState(onExit)
    Canvas(
        Modifier.fillMaxSize().systemGestureExclusion().pointerInput(layout) {
            var last = PadState.NEUTRAL
            try {
                awaitPointerEventScope {
                    while (true) {
                        var leave = false
                        for (c in awaitPointerEvent().changes) {
                            val id = c.id.value
                            when {
                                c.changedToDownIgnoreConsumed() -> if (touches.down(id, c.position.x, c.position.y) != null) press()
                                !c.pressed -> if (touches.up(id, c.position.x, c.position.y)) leave = true
                                else -> touches.move(id, c.position.x, c.position.y)
                            }
                            c.consume()
                        }
                        val now = touches.state()
                        if (now != last) { last = now; state(now) }
                        tick++
                        if (leave) exit()
                    }
                }
            } finally {
                touches.clear()
                if (last != PadState.NEUTRAL) state(PadState.NEUTRAL)
            }
        },
    ) {
        @Suppress("UNUSED_EXPRESSION") tick
        val s = touches.state()
        for (k in layout.keys) drawKey(k, s, touches, text, layout.unit)
    }
}

private fun DrawScope.drawKey(k: PadKey, s: PadState, t: PadTouches, text: TextMeasurer, u: Float) {
    val c = Offset(k.cx, k.cy)
    when (k.kind) {
        PadKind.LEFT_STICK, PadKind.RIGHT_STICK -> {
            val (dx, dy) = t.knob(k.kind)
            val active = dx != 0f || dy != 0f
            drawCircle(Color(0x59101526), k.hw, c)
            drawCircle(if (active) padGold else Color(0x99FFFFFF), k.hw, c, style = Stroke(2 * u))
            drawCircle(if (active) Color(0xE6FFC531) else Color(0xB3C7CEE2), k.hw * 0.46f, c + Offset(dx, dy))
            label(text, k.label, c + Offset(dx, dy), 17 * u, Color(0xFF151B2E))
        }
        PadKind.DPAD -> {
            val a = k.hw * 0.36f
            val o = k.hw * 0.92f
            drawCircle(Color(0x59101526), k.hw, c)
            val arms = listOf(Pad.UP to Offset(0f, -1f), Pad.DOWN to Offset(0f, 1f), Pad.LEFT to Offset(-1f, 0f), Pad.RIGHT to Offset(1f, 0f))
            val cross = Path().apply {
                moveTo(c.x - a, c.y - o); lineTo(c.x + a, c.y - o); lineTo(c.x + a, c.y - a); lineTo(c.x + o, c.y - a)
                lineTo(c.x + o, c.y + a); lineTo(c.x + a, c.y + a); lineTo(c.x + a, c.y + o); lineTo(c.x - a, c.y + o)
                lineTo(c.x - a, c.y + a); lineTo(c.x - o, c.y + a); lineTo(c.x - o, c.y - a); lineTo(c.x - a, c.y - a); close()
            }
            drawPath(cross, Color(0x99232B45))
            for ((bit, d) in arms) {
                val on = s.buttons and bit != 0
                val at = c + d * ((a + o) / 2)
                val half = Offset(if (d.x == 0f) a else (o - a) / 2, if (d.y == 0f) a else (o - a) / 2)
                if (on) drawRect(padGold, at - half, Size(2 * half.x, 2 * half.y))
                val side = Offset(-d.y, d.x) * (8 * u)
                val tip = at + d * (7 * u)
                val base = at - d * (5 * u)
                val tri = Path().apply { moveTo(tip.x, tip.y); lineTo(base.x + side.x, base.y + side.y); lineTo(base.x - side.x, base.y - side.y); close() }
                drawPath(tri, if (on) Color.Black else Color.White)
            }
            drawPath(cross, Color(0x99FFFFFF), style = Stroke(1.5f * u))
        }
        else -> {
            val level = when (k.kind) {
                PadKind.LT -> s.lt / 255f
                PadKind.RT -> s.rt / 255f
                PadKind.EXIT -> 0f
                else -> if (s.buttons and k.bit != 0) 1f else 0f
            }
            val tint = when (k.label) {
                "A" -> Color(0xFF6BD36B)
                "B" -> Color(0xFFFF6B6B)
                "X" -> Color(0xFF6BA8FF)
                "Y" -> Color(0xFFFFD34D)
                else -> if (k.kind == PadKind.EXIT) Color(0xFFFF8A8A) else Color.White
            }
            val fill = if (k.kind == PadKind.FACE) tint else padGold
            if (k.round) {
                drawCircle(Color(0x99151B2E), k.hw, c)
                if (level > 0f) drawCircle(fill, k.hw, c)
                drawCircle(tint.copy(alpha = 0.85f), k.hw, c, style = Stroke(2 * u))
            } else {
                val at = c - Offset(k.hw, k.hh)
                val size = Size(2 * k.hw, 2 * k.hh)
                val round = CornerRadius(12 * u, 12 * u)
                drawRoundRect(Color(0x99151B2E), at, size, round)
                // O gatilho enche de acordo com a força.
                if (level > 0f) drawRoundRect(fill, at + Offset(0f, size.height * (1 - level)), Size(size.width, size.height * level), round)
                drawRoundRect(tint.copy(alpha = 0.6f), at, size, round, style = Stroke(1.5f * u))
            }
            val px = when {
                k.kind == PadKind.FACE -> 24 * u
                k.hh < 18 * u -> 12 * u
                else -> 16 * u
            }
            label(text, k.label, c, px, if (level > 0.5f) Color.Black else tint)
        }
    }
}

/** Texto centrado, em pixels (não cresce com a letra do sistema, senão sairia do botão). */
private fun DrawScope.label(m: TextMeasurer, text: String, at: Offset, px: Float, color: Color) {
    if (text.isEmpty()) return
    val r = m.measure(text, TextStyle(fontSize = px.toSp(), fontWeight = FontWeight.Bold), maxLines = 1)
    drawText(r, color, at - Offset(r.size.width / 2f, r.size.height / 2f))
}
