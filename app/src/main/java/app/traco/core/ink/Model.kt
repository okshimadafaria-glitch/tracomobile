package app.traco.core.ink

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Núcleo do modelo de tinta. Este pacote (app.traco.core.*) é Kotlin puro,
 * sem dependências do Android, para poder ser testado na JVM.
 *
 * Unidades: coordenadas de página em décimos de milímetro (A4 = 2100 x 2970).
 */

enum class PenType(val id: Int) {
    BALLPOINT(0), FOUNTAIN(1), PENCIL(2), HIGHLIGHTER(3), BRUSH(4), FINELINER(5);

    companion object {
        fun fromId(id: Int): PenType = entries.firstOrNull { it.id == id } ?: BALLPOINT
    }
}

/** VARIABLE: espessura varia por ponto (pressão/pena). UNIFORM: espessura constante, desenhado como um único caminho. */
enum class RenderMode { VARIABLE, UNIFORM }

class PenProfile(
    /** 0 = ignora pressão, 1 = pressão controla totalmente a espessura. */
    val pressureWeight: Float,
    /** Fator mínimo de espessura com pressão zero. */
    val minFactor: Float,
    /** Pena caligráfica: espessura depende da direção do traço. */
    val nib: Boolean,
    val mode: RenderMode,
    /** Textura granulada (lápis). */
    val textured: Boolean,
)

private val PROFILES = mapOf(
    PenType.BALLPOINT to PenProfile(0.42f, 0.55f, nib = false, mode = RenderMode.VARIABLE, textured = false),
    PenType.FOUNTAIN to PenProfile(0.92f, 0.24f, nib = true, mode = RenderMode.VARIABLE, textured = false),
    PenType.PENCIL to PenProfile(0.35f, 0.62f, nib = false, mode = RenderMode.VARIABLE, textured = true),
    PenType.HIGHLIGHTER to PenProfile(0f, 1f, nib = false, mode = RenderMode.UNIFORM, textured = false),
    // Pincel: muito sensível à pressão, pontas afiladas e orgânicas.
    PenType.BRUSH to PenProfile(1f, 0.14f, nib = false, mode = RenderMode.VARIABLE, textured = false),
    // Caneta técnica: espessura constante e uniforme.
    PenType.FINELINER to PenProfile(0f, 1f, nib = false, mode = RenderMode.VARIABLE, textured = false),
)

val PenType.profile: PenProfile get() = PROFILES.getValue(this)

/**
 * Estilo gravado junto ao traço. A curva de pressão (gamma) é armazenada para que
 * mudar a sensibilidade depois não altere traços antigos.
 */
data class StrokeStyle(
    val pen: PenType,
    /** ARGB. */
    val color: Int,
    /** Espessura-base em unidades de página. */
    val width: Float,
    val pressureGamma: Float = 1f,
    /** Tipo de linha: 0 contínua, 1 tracejada, 2 pontilhada. */
    val dash: Int = 0,
    /** Nitidez da ponta (0 = arredondada, 1 = ponta bem afilada). */
    val tipSharpness: Float = 0.5f,
    /** Achatamento caligráfico da pena (-1 = padrão do perfil, 0 = redonda, 1 = itálica plana). */
    val tipFlatness: Float = -1f,
)

/** Retângulo imutável em coordenadas de página. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val isEmpty get() = right <= left || bottom <= top

    fun intersects(o: Box) = left <= o.right && o.left <= right && top <= o.bottom && o.top <= bottom
    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
    fun inflate(d: Float) = Box(left - d, top - d, right + d, bottom + d)
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

    companion object {
        fun ofSegment(ax: Float, ay: Float, bx: Float, by: Float, r: Float) =
            Box(min(ax, bx) - r, min(ay, by) - r, max(ax, bx) + r, max(ay, by) + r)
    }
}

/**
 * Traço vetorial imutável. Os pontos são armazenados em arrays primitivos
 * (sem objeto por ponto) para economizar memória e acelerar a serialização.
 *
 * ts = tempo em ms desde o início do traço (base para sincronizar com áudio na Fase 3).
 */
class Stroke(
    val id: Long,
    /** Ordem de empilhamento. Pedaços de um traço cortado herdam o z do original. */
    val z: Long,
    val style: StrokeStyle,
    val xs: FloatArray,
    val ys: FloatArray,
    val ps: FloatArray,
    val ts: IntArray,
    /** Instante absoluto (epoch ms) do início do traço. */
    val createdAt: Long = 0L,
) {
    init {
        require(xs.size == ys.size && ys.size == ps.size && ps.size == ts.size) { "arrays de tamanhos diferentes" }
        require(xs.isNotEmpty()) { "traço vazio" }
    }

    val size: Int get() = xs.size

    /** Carimbo mutável para deduplicação sem alocação em consultas espaciais na thread principal. */
    @Transient var queryStamp: Int = 0

    /** Metade da maior espessura possível deste traço. */
    val maxHalfWidth: Float get() = style.width * 0.5f + 0.5f

    val bounds: Box = run {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in xs.indices) {
            val x = xs[i]; val y = ys[i]
            if (x < l) l = x; if (x > r) r = x
            if (y < t) t = y; if (y > b) b = y
        }
        Box(l, t, r, b).inflate(style.width * 0.5f + 1f)
    }

    fun copyWithPoints(newId: Long, xs: FloatArray, ys: FloatArray, ps: FloatArray, ts: IntArray) =
        Stroke(newId, z, style, xs, ys, ps, ts, createdAt)

    /**
     * Gera uma cópia transformada (translação, escala em torno de pivô, rotação e/ou nova cor)
     * para as ferramentas de Seleção / Laço e edição interativa de Formas.
     */
    fun transformed(
        newId: Long,
        newZ: Long = z,
        dx: Float = 0f,
        dy: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        pivotX: Float = 0f,
        pivotY: Float = 0f,
        angleRad: Float = 0f,
        newColor: Int? = null,
    ): Stroke {
        val n = xs.size
        val nxs = FloatArray(n)
        val nys = FloatArray(n)
        val cosA = kotlin.math.cos(angleRad)
        val sinA = kotlin.math.sin(angleRad)
        for (i in 0 until n) {
            val sx = (xs[i] - pivotX) * scaleX
            val sy = (ys[i] - pivotY) * scaleY
            val rx = if (angleRad != 0f) sx * cosA - sy * sinA else sx
            val ry = if (angleRad != 0f) sx * sinA + sy * cosA else sy
            nxs[i] = pivotX + rx + dx
            nys[i] = pivotY + ry + dy
        }
        val widthScale = kotlin.math.sqrt(kotlin.math.abs(scaleX * scaleY)).coerceIn(0.25f, 6f)
        val updatedStyle = style.copy(
            color = newColor ?: style.color,
            width = (style.width * widthScale).coerceIn(1f, 240f),
        )
        return Stroke(newId, newZ, updatedStyle, nxs, nys, ps.copyOf(), ts.copyOf(), createdAt)
    }
}

/**
 * Imagem posicionada na página (unidades de 0,1 mm). O arquivo binário fica na pasta `images/`
 * do caderno, referenciado por [fileName].
 */
data class PageImage(
    val id: Long,
    val z: Long,
    val fileName: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotationDeg: Float = 0f,
    val alpha: Float = 1f,
    val createdAt: Long = 0L,
) {
    val centerX: Float get() = x + width * 0.5f
    val centerY: Float get() = y + height * 0.5f

    val bounds: Box
        get() {
            if (kotlin.math.abs(rotationDeg) < 0.01f) return Box(x, y, x + width, y + height)
            val rad = Math.toRadians(rotationDeg.toDouble())
            val c = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
            val s = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
            val hw = (width * c + height * s) * 0.5f
            val hh = (width * s + height * c) * 0.5f
            return Box(centerX - hw, centerY - hh, centerX + hw, centerY + hh)
        }

    fun containsPoint(px: Float, py: Float, margin: Float = 0f): Boolean {
        val dx = px - centerX
        val dy = py - centerY
        val rad = -Math.toRadians(rotationDeg.toDouble())
        val c = kotlin.math.cos(rad).toFloat()
        val s = kotlin.math.sin(rad).toFloat()
        val lx = dx * c - dy * s
        val ly = dx * s + dy * c
        val hw = width * 0.5f + margin
        val hh = height * 0.5f + margin
        return lx in -hw..hw && ly in -hh..hh
    }
}

/** Fator de espessura em função da pressão (0..1). */
object StrokeWidth {
    fun factor(profile: PenProfile, gamma: Float, pressure: Float): Float {
        if (profile.pressureWeight == 0f) return 1f
        val c = pressure.coerceIn(0f, 1f).pow(gamma)
        val f = profile.minFactor + (1f - profile.minFactor) * c
        return 1f - profile.pressureWeight + profile.pressureWeight * f
    }

    /**
     * Calcula a espessura de cada ponto (unidades de página), combinando sensibilidade à pressão,
     * achatamento da pena (tipFlatness) e nitidez de entrada/saída da ponta (tipSharpness).
     */
    /**
     * [live] = true enquanto a caneta ainda está na tela. Nesse caso NADA que dependa do total de pontos
     * é aplicado (nem "ponto isolado" nem afinamento final): a largura de um ponto já desenhado nunca muda
     * enquanto o traço cresce. Isso elimina o início "gordinho que depois afina" e o rabo que pulsa.
     * O afinamento das pontas é medido em comprimento (não em número de amostras), então não depende
     * da velocidade da mão nem da taxa de amostragem da caneta.
     */
    fun compute(style: StrokeStyle, xs: FloatArray, ys: FloatArray, ps: FloatArray, n: Int, out: FloatArray, live: Boolean = false) {
        if (n <= 0) return
        val profile = style.pen.profile
        val flatness = if (style.tipFlatness >= 0f) style.tipFlatness.coerceIn(0f, 1f) else (if (profile.nib) 0.65f else 0f)
        val sharpness = style.tipSharpness.coerceIn(0f, 1f)

        // Comprimento acumulado (unidades de página).
        var total = 0f
        var cum = cumBuf.get()!!
        if (cum.size < n) { cum = FloatArray(maxOf(n, cum.size * 2)); cumBuf.set(cum) }
        cum[0] = 0f
        for (i in 1 until n) {
            val dx = xs[i] - xs[i - 1]; val dy = ys[i] - ys[i - 1]
            total += kotlin.math.sqrt(dx * dx + dy * dy)
            cum[i] = total
        }
        // Ponto isolado (toque rápido) só é decidido no traço final.
        val isDot = !live && total < style.width * 0.6f
        val tapers = sharpness > 0.05f && style.pen != PenType.FINELINER && style.pen != PenType.HIGHLIGHTER && !isDot
        val taperLen = style.width * (0.6f + 2.6f * sharpness)
        val endTaperLen = min(taperLen, total * 0.35f)
        val minTip = 1f - 0.7f * sharpness

        for (i in 0 until n) {
            val effP = if (isDot) max(ps[i], 0.55f) else ps[i]
            var w = style.width * factor(profile, style.pressureGamma, effP)
            if (flatness > 0.03f && n > 1 && !isDot) {
                // Janela só para trás enquanto ao vivo, para a direção não mudar quando chegam pontos novos.
                val a = maxOf(i - 3, 0); val b = if (live) i else minOf(i + 3, n - 1)
                val a2 = if (live && b == a) maxOf(i - 1, 0) else a
                val dx = xs[b] - xs[a2]; val dy = ys[b] - ys[a2]
                val len = kotlin.math.sqrt(dx * dx + dy * dy)
                if (len > 1e-3f) {
                    val s = kotlin.math.abs((0.766f * dx - 0.643f * dy) / len)
                    val minNib = 1f - 0.72f * flatness
                    w *= minNib + (1f - minNib) * s
                }
            }
            if (tapers) {
                val ds = cum[i]
                if (ds < taperLen) w *= minTip + (1f - minTip) * smooth(ds / taperLen)
                if (!live && endTaperLen > 1e-3f) {
                    val de = total - cum[i]
                    if (de < endTaperLen) w *= minTip + (1f - minTip) * smooth(de / endTaperLen)
                }
            }
            out[i] = max(w, style.width * 0.10f)
        }
    }

    // Um buffer por thread: o traço ao vivo (thread principal) e os blocos (thread própria) usam ao mesmo tempo.
    private val cumBuf = ThreadLocal.withInitial { FloatArray(256) }

    private fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
}
