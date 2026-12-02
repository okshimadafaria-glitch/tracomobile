package app.traco.core.ink

import kotlin.math.ceil
import kotlin.math.sqrt

object Geo {
    fun distSq(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        return dx * dx + dy * dy
    }

    /** Distância² de P ao segmento AB. */
    fun pointSegDistSq(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        var t = if (l2 <= 1e-12f) 0f else ((px - ax) * dx + (py - ay) * dy) / l2
        t = t.coerceIn(0f, 1f)
        val cx = ax + t * dx; val cy = ay + t * dy
        return distSq(px, py, cx, cy)
    }

    private fun orient(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
        (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

    fun segmentsIntersect(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Boolean {
        val o1 = orient(ax, ay, bx, by, cx, cy)
        val o2 = orient(ax, ay, bx, by, dx, dy)
        val o3 = orient(cx, cy, dx, dy, ax, ay)
        val o4 = orient(cx, cy, dx, dy, bx, by)
        return ((o1 > 0 && o2 < 0) || (o1 < 0 && o2 > 0)) && ((o3 > 0 && o4 < 0) || (o3 < 0 && o4 > 0))
    }

    /** Distância² entre os segmentos AB e CD. */
    fun segSegDistSq(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Float {
        if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return 0f
        return minOf(
            minOf(pointSegDistSq(ax, ay, cx, cy, dx, dy), pointSegDistSq(bx, by, cx, cy, dx, dy)),
            minOf(pointSegDistSq(cx, cy, ax, ay, bx, by), pointSegDistSq(dx, dy, ax, ay, bx, by)),
        )
    }
}

/** Buffer reutilizável de amostras (x, y, espessura). Evita alocação por quadro. */
class SampleBuffer(initial: Int = 512) {
    var xs = FloatArray(initial); private set
    var ys = FloatArray(initial); private set
    var ws = FloatArray(initial); private set
    var size = 0; private set

    fun clear() { size = 0 }

    fun add(x: Float, y: Float, w: Float) {
        if (size == xs.size) {
            val n = xs.size * 2
            xs = xs.copyOf(n); ys = ys.copyOf(n); ws = ws.copyOf(n)
        }
        xs[size] = x; ys[size] = y; ws[size] = w
        size++
    }
}

/**
 * Interpolação Catmull-Rom centrípeta (α = 0,5, formulação de Barry-Goldman).
 * Passa exatamente por todos os pontos capturados e garante matematicamente ausência
 * de laços, auto-interseções e "orelhas" mesmo quando o espaçamento entre amostras varia.
 */
object CurveSampler {
    fun sample(
        xs: FloatArray, ys: FloatArray, ws: FloatArray, n: Int,
        step: Float, out: SampleBuffer, from: Int = 0,
    ) {
        out.clear()
        if (n <= 0) return
        if (n == 1) { out.add(xs[0], ys[0], ws[0]); return }
        val start = from.coerceIn(0, n - 1)
        out.add(xs[start], ys[start], ws[start])
        val safeStep = step.coerceAtLeast(0.05f)

        for (i in start until n - 1) {
            val x1 = xs[i]; val y1 = ys[i]
            val x2 = xs[i + 1]; val y2 = ys[i + 1]
            val w1 = ws[i]; val w2 = ws[i + 1]

            val segDist = sqrt(Geo.distSq(x1, y1, x2, y2))
            if (segDist < 1e-4f) {
                if (i == n - 2) out.add(x2, y2, w2)
                continue
            }

            // Pontos fantasmas refletidos nas extremidades preservam a tangente natural de entrada/saída.
            val x0 = if (i > 0) xs[i - 1] else 2f * x1 - x2
            val y0 = if (i > 0) ys[i - 1] else 2f * y1 - y2
            val x3 = if (i + 2 < n) xs[i + 2] else 2f * x2 - x1
            val y3 = if (i + 2 < n) ys[i + 2] else 2f * y2 - y1

            val dt0 = sqrt(sqrt(Geo.distSq(x0, y0, x1, y1))).coerceAtLeast(1e-2f)
            val dt1 = sqrt(segDist).coerceAtLeast(1e-2f)
            val dt2 = sqrt(sqrt(Geo.distSq(x2, y2, x3, y3))).coerceAtLeast(1e-2f)

            val t1 = dt0
            val t2 = t1 + dt1
            val t3 = t2 + dt2

            val steps = ceil(segDist / safeStep).toInt().coerceIn(1, 64)
            for (k in 1..steps) {
                val u = k.toFloat() / steps
                if (k == steps) {
                    out.add(x2, y2, w2)
                    continue
                }
                val t = t1 + u * dt1

                val a1x = ((t1 - t) * x0 + t * x1) / dt0
                val a1y = ((t1 - t) * y0 + t * y1) / dt0
                val a2x = ((t2 - t) * x1 + (t - t1) * x2) / dt1
                val a2y = ((t2 - t) * y1 + (t - t1) * y2) / dt1
                val a3x = ((t3 - t) * x2 + (t - t2) * x3) / dt2
                val a3y = ((t3 - t) * y2 + (t - t2) * y3) / dt2

                val b1x = ((t2 - t) * a1x + t * a2x) / t2
                val b1y = ((t2 - t) * a1y + t * a2y) / t2
                val b2x = ((t3 - t) * a2x + (t - t1) * a3x) / (t3 - t1)
                val b2y = ((t3 - t) * a2y + (t - t1) * a3y) / (t3 - t1)

                val cx = ((t2 - t) * b1x + (t - t1) * b2x) / dt1
                val cy = ((t2 - t) * b1y + (t - t1) * b2y) / dt1
                // Interpolação suave (Hermite) da espessura evita "degraus" visuais.
                val su = u * u * (3f - 2f * u)
                out.add(cx, cy, w1 + (w2 - w1) * su)
            }
        }
    }
}
