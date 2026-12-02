package app.traco.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.traco.core.doc.PaperType
import app.traco.core.ink.CurveSampler
import app.traco.core.ink.EraserMode
import app.traco.core.ink.PenType
import app.traco.core.ink.SampleBuffer
import app.traco.core.ink.ShapeFactory
import app.traco.core.ink.ShapeKind
import app.traco.core.ink.StrokeStyle
import app.traco.core.ink.StrokeWidth
import app.traco.diag.InputStats
import app.traco.render.PaperPainter
import app.traco.settings.AppSettings
import app.traco.settings.LaserMode
import app.traco.ui.components.TracoIcons
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ------------------------------------------------------------------ Identidade Visual Própria do Traço (#1C1D20 Grafite × #5B7CFF Índigo)

val TracoTopBarDark = Color(0xFF17191F)
val TracoTopBarLight = Color(0xFF1D2028)
val TracoBrandIndigo = Color(0xFF5B7CFF)
val TracoTopHairline = Color(0xFF2B2F3C)

class SubBarColors(
    val bg: Color,
    val groupBg: Color,
    val cardBg: Color,
    val cardAltBg: Color,
    val fg: Color,
    val fgDim: Color,
    val divider: Color,
    val activeNibBg: Color,
    val activeNibFg: Color,
    val activeSlotBg: Color,
    val accent: Color,
)

val DarkSubColors = SubBarColors(
    bg = Color(0xFF121419),
    groupBg = Color(0xFF1D2028),
    cardBg = Color(0xFF1C1F27),
    cardAltBg = Color(0xFF252934),
    fg = Color(0xFFF2F4F8),
    fgDim = Color(0xFF949BA9),
    divider = Color(0xFF2D313E),
    activeNibBg = Color(0xFF5B7CFF),
    activeNibFg = Color(0xFFFFFFFF),
    activeSlotBg = Color(0xFF2E3446),
    accent = Color(0xFF5B7CFF),
)

val LightSubColors = SubBarColors(
    bg = Color(0xFFF2F4F8),
    groupBg = Color(0xFFE4E7F0),
    cardBg = Color(0xFFFFFFFF),
    cardAltBg = Color(0xFFF3F5FA),
    fg = Color(0xFF181A22),
    fgDim = Color(0xFF646C7C),
    divider = Color(0xFFD5DAE6),
    activeNibBg = Color(0xFF4A6CF7),
    activeNibFg = Color(0xFFFFFFFF),
    activeSlotBg = Color(0xFFD6DDF2),
    accent = Color(0xFF4A6CF7),
)

fun subColors(dark: Boolean) = if (dark) DarkSubColors else LightSubColors

enum class BarTool(val id: String, val label: String) {
    PEN("pen", "Caneta"),
    ERASER("eraser", "Borracha"),
    HIGHLIGHTER("highlighter", "Marca-texto"),
    SHAPES("shapes", "Formas"),
    LASSO("lasso", "Laço"),
    IMAGE("image", "Imagem"),
    LASER("laser", "Laser");

    companion object {
        fun fromId(id: String) = entries.firstOrNull { it.id == id }
        fun ordered(ids: List<String>): List<BarTool> {
            val list = ids.mapNotNull { fromId(it) }.distinct().toMutableList()
            if (PEN !in list) list.add(0, PEN)
            return list
        }
    }
}

val WritingPens = listOf(PenType.FOUNTAIN, PenType.BALLPOINT, PenType.BRUSH, PenType.PENCIL, PenType.FINELINER)
val QuickBarShapes = listOf(
    ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.RECT, ShapeKind.CIRCLE,
    ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.AXES, ShapeKind.CUBE,
)

fun sizePresets(pen: PenType): List<Float> = when (pen) {
    PenType.FOUNTAIN -> listOf(4.5f, 8.5f, 14f)
    PenType.BALLPOINT -> listOf(3.2f, 5.8f, 10f)
    PenType.BRUSH -> listOf(8f, 17f, 30f)
    PenType.PENCIL -> listOf(3.2f, 5.5f, 9f)
    PenType.FINELINER -> listOf(2.2f, 4f, 7f)
    PenType.HIGHLIGHTER -> listOf(32f, 56f, 92f)
}

val LaserWidthPresets = listOf(5f, 11f, 20f, 32f)
val HighlighterColors = listOf(0xFFFFD60A, 0xFF7CE38B, 0xFF64B5F6, 0xFFFF8FB1, 0xFFFFAA5A, 0xFFC59BFF).map { it.toInt() }
val LaserColors = listOf(0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF5B7CFF, 0xFFAF52DE).map { it.toInt() }

// ------------------------------------------------------------------ 1ª Barra Superior Fixa (Assinatura Visual Traço)

@Composable
fun TracoTopBar(
    dark: Boolean,
    title: String,
    pageIndex: Int,
    pageCount: Int,
    tools: List<BarTool>,
    active: BarTool,
    penType: PenType,
    fingerDraw: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onLibrary: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPageClick: () -> Unit,
    onTool: (BarTool) -> Unit,
    onToggleFingerDraw: () -> Unit,
    onAddPage: () -> Unit,
    onExportPdf: () -> Unit,
    onFocusMode: () -> Unit,
    onMore: () -> Unit,
) {
    val bg = if (dark) TracoTopBarDark else TracoTopBarLight
    Column(Modifier.fillMaxWidth().background(bg)) {
        Row(
            Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Esquerda: Biblioteca + Título + Cápsula sutil de Desfazer/Refazer integrada no topo
            Row(verticalAlignment = Alignment.CenterVertically) {
                TopBarButton(TracoIcons.Library, "Biblioteca", onClick = onLibrary)
                Spacer(Modifier.width(4.dp))
                Text(
                    title.take(18),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Spacer(Modifier.width(4.dp))
                Row(
                    Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.07f))
                        .padding(horizontal = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TopBarButton(TracoIcons.Undo, "Desfazer", enabled = canUndo, size = 28.dp, onClick = onUndo)
                    TopBarButton(TracoIcons.Redo, "Refazer", enabled = canRedo, size = 28.dp, onClick = onRedo)
                }
            }

            // Centro: Ferramentas principais com cápsula Índigo Traço (#5B7CFF) na ativa
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    for (t in tools) {
                        val icon = when (t) {
                            BarTool.PEN -> TracoIcons.pen(penType)
                            BarTool.ERASER -> TracoIcons.Eraser
                            BarTool.HIGHLIGHTER -> TracoIcons.Highlighter
                            BarTool.SHAPES -> TracoIcons.Shapes
                            BarTool.LASSO -> TracoIcons.Lasso
                            BarTool.IMAGE -> TracoIcons.Image
                            BarTool.LASER -> TracoIcons.Laser
                        }
                        TopToolPill(icon = icon, label = t.label, selected = active == t) { onTool(t) }
                    }
                    Box(Modifier.padding(horizontal = 3.dp).width(1.dp).height(18.dp).background(Color.White.copy(alpha = 0.16f)))
                    TopToolPill(
                        icon = TracoIcons.Hand,
                        label = if (fingerDraw) "Escrever com o dedo" else "1 dedo rola",
                        selected = fingerDraw,
                    ) { onToggleFingerDraw() }
                }
            }

            // Direita: Seletor rápido de Página/Papel + Nova Página + Exportar + Tela Limpa + Mais
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    Modifier
                        .height(29.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.09f))
                        .clickable(onClick = onPageClick)
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(TracoIcons.ScreenView, null, Modifier.size(15.dp), tint = Color.White.copy(alpha = 0.85f))
                    Text(
                        "${pageIndex + 1}/$pageCount",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                TopBarButton(TracoIcons.AddPage, "Adicionar página", onClick = onAddPage)
                TopBarButton(TracoIcons.Export, "Exportar PDF", onClick = onExportPdf)
                TopBarButton(TracoIcons.Fullscreen, "Tela limpa", onClick = onFocusMode)
                TopBarButton(TracoIcons.More, "Mais opções", onClick = onMore)
            }
        }
        // Divisória grafite discreta (sem a faixa ciano do Goodnotes)
        Box(Modifier.fillMaxWidth().height(1.dp).background(TracoTopHairline))
    }
}

@Composable
private fun TopToolPill(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp, 32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) TracoBrandIndigo else Color.Transparent)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            modifier = Modifier.size(20.dp),
            tint = if (selected) Color.White else Color.White.copy(alpha = 0.82f),
        )
    }
}

@Composable
private fun TopBarButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    size: Dp = 33.dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            Modifier.size(18.5.dp),
            tint = if (enabled) Color.White.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.28f),
        )
    }
}

// ------------------------------------------------------------------ 2ª Barra Contextual Fixa Abaixo (Enxuta, Sem Poluição Visual)

@Composable
fun TracoDockedSubBar(
    dark: Boolean,
    barTool: BarTool,
    penType: PenType,
    shapeKind: ShapeKind,
    settings: AppSettings,
    hasClipboard: Boolean,
    onOpenPenCalibration: () -> Unit,
    onOpenDashPicker: () -> Unit,
    onOpenColorWheel: () -> Unit,
    onPickQuickShape: (ShapeKind) -> Unit,
    onOpenShapeCatalog: () -> Unit,
    onPickImage: () -> Unit,
    onPasteClipboard: () -> Unit,
    onClearPage: () -> Unit,
) {
    val sc = subColors(dark)
    Column(Modifier.fillMaxWidth().background(sc.bg)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(42.dp)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(sc.groupBg)
                    .border(1.dp, sc.divider.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 9.dp)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (barTool) {
                    BarTool.PEN -> PenDockedContent(sc, penType, settings, onOpenPenCalibration, onOpenDashPicker, onOpenColorWheel)
                    BarTool.HIGHLIGHTER -> HighlighterDockedContent(sc, settings, onOpenColorWheel)
                    BarTool.ERASER -> EraserDockedContent(sc, settings, onClearPage)
                    BarTool.SHAPES -> ShapesDockedContent(sc, shapeKind, settings, onPickQuickShape, onOpenShapeCatalog, onOpenDashPicker, onOpenColorWheel)
                    BarTool.LASSO -> LassoDockedContent(sc, settings, hasClipboard, onPasteClipboard)
                    BarTool.IMAGE -> ImageDockedContent(sc, hasClipboard, onPickImage, onPasteClipboard)
                    BarTool.LASER -> LaserDockedContent(sc, settings)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))
    }
}

@Composable
private fun SubDivider(sc: SubBarColors) {
    Box(Modifier.padding(horizontal = 5.dp).width(1.dp).height(18.dp).background(sc.divider))
}

@Composable
private fun SubIconBtn(
    icon: ImageVector,
    label: String,
    sc: SubBarColors,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(30.dp, 28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) sc.activeNibBg else Color.Transparent)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            Modifier.size(18.dp),
            tint = when {
                !enabled -> sc.fgDim.copy(alpha = 0.35f)
                selected -> sc.activeNibFg
                else -> sc.fg
            },
        )
    }
}

/**
 * Botão único de estilo do traço (Contínuo / Tracejado / Pontilhado):
 * mostra apenas o padrão atual e abre o mini-seletor ao clicar.
 */
@Composable
private fun DashTriggerBtn(sc: SubBarColors, currentDash: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (currentDash != 0) sc.activeSlotBg else Color.Transparent)
            .clickable(onClickLabel = "Estilo do traço", onClick = onClick)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            TracoIcons.dashIcon(currentDash),
            contentDescription = TracoIcons.dashLabel(currentDash),
            modifier = Modifier.size(18.dp, 14.dp),
            tint = if (currentDash != 0) sc.accent else sc.fg,
        )
        Icon(TracoIcons.Chevron, null, Modifier.size(10.dp), tint = sc.fgDim)
    }
}

@Composable
private fun PenDockedContent(
    sc: SubBarColors,
    penType: PenType,
    settings: AppSettings,
    onOpenCalibration: () -> Unit,
    onOpenDashPicker: () -> Unit,
    onOpenWheel: () -> Unit,
) {
    // 1) APENAS a caneta ativa em amostra (clicar abre as outras opções de caneta + calibração!)
    Row(
        Modifier
            .height(27.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(sc.activeNibBg)
            .clickable(onClickLabel = "Trocar ou calibrar caneta", onClick = onOpenCalibration)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(TracoIcons.pen(penType), null, Modifier.size(17.dp), tint = sc.activeNibFg)
        Text(
            TracoIcons.penShortLabel(penType),
            color = sc.activeNibFg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Icon(TracoIcons.Chevron, null, Modifier.size(11.dp), tint = sc.activeNibFg.copy(alpha = 0.85f))
    }

    SubDivider(sc)

    // 2) 3 slots limpos de espessura
    val color = settings.penColors[penType.id]
    ThicknessSlots(sc, penType, settings.penWidths[penType.id]) { settings.setPenWidth(penType, it) }

    SubDivider(sc)

    // 3) Botão enxuto para escolher Contínuo / Tracejado / Pontilhado ao clicar
    DashTriggerBtn(sc = sc, currentDash = settings.penDashes[penType.id], onClick = onOpenDashPicker)

    SubDivider(sc)

    // 4) Cores favoritas + roda cromática
    settings.favoriteColors.take(6).forEachIndexed { i, c ->
        CleanColorDot(
            color = c,
            selected = (c and 0xFFFFFF) == (color and 0xFFFFFF),
            sc = sc,
            onLongClick = { settings.setFavorite(i, color or (0xFF shl 24)) },
        ) {
            if ((c and 0xFFFFFF) == (color and 0xFFFFFF)) onOpenWheel()
            else settings.setPenColor(penType, (color and 0xFF000000.toInt()) or (c and 0xFFFFFF))
        }
    }
    SpectrumDot(onOpenWheel)
}

@Composable
private fun HighlighterDockedContent(
    sc: SubBarColors,
    settings: AppSettings,
    onOpenWheel: () -> Unit,
) {
    val pen = PenType.HIGHLIGHTER
    val color = settings.penColors[pen.id]
    Row(
        Modifier.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(TracoIcons.Highlighter, null, Modifier.size(17.dp), tint = sc.accent)
        Text("Marcador", color = sc.fg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
    SubDivider(sc)
    ThicknessSlots(sc, pen, settings.penWidths[pen.id]) { settings.setPenWidth(pen, it) }
    SubDivider(sc)
    HighlighterColors.forEach { c ->
        CleanColorDot(
            color = c,
            selected = (c and 0xFFFFFF) == (color and 0xFFFFFF),
            sc = sc,
        ) { settings.setPenColor(pen, (color and 0xFF000000.toInt()) or (c and 0xFFFFFF)) }
    }
    SpectrumDot(onOpenWheel)
}

@Composable
private fun EraserDockedContent(
    sc: SubBarColors,
    settings: AppSettings,
    onClearPage: () -> Unit,
) {
    SubTextOption("Traço inteiro", selected = settings.eraserMode == EraserMode.STROKE, sc = sc) {
        settings.eraserMode = EraserMode.STROKE
    }
    SubTextOption("Precisão", selected = settings.eraserMode == EraserMode.PRECISION, sc = sc) {
        settings.eraserMode = EraserMode.PRECISION
    }
    SubDivider(sc)
    val radii = listOf(18f, 42f, 88f)
    val sel = radii.indices.minByOrNull { abs(radii[it] - settings.eraserRadius) } ?: 1
    radii.forEachIndexed { i, r ->
        Box(
            Modifier
                .size(30.dp, 26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (i == sel) sc.activeSlotBg else Color.Transparent)
                .clickable { settings.eraserRadius = r },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size((7 + i * 4.5f).dp).border(1.5.dp, sc.fg, CircleShape))
        }
    }
    SubDivider(sc)
    SubTextOption("Limpar folha", selected = false, sc = sc, onClick = onClearPage)
}

@Composable
private fun ShapesDockedContent(
    sc: SubBarColors,
    current: ShapeKind,
    settings: AppSettings,
    onPickQuick: (ShapeKind) -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenDashPicker: () -> Unit,
    onOpenWheel: () -> Unit,
) {
    val pen = PenType.FINELINER
    val color = settings.penColors[pen.id]
    for (k in QuickBarShapes) {
        val sel = k == current
        Box(
            Modifier
                .size(30.dp, 28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (sel) sc.activeNibBg else Color.Transparent)
                .clickable { onPickQuick(k) },
            contentAlignment = Alignment.Center,
        ) {
            ShapePreview(k, Modifier.size(17.dp), if (sel) sc.activeNibFg else sc.fg)
        }
    }
    SubTextOption("Catálogo ▾", selected = current !in QuickBarShapes, sc = sc, onClick = onOpenCatalog)
    SubDivider(sc)
    ThicknessSlots(sc, pen, settings.penWidths[pen.id]) { settings.setPenWidth(pen, it) }
    SubDivider(sc)
    DashTriggerBtn(sc = sc, currentDash = settings.penDashes[pen.id], onClick = onOpenDashPicker)
    SubDivider(sc)
    settings.favoriteColors.take(5).forEach { c ->
        CleanColorDot(
            color = c,
            selected = (c and 0xFFFFFF) == (color and 0xFFFFFF),
            sc = sc,
        ) { settings.setPenColor(pen, (color and 0xFF000000.toInt()) or (c and 0xFFFFFF)) }
    }
    SpectrumDot(onOpenWheel)
}

@Composable
private fun LassoDockedContent(
    sc: SubBarColors,
    settings: AppSettings,
    hasClipboard: Boolean,
    onPaste: () -> Unit,
) {
    SubIconBtn(
        icon = TracoIcons.Lasso,
        label = "Laço livre",
        sc = sc,
        selected = !settings.rectangularSelection,
    ) { settings.rectangularSelection = false }
    SubIconBtn(
        icon = TracoIcons.LassoRect,
        label = "Seleção retangular",
        sc = sc,
        selected = settings.rectangularSelection,
    ) { settings.rectangularSelection = true }
    SubTextOption(
        text = if (settings.rectangularSelection) "Retangular" else "Laço livre",
        selected = false,
        sc = sc,
    ) { settings.rectangularSelection = !settings.rectangularSelection }

    if (hasClipboard) {
        SubDivider(sc)
        Row(
            Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(sc.activeNibBg)
                .clickable(onClick = onPaste)
                .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(TracoIcons.Paste, null, Modifier.size(15.dp), tint = sc.activeNibFg)
            Text("Colar na página", color = sc.activeNibFg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun ImageDockedContent(
    sc: SubBarColors,
    hasClipboard: Boolean,
    onPickImage: () -> Unit,
    onPaste: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(sc.activeNibBg)
            .clickable(onClick = onPickImage)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(TracoIcons.Image, null, Modifier.size(16.dp), tint = sc.activeNibFg)
        Text("Escolher imagem", color = sc.activeNibFg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
    if (hasClipboard) {
        SubDivider(sc)
        SubTextOption("Colar", selected = false, sc = sc, onClick = onPaste)
    }
}

@Composable
private fun LaserDockedContent(sc: SubBarColors, settings: AppSettings) {
    SubTextOption("Marcador", selected = settings.laserMode == LaserMode.MARKER, sc = sc) {
        settings.laserMode = LaserMode.MARKER
    }
    SubTextOption("Laser", selected = settings.laserMode == LaserMode.GLOW, sc = sc) {
        settings.laserMode = LaserMode.GLOW
    }
    SubDivider(sc)
    val selW = LaserWidthPresets.indices.minByOrNull { abs(LaserWidthPresets[it] - settings.laserWidthDp) } ?: 1
    LaserWidthPresets.forEachIndexed { i, w ->
        Box(
            Modifier
                .size(32.dp, 26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (i == selW) sc.activeSlotBg else Color.Transparent)
                .clickable { settings.laserWidthDp = w },
            contentAlignment = Alignment.Center,
        ) {
            val h = 1.6f + i * 1.6f
            Canvas(Modifier.size(18.dp, 10.dp)) {
                drawLine(sc.fg, Offset(2f, size.height / 2), Offset(size.width - 2f, size.height / 2), strokeWidth = h.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
    SubDivider(sc)
    LaserColors.forEach { c ->
        CleanColorDot(color = c, selected = settings.laserColor == c, sc = sc) {
            settings.laserColor = c
        }
    }
}

@Composable
private fun SubTextOption(text: String, selected: Boolean, sc: SubBarColors, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) sc.activeSlotBg else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) sc.fg else sc.fgDim,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun ThicknessSlots(sc: SubBarColors, pen: PenType, currentWidth: Float, onPick: (Float) -> Unit) {
    val presets = sizePresets(pen)
    val sel = presets.indices.minByOrNull { abs(presets[it] - currentWidth) } ?: 1
    presets.forEachIndexed { i, w ->
        Box(
            Modifier
                .size(32.dp, 26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (i == sel) sc.activeSlotBg else Color.Transparent)
                .clickable { onPick(w) },
            contentAlignment = Alignment.Center,
        ) {
            val visualPx = 1.3f + i * 1.6f
            Canvas(Modifier.size(18.dp, 10.dp)) {
                val y = size.height / 2f
                drawLine(sc.fg, Offset(1f, y), Offset(size.width - 1f, y), strokeWidth = visualPx.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CleanColorDot(
    color: Int,
    selected: Boolean,
    sc: SubBarColors,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        val c = Color(color or (0xFF shl 24))
        val lum = c.red * 0.299f + c.green * 0.587f + c.blue * 0.114f
        if (selected) {
            Box(
                Modifier
                    .size(22.dp)
                    .border(1.7.dp, sc.accent, CircleShape)
                    .padding(2.5.dp)
                    .clip(CircleShape)
                    .background(c),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    TracoIcons.Chevron,
                    null,
                    Modifier.size(9.dp),
                    tint = if (lum > 0.55f) Color.Black.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.85f),
                )
            }
        } else {
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(c)
                    .then(
                        if ((lum < 0.18f && sc === DarkSubColors) || (lum > 0.88f && sc === LightSubColors)) {
                            Modifier.border(1.dp, sc.divider, CircleShape)
                        } else Modifier,
                    ),
            )
        }
    }
}

@Composable
private fun SpectrumDot(onClick: () -> Unit) {
    Box(Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(18.dp)) {
            val colors = listOf(0xFFEF4444, 0xFFF97316, 0xFFEAB308, 0xFF22C55E, 0xFF06B6D4, 0xFF5B7CFF, 0xFF8B5CF6, 0xFFEC4899).map { Color(it) }
            val sweep = 360f / colors.size
            colors.forEachIndexed { i, c ->
                drawArc(c, -90f + i * sweep, sweep + 2f, useCenter = false, style = Stroke(3.8.dp.toPx()))
            }
        }
    }
}

// ------------------------------------------------------------------ Mini-Seletor Limpo de Estilo de Linha (Clica -> Escolhe -> Fecha!)

@Composable
fun DashStylePopover(
    dark: Boolean,
    currentDash: Int,
    onSelectDash: (Int) -> Unit,
) {
    CleanPopoverCard(dark = dark, width = 224.dp) { sc ->
        Text("Estilo do traço", color = sc.fg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        listOf(
            0 to "Contínuo",
            1 to "Tracejado",
            2 to "Pontilhado",
        ).forEach { (dash, label) ->
            val selected = currentDash == dash
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) sc.activeSlotBg else sc.cardAltBg)
                    .then(if (selected) Modifier.border(1.dp, sc.accent, RoundedCornerShape(10.dp)) else Modifier)
                    .clickable { onSelectDash(dash) }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Canvas(Modifier.width(46.dp).height(12.dp)) {
                    val y = size.height / 2f
                    val effect = when (dash) {
                        1 -> PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 6.dp.toPx()), 0f)
                        2 -> PathEffect.dashPathEffect(floatArrayOf(0.5.dp.toPx(), 6.5.dp.toPx()), 0f)
                        else -> null
                    }
                    drawLine(
                        color = if (selected) sc.accent else sc.fg,
                        start = Offset(2.dp.toPx(), y),
                        end = Offset(size.width - 2.dp.toPx(), y),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = effect,
                    )
                }
                Text(
                    label,
                    color = if (selected) sc.fg else sc.fgDim,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Menu Contextual Flutuante do Laço

@Composable
fun LassoContextCallout(
    dark: Boolean,
    isImage: Boolean,
    singleStroke: Boolean,
    favoriteColors: List<Int>,
    onDuplicate: () -> Unit,
    onCopy: () -> Unit,
    onLayerUp: () -> Unit,
    onLayerDown: () -> Unit,
    onRotate90: () -> Unit,
    onFlipH: () -> Unit,
    onSnapShape: () -> Unit,
    onRecolor: (Int) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sc = subColors(dark)
    var showColorRow by remember { mutableStateOf(false) }

    Column(
        modifier
            .shadow(14.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(sc.cardBg)
            .border(1.dp, sc.divider, RoundedCornerShape(12.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.height(38.dp).padding(horizontal = 6.dp).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CalloutAction(TracoIcons.Duplicate, "Duplicar", sc, onClick = onDuplicate)
            CalloutVLine(sc)
            CalloutAction(TracoIcons.Copy, "Copiar", sc, onClick = onCopy)
            CalloutVLine(sc)
            CalloutAction(TracoIcons.LayerUp, "Frente", sc, onClick = onLayerUp)
            CalloutAction(TracoIcons.LayerDown, "Trás", sc, onClick = onLayerDown)
            CalloutVLine(sc)
            CalloutAction(TracoIcons.Rotate90, "90°", sc, onClick = onRotate90)
            CalloutAction(TracoIcons.FlipH, "Espelhar", sc, onClick = onFlipH)
            if (!isImage) {
                CalloutVLine(sc)
                CalloutTextBtn("Cor", sc, active = showColorRow) { showColorRow = !showColorRow }
            }
            if (singleStroke) {
                CalloutAction(TracoIcons.AutoShape, "Forma", sc, onClick = onSnapShape)
            }
            CalloutVLine(sc)
            CalloutAction(TracoIcons.Trash, "Excluir", sc, tint = Color(0xFFEF4444), onClick = onDelete)
        }
        if (showColorRow && !isImage) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                favoriteColors.forEach { c ->
                    CleanColorDot(c, selected = false, sc = sc) { onRecolor(c) }
                }
            }
        }
    }
}

@Composable
private fun CalloutAction(
    icon: ImageVector,
    label: String,
    sc: SubBarColors,
    tint: Color = sc.fg,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, label, Modifier.size(15.dp), tint = tint)
        Text(label, color = tint, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CalloutTextBtn(label: String, sc: SubBarColors, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) sc.activeSlotBg else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Text(label, color = sc.fg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CalloutVLine(sc: SubBarColors) {
    Box(Modifier.width(1.dp).height(18.dp).background(sc.divider))
}

// ------------------------------------------------------------------ Seletor de Canetas & Calibração (Ícones Oficiais + Curva ao Vivo)

@Composable
fun PenCalibrationPopover(
    dark: Boolean,
    currentPen: PenType,
    settings: AppSettings,
    onSelectPen: (PenType) -> Unit,
) {
    val sc = subColors(dark)
    val sharp = settings.penSharpness[currentPen.id]
    val sens = settings.penSensitivity[currentPen.id]
    val flat = settings.penFlatness[currentPen.id]
    val stab = settings.penStabilization[currentPen.id]
    val width = settings.penWidths[currentPen.id]
    val curDash = settings.penDashes[currentPen.id]

    Column(
        Modifier
            .width(356.dp)
            .shadow(22.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(sc.cardBg)
            .border(1.dp, sc.divider, RoundedCornerShape(18.dp))
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            TracoIcons.penLabel(currentPen),
            color = sc.fg,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )

        LivePenCalibrationCurve(
            pen = currentPen,
            sharpness = sharp,
            gamma = settings.gammaForPen(currentPen),
            flatness = flat,
            dash = curDash,
            inkColor = sc.fg,
            modifier = Modifier.fillMaxWidth().height(58.dp),
        )

        // Troca limpa entre as 5 canetas (só aparece quando o usuário clica na caneta!)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (p in WritingPens) {
                val selected = p == currentPen
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) sc.activeNibBg.copy(alpha = 0.16f) else sc.cardAltBg)
                        .border(
                            width = if (selected) 1.4.dp else 1.dp,
                            color = if (selected) sc.accent else Color.Transparent,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable { onSelectPen(p) }
                        .padding(vertical = 8.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        TracoIcons.pen(p),
                        contentDescription = TracoIcons.penLabel(p),
                        modifier = Modifier.size(22.dp),
                        tint = if (selected) sc.accent else sc.fg,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        TracoIcons.penShortLabel(p),
                        color = if (selected) sc.fg else sc.fgDim,
                        fontSize = 9.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(sc.cardAltBg)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CalibrationSliderRow(
                label = "NITIDEZ DA PONTA",
                valueText = "${(sharp * 100).roundToInt()}%",
                value = sharp,
                range = 0f..1f,
                sc = sc,
            ) { settings.setPenSharpness(currentPen, it) }

            Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))

            CalibrationSliderRow(
                label = "SENSIBILIDADE À PRESSÃO",
                valueText = "${(sens * 100).roundToInt()}%",
                value = sens,
                range = 0f..1f,
                sc = sc,
            ) { settings.setPenSensitivity(currentPen, it) }

            Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))

            CalibrationSliderRow(
                label = "ACHATAMENTO DA PENA",
                valueText = if (flat < 0.05f) "Redonda" else "${(flat * 100).roundToInt()}%",
                value = flat,
                range = 0f..1f,
                sc = sc,
            ) { settings.setPenFlatness(currentPen, it) }

            Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))

            CalibrationSliderRow(
                label = "ESTABILIZAÇÃO DO TRAÇO",
                valueText = "${(stab * 100).roundToInt()}%",
                value = stab,
                range = 0f..1f,
                sc = sc,
            ) { settings.setPenStabilization(currentPen, it) }

            Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))

            CalibrationSliderRow(
                label = "ESPESSURA FINA",
                valueText = "${"%.1f".format(width / 10f)} mm",
                value = width,
                range = 1.5f..32f,
                sc = sc,
            ) { settings.setPenWidth(currentPen, it) }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Restaurar padrão",
                color = sc.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { settings.resetPenCalibration(currentPen) }.padding(4.dp),
            )
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0, 1, 2).forEach { d ->
                    SubTextOption(TracoIcons.dashLabel(d), selected = curDash == d, sc = sc) {
                        settings.setPenDash(currentPen, d)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalibrationSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    sc: SubBarColors,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = sc.fgDim, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp)
            Spacer(Modifier.weight(1f))
            Text(valueText, color = sc.fg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.height(26.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = sc.accent,
                inactiveTrackColor = sc.divider,
            ),
        )
    }
}

@Composable
private fun LivePenCalibrationCurve(
    pen: PenType,
    sharpness: Float,
    gamma: Float,
    flatness: Float,
    dash: Int,
    inkColor: Color,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val count = 28
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        val ps = FloatArray(count)
        for (i in 0 until count) {
            val t = i.toFloat() / (count - 1)
            xs[i] = w * (0.12f + 0.76f * t)
            ys[i] = h * 0.52f + sin(t * 2f * PI.toFloat()) * (h * 0.28f)
            val arch = sin(t * PI.toFloat())
            ps[i] = (0.15f + 0.78f * arch).coerceIn(0.05f, 1f)
        }
        if (dash != 0) {
            val path = Path().apply {
                moveTo(xs[0], ys[0])
                for (i in 1 until count) lineTo(xs[i], ys[i])
            }
            val effect = if (dash == 2) {
                PathEffect.dashPathEffect(floatArrayOf(1f, 12f), 0f)
            } else {
                PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
            }
            drawPath(path, inkColor, style = Stroke(width = 6f, cap = StrokeCap.Round, pathEffect = effect))
            return@Canvas
        }
        val style = StrokeStyle(
            pen = pen,
            color = 0xFF000000.toInt(),
            width = 11f,
            pressureGamma = gamma,
            tipSharpness = sharpness,
            tipFlatness = flatness,
        )
        val widths = FloatArray(count)
        StrokeWidth.compute(style, xs, ys, ps, count, widths)
        val buf = SampleBuffer()
        CurveSampler.sample(xs, ys, widths, count, 2.2f, buf)
        val n = buf.size
        if (n >= 2) {
            val path = Path()
            val lx = FloatArray(n); val ly = FloatArray(n)
            val rx = FloatArray(n); val ry = FloatArray(n)
            for (i in 0 until n) {
                val a = maxOf(0, i - 1); val b = minOf(n - 1, i + 1)
                val dx = buf.xs[b] - buf.xs[a]; val dy = buf.ys[b] - buf.ys[a]
                val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-3f)
                val nx = -dy / len; val ny = dx / len
                val r = (buf.ws[i] * 0.55f).coerceAtLeast(0.8f)
                lx[i] = buf.xs[i] + nx * r; ly[i] = buf.ys[i] + ny * r
                rx[i] = buf.xs[i] - nx * r; ry[i] = buf.ys[i] - ny * r
            }
            path.moveTo(rx[0], ry[0])
            for (i in 1 until n) path.lineTo(rx[i], ry[i])
            for (i in n - 1 downTo 0) path.lineTo(lx[i], ly[i])
            path.close()
            drawPath(path, inkColor)
        }
    }
}

// ------------------------------------------------------------------ Modo Foco / Tela Limpa

@Composable
fun CleanFocusTopPill(
    dark: Boolean,
    tools: List<BarTool>,
    active: BarTool,
    penType: PenType,
    settings: AppSettings,
    inkPen: PenType,
    canUndo: Boolean,
    canRedo: Boolean,
    onTool: (BarTool) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onExit: () -> Unit,
) {
    var minimized by remember { mutableStateOf(false) }
    val sc = subColors(dark)

    if (minimized) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, end = 12.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            Row(
                Modifier
                    .shadow(8.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(sc.cardBg.copy(alpha = 0.88f))
                    .border(1.dp, sc.divider, RoundedCornerShape(18.dp))
                    .clickable { minimized = false }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(TracoIcons.pen(penType), null, Modifier.size(16.dp), tint = sc.fg)
                Icon(TracoIcons.Chevron, null, Modifier.size(13.dp), tint = sc.fgDim)
            }
        }
        return
    }

    val color = settings.penColors[inkPen.id]
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 12.dp, end = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .shadow(12.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(sc.cardBg.copy(alpha = 0.96f))
                .border(1.dp, sc.divider, RoundedCornerShape(20.dp))
                .height(38.dp)
                .padding(horizontal = 8.dp)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            SubIconBtn(TracoIcons.Undo, "Desfazer", sc, enabled = canUndo, onClick = onUndo)
            SubIconBtn(TracoIcons.Redo, "Refazer", sc, enabled = canRedo, onClick = onRedo)
            SubDivider(sc)
            for (t in tools) {
                val icon = when (t) {
                    BarTool.PEN -> TracoIcons.pen(penType)
                    BarTool.ERASER -> TracoIcons.Eraser
                    BarTool.HIGHLIGHTER -> TracoIcons.Highlighter
                    BarTool.SHAPES -> TracoIcons.Shapes
                    BarTool.LASSO -> TracoIcons.Lasso
                    BarTool.IMAGE -> TracoIcons.Image
                    BarTool.LASER -> TracoIcons.Laser
                }
                SubIconBtn(icon, t.label, sc, selected = active == t) { onTool(t) }
            }
            SubDivider(sc)
            settings.favoriteColors.take(5).forEach { c ->
                CleanColorDot(c, selected = (c and 0xFFFFFF) == (color and 0xFFFFFF), sc = sc) {
                    settings.setPenColor(inkPen, (settings.penColors[inkPen.id] and 0xFF000000.toInt()) or (c and 0xFFFFFF))
                }
            }
            SubDivider(sc)
            SubTextOption("Ocultar", selected = false, sc = sc) { minimized = true }
            SubIconBtn(TracoIcons.ExitFullscreen, "Mostrar barras completas", sc, onClick = onExit)
        }
    }
}

// ------------------------------------------------------------------ Painéis Sóbrios (Cores, Formas, Tela, Mais)

@Composable
fun CleanPopoverCard(
    dark: Boolean,
    width: Dp = 320.dp,
    content: @Composable ColumnScope.(SubBarColors) -> Unit,
) {
    val sc = subColors(dark)
    Column(
        Modifier
            .width(width)
            .shadow(20.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(sc.cardBg)
            .border(1.dp, sc.divider, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content(sc) }
}

private class Swatch(val color: Color, val x: Float, val y: Float, val size: Float)

@Composable
fun ColorWheelPanel(dark: Boolean, current: Int, recent: List<Int>, onPick: (Int) -> Unit) {
    val items = remember {
        val list = ArrayList<Swatch>()
        fun ring(n: Int, r: Float, size: Float, s: Float, l: Float, startDeg: Float) {
            for (i in 0 until n) {
                val a = (i.toFloat() / n) * 2 * PI - PI / 2 + startDeg * PI / 180
                list.add(Swatch(Color.hsl(360f * i / n, s, l), (130 + r * cos(a)).toFloat(), (130 + r * sin(a)).toFloat(), size))
            }
        }
        ring(24, 112f, 17f, .78f, .52f, 0f)
        ring(18, 86f, 15f, .75f, .74f, 10f)
        ring(12, 61f, 14f, .68f, .32f, 15f)
        listOf(Color.Black, Color(0xFF5B6270), Color(0xFFC7C8CC), Color.White).forEachIndexed { i, c ->
            val a = i * PI / 2 + PI / 4
            list.add(Swatch(c, (130 + 36 * cos(a)).toFloat(), (130 + 36 * sin(a)).toFloat(), 13f))
        }
        list
    }
    fun argb(c: Color): Int {
        val r = (c.red * 255).roundToInt(); val g = (c.green * 255).roundToInt(); val b = (c.blue * 255).roundToInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    CleanPopoverCard(dark = dark, width = 292.dp) { sc ->
        Text("Cores", color = sc.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.size(260.dp).align(Alignment.CenterHorizontally)) {
            for (s in items) {
                Box(
                    Modifier
                        .offset((s.x - s.size / 2).dp, (s.y - s.size / 2).dp)
                        .size(s.size.dp)
                        .clip(CircleShape)
                        .background(s.color)
                        .border(0.5.dp, sc.divider, CircleShape)
                        .clickable { onPick(argb(s.color)) },
                )
            }
            Box(
                Modifier
                    .offset(110.dp, 110.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, sc.fg, CircleShape)
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(Color(current or (0xFF shl 24))),
            )
        }
        if (recent.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Recentes:", color = sc.fgDim, fontSize = 11.5.sp)
                recent.take(7).forEach { c -> CleanColorDot(c, selected = false, sc = sc) { onPick(c) } }
            }
        }
    }
}

@Composable
fun ShapePreview(kind: ShapeKind, modifier: Modifier, color: Color) {
    val polys = remember(kind) {
        val isDiag = kind == ShapeKind.LINE || kind == ShapeKind.ARROW || kind == ShapeKind.DOUBLE_ARROW || kind == ShapeKind.CURVED_ARROW
        val h = when (kind) {
            ShapeKind.RECT, ShapeKind.ROUNDED_RECT, ShapeKind.ELLIPSE, ShapeKind.PARALLELOGRAM,
            ShapeKind.TRAPEZOID, ShapeKind.EQUILIBRIUM, ShapeKind.BLOCK_ARROW, ShapeKind.SPRING,
            ShapeKind.RESISTOR, ShapeKind.INDUCTOR, ShapeKind.SINE_WAVE -> 66f
            else -> 100f
        }
        if (isDiag) ShapeFactory.build(kind, 10f, 90f, 90f, 10f)
        else ShapeFactory.build(kind, 8f, (100 - h) / 2 + 6f, 92f, (100 + h) / 2 - 6f)
    }
    Canvas(modifier) {
        val k = size.minDimension / 100f
        for (pl in polys) {
            val path = Path()
            for (i in 0 until pl.size / 2) {
                val x = pl[2 * i] * k; val y = pl[2 * i + 1] * k
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(maxOf(1.4f, 5.2f * k), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun ShapeGallery(dark: Boolean, current: ShapeKind?, onPick: (ShapeKind) -> Unit) {
    val groups = remember { listOf("Todas") + ShapeKind.entries.map { it.group }.distinct() }
    var selectedGroup by remember { mutableStateOf("Todas") }
    val filtered = remember(selectedGroup) {
        if (selectedGroup == "Todas") ShapeKind.entries else ShapeKind.entries.filter { it.group == selectedGroup }
    }

    CleanPopoverCard(dark = dark, width = 490.dp) { sc ->
        Text("Formas Geométricas", color = sc.fg, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (g in groups) {
                SubTextOption(g, selected = selectedGroup == g, sc = sc) { selectedGroup = g }
            }
        }
        Column(
            Modifier.height(320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            filtered.chunked(6).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { k ->
                        val sel = k == current
                        Column(
                            Modifier
                                .width(72.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) sc.activeSlotBg else sc.cardAltBg)
                                .then(if (sel) Modifier.border(1.dp, sc.accent, RoundedCornerShape(10.dp)) else Modifier)
                                .clickable { onPick(k) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ShapePreview(k, Modifier.size(30.dp), sc.fg)
                            Spacer(Modifier.height(4.dp))
                            Text(k.label, color = if (sel) sc.fg else sc.fgDim, fontSize = 9.5.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ScreenOptionsPanel(
    dark: Boolean,
    settings: AppSettings,
    paper: PaperType?,
    activeTone: Int,
    isPdfPage: Boolean,
    zoomPercent: Int,
    onTone: (Int) -> Unit,
    onPaper: (PaperType) -> Unit,
    onZoomStep: (Float) -> Unit,
    onZoomFit: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    pageIndex: Int,
    pageCount: Int,
) {
    CleanPopoverCard(dark = dark, width = 368.dp) { sc ->
        Text("Página e Visualização", color = sc.fg, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Página ${pageIndex + 1} de $pageCount", color = sc.fg, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
            SubTextOption("‹ Anterior", selected = false, sc = sc, onClick = onPrevPage)
            SubTextOption("Próxima ›", selected = false, sc = sc, onClick = onNextPage)
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Zoom ($zoomPercent%)", color = sc.fg, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
            SubTextOption("−", selected = false, sc = sc) { onZoomStep(1f / 1.25f) }
            SubTextOption("Ajustar 100%", selected = zoomPercent in 98..102, sc = sc, onClick = onZoomFit)
            SubTextOption("+", selected = false, sc = sc) { onZoomStep(1.25f) }
        }

        Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))

        Text("Tom da folha", color = sc.fgDim, fontSize = 11.5.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Branco", 1 to "Marfim", 2 to "Reciclado", 3 to "Escuro").forEach { (tone, name) ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onTone(tone) }.padding(4.dp),
                ) {
                    Box(
                        Modifier
                            .size(48.dp, 28.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(PaperPainter.paperColor(tone)))
                            .border(if (activeTone == tone) 2.dp else 1.dp, if (activeTone == tone) sc.accent else sc.divider, RoundedCornerShape(6.dp)),
                    )
                    Text(name, color = sc.fgDim, fontSize = 10.5.sp)
                }
            }
        }

        if (!isPdfPage) {
            Text("Modelo de pauta desta página", color = sc.fgDim, fontSize = 11.5.sp)
            Column(
                Modifier.height(148.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PaperType.entries.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { p ->
                            SubTextOption(p.label, selected = paper == p, sc = sc) { onPaper(p) }
                        }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Textura do papel", color = sc.fg, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
            Switch(settings.paperGrain, { settings.paperGrain = it }, colors = SwitchDefaults.colors(checkedTrackColor = sc.accent))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Manter tela acesa", color = sc.fg, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
            Switch(settings.keepScreenOn, { settings.keepScreenOn = it }, colors = SwitchDefaults.colors(checkedTrackColor = sc.accent))
        }
    }
}

@Composable
fun CustomizePanel(dark: Boolean, settings: AppSettings) {
    CleanPopoverCard(dark = dark, width = 310.dp) { sc ->
        Text("Personalizar Ferramentas", color = sc.fg, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
        val current = BarTool.ordered(settings.barTools)
        val all = current + BarTool.entries.filter { it !in current }
        all.forEach { t ->
            val on = t in current
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                val icon = when (t) {
                    BarTool.PEN -> TracoIcons.Fountain
                    BarTool.ERASER -> TracoIcons.Eraser
                    BarTool.HIGHLIGHTER -> TracoIcons.Highlighter
                    BarTool.SHAPES -> TracoIcons.Shapes
                    BarTool.LASSO -> TracoIcons.Lasso
                    BarTool.IMAGE -> TracoIcons.Image
                    BarTool.LASER -> TracoIcons.Laser
                }
                Icon(icon, null, Modifier.size(19.dp), tint = if (on) sc.fg else sc.fgDim)
                Text(t.label, color = if (on) sc.fg else sc.fgDim, fontSize = 13.sp, modifier = Modifier.padding(start = 10.dp).weight(1f))
                if (on && t != BarTool.PEN) {
                    Text("↑", color = sc.fgDim, modifier = Modifier.clip(CircleShape).clickable {
                        val l = current.toMutableList(); val i = l.indexOf(t)
                        if (i > 1) { l.removeAt(i); l.add(i - 1, t); settings.barTools = l.map { it.id } }
                    }.padding(6.dp))
                    Text("↓", color = sc.fgDim, modifier = Modifier.clip(CircleShape).clickable {
                        val l = current.toMutableList(); val i = l.indexOf(t)
                        if (i < l.lastIndex) { l.removeAt(i); l.add(i + 1, t); settings.barTools = l.map { it.id } }
                    }.padding(6.dp))
                }
                Switch(
                    on,
                    { v -> settings.barTools = if (v) (current + t).map { it.id } else current.filter { it != t }.map { it.id } },
                    enabled = t != BarTool.PEN,
                    colors = SwitchDefaults.colors(checkedTrackColor = sc.accent),
                )
            }
        }
    }
}

@Composable
fun MorePanel(
    dark: Boolean,
    settings: AppSettings,
    onCustomizeBar: () -> Unit,
    onPickImage: () -> Unit,
    onExportPdf: () -> Unit,
    onExportPng: () -> Unit,
    onClearPage: () -> Unit,
    onSettings: () -> Unit,
) {
    CleanPopoverCard(dark = dark, width = 270.dp) { sc ->
        MoreRow("Personalizar barra de ferramentas…", sc, onCustomizeBar)
        MoreRow("Inserir imagem na página…", sc, onPickImage)
        Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))
        MoreRow("Exportar caderno em PDF…", sc, onExportPdf)
        MoreRow("Exportar página atual em PNG…", sc, onExportPng)
        MoreRow("Limpar página atual", sc, onClearPage)
        Box(Modifier.fillMaxWidth().height(1.dp).background(sc.divider))
        MoreRow(if (settings.showSubToolbar) "Ocultar sub-barra" else "Mostrar sub-barra", sc) {
            settings.showSubToolbar = !settings.showSubToolbar
        }
        MoreRow(if (settings.showDiagnostics) "Ocultar diagnóstico técnico" else "Diagnóstico técnico", sc) {
            settings.showDiagnostics = !settings.showDiagnostics
        }
        MoreRow("Configurações e Cronômetro…", sc, onSettings)
    }
}

@Composable
private fun MoreRow(text: String, sc: SubBarColors, onClick: () -> Unit) {
    Text(
        text,
        color = sc.fg,
        fontSize = 13.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

// ------------------------------------------------------------------ Diagnóstico

@Composable
fun DiagnosticsOverlay(stats: InputStats, strokeCount: () -> Int, modifier: Modifier = Modifier) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(250); tick++ } }
    val s = remember(tick) { stats.snapshot() }
    fun f(v: Float) = if (v.isNaN()) "–" else "%.1f".format(v)
    val style = TextStyle(color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.78f)).padding(10.dp).width(320.dp)) {
        Text("Motor: ${stats.frontBuffer}", style = style)
        Text("Caneta: ${stats.stylusDevices}", style = style)
        Text("Pressão: ${"%.3f".format(stats.lastPressure)} · Amostragem: ${stats.sampleRateHz.roundToInt()} Hz", style = style)
        Text("Latência p50 ${f(s.latP50)} ms · p95 ${f(s.latP95)} ms", style = style)
        Text("Quadro GPU p50 ${f(s.frameP50)} ms · traços: ${strokeCount()}", style = style)
        stats.lastError?.let { Text("Erro: $it", style = style.copy(color = Color(0xFFFF8A80))) }
    }
}
