package app.traco.core.ink

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Catálogo amplo de formas geométricas, fluxos, matemática, física e química.
 * Cada forma gera polilinhas vetoriais nítidas que viram traços reais na página.
 */
enum class ShapeKind(val id: Int, val label: String, val group: String) {
    // Básicas e Polígonos
    LINE(0, "Linha", "Básicas"),
    RECT(1, "Retângulo", "Básicas"),
    ROUNDED_RECT(2, "Arredondado", "Básicas"),
    CIRCLE(3, "Círculo", "Básicas"),
    ELLIPSE(4, "Elipse", "Básicas"),
    SEMICIRCLE(13, "Semicírculo", "Básicas"),
    TRIANGLE(5, "Triângulo", "Básicas"),
    RIGHT_TRIANGLE(6, "Tri. retângulo", "Básicas"),
    DIAMOND(7, "Losango", "Básicas"),
    PARALLELOGRAM(11, "Paralelogramo", "Básicas"),
    TRAPEZOID(12, "Trapézio", "Básicas"),
    PENTAGON(8, "Pentágono", "Básicas"),
    HEXAGON(9, "Hexágono", "Básicas"),
    OCTAGON(14, "Octógono", "Básicas"),
    STAR(10, "Estrela 5", "Básicas"),
    STAR6(15, "Estrela 6", "Básicas"),
    CROSS(16, "Cruz", "Básicas"),
    HEART(17, "Coração", "Básicas"),
    SPEECH(18, "Balão", "Básicas"),

    // Setas e Fluxogramas
    ARROW(20, "Seta", "Setas e Fluxo"),
    DOUBLE_ARROW(21, "Seta dupla", "Setas e Fluxo"),
    ELBOW_ARROW(24, "Seta em L", "Setas e Fluxo"),
    CURVED_ARROW(25, "Seta curva", "Setas e Fluxo"),
    EQUILIBRIUM(22, "Equilíbrio", "Setas e Fluxo"),
    BLOCK_ARROW(23, "Seta bloco", "Setas e Fluxo"),
    BRACE_LEFT(26, "Chave", "Setas e Fluxo"),
    FLOW_DECISION(27, "Decisão", "Setas e Fluxo"),
    FLOW_DOC(28, "Documento", "Setas e Fluxo"),

    // Matemática e Geometria 3D
    AXES(40, "Eixos X-Y", "Matemática"),
    AXES_4Q(44, "4 Quadrantes", "Matemática"),
    AXES_3D(45, "Eixos 3D", "Matemática"),
    SINE_WAVE(46, "Senoide", "Matemática"),
    PARABOLA(47, "Parábola", "Matemática"),
    RIGHT_ANGLE(48, "Ângulo reto", "Matemática"),
    CUBE(41, "Cubo 3D", "Matemática"),
    PYRAMID(49, "Pirâmide 3D", "Matemática"),
    CYLINDER(42, "Cilindro 3D", "Matemática"),
    CONE(43, "Cone 3D", "Matemática"),
    SPHERE(50, "Esfera 3D", "Matemática"),

    // Física e Circuitos
    SPRING(60, "Mola", "Física"),
    RESISTOR(61, "Resistor", "Física"),
    CAPACITOR(62, "Capacitor", "Física"),
    INDUCTOR(63, "Indutor", "Física"),
    LENS_CONVEX(64, "Lente conv.", "Física"),

    // Química e Laboratório
    BENZENE(30, "Benzeno", "Química"),
    CYCLOHEXANE(34, "Ciclohexano", "Química"),
    CYCLOPENTANE(35, "Ciclopentano", "Química"),
    BEAKER(31, "Béquer", "Química"),
    FLASK(32, "Erlenmeyer", "Química"),
    VOLUMETRIC(36, "Balão vol.", "Química"),
    TEST_TUBE(33, "Tubo ensaio", "Química"),
    FUNNEL(37, "Funil", "Química"),

    // Tabela (linhas × colunas em ShapeFactory.tableRows/tableCols)
    TABLE(60, "Tabela", "Tabelas");

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: RECT
    }
}

private class PolyBuilder {
    val list = ArrayList<FloatArray>()
    private var cur = ArrayList<Float>()
    private val step = 5f

    fun move(x: Float, y: Float) { flush(); cur.add(x); cur.add(y) }

    fun line(x: Float, y: Float) {
        if (cur.isEmpty()) { cur.add(x); cur.add(y); return }
        val px = cur[cur.size - 2]; val py = cur[cur.size - 1]
        val n = max(1, (hypot(x - px, y - py) / step).toInt())
        for (i in 1..n) { val t = i.toFloat() / n; cur.add(px + (x - px) * t); cur.add(py + (y - py) * t) }
    }

    fun poly(pts: List<Pair<Float, Float>>, closed: Boolean = true) {
        if (pts.isEmpty()) return
        move(pts[0].first, pts[0].second)
        for (i in 1 until pts.size) line(pts[i].first, pts[i].second)
        if (closed && pts.size >= 2) line(pts[0].first, pts[0].second)
    }

    fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, from: Double = 0.0, to: Double = 2 * PI, newPath: Boolean = true) {
        val n = max(28, ((abs(to - from) * max(rx, ry)) / 4.0).toInt())
        for (i in 0..n) {
            val a = from + (to - from) * i / n
            val x = (cx + rx * cos(a)).toFloat(); val y = (cy + ry * sin(a)).toFloat()
            if (i == 0 && newPath) move(x, y) else { cur.add(x); cur.add(y) }
        }
    }

    fun quad(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float, newPath: Boolean = true) {
        val approx = hypot(cx - x0, cy - y0) + hypot(x1 - cx, y1 - cy)
        val n = max(16, (approx / 4f).toInt())
        if (newPath) move(x0, y0)
        for (i in 1..n) {
            val t = i.toFloat() / n
            val u = 1f - t
            val x = u * u * x0 + 2f * u * t * cx + t * t * x1
            val y = u * u * y0 + 2f * u * t * cy + t * t * y1
            cur.add(x); cur.add(y)
        }
    }

    fun flush() { if (cur.size >= 4) list.add(cur.toFloatArray()); cur = ArrayList() }
    fun build(): List<FloatArray> { flush(); return list }
}

object ShapeFactory {
    /** Linhas e colunas da ferramenta Tabela. */
    @Volatile var tableRows = 3
    @Volatile var tableCols = 3

    /** Desenha [kind] dentro do retângulo arrastado (ax,ay)-(bx,by). */
    fun build(kind: ShapeKind, ax: Float, ay: Float, bx: Float, by: Float): List<FloatArray> {
        val l = min(ax, bx); val r = max(ax, bx); val t = min(ay, by); val b = max(ay, by)
        val w = max(r - l, 1f); val h = max(b - t, 1f); val cx = (l + r) / 2f; val cy = (t + b) / 2f
        val p = PolyBuilder()
        fun pt(fx: Float, fy: Float) = (l + w * fx) to (t + h * fy)

        when (kind) {
            ShapeKind.LINE -> { p.move(ax, ay); p.line(bx, by) }
            ShapeKind.ARROW -> arrow(p, ax, ay, bx, by, head = true, tail = false)
            ShapeKind.DOUBLE_ARROW -> arrow(p, ax, ay, bx, by, head = true, tail = true)
            ShapeKind.ELBOW_ARROW -> {
                p.move(ax, ay); p.line(ax, by); p.line(bx, by)
                val hl = min(36f, max(12f, w * 0.2f))
                val dir = if (bx >= ax) 1f else -1f
                p.move(bx - dir * hl, by - hl * 0.65f); p.line(bx, by); p.line(bx - dir * hl, by + hl * 0.65f)
            }
            ShapeKind.CURVED_ARROW -> {
                val ctrlX = (ax + bx) * 0.5f - (by - ay) * 0.35f
                val ctrlY = (ay + by) * 0.5f + (bx - ax) * 0.35f
                p.quad(ax, ay, ctrlX, ctrlY, bx, by)
                val ang = atan2((by - ctrlY).toDouble(), (bx - ctrlX).toDouble())
                val hl = min(36f, max(12f, hypot(w, h) * 0.16f))
                p.move((bx - hl * cos(ang - 0.48)).toFloat(), (by - hl * sin(ang - 0.48)).toFloat())
                p.line(bx, by)
                p.line((bx - hl * cos(ang + 0.48)).toFloat(), (by - hl * sin(ang + 0.48)).toFloat())
            }
            ShapeKind.EQUILIBRIUM -> {
                val g = max(8f, h * 0.18f)
                p.move(l, cy - g); p.line(r, cy - g); p.line(r - g * 1.6f, cy - g * 2.4f)
                p.move(r, cy + g); p.line(l, cy + g); p.line(l + g * 1.6f, cy + g * 2.4f)
            }
            ShapeKind.BLOCK_ARROW -> p.poly(listOf(pt(0f, .3f), pt(.6f, .3f), pt(.6f, 0f), pt(1f, .5f), pt(.6f, 1f), pt(.6f, .7f), pt(0f, .7f)))
            ShapeKind.BRACE_LEFT -> {
                val mw = min(w * 0.45f, 36f)
                p.quad(l + mw, t, l + mw * 0.5f, t, l + mw * 0.5f, t + h * 0.22f, true)
                p.line(l + mw * 0.5f, cy - h * 0.08f)
                p.quad(l + mw * 0.5f, cy, l, cy, l, cy, false)
                p.quad(l, cy, l + mw * 0.5f, cy, l + mw * 0.5f, cy + h * 0.08f, false)
                p.line(l + mw * 0.5f, b - h * 0.22f)
                p.quad(l + mw * 0.5f, b, l + mw, b, l + mw, b, false)
            }
            ShapeKind.FLOW_DECISION -> p.poly(listOf(pt(.5f, 0f), pt(1f, .5f), pt(.5f, 1f), pt(0f, .5f)))
            ShapeKind.FLOW_DOC -> {
                val wb = b - h * 0.12f
                p.move(l, wb); p.line(l, t); p.line(r, t); p.line(r, wb)
                p.quad(r, wb, l + w * 0.75f, b + h * 0.06f, cx, wb, false)
                p.quad(cx, wb, l + w * 0.25f, wb - h * 0.14f, l, wb, false)
            }
            ShapeKind.RECT -> p.poly(listOf(l to t, r to t, r to b, l to b))
            ShapeKind.ROUNDED_RECT -> {
                val rr = min(w, h) * 0.18f
                p.move(l + rr, t); p.line(r - rr, t); p.ellipse(r - rr, t + rr, rr, rr, -PI / 2, 0.0, false)
                p.line(r, b - rr); p.ellipse(r - rr, b - rr, rr, rr, 0.0, PI / 2, false)
                p.line(l + rr, b); p.ellipse(l + rr, b - rr, rr, rr, PI / 2, PI, false)
                p.line(l, t + rr); p.ellipse(l + rr, t + rr, rr, rr, PI, 1.5 * PI, false)
            }
            ShapeKind.CIRCLE -> { val rad = min(w, h) / 2f; p.ellipse(cx, cy, rad, rad) }
            ShapeKind.ELLIPSE -> p.ellipse(cx, cy, w / 2f, h / 2f)
            ShapeKind.SEMICIRCLE -> {
                p.ellipse(cx, b, w / 2f, h, PI, 2 * PI, true)
                p.line(l, b)
            }
            ShapeKind.TRIANGLE -> p.poly(listOf(pt(.5f, 0f), pt(1f, 1f), pt(0f, 1f)))
            ShapeKind.RIGHT_TRIANGLE -> p.poly(listOf(pt(0f, 0f), pt(1f, 1f), pt(0f, 1f)))
            ShapeKind.DIAMOND -> p.poly(listOf(pt(.5f, 0f), pt(1f, .5f), pt(.5f, 1f), pt(0f, .5f)))
            ShapeKind.PENTAGON -> p.poly(regular(5, cx, cy, w / 2f, h / 2f))
            ShapeKind.HEXAGON -> p.poly(regular(6, cx, cy, w / 2f, h / 2f, -PI / 2 + PI / 6))
            ShapeKind.OCTAGON -> p.poly(regular(8, cx, cy, w / 2f, h / 2f, -PI / 2 + PI / 8))
            ShapeKind.STAR -> p.poly(starPoints(5, cx, cy, w / 2f, h / 2f, 0.42f))
            ShapeKind.STAR6 -> p.poly(starPoints(6, cx, cy, w / 2f, h / 2f, 0.52f))
            ShapeKind.CROSS -> p.poly(listOf(
                pt(.35f, 0f), pt(.65f, 0f), pt(.65f, .35f), pt(1f, .35f),
                pt(1f, .65f), pt(.65f, .65f), pt(.65f, 1f), pt(.35f, 1f),
                pt(.35f, .65f), pt(0f, .65f), pt(0f, .35f), pt(.35f, .35f),
            ))
            ShapeKind.HEART -> {
                val n = 64
                for (i in 0..n) {
                    val a = 2.0 * PI * i / n
                    val hx = 16.0 * sin(a) * sin(a) * sin(a)
                    val hy = -(13.0 * cos(a) - 5.0 * cos(2 * a) - 2.0 * cos(3 * a) - cos(4 * a))
                    val x = (cx + hx / 17.0 * (w * 0.5f)).toFloat()
                    val y = (cy + (hy - 1.5) / 16.5 * (h * 0.5f)).toFloat()
                    if (i == 0) p.move(x, y) else p.line(x, y)
                }
            }
            ShapeKind.SPEECH -> {
                val bodyB = t + h * 0.78f
                p.poly(listOf(
                    l to t, r to t, r to bodyB,
                    l + w * 0.46f to bodyB, l + w * 0.22f to b, l + w * 0.28f to bodyB,
                    l to bodyB,
                ))
            }
            ShapeKind.PARALLELOGRAM -> p.poly(listOf(pt(.22f, 0f), pt(1f, 0f), pt(.78f, 1f), pt(0f, 1f)))
            ShapeKind.TRAPEZOID -> p.poly(listOf(pt(.22f, 0f), pt(.78f, 0f), pt(1f, 1f), pt(0f, 1f)))

            // Química
            ShapeKind.BENZENE -> {
                p.poly(regular(6, cx, cy, w / 2f, h / 2f))
                p.ellipse(cx, cy, w * 0.27f, h * 0.27f)
            }
            ShapeKind.CYCLOHEXANE -> p.poly(regular(6, cx, cy, w / 2f, h / 2f))
            ShapeKind.CYCLOPENTANE -> p.poly(regular(5, cx, cy, w / 2f, h / 2f))
            ShapeKind.BEAKER -> {
                p.move(l, t); p.line(r, t)
                p.move(l + w * .08f, t); p.line(l + w * .08f, b); p.line(r - w * .08f, b); p.line(r - w * .08f, t)
                p.move(l + w * .08f, t + h * .55f); p.line(r - w * .08f, t + h * .55f)
            }
            ShapeKind.FLASK -> p.poly(listOf(pt(.38f, 0f), pt(.62f, 0f), pt(.62f, .35f), pt(1f, 1f), pt(0f, 1f), pt(.38f, .35f)))
            ShapeKind.VOLUMETRIC -> {
                val neckL = l + w * 0.41f; val neckR = l + w * 0.59f
                val bulbCy = t + h * 0.72f; val bulbRx = w * 0.42f; val bulbRy = h * 0.28f
                p.move(neckL - w * 0.04f, t); p.line(neckR + w * 0.04f, t)
                p.move(neckL, t); p.line(neckL, t + h * 0.45f)
                p.move(neckR, t); p.line(neckR, t + h * 0.45f)
                p.move(neckL - w * 0.03f, t + h * 0.24f); p.line(neckR + w * 0.03f, t + h * 0.24f)
                p.ellipse(cx, bulbCy, bulbRx, bulbRy, -0.35 * PI, 1.35 * PI, true)
            }
            ShapeKind.TEST_TUBE -> {
                val rad = w * 0.3f
                p.move(cx - rad, t); p.line(cx - rad, b - rad); p.ellipse(cx, b - rad, rad, rad, PI, 0.0, false); p.line(cx + rad, t)
            }
            ShapeKind.FUNNEL -> {
                p.poly(listOf(pt(0f, 0f), pt(1f, 0f), pt(.58f, .55f), pt(.58f, 1f), pt(.42f, .92f), pt(.42f, .55f)))
            }

            ShapeKind.TABLE -> {
                val rows = tableRows.coerceIn(1, 20); val cols = tableCols.coerceIn(1, 12)
                p.poly(listOf(l to t, r to t, r to b, l to b), closed = true)
                for (i in 1 until rows) { val y = t + h * i / rows; p.move(l, y); p.line(r, y) }
                for (j in 1 until cols) { val x = l + w * j / cols; p.move(x, t); p.line(x, b) }
            }

            // Matemática & 3D
            ShapeKind.AXES -> {
                val g = min(w, h) * 0.05f + 6f
                p.move(l, b); p.line(r, b); p.line(r - g, b - g * .6f); p.move(r, b); p.line(r - g, b + g * .6f)
                p.move(l, b); p.line(l, t); p.line(l - g * .6f, t + g); p.move(l, t); p.line(l + g * .6f, t + g)
            }
            ShapeKind.AXES_4Q -> {
                val g = min(w, h) * 0.045f + 6f
                p.move(l, cy); p.line(r, cy); p.line(r - g, cy - g * .6f); p.move(r, cy); p.line(r - g, cy + g * .6f)
                p.move(cx, b); p.line(cx, t); p.line(cx - g * .6f, t + g); p.move(cx, t); p.line(cx + g * .6f, t + g)
            }
            ShapeKind.AXES_3D -> {
                val ox = l + w * 0.36f; val oy = t + h * 0.62f
                arrow(p, ox, oy, ox, t, head = true, tail = false)
                arrow(p, ox, oy, r, oy, head = true, tail = false)
                arrow(p, ox, oy, l, b, head = true, tail = false)
            }
            ShapeKind.SINE_WAVE -> {
                val n = 64
                for (i in 0..n) {
                    val u = i.toFloat() / n
                    val x = l + w * u
                    val y = cy - (h * 0.45f) * sin(u * 2.0 * PI).toFloat()
                    if (i == 0) p.move(x, y) else p.line(x, y)
                }
            }
            ShapeKind.PARABOLA -> {
                val n = 48
                for (i in 0..n) {
                    val u = -1f + 2f * i / n
                    val x = cx + u * (w * 0.5f)
                    val y = b - (1f - u * u) * 0f - u * u * 0f // vértice embaixo: y = b - h*(u^2)? Não: parábola clássica U tem vértice em b!
                    val py = b - (u * u) * h
                    if (i == 0) p.move(x, py) else p.line(x, py)
                }
            }
            ShapeKind.RIGHT_ANGLE -> {
                val sq = min(w, h) * 0.22f
                p.move(l, t); p.line(l, b); p.line(r, b)
                p.move(l, b - sq); p.line(l + sq, b - sq); p.line(l + sq, b)
                p.move(l + sq * 0.48f, b - sq * 0.48f); p.line(l + sq * 0.52f, b - sq * 0.48f)
            }
            ShapeKind.CUBE -> {
                val d = min(w, h) * 0.3f
                p.poly(listOf(l to t + d, r - d to t + d, r - d to b, l to b))
                p.poly(listOf(l to t + d, l + d to t, r to t, r - d to t + d), closed = false)
                p.move(r, t); p.line(r, b - d); p.line(r - d, b)
            }
            ShapeKind.PYRAMID -> {
                val apex = cx to t
                val bl = l to b - h * 0.14f
                val br = l + w * 0.74f to b
                val backR = r to b - h * 0.24f
                p.poly(listOf(apex, br, bl))
                p.poly(listOf(apex, backR, br), closed = false)
            }
            ShapeKind.CYLINDER -> {
                val ry = min(h * 0.12f, w * 0.25f)
                p.ellipse(cx, t + ry, w / 2f, ry)
                p.move(l, t + ry); p.line(l, b - ry); p.ellipse(cx, b - ry, w / 2f, ry, PI, 0.0, false); p.line(r, t + ry)
            }
            ShapeKind.CONE -> {
                val ry = min(h * 0.12f, w * 0.25f)
                p.move(l, b - ry); p.line(cx, t); p.line(r, b - ry)
                p.ellipse(cx, b - ry, w / 2f, ry)
            }
            ShapeKind.SPHERE -> {
                val rad = min(w, h) * 0.5f
                p.ellipse(cx, cy, rad, rad)
                p.ellipse(cx, cy, rad, rad * 0.32f)
            }

            // Física & Circuitos
            ShapeKind.SPRING -> {
                p.move(l, cy); p.line(l + w * 0.1f, cy)
                val coils = 6
                val spanW = w * 0.8f
                val n = coils * 16
                for (i in 0..n) {
                    val u = i.toFloat() / n
                    val x = l + w * 0.1f + spanW * u + (spanW / coils * 0.22f) * cos(u * coils * 2 * PI).toFloat()
                    val y = cy - (h * 0.42f) * sin(u * coils * 2 * PI).toFloat()
                    p.line(x, y)
                }
                p.line(r, cy)
            }
            ShapeKind.RESISTOR -> {
                p.move(l, cy); p.line(l + w * 0.15f, cy)
                val peaks = 6
                val seg = (w * 0.7f) / peaks
                for (i in 0 until peaks) {
                    val xMid = l + w * 0.15f + (i + 0.5f) * seg
                    val yPeak = if (i % 2 == 0) t + h * 0.12f else b - h * 0.12f
                    p.line(xMid, yPeak)
                }
                p.line(r - w * 0.15f, cy); p.line(r, cy)
            }
            ShapeKind.CAPACITOR -> {
                val gap = max(10f, w * 0.12f)
                p.move(l, cy); p.line(cx - gap * 0.5f, cy)
                p.move(cx - gap * 0.5f, t + h * 0.1f); p.line(cx - gap * 0.5f, b - h * 0.1f)
                p.move(cx + gap * 0.5f, t + h * 0.1f); p.line(cx + gap * 0.5f, b - h * 0.1f)
                p.move(cx + gap * 0.5f, cy); p.line(r, cy)
            }
            ShapeKind.INDUCTOR -> {
                p.move(l, cy); p.line(l + w * 0.12f, cy)
                val loops = 4
                val lw = (w * 0.76f) / loops
                for (i in 0 until loops) {
                    val lcx = l + w * 0.12f + (i + 0.5f) * lw
                    p.ellipse(lcx, cy, lw * 0.5f, h * 0.38f, PI, 2 * PI, newPath = false)
                }
                p.line(r, cy)
            }
            ShapeKind.LENS_CONVEX -> {
                p.quad(cx, t, r + w * 0.18f, cy, cx, b, true)
                p.quad(cx, b, l - w * 0.18f, cy, cx, t, false)
            }
        }
        return p.build()
    }

    private fun arrow(p: PolyBuilder, ax: Float, ay: Float, bx: Float, by: Float, head: Boolean, tail: Boolean) {
        val len = hypot(bx - ax, by - ay)
        val hl = min(42f, max(14f, len * 0.18f))
        val ang = atan2((by - ay).toDouble(), (bx - ax).toDouble())
        p.move(ax, ay); p.line(bx, by)
        fun headAt(x: Float, y: Float, a: Double) {
            p.move((x - hl * cos(a - 0.45)).toFloat(), (y - hl * sin(a - 0.45)).toFloat())
            p.line(x, y)
            p.line((x - hl * cos(a + 0.45)).toFloat(), (y - hl * sin(a + 0.45)).toFloat())
        }
        if (head) headAt(bx, by, ang)
        if (tail) headAt(ax, ay, ang + PI)
    }

    private fun regular(n: Int, cx: Float, cy: Float, rx: Float, ry: Float, start: Double = -PI / 2) =
        List(n) { i ->
            val a = start + i * 2 * PI / n
            (cx + rx * cos(a)).toFloat() to (cy + ry * sin(a)).toFloat()
        }

    private fun starPoints(points: Int, cx: Float, cy: Float, rx: Float, ry: Float, innerRatio: Float): List<Pair<Float, Float>> {
        val pts = ArrayList<Pair<Float, Float>>(points * 2)
        for (i in 0 until points * 2) {
            val a = -PI / 2 + i * PI / points
            val k = if (i % 2 == 0) 1f else innerRatio
            pts.add((cx + rx * k * cos(a)).toFloat() to (cy + ry * k * sin(a)).toFloat())
        }
        return pts
    }
}

/**
 * Reconhecedor inteligente de formas à mão livre (estilo GoodNotes / Notability):
 *  - Reta (com alinhamento automático a 0°/90° quando muito próxima do eixo)
 *  - Seta de traço único (reta com gancho na ponta)
 *  - Polilinhas abertas limpas (L / eixos / V / arcos suaves)
 *  - Círculo, elipse, triângulo, quadrado, retângulo, losango, pentágono, hexágono
 *    (mesmo quando o usuário deixa uma pequena fresta ou sobreposição ao fechar!).
 */
object ShapeRecognizer {
    fun recognize(xs: FloatArray, ys: FloatArray, n: Int): List<FloatArray>? {
        if (n < 6) return null
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        var len = 0f
        for (i in 0 until n) {
            l = min(l, xs[i]); r = max(r, xs[i]); t = min(t, ys[i]); b = max(b, ys[i])
            if (i > 0) len += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        }
        val w = r - l; val h = b - t
        val diag = hypot(w, h)
        if (diag < 25f || len < 25f) return null
        val endDist = hypot(xs[n - 1] - xs[0], ys[n - 1] - ys[0])

        // 1) Linha reta: percurso quase colinear entre as extremidades.
        if (endDist / len > 0.88f) {
            var x1 = xs[n - 1]; var y1 = ys[n - 1]
            val deg = abs(Math.toDegrees(atan2((y1 - ys[0]).toDouble(), (x1 - xs[0]).toDouble())))
            if (deg < 4.5 || deg > 175.5) y1 = ys[0]
            else if (abs(deg - 90.0) < 4.5) x1 = xs[0]
            return ShapeFactory.build(ShapeKind.LINE, xs[0], ys[0], x1, y1)
        }

        val rawPts = ArrayList<Pair<Float, Float>>(n)
        for (i in 0 until n) rawPts.add(xs[i] to ys[i])

        // 2) Formas fechadas (tolera até 34% da maior dimensão de fresta/sobreposição no fechamento).
        val isClosed = endDist <= 0.34f * max(w, h) && len >= 1.8f * diag
        if (isClosed) {
            val closedPts = ArrayList<Pair<Float, Float>>(n + 1).apply { addAll(rawPts); add(xs[0] to ys[0]) }
            val simp = rdp(closedPts, 0.068f * diag)
            val corners = simp.size - 1

            val cx = (l + r) / 2f; val cy = (t + b) / 2f
            val rx = max(w / 2f, 1f); val ry = max(h / 2f, 1f)
            var dev = 0f
            for (i in 0 until n) {
                val dx = (xs[i] - cx) / rx; val dy = (ys[i] - cy) / ry
                dev += abs(sqrt(dx * dx + dy * dy) - 1f)
            }
            dev /= n

            if (corners == 3 && dev > 0.08f) return polygon(snapPolygonVertices(simp.dropLast(1)))
            if (corners == 4 && dev > 0.085f) {
                val v = simp.dropLast(1)
                if (isAxisAligned(v)) {
                    // Se quase quadrado, nivela num quadrado perfeito!
                    if (abs(w - h) / max(w, h) < 0.12f) {
                        val half = (w + h) * 0.25f
                        return ShapeFactory.build(ShapeKind.RECT, cx - half, cy - half, cx + half, cy + half)
                    }
                    return ShapeFactory.build(ShapeKind.RECT, l, t, r, b)
                }
                return polygon(v)
            }
            if (dev < 0.175f || corners > 6) {
                return if (abs(w - h) / max(w, h) < 0.18f) {
                    val rad = (w + h) / 4f
                    ShapeFactory.build(ShapeKind.CIRCLE, cx - rad, cy - rad, cx + rad, cy + rad)
                } else {
                    ShapeFactory.build(ShapeKind.ELLIPSE, l, t, r, b)
                }
            }
            if (corners in 5..6) return polygon(simp.dropLast(1))
            return null
        }

        // 3) Formas abertas intencionais (L / canto reto / V / arco limpo):
        // Exige segmentos bem retos (erro RDP baixo) para nunca confundir rabiscos ou palavras!
        val openSimp = rdp(rawPts, 0.055f * diag)
        if (openSimp.size in 3..4 && endDist > 0.42f * diag) {
            // Verifica se os trechos entre os cantos detectados são genuinamente retilíneos.
            var straightLen = 0f
            for (i in 0 until openSimp.size - 1) {
                straightLen += hypot(openSimp[i + 1].first - openSimp[i].first, openSimp[i + 1].second - openSimp[i].second)
            }
            if (straightLen / len > 0.91f) {
                val snapped = snapPolygonVertices(openSimp)
                val p = PolyBuilder()
                p.poly(snapped, closed = false)
                return p.build()
            }
        }
        return null
    }

    private fun snapPolygonVertices(v: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        if (v.size < 2) return v
        val out = v.toMutableList()
        for (i in 0 until out.lastIndex) {
            val (x0, y0) = out[i]; val (x1, y1) = out[i + 1]
            val deg = abs(Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())))
            if (deg < 5.0 || deg > 175.0) out[i + 1] = x1 to y0
            else if (abs(deg - 90.0) < 5.0) out[i + 1] = x0 to y1
        }
        return out
    }

    private fun polygon(v: List<Pair<Float, Float>>): List<FloatArray> {
        val p = PolyBuilder()
        p.poly(v)
        return p.build()
    }

    private fun isAxisAligned(v: List<Pair<Float, Float>>): Boolean {
        for (i in v.indices) {
            val (x0, y0) = v[i]; val (x1, y1) = v[(i + 1) % v.size]
            val a = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).let { ((it % 90) + 90) % 90 }
            if (a > 14 && a < 76) return false
        }
        return true
    }

    fun rdp(pts: List<Pair<Float, Float>>, eps: Float): List<Pair<Float, Float>> {
        if (pts.size < 3) return pts
        var maxD = 0f; var idx = 0
        val (ax, ay) = pts.first(); val (bx, by) = pts.last()
        for (i in 1 until pts.size - 1) {
            val d = sqrt(Geo.pointSegDistSq(pts[i].first, pts[i].second, ax, ay, bx, by))
            if (d > maxD) { maxD = d; idx = i }
        }
        if (maxD <= eps) return listOf(pts.first(), pts.last())
        val left = rdp(pts.subList(0, idx + 1), eps)
        val right = rdp(pts.subList(idx, pts.size), eps)
        return left.dropLast(1) + right
    }
}
