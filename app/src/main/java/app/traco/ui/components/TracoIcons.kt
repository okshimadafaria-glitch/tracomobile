package app.traco.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.traco.core.ink.PenType
import java.util.Locale

/**
 * Logotipo oficial do Traço: squircle grafite (#1C1D20), curva caligráfica branca
 * fluida e ponto índigo-cobalto (#5B7CFF).
 */
@Composable
fun TracoBrandLogo(size: Dp = 34.dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.27f))
            .background(Color(0xFF1C1D20)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            fun sx(v: Float) = w * (v / 108f)
            fun sy(v: Float) = h * (v / 108f)
            val wave = Path().apply {
                moveTo(sx(27f), sy(70f))
                cubicTo(sx(35f), sy(48f), sx(46f), sy(35f), sx(53f), sy(39f))
                cubicTo(sx(59f), sy(43f), sx(50f), sy(65f), sx(57f), sy(68f))
                cubicTo(sx(64f), sy(71f), sx(73f), sy(52f), sx(80f), sy(34f))
            }
            drawPath(
                path = wave,
                color = Color.White,
                style = Stroke(
                    width = w * 0.088f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            drawCircle(
                color = Color(0xFF5B7CFF),
                radius = w * 0.062f,
                center = Offset(sx(74.5f), sy(74.5f)),
            )
        }
    }
}

/**
 * Sistema de ícones vetoriais de precisão do Traço (grade 24×24).
 * Os 6 instrumentos de escrita/marcação seguem fielmente a geometria inclinada a 45°
 * do conjunto oficial enviado pelo usuário (Caneta Tinteiro, Caneta Esferográfica,
 * Caneta Pincel, Lápis, Caneta Técnica e Marcador de Texto).
 */
object TracoIcons {
    private enum class K { BOLD, LINE, FINE, TINT, SOLID }
    private class P(val d: String, val k: K = K.LINE)

    private const val INV_SQRT2 = 0.70710677f

    private fun f(v: Float): String = String.format(Locale.US, "%.2f", v)

    /**
     * Converte coordenadas paramétricas alinhadas ao eixo diagonal de 45° da caneta:
     *  - [s]: posição ao longo da ferramenta (-12 = ponta inferior esquerda, +12 = topo superior direito)
     *  - [t]: deslocamento perpendicular (+t = lado superior esquerdo, -t = lado inferior direito)
     */
    private fun xOf(s: Float, t: Float): Float = 12f + INV_SQRT2 * (s - t)
    private fun yOf(s: Float, t: Float): Float = 12f - INV_SQRT2 * (s + t)
    private fun pt(s: Float, t: Float): String = "${f(xOf(s, t))},${f(yOf(s, t))}"

    private fun seg(s0: Float, t0: Float, s1: Float, t1: Float): String =
        "M${pt(s0, t0)}L${pt(s1, t1)}"

    private fun poly(closed: Boolean, vararg st: Float): String {
        val sb = StringBuilder()
        var i = 0
        while (i < st.size) {
            sb.append(if (i == 0) 'M' else 'L')
            sb.append(pt(st[i], st[i + 1]))
            i += 2
        }
        if (closed) sb.append('z')
        return sb.toString()
    }

    private fun circle(cx: Float, cy: Float, r: Float) =
        "M${f(cx - r)},${f(cy)} a${f(r)},${f(r)} 0 1,0 ${f(2 * r)},0 a${f(r)},${f(r)} 0 1,0 ${f(-2 * r)},0z"

    private fun rrect(x: Float, y: Float, w: Float, h: Float, r: Float) =
        "M${x + r},${y}h${w - 2 * r}a$r,$r 0 0 1 $r,${r}v${h - 2 * r}a$r,$r 0 0 1 ${-r},${r}h${-(w - 2 * r)}a$r,$r 0 0 1 ${-r},${-r}v${-(h - 2 * r)}a$r,$r 0 0 1 $r,${-r}z"

    private fun build(name: String, parts: List<P>): ImageVector {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for (p in parts) {
            val nodes = addPathNodes(p.d)
            when (p.k) {
                K.SOLID -> b.addPath(nodes, fill = SolidColor(Color.White))
                K.TINT -> b.addPath(
                    nodes,
                    fill = SolidColor(Color.White.copy(alpha = 0.14f)),
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = 1.65f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
                K.BOLD -> b.addPath(
                    nodes,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = 1.72f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
                K.LINE -> b.addPath(
                    nodes,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = 1.55f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
                K.FINE -> b.addPath(
                    nodes,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = 1.28f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }
        return b.build()
    }

    // ------------------------------------------------------------------ 6 Ferramentas de Escrita & Marcação (Preset Oficial Enviado)

    /**
     * 1. Caneta Tinteiro: corpo superior abaulado, anel duplo arredondado,
     * pena larga chanfrada com respiro circular central e fenda até a ponta.
     */
    val Fountain = build("caneta_tinteiro", listOf(
        // Corpo superior com topo semiesférico
        P(
            "M${pt(1.9f, 2.55f)}L${pt(8.4f, 2.45f)}" +
                "A2.45,2.45 0 0 1 ${pt(8.4f, -2.45f)}" +
                "L${pt(1.9f, -2.55f)}",
            K.BOLD,
        ),
        // Colarinho duplo arredondado
        P(
            "M${pt(-0.2f, 2.95f)}L${pt(1.9f, 2.95f)}" +
                "L${pt(1.9f, -2.95f)}L${pt(-0.2f, -2.95f)}z",
            K.TINT,
        ),
        // Pena clássica de ombros largos convergindo para a ponta
        P(
            poly(
                closed = true,
                -0.2f, 2.35f,
                -3.1f, 4.25f,
                -11.2f, 0.25f,
                -11.2f, -0.25f,
                -3.1f, -4.25f,
                -0.2f, -2.35f,
            ),
            K.BOLD,
        ),
        // Furo de respiro central + fenda capilar até o bico
        P(circle(xOf(-4.2f, 0f), yOf(-4.2f, 0f), 1.32f), K.SOLID),
        P(seg(-11.1f, 0f, -4.2f, 0f), K.FINE),
    ))

    /**
     * 2. Caneta Esferográfica: corpo cilíndrico esguio, botão retrátil no topo,
     * clipe curvo lateral à esquerda, divisória superior e ponteira cônica.
     */
    val Ballpoint = build("caneta_esferografica", listOf(
        // Botão de clique superior
        P(
            "M${pt(9.1f, 1.10f)}L${pt(10.8f, 1.10f)}" +
                "A1.10,1.10 0 0 1 ${pt(10.8f, -1.10f)}" +
                "L${pt(9.1f, -1.10f)}",
            K.LINE,
        ),
        // Corpo cilíndrico com domo superior + cone inferior
        P(
            "M${pt(-6.2f, 2.05f)}L${pt(7.2f, 2.05f)}" +
                "A2.05,2.05 0 0 1 ${pt(7.2f, -2.05f)}" +
                "L${pt(-6.2f, -2.05f)}L${pt(-10.5f, -0.35f)}" +
                "L${pt(-10.5f, 0.35f)}z",
            K.BOLD,
        ),
        // Divisória da tampa e da ponteira cônica
        P(seg(3.6f, 2.05f, 3.6f, -2.05f), K.FINE),
        P(seg(-6.2f, 2.05f, -6.2f, -2.05f), K.FINE),
        // Clipe lateral curvo (lado superior esquerdo)
        P(
            "M${pt(7.6f, 1.95f)}Q${pt(6.8f, 3.55f)} ${pt(5.0f, 3.55f)}L${pt(0.6f, 3.55f)}",
            K.LINE,
        ),
        // Esfera na ponta
        P(seg(-10.5f, 0f, -11.5f, 0f), K.BOLD),
    ))

    /**
     * 3. Caneta Pincel (Brush Pen): cabo longo afilado, virola trapezoidal
     * demarcada e ponta de cerdas flexíveis em gota caligráfica.
     */
    val Brush = build("caneta_pincel", listOf(
        // Cabo afilado orgânico até o topo
        P(
            "M${pt(-1.5f, 2.10f)}" +
                "Q${pt(5.2f, 2.25f)} ${pt(10.7f, 0.85f)}" +
                "A0.85,0.85 0 0 1 ${pt(10.7f, -0.85f)}" +
                "Q${pt(5.2f, -2.25f)} ${pt(-1.5f, -2.10f)}",
            K.BOLD,
        ),
        // Virola (colar trapezoidal)
        P(
            poly(
                closed = true,
                -1.5f, 2.10f,
                -4.5f, 1.50f,
                -4.5f, -1.50f,
                -1.5f, -2.10f,
            ),
            K.TINT,
        ),
        // Ponta de pincel flexível em gota
        P(
            "M${pt(-4.5f, 1.50f)}" +
                "C${pt(-6.3f, 2.65f)} ${pt(-8.6f, 2.15f)} ${pt(-11.5f, 0f)}" +
                "C${pt(-8.6f, -2.15f)} ${pt(-6.3f, -2.65f)} ${pt(-4.5f, -1.50f)}z",
            K.BOLD,
        ),
    ))

    /**
     * 4. Lápis: corpo sextavado com duas arestas longitudinais internas,
     * virola dupla + borracha arredondada no topo e cone apontado com grafite.
     */
    val Pencil = build("lapis", listOf(
        // Contorno externo completo (borracha arredondada + corpo + cone)
        P(
            "M${pt(-5.5f, 2.62f)}L${pt(9.6f, 2.62f)}" +
                "Q${pt(11.1f, 2.62f)} ${pt(11.1f, 1.15f)}" +
                "L${pt(11.1f, -1.15f)}" +
                "Q${pt(11.1f, -2.62f)} ${pt(9.6f, -2.62f)}" +
                "L${pt(-5.5f, -2.62f)}" +
                "L${pt(-11.4f, 0f)}z",
            K.BOLD,
        ),
        // Duplo anel da virola metálica superior
        P(seg(8.0f, 2.62f, 8.0f, -2.62f), K.LINE),
        P(seg(5.8f, 2.62f, 5.8f, -2.62f), K.LINE),
        // Duas facetas longitudinais internas do corpo sextavado
        P(seg(-5.5f, 0.90f, 5.8f, 0.90f), K.FINE),
        P(seg(-5.5f, -0.90f, 5.8f, -0.90f), K.FINE),
        // Linha da madeira apontada e linha da ponta de grafite
        P(seg(-5.5f, 2.62f, -5.5f, -2.62f), K.LINE),
        P(seg(-9.1f, 1.02f, -9.1f, -1.02f), K.LINE),
    ))

    /**
     * 5. Caneta Técnica (Fineliner): cilindro técnico reto, tampa escalonada,
     * haste longitudinal interna, duplo anel de pega e ponta agulha metálica.
     */
    val Fineliner = build("caneta_tecnica", listOf(
        // Botão/topo escalonado da caneta técnica
        P(
            "M${pt(9.0f, 1.58f)}L${pt(10.5f, 1.58f)}" +
                "Q${pt(11.3f, 1.58f)} ${pt(11.3f, 0.75f)}" +
                "L${pt(11.3f, -0.75f)}" +
                "Q${pt(11.3f, -1.58f)} ${pt(10.5f, -1.58f)}" +
                "L${pt(9.0f, -1.58f)}",
            K.LINE,
        ),
        // Corpo cilíndrico reto + cone escalonado
        P(
            poly(
                closed = true,
                -4.8f, 2.02f,
                9.0f, 2.02f,
                9.0f, -2.02f,
                -4.8f, -2.02f,
                -8.0f, -1.02f,
                -8.0f, 1.02f,
            ),
            K.BOLD,
        ),
        // Haste interna longitudinal da tampa (fiel à referência)
        P(seg(8.8f, -0.58f, 1.8f, -0.58f), K.FINE),
        // Anéis duplos de pega próximos à ponta
        P(seg(-3.2f, 2.02f, -3.2f, -2.02f), K.FINE),
        P(seg(-4.8f, 2.02f, -4.8f, -2.02f), K.FINE),
        // Tubo metálico escalonado + agulha fina
        P(
            poly(
                closed = true,
                -8.0f, 0.82f,
                -9.6f, 0.65f,
                -9.6f, -0.65f,
                -8.0f, -0.82f,
            ),
            K.LINE,
        ),
        P(seg(-9.6f, 0f, -11.6f, 0f), K.BOLD),
    ))

    /**
     * 6. Marcador de Texto: corpo largo chanfrado, colar demarcado, pescoço
     * curvo acinturado e ponta oblíqua chanfrada (chisel tip).
     */
    val Highlighter = build("marcador_texto", listOf(
        // Corpo largo do marcador
        P(
            "M${pt(-3.3f, 3.35f)}L${pt(9.3f, 2.75f)}" +
                "Q${pt(11.0f, 2.70f)} ${pt(11.0f, 1.10f)}" +
                "L${pt(11.0f, -1.10f)}" +
                "Q${pt(11.0f, -2.70f)} ${pt(9.3f, -2.75f)}" +
                "L${pt(-3.3f, -3.35f)}z",
            K.BOLD,
        ),
        // Pescoço acinturado até o bocal
        P(
            "M${pt(-3.3f, 3.15f)}" +
                "Q${pt(-5.6f, 2.15f)} ${pt(-7.3f, 1.68f)}" +
                "L${pt(-7.3f, -1.68f)}" +
                "Q${pt(-5.6f, -2.15f)} ${pt(-3.3f, -3.15f)}",
            K.BOLD,
        ),
        // Ponta chanfrada oblíqua característica do marca-texto
        P(
            poly(
                closed = true,
                -7.3f, 1.48f,
                -11.3f, 1.18f,
                -10.0f, -1.55f,
                -7.3f, -1.48f,
            ),
            K.TINT,
        ),
    ))

    /** Ícone de escrita da barra principal (acompanha o estilo limpo 45°). */
    val WriteTool = Fountain

    // ------------------------------------------------------------------ Demais Ferramentas da Barra

    /** Borracha chanfrada em duas partes com linha de apoio na base. */
    val Eraser = build("borracha", listOf(
        P("M14.6 4.2l5.2 5.2a2 2 0 0 1 0 2.8l-7.2 7.2a2 2 0 0 1-2.8 0l-5-5a2 2 0 0 1 0-2.8l7-7.4a2 2 0 0 1 2.8 0z", K.LINE),
        P("M8.8 10l5.2 5.2", K.LINE),
        P("M14.6 4.2l5.2 5.2-4.2 4.2-5.2-5.2z", K.TINT),
        P("M11 19.6h8.5", K.FINE),
    ))

    val EraserPrecision = build("borracha_precisao", listOf(
        P(circle(12f, 12f, 6.5f), K.LINE),
        P(circle(12f, 12f, 1.5f), K.SOLID),
        P("M12 3.5v2.5M12 18v2.5M3.5 12H6M18 12h2.5", K.FINE),
    ))

    /** Formas Geométricas: grade 2×2 limpa (triângulo, seta curva, círculo, quadrado). */
    val Shapes = build("formas", listOf(
        P("M7.2 4.2L10.8 10.4H3.6z", K.LINE),
        P("M14.2 9.8c0-3 2-4.6 5.4-4.6M17.4 3.4l2.4 1.8-2.4 1.8", K.LINE),
        P(circle(7.2f, 16.8f, 3.3f), K.LINE),
        P(rrect(13.8f, 13.5f, 6.6f, 6.6f, 1.3f), K.TINT),
    ))

    /** Laço / Seleção livre com cursor. */
    val Lasso = build("laco", listOf(
        P("M4.5 8.5V6.5A2 2 0 0 1 6.5 4.5H8.5", K.LINE),
        P("M11.2 4.5h2.2", K.LINE),
        P("M16.2 4.5h1.3a2 2 0 0 1 2 2v2", K.LINE),
        P("M4.5 11.2v2.2", K.LINE),
        P("M4.5 16.2v1.3a2 2 0 0 0 2 2h2.5", K.LINE),
        P("M19.5 11.2v1.5", K.LINE),
        P("M12.5 12.5l7.2 2.7-3.2 1.3-1.3 3.2z", K.TINT),
    ))

    val LassoRect = build("laco_ret", listOf(
        P(rrect(3.8f, 3.8f, 3.2f, 3.2f, 0.7f), K.LINE),
        P(rrect(17f, 3.8f, 3.2f, 3.2f, 0.7f), K.LINE),
        P(rrect(3.8f, 17f, 3.2f, 3.2f, 0.7f), K.LINE),
        P(rrect(17f, 17f, 3.2f, 3.2f, 0.7f), K.LINE),
        P("M9.5 5.4h5M9.5 18.6h5M5.4 9.5v5M18.6 9.5v5", K.FINE),
    ))

    val Image = build("imagem", listOf(
        P(rrect(3.8f, 4.5f, 16.4f, 15f, 2.6f), K.LINE),
        P(circle(8.6f, 9.2f, 1.5f), K.TINT),
        P("M4.2 17.5l4.8-4.6 3.5 3.2 2.8-2.6 4.5 4", K.LINE),
    ))

    val Laser = build("laser", listOf(
        P("M10.8 11.2l2 2-6.2 6.2a1.4 1.4 0 0 1-2-2z", K.TINT),
        P("M16.8 4.2v2.2M16.8 9.2v2.2M13.3 7.7h2.2M18.1 7.7h2.2", K.FINE),
        P("M14.5 5.4l1.2 1.2M17.9 8.8l1.2 1.2M19.1 5.4l-1.2 1.2M15.7 8.8l-1.2 1.2", K.FINE),
    ))

    val Hand = build("dedo", listOf(
        P("M13.2 4.6a1.5 1.5 0 0 1 2.6 1l-1.6 5.2 3.6.9a1.8 1.8 0 0 1 1.3 2.3l-1.2 4a4.2 4.2 0 0 1-4 3H10a4.2 4.2 0 0 1-3.6-2.1L4.5 15.6a1.4 1.4 0 0 1 2.2-1.6L8.5 15l2.7-9.4a1.5 1.5 0 0 1 2-1z", K.LINE),
    ))

    // ------------------------------------------------------------------ Padrões de Linha (Contínuo / Tracejado / Pontilhado)

    val DashSolid = build("linha_continua", listOf(
        P("M3.5 12h17", K.BOLD),
    ))

    val DashDashed = build("linha_tracejada", listOf(
        P("M3.2 12h4.2M9.9 12h4.2M16.6 12h4.2", K.BOLD),
    ))

    val DashDotted = build("linha_pontilhada", listOf(
        P(circle(4.5f, 12f, 1.15f), K.SOLID),
        P(circle(9.5f, 12f, 1.15f), K.SOLID),
        P(circle(14.5f, 12f, 1.15f), K.SOLID),
        P(circle(19.5f, 12f, 1.15f), K.SOLID),
    ))

    fun dashIcon(dash: Int): ImageVector = when (dash) {
        1 -> DashDashed
        2 -> DashDotted
        else -> DashSolid
    }

    fun dashLabel(dash: Int): String = when (dash) {
        1 -> "Tracejado"
        2 -> "Pontilhado"
        else -> "Contínuo"
    }

    // ------------------------------------------------------------------ Navegação e Ações de Barra

    val Library = build("biblioteca", listOf(
        P(rrect(3.2f, 4.8f, 17.6f, 14.4f, 2.4f), K.LINE),
        P("M8.8 4.8v14.4", K.LINE),
        P("M5.4 8.2h1.6M5.4 11.2h1.6M5.4 14.2h1.6", K.FINE),
    ))

    val Pages = Library

    val Undo = build("desfazer", listOf(
        P("M8.2 6.8L4.2 10.8l4 4", K.LINE),
        P("M4.5 10.8h10.2a4.6 4.6 0 1 1 0 9.2H11", K.LINE),
    ))

    val Redo = build("refazer", listOf(
        P("M15.8 6.8l4 4-4 4", K.LINE),
        P("M19.5 10.8H9.3a4.6 4.6 0 1 0 0 9.2H13", K.LINE),
    ))

    val AddPage = build("nova_pagina", listOf(
        P("M6 3.8h8.2l3.8 3.8v12.6a1.6 1.6 0 0 1-1.6 1.6H6a1.6 1.6 0 0 1-1.6-1.6V5.4A1.6 1.6 0 0 1 6 3.8z", K.LINE),
        P("M14 3.8v4h4", K.FINE),
        P("M11.2 11.2v5M8.7 13.7h5", K.LINE),
    ))

    val Export = build("exportar", listOf(
        P("M12 14.8V4.2M8.2 8L12 4.2 15.8 8", K.LINE),
        P("M5 13.5v5a1.8 1.8 0 0 0 1.8 1.8h10.4a1.8 1.8 0 0 0 1.8-1.8v-5", K.LINE),
    ))

    val More = build("mais_opcoes", listOf(
        P(circle(12f, 12f, 8.6f), K.LINE),
        P(circle(8.2f, 12f, 1.05f), K.SOLID),
        P(circle(12f, 12f, 1.05f), K.SOLID),
        P(circle(15.8f, 12f, 1.05f), K.SOLID),
    ))

    val ScreenView = build("tela", listOf(
        P("M5.5 4h9.5l3.5 3.5V12", K.LINE),
        P("M5.5 4A1.5 1.5 0 0 0 4 5.5v13A1.5 1.5 0 0 0 5.5 20h5", K.LINE),
        P("M7.5 8.5h6M7.5 12h4", K.FINE),
        P("M12.5 17.2c1.4-2.2 3-3.2 4.8-3.2s3.4 1 4.7 3.2c-1.3 2.2-2.9 3.2-4.7 3.2s-3.4-1-4.8-3.2z", K.LINE),
        P(circle(17.3f, 17.2f, 1.1f), K.SOLID),
    ))

    val Fullscreen = build("tela_cheia", listOf(
        P("M4.5 9V4.5H9M19.5 9V4.5H15M4.5 15v4.5H9M19.5 15v4.5H15", K.LINE),
    ))

    val ExitFullscreen = build("sair_tela_cheia", listOf(
        P("M9 4.5V9H4.5M15 4.5V9h4.5M9 19.5V15H4.5M15 19.5V15h4.5", K.LINE),
    ))

    val Plus = build("mais", listOf(P("M12 5.5v13M5.5 12h13", K.LINE)))
    val Chevron = build("seta", listOf(P("M7.5 9.8L12 14.3l4.5-4.5", K.LINE)))
    val Back = build("voltar", listOf(P("M14.8 5.5L8.3 12l6.5 6.5", K.LINE)))
    val Settings = build("ajustes", listOf(
        P("M4 7.5h9M17 7.5h3M4 16.5h4M12 16.5h8", K.LINE),
        P(circle(15f, 7.5f, 2.1f), K.TINT),
        P(circle(10f, 16.5f, 2.1f), K.TINT),
    ))

    // ------------------------------------------------------------------ Ações do Laço / Seleção

    val Duplicate = build("duplicar", listOf(
        P(rrect(8.5f, 8.5f, 11.5f, 11.5f, 2f), K.TINT),
        P("M5.5 15.5H5a1.8 1.8 0 0 1-1.8-1.8V5A1.8 1.8 0 0 1 5 3.2h8.7A1.8 1.8 0 0 1 15.5 5v.5", K.LINE),
    ))

    val Copy = build("copiar", listOf(
        P(rrect(8.5f, 7.5f, 11f, 13f, 2f), K.LINE),
        P("M6 16.5H5.2A1.7 1.7 0 0 1 3.5 14.8V5.2A1.7 1.7 0 0 1 5.2 3.5h8.6", K.LINE),
    ))

    val Paste = build("colar", listOf(
        P(rrect(5f, 5.5f, 14f, 15f, 2f), K.LINE),
        P(rrect(8.5f, 3.5f, 7f, 3.5f, 1.2f), K.TINT),
        P("M8.5 11.5h7M8.5 15.2h5", K.FINE),
    ))

    val LayerUp = build("camada_acima", listOf(
        P("M12 4.5l7.5 4.2L12 12.9 4.5 8.7z", K.TINT),
        P("M4.5 13.2L12 17.4l7.5-4.2", K.LINE),
        P("M12 3v4M9.8 5.2L12 3l2.2 2.2", K.FINE),
    ))

    val LayerDown = build("camada_abaixo", listOf(
        P("M12 6.5l7.5 4.2L12 14.9 4.5 10.7z", K.LINE),
        P("M4.5 15.2L12 19.4l7.5-4.2", K.TINT),
        P("M12 17v4M9.8 18.8L12 21l2.2-2.2", K.FINE),
    ))

    val FlipH = build("espelhar", listOf(
        P("M12 4v16", K.FINE),
        P("M4.5 17.5L9.5 7v10.5z", K.LINE),
        P("M19.5 17.5L14.5 7v10.5z", K.TINT),
    ))

    val Rotate90 = build("girar90", listOf(
        P("M17.5 8.5A6.5 6.5 0 1 0 18.5 13", K.LINE),
        P("M17.8 4.8v4h-4", K.LINE),
    ))

    val Trash = build("excluir", listOf(
        P("M4.5 6.8h15M9.2 6.8V4.6h5.6v2.2", K.LINE),
        P("M6.8 6.8l.9 12.4a1.6 1.6 0 0 0 1.6 1.5h5.4a1.6 1.6 0 0 0 1.6-1.5l.9-12.4", K.LINE),
        P("M10.2 10.8v5.5M13.8 10.8v5.5", K.FINE),
    ))

    val AutoShape = build("auto_forma", listOf(
        P("M4.5 18.5L10.2 6.5l5.8 12z", K.LINE),
        P("M18.5 4.5v4M16.5 6.5h4", K.FINE),
    ))

    val Timer = build("cronometro", listOf(
        P(circle(12f, 13.2f, 7.2f), K.LINE),
        P("M9.5 3.5h5M12 3.5V6", K.LINE),
        P("M12 13.2L15.2 10", K.LINE),
        P("M18 6.8l1.5-1.5", K.FINE),
    ))

    val Play = build("iniciar", listOf(
        P("M7.5 5.2l11 6.8-11 6.8z", K.SOLID),
    ))

    val Pause = build("pausar", listOf(
        P(rrect(6.5f, 5f, 3.6f, 14f, 1.2f), K.SOLID),
        P(rrect(13.9f, 5f, 3.6f, 14f, 1.2f), K.SOLID),
    ))

    fun pen(type: PenType): ImageVector = when (type) {
        PenType.FOUNTAIN -> Fountain
        PenType.BALLPOINT -> Ballpoint
        PenType.BRUSH -> Brush
        PenType.PENCIL -> Pencil
        PenType.FINELINER -> Fineliner
        PenType.HIGHLIGHTER -> Highlighter
    }

    fun penLabel(type: PenType) = when (type) {
        PenType.FOUNTAIN -> "Caneta Tinteiro"
        PenType.BALLPOINT -> "Caneta Esferográfica"
        PenType.BRUSH -> "Caneta Pincel"
        PenType.PENCIL -> "Lápis"
        PenType.FINELINER -> "Caneta Técnica"
        PenType.HIGHLIGHTER -> "Marcador de Texto"
    }

    fun penShortLabel(type: PenType) = when (type) {
        PenType.FOUNTAIN -> "Tinteiro"
        PenType.BALLPOINT -> "Esferográfica"
        PenType.BRUSH -> "Pincel"
        PenType.PENCIL -> "Lápis"
        PenType.FINELINER -> "Técnica"
        PenType.HIGHLIGHTER -> "Marcador"
    }
}
