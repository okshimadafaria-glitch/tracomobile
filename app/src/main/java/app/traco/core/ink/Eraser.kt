package app.traco.core.ink

import kotlin.math.ceil
import kotlin.math.sqrt

enum class EraserMode(val id: Int) {
    /** Remove o traço inteiro que for tocado. */
    STROKE(0),
    /** Remove apenas a parte atingida, dividindo o traço. */
    PRECISION(1);

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: STROKE
    }
}

/**
 * A borracha é modelada como uma "cápsula": o segmento entre a posição anterior e a atual,
 * com raio r. Assim, movimentos rápidos não pulam traços entre dois eventos.
 */
object Eraser {

    fun hits(s: Stroke, ax: Float, ay: Float, bx: Float, by: Float, r: Float): Boolean {
        val rr = r + s.style.width * 0.5f
        val rr2 = rr * rr
        val xs = s.xs; val ys = s.ys
        if (s.size == 1) return Geo.pointSegDistSq(xs[0], ys[0], ax, ay, bx, by) <= rr2
        for (i in 0 until s.size - 1) {
            if (Geo.segSegDistSq(xs[i], ys[i], xs[i + 1], ys[i + 1], ax, ay, bx, by) <= rr2) return true
        }
        return false
    }

    private class Piece {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        val ps = ArrayList<Float>(); val ts = ArrayList<Int>()
        fun add(x: Float, y: Float, p: Float, t: Int) { xs.add(x); ys.add(y); ps.add(p); ts.add(t) }
        val size get() = xs.size
    }

    /**
     * Borracha de precisão.
     * @return null se o traço não foi atingido; lista (possivelmente vazia) com os pedaços restantes caso contrário.
     */
    fun split(
        s: Stroke, ax: Float, ay: Float, bx: Float, by: Float, r: Float,
        newId: () -> Long,
    ): List<Stroke>? {
        val rr = r + s.style.width * 0.5f
        val rr2 = rr * rr
        fun inside(x: Float, y: Float) = Geo.pointSegDistSq(x, y, ax, ay, bx, by) <= rr2

        val n = s.size
        val xs = s.xs; val ys = s.ys; val ps = s.ps; val ts = s.ts
        if (n == 1) return if (inside(xs[0], ys[0])) emptyList() else null

        val pieces = ArrayList<Piece>()
        var cur: Piece? = null
        var touched = false
        var prevIn = inside(xs[0], ys[0])
        if (prevIn) touched = true else cur = Piece().also { it.add(xs[0], ys[0], ps[0], ts[0]) }

        for (i in 1 until n) {
            val x0 = xs[i - 1]; val y0 = ys[i - 1]; val x1 = xs[i]; val y1 = ys[i]
            val pIn = inside(x1, y1)
            val len = sqrt(Geo.distSq(x0, y0, x1, y1))
            // Subdivide o segmento para detectar a borracha passando entre dois pontos.
            val steps = ceil(len / (rr * 0.5f)).toInt().coerceIn(1, 128)
            var lastT = 0f
            var lastIn = prevIn
            for (k in 1..steps) {
                val t = k.toFloat() / steps
                val qIn = if (k == steps) pIn else inside(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t)
                if (qIn != lastIn) {
                    touched = true
                    // Busca binária da fronteira exata da borracha.
                    var lo = lastT; var hi = t
                    repeat(12) {
                        val mid = (lo + hi) * 0.5f
                        if (inside(x0 + (x1 - x0) * mid, y0 + (y1 - y0) * mid) == lastIn) lo = mid else hi = mid
                    }
                    val bt = if (lastIn) hi else lo
                    val bxp = x0 + (x1 - x0) * bt; val byp = y0 + (y1 - y0) * bt
                    val bp = ps[i - 1] + (ps[i] - ps[i - 1]) * bt
                    val btt = ts[i - 1] + ((ts[i] - ts[i - 1]) * bt).toInt()
                    if (!lastIn) {
                        // Saindo da tinta mantida e entrando na borracha: fecha o pedaço atual.
                        cur?.let { it.add(bxp, byp, bp, btt); pieces.add(it) }
                        cur = null
                    } else {
                        // Saindo da borracha: começa um novo pedaço.
                        cur = Piece().also { it.add(bxp, byp, bp, btt) }
                    }
                }
                lastT = t
                lastIn = qIn
            }
            if (!pIn) cur?.add(x1, y1, ps[i], ts[i])
            prevIn = pIn
        }
        cur?.let { pieces.add(it) }
        if (!touched) return null

        return pieces.filter { it.size >= 2 }.map { p ->
            s.copyWithPoints(
                newId(),
                p.xs.toFloatArray(), p.ys.toFloatArray(), p.ps.toFloatArray(), p.ts.toIntArray(),
            )
        }
    }
}

/**
 * Acumula as alterações de um gesto de borracha inteiro num único Edit,
 * para que um "desfazer" restaure tudo o que foi apagado naquele gesto.
 * Também permite reverter silenciosamente (ex.: toque de palma detectado depois).
 */
class EraseSession(
    private val page: PageModel,
    val mode: EraserMode,
    /** Raio em unidades de página. */
    val radius: Float,
    /** Avisado a cada traço retirado da página (para a renderização descartar cópias pendentes). */
    private val onRemoved: (Long) -> Unit = {},
) {
    private val removed = LinkedHashMap<Long, Stroke>()
    private val added = LinkedHashMap<Long, Stroke>()
    val startedAt = System.currentTimeMillis()

    val isEmpty get() = removed.isEmpty() && added.isEmpty()

    /** Aplica a borracha no segmento A→B. Retorna a região alterada, ou null. */
    fun erase(ax: Float, ay: Float, bx: Float, by: Float): Box? {
        val query = Box.ofSegment(ax, ay, bx, by, radius)
        var dirty: Box? = null
        for (s in page.query(query)) {
            when (mode) {
                EraserMode.STROKE -> if (Eraser.hits(s, ax, ay, bx, by, radius)) {
                    page.remove(s.id)
                    trackRemoved(s)
                    dirty = dirty?.union(s.bounds) ?: s.bounds
                }
                EraserMode.PRECISION -> {
                    val pieces = Eraser.split(s, ax, ay, bx, by, radius) { page.newId() } ?: continue
                    page.remove(s.id)
                    trackRemoved(s)
                    pieces.forEach { page.add(it); added[it.id] = it }
                    dirty = dirty?.union(s.bounds) ?: s.bounds
                }
            }
        }
        return dirty
    }

    private fun trackRemoved(s: Stroke) {
        onRemoved(s.id)
        // Pedaço criado neste mesmo gesto: basta esquecê-lo.
        if (added.remove(s.id) == null) removed[s.id] = s
    }

    fun toEdit() = Edit(removed.values.toList(), added.values.toList())

    /** Desfaz o gesto sem registrá-lo no histórico. Retorna a região alterada. */
    fun revert(): Box? {
        val e = toEdit().inverse()
        page.apply(e)
        removed.clear(); added.clear()
        return e.bounds()
    }
}
