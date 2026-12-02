package app.traco.ui.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import androidx.input.motionprediction.MotionEventPredictor
import app.traco.core.doc.DocHistory
import app.traco.core.doc.DocPage
import app.traco.core.doc.DocState
import app.traco.core.doc.DocumentLayout
import app.traco.core.doc.PageEdit
import app.traco.core.doc.PageSpec
import app.traco.core.doc.PaperType
import app.traco.core.doc.gid
import app.traco.core.ink.Box
import app.traco.core.ink.Edit
import app.traco.core.ink.EraseSession
import app.traco.core.ink.Eraser
import app.traco.core.ink.PageImage
import app.traco.core.ink.PenType
import app.traco.core.ink.ShapeFactory
import app.traco.core.ink.ShapeKind
import app.traco.core.ink.ShapeRecognizer
import app.traco.core.ink.Stroke
import app.traco.core.ink.StrokeBuilder
import app.traco.core.ink.StrokeStyle
import app.traco.core.store.PageContent
import app.traco.core.store.PageStore
import app.traco.diag.InputStats
import app.traco.render.PaperPainter
import app.traco.render.PdfSource
import app.traco.render.SceneRenderer
import app.traco.render.TileEngine
import app.traco.settings.AppSettings
import app.traco.settings.FingerMode
import app.traco.settings.LaserMode
import app.traco.settings.PenButtonAction
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

sealed class ToolSelection {
    data class Pen(val type: PenType) : ToolSelection()
    data object Eraser : ToolSelection()
    data object Laser : ToolSelection()
    data class Shape(val kind: ShapeKind) : ToolSelection()
    data class Select(val rectangular: Boolean) : ToolSelection()
    data object Image : ToolSelection()
}

/** Página a abrir: id (nome dos arquivos) + especificação. */
class PageRef(val id: String, val spec: PageSpec)

/**
 * Superfície principal de escrita, formas, imagens, seleção e navegação.
 *
 * Regras de fluxo estilo GoodNotes:
 *  - Escrever forma com a Caneta (segurar no fim): converte na forma limpa e NÃO abre seleção
 *    (você continua escrevendo livremente!).
 *  - Desenhar/inserir pela ferramenta Formas ou inserir Imagem / usar Laço: abre imediatamente
 *    a caixa de seleção interativa (mover, redimensionar pelos cantos/lados, girar, recolorir, duplicar, apagar).
 */
@SuppressLint("ViewConstructor")
class InkCanvasView(
    context: Context,
    private val settings: AppSettings,
    val stats: InputStats,
) : View(context) {

    interface Listener {
        fun onHistoryChanged(canUndo: Boolean, canRedo: Boolean) {}
        fun onStylusDetected() {}
        fun onToggleEraserRequested() {}
        fun onContentChanged() {}
        fun onError(message: String) {}
        fun onPageChanged(index: Int) {}
        fun onZoomChanged(percent: Int, isFitted: Boolean) {}
        fun onSelectionChanged(hasSelection: Boolean, isImage: Boolean) {}
        fun onClipboardChanged(hasClipboard: Boolean) {}
        fun onRequestPickImage() {}
    }

    companion object {
        private var clipStrokes: List<Stroke> = emptyList()
        private var clipImage: PageImage? = null
        val hasClipboardContent: Boolean get() = clipStrokes.isNotEmpty() || clipImage != null
    }

    var listener: Listener? = null

    var tool: ToolSelection = ToolSelection.Pen(PenType.FOUNTAIN)
        set(value) {
            val changedKind = field::class != value::class
            field = value
            // Ao voltar para Caneta, Borracha ou Laser, encerra qualquer seleção ativa para escrever direto!
            if (changedKind && (value is ToolSelection.Pen || value is ToolSelection.Eraser || value is ToolSelection.Laser)) {
                clearSelection()
            }
        }

    /** Caneta cujo estilo (cor/espessura) as formas da galeria usam. */
    var shapePen: PenType = PenType.FINELINER

    private var paperTone = 1
    private var paperGrain = true
    private val emptyDeskPaint = Paint()

    fun setPaperLook(tone: Int, grain: Boolean) {
        if (tone == paperTone && grain == paperGrain) return
        paperTone = tone; paperGrain = grain
        engine?.paperTone = tone
        engine?.paperGrain = grain
        scene.paperTone = tone
        scene.paperGrain = grain
        doc?.changedAll()
        requestFrame()
    }

    var darkDesk = true
        set(v) {
            if (field != v) {
                field = v
                engine?.dark = v
                scene.dark = v
                requestFrame()
            }
        }

    private val io: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "traco-io").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val scene = SceneRenderer(stats)
    private val overlay = SceneRenderer.LiveOverlay()
    private var predictor: MotionEventPredictor? = null
    private var deviceListener: InputManager.InputDeviceListener? = null

    private val viewport = Viewport()
    private var doc: DocState? = null
    private var currentDir: File? = null
    private var engine: TileEngine? = null
    private var pdf: PdfSource? = null
    private val history = DocHistory()
    private var loadToken = 0
    private var fitted = false
    private var pendingScrollPage = -1
    private var lastReportedPage = -1
    private var lastReportedZoom = -1
    private var lastReportedFitted = true

    private var navigating = false
    private val settleNavigation = Runnable {
        navigating = false
        invalidate()
    }

    // Animação suave de zoom.
    private var zoomAnimActive = false
    private var zoomAnimStartMs = 0L
    private val zoomAnimDurationMs = 210L
    private var zoomFromScale = 1f; private var zoomFromTx = 0f; private var zoomFromTy = 0f
    private var zoomToScale = 1f; private var zoomToTx = 0f; private var zoomToTy = 0f

    private val zoomAnimRunnable = object : Runnable {
        override fun run() {
            if (!zoomAnimActive) return
            val t = ((SystemClock.uptimeMillis() - zoomAnimStartMs).toFloat() / zoomAnimDurationMs).coerceIn(0f, 1f)
            val inv = 1f - t
            val e = 1f - inv * inv * inv
            val s = zoomFromScale + (zoomToScale - zoomFromScale) * e
            val tx = zoomFromTx + (zoomToTx - zoomFromTx) * e
            val ty = zoomFromTy + (zoomToTy - zoomFromTy) * e
            viewport.setTransform(s, tx, ty)
            markNavigating()
            reportViewportState()
            invalidate()
            if (t < 1f) postOnAnimation(this) else zoomAnimActive = false
        }
    }

    // ------------------------------------------------------------------ estado de entrada
    private enum class Mode {
        NONE, PEN, PEN_ERASE,
        FINGER_PENDING, PALM_HOLD, FINGER_ERASE, FINGER_DRAW,
        PAN, GESTURE, IGNORE, LASER, SHAPE_DRAG,
        LASSO_DRAW, SELECTION_TRANSFORM
    }

    private enum class HandleKind {
        NONE, MOVE, ROTATE,
        TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT,
        TOP, RIGHT, BOTTOM, LEFT
    }

    private var mode = Mode.NONE
    private var activePointerId = -1
    private var builder: StrokeBuilder? = null
    private var strokePage = -1
    private var strokeScreenLen = 0f
    private var lastStrokeSx = 0f
    private var lastStrokeSy = 0f
    private var eraseSessions = HashMap<Int, EraseSession>()
    private var lastEraseX = 0f
    private var lastEraseY = 0f
    private var lastErasePage = -1

    private var stylusSeen = false
    private var stylusDown = false
    private var lastStylusHover = -10_000L
    private var lastStylusUp = -10_000L
    private var eraseKeyHeld = false

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var gestureStart = 0L
    private var maxPointers = 0
    private var gPrevCx = 0f
    private var gPrevCy = 0f
    private var gPrevSpan = 0f
    private var gPrevCount = 0
    private var gMoved = 0f

    private var lastSingleTapTime = -10_000L
    private var lastSingleTapX = 0f
    private var lastSingleTapY = 0f

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
    private val maxFling = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private val minPinchSeparation = 18f * density
    private val doubleTapDist = 28f * density
    private val handleHitRadiusPx = 24f * density

    private var velocity: VelocityTracker? = null
    private val scroller = OverScroller(context)
    private var flingLastX = 0
    private var flingLastY = 0
    private val autoSave = Runnable { saveNow() }
    private val coordScratch = FloatArray(2)
    private val fromScratch = FloatArray(2)
    private val toScratch = FloatArray(2)

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!scroller.computeScrollOffset()) {
                scheduleNavigationSettle()
                return
            }
            val x = scroller.currX; val y = scroller.currY
            val moved = viewport.panBy((x - flingLastX).toFloat(), (y - flingLastY).toFloat())
            flingLastX = x; flingLastY = y
            markNavigating()
            reportViewportState()
            invalidate()
            if (moved && !scroller.isFinished) {
                postOnAnimation(this)
            } else {
                scroller.forceFinished(true)
                scheduleNavigationSettle()
            }
        }
    }

    // ------------------------------------------------------------------ estado de Seleção / Laço / Imagem
    private var selPage = -1
    private var selOrigStrokes: List<Stroke> = emptyList()
    private var selOrigImage: PageImage? = null
    private var selOrigBox: Box? = null
    private var activeHandle = HandleKind.NONE
    private var selDragStartPageX = 0f
    private var selDragStartPageY = 0f
    private var selDx = 0f
    private var selDy = 0f
    private var selScaleX = 1f
    private var selScaleY = 1f
    private var selPivotX = 0f
    private var selPivotY = 0f
    private var selAngleDeg = 0f
    private var selStartPointerAngle = 0f

    private var lassoScreenX = FloatArray(512)
    private var lassoScreenY = FloatArray(512)
    private var lassoPageX = FloatArray(512)
    private var lassoPageY = FloatArray(512)
    private var lassoN = 0
    private var lassoPage = -1

    val hasActiveSelection: Boolean
        get() = selPage >= 0 && (selOrigStrokes.isNotEmpty() || selOrigImage != null)

    val isImageSelected: Boolean
        get() = selPage >= 0 && selOrigImage != null && selOrigStrokes.isEmpty()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setLayerType(LAYER_TYPE_NONE, null)
        if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        stats.frontBuffer = "GPU HardwareCanvas + Cache O(1) + Vetor em Zoom"
    }

    // ================================================================== ciclo de vida

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scene.dark = darkDesk
        scene.paperTone = paperTone
        scene.paperGrain = paperGrain
        scene.doc = doc
        scene.engine = engine
        scene.notebookDir = currentDir
        predictor = try { MotionEventPredictor.newInstance(this) } catch (_: Throwable) { null }
        detectStylusDevices()
        requestFocus()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        saveNow()
        stopAnimations()
        removeCallbacks(settleNavigation)
        removeCallbacks(holdRunnable)
        deviceListener?.let { (context.getSystemService(Context.INPUT_SERVICE) as? InputManager)?.unregisterInputDeviceListener(it) }
        deviceListener = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        if (!fitted) {
            viewport.setViewSize(w, h, preserveZoom = false)
            if (doc != null) {
                viewport.fitWidth(0f)
                fitted = true
                applyPendingScroll()
            }
        } else {
            viewport.setViewSize(w, h, preserveZoom = true)
            applyPendingScroll()
        }
        scene.invalidateInkCache()
        reportViewportState()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        if (!viewport.hasSize || doc == null) {
            canvas.save()
            canvas.clipRect(0, 0, width, height)
            emptyDeskPaint.color = PaperPainter.deskColor(darkDesk)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), emptyDeskPaint)
            canvas.restore()
            return
        }
        try {
            scene.drawFrame(canvas, viewport.camera(), navigating, overlay)
        } catch (t: Throwable) {
            stats.reportError("desenho da página", t)
        }
    }

    fun release() {
        closeDocument()
        scene.release()
        io.shutdown()
    }

    private fun detectStylusDevices() {
        val names = ArrayList<String>()
        for (id in InputDevice.getDeviceIds()) {
            val dev = InputDevice.getDevice(id) ?: continue
            if (dev.supportsSource(InputDevice.SOURCE_STYLUS) && !dev.isVirtual) {
                val range = dev.getMotionRange(MotionEvent.AXIS_PRESSURE, InputDevice.SOURCE_STYLUS)
                names += "${dev.name} (pressão ${range?.let { "%.1f–%.1f".format(it.min, it.max) } ?: "n/d"})"
            }
        }
        stats.stylusDevices = if (names.isEmpty()) "nenhum dispositivo de caneta registrado" else names.joinToString("; ")
        val l = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                val d = InputDevice.getDevice(deviceId) ?: return
                if (d.supportsSource(InputDevice.SOURCE_STYLUS)) stats.stylusDevices = d.name
            }
            override fun onInputDeviceRemoved(deviceId: Int) {}
            override fun onInputDeviceChanged(deviceId: Int) {}
        }
        (context.getSystemService(Context.INPUT_SERVICE) as? InputManager)?.registerInputDeviceListener(l, null)
        deviceListener = l
    }

    private fun markStylusUsed() {
        if (!stylusSeen) {
            stylusSeen = true
            listener?.onStylusDetected()
        }
    }

    // ================================================================== documento

    fun openDocument(dir: File, refs: List<PageRef>, pdfFile: File?, scrollToPage: Int) {
        closeDocument()
        currentDir = dir
        val layout = DocumentLayout(refs.map { it.spec })
        val pages = refs.mapIndexed { i, r -> DocPage(i, r.id, r.spec) }
        val d = DocState(layout, pages, pdfFile)
        val source = pdfFile?.takeIf { it.exists() }?.let { PdfSource(it) }
        val e = TileEngine(d, source, stats) {
            post { if (mode != Mode.PEN) invalidate() }
        }
        e.dark = darkDesk
        e.paperTone = paperTone
        e.paperGrain = paperGrain
        scene.paperTone = paperTone
        scene.paperGrain = paperGrain
        scene.dark = darkDesk
        scene.notebookDir = dir
        scene.clearImageCache()
        doc = d; engine = e; pdf = source
        scene.doc = d
        scene.engine = e
        scene.invalidateInkCache()
        history.clear(); notifyHistory()

        viewport.setDoc(layout.width, layout.height)
        fitted = false
        pendingScrollPage = scrollToPage
        lastReportedPage = -1
        lastReportedZoom = -1
        if (viewport.hasSize) {
            viewport.fitWidth(0f)
            fitted = true
            applyPendingScroll()
        }
        reportViewportState()
        requestFrame()

        val token = ++loadToken
        for (p in pages) {
            val store = PageStore(dir, p.id, io) { err -> post { listener?.onError("Erro de armazenamento: ${err.message}") } }
            p.store = store
            io.execute {
                val content = try { store.loadContent() } catch (t: Throwable) {
                    stats.reportError("carregar página ${p.index + 1}", t)
                    PageContent(emptyList(), emptyList())
                }
                post {
                    if (token != loadToken) return@post
                    try {
                        p.model.loadAll(content.strokes, content.images)
                    } catch (t: Throwable) {
                        stats.reportError("montar página ${p.index + 1}", t)
                    }
                    p.publish()
                    p.loaded = true
                    stats.pagesLoaded++
                    if (content.strokes.isNotEmpty() || content.images.isNotEmpty()) {
                        d.changed(p.index, null)
                        scene.invalidateInkCache()
                        requestFrame()
                    }
                }
            }
        }
    }

    private fun applyPendingScroll() {
        val d = doc ?: return
        val i = pendingScrollPage
        if (i < 0 || !viewport.hasSize) return
        pendingScrollPage = -1
        d.layout.rects.getOrNull(i)?.let { viewport.scrollToDocY(it.top - d.layout.gap / 2f) }
    }

    fun scrollToPage(index: Int) {
        stopAnimations()
        clearSelection()
        pendingScrollPage = index
        applyPendingScroll()
        scene.invalidateInkCache()
        reportViewportState()
        requestFrame()
    }

    fun resetZoomToFit() {
        if (!viewport.hasSize || doc == null) return
        stopAnimations()
        val topDocY = (-viewport.ty) / viewport.scale
        val targetScale = viewport.fitScale
        val targetTx = (viewport.viewW - (doc?.layout?.width ?: 2100f) * targetScale) * 0.5f
        val targetTy = -topDocY * targetScale
        animateZoomTo(targetScale, targetTx, targetTy)
    }

    fun stepZoom(factor: Float) {
        if (!viewport.hasSize || doc == null) return
        stopAnimations()
        viewport.zoomAround(factor, viewport.viewW * 0.5f, viewport.viewH * 0.5f)
        markNavigating()
        reportViewportState()
        invalidate()
    }

    private fun animateZoomTo(targetScale: Float, targetTx: Float, targetTy: Float) {
        zoomFromScale = viewport.scale
        zoomFromTx = viewport.tx
        zoomFromTy = viewport.ty
        zoomToScale = targetScale
        zoomToTx = targetTx
        zoomToTy = targetTy
        zoomAnimStartMs = SystemClock.uptimeMillis()
        zoomAnimActive = true
        removeCallbacks(zoomAnimRunnable)
        postOnAnimation(zoomAnimRunnable)
    }

    private fun stopAnimations() {
        scroller.forceFinished(true)
        zoomAnimActive = false
        removeCallbacks(zoomAnimRunnable)
        removeCallbacks(flingRunnable)
    }

    private fun markNavigating() {
        navigating = true
        removeCallbacks(settleNavigation)
        postDelayed(settleNavigation, 110L)
    }

    private fun scheduleNavigationSettle() {
        removeCallbacks(settleNavigation)
        postDelayed(settleNavigation, 60L)
    }

    fun setPaper(pageIndex: Int, paper: PaperType) {
        val d = doc ?: return
        val p = d.pages.getOrNull(pageIndex) ?: return
        p.spec = p.spec.copy(paper = paper)
        engine?.clearAll()
        d.changedAll()
        requestFrame()
    }

    /** Limpa todos os traços e imagens da página atual (com suporte integral a Desfazer!). */
    fun clearCurrentPage() {
        val d = doc ?: return
        val idx = currentPage
        val p = d.pages.getOrNull(idx) ?: return
        clearSelection()
        val oldStrokes = p.model.all()
        val oldImages = p.model.allImages()
        if (oldStrokes.isEmpty() && oldImages.isEmpty()) return
        val edit = Edit(oldStrokes, emptyList(), oldImages, emptyList())
        p.model.apply(edit)
        oldStrokes.forEach { d.removed.add(gid(idx, it.id)) }
        p.publish()
        p.store?.record(edit)
        p.dirty = true
        history.push(listOf(PageEdit(idx, edit)))
        d.changed(idx, null)
        scene.invalidateInkCache()
        contentChanged()
        notifyHistory()
        invalidate()
    }

    // ================================================================== inserção de Imagem

    /** Importa uma imagem escolhida pelo usuário para a página visível e abre suas alças de ajuste. */
    fun insertImageFromUri(uri: Uri) {
        val d = doc ?: return
        val dir = currentDir ?: return
        val targetPage = currentPage
        val page = d.pages.getOrNull(targetPage) ?: return
        if (!page.loaded) return

        io.execute {
            try {
                val bmp = decodeSampledBitmap(uri, 2048) ?: error("não foi possível decodificar a imagem")
                val imagesDir = File(dir, "images").apply { mkdirs() }
                val fileName = "img_${System.currentTimeMillis()}_${(1000..9999).random()}.png"
                val destFile = File(imagesDir, fileName)
                FileOutputStream(destFile).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                    out.fd.sync()
                }
                val bw = bmp.width.toFloat().coerceAtLeast(1f)
                val bh = bmp.height.toFloat().coerceAtLeast(1f)
                post {
                    if (doc !== d) { bmp.recycle(); return@post }
                    scene.putCachedBitmap(fileName, bmp)
                    val rect = d.layout.rects[targetPage]
                    val vis = viewport.visibleDoc()
                    val cxDoc = ((maxOf(vis.left, rect.left) + minOf(vis.right, rect.right)) * 0.5f).coerceIn(rect.left + 100f, rect.right - 100f)
                    val cyDoc = ((maxOf(vis.top, rect.top) + minOf(vis.bottom, rect.bottom)) * 0.5f).coerceIn(rect.top + 100f, rect.bottom - 100f)
                    val maxW = page.spec.width * 0.58f
                    val maxH = page.spec.height * 0.45f
                    val scale = min(maxW / bw, maxH / bh).coerceAtMost(3f)
                    val iw = (bw * scale).coerceAtLeast(120f)
                    val ih = (bh * scale).coerceAtLeast(90f)
                    val ix = (cxDoc - rect.left - iw * 0.5f).coerceIn(20f, (page.spec.width - iw - 20f).coerceAtLeast(20f))
                    val iy = (cyDoc - rect.top - ih * 0.5f).coerceIn(20f, (page.spec.height - ih - 20f).coerceAtLeast(20f))

                    val img = PageImage(
                        id = page.model.newId(),
                        z = page.model.newZ(),
                        fileName = fileName,
                        x = ix,
                        y = iy,
                        width = iw,
                        height = ih,
                        rotationDeg = 0f,
                        alpha = 1f,
                        createdAt = System.currentTimeMillis(),
                    )
                    page.model.addImage(img)
                    page.publish()
                    d.changed(targetPage, img.bounds)
                    val edit = Edit(emptyList(), emptyList(), emptyList(), listOf(img))
                    history.push(listOf(PageEdit(targetPage, edit)))
                    page.store?.record(edit)
                    page.dirty = true
                    contentChanged()
                    notifyHistory()
                    // Seleciona a imagem recém-inserida imediatamente para ajuste livre!
                    setSelection(targetPage, emptyList(), img)
                    invalidate()
                }
            } catch (t: Throwable) {
                post { listener?.onError("Falha ao inserir imagem: ${t.message}") }
            }
        }
    }

    private fun decodeSampledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
        var sample = 1
        while (boundsOpts.outWidth / sample > maxDim || boundsOpts.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    // ================================================================== operações da Seleção Ativa

    fun clearSelection() {
        if (!hasActiveSelection && !overlay.selectionActive) return
        selPage = -1
        selOrigStrokes = emptyList()
        selOrigImage = null
        selOrigBox = null
        activeHandle = HandleKind.NONE
        resetSelectionTransformVars()
        syncSelectionOverlay()
        scene.invalidateInkCache()
        listener?.onSelectionChanged(false, false)
        invalidate()
    }

    private fun resetSelectionTransformVars() {
        selDx = 0f; selDy = 0f
        selScaleX = 1f; selScaleY = 1f
        selAngleDeg = 0f
    }

    private fun setSelection(pageIndex: Int, strokes: List<Stroke>, image: PageImage?) {
        if (strokes.isEmpty() && image == null) {
            clearSelection()
            return
        }
        selPage = pageIndex
        selOrigStrokes = strokes
        selOrigImage = image
        var b: Box? = image?.let { Box(it.x, it.y, it.x + it.width, it.y + it.height) }
        for (s in strokes) b = b?.union(s.bounds) ?: s.bounds
        selOrigBox = b?.inflate(14f)
        resetSelectionTransformVars()
        selPivotX = selOrigBox?.let { (it.left + it.right) * 0.5f } ?: 0f
        selPivotY = selOrigBox?.let { (it.top + it.bottom) * 0.5f } ?: 0f
        syncSelectionOverlay()
        listener?.onSelectionChanged(true, image != null && strokes.isEmpty())
        invalidate()
    }

    private fun syncSelectionOverlay() {
        if (!hasActiveSelection || selOrigBox == null) {
            overlay.selectionActive = false
            overlay.selectionBox = null
            overlay.previewStrokes = null
            overlay.hiddenStrokeIds = emptySet()
            overlay.previewImage = null
            overlay.hiddenImageId = -1L
            overlay.selectionRotationDeg = 0f
            return
        }
        val ob = selOrigBox!!
        val angleRad = Math.toRadians(selAngleDeg.toDouble()).toFloat()
        overlay.selectionActive = true
        overlay.selectionPage = selPage

        val nw = (ob.width * selScaleX)
        val nh = (ob.height * selScaleY)
        val l = selPivotX - nw * 0.5f + selDx
        val t = selPivotY - nh * 0.5f + selDy
        overlay.selectionBox = Box(min(l, l + nw), min(t, t + nh), max(l, l + nw), max(t, t + nh))

        val img = selOrigImage
        if (img != null) {
            val iw = max(30f, img.width * abs(selScaleX))
            val ih = max(30f, img.height * abs(selScaleY))
            val icx = selPivotX + (img.centerX - selPivotX) * selScaleX + selDx
            val icy = selPivotY + (img.centerY - selPivotY) * selScaleY + selDy
            val preview = img.copy(
                x = icx - iw * 0.5f,
                y = icy - ih * 0.5f,
                width = iw,
                height = ih,
                rotationDeg = img.rotationDeg + selAngleDeg,
            )
            overlay.previewImage = preview
            overlay.hiddenImageId = img.id
            overlay.selectionRotationDeg = preview.rotationDeg
        } else {
            overlay.previewImage = null
            overlay.hiddenImageId = -1L
            overlay.selectionRotationDeg = selAngleDeg
        }

        if (selOrigStrokes.isNotEmpty()) {
            overlay.hiddenStrokeIds = selOrigStrokes.mapTo(HashSet(selOrigStrokes.size)) { it.id }
            overlay.previewStrokes = selOrigStrokes.map {
                it.transformed(
                    newId = it.id,
                    newZ = it.z,
                    dx = selDx,
                    dy = selDy,
                    scaleX = selScaleX,
                    scaleY = selScaleY,
                    pivotX = selPivotX,
                    pivotY = selPivotY,
                    angleRad = angleRad,
                )
            }
        } else {
            overlay.hiddenStrokeIds = emptySet()
            overlay.previewStrokes = null
        }
    }

    /** Aplica a transformação pendente da seleção no modelo e histórico. */
    private fun commitActiveSelectionTransform() {
        val d = doc ?: return
        if (!hasActiveSelection) return
        val moved = abs(selDx) > 0.2f || abs(selDy) > 0.2f ||
            abs(selScaleX - 1f) > 0.005f || abs(selScaleY - 1f) > 0.005f || abs(selAngleDeg) > 0.2f
        if (!moved) return

        val page = d.pages.getOrNull(selPage) ?: return
        val angleRad = Math.toRadians(selAngleDeg.toDouble()).toFloat()

        val newStrokes = selOrigStrokes.map {
            it.transformed(
                newId = page.model.newId(),
                newZ = it.z,
                dx = selDx,
                dy = selDy,
                scaleX = selScaleX,
                scaleY = selScaleY,
                pivotX = selPivotX,
                pivotY = selPivotY,
                angleRad = angleRad,
            )
        }
        val origImg = selOrigImage
        val newImg = origImg?.let { img ->
            val iw = max(30f, img.width * abs(selScaleX))
            val ih = max(30f, img.height * abs(selScaleY))
            val icx = selPivotX + (img.centerX - selPivotX) * selScaleX + selDx
            val icy = selPivotY + (img.centerY - selPivotY) * selScaleY + selDy
            img.copy(
                id = page.model.newId(),
                x = icx - iw * 0.5f,
                y = icy - ih * 0.5f,
                width = iw,
                height = ih,
                rotationDeg = (img.rotationDeg + selAngleDeg) % 360f,
            )
        }

        val edit = Edit(
            removed = selOrigStrokes,
            added = newStrokes,
            removedImages = listOfNotNull(origImg),
            addedImages = listOfNotNull(newImg),
        )
        page.model.apply(edit)
        selOrigStrokes.forEach { d.removed.add(gid(selPage, it.id)) }
        page.publish()
        d.changed(selPage, edit.bounds())
        history.push(listOf(PageEdit(selPage, edit)))
        page.store?.record(edit)
        page.dirty = true
        scene.invalidateInkCache()
        contentChanged()
        notifyHistory()

        // Atualiza a seleção para apontar aos novos elementos transformados!
        setSelection(selPage, newStrokes, newImg)
    }

    fun deleteSelection() {
        val d = doc ?: return
        if (!hasActiveSelection) return
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return
        val edit = Edit(
            removed = selOrigStrokes,
            added = emptyList(),
            removedImages = listOfNotNull(selOrigImage),
            addedImages = emptyList(),
        )
        page.model.apply(edit)
        selOrigStrokes.forEach { d.removed.add(gid(pIdx, it.id)) }
        page.publish()
        d.changed(pIdx, edit.bounds())
        history.push(listOf(PageEdit(pIdx, edit)))
        page.store?.record(edit)
        page.dirty = true
        clearSelection()
        contentChanged()
        notifyHistory()
        invalidate()
    }

    fun duplicateSelection() {
        val d = doc ?: return
        if (!hasActiveSelection) return
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return
        val offset = 45f
        val dupStrokes = selOrigStrokes.map {
            it.transformed(newId = page.model.newId(), newZ = page.model.newZ(), dx = offset, dy = offset)
        }
        val dupImg = selOrigImage?.let {
            it.copy(id = page.model.newId(), z = page.model.newZ(), x = it.x + offset, y = it.y + offset)
        }
        val edit = Edit(emptyList(), dupStrokes, emptyList(), listOfNotNull(dupImg))
        page.model.apply(edit)
        page.publish()
        d.changed(pIdx, edit.bounds())
        history.push(listOf(PageEdit(pIdx, edit)))
        page.store?.record(edit)
        page.dirty = true
        scene.invalidateInkCache()
        contentChanged()
        notifyHistory()
        setSelection(pIdx, dupStrokes, dupImg)
    }

    fun recolorSelection(newColor: Int) {
        val d = doc ?: return
        if (!hasActiveSelection || selOrigStrokes.isEmpty()) return
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return
        val updated = selOrigStrokes.map { st ->
            val alpha = st.style.color and 0xFF000000.toInt()
            st.transformed(newId = page.model.newId(), newZ = st.z, newColor = alpha or (newColor and 0xFFFFFF))
        }
        val edit = Edit(selOrigStrokes, updated)
        page.model.apply(edit)
        selOrigStrokes.forEach { d.removed.add(gid(pIdx, it.id)) }
        page.publish()
        d.changed(pIdx, edit.bounds())
        history.push(listOf(PageEdit(pIdx, edit)))
        page.store?.record(edit)
        page.dirty = true
        scene.invalidateInkCache()
        contentChanged()
        notifyHistory()
        setSelection(pIdx, updated, selOrigImage)
    }

    /** Traz os itens selecionados para o topo da pilha de camadas (frente). */
    fun bringSelectionToFront() {
        val d = doc ?: return
        if (!hasActiveSelection) return
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return
        val updatedStrokes = selOrigStrokes.map { st ->
            st.transformed(newId = page.model.newId(), newZ = page.model.newZ())
        }
        val updatedImg = selOrigImage?.let { img ->
            img.copy(id = page.model.newId(), z = page.model.newZ())
        }
        applySelectionReplacement(pIdx, updatedStrokes, updatedImg)
    }

    /** Envia os itens selecionados para o fundo da pilha de camadas (atrás dos demais traços/imagens). */
    fun sendSelectionToBack() {
        val d = doc ?: return
        if (!hasActiveSelection) return
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return
        var zCursor = page.model.minZ() - selOrigStrokes.size
        val updatedImg = selOrigImage?.let { img ->
            img.copy(id = page.model.newId(), z = zCursor++)
        }
        val updatedStrokes = selOrigStrokes.map { st ->
            st.transformed(newId = page.model.newId(), newZ = zCursor++)
        }
        applySelectionReplacement(pIdx, updatedStrokes, updatedImg)
    }

    /** Espelha horizontalmente os itens selecionados em torno do centro. */
    fun flipSelectionHorizontal() {
        val d = doc ?: return
        if (!hasActiveSelection) return
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return
        val ob = selOrigBox ?: return
        val cx = (ob.left + ob.right) * 0.5f
        val cy = (ob.top + ob.bottom) * 0.5f
        val updatedStrokes = selOrigStrokes.map { st ->
            st.transformed(newId = page.model.newId(), newZ = st.z, scaleX = -1f, scaleY = 1f, pivotX = cx, pivotY = cy)
        }
        val updatedImg = selOrigImage?.let { img ->
            img.copy(id = page.model.newId(), rotationDeg = (-img.rotationDeg) % 360f)
        }
        applySelectionReplacement(pIdx, updatedStrokes, updatedImg)
    }

    /** Gira a seleção em +90° em torno do seu centro. */
    fun rotateSelection90() {
        val d = doc ?: return
        if (!hasActiveSelection) return
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return
        val ob = selOrigBox ?: return
        val cx = (ob.left + ob.right) * 0.5f
        val cy = (ob.top + ob.bottom) * 0.5f
        val rad90 = (Math.PI / 2.0).toFloat()
        val updatedStrokes = selOrigStrokes.map { st ->
            st.transformed(newId = page.model.newId(), newZ = st.z, pivotX = cx, pivotY = cy, angleRad = rad90)
        }
        val updatedImg = selOrigImage?.let { img ->
            img.copy(id = page.model.newId(), rotationDeg = (img.rotationDeg + 90f) % 360f)
        }
        applySelectionReplacement(pIdx, updatedStrokes, updatedImg)
    }

    /** Converte um traço selecionado pelo laço na forma geométrica limpa correspondente. */
    fun snapSelectionToShape(): Boolean {
        val d = doc ?: return false
        if (!hasActiveSelection || selOrigStrokes.size != 1) return false
        val st = selOrigStrokes[0]
        val polylines = ShapeRecognizer.recognize(st.xs, st.ys, st.size) ?: return false
        val pIdx = selPage
        val page = d.pages.getOrNull(pIdx) ?: return false
        val now = System.currentTimeMillis()
        val snapped = polylines.filter { it.size >= 4 }.map { pl ->
            val n = pl.size / 2
            Stroke(
                page.model.newId(), st.z, st.style,
                FloatArray(n) { pl[2 * it] }, FloatArray(n) { pl[2 * it + 1] },
                FloatArray(n) { 0.6f }, IntArray(n), now,
            )
        }
        if (snapped.isEmpty()) return false
        applySelectionReplacement(pIdx, snapped, selOrigImage)
        return true
    }

    /** Copia a seleção atual para a área de transferência interna (permite colar em outra página!). */
    fun copySelection() {
        if (!hasActiveSelection) return
        clipStrokes = selOrigStrokes
        clipImage = selOrigImage
        listener?.onClipboardChanged(hasClipboardContent)
    }

    /** Cola o conteúdo copiado no centro visível da página atual e já o seleciona. */
    fun pasteClipboard() {
        val d = doc ?: return
        if (!hasClipboardContent) return
        val targetPage = currentPage
        val page = d.pages.getOrNull(targetPage) ?: return
        if (!page.loaded) return

        var srcBox: Box? = clipImage?.bounds
        for (s in clipStrokes) srcBox = srcBox?.union(s.bounds) ?: s.bounds
        val ob = srcBox ?: return
        val srcCx = (ob.left + ob.right) * 0.5f
        val srcCy = (ob.top + ob.bottom) * 0.5f

        val rect = d.layout.rects[targetPage]
        val vis = viewport.visibleDoc()
        val dstCxDoc = ((maxOf(vis.left, rect.left) + minOf(vis.right, rect.right)) * 0.5f).coerceIn(rect.left + 80f, rect.right - 80f)
        val dstCyDoc = ((maxOf(vis.top, rect.top) + minOf(vis.bottom, rect.bottom)) * 0.5f).coerceIn(rect.top + 80f, rect.bottom - 80f)
        val dx = (dstCxDoc - rect.left) - srcCx + 25f
        val dy = (dstCyDoc - rect.top) - srcCy + 25f

        val pastedStrokes = clipStrokes.map {
            it.transformed(newId = page.model.newId(), newZ = page.model.newZ(), dx = dx, dy = dy)
        }
        val pastedImg = clipImage?.let {
            it.copy(
                id = page.model.newId(),
                z = page.model.newZ(),
                x = (it.x + dx).coerceIn(10f, max(10f, page.spec.width - it.width - 10f)),
                y = (it.y + dy).coerceIn(10f, max(10f, page.spec.height - it.height - 10f)),
            )
        }
        val edit = Edit(emptyList(), pastedStrokes, emptyList(), listOfNotNull(pastedImg))
        page.model.apply(edit)
        page.publish()
        d.changed(targetPage, edit.bounds())
        history.push(listOf(PageEdit(targetPage, edit)))
        page.store?.record(edit)
        page.dirty = true
        scene.invalidateInkCache()
        contentChanged()
        notifyHistory()
        setSelection(targetPage, pastedStrokes, pastedImg)
    }

    private fun applySelectionReplacement(pIdx: Int, newStrokes: List<Stroke>, newImg: PageImage?) {
        val d = doc ?: return
        val page = d.pages.getOrNull(pIdx) ?: return
        val edit = Edit(selOrigStrokes, newStrokes, listOfNotNull(selOrigImage), listOfNotNull(newImg))
        page.model.apply(edit)
        selOrigStrokes.forEach { d.removed.add(gid(pIdx, it.id)) }
        page.publish()
        d.changed(pIdx, edit.bounds())
        history.push(listOf(PageEdit(pIdx, edit)))
        page.store?.record(edit)
        page.dirty = true
        scene.invalidateInkCache()
        contentChanged()
        notifyHistory()
        setSelection(pIdx, newStrokes, newImg)
    }

    // ================================================================== consultas de página / persistência

    val currentPage: Int
        get() {
            val d = doc ?: return 0
            val v = viewport.visibleDoc()
            return d.layout.nearestPage((v.top + v.bottom) / 2f).coerceAtLeast(0)
        }

    fun saveNow() {
        removeCallbacks(autoSave)
        val d = doc ?: return
        for (p in d.pages) {
            if (!p.dirty || !p.loaded) continue
            p.dirty = false
            p.store?.saveSnapshot(p.model.all(), p.model.allImages())
        }
    }

    fun closeDocument() {
        clearSelection()
        when (mode) {
            Mode.PEN, Mode.FINGER_DRAW -> endStrokeCancel()
            Mode.PEN_ERASE, Mode.FINGER_ERASE -> endErase(commit = true)
            else -> Unit
        }
        mode = Mode.NONE
        stopAnimations()
        saveNow()
        doc?.pages?.forEach { it.store?.close() }
        engine?.shutdown()
        val src = pdf
        if (src != null) io.execute { src.close() }
        scene.doc = null
        scene.engine = null
        scene.invalidateInkCache()
        doc = null; engine = null; pdf = null
        loadToken++
    }

    fun exportSnapshot(): List<List<Stroke>> = doc?.pages?.map { it.snapshot } ?: emptyList()

    fun exportImagesSnapshot(): List<List<PageImage>> = doc?.pages?.map { it.images } ?: emptyList()

    val strokeCount: Int get() = doc?.pages?.sumOf { it.snapshot.size } ?: 0

    // ================================================================== histórico

    fun undo() {
        if (mode == Mode.PEN || mode == Mode.PEN_ERASE || mode == Mode.FINGER_DRAW || mode == Mode.FINGER_ERASE) return
        clearSelection()
        val op = history.undo() ?: return
        applyEdits(op)
    }

    fun redo() {
        if (mode == Mode.PEN || mode == Mode.PEN_ERASE || mode == Mode.FINGER_DRAW || mode == Mode.FINGER_ERASE) return
        clearSelection()
        val op = history.redo() ?: return
        applyEdits(op)
    }

    private fun applyEdits(op: List<PageEdit>) {
        val d = doc ?: return
        var dirtyDoc: Box? = null
        var touchedImages = false
        for (pe in op) {
            val p = d.pages.getOrNull(pe.page) ?: continue
            p.model.apply(pe.edit)
            pe.edit.removed.forEach { d.removed.add(gid(pe.page, it.id)) }
            if (pe.edit.removedImages.isNotEmpty() || pe.edit.addedImages.isNotEmpty()) touchedImages = true
            p.publish()
            p.store?.record(pe.edit)
            p.dirty = true
            val eb = pe.edit.bounds()
            d.changed(pe.page, eb)
            if (eb != null) {
                val r = d.layout.rects[pe.page]
                val db = Box(eb.left + r.left, eb.top + r.top, eb.right + r.left, eb.bottom + r.top)
                dirtyDoc = dirtyDoc?.union(db) ?: db
            } else {
                dirtyDoc = d.layout.rects[pe.page]
            }
        }
        if (!touchedImages && dirtyDoc != null) scene.invalidateDocRegion(dirtyDoc) else scene.invalidateInkCache()
        contentChanged()
        notifyHistory()
        invalidate()
    }

    private fun contentChanged() {
        listener?.onContentChanged()
        removeCallbacks(autoSave)
        postDelayed(autoSave, 4000)
    }

    private fun notifyHistory() = listener?.onHistoryChanged(history.canUndo, history.canRedo)

    fun requestFrame() {
        reportViewportState()
        postInvalidateOnAnimation()
    }

    private fun reportViewportState() {
        if (doc == null || !viewport.hasSize) return
        val page = currentPage
        if (page != lastReportedPage) {
            lastReportedPage = page
            listener?.onPageChanged(page)
        }
        val zp = viewport.zoomPercent
        val fit = viewport.isFittedWidth
        if (zp != lastReportedZoom || fit != lastReportedFitted) {
            lastReportedZoom = zp
            lastReportedFitted = fit
            listener?.onZoomChanged(zp, fit)
        }
    }

    // ================================================================== entrada

    private fun isStylus(e: MotionEvent, i: Int): Boolean {
        if (i !in 0 until e.pointerCount) return false
        val t = e.getToolType(i)
        if (t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER) return true
        val fromStylusSource = (e.source and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS
        return fromStylusSource && t != MotionEvent.TOOL_TYPE_FINGER
    }

    private fun nonStylusCount(e: MotionEvent): Int {
        var n = 0
        for (k in 0 until e.pointerCount) if (!isStylus(e, k)) n++
        return n
    }

    private fun hasValidMultiFingerGesture(e: MotionEvent): Boolean {
        var firstX = Float.NaN; var firstY = Float.NaN
        var maxSep = 0f
        var count = 0
        for (k in 0 until e.pointerCount) {
            if (isStylus(e, k)) continue
            val x = e.getX(k); val y = e.getY(k)
            if (count == 0) {
                firstX = x; firstY = y
            } else {
                maxSep = maxOf(maxSep, hypot(x - firstX, y - firstY))
            }
            count++
        }
        return count >= 2 && maxSep >= minPinchSeparation
    }

    private fun toolName(t: Int) = when (t) {
        MotionEvent.TOOL_TYPE_STYLUS -> "caneta"
        MotionEvent.TOOL_TYPE_ERASER -> "borracha da caneta"
        MotionEvent.TOOL_TYPE_FINGER -> "dedo"
        MotionEvent.TOOL_TYPE_MOUSE -> "mouse"
        else -> "desconhecido"
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (isStylus(e, 0)) {
            lastStylusHover = e.eventTime
            markStylusUsed()
            stats.lastToolType = toolName(e.getToolType(0)) + " (pairando)"
            stats.lastButtons = e.buttonState
            if (e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) onPenButtonPress()
            return true
        }
        return super.onHoverEvent(e)
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && isStylus(e, 0)) {
            onPenButtonPress(); return true
        }
        if (e.actionMasked == MotionEvent.ACTION_SCROLL && doc != null) {
            stopAnimations()
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val h = e.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if ((e.metaState and KeyEvent.META_CTRL_ON) != 0) {
                viewport.zoomAround(if (v > 0) 1.12f else 1f / 1.12f, e.x, e.y)
            } else {
                viewport.panBy(-h * 120f, v * 120f)
            }
            markNavigating()
            reportViewportState()
            invalidate()
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    private fun onPenButtonPress() {
        if (settings.penButton == PenButtonAction.TOGGLE_ERASER) listener?.onToggleEraserRequested()
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isStylusKey = code == KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY || code == KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY ||
            code == KeyEvent.KEYCODE_STYLUS_BUTTON_TERTIARY || code == KeyEvent.KEYCODE_STYLUS_BUTTON_TAIL
        if (event.action == KeyEvent.ACTION_DOWN) stats.lastKey = KeyEvent.keyCodeToString(code)
        if (isStylusKey) {
            when (settings.penButton) {
                PenButtonAction.ERASE_WHILE_HELD -> eraseKeyHeld = event.action == KeyEvent.ACTION_DOWN
                PenButtonAction.TOGGLE_ERASER -> if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) listener?.onToggleEraserRequested()
                PenButtonAction.NONE -> return false
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_FORWARD_DEL || code == KeyEvent.KEYCODE_DEL) && hasActiveSelection) {
            deleteSelection(); return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.isCtrlPressed) {
            when (code) {
                KeyEvent.KEYCODE_Z -> { if (event.isShiftPressed) redo() else undo(); return true }
                KeyEvent.KEYCODE_Y -> { redo(); return true }
                KeyEvent.KEYCODE_D -> if (hasActiveSelection) { duplicateSelection(); return true }
                KeyEvent.KEYCODE_0 -> { resetZoomToFit(); return true }
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN && doc != null) {
            when (code) {
                KeyEvent.KEYCODE_PAGE_DOWN -> { viewport.panBy(0f, -viewport.viewH * 0.85f); scene.invalidateInkCache(); requestFrame(); return true }
                KeyEvent.KEYCODE_PAGE_UP -> { viewport.panBy(0f, viewport.viewH * 0.85f); scene.invalidateInkCache(); requestFrame(); return true }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        stats.touches++
        if (doc == null) return true
        try {
            handleTouch(e)
        } catch (t: Throwable) {
            stats.reportError("entrada", t)
            clearLiveOverlays()
            mode = Mode.NONE
            builder = null
            stylusDown = false
            invalidate()
        }
        return true
    }

    private fun handleTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(e)
            MotionEvent.ACTION_POINTER_DOWN -> onPointerDown(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> onMove(e)
            MotionEvent.ACTION_POINTER_UP -> onPointerUp(e, e.actionIndex)
            MotionEvent.ACTION_UP -> onUp(e)
            MotionEvent.ACTION_CANCEL -> onCancel()
            MotionEvent.ACTION_BUTTON_PRESS -> if (isStylus(e, 0)) onPenButtonPress()
        }
    }

    private fun onDown(e: MotionEvent) {
        stopAnimations()
        gestureStart = e.eventTime
        downTime = e.eventTime
        maxPointers = 1
        gPrevCount = 0
        gMoved = 0f
        velocity?.recycle()
        velocity = null
        stats.lastToolType = toolName(e.getToolType(0))

        // 0) Se há uma caixa de seleção visível (de Forma, Imagem ou Laço), alças funcionam tanto com caneta quanto com dedo!
        if (hasActiveSelection && tryBeginSelectionHandle(e.x, e.y, e.getPointerId(0), isStylus(e, 0))) {
            return
        }

        // 1) Caneta tem prioridade imediata.
        if (isStylus(e, 0)) {
            startPen(e, 0)
            return
        }

        activePointerId = e.getPointerId(0)
        downX = e.x; downY = e.y
        velocity = VelocityTracker.obtain().also { it.addMovement(e) }

        // 2) Se a ferramenta ativa é Seleção/Laço ou Imagem, até o toque de 1 dedo pode selecionar uma imagem direto!
        if (tool is ToolSelection.Image || tool is ToolSelection.Select) {
            if (trySelectObjectAt(e.x, e.y, onlyImages = tool is ToolSelection.Image)) {
                tryBeginSelectionHandle(e.x, e.y, activePointerId, false)
                return
            }
        }

        // 3) Escrita com 1 dedo ativada pelo botão da barra.
        if (settings.fingerDrawEnabled) {
            startFingerTool(e, 0)
            return
        }

        // 4) Padrão GoodNotes: 1 dedo rola (com proteção de palma que nunca trava os 2 dedos!).
        if (rejectSingleFingerAsPalm(e, 0)) {
            mode = Mode.PALM_HOLD
            stats.palmRejected++
            return
        }
        mode = Mode.FINGER_PENDING
    }

    private fun startFingerTool(e: MotionEvent, i: Int) {
        if (Build.VERSION.SDK_INT >= 30) requestUnbufferedDispatch(e)
        when (val t = tool) {
            is ToolSelection.Eraser -> { clearSelection(); mode = Mode.FINGER_ERASE; beginErase(e.getX(i), e.getY(i), finger = true) }
            is ToolSelection.Laser -> { clearSelection(); mode = Mode.LASER; laserBegin(e.getX(i), e.getY(i)) }
            is ToolSelection.Shape -> { clearSelection(); mode = if (beginShapeDrag(e, i)) Mode.SHAPE_DRAG else Mode.PAN }
            is ToolSelection.Select -> { clearSelection(); mode = if (beginLasso(e.getX(i), e.getY(i), t.rectangular)) Mode.LASSO_DRAW else Mode.PAN }
            is ToolSelection.Image -> {
                if (!trySelectObjectAt(e.getX(i), e.getY(i), onlyImages = true)) {
                    clearSelection()
                    listener?.onRequestPickImage()
                }
                mode = Mode.IGNORE
            }
            is ToolSelection.Pen -> { clearSelection(); mode = if (beginStroke(e, i)) Mode.FINGER_DRAW else Mode.PAN }
        }
    }

    private fun onPointerDown(e: MotionEvent, i: Int) {
        maxPointers = maxOf(maxPointers, e.pointerCount)
        velocity?.addMovement(e)

        if (isStylus(e, i)) {
            abortFingerForStylus()
            if (hasActiveSelection && tryBeginSelectionHandle(e.getX(i), e.getY(i), e.getPointerId(i), true)) return
            startPen(e, i)
            return
        }

        if (stylusDown || mode == Mode.PEN || mode == Mode.PEN_ERASE) return

        // Dois dedos sem caneta encostada -> SEMPRE promove para Zoom/Pan!
        if (nonStylusCount(e) >= 2) {
            when (mode) {
                Mode.FINGER_DRAW -> {
                    if (e.eventTime - downTime < 220 && strokeScreenLen < 18f * density) {
                        endStrokeCancel()
                        enterMultiFingerGesture(e)
                    }
                }
                Mode.FINGER_ERASE -> {
                    val keep = e.eventTime - downTime > 260
                    endErase(commit = keep)
                    enterMultiFingerGesture(e)
                }
                Mode.SHAPE_DRAG -> {
                    cancelShapeDrag()
                    enterMultiFingerGesture(e)
                }
                Mode.LASSO_DRAW -> {
                    cancelLasso()
                    enterMultiFingerGesture(e)
                }
                Mode.SELECTION_TRANSFORM -> {
                    resetSelectionTransformVars()
                    syncSelectionOverlay()
                    enterMultiFingerGesture(e)
                }
                Mode.LASER -> enterMultiFingerGesture(e)
                Mode.PALM_HOLD, Mode.IGNORE, Mode.FINGER_PENDING, Mode.PAN, Mode.NONE, Mode.GESTURE -> {
                    if (hasValidMultiFingerGesture(e) || mode == Mode.PAN || mode == Mode.FINGER_PENDING || mode == Mode.GESTURE) {
                        enterMultiFingerGesture(e)
                    }
                }
                else -> Unit
            }
        }
    }

    private fun enterMultiFingerGesture(e: MotionEvent) {
        if (mode != Mode.GESTURE) gestureStart = e.eventTime
        mode = Mode.GESTURE
        gPrevCount = 0
        if (velocity == null) velocity = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    private fun onMove(e: MotionEvent) {
        when (mode) {
            Mode.PEN, Mode.FINGER_DRAW -> {
                val i = e.findPointerIndex(activePointerId)
                if (i < 0) return
                val sx = e.getX(i); val sy = e.getY(i)
                if (shapeOverride != null) {
                    if (snappedFromEndpoints) {
                        val p = toPage(sx, sy, strokePage, coordScratch)
                        shapeEndX = p[0]; shapeEndY = p[1]
                        val updated = ShapeFactory.build(snappedShapeKind, shapeStartX, shapeStartY, shapeEndX, shapeEndY)
                        shapeOverride = updated
                        overlay.shapePolylines = updated
                        invalidate()
                    }
                    return
                }
                addSamples(e, i)
                if (mode == Mode.PEN) predictor?.record(e)
                trackHold(sx, sy)
                updateLiveStrokeOverlay(e)
                invalidate()
            }
            Mode.SELECTION_TRANSFORM -> {
                val i = e.findPointerIndex(activePointerId); if (i < 0) return
                moveSelectionTransform(e.getX(i), e.getY(i))
            }
            Mode.LASSO_DRAW -> {
                val i = e.findPointerIndex(activePointerId); if (i < 0) return
                moveLasso(e.getX(i), e.getY(i))
            }
            Mode.LASER -> {
                val i = e.findPointerIndex(activePointerId); if (i < 0) return
                for (h in 0 until e.historySize) laserAppend(e.getHistoricalX(i, h), e.getHistoricalY(i, h))
                laserAppend(e.getX(i), e.getY(i))
            }
            Mode.SHAPE_DRAG -> {
                val i = e.findPointerIndex(activePointerId); if (i < 0) return
                moveShapeDrag(e.getX(i), e.getY(i))
            }
            Mode.PEN_ERASE, Mode.FINGER_ERASE -> {
                val i = e.findPointerIndex(activePointerId); if (i < 0) return
                if (mode == Mode.FINGER_ERASE && !settings.fingerDrawEnabled && rejectBySize(e, i)) {
                    endErase(commit = false); mode = Mode.PALM_HOLD; stats.palmRejected++; return
                }
                for (h in 0 until e.historySize) moveErase(e.getHistoricalX(i, h), e.getHistoricalY(i, h), false)
                moveErase(e.getX(i), e.getY(i), true)
            }
            Mode.PALM_HOLD -> {
                if (!stylusDown && hasValidMultiFingerGesture(e)) {
                    enterMultiFingerGesture(e)
                    trackGesture(e)
                }
            }
            Mode.FINGER_PENDING -> {
                velocity?.addMovement(e)
                if (!stylusDown && hasValidMultiFingerGesture(e)) {
                    enterMultiFingerGesture(e)
                    trackGesture(e)
                    return
                }
                val i = e.findPointerIndex(activePointerId); if (i < 0) return
                if (rejectBySize(e, i)) { mode = Mode.PALM_HOLD; stats.palmRejected++; return }
                if (hypot(e.getX(i) - downX, e.getY(i) - downY) < touchSlop) return
                val eraseIt = when (settings.fingerMode) {
                    FingerMode.ERASE -> true
                    FingerMode.NAVIGATE -> false
                    FingerMode.SMART -> inkNear(downX, downY)
                }
                if (eraseIt) {
                    mode = Mode.FINGER_ERASE
                    beginErase(downX, downY, finger = true)
                    moveErase(e.getX(i), e.getY(i), true)
                } else {
                    mode = Mode.PAN
                    gPrevCount = 0
                    trackGesture(e)
                }
            }
            Mode.PAN, Mode.GESTURE -> {
                velocity?.addMovement(e)
                trackGesture(e)
            }
            Mode.NONE, Mode.IGNORE -> {
                if (!stylusDown && hasValidMultiFingerGesture(e)) {
                    enterMultiFingerGesture(e)
                    trackGesture(e)
                }
            }
        }
    }

    private fun onPointerUp(e: MotionEvent, i: Int) {
        val id = e.getPointerId(i)
        velocity?.addMovement(e)
        when (mode) {
            Mode.PEN -> if (id == activePointerId) { endStroke(e, i); stylusLifted(e); mode = Mode.IGNORE }
            Mode.SELECTION_TRANSFORM -> if (id == activePointerId) { commitActiveSelectionTransform(); if (isStylus(e, i)) stylusLifted(e); mode = Mode.IGNORE }
            Mode.LASSO_DRAW -> if (id == activePointerId) { finishLasso(); if (isStylus(e, i)) stylusLifted(e); mode = Mode.IGNORE }
            Mode.LASER -> if (id == activePointerId) { laserEnd(); if (isStylus(e, i)) stylusLifted(e); mode = Mode.IGNORE }
            Mode.SHAPE_DRAG -> if (id == activePointerId) { endShapeDrag(); if (isStylus(e, i)) stylusLifted(e); mode = Mode.IGNORE }
            Mode.PEN_ERASE -> if (id == activePointerId) { endErase(commit = true); stylusLifted(e); mode = Mode.IGNORE }
            Mode.GESTURE, Mode.PAN -> {
                gPrevCount = 0
                val remaining = nonStylusCount(e) - (if (!isStylus(e, i)) 1 else 0)
                if (mode == Mode.GESTURE && remaining < 2) gPrevCount = -1
            }
            else -> if (id == activePointerId && isStylus(e, i)) stylusLifted(e)
        }
    }

    private fun onUp(e: MotionEvent) {
        val canceled = Build.VERSION.SDK_INT >= 33 && (e.flags and MotionEvent.FLAG_CANCELED) != 0
        velocity?.addMovement(e)
        when (mode) {
            Mode.PEN -> { endStroke(e, 0); stylusLifted(e) }
            Mode.PEN_ERASE -> { endErase(commit = true); stylusLifted(e) }
            Mode.FINGER_DRAW -> if (canceled) endStrokeCancel() else endStroke(e, 0)
            Mode.FINGER_ERASE -> endErase(commit = !canceled)
            Mode.SELECTION_TRANSFORM -> {
                if (canceled) { resetSelectionTransformVars(); syncSelectionOverlay() } else commitActiveSelectionTransform()
                if (isStylus(e, 0)) stylusLifted(e)
            }
            Mode.LASSO_DRAW -> {
                if (canceled) cancelLasso() else finishLasso()
                if (isStylus(e, 0)) stylusLifted(e)
            }
            Mode.LASER -> { laserEnd(); if (isStylus(e, 0)) stylusLifted(e) }
            Mode.SHAPE_DRAG -> { if (canceled) cancelShapeDrag() else endShapeDrag(); if (isStylus(e, 0)) stylusLifted(e) }
            Mode.FINGER_PENDING -> {
                if (!canceled && !settings.fingerDrawEnabled && maxPointers == 1 && e.eventTime - downTime < 260) {
                    if (hasActiveSelection) clearSelection() else handleSingleFingerTap(e.x, e.y, e.eventTime)
                }
            }
            Mode.PAN -> {
                startFling(e)
                if (scroller.isFinished) scheduleNavigationSettle()
            }
            Mode.GESTURE -> {
                val quick = e.eventTime - gestureStart < 280 && gMoved < touchSlop * 2.2f
                if (settings.twoFingerTapUndo && quick && !canceled) {
                    mode = Mode.NONE
                    scheduleNavigationSettle()
                    if (maxPointers == 2) undo() else if (maxPointers == 3) redo()
                } else {
                    scheduleNavigationSettle()
                }
            }
            else -> if (isStylus(e, 0)) stylusLifted(e)
        }
        velocity?.recycle()
        velocity = null
        mode = Mode.NONE
        activePointerId = -1
    }

    private fun onCancel() {
        when (mode) {
            Mode.PEN -> {
                val b = builder
                if (b != null && b.count >= 3) commitStrokeBuilder(b) else endStrokeCancel()
            }
            Mode.FINGER_DRAW -> endStrokeCancel()
            Mode.PEN_ERASE -> endErase(commit = true)
            Mode.FINGER_ERASE -> endErase(commit = false)
            Mode.SHAPE_DRAG -> cancelShapeDrag()
            Mode.LASSO_DRAW -> cancelLasso()
            Mode.SELECTION_TRANSFORM -> { resetSelectionTransformVars(); syncSelectionOverlay() }
            else -> Unit
        }
        if (navigating) scheduleNavigationSettle()
        velocity?.recycle()
        velocity = null
        stylusDown = false
        activePointerId = -1
        mode = Mode.NONE
        invalidate()
    }

    private fun handleSingleFingerTap(x: Float, y: Float, eventTime: Long) {
        if (eventTime - lastSingleTapTime <= 300L && hypot(x - lastSingleTapX, y - lastSingleTapY) <= doubleTapDist) {
            lastSingleTapTime = -10_000L
            if (!viewport.isFittedWidth) {
                resetZoomToFit()
            } else {
                val targetScale = viewport.fitScale * 2.2f
                val docPt = viewport.toDoc(x, y, coordScratch)
                val targetTx = x - docPt[0] * targetScale
                val targetTy = y - docPt[1] * targetScale
                animateZoomTo(targetScale, targetTx, targetTy)
            }
        } else {
            lastSingleTapTime = eventTime
            lastSingleTapX = x
            lastSingleTapY = y
        }
    }

    private fun abortFingerForStylus() {
        when (mode) {
            Mode.FINGER_ERASE -> endErase(commit = false)
            Mode.FINGER_DRAW -> endStrokeCancel()
            Mode.SHAPE_DRAG -> cancelShapeDrag()
            Mode.LASSO_DRAW -> cancelLasso()
            else -> Unit
        }
        stopAnimations()
        if (navigating) {
            navigating = false
            removeCallbacks(settleNavigation)
        }
    }

    private fun stylusLifted(e: MotionEvent) {
        stylusDown = false
        lastStylusUp = e.eventTime
    }

    private fun clearLiveOverlays() {
        overlay.activeStroke = false
        overlay.shapePolylines = null
        overlay.cursorVisible = false
        overlay.lassoCount = 0
        overlay.laserTrails = emptyList()
    }

    // ------------------------------------------------------------ rejeição de palma

    private fun palmPx(): Float = settings.palmSizeMm * resources.displayMetrics.xdpi / 25.4f

    private fun rejectBySize(e: MotionEvent, i: Int): Boolean =
        settings.palmRejection && e.getTouchMajor(i) > palmPx()

    private fun rejectSingleFingerAsPalm(e: MotionEvent, i: Int): Boolean {
        if (!settings.palmRejection) return false
        if (stylusDown) return true
        val window = settings.palmWindowMs
        if (e.eventTime - lastStylusHover < window || e.eventTime - lastStylusUp < window) return true
        return rejectBySize(e, i)
    }

    // ------------------------------------------------------------ entrada da caneta

    private fun startPen(e: MotionEvent, i: Int) {
        markStylusUsed()
        stylusDown = true
        stopAnimations()
        if (navigating) {
            navigating = false
            removeCallbacks(settleNavigation)
        }
        activePointerId = e.getPointerId(i)
        stats.lastButtons = e.buttonState
        stats.lastToolType = toolName(e.getToolType(i))
        stats.resetSampling()
        if (Build.VERSION.SDK_INT >= 30) requestUnbufferedDispatch(e)

        val buttonHeld = (e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0
        val eraseByButton = settings.penButton == PenButtonAction.ERASE_WHILE_HELD && (buttonHeld || eraseKeyHeld)
        val sx = e.getX(i); val sy = e.getY(i)
        val t = tool
        if (e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER || eraseByButton || t is ToolSelection.Eraser) {
            clearSelection()
            mode = Mode.PEN_ERASE
            beginErase(sx, sy, finger = false)
        } else if (t is ToolSelection.Laser) {
            clearSelection()
            mode = Mode.LASER
            laserBegin(sx, sy)
        } else if (t is ToolSelection.Shape) {
            // Estava com uma forma selecionada e tocou fora dela -> solta e já desenha a nova forma!
            clearSelection()
            mode = if (beginShapeDrag(e, i)) Mode.SHAPE_DRAG else Mode.IGNORE
        } else if (t is ToolSelection.Select) {
            clearSelection()
            if (trySelectObjectAt(sx, sy, onlyImages = false)) {
                tryBeginSelectionHandle(sx, sy, activePointerId, true)
            } else {
                mode = if (beginLasso(sx, sy, t.rectangular)) Mode.LASSO_DRAW else Mode.IGNORE
            }
        } else if (t is ToolSelection.Image) {
            if (trySelectObjectAt(sx, sy, onlyImages = true)) {
                tryBeginSelectionHandle(sx, sy, activePointerId, true)
            } else {
                clearSelection()
                listener?.onRequestPickImage()
                mode = Mode.IGNORE
            }
        } else {
            clearSelection()
            mode = if (beginStroke(e, i)) Mode.PEN else Mode.IGNORE
        }
    }

    private fun pageFor(sx: Float, sy: Float): Int {
        val d = doc ?: return -1
        val p = viewport.toDoc(sx, sy, coordScratch)
        val i = d.layout.pageAt(p[0], p[1])
        return if (i >= 0) i else d.layout.nearestPage(p[1])
    }

    // ------------------------------------------------------------ manipulação de alças da Seleção e Laço

    private fun trySelectObjectAt(sx: Float, sy: Float, onlyImages: Boolean): Boolean {
        val d = doc ?: return false
        val pIdx = pageFor(sx, sy)
        val page = d.pages.getOrNull(pIdx) ?: return false
        val pt = toPage(sx, sy, pIdx, coordScratch)
        val px = pt[0]; val py = pt[1]

        // 1) Verifica se tocou numa imagem posicionada.
        val hitImg = page.model.topImageAt(px, py, margin = 12f / viewport.scale)
        if (hitImg != null) {
            setSelection(pIdx, emptyList(), hitImg)
            return true
        }
        if (onlyImages) return false

        // 2) Verifica se tocou diretamente sobre um traço / forma.
        val r = 22f / viewport.scale
        val hitStroke = page.model.query(Box(px - r, py - r, px + r, py + r))
            .lastOrNull { Eraser.hits(it, px, py, px, py, r) }
        if (hitStroke != null) {
            setSelection(pIdx, listOf(hitStroke), null)
            return true
        }
        return false
    }

    private fun tryBeginSelectionHandle(sx: Float, sy: Float, pointerId: Int, stylus: Boolean): Boolean {
        val d = doc ?: return false
        val ob = selOrigBox ?: return false
        val pageRect = d.layout.rects.getOrNull(selPage) ?: return false

        val sl = (pageRect.left + ob.left) * viewport.scale + viewport.tx
        val st = (pageRect.top + ob.top) * viewport.scale + viewport.ty
        val sr = (pageRect.left + ob.right) * viewport.scale + viewport.tx
        val sb = (pageRect.top + ob.bottom) * viewport.scale + viewport.ty
        val scx = (sl + sr) * 0.5f
        val scy = (st + sb) * 0.5f

        // Desfaz a rotação visual da caixa para testar alças com precisão mesmo em imagens giradas!
        val rotDeg = selOrigImage?.rotationDeg ?: 0f
        val rad = -Math.toRadians(rotDeg.toDouble())
        val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        val dx = sx - scx; val dy = sy - scy
        val ux = scx + dx * c - dy * s
        val uy = scy + dx * s + dy * c

        val hit = when {
            hypot(ux - scx, uy - (st - 34f)) <= handleHitRadiusPx -> HandleKind.ROTATE
            hypot(ux - sl, uy - st) <= handleHitRadiusPx -> HandleKind.TOP_LEFT
            hypot(ux - sr, uy - st) <= handleHitRadiusPx -> HandleKind.TOP_RIGHT
            hypot(ux - sr, uy - sb) <= handleHitRadiusPx -> HandleKind.BOTTOM_RIGHT
            hypot(ux - sl, uy - sb) <= handleHitRadiusPx -> HandleKind.BOTTOM_LEFT
            hypot(ux - scx, uy - st) <= handleHitRadiusPx * 0.85f -> HandleKind.TOP
            hypot(ux - sr, uy - scy) <= handleHitRadiusPx * 0.85f -> HandleKind.RIGHT
            hypot(ux - scx, uy - sb) <= handleHitRadiusPx * 0.85f -> HandleKind.BOTTOM
            hypot(ux - sl, uy - scy) <= handleHitRadiusPx * 0.85f -> HandleKind.LEFT
            ux in (sl - 10f)..(sr + 10f) && uy in (st - 10f)..(sb + 10f) -> HandleKind.MOVE
            else -> HandleKind.NONE
        }
        if (hit == HandleKind.NONE) return false

        activeHandle = hit
        activePointerId = pointerId
        if (stylus) {
            markStylusUsed()
            stylusDown = true
        }
        mode = Mode.SELECTION_TRANSFORM
        resetSelectionTransformVars()
        val p = toPage(sx, sy, selPage, coordScratch)
        selDragStartPageX = p[0]
        selDragStartPageY = p[1]
        selPivotX = (ob.left + ob.right) * 0.5f
        selPivotY = (ob.top + ob.bottom) * 0.5f
        selStartPointerAngle = Math.toDegrees(atan2((p[1] - selPivotY).toDouble(), (p[0] - selPivotX).toDouble())).toFloat()
        return true
    }

    private fun moveSelectionTransform(sx: Float, sy: Float) {
        val ob = selOrigBox ?: return
        val p = toPage(sx, sy, selPage, coordScratch)
        val px = p[0]; val py = p[1]
        val halfW = max(ob.width * 0.5f, 10f)
        val halfH = max(ob.height * 0.5f, 10f)

        when (activeHandle) {
            HandleKind.MOVE -> {
                selDx = px - selDragStartPageX
                selDy = py - selDragStartPageY
            }
            HandleKind.ROTATE -> {
                val curAng = Math.toDegrees(atan2((py - selPivotY).toDouble(), (px - selPivotX).toDouble())).toFloat()
                var delta = curAng - selStartPointerAngle
                while (delta > 180f) delta -= 360f
                while (delta < -180f) delta += 360f
                // Imã sutil nos ângulos notáveis (0°, ±90°, 180°) para facilitar alinhamento!
                val total = (selOrigImage?.rotationDeg ?: 0f) + delta
                for (snap in floatArrayOf(-180f, -90f, 0f, 90f, 180f, 270f)) {
                    if (abs(total - snap) < 3.5f) {
                        delta = snap - (selOrigImage?.rotationDeg ?: 0f)
                        break
                    }
                }
                selAngleDeg = delta
            }
            HandleKind.TOP_LEFT, HandleKind.TOP_RIGHT, HandleKind.BOTTOM_RIGHT, HandleKind.BOTTOM_LEFT -> {
                val rx = abs(px - selPivotX) / halfW
                val ry = abs(py - selPivotY) / halfH
                // Cantos preservam proporção em imagens; em formas permitem ajuste proporcional suave!
                val uniform = if (selOrigImage != null) max(rx, ry) else (rx + ry) * 0.5f
                val s = uniform.coerceIn(0.15f, 8f)
                selScaleX = if (selOrigImage != null) s else rx.coerceIn(0.15f, 8f)
                selScaleY = if (selOrigImage != null) s else ry.coerceIn(0.15f, 8f)
            }
            HandleKind.LEFT, HandleKind.RIGHT -> {
                selScaleX = (abs(px - selPivotX) / halfW).coerceIn(0.15f, 8f)
            }
            HandleKind.TOP, HandleKind.BOTTOM -> {
                selScaleY = (abs(py - selPivotY) / halfH).coerceIn(0.15f, 8f)
            }
            HandleKind.NONE -> Unit
        }
        syncSelectionOverlay()
        invalidate()
    }

    private fun beginLasso(sx: Float, sy: Float, rectangular: Boolean): Boolean {
        val d = doc ?: return false
        val pIdx = pageFor(sx, sy)
        val page = d.pages.getOrNull(pIdx) ?: return false
        if (!page.loaded) return false
        lassoPage = pIdx
        lassoN = 0
        overlay.lassoRectangular = rectangular
        appendLassoPoint(sx, sy)
        return true
    }

    private fun appendLassoPoint(sx: Float, sy: Float) {
        if (lassoN == lassoScreenX.size) {
            val sz = lassoScreenX.size * 2
            lassoScreenX = lassoScreenX.copyOf(sz); lassoScreenY = lassoScreenY.copyOf(sz)
            lassoPageX = lassoPageX.copyOf(sz); lassoPageY = lassoPageY.copyOf(sz)
        }
        if (lassoN > 0 && hypot(sx - lassoScreenX[lassoN - 1], sy - lassoScreenY[lassoN - 1]) < 4f) return
        lassoScreenX[lassoN] = sx; lassoScreenY[lassoN] = sy
        val p = toPage(sx, sy, lassoPage, coordScratch)
        lassoPageX[lassoN] = p[0]; lassoPageY[lassoN] = p[1]
        lassoN++
        overlay.lassoX = lassoScreenX
        overlay.lassoY = lassoScreenY
        overlay.lassoCount = lassoN
    }

    private fun moveLasso(sx: Float, sy: Float) {
        appendLassoPoint(sx, sy)
        invalidate()
    }

    private fun cancelLasso() {
        lassoN = 0
        overlay.lassoCount = 0
        invalidate()
    }

    private fun finishLasso() {
        val d = doc
        val n = lassoN
        lassoN = 0
        overlay.lassoCount = 0
        if (d == null || n < 3 || lassoPage !in d.pages.indices) {
            invalidate()
            return
        }
        val page = d.pages[lassoPage]
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        if (overlay.lassoRectangular) {
            l = min(lassoPageX[0], lassoPageX[n - 1]); r = max(lassoPageX[0], lassoPageX[n - 1])
            t = min(lassoPageY[0], lassoPageY[n - 1]); b = max(lassoPageY[0], lassoPageY[n - 1])
        } else {
            for (i in 0 until n) {
                l = min(l, lassoPageX[i]); r = max(r, lassoPageX[i])
                t = min(t, lassoPageY[i]); b = max(b, lassoPageY[i])
            }
        }
        val queryBox = Box(l, t, r, b)
        if (queryBox.width < 8f && queryBox.height < 8f) {
            invalidate()
            return
        }

        val candidates = page.model.query(queryBox)
        val pickedStrokes = candidates.filter { st ->
            if (overlay.lassoRectangular) {
                st.bounds.intersects(queryBox) && strokeMostlyInsideRect(st, queryBox)
            } else {
                strokeInsidePolygon(st, lassoPageX, lassoPageY, n)
            }
        }
        val pickedImg = if (pickedStrokes.isEmpty()) {
            page.model.allImages().lastOrNull { img -> queryBox.contains(img.centerX, img.centerY) }
        } else null

        if (pickedStrokes.isNotEmpty() || pickedImg != null) {
            setSelection(lassoPage, pickedStrokes, pickedImg)
        } else {
            invalidate()
        }
    }

    private fun strokeMostlyInsideRect(s: Stroke, box: Box): Boolean {
        var inside = 0
        val step = max(1, s.size / 16)
        var checked = 0
        var i = 0
        while (i < s.size) {
            checked++
            if (box.contains(s.xs[i], s.ys[i])) inside++
            i += step
        }
        return checked > 0 && inside * 2 >= checked
    }

    private fun strokeInsidePolygon(s: Stroke, polyX: FloatArray, polyY: FloatArray, polyN: Int): Boolean {
        var inside = 0
        val step = max(1, s.size / 16)
        var checked = 0
        var i = 0
        while (i < s.size) {
            checked++
            if (pointInPoly(s.xs[i], s.ys[i], polyX, polyY, polyN)) inside++
            i += step
        }
        return checked > 0 && inside * 2 >= checked
    }

    private fun pointInPoly(x: Float, y: Float, px: FloatArray, py: FloatArray, n: Int): Boolean {
        var c = false
        var j = n - 1
        for (i in 0 until n) {
            if (((py[i] > y) != (py[j] > y)) &&
                (x < (px[j] - px[i]) * (y - py[i]) / (py[j] - py[i] + 1e-6f) + px[i])
            ) {
                c = !c
            }
            j = i
        }
        return c
    }

    // ------------------------------------------------------------ escrita

    private fun beginStroke(e: MotionEvent, i: Int): Boolean {
        val d = doc ?: return false
        val sx = e.getX(i); val sy = e.getY(i)
        val pageIndex = pageFor(sx, sy)
        val page = d.pages.getOrNull(pageIndex) ?: return false
        if (!page.loaded) return false

        strokePage = pageIndex
        strokeScreenLen = 0f
        lastStrokeSx = sx; lastStrokeSy = sy
        val pen = (tool as? ToolSelection.Pen)?.type ?: PenType.FOUNTAIN
        val style = StrokeStyle(
            pen = pen,
            color = settings.penColors[pen.id],
            width = settings.penWidths[pen.id],
            pressureGamma = settings.gammaForPen(pen),
            dash = settings.penDashes[pen.id],
            tipSharpness = settings.penSharpness[pen.id],
            tipFlatness = settings.penFlatness[pen.id],
        )
        builder = StrokeBuilder(style, settings.penStabilization[pen.id], System.currentTimeMillis(), viewport.scale)
        shapeOverride = null
        snappedFromEndpoints = false
        overlay.shapePolylines = null
        overlay.cursorVisible = false
        holdX = sx; holdY = sy
        removeCallbacks(holdRunnable)

        predictor?.record(e)
        addSamples(e, i)
        updateLiveStrokeOverlay(e)
        invalidate()
        return true
    }

    private fun pressureOf(e: MotionEvent, i: Int, raw: Float): Float {
        if (!isStylus(e, i)) return 0.55f
        return if (raw <= 0.001f) 0.5f else raw.coerceIn(0.02f, 1f)
    }

    private fun toPage(sx: Float, sy: Float, page: Int, out: FloatArray): FloatArray {
        viewport.toDoc(sx, sy, out)
        val r = doc!!.layout.rects[page]
        out[0] -= r.left; out[1] -= r.top
        return out
    }

    private fun addSamples(e: MotionEvent, i: Int) {
        val b = builder ?: return
        for (h in 0 until e.historySize) {
            val hx = e.getHistoricalX(i, h); val hy = e.getHistoricalY(i, h)
            strokeScreenLen += hypot(hx - lastStrokeSx, hy - lastStrokeSy)
            lastStrokeSx = hx; lastStrokeSy = hy
            val p = toPage(hx, hy, strokePage, coordScratch)
            b.add(p[0], p[1], pressureOf(e, i, e.getHistoricalPressure(i, h)), e.getHistoricalEventTime(h))
        }
        val cx = e.getX(i); val cy = e.getY(i)
        strokeScreenLen += hypot(cx - lastStrokeSx, cy - lastStrokeSy)
        lastStrokeSx = cx; lastStrokeSy = cy
        val p = toPage(cx, cy, strokePage, coordScratch)
        b.add(p[0], p[1], pressureOf(e, i, e.getPressure(i)), e.eventTime)
        stats.recordSamples(e.historySize + 1, e.eventTime)
        stats.lastPressure = e.getPressure(i)
        stats.lastTilt = e.getAxisValue(MotionEvent.AXIS_TILT, i)
    }

    private fun updateLiveStrokeOverlay(e: MotionEvent) {
        val b = builder ?: return
        var px: FloatArray? = null
        var py: FloatArray? = null
        var pc = 0
        if (settings.prediction && mode == Mode.PEN && b.count >= 2) {
            val pred = try { predictor?.predict() } catch (_: Throwable) { null }
            if (pred != null) {
                val pi = pred.findPointerIndex(activePointerId)
                if (pi >= 0) {
                    val n = minOf(pred.historySize + 1, 3)
                    px = FloatArray(n); py = FloatArray(n)
                    for (k in 0 until n) {
                        val sx = if (k < pred.historySize) pred.getHistoricalX(pi, k) else pred.getX(pi)
                        val sy = if (k < pred.historySize) pred.getHistoricalY(pi, k) else pred.getY(pi)
                        val p = toPage(sx, sy, strokePage, coordScratch)
                        px[k] = p[0]; py[k] = p[1]
                    }
                    pc = n
                }
                pred.recycle()
            }
        }
        overlay.activeStroke = true
        overlay.style = b.style
        overlay.xs = b.xs
        overlay.ys = b.ys
        overlay.ps = b.ps
        overlay.count = b.count
        overlay.predX = px
        overlay.predY = py
        overlay.predCount = pc
        overlay.pageIndex = strokePage
        overlay.eventUptimeMs = e.eventTime
    }

    private fun endStroke(e: MotionEvent, i: Int) {
        val b = builder ?: return
        removeCallbacks(holdRunnable)
        val override = shapeOverride
        if (override != null) {
            builder = null
            shapeOverride = null
            snappedFromEndpoints = false
            overlay.activeStroke = false
            overlay.shapePolylines = null
            // Forma reconhecida pela CANETA: grava limpa e NÃO entra em modo de seleção!
            commitShapes(strokePage, override, b.style, selectAfterCommit = false)
            return
        }
        if (i in 0 until e.pointerCount) addSamples(e, i)
        commitStrokeBuilder(b)
    }

    private fun commitStrokeBuilder(b: StrokeBuilder) {
        builder = null
        overlay.activeStroke = false
        overlay.shapePolylines = null
        val d = doc ?: return
        val page = d.pages.getOrNull(strokePage) ?: return
        val s = b.finish(page.model.newId(), page.model.newZ())
        if (s == null) { invalidate(); return }

        page.model.add(s)
        page.publish()
        d.changed(strokePage, s.bounds)
        scene.appendCommittedStroke(strokePage, s)

        val edit = Edit(emptyList(), listOf(s))
        history.push(listOf(PageEdit(strokePage, edit)))
        page.store?.record(edit)
        page.dirty = true
        contentChanged()
        notifyHistory()
        stats.strokesCommitted++
        invalidate()
    }

    private fun endStrokeCancel() {
        builder = null
        shapeOverride = null
        snappedFromEndpoints = false
        overlay.activeStroke = false
        overlay.shapePolylines = null
        removeCallbacks(holdRunnable)
        invalidate()
    }

    // ------------------------------------------------------------ desenhar e segurar (auto-forma da caneta)

    private var shapeOverride: List<FloatArray>? = null
    private var snappedFromEndpoints = false
    private var snappedShapeKind = ShapeKind.LINE
    private var holdX = 0f
    private var holdY = 0f
    private val holdStillSlop = 1.8f * density
    private val minShapeStrokePx = 38f * density

    private fun trackHold(x: Float, y: Float) {
        if (!settings.shapeHold || shapeOverride != null) return
        if (strokeScreenLen < minShapeStrokePx) {
            holdX = x; holdY = y
            return
        }
        if (hypot(x - holdX, y - holdY) > holdStillSlop) {
            holdX = x; holdY = y
            removeCallbacks(holdRunnable)
            postDelayed(holdRunnable, settings.shapeHoldMs.toLong())
        }
    }

    private val holdRunnable = Runnable {
        val b = builder ?: return@Runnable
        if ((mode != Mode.PEN && mode != Mode.FINGER_DRAW) || shapeOverride != null) return@Runnable
        if (strokeScreenLen < minShapeStrokePx || b.count < 8) return@Runnable
        val res = ShapeRecognizer.recognize(b.xs, b.ys, b.count) ?: return@Runnable
        shapeOverride = res
        val endDist = hypot(b.xs[b.count - 1] - b.xs[0], b.ys[b.count - 1] - b.ys[0])
        var pathLen = 0f
        for (k in 1 until b.count) pathLen += hypot(b.xs[k] - b.xs[k - 1], b.ys[k] - b.ys[k - 1])
        if (pathLen > 1f && endDist / pathLen > 0.88f) {
            snappedFromEndpoints = true
            snappedShapeKind = ShapeKind.LINE
            shapeStartX = b.xs[0]; shapeStartY = b.ys[0]
            shapeEndX = b.xs[b.count - 1]; shapeEndY = b.ys[b.count - 1]
        } else {
            snappedFromEndpoints = false
        }
        overlay.activeStroke = false
        overlay.shapePolylines = res
        overlay.shapeStyle = b.style
        overlay.shapePage = strokePage
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun commitShapes(pageIndex: Int, polylines: List<FloatArray>, style: StrokeStyle, selectAfterCommit: Boolean) {
        val d = doc ?: return
        val page = d.pages.getOrNull(pageIndex) ?: return
        val now = System.currentTimeMillis()
        val strokes = polylines.filter { it.size >= 4 }.map { pl ->
            val n = pl.size / 2
            Stroke(
                page.model.newId(), page.model.newZ(), style,
                FloatArray(n) { pl[2 * it] }, FloatArray(n) { pl[2 * it + 1] },
                FloatArray(n) { 0.6f }, IntArray(n), now,
            )
        }
        overlay.shapePolylines = null
        if (strokes.isEmpty()) { invalidate(); return }
        var box = strokes[0].bounds
        strokes.forEach {
            page.model.add(it)
            scene.appendCommittedStroke(pageIndex, it)
            box = box.union(it.bounds)
        }
        page.publish()
        d.changed(pageIndex, box)
        val edit = Edit(emptyList(), strokes)
        history.push(listOf(PageEdit(pageIndex, edit)))
        page.store?.record(edit)
        page.dirty = true
        contentChanged()
        notifyHistory()
        stats.strokesCommitted += strokes.size
        // Ferramenta Formas -> seleciona a forma recém-criada para ajustar tamanho/posição/rotação!
        // Caneta normal -> NÃO seleciona, deixando continuar a escrita imediatamente!
        if (selectAfterCommit) {
            setSelection(pageIndex, strokes, null)
        } else {
            invalidate()
        }
    }

    // ------------------------------------------------------------ formas da galeria (com seleção ao soltar!)

    private var shapeStartX = 0f
    private var shapeStartY = 0f
    private var shapeEndX = 0f
    private var shapeEndY = 0f

    private fun shapeStyle(): StrokeStyle {
        val pen = shapePen
        return StrokeStyle(pen, settings.penColors[pen.id], settings.penWidths[pen.id], settings.pressureGamma, settings.penDashes[pen.id])
    }

    private fun beginShapeDrag(e: MotionEvent, i: Int): Boolean {
        val d = doc ?: return false
        val pageIndex = pageFor(e.getX(i), e.getY(i))
        val page = d.pages.getOrNull(pageIndex) ?: return false
        if (!page.loaded) return false
        strokePage = pageIndex
        val p = toPage(e.getX(i), e.getY(i), pageIndex, coordScratch)
        shapeStartX = p[0]; shapeStartY = p[1]; shapeEndX = p[0]; shapeEndY = p[1]
        overlay.shapeStyle = shapeStyle()
        overlay.shapePage = pageIndex
        overlay.shapePolylines = null
        return true
    }

    private fun currentShape(): List<FloatArray> {
        val kind = (tool as? ToolSelection.Shape)?.kind ?: ShapeKind.RECT
        var ax = shapeStartX; var ay = shapeStartY; var bx = shapeEndX; var by = shapeEndY
        if (hypot(bx - ax, by - ay) < 25f) {
            ax -= 160f; ay -= 120f; bx = ax + 320f; by = ay + 240f
        }
        return ShapeFactory.build(kind, ax, ay, bx, by)
    }

    private fun moveShapeDrag(sx: Float, sy: Float) {
        val p = toPage(sx, sy, strokePage, coordScratch)
        shapeEndX = p[0]; shapeEndY = p[1]
        overlay.shapeStyle = shapeStyle()
        overlay.shapePage = strokePage
        overlay.shapePolylines = currentShape()
        invalidate()
    }

    private fun endShapeDrag() = commitShapes(strokePage, currentShape(), shapeStyle(), selectAfterCommit = true)

    private fun cancelShapeDrag() {
        overlay.shapePolylines = null
        invalidate()
    }

    // ------------------------------------------------------------ apontador: marcador que some × laser
    //
    // Dois estilos (Ajustes da sub-barra do Laser):
    //  - MARKER (estilo Notability): um marca-texto sem brilho, com espessura ajustável. Os traços ficam
    //    inteiros enquanto você continua marcando e somem juntos ~1 s depois do último levantar da caneta.
    //  - GLOW: laser desenhado com rastro curto que se apaga pela cauda (~0,6 s).
    //
    // Desempenho: os pontos ficam em arrays primitivos em coordenadas de tela, pontos a menos de ~1,2 px do
    // anterior são descartados e nada é alocado por evento. Só o desenho do quadro (vsync) faz trabalho.

    private class LaserBuf(val glow: Boolean, color: Int, widthPx: Float) {
        var xs = FloatArray(256)
        var ys = FloatArray(256)
        var ts = LongArray(256)
        var n = 0
        val view = SceneRenderer.LaserTrail(xs, ys, 0, color, widthPx, glow)

        fun add(x: Float, y: Float, t: Long) {
            if (n > 0) {
                val dx = x - xs[n - 1]; val dy = y - ys[n - 1]
                if (dx * dx + dy * dy < 1.44f) { ts[n - 1] = t; return }
            }
            if (n == xs.size) {
                if (n >= 6000) {
                    // Limite de segurança: descarta a metade mais antiga.
                    val keep = n / 2
                    System.arraycopy(xs, n - keep, xs, 0, keep)
                    System.arraycopy(ys, n - keep, ys, 0, keep)
                    System.arraycopy(ts, n - keep, ts, 0, keep)
                    n = keep
                } else {
                    xs = xs.copyOf(n * 2); ys = ys.copyOf(n * 2); ts = ts.copyOf(n * 2)
                    view.xs = xs; view.ys = ys
                }
            }
            xs[n] = x; ys[n] = y; ts[n] = t; n++
            view.count = n
        }

        /** Remove da cauda os pontos mais velhos que [lifeMs]; mantém o último enquanto a ponta está na tela. */
        fun trim(now: Long, lifeMs: Long, keepLast: Boolean) {
            var drop = 0
            val limit = if (keepLast) n - 1 else n
            while (drop < limit && now - ts[drop] > lifeMs) drop++
            if (drop > 0) {
                System.arraycopy(xs, drop, xs, 0, n - drop)
                System.arraycopy(ys, drop, ys, 0, n - drop)
                System.arraycopy(ts, drop, ts, 0, n - drop)
                n -= drop
                view.count = n
            }
        }
    }

    private val laserBufs = ArrayList<LaserBuf>()
    private var laserActive: LaserBuf? = null
    private var laserLastUp = 0L
    private var laserAnimating = false
    private val glowLifeMs = 600L
    private val markerHoldMs = 1000L
    private val markerFadeMs = 450L

    private fun laserBegin(sx: Float, sy: Float) {
        val glow = settings.laserMode == LaserMode.GLOW
        val widthPx = settings.laserWidthDp * density
        val buf = LaserBuf(glow, settings.laserColor, widthPx)
        // Ao começar um novo traço, os marcadores que já estão sumindo voltam a ficar inteiros.
        for (b in laserBufs) b.view.alphaFactor = 1f
        laserBufs.add(buf)
        laserActive = buf
        buf.add(sx, sy, SystemClock.uptimeMillis())
        publishLaser()
    }

    private fun laserAppend(sx: Float, sy: Float) {
        laserActive?.add(sx, sy, SystemClock.uptimeMillis())
        if (!laserAnimating) publishLaser()
    }

    private fun laserEnd() {
        laserActive = null
        laserLastUp = SystemClock.uptimeMillis()
        publishLaser()
    }

    private fun publishLaser() {
        overlay.laserTrails = laserBufs.map { it.view }
        invalidate()
        if (!laserAnimating) {
            laserAnimating = true
            postOnAnimation(laserTick)
        }
    }

    private fun resetLaser() {
        laserBufs.clear()
        laserActive = null
        overlay.laserTrails = emptyList()
    }

    private val laserTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            var changedList = false
            val idle = laserActive == null
            val fade = if (!idle) 1f
            else (1f - (now - laserLastUp - markerHoldMs).toFloat() / markerFadeMs).coerceIn(0f, 1f)
            val it = laserBufs.iterator()
            while (it.hasNext()) {
                val b = it.next()
                if (b.glow) {
                    b.trim(now, glowLifeMs, keepLast = b === laserActive)
                    if (b.n == 0) { it.remove(); changedList = true }
                } else {
                    b.view.alphaFactor = fade
                    if (fade <= 0f) { it.remove(); changedList = true }
                }
            }
            if (changedList) overlay.laserTrails = laserBufs.map { b -> b.view }
            invalidate()
            if (laserBufs.isEmpty()) {
                laserAnimating = false
                return
            }
            postOnAnimation(this)
        }
    }

    // ------------------------------------------------------------ borracha

    private var eraseRadius = 40f

    private fun beginErase(sx: Float, sy: Float, finger: Boolean) {
        eraseSessions = HashMap()
        eraseRadius = if (finger) maxOf(settings.eraserRadius, 55f) else settings.eraserRadius
        lastEraseX = sx; lastEraseY = sy
        lastErasePage = -1
        moveErase(sx, sy, true)
    }

    private fun sessionFor(page: Int): EraseSession? {
        val d = doc ?: return null
        val p = d.pages.getOrNull(page) ?: return null
        if (!p.loaded) return null
        return eraseSessions.getOrPut(page) {
            EraseSession(p.model, settings.eraserMode, eraseRadius) { id -> d.removed.add(gid(page, id)) }
        }
    }

    private fun moveErase(sx: Float, sy: Float, showCursor: Boolean) {
        val d = doc ?: return
        val page = pageFor(sx, sy)
        val s = sessionFor(page)
        if (s != null) {
            val from = if (lastErasePage == page) toPage(lastEraseX, lastEraseY, page, fromScratch) else toPage(sx, sy, page, fromScratch)
            val to = toPage(sx, sy, page, toScratch)
            s.erase(from[0], from[1], to[0], to[1])?.let { box ->
                d.pages[page].publish()
                d.changed(page, box)
                val r = d.layout.rects[page]
                scene.invalidateDocRegion(Box(box.left + r.left, box.top + r.top, box.right + r.left, box.bottom + r.top))
            }
        }
        lastEraseX = sx; lastEraseY = sy; lastErasePage = page
        if (showCursor) {
            overlay.cursorVisible = true
            overlay.cursorX = sx
            overlay.cursorY = sy
            overlay.cursorRadius = (eraseRadius * viewport.scale).coerceAtLeast(6f)
            invalidate()
        }
    }

    private fun endErase(commit: Boolean) {
        val d = doc
        val sessions = eraseSessions
        eraseSessions = HashMap()
        overlay.cursorVisible = false
        if (d != null) {
            if (commit) {
                val parts = sessions.map { (page, s) -> PageEdit(page, s.toEdit()) }.filter { !it.edit.isEmpty }
                if (parts.isNotEmpty()) {
                    history.push(parts)
                    for (pe in parts) {
                        val p = d.pages[pe.page]
                        p.store?.record(pe.edit)
                        p.dirty = true
                    }
                    contentChanged()
                    notifyHistory()
                }
            } else {
                for ((page, s) in sessions) {
                    s.revert()?.let { box ->
                        d.pages[page].publish()
                        d.changed(page, box)
                        val r = d.layout.rects[page]
                        scene.invalidateDocRegion(Box(box.left + r.left, box.top + r.top, box.right + r.left, box.bottom + r.top))
                    }
                }
            }
        }
        invalidate()
    }

    private fun inkNear(sx: Float, sy: Float): Boolean {
        val d = doc ?: return false
        val page = pageFor(sx, sy)
        val p = d.pages.getOrNull(page) ?: return false
        val pt = toPage(sx, sy, page, coordScratch)
        val x = pt[0]; val y = pt[1]
        val r = 30f
        return p.model.query(Box(x - r, y - r, x + r, y + r)).any { Eraser.hits(it, x, y, x, y, r) }
    }

    // ------------------------------------------------------------ navegação

    private fun trackGesture(e: MotionEvent) {
        if (gPrevCount == -1) return
        var cx = 0f; var cy = 0f; var count = 0
        for (k in 0 until e.pointerCount) {
            if (isStylus(e, k)) continue
            cx += e.getX(k); cy += e.getY(k); count++
        }
        if (count == 0) return
        if (mode == Mode.GESTURE && count < 2) return

        cx /= count; cy /= count
        var span = 0f
        if (count >= 2) {
            for (k in 0 until e.pointerCount) {
                if (isStylus(e, k)) continue
                span += hypot(e.getX(k) - cx, e.getY(k) - cy)
            }
            span /= count
        }

        if (gPrevCount == count) {
            val dx = cx - gPrevCx; val dy = cy - gPrevCy
            gMoved += hypot(dx, dy) + abs(span - gPrevSpan)
            if (count >= 2 && gPrevSpan > 12f && span > 12f) {
                viewport.zoomAndPan(span / gPrevSpan, gPrevCx, gPrevCy, cx, cy)
            } else {
                viewport.panBy(dx, dy)
            }
            markNavigating()
            reportViewportState()
            invalidate()
        }
        gPrevCx = cx; gPrevCy = cy; gPrevSpan = span; gPrevCount = count
    }

    private fun startFling(e: MotionEvent) {
        val vt = velocity ?: return
        vt.computeCurrentVelocity(1000, maxFling)
        var vx = 0f; var vy = 0f; var n = 0
        for (k in 0 until e.pointerCount) {
            if (isStylus(e, k)) continue
            val id = e.getPointerId(k)
            vx += vt.getXVelocity(id); vy += vt.getYVelocity(id); n++
        }
        if (n == 0) return
        vx /= n; vy /= n
        if (hypot(vx, vy) < minFling) return
        flingLastX = 0; flingLastY = 0
        scroller.fling(0, 0, vx.toInt(), vy.toInt(), Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2)
        markNavigating()
        postOnAnimation(flingRunnable)
    }
}
