package app.traco.ui.components

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.traco.settings.ClassroomTimer
import kotlinx.coroutines.delay

fun formatClock(totalSec: Int): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/**
 * Mantém o relógio do cronômetro andando (4×/s só enquanto roda) e toca um aviso curto ao terminar.
 * Fica no topo do app, então funciona tanto na biblioteca quanto dentro do caderno.
 */
@Composable
fun TimerTicker(timer: ClassroomTimer) {
    LaunchedEffect(timer.running) {
        timer.tick()
        while (timer.running) {
            delay(250)
            timer.tick()
        }
    }
    val handled = remember { mutableIntStateOf(timer.finishCount) }
    LaunchedEffect(timer.finishCount) {
        if (timer.finishCount != handled.intValue) {
            handled.intValue = timer.finishCount
            if (timer.beepOnFinish) {
                try {
                    val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
                    repeat(3) {
                        tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
                        delay(420)
                    }
                    tg.release()
                } catch (_: Throwable) {
                }
            }
        }
    }
}

/**
 * Visor flutuante do cronômetro. Toque: inicia/pausa. Toque longo: zera.
 * Ao terminar o regressivo, pisca em vermelho até ser tocado.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TimerBadge(
    timer: ClassroomTimer,
    background: Color,
    content: Color,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val finished = timer.isFinished
    val pulse = if (finished) {
        val t = rememberInfiniteTransition(label = "timer")
        t.animateFloat(1f, 0.45f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "pulse").value
    } else 1f
    val danger = Color(0xFFE5484D)
    val bg = if (finished) danger else background
    val fg = if (finished) Color.White else content
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .shadow(10.dp, shape)
            .clip(shape)
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.12f), shape)
            .combinedClickable(
                onClickLabel = if (timer.running) "Pausar cronômetro" else "Iniciar cronômetro",
                onClick = { if (finished) timer.reset() else timer.toggle() },
                onLongClick = { timer.reset() },
            )
            .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
            .alpha(pulse),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            val p = timer.progress
            val ring = if (finished) Color.White else accent
            Canvas(Modifier.size(22.dp)) {
                val sw = 2.4.dp.toPx()
                drawCircle(fg.copy(alpha = 0.16f), radius = size.minDimension / 2 - sw / 2, style = Stroke(sw))
                if (timer.isCountdown) {
                    drawArc(ring, -90f, 360f * (1f - p), false, style = Stroke(sw, cap = StrokeCap.Round),
                        topLeft = androidx.compose.ui.geometry.Offset(sw / 2, sw / 2),
                        size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw))
                }
            }
            Icon(if (timer.running) TracoIcons.Pause else TracoIcons.Play, null, Modifier.size(10.dp), tint = fg)
        }
        Text(
            if (finished) "Tempo!" else formatClock(timer.displaySeconds),
            style = TextStyle(color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace),
        )
    }
}
