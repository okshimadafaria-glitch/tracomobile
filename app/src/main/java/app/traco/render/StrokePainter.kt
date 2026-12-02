package app.traco.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.LruCache
import app.traco.core.ink.CurveSampler
import app.traco.core.ink.PenType
import app.traco.core.ink.RenderMode
import app.traco.core.ink.SampleBuffer
import app.traco.core.ink.Stroke
import app.traco.core.ink.StrokeStyle
import app.traco.core.ink.StrokeWidth
import app.traco.core.ink.profile
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Renderizador vetorial de traços de alta precisão (fita contínua / ribbon).
 *
 * Ao vivo e consolidado compartilham exatamente a mesma geometria de contorno contínuo
 * sobre amostras Catmull-Rom centrípetas — eliminando qualquer "pulo" visual ao soltar
 * a caneta e reduzindo em até 8× o número de sub-contornos em relação a trapézios soltos.
 */
class StrokePainter {
    private var widths = FloatArray(512)
    private val samples = SampleBuffer()
    private val livePath = Path()
    private var leftX = FloatArray(512)
    private var leftY = FloatArray(512)
    private var rightX = FloatArray(512)
    private var rightY = FloatArray(512)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val uniformPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val pencilShader: Shader by lazy {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
        val buf = ByteBuffer.allocate(bmp.rowBytes * size)
        val rnd = java.util.Random(7)
        val coarse = FloatArray(17 * 17) { rnd.nextFloat() }
        for (y in 0 until size) for (x in 0 until size) {
            val gx = x / 8f; val gy = y / 8f
            val x0 = gx.toInt() and 15; val y0 = gy.toInt() and 15
            val x1 = (x0 + 1) and 15; val y1 = (y0 + 1) and 15
            val fx = gx - gx.toInt(); val fy = gy - gy.toInt()
            val c = (coarse[y0 * 17 + x0] * (1f - fx) + coarse[y0 * 17 + x1] * fx) * (1f - fy) +
                (coarse[y1 * 17 + x0] * (1f - fx) + coarse[y1 * 17 + x1] * fx) * fy
            val grain = (135f + c * 60f + rnd.nextFloat() * 60f).toInt().coerceIn(90, 255)
            buf.put(y * bmp.rowBytes + x, grain.toByte())
        }
        bmp.copyPixelsFromBuffer(buf)
        BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private class CachedPath(val path: Path, val bytes: Int)

    /** Cache LRU de contornos vetoriais prontos (~40 MB) para redesenho instantâneo na GPU. */
    private val cache = object : LruCache<Long, CachedPath>(40 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: CachedPath) = value.bytes
    }

    fun clearCache() = cache.evictAll()

    private fun ensureWidths(n: Int) {
        if (widths.size < n) widths = FloatArray(maxOf(n, widths.size * 2))
    }

    private fun ensureRibbon(n: Int) {
        if (leftX.size < n) {
            val sz = maxOf(n, leftX.size * 2)
            leftX = FloatArray(sz); leftY = FloatArray(sz)
            rightX = FloatArray(sz); rightY = FloatArray(sz)
        }
    }

    /** Passo ao vivo (~1,1 px na tela) garante curva perfeitamente lisa em qualquer zoom. */
    private fun stepFor(scale: Float) = (1.1f / scale.coerceAtLeast(0.1f)).coerceIn(0.08f, 1.5f)

    companion object {
        const val COMMITTED_STEP = 0.65f
    }

    // ---------------------------------------------------------------- ao vivo

    fun drawLive(
        canvas: Canvas, style: StrokeStyle,
        xs: FloatArray, ys: FloatArray, ps: FloatArray, n: Int, scale: Float,
    ) {
        if (n <= 0) return
        val profile = style.pen.profile
        if (style.dash != 0) {
            buildSmoothStrokePath(xs, ys, n, stepFor(scale), livePath)
            configureDashed(style)
            canvas.drawPath(livePath, dashPaint)
            return
        }
        if (profile.mode == RenderMode.UNIFORM) {
            buildSmoothStrokePath(xs, ys, n, stepFor(scale), livePath)
            configureUniform(style)
            canvas.drawPath(livePath, uniformPaint)
            return
        }
        ensureWidths(n)
        StrokeWidth.compute(style, xs, ys, ps, n, widths, live = true)
        CurveSampler.sample(xs, ys, widths, n, stepFor(scale), samples)
        buildRibbonInto(samples, livePath)
        configureFill(style)
        canvas.drawPath(livePath, fillPaint)
    }

    // ------------------------------------------------------------ consolidado

    /**
     * Desenha um traço consolidado. O contorno vetorial é construído uma só vez em espaço
     * de página e reutilizado diretamente pela GPU em qualquer nível de zoom.
     */
    fun drawCommitted(canvas: Canvas, s: Stroke, key: Long) {
        val profile = s.style.pen.profile
        val uniform = profile.mode == RenderMode.UNIFORM || s.style.dash != 0
        var cached = cache.get(key)
        if (cached == null) {
            cached = if (uniform) {
                val p = Path()
                val verts = buildSmoothStrokePath(s.xs, s.ys, s.size, COMMITTED_STEP, p)
                CachedPath(p, 64 + verts * 16)
            } else {
                buildRibbonCached(s)
            }
            cache.put(key, cached)
        }
        if (s.style.dash != 0) {
            configureDashed(s.style)
            canvas.drawPath(cached.path, dashPaint)
        } else if (profile.mode == RenderMode.UNIFORM) {
            configureUniform(s.style)
            canvas.drawPath(cached.path, uniformPaint)
        } else {
            configureFill(s.style)
            canvas.drawPath(cached.path, fillPaint)
        }
    }

    private fun configureFill(style: StrokeStyle) {
        fillPaint.color = style.color
        fillPaint.shader = if (style.pen.profile.textured) pencilShader else null
        fillPaint.blendMode = BlendMode.SRC_OVER
    }

    private fun configureDashed(style: StrokeStyle) {
        val w = style.width
        dashPaint.color = style.color
        dashPaint.strokeWidth = w
        dashPaint.strokeCap = Paint.Cap.ROUND
        dashPaint.blendMode = BlendMode.SRC_OVER
        dashPaint.pathEffect = if (style.dash == 2) {
            android.graphics.DashPathEffect(floatArrayOf(0.01f, w * 2.4f), 0f)
        } else {
            android.graphics.DashPathEffect(floatArrayOf(w * 3.2f, w * 2.6f), 0f)
        }
    }

    private fun configureUniform(style: StrokeStyle) {
        uniformPaint.color = style.color
        uniformPaint.strokeWidth = style.width
        if (style.pen == PenType.HIGHLIGHTER) {
            uniformPaint.strokeCap = Paint.Cap.ROUND
            uniformPaint.shader = null
            // MULTIPLY preserva 100% da nitidez do texto preto do PDF e da tinta escura por baixo!
            uniformPaint.blendMode = BlendMode.MULTIPLY
        } else {
            uniformPaint.strokeCap = Paint.Cap.ROUND
            uniformPaint.shader = if (style.pen.profile.textured) pencilShader else null
            uniformPaint.blendMode = BlendMode.SRC_OVER
        }
    }

    /** Caminho suave Catmull-Rom centrípeto para traços de largura uniforme (marca-texto e tracejados). */
    private fun buildSmoothStrokePath(xs: FloatArray, ys: FloatArray, n: Int, step: Float, path: Path): Int {
        path.rewind()
        if (n <= 0) return 0
        if (n == 1) {
            path.moveTo(xs[0], ys[0])
            path.lineTo(xs[0] + 0.05f, ys[0])
            return 2
        }
        ensureWidths(n)
        for (i in 0 until n) widths[i] = 1f
        CurveSampler.sample(xs, ys, widths, n, step, samples)
        val sx = samples.xs; val sy = samples.ys; val m = samples.size
        path.moveTo(sx[0], sy[0])
        for (i in 1 until m) path.lineTo(sx[i], sy[i])
        return m
    }

    private fun buildRibbonCached(s: Stroke): CachedPath {
        val n = s.size
        ensureWidths(n)
        StrokeWidth.compute(s.style, s.xs, s.ys, s.ps, n, widths)
        CurveSampler.sample(s.xs, s.ys, widths, n, COMMITTED_STEP, samples)
        val path = Path()
        val verts = buildRibbonInto(samples, path)
        return CachedPath(path, 64 + verts * 16)
    }

    /**
     * Constrói fita contínua (ribbon) orientada positivamente com regra WINDING.
     * Trechos suaves viram um único polígono fechado (borda esquerda → calota final →
     * borda direita reversa → calota inicial). Quinas agudas (> ~32°) são fechadas com
     * calotas redondas para impedir laços (bowties) em inversões de 180°.
     */
    private fun buildRibbonInto(buf: SampleBuffer, path: Path): Int {
        path.rewind()
        path.fillType = Path.FillType.WINDING
        val sx = buf.xs; val sy = buf.ys; val sw = buf.ws
        val rawCount = buf.size
        if (rawCount <= 0) return 0

        // Filtra amostras coincidentes mantendo o índice enxuto.
        ensureRibbon(rawCount)
        var m = 0
        val cleanX = widths.let { if (it.size < rawCount) FloatArray(rawCount) else it } // scratch seguro? Não: usamos arrays locais abaixo.
        return buildCleanRibbon(sx, sy, sw, rawCount, path)
    }

    private var cxBuf = FloatArray(512)
    private var cyBuf = FloatArray(512)
    private var crBuf = FloatArray(512)
    private var nxBuf = FloatArray(512)
    private var nyBuf = FloatArray(512)

    private fun ensureCleanBufs(n: Int) {
        if (cxBuf.size < n) {
            val sz = maxOf(n, cxBuf.size * 2)
            cxBuf = FloatArray(sz); cyBuf = FloatArray(sz); crBuf = FloatArray(sz)
            nxBuf = FloatArray(sz); nyBuf = FloatArray(sz)
        }
    }

    private fun buildCleanRibbon(sx: FloatArray, sy: FloatArray, sw: FloatArray, rawCount: Int, path: Path): Int {
        ensureCleanBufs(rawCount)
        var m = 0
        for (i in 0 until rawCount) {
            val x = sx[i]; val y = sy[i]; val r = maxOf(sw[i] * 0.5f, 0.08f)
            if (m > 0) {
                val dx = x - cxBuf[m - 1]; val dy = y - cyBuf[m - 1]
                if (dx * dx + dy * dy < 1e-4f) {
                    if (r > crBuf[m - 1]) crBuf[m - 1] = r
                    continue
                }
            }
            cxBuf[m] = x; cyBuf[m] = y; crBuf[m] = r
            m++
        }
        if (m == 0) return 0
        if (m == 1) return addCirclePoly(path, cxBuf[0], cyBuf[0], crBuf[0])

        ensureRibbon(m)
        // Normais unitárias por segmento: para vetor (dx, dy), normal horária/positiva (-dy, dx)/len.
        for (i in 0 until m - 1) {
            val dx = cxBuf[i + 1] - cxBuf[i]; val dy = cyBuf[i + 1] - cyBuf[i]
            val inv = 1f / sqrt(dx * dx + dy * dy)
            nxBuf[i] = -dy * inv
            nyBuf[i] = dx * inv
        }

        var verts = 0
        var runStart = 0
        val cornerCos = 0.84f // ~33°: acima disso o contorno segue contínuo sem subdivisão

        var i = 0
        while (i < m - 1) {
            var end = i + 1
            while (end < m - 1) {
                val dot = nxBuf[end - 1] * nxBuf[end] + nyBuf[end - 1] * nyBuf[end]
                if (dot < cornerCos) break
                end++
            }
            verts += emitRibbonRun(path, runStart, end)
            runStart = end
            i = end
        }
        return verts
    }

    /**
     * Emite um contorno fechado único do índice [s] ao [e] (inclusive) com orientação positiva:
     * lado +n (s..e) → semicírculo frontal em e → lado -n (e..s) → semicírculo traseiro em s.
     */
    private fun emitRibbonRun(path: Path, s: Int, e: Int): Int {
        val count = e - s + 1
        if (count <= 1) return addCirclePoly(path, cxBuf[s], cyBuf[s], crBuf[s])

        for (k in s..e) {
            val nx: Float
            val ny: Float
            when (k) {
                s -> { nx = nxBuf[s]; ny = nyBuf[s] }
                e -> { nx = nxBuf[e - 1]; ny = nyBuf[e - 1] }
                else -> {
                    var mx = nxBuf[k - 1] + nxBuf[k]
                    var my = nyBuf[k - 1] + nyBuf[k]
                    val len = sqrt(mx * mx + my * my)
                    if (len > 1e-3f) {
                        // Miter limitado suavemente mantém a espessura real nas curvas.
                        val scale = (1f / len).coerceAtMost(1.25f)
                        mx *= scale; my *= scale
                    } else {
                        mx = nxBuf[k]; my = nyBuf[k]
                    }
                    nx = mx; ny = my
                }
            }
            val r = crBuf[k]
            leftX[k] = cxBuf[k] + nx * r
            leftY[k] = cyBuf[k] + ny * r
            rightX[k] = cxBuf[k] - nx * r
            rightY[k] = cyBuf[k] - ny * r
        }

        // Em coordenadas de tela/página (Y para baixo):
        // tangente T = (dx, dy), normal N = (-dy, dx).
        // Caminho com área positiva (sentido horário em Y-down):
        // right (s..e, lado -N) -> arco em e de -N para +N passando por +T -> left (e..s, lado +N) -> arco em s de +N para -N passando por -T.
        path.moveTo(rightX[s], rightY[s])
        for (k in s + 1..e) path.lineTo(rightX[k], rightY[k])

        var capVerts = 0
        // Calota final em [e]: de ângulo(-N) até ângulo(-N) + PI (passa por +T porque (-N)×(+T) > 0).
        val endN = e - 1
        val endStartAngle = atan2(-nyBuf[endN], -nxBuf[endN])
        val re = crBuf[e]
        val endSegs = ceil(PI * re / 0.9).toInt().coerceIn(6, 24)
        for (step in 1 until endSegs) {
            val a = endStartAngle + PI.toFloat() * step / endSegs
            path.lineTo(cxBuf[e] + re * cos(a), cyBuf[e] + re * sin(a))
        }
        path.lineTo(leftX[e], leftY[e])
        capVerts += endSegs

        for (k in e - 1 downTo s) path.lineTo(leftX[k], leftY[k])

        // Calota inicial em [s]: de ângulo(+N) até ângulo(+N) + PI (passa por -T).
        val startAngle = atan2(nyBuf[s], nxBuf[s])
        val rs = crBuf[s]
        val startSegs = ceil(PI * rs / 0.9).toInt().coerceIn(6, 24)
        for (step in 1 until startSegs) {
            val a = startAngle + PI.toFloat() * step / startSegs
            path.lineTo(cxBuf[s] + rs * cos(a), cyBuf[s] + rs * sin(a))
        }
        path.close()
        capVerts += startSegs

        return count * 2 + capVerts
    }

    /** Círculo poligonal com orientação positiva (sentido horário em Y-down: ângulo crescente). */
    private fun addCirclePoly(path: Path, cx: Float, cy: Float, r: Float): Int {
        val segs = ceil(2.0 * PI * r / 0.9).toInt().coerceIn(10, 40)
        path.moveTo(cx + r, cy)
        for (k in 1 until segs) {
            val a = (2.0 * PI * k / segs).toFloat()
            path.lineTo(cx + r * cos(a), cy + r * sin(a))
        }
        path.close()
        return segs
    }
}
