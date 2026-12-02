package app.traco.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Ícones próprios das ferramentas, desenhados em grade de 24 unidades. */
enum class Glyph { BALLPOINT, FOUNTAIN, PENCIL, HIGHLIGHTER, ERASER, UNDO, REDO }

@Composable
fun GlyphIcon(glyph: Glyph, modifier: Modifier = Modifier, accent: Color = Color.Unspecified, size: Dp = 24.dp) {
    val ink = LocalContentColor.current
    val tip = if (accent == Color.Unspecified) ink else accent
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        when (glyph) {
            Glyph.BALLPOINT -> pen(u, ink, tip, bodyWidth = 3.4f) { p ->
                p.moveTo(6f, 18f); p.lineTo(4.2f, 19.8f); p.lineTo(7.6f, 19.6f); p.close()
            }
            Glyph.FOUNTAIN -> pen(u, ink, tip, bodyWidth = 4.2f) { p ->
                p.moveTo(7.4f, 16.6f); p.lineTo(3.8f, 20.2f); p.lineTo(5.2f, 15.6f); p.lineTo(8.4f, 15.6f); p.close()
            }
            Glyph.PENCIL -> pen(u, ink, tip, bodyWidth = 3.8f) { p ->
                p.moveTo(7.2f, 16.8f); p.lineTo(4f, 20f); p.lineTo(5.4f, 15f); p.close()
            }
            Glyph.HIGHLIGHTER -> {
                rotate(-45f, Offset(12f * u, 12f * u)) {
                    drawRoundRect(ink, Offset(9f * u, 2.5f * u), Size(6f * u, 13f * u), CornerRadius(1.5f * u))
                    val chisel = Path().apply {
                        moveTo(9.6f * u, 15.5f * u); lineTo(14.4f * u, 15.5f * u)
                        lineTo(13.6f * u, 21f * u); lineTo(10.4f * u, 19.8f * u); close()
                    }
                    drawPath(chisel, tip.copy(alpha = 1f))
                }
            }
            Glyph.ERASER -> rotate(-45f, Offset(12f * u, 12f * u)) {
                drawRoundRect(ink, Offset(8f * u, 3f * u), Size(8f * u, 18f * u), CornerRadius(2f * u),
                    style = Stroke(1.8f * u))
                drawRoundRect(ink, Offset(8f * u, 14f * u), Size(8f * u, 7f * u), CornerRadius(2f * u))
            }
            Glyph.UNDO -> undoArrow(u, ink)
            Glyph.REDO -> scale(-1f, 1f, Offset(12f * u, 12f * u)) { undoArrow(u, ink) }
        }
    }
}

private fun DrawScope.pen(u: Float, ink: Color, tip: Color, bodyWidth: Float, tipShape: (Path) -> Unit) {
    drawLine(ink, Offset(8.2f * u, 15.8f * u), Offset(19.5f * u, 4.5f * u), bodyWidth * u, StrokeCap.Round)
    val p = Path()
    tipShape(p)
    scale(u, u, Offset.Zero) { drawPath(p, tip) }
}

private fun DrawScope.undoArrow(u: Float, color: Color) {
    val sw = 2f * u
    val path = Path().apply {
        moveTo(19f * u, 18f * u)
        quadraticTo(17.5f * u, 8f * u, 6.5f * u, 9.5f * u)
    }
    drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    // Ponta da seta alinhada à tangente final da curva.
    val ex = 6.5f * u; val ey = 9.5f * u
    val ang = atan2(ey - 8f * u, ex - 17.5f * u)
    val len = 4.2f * u
    for (d in listOf(0.6f, -0.6f)) {
        val a = ang + Math.PI.toFloat() + d
        drawLine(color, Offset(ex, ey), Offset(ex + cos(a) * len, ey + sin(a) * len), sw, StrokeCap.Round)
    }
}
