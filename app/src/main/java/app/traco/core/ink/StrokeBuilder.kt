package app.traco.core.ink

import kotlin.math.PI
import kotlin.math.abs

/**
 * Filtro One-Euro (Casiez et al., 2012): suaviza tremores em movimentos lentos
 * e quase não atrasa movimentos rápidos — o compromisso certo para escrita.
 */
class OneEuroFilter(var minCutoff: Float, var beta: Float, private val dCutoff: Float = 1f) {
    private var prev = 0f
    private var dPrev = 0f
    private var initialized = false

    fun reset() { initialized = false }

    fun filter(x: Float, dt: Float): Float {
        if (!initialized) {
            initialized = true; prev = x; dPrev = 0f
            return x
        }
        val dx = (x - prev) / dt
        val edx = dPrev + alpha(dCutoff, dt) * (dx - dPrev)
        val cutoff = minCutoff + beta * abs(edx)
        val r = prev + alpha(cutoff, dt) * (x - prev)
        prev = r; dPrev = edx
        return r
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}

/**
 * Constrói um traço a partir das amostras da caneta.
 *
 * Os arrays só crescem por acréscimo; um instantâneo (arrays, count) pode ser lido
 * pela thread de renderização sem cópia, pois índices < count nunca são reescritos.
 * Quando o array é realocado, os antigos permanecem válidos para quem os referencia.
 */
class StrokeBuilder(
    val style: StrokeStyle,
    /** 0 = sem suavização, 1 = máxima. */
    smoothing: Float,
    val createdAt: Long,
    /** Escala atual da câmera (pixels por unidade de página) para filtragem adaptativa ao zoom. */
    viewScale: Float = 1f,
) {
    var xs = FloatArray(256); private set
    var ys = FloatArray(256); private set
    var ps = FloatArray(256); private set
    var ts = IntArray(256); private set
    @Volatile var count = 0; private set

    private val safeScale = viewScale.coerceIn(0.2f, 16f)
    private val minCutoff = lerp(18f, 2.2f, smoothing.coerceIn(0f, 1f))
    // Beta escalado para pixels de tela: mesma resposta dinâmica em 0.5x ou 8x de zoom.
    private val fx = OneEuroFilter(minCutoff, 0.008f * safeScale)
    private val fy = OneEuroFilter(minCutoff, 0.008f * safeScale)
    private var startTime = -1L
    private var lastTime = -1L
    private var smoothedPressure = -1f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastRawP = 0f

    /** Distância mínima adaptativa (~0,45 px na tela): letras minúsculas em zoom alto ficam perfeitas. */
    private val minDist = (0.45f / safeScale).coerceIn(0.05f, 0.40f)

    fun add(x: Float, y: Float, pressure: Float, timeMs: Long) {
        if (startTime < 0) startTime = timeMs
        var dt = if (lastTime < 0) 1f / 240f else (timeMs - lastTime) / 1000f
        if (dt <= 0f) dt = 1f / 480f
        if (dt > 0.1f) dt = 0.1f
        lastTime = timeMs
        lastRawX = x; lastRawY = y; lastRawP = pressure

        val sx = fx.filter(x, dt)
        val sy = fy.filter(y, dt)
        val p = pressure.coerceIn(0f, 1f)
        smoothedPressure = if (smoothedPressure < 0f) p else smoothedPressure + 0.50f * (p - smoothedPressure)

        if (count > 0 && Geo.distSq(xs[count - 1], ys[count - 1], sx, sy) < minDist * minDist) {
            return
        }
        append(sx, sy, smoothedPressure, (timeMs - startTime).toInt())
    }

    private fun append(x: Float, y: Float, p: Float, t: Int) {
        if (count == xs.size) {
            val n = xs.size * 2
            xs = xs.copyOf(n); ys = ys.copyOf(n); ps = ps.copyOf(n); ts = ts.copyOf(n)
        }
        val i = count
        xs[i] = x; ys[i] = y; ps[i] = p; ts[i] = t
        count = i + 1
    }

    /**
     * Encerra o traço. Acrescenta o ponto bruto final para terminar exatamente na ponta,
     * mas descarta micro-"ganchos" involuntários (fish-hook) gerados quando a caneta perde
     * contato capacitivo nos últimos milissegundos.
     */
    fun finish(id: Long, z: Long): Stroke? {
        if (count == 0 && startTime < 0) return null
        val tailDistSq = if (count > 0) Geo.distSq(xs[count - 1], ys[count - 1], lastRawX, lastRawY) else Float.MAX_VALUE
        if (count == 0 || tailDistSq > minDist * minDist) {
            var isHook = false
            if (count >= 3 && tailDistSq < (2.5f / safeScale) * (2.5f / safeScale)) {
                val dxPrev = xs[count - 1] - xs[count - 2]
                val dyPrev = ys[count - 1] - ys[count - 2]
                val dxTail = lastRawX - xs[count - 1]
                val dyTail = lastRawY - ys[count - 1]
                if (dxPrev * dxTail + dyPrev * dyTail < 0f) isHook = true
            }
            if (!isHook) {
                val p = if (smoothedPressure < 0f) lastRawP else smoothedPressure * 0.85f
                append(lastRawX, lastRawY, p, (lastTime - startTime).coerceAtLeast(0L).toInt())
            }
        }
        val n = count
        if (n == 0) return null
        return Stroke(id, z, style, xs.copyOf(n), ys.copyOf(n), ps.copyOf(n), ts.copyOf(n), createdAt)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
