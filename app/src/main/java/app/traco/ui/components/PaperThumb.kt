package app.traco.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import app.traco.core.doc.PaperType

/** Miniatura de um modelo de papel (usada na tela inicial e no painel da página). */
@Composable
fun PaperThumb(paper: PaperType, modifier: Modifier, paperColor: Color = Color(0xFFFBF8F1), lineColor: Color = Color(0xFF9FB3D1)) {
    Canvas(modifier) {
        drawRect(paperColor)
        val w = size.width; val h = size.height
        val step = w / 9f
        val line = lineColor.copy(alpha = 0.75f)
        val sw = (w / 160f).coerceAtLeast(1f)
        when (paper) {
            PaperType.BLANK -> Unit
            PaperType.LINED, PaperType.LINED_NARROW, PaperType.LINED_WIDE, PaperType.LINED_MARGIN -> {
                val factor = when (paper) {
                    PaperType.LINED_NARROW -> 0.58f
                    PaperType.LINED_WIDE -> 1.08f
                    else -> 0.8f
                }
                var y = step * 1.6f
                while (y < h) { drawLine(line, Offset(0f, y), Offset(w, y), sw); y += step * factor }
                if (paper == PaperType.LINED_MARGIN) {
                    drawLine(Color(0xFFE79A9A), Offset(step * 1.5f, 0f), Offset(step * 1.5f, h), sw * 1.2f)
                }
            }
            PaperType.TWO_COLUMN -> {
                val mid = w * 0.5f
                drawLine(Color(0xFFE79A9A), Offset(mid, step * 1.3f), Offset(mid, h), sw)
                var y = step * 1.8f
                while (y < h) {
                    drawLine(line, Offset(step * 0.5f, y), Offset(mid - step * 0.4f, y), sw)
                    drawLine(line, Offset(mid + step * 0.4f, y), Offset(w - step * 0.5f, y), sw)
                    y += step * 0.8f
                }
            }
            PaperType.GRID -> {
                var x = step * 0.5f
                while (x < w) { drawLine(line.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, h), sw); x += step * 0.7f }
                var y = step * 0.5f
                while (y < h) { drawLine(line.copy(alpha = 0.5f), Offset(0f, y), Offset(w, y), sw); y += step * 0.7f }
            }
            PaperType.DOTTED -> {
                var y = step * 0.6f
                while (y < h) {
                    var x = step * 0.6f
                    while (x < w) { drawCircle(line, sw * 1.3f, Offset(x, y)); x += step * 0.75f }
                    y += step * 0.75f
                }
            }
            PaperType.CORNELL -> {
                drawLine(line, Offset(0f, step * 1.4f), Offset(w, step * 1.4f), sw * 1.4f)
                drawLine(line, Offset(w * 0.3f, step * 1.4f), Offset(w * 0.3f, h * 0.78f), sw * 1.4f)
                drawLine(line, Offset(0f, h * 0.78f), Offset(w, h * 0.78f), sw * 1.4f)
                var y = step * 2.2f
                while (y < h * 0.76f) { drawLine(line.copy(alpha = 0.45f), Offset(w * 0.32f, y), Offset(w, y), sw); y += step * 0.8f }
            }
            PaperType.MILLIMETER -> {
                val fine = step * 0.28f
                var x = 0f; var i = 0
                while (x < w) { drawLine(line.copy(alpha = if (i % 5 == 0) 0.6f else 0.22f), Offset(x, 0f), Offset(x, h), sw); x += fine; i++ }
                var y = 0f; i = 0
                while (y < h) { drawLine(line.copy(alpha = if (i % 5 == 0) 0.6f else 0.22f), Offset(0f, y), Offset(w, y), sw); y += fine; i++ }
            }
            PaperType.ISOMETRIC -> {
                var y = step * 0.8f
                while (y < h) { drawLine(line.copy(alpha = 0.45f), Offset(0f, y), Offset(w, y), sw); y += step * 0.8f }
                var x = -h * 0.6f
                while (x < w + h * 0.6f) {
                    drawLine(line.copy(alpha = 0.45f), Offset(x, 0f), Offset(x + h * 0.57f, h), sw)
                    drawLine(line.copy(alpha = 0.45f), Offset(x, h), Offset(x + h * 0.57f, 0f), sw)
                    x += step * 0.9f
                }
            }
            PaperType.HEXAGONAL -> {
                val r = step * 0.62f
                val dy = r * 1.732f
                for (col in 0..7) {
                    val cx = r + col * r * 1.5f
                    val yOff = if (col % 2 == 1) dy * 0.5f else 0f
                    for (row in 0..8) {
                        val cy = r + row * dy + yOff
                        if (cx < w && cy < h) drawCircle(line.copy(alpha = 0.55f), r * 0.72f, Offset(cx, cy), style = Stroke(sw))
                    }
                }
            }
            PaperType.PLANNER -> {
                var y = step * 1.6f
                while (y < h) {
                    drawRect(line, Offset(step * 0.5f, y - step * 0.45f), Size(step * 0.45f, step * 0.45f), style = Stroke(sw))
                    drawLine(line, Offset(step * 1.3f, y), Offset(w - step * 0.5f, y), sw)
                    y += step * 0.95f
                }
            }
            PaperType.MUSIC -> {
                var top = step * 1.2f
                while (top + step * 1.6f < h) {
                    for (k in 0 until 5) {
                        val y = top + k * step * 0.36f
                        drawLine(line, Offset(step * 0.5f, y), Offset(w - step * 0.5f, y), sw)
                    }
                    top += step * 2.6f
                }
            }
        }
        drawRect(Color.Black.copy(alpha = 0.06f), size = Size(w, h), style = Stroke(sw))
    }
}
