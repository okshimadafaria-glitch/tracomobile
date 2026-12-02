package app.traco.ui.editor

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.traco.core.ink.PenType
import app.traco.core.ink.ShapeKind
import app.traco.data.LibraryRepository
import app.traco.diag.InputStats
import app.traco.render.Exporter
import app.traco.settings.AppSettings
import app.traco.ui.canvas.InkCanvasView
import app.traco.ui.canvas.PageRef
import app.traco.ui.canvas.SelectionScreenAnchor
import app.traco.ui.canvas.ToolSelection
import app.traco.ui.settings.SettingsDialog
import app.traco.ui.theme.isDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import kotlin.math.roundToInt

private enum class Pop { NONE, PEN_CALIBRATION, DASH_STYLE, WHEEL, SHAPES, SCREEN, CUSTOMIZE, MORE }

@Composable
fun EditorScreen(
    notebookId: String,
    repo: LibraryRepository,
    settings: AppSettings,
    stats: InputStats,
    onClose: () -> Unit,
    registerCanvas: (InkCanvasView?) -> Unit,
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val nb = repo.notebooks.firstOrNull { it.id == notebookId } ?: return

    var pageIndex by remember { mutableIntStateOf(nb.lastPage.coerceIn(0, nb.pages.lastIndex)) }
    var docKey by remember { mutableIntStateOf(0) }
    var openAtPage by remember { mutableIntStateOf(pageIndex) }

    var barTool by remember { mutableStateOf(BarTool.PEN) }
    var previousTool by remember { mutableStateOf(BarTool.PEN) }
    var penType by remember { mutableStateOf(PenType.FOUNTAIN) }
    var shapeKind by remember { mutableStateOf(ShapeKind.RECT) }
    var pop by remember { mutableStateOf(Pop.NONE) }
    var focusMode by remember { mutableStateOf(false) }

    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    var zoomPercent by remember { mutableIntStateOf(100) }
    var zoomFitted by remember { mutableStateOf(true) }
    var selectionAnchor by remember { mutableStateOf<SelectionScreenAnchor?>(null) }
    var hasClipboard by remember { mutableStateOf(InkCanvasView.hasClipboardContent) }
    var showSettings by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var changed by remember { mutableStateOf(false) }

    val canvas = remember { InkCanvasView(context, settings, stats) }
    val dark = isDarkTheme(settings.theme)
    val sc = subColors(dark)

    val current = repo.notebooks.firstOrNull { it.id == notebookId } ?: nb
    val effectivePaperTone = if (current.paperTone >= 0) current.paperTone else settings.paperTone

    val inkPen = when (barTool) {
        BarTool.HIGHLIGHTER -> PenType.HIGHLIGHTER
        BarTool.SHAPES -> PenType.FINELINER
        else -> penType
    }

    val pickImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            barTool = BarTool.IMAGE
            canvas.insertImageFromUri(uri)
        }
    }

    fun selectTool(t: BarTool) {
        if (t == barTool) {
            pop = when {
                pop != Pop.NONE -> Pop.NONE
                t == BarTool.PEN -> Pop.PEN_CALIBRATION
                t == BarTool.SHAPES -> Pop.SHAPES
                t == BarTool.IMAGE -> { pickImageLauncher.launch("image/*"); Pop.NONE }
                else -> Pop.NONE
            }
        } else {
            if (barTool != BarTool.ERASER) previousTool = barTool
            barTool = t
            pop = if (t == BarTool.IMAGE) {
                pickImageLauncher.launch("image/*")
                Pop.NONE
            } else {
                Pop.NONE
            }
        }
    }

    DisposableEffect(canvas) {
        registerCanvas(canvas)
        canvas.listener = object : InkCanvasView.Listener {
            override fun onHistoryChanged(u: Boolean, r: Boolean) {
                canUndo = u
                canRedo = r
            }
            override fun onToggleEraserRequested() {
                if (barTool == BarTool.ERASER) barTool = previousTool else { previousTool = barTool; barTool = BarTool.ERASER }
            }
            override fun onContentChanged() { changed = true }
            override fun onError(msg: String) { message = msg }
            override fun onPageChanged(index: Int) { pageIndex = index }
            override fun onZoomChanged(percent: Int, isFitted: Boolean) {
                zoomPercent = percent
                zoomFitted = isFitted
            }
            override fun onSelectionChanged(anchor: SelectionScreenAnchor?) {
                selectionAnchor = anchor
            }
            override fun onClipboardChanged(clip: Boolean) {
                hasClipboard = clip
            }
            override fun onRequestPickImage() {
                pickImageLauncher.launch("image/*")
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) canvas.saveNow()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            registerCanvas(null)
            canvas.listener = null
            repo.setLastPage(notebookId, canvas.currentPage)
            canvas.release()
            if (changed) repo.touch(notebookId)
        }
    }

    LaunchedEffect(docKey) {
        val docNb = repo.get(notebookId) ?: return@LaunchedEffect
        canvas.openDocument(
            repo.dirOf(notebookId),
            docNb.pages.map { PageRef(it.id, it.spec()) },
            repo.pdfOf(docNb),
            openAtPage.coerceIn(0, docNb.pages.lastIndex),
        )
    }

    SideEffect {
        canvas.tool = when (barTool) {
            BarTool.PEN -> ToolSelection.Pen(penType)
            BarTool.HIGHLIGHTER -> ToolSelection.Pen(PenType.HIGHLIGHTER)
            BarTool.ERASER -> ToolSelection.Eraser
            BarTool.LASER -> ToolSelection.Laser
            BarTool.SHAPES -> ToolSelection.Shape(shapeKind)
            BarTool.LASSO -> ToolSelection.Select(settings.rectangularSelection)
            BarTool.IMAGE -> ToolSelection.Image
        }
        canvas.shapePen = PenType.FINELINER
        canvas.darkDesk = dark
        canvas.keepScreenOn = settings.keepScreenOn
        canvas.setPaperLook(effectivePaperTone, settings.paperGrain)
    }

    DisposableEffect(focusMode) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, hostView) }
        if (focusMode) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    LaunchedEffect(message) {
        if (message != null) { delay(3200); message = null }
    }

    LaunchedEffect(Unit) {
        var seen = stats.errorSeq
        while (true) {
            delay(700)
            if (stats.errorSeq != seen) {
                seen = stats.errorSeq
                message = "Erro — ${stats.lastError}"
            }
        }
    }

    fun runExport(label: String, write: (Exporter, OutputStream) -> Unit, uri: android.net.Uri) {
        val docNb = repo.get(notebookId) ?: return
        val tone = if (docNb.paperTone >= 0) docNb.paperTone else settings.paperTone
        val exporter = Exporter(
            specs = docNb.pages.map { it.spec() },
            strokes = canvas.exportSnapshot(),
            pdfFile = repo.pdfOf(docNb),
            paperTone = tone,
            images = canvas.exportImagesSnapshot(),
            notebookDir = repo.dirOf(notebookId),
        )
        message = "Exportando…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { write(exporter, it) } ?: error("destino indisponível")
                    null
                } catch (e: Throwable) {
                    e.message ?: e.javaClass.simpleName
                }
            }
            message = if (result == null) "$label exportado." else "Falha ao exportar: $result"
        }
    }

    val exportPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) runExport("PDF", { e, out -> e.exportPdf(out) }, uri)
    }
    val exportPng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val page = pageIndex
        if (uri != null) runExport("PNG", { e, out -> e.exportPng(page, out) }, uri)
    }

    BackHandler {
        when {
            pop != Pop.NONE -> pop = Pop.NONE
            selectionAnchor != null -> canvas.clearSelection()
            focusMode -> focusMode = false
            else -> onClose()
        }
    }

    val pageCount = current.pages.size
    val tools = BarTool.ordered(settings.barTools)
    val topBarBg = if (dark) TracoTopBarDark else TracoTopBarLight

    Column(Modifier.fillMaxSize().background(topBarBg)) {
        if (!focusMode) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .zIndex(5f)
                    .background(topBarBg)
                    .statusBarsPadding(),
            ) {
                TracoTopBar(
                    dark = dark,
                    title = current.title,
                    pageIndex = pageIndex,
                    pageCount = pageCount,
                    tools = tools,
                    active = barTool,
                    penType = penType,
                    fingerDraw = settings.fingerDrawEnabled,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    onLibrary = onClose,
                    onUndo = { canvas.undo() },
                    onRedo = { canvas.redo() },
                    onPageClick = { pop = if (pop == Pop.SCREEN) Pop.NONE else Pop.SCREEN },
                    onTool = { selectTool(it) },
                    onToggleFingerDraw = { settings.fingerDrawEnabled = !settings.fingerDrawEnabled },
                    onAddPage = {
                        canvas.saveNow()
                        openAtPage = repo.addPage(notebookId, canvas.currentPage)
                        docKey++
                    },
                    onExportPdf = { exportPdf.launch("${current.title}.pdf") },
                    onFocusMode = { pop = Pop.NONE; focusMode = true },
                    onMore = { pop = if (pop == Pop.MORE) Pop.NONE else Pop.MORE },
                )

                if (settings.showSubToolbar) {
                    TracoDockedSubBar(
                        dark = dark,
                        barTool = barTool,
                        penType = penType,
                        shapeKind = shapeKind,
                        settings = settings,
                        hasClipboard = hasClipboard,
                        onOpenPenCalibration = { pop = if (pop == Pop.PEN_CALIBRATION) Pop.NONE else Pop.PEN_CALIBRATION },
                        onOpenDashPicker = { pop = if (pop == Pop.DASH_STYLE) Pop.NONE else Pop.DASH_STYLE },
                        onOpenColorWheel = { pop = if (pop == Pop.WHEEL) Pop.NONE else Pop.WHEEL },
                        onPickQuickShape = { shapeKind = it; barTool = BarTool.SHAPES; pop = Pop.NONE },
                        onOpenShapeCatalog = { pop = if (pop == Pop.SHAPES) Pop.NONE else Pop.SHAPES },
                        onPickImage = { pickImageLauncher.launch("image/*") },
                        onPasteClipboard = { canvas.pasteClipboard() },
                        onClearPage = { canvas.clearCurrentPage() },
                    )
                }
            }
        }

        // Área do Canvas
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            val maxWpx = with(density) { maxWidth.toPx() }
            val maxHpx = with(density) { maxHeight.toPx() }

            AndroidView(
                factory = { canvas },
                modifier = Modifier.fillMaxSize().clipToBounds(),
            )

            if (focusMode) {
                Box(Modifier.align(Alignment.TopCenter).zIndex(6f)) {
                    CleanFocusTopPill(
                        dark = dark,
                        tools = tools,
                        active = barTool,
                        penType = penType,
                        settings = settings,
                        inkPen = inkPen,
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onTool = { selectTool(it) },
                        onUndo = { canvas.undo() },
                        onRedo = { canvas.redo() },
                        onExit = { focusMode = false },
                    )
                }
            }

            selectionAnchor?.let { anchor ->
                val calloutHalfW = with(density) { 210.dp.toPx() }
                val calloutH = with(density) { 48.dp.toPx() }
                val marginPx = with(density) { 12.dp.toPx() }
                val cx = anchor.centerX.coerceIn(calloutHalfW + marginPx, (maxWpx - calloutHalfW - marginPx).coerceAtLeast(calloutHalfW + marginPx))
                val aboveY = anchor.topY - calloutH - with(density) { 34.dp.toPx() }
                val finalY = if (aboveY >= marginPx) aboveY else (anchor.bottomY + with(density) { 18.dp.toPx() }).coerceAtMost(maxHpx - calloutH - marginPx)

                Box(
                    Modifier
                        .offset { IntOffset((cx - calloutHalfW).roundToInt(), finalY.roundToInt()) }
                        .zIndex(6.5f),
                ) {
                    LassoContextCallout(
                        dark = dark,
                        isImage = anchor.isImage,
                        singleStroke = anchor.singleStroke,
                        favoriteColors = settings.favoriteColors,
                        onDuplicate = { canvas.duplicateSelection() },
                        onCopy = { canvas.copySelection(); message = "Copiado" },
                        onLayerUp = { canvas.bringSelectionToFront() },
                        onLayerDown = { canvas.sendSelectionToBack() },
                        onRotate90 = { canvas.rotateSelection90() },
                        onFlipH = { canvas.flipSelectionHorizontal() },
                        onSnapShape = {
                            if (!canvas.snapSelectionToShape()) message = "Traço mantido como original"
                        },
                        onRecolor = { canvas.recolorSelection(it) },
                        onDelete = { canvas.deleteSelection() },
                    )
                }
            }

            if (settings.timer.showFloatingBadge && settings.timer.isActiveOrPaused) {
                app.traco.ui.components.TimerBadge(
                    timer = settings.timer,
                    background = sc.cardBg.copy(alpha = 0.92f),
                    content = sc.fg,
                    accent = sc.accent,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = if (focusMode) 52.dp else 10.dp, end = 14.dp)
                        .zIndex(6f),
                )
            }

            if (!zoomFitted) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .safeDrawingPadding()
                        .padding(14.dp)
                        .zIndex(6f)
                        .shadow(4.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .background(sc.cardBg.copy(alpha = 0.88f))
                        .border(1.dp, sc.divider, RoundedCornerShape(14.dp))
                        .clickable { canvas.resetZoomToFit() }
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                ) {
                    Text("$zoomPercent%", color = sc.fg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }

            if (pop != Pop.NONE) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .zIndex(7f)
                        .pointerInput(Unit) { detectTapGestures { pop = Pop.NONE } },
                )
            }

            val topPad = if (focusMode) 52.dp else 6.dp
            Box(Modifier.fillMaxSize().zIndex(8f)) {
                when (pop) {
                    Pop.PEN_CALIBRATION -> Box(Modifier.align(Alignment.TopCenter).padding(top = topPad)) {
                        PenCalibrationPopover(dark = dark, currentPen = penType, settings = settings) { picked ->
                            penType = picked
                            barTool = BarTool.PEN
                        }
                    }
                    Pop.DASH_STYLE -> Box(Modifier.align(Alignment.TopCenter).padding(top = topPad)) {
                        DashStylePopover(dark = dark, currentDash = settings.penDashes[inkPen.id]) { dash ->
                            settings.setPenDash(inkPen, dash)
                            pop = Pop.NONE
                        }
                    }
                    Pop.WHEEL -> Box(Modifier.align(Alignment.TopCenter).padding(top = topPad)) {
                        ColorWheelPanel(dark = dark, current = settings.penColors[inkPen.id], recent = settings.recentColors) { c ->
                            val cur = settings.penColors[inkPen.id]
                            settings.setPenColor(inkPen, (cur and 0xFF000000.toInt()) or (c and 0xFFFFFF))
                        }
                    }
                    Pop.SHAPES -> Box(Modifier.align(Alignment.TopCenter).padding(top = topPad)) {
                        ShapeGallery(dark = dark, current = shapeKind) {
                            shapeKind = it
                            barTool = BarTool.SHAPES
                            pop = Pop.NONE
                        }
                    }
                    Pop.CUSTOMIZE -> Box(Modifier.align(Alignment.TopEnd).padding(top = topPad, end = 12.dp)) {
                        CustomizePanel(dark = dark, settings = settings)
                    }
                    Pop.SCREEN -> Box(Modifier.align(Alignment.TopEnd).padding(top = topPad, end = 12.dp)) {
                        val page = current.pages.getOrNull(pageIndex)
                        ScreenOptionsPanel(
                            dark = dark,
                            settings = settings,
                            paper = page?.paper,
                            activeTone = effectivePaperTone,
                            isPdfPage = (page?.pdfIndex ?: -1) >= 0,
                            zoomPercent = zoomPercent,
                            onTone = { tone ->
                                settings.paperTone = tone
                                repo.setPaperTone(notebookId, tone)
                                canvas.setPaperLook(tone, settings.paperGrain)
                            },
                            onPaper = { p -> repo.setPagePaper(notebookId, pageIndex, p); canvas.setPaper(pageIndex, p) },
                            onZoomStep = { canvas.stepZoom(it) },
                            onZoomFit = { canvas.resetZoomToFit() },
                            onPrevPage = { if (pageIndex > 0) canvas.scrollToPage(pageIndex - 1) },
                            onNextPage = { if (pageIndex < pageCount - 1) canvas.scrollToPage(pageIndex + 1) },
                            pageIndex = pageIndex,
                            pageCount = pageCount,
                        )
                    }
                    Pop.MORE -> Box(Modifier.align(Alignment.TopEnd).padding(top = topPad, end = 12.dp)) {
                        MorePanel(
                            dark = dark,
                            settings = settings,
                            onCustomizeBar = { pop = Pop.CUSTOMIZE },
                            onPickImage = { pop = Pop.NONE; pickImageLauncher.launch("image/*") },
                            onExportPdf = { pop = Pop.NONE; exportPdf.launch("${current.title}.pdf") },
                            onExportPng = { pop = Pop.NONE; exportPng.launch("${current.title} - pág ${pageIndex + 1}.png") },
                            onClearPage = { pop = Pop.NONE; canvas.clearCurrentPage() },
                            onSettings = { pop = Pop.NONE; showSettings = true },
                        )
                    }
                    Pop.NONE -> Unit
                }
            }

            if (settings.showDiagnostics) {
                DiagnosticsOverlay(
                    stats,
                    strokeCount = { canvas.strokeCount },
                    modifier = Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(12.dp).zIndex(6f),
                )
            }

            message?.let {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = sc.cardBg.copy(alpha = 0.95f),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .safeDrawingPadding()
                        .padding(20.dp)
                        .zIndex(9f)
                        .border(1.dp, sc.divider, RoundedCornerShape(12.dp)),
                ) {
                    Text(it, color = sc.fg, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                }
            }
        }
    }

    if (showSettings) SettingsDialog(settings) { showSettings = false }
}
