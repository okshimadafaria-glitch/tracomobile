package app.traco.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.util.LruCache
import app.traco.core.doc.DocState
import app.traco.core.doc.PageSpec
import app.traco.core.doc.PaperType
import app.traco.core.doc.gid
import app.traco.core.ink.Box
import app.traco.core.ink.PageImage
import app.traco.core.ink.Stroke
import app.traco.core.ink.StrokeStyle
import app.traco.diag.InputStats
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** Posição da câmera: tela = documento × scale + (tx, ty). */
data class Camera(val scale: Float, val tx: Float, val ty: Float, val width: Int, val height: Int) {
    fun visibleDoc() = Box(-tx / scale, -ty / scale, (width - tx) / scale, (height - ty) / scale)
}

/**
 * Motor híbrido GPU + Cache Incremental de Tinta + Imagens + Seleção Interativa.
 *
 * IMPORTANTE: Todo desenho é estritamente recortado a `(0, 0, cam.width, cam.height)` usando
 * `drawRect` em vez de `drawColor`, impedindo que o `RecordingCanvas` compartilhado do Compose
 * pinte por cima da barra de ferramentas superior ou inferior.
 */
class SceneRenderer(private val stats: InputStats) {
    val painter = StrokePainter()
    private val paper = PaperPainter()

    var doc: DocState? = null
    var engine: TileEngine? = null
    var notebookDir: File? = null
    var dark: Boolean = true
    var paperTone: Int = 0
    var paperGrain: Boolean = true

    // Cache incremental de tinta consolidada para a câmera estacionária atual.
    private var inkBitmap: Bitmap? = null
    private var inkCanvas: Canvas? = null
    private var cacheCam: Camera? = null
    private var cacheDoc: DocState? = null
    private var cacheValid = false

    // Cache LRU de bitmaps de imagens inseridas pelo usuário (~48 MB).
    private val imageCache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private val queryBuf = ArrayList<Stroke>(256)
    private var scratchX = FloatArray(1024)
    private var scratchY = FloatArray(1024)
    private var scratchP = FloatArray(1024)

    private val deskPaint = Paint()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val clearPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26000000 }
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x22000000
    }
    private val pagePaint = Paint().apply { color = Color.WHITE }

    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f; color = 0xCC3B82F6.toInt()
    }
    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x223B82F6 }

    // Seleção / Laço identidade Traço (#5B7CFF): traço fino, sóbrio, sem poluição visual.
    private val lassoFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = 0x105B7CFF
    }
    private val lassoStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.6f; color = 0xFF5B7CFF.toInt()
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        pathEffect = DashPathEffect(floatArrayOf(11f, 8f), 0f)
    }
    private val selBoxBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.0f; color = 0x66FFFFFF
    }
    private val selBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.0f; color = 0xFF5B7CFF.toInt()
        pathEffect = DashPathEffect(floatArrayOf(9f, 6f), 0f)
    }
    private val selStemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f; color = 0xFF5B7CFF.toInt()
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.WHITE
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f; color = 0xFF5B7CFF.toInt()
    }
    private val lassoPath = Path()

    private val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val laserPath = Path()

    /** Traço temporário de apresentação (estilo Notability marcador ou Laser luminoso GPU sem BlurMaskFilter!). */
    class LaserTrail(
        var xs: FloatArray,
        var ys: FloatArray,
        var count: Int,
        val color: Int,
        val widthPx: Float,
        val glow: Boolean,
        var alphaFactor: Float = 1f,
    )

    private val dst = RectF()
    private val screenClip = Rect()
    private val mat = Matrix()
    private val paperMat = Matrix()
    private val imgMat = Matrix()

    /** Estado efêmero desenhado por cima da cena consolidada. */
    class LiveOverlay {
        var activeStroke = false
        var style: StrokeStyle? = null
        var xs: FloatArray = FloatArray(0)
        var ys: FloatArray = FloatArray(0)
        var ps: FloatArray = FloatArray(0)
        var count: Int = 0
        var predX: FloatArray? = null
        var predY: FloatArray? = null
        var predCount: Int = 0
        var pageIndex: Int = 0
        var eventUptimeMs: Long = 0L

        var shapePolylines: List<FloatArray>? = null
        var shapeStyle: StrokeStyle? = null
        var shapePage: Int = 0

        var cursorVisible = false
        var cursorX = 0f
        var cursorY = 0f
        var cursorRadius = 0f

        var laserTrails: List<LaserTrail> = emptyList()

        // Laço em andamento (coordenadas de tela).
        var lassoCount = 0
        var lassoX = FloatArray(0)
        var lassoY = FloatArray(0)
        var lassoRectangular = false

        // Seleção ativa na página [selectionPage] (coordenadas de página).
        var selectionActive = false
        var selectionPage = 0
        var selectionBox: Box? = null
        var selectionRotationDeg = 0f
        var previewStrokes: List<Stroke>? = null
        var hiddenStrokeIds: Set<Long> = emptySet()
        var previewImage: PageImage? = null
        var hiddenImageId: Long = -1L
    }

    fun invalidateInkCache() {
        cacheValid = false
    }

    fun clearImageCache() {
        imageCache.evictAll()
    }

    fun putCachedBitmap(fileName: String, bmp: Bitmap) {
        imageCache.put(fileName, bmp)
    }

    fun loadImageBitmap(fileName: String): Bitmap? {
        imageCache.get(fileName)?.let { if (!it.isRecycled) return it }
        val dir = notebookDir ?: return null
        val f = File(File(dir, "images"), fileName)
        if (!f.exists()) return null
        val bmp = try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Throwable) { null } ?: return null
        imageCache.put(fileName, bmp)
        return bmp
    }

    fun release() {
        cacheValid = false
        inkCanvas = null
        inkBitmap?.recycle()
        inkBitmap = null
        imageCache.evictAll()
        painter.clearCache()
    }

    fun appendCommittedStroke(pageIndex: Int, stroke: Stroke) {
        val d = doc ?: return
        val cam = cacheCam ?: return
        val c = inkCanvas ?: return
        if (!cacheValid || cacheDoc !== d) return
        val r = d.layout.rects.getOrNull(pageIndex) ?: return
        c.save()
        mat.setScale(cam.scale, cam.scale)
        mat.postTranslate(cam.tx, cam.ty)
        c.concat(mat)
        c.clipRect(r.left, r.top, r.right, r.bottom)
        c.translate(r.left, r.top)
        painter.drawCommitted(c, stroke, gid(pageIndex, stroke.id))
        c.restore()
    }

    fun invalidateDocRegion(docBox: Box, hiddenStrokeIds: Set<Long> = emptySet()) {
        val d = doc ?: run { cacheValid = false; return }
        val cam = cacheCam ?: run { cacheValid = false; return }
        val c = inkCanvas ?: run { cacheValid = false; return }
        if (!cacheValid || cacheDoc !== d) return

        val pad = 4f
        val sl = floor((docBox.left * cam.scale + cam.tx) - pad).toInt().coerceIn(0, cam.width)
        val st = floor((docBox.top * cam.scale + cam.ty) - pad).toInt().coerceIn(0, cam.height)
        val sr = (docBox.right * cam.scale + cam.tx + pad).roundToInt().coerceIn(0, cam.width)
        val sb = (docBox.bottom * cam.scale + cam.ty + pad).roundToInt().coerceIn(0, cam.height)
        if (sl >= sr || st >= sb) return

        c.save()
        c.clipRect(sl, st, sr, sb)
        c.drawRect(sl.toFloat(), st.toFloat(), sr.toFloat(), sb.toFloat(), clearPaint)

        val dirtyDoc = Box(
            (sl - cam.tx) / cam.scale,
            (st - cam.ty) / cam.scale,
            (sr - cam.tx) / cam.scale,
            (sb - cam.ty) / cam.scale,
        )
        mat.setScale(cam.scale, cam.scale)
        mat.postTranslate(cam.tx, cam.ty)
        c.concat(mat)

        for (p in d.layout.pagesIn(dirtyDoc)) {
            val r = d.layout.rects[p]
            if (!r.intersects(dirtyDoc)) continue
            val local = Box(
                maxOf(0f, dirtyDoc.left - r.left),
                maxOf(0f, dirtyDoc.top - r.top),
                minOf(r.width, dirtyDoc.right - r.left),
                minOf(r.height, dirtyDoc.bottom - r.top),
            )
            if (local.isEmpty) continue
            d.pages[p].model.queryInto(local, queryBuf)
            if (queryBuf.isEmpty()) continue
            c.save()
            c.clipRect(r.left, r.top, r.right, r.bottom)
            c.translate(r.left, r.top)
            for (i in 0 until queryBuf.size) {
                val stStroke = queryBuf[i]
                if (hiddenStrokeIds.isNotEmpty() && stStroke.id in hiddenStrokeIds) continue
                painter.drawCommitted(c, stStroke, gid(p, stStroke.id))
            }
            c.restore()
        }
        c.restore()
    }

    /** Desenha um quadro completo estritamente confinado à área da View. */
    fun drawFrame(canvas: Canvas, cam: Camera, navigating: Boolean, overlay: LiveOverlay) {
        if (cam.width <= 0 || cam.height <= 0) return
        val frameStart = System.nanoTime()

        canvas.save()
        canvas.clipRect(0, 0, cam.width, cam.height)
        deskPaint.color = PaperPainter.deskColor(dark)
        canvas.drawRect(0f, 0f, cam.width.toFloat(), cam.height.toFloat(), deskPaint)

        val d = doc
        if (d == null) {
            canvas.restore()
            return
        }

        screenClip.set(0, 0, cam.width, cam.height)
        val vis = cam.visibleDoc()

        // 1) Folhas, pautas vetoriais nítidas e páginas PDF.
        drawPagesAndPdf(canvas, d, cam, vis, navigating)

        // 2) Imagens posicionadas nas páginas visíveis (abaixo da tinta para permitir anotar por cima!).
        drawPageImages(canvas, d, cam, vis, overlay)

        // 3) Tinta consolidada.
        val hasHiddenSelection = overlay.selectionActive && overlay.hiddenStrokeIds.isNotEmpty()
        drawCommittedInk(canvas, d, cam, vis, navigating || hasHiddenSelection, overlay.hiddenStrokeIds)

        // 4) Tinta úmida ao vivo / formas / seleção ativa / laço / laser / cursor.
        drawLiveOverlay(canvas, d, cam, overlay)

        canvas.restore()
        stats.framesDrawn++
        stats.recordFrame(System.nanoTime() - frameStart)
    }

    private fun drawPagesAndPdf(canvas: Canvas, d: DocState, cam: Camera, vis: Box, navigating: Boolean) {
        val layout = d.layout
        val eng = engine
        val missingBases = if (eng?.hasPdf == true) ArrayList<Int>() else null
        var hasVisiblePdf = false

        for (p in layout.pagesIn(vis)) {
            val r = layout.rects[p]
            if (!r.intersects(vis)) continue
            val spec = d.pages[p].spec
            if (spec.isPdf && eng != null && eng.hasPdf) {
                hasVisiblePdf = true
                mapDoc(r, cam, dst)
                canvas.drawRect(dst.left + 2f, dst.top + 4f, dst.right + 2f, dst.bottom + 4f, shadowPaint)
                canvas.drawRect(dst, pagePaint)
                val base = eng.getPageBase(p)
                if (base != null) {
                    canvas.drawBitmap(base, null, dst, bitmapPaint)
                } else {
                    missingBases?.add(p)
                }
                canvas.drawRect(dst, pageBorderPaint)
            } else {
                paperMat.setScale(cam.scale, cam.scale)
                paperMat.postTranslate(r.left * cam.scale + cam.tx, r.top * cam.scale + cam.ty)
                paper.draw(canvas, paperMat, spec, screenClip, dark, paperTone, paperGrain)
            }
        }

        if (hasVisiblePdf && eng != null) {
            val level = TileEngine.levelFor(cam.scale)
            val ls = TileEngine.levelScale(level)
            val size = TileEngine.SIZE.toFloat()
            val maxX = floor(layout.width * ls / size).toInt().coerceAtLeast(0)
            val maxY = floor(layout.height * ls / size).toInt().coerceAtLeast(0)
            val x0 = floor(vis.left * ls / size).toInt().coerceIn(0, maxX)
            val x1 = floor(vis.right * ls / size).toInt().coerceIn(0, maxX)
            val y0 = floor(vis.top * ls / size).toInt().coerceIn(0, maxY)
            val y1 = floor(vis.bottom * ls / size).toInt().coerceIn(0, maxY)

            val missingTiles = ArrayList<TileEngine.Key>()
            for (ty in y0..y1) for (tx in x0..x1) {
                val key = TileEngine.Key(level, tx, ty)
                val area = eng.docRect(key)
                var touchesPdf = false
                for (p in layout.pagesIn(area)) {
                    if (d.pages[p].spec.isPdf && layout.rects[p].intersects(area)) { touchesPdf = true; break }
                }
                if (!touchesPdf) continue
                val tile = eng.getTile(key)
                if (tile != null) {
                    mapDoc(area, cam, dst)
                    dst.left -= 0.5f; dst.top -= 0.5f; dst.right += 0.5f; dst.bottom += 0.5f
                    canvas.drawBitmap(tile.bitmap, null, dst, bitmapPaint)
                } else if (!navigating || cam.scale > 1.4f) {
                    missingTiles.add(key)
                }
            }
            if (!missingBases.isNullOrEmpty() || missingTiles.isNotEmpty()) {
                val cx = (x0 + x1) * 0.5f; val cy = (y0 + y1) * 0.5f
                missingTiles.sortBy { abs(it.tx - cx) + abs(it.ty - cy) }
                eng.request(missingBases ?: emptyList(), missingTiles)
            }
        }
    }

    private fun drawPageImages(canvas: Canvas, d: DocState, cam: Camera, vis: Box, ov: LiveOverlay) {
        val layout = d.layout
        for (p in layout.pagesIn(vis)) {
            val r = layout.rects[p]
            if (!r.intersects(vis)) continue
            val page = d.pages[p]
            val imgs = page.images
            val hasPreviewHere = ov.selectionActive && ov.selectionPage == p && ov.previewImage != null
            if (imgs.isEmpty() && !hasPreviewHere) continue

            canvas.save()
            mat.setScale(cam.scale, cam.scale)
            mat.postTranslate(cam.tx, cam.ty)
            canvas.concat(mat)
            canvas.clipRect(r.left, r.top, r.right, r.bottom)
            canvas.translate(r.left, r.top)

            for (img in imgs) {
                if (ov.selectionActive && ov.selectionPage == p && img.id == ov.hiddenImageId) continue
                drawSingleImage(canvas, img)
            }
            if (hasPreviewHere) {
                drawSingleImage(canvas, ov.previewImage!!)
            }
            canvas.restore()
        }
    }

    private fun drawSingleImage(canvas: Canvas, img: PageImage) {
        val bmp = loadImageBitmap(img.fileName) ?: return
        if (bmp.width <= 0 || bmp.height <= 0) return
        canvas.save()
        if (abs(img.rotationDeg) > 0.01f) {
            canvas.rotate(img.rotationDeg, img.centerX, img.centerY)
        }
        bitmapPaint.alpha = (img.alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        dst.set(img.x, img.y, img.x + img.width, img.y + img.height)
        canvas.drawBitmap(bmp, null, dst, bitmapPaint)
        bitmapPaint.alpha = 255
        canvas.restore()
    }

    private fun drawCommittedInk(
        canvas: Canvas, d: DocState, cam: Camera, vis: Box,
        bypassCache: Boolean, hiddenIds: Set<Long>,
    ) {
        if (bypassCache) {
            var totalVisible = 0
            for (p in d.layout.pagesIn(vis)) {
                val r = d.layout.rects[p]
                if (!r.intersects(vis)) continue
                totalVisible += d.pages[p].model.strokeCount
                if (totalVisible > 900) break
            }
            val prevBmp = inkBitmap
            val prevCam = cacheCam
            if (hiddenIds.isEmpty() && totalVisible > 900 && cacheValid && cacheDoc === d && prevBmp != null && prevCam != null) {
                val ratio = cam.scale / prevCam.scale
                if (ratio in 0.35f..3.0f) {
                    canvas.save()
                    mat.setScale(ratio, ratio)
                    mat.postTranslate(cam.tx - prevCam.tx * ratio, cam.ty - prevCam.ty * ratio)
                    canvas.drawBitmap(prevBmp, mat, bitmapPaint)
                    canvas.restore()
                    return
                }
            }
            drawVectorsDirectly(canvas, d, cam, vis, hiddenIds)
            return
        }

        val sameCam = cacheValid && cacheDoc === d && cacheCam == cam &&
            inkBitmap != null && inkBitmap!!.width == cam.width && inkBitmap!!.height == cam.height
        if (!sameCam) {
            rebuildInkCache(d, cam, vis)
        }
        inkBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }
    }

    private fun rebuildInkCache(d: DocState, cam: Camera, vis: Box) {
        var bmp = inkBitmap
        if (bmp == null || bmp.width != cam.width || bmp.height != cam.height) {
            bmp?.recycle()
            bmp = try {
                Bitmap.createBitmap(cam.width, cam.height, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                painter.clearCache()
                null
            }
            inkBitmap = bmp
            inkCanvas = bmp?.let { Canvas(it) }
        }
        val c = inkCanvas
        if (bmp == null || c == null) {
            cacheValid = false
            return
        }
        bmp.eraseColor(Color.TRANSPARENT)
        drawVectorsDirectly(c, d, cam, vis, emptySet())
        cacheCam = cam
        cacheDoc = d
        cacheValid = true
    }

    private fun drawVectorsDirectly(canvas: Canvas, d: DocState, cam: Camera, vis: Box, hiddenIds: Set<Long>) {
        canvas.save()
        mat.setScale(cam.scale, cam.scale)
        mat.postTranslate(cam.tx, cam.ty)
        canvas.concat(mat)

        for (p in d.layout.pagesIn(vis)) {
            val r = d.layout.rects[p]
            if (!r.intersects(vis)) continue
            val page = d.pages[p]
            if (page.model.strokeCount == 0) continue
            val local = Box(
                maxOf(0f, vis.left - r.left),
                maxOf(0f, vis.top - r.top),
                minOf(r.width, vis.right - r.left),
                minOf(r.height, vis.bottom - r.top),
            )
            if (local.isEmpty) continue
            page.model.queryInto(local, queryBuf)
            if (queryBuf.isEmpty()) continue
            canvas.save()
            canvas.clipRect(r.left, r.top, r.right, r.bottom)
            canvas.translate(r.left, r.top)
            for (i in 0 until queryBuf.size) {
                val st = queryBuf[i]
                if (hiddenIds.isNotEmpty() && st.id in hiddenIds) continue
                painter.drawCommitted(canvas, st, gid(p, st.id))
            }
            canvas.restore()
        }
        canvas.restore()
    }

    private fun drawLiveOverlay(canvas: Canvas, d: DocState, cam: Camera, ov: LiveOverlay) {
        // 1) Prévia de traços em seleção ativa + caixa tracejada com alças interativas.
        if (ov.selectionActive) {
            val r = d.layout.rects.getOrNull(ov.selectionPage)
            if (r != null) {
                ov.previewStrokes?.let { list ->
                    if (list.isNotEmpty()) {
                        canvas.save()
                        mat.setScale(cam.scale, cam.scale)
                        mat.postTranslate(cam.tx, cam.ty)
                        canvas.concat(mat)
                        canvas.clipRect(r.left, r.top, r.right, r.bottom)
                        canvas.translate(r.left, r.top)
                        for (st in list) {
                            painter.drawLive(canvas, st.style, st.xs, st.ys, st.ps, st.size, cam.scale)
                        }
                        canvas.restore()
                    }
                }
                ov.selectionBox?.let { sb ->
                    drawSelectionGizmo(canvas, cam, r, sb, ov.selectionRotationDeg)
                }
            }
        }

        // 2) Prévia de forma geométrica ou traço ativo ao vivo.
        val polys = ov.shapePolylines
        val shStyle = ov.shapeStyle
        if (polys != null && shStyle != null) {
            val r = d.layout.rects.getOrNull(ov.shapePage)
            if (r != null) {
                canvas.save()
                mat.setScale(cam.scale, cam.scale)
                mat.postTranslate(cam.tx, cam.ty)
                canvas.concat(mat)
                canvas.clipRect(r.left, r.top, r.right, r.bottom)
                canvas.translate(r.left, r.top)
                for (pl in polys) {
                    val n = pl.size / 2
                    if (n <= 0) continue
                    ensureScratch(n)
                    for (i in 0 until n) {
                        scratchX[i] = pl[2 * i]
                        scratchY[i] = pl[2 * i + 1]
                        scratchP[i] = 0.6f
                    }
                    painter.drawLive(canvas, shStyle, scratchX, scratchY, scratchP, n, cam.scale)
                }
                canvas.restore()
            }
        } else if (ov.activeStroke && ov.style != null && ov.count > 0) {
            val t0 = System.nanoTime()
            val r = d.layout.rects.getOrNull(ov.pageIndex)
            if (r != null) {
                val total = ov.count + ov.predCount
                ensureScratch(total)
                System.arraycopy(ov.xs, 0, scratchX, 0, ov.count)
                System.arraycopy(ov.ys, 0, scratchY, 0, ov.count)
                System.arraycopy(ov.ps, 0, scratchP, 0, ov.count)
                val lastP = ov.ps[ov.count - 1]
                val px = ov.predX; val py = ov.predY
                if (px != null && py != null) {
                    for (i in 0 until ov.predCount) {
                        scratchX[ov.count + i] = px[i]
                        scratchY[ov.count + i] = py[i]
                        scratchP[ov.count + i] = lastP * (1f - 0.12f * (i + 1))
                    }
                }
                canvas.save()
                mat.setScale(cam.scale, cam.scale)
                mat.postTranslate(cam.tx, cam.ty)
                canvas.concat(mat)
                canvas.clipRect(r.left, r.top, r.right, r.bottom)
                canvas.translate(r.left, r.top)
                painter.drawLive(canvas, ov.style!!, scratchX, scratchY, scratchP, total, cam.scale)
                canvas.restore()
                stats.liveDraws++
                if (ov.eventUptimeMs > 0L) {
                    stats.recordRender((SystemClock.uptimeMillis() - ov.eventUptimeMs).coerceAtLeast(0L), System.nanoTime() - t0)
                }
            }
        }

        // 3) Laço em andamento.
        if (ov.lassoCount >= 2) {
            lassoPath.rewind()
            if (ov.lassoRectangular) {
                val x0 = minOf(ov.lassoX[0], ov.lassoX[ov.lassoCount - 1])
                val y0 = minOf(ov.lassoY[0], ov.lassoY[ov.lassoCount - 1])
                val x1 = maxOf(ov.lassoX[0], ov.lassoX[ov.lassoCount - 1])
                val y1 = maxOf(ov.lassoY[0], ov.lassoY[ov.lassoCount - 1])
                lassoPath.addRect(x0, y0, x1, y1, Path.Direction.CW)
            } else {
                lassoPath.moveTo(ov.lassoX[0], ov.lassoY[0])
                for (i in 1 until ov.lassoCount) lassoPath.lineTo(ov.lassoX[i], ov.lassoY[i])
                lassoPath.close()
            }
            canvas.drawPath(lassoPath, lassoFillPaint)
            canvas.drawPath(lassoPath, lassoStrokePaint)
        }

        // 4) Cursor da borracha.
        if (ov.cursorVisible) {
            canvas.drawCircle(ov.cursorX, ov.cursorY, ov.cursorRadius, cursorFill)
            canvas.drawCircle(ov.cursorX, ov.cursorY, ov.cursorRadius, cursorPaint)
        }

        // 5) Rastro de laser / marcador temporário a 120 FPS (zero BlurMaskFilter!).
        if (ov.laserTrails.isNotEmpty()) {
            drawLaserTrails(canvas, ov.laserTrails)
        }
    }

    private fun drawSelectionGizmo(canvas: Canvas, cam: Camera, pageRect: Box, box: Box, rotDeg: Float) {
        val sl = (pageRect.left + box.left) * cam.scale + cam.tx
        val st = (pageRect.top + box.top) * cam.scale + cam.ty
        val sr = (pageRect.left + box.right) * cam.scale + cam.tx
        val sb = (pageRect.top + box.bottom) * cam.scale + cam.ty
        val cx = (sl + sr) * 0.5f
        val cy = (st + sb) * 0.5f
        val bw = sr - sl
        val bh = sb - st

        canvas.save()
        if (abs(rotDeg) > 0.01f) canvas.rotate(rotDeg, cx, cy)

        dst.set(sl, st, sr, sb)
        canvas.drawRect(dst, selBoxBgPaint)
        canvas.drawRect(dst, selBoxPaint)

        // Alça discreta de rotação no topo (mesmo azul sóbrio Goodnotes, sem cores berrantes).
        val rotY = st - 26f
        canvas.drawLine(cx, st, cx, rotY + 6.5f, selStemPaint)
        canvas.drawCircle(cx, rotY, 6.5f, handleFillPaint)
        canvas.drawCircle(cx, rotY, 6.5f, handleStrokePaint)

        // 4 alças pequenas e limpas apenas nos cantos; alças laterais só aparecem se o objeto for grande.
        val corners = floatArrayOf(sl, st, sr, st, sr, sb, sl, sb)
        for (i in 0 until 4) {
            val hx = corners[2 * i]; val hy = corners[2 * i + 1]
            canvas.drawCircle(hx, hy, 6.5f, handleFillPaint)
            canvas.drawCircle(hx, hy, 6.5f, handleStrokePaint)
        }
        if (bw > 90f && bh > 90f) {
            val mids = floatArrayOf(cx, st, sr, cy, cx, sb, sl, cy)
            for (i in 0 until 4) {
                val mx = mids[2 * i]; val my = mids[2 * i + 1]
                canvas.drawCircle(mx, my, 4.5f, handleFillPaint)
                canvas.drawCircle(mx, my, 4.5f, handleStrokePaint)
            }
        }
        canvas.restore()
    }

    /**
     * Renderiza o apontador em um único Path suave por traço (GPU pura, zero BlurMaskFilter!).
     *  - glow = false: Marcador temporário sólido/translúcido estilo Notability (espessura ajustável).
     *  - glow = true: Laser luminoso em 3 camadas vetoriais concêntricas ultra-rápidas.
     */
    private fun drawLaserTrails(canvas: Canvas, trails: List<LaserTrail>) {
        for (idx in 0 until trails.size) {
            val t = trails[idx]
            val n = t.count
            val fade = t.alphaFactor.coerceIn(0f, 1f)
            if (n <= 0 || fade <= 0.01f) continue

            laserPath.rewind()
            val xs = t.xs; val ys = t.ys
            laserPath.moveTo(xs[0], ys[0])
            if (n == 1) {
                laserPath.lineTo(xs[0] + 0.1f, ys[0])
            } else {
                for (i in 1 until n - 1) {
                    laserPath.quadTo(xs[i], ys[i], (xs[i] + xs[i + 1]) * 0.5f, (ys[i] + ys[i + 1]) * 0.5f)
                }
                laserPath.lineTo(xs[n - 1], ys[n - 1])
            }

            val baseRgb = t.color and 0x00FFFFFF
            val w = t.widthPx.coerceAtLeast(3f)

            if (!t.glow) {
                // Estilo Notability: marcador macio sem brilho, opacidade uniforme que some suave.
                laserPaint.color = baseRgb
                laserPaint.alpha = (200f * fade).roundToInt().coerceIn(0, 255)
                laserPaint.strokeWidth = w
                canvas.drawPath(laserPath, laserPaint)
            } else {
                // Estilo Laser Luminoso em 3 passadas de Path na GPU (sem qualquer custo de máscara de blur!).
                laserPaint.color = baseRgb
                laserPaint.alpha = (42f * fade).roundToInt().coerceIn(0, 255)
                laserPaint.strokeWidth = w * 2.4f
                canvas.drawPath(laserPath, laserPaint)

                laserPaint.alpha = (115f * fade).roundToInt().coerceIn(0, 255)
                laserPaint.strokeWidth = w * 1.35f
                canvas.drawPath(laserPath, laserPaint)

                laserPaint.color = Color.WHITE
                laserPaint.alpha = (245f * fade).roundToInt().coerceIn(0, 255)
                laserPaint.strokeWidth = (w * 0.45f).coerceAtLeast(2.2f)
                canvas.drawPath(laserPath, laserPaint)
            }
        }
    }

    private fun ensureScratch(n: Int) {
        if (scratchX.size < n) {
            val sz = maxOf(n, scratchX.size * 2)
            scratchX = FloatArray(sz); scratchY = FloatArray(sz); scratchP = FloatArray(sz)
        }
    }

    private fun mapDoc(b: Box, cam: Camera, out: RectF) {
        out.set(
            b.left * cam.scale + cam.tx,
            b.top * cam.scale + cam.ty,
            b.right * cam.scale + cam.tx,
            b.bottom * cam.scale + cam.ty,
        )
    }
}

/** Fundo do papel desenhado diretamente na GPU em espaço de pixels (suporta tons claros e papel escuro/noite). */
class PaperPainter {
    private val pagePaint = Paint()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.4f }
    private val fineLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 0.8f }
    private val marginPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x24000000 }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x1E000000
    }

    companion object {
        fun deskColor(dark: Boolean) = if (dark) 0xFF0E0F12.toInt() else 0xFFDDDAD3.toInt()

        /** Cor da folha: 0 branco, 1 marfim, 2 reciclado, 3 escuro/quadro negro. */
        fun paperColor(tone: Int) = when (tone) {
            1 -> 0xFFFBF8F1.toInt()
            2 -> 0xFFF0E9DB.toInt()
            3 -> 0xFF16181E.toInt()
            else -> Color.WHITE
        }

        @Volatile private var grainFailed = false
        fun grainShaderOrNull(): android.graphics.Shader? {
            if (grainFailed) return null
            return try { grainShader } catch (t: Throwable) { grainFailed = true; android.util.Log.e("Traco", "grão do papel", t); null }
        }

        private val grainShader: android.graphics.Shader by lazy {
            val size = 256
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
            val buf = java.nio.ByteBuffer.allocate(bmp.rowBytes * size)
            val rnd = java.util.Random(11)
            val coarse = FloatArray(17 * 17) { rnd.nextFloat() }
            for (y in 0 until size) for (x in 0 until size) {
                val gx = x / 16f; val gy = y / 16f
                val x0 = gx.toInt(); val y0 = gy.toInt(); val fx = gx - x0; val fy = gy - y0
                fun c(i: Int, j: Int) = coarse[(j % 16) * 17 + (i % 16)]
                val v = (c(x0, y0) * (1 - fx) + c(x0 + 1, y0) * fx) * (1 - fy) + (c(x0, y0 + 1) * (1 - fx) + c(x0 + 1, y0 + 1) * fx) * fy
                val a = 8 + v * 14 + rnd.nextFloat() * 12
                buf.put(y * bmp.rowBytes + x, a.toInt().coerceIn(0, 255).toByte())
            }
            bmp.copyPixelsFromBuffer(buf)
            android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
        }
    }

    private val grainPaint = Paint().apply { color = 0xFF5A4A32.toInt() }
    private val grainMat = Matrix()

    fun draw(c: Canvas, m: Matrix, spec: PageSpec, clip: Rect, @Suppress("UNUSED_PARAMETER") dark: Boolean, tone: Int = 0, grain: Boolean = false) {
        val page = RectF(0f, 0f, spec.width, spec.height)
        m.mapRect(page)
        c.drawRect(page.left + 2f, page.top + 4f, page.right + 2f, page.bottom + 4f, shadowPaint)
        pagePaint.color = paperColor(tone)
        c.drawRect(page, pagePaint)
        borderPaint.color = if (tone == 3) 0xFF2A2E39.toInt() else 0x1E000000
        c.drawRect(page, borderPaint)

        val l = maxOf(page.left, clip.left.toFloat()); val r = minOf(page.right, clip.right.toFloat())
        val t = maxOf(page.top, clip.top.toFloat()); val b = minOf(page.bottom, clip.bottom.toFloat())
        if (l >= r || t >= b) return

        val scale = m.mapRadius(1f)
        val isDarkSheet = tone == 3
        if (grain && !isDarkSheet) grainShaderOrNull()?.let { sh ->
            grainMat.setScale(scale.coerceIn(0.5f, 3f), scale.coerceIn(0.5f, 3f))
            grainMat.postTranslate(page.left, page.top)
            sh.setLocalMatrix(grainMat)
            grainPaint.shader = sh
            c.drawRect(l, t, r, b, grainPaint)
        }

        linePaint.color = if (isDarkSheet) 0xFF292E3A.toInt() else 0xFFD2DAE5.toInt()
        fineLinePaint.color = if (isDarkSheet) 0xFF1F232D.toInt() else 0xFFE6ECF3.toInt()
        dotPaint.color = if (isDarkSheet) 0xFF394050.toInt() else 0xFFB5BFCE.toInt()
        marginPaint.color = if (isDarkSheet) 0x55EF4444 else 0x38E05252
        linePaint.strokeWidth = 1.2f * scale.coerceIn(0.8f, 1.5f)
        fineLinePaint.strokeWidth = 0.8f * scale.coerceIn(0.7f, 1.2f)
        marginPaint.strokeWidth = 1.4f * scale.coerceIn(0.8f, 1.6f)

        when (spec.paper) {
            PaperType.BLANK -> Unit
            PaperType.LINED -> drawRuled(c, page, l, t, r, b, scale, spacing = 80f, leftMarginUnits = 0f)
            PaperType.LINED_NARROW -> drawRuled(c, page, l, t, r, b, scale, spacing = 60f, leftMarginUnits = 0f)
            PaperType.LINED_WIDE -> drawRuled(c, page, l, t, r, b, scale, spacing = 105f, leftMarginUnits = 0f)
            PaperType.LINED_MARGIN -> drawRuled(c, page, l, t, r, b, scale, spacing = 80f, leftMarginUnits = 260f)
            PaperType.TWO_COLUMN -> {
                val step = 80f * scale
                val headerY = page.top + 240f * scale
                val midX = (page.left + page.right) * 0.5f
                val gapHalf = 45f * scale
                if (headerY in t..b) c.drawLine(l, headerY, r, headerY, marginPaint)
                if (midX in l..r) c.drawLine(midX, maxOf(t, headerY), midX, b, marginPaint)
                if (step >= 6f) {
                    var y = headerY + step
                    if (y < t) y += kotlin.math.ceil((t - y) / step) * step
                    val col1L = maxOf(l, page.left + 110f * scale)
                    val col1R = minOf(r, midX - gapHalf)
                    val col2L = maxOf(l, midX + gapHalf)
                    val col2R = minOf(r, page.right - 110f * scale)
                    while (y <= b - 90f * scale) {
                        if (col1L < col1R) c.drawLine(col1L, y, col1R, y, linePaint)
                        if (col2L < col2R) c.drawLine(col2L, y, col2R, y, linePaint)
                        y += step
                    }
                }
            }
            PaperType.PLANNER -> {
                val step = 85f * scale
                val headerY = page.top + 250f * scale
                val checkX = page.left + 180f * scale
                val textL = page.left + 260f * scale
                val textR = page.right - 120f * scale
                if (headerY in t..b) c.drawLine(l, headerY, r, headerY, marginPaint)
                if (step >= 7f) {
                    val boxR = (16f * scale).coerceAtLeast(3f)
                    linePaint.style = Paint.Style.STROKE
                    var y = headerY + step
                    if (y < t) y += kotlin.math.ceil((t - y) / step) * step
                    while (y <= b - 100f * scale) {
                        val cl = maxOf(l, textL); val cr = minOf(r, textR)
                        if (cl < cr) c.drawLine(cl, y, cr, y, linePaint)
                        if (checkX in (l - boxR)..(r + boxR)) {
                            c.drawRect(checkX - boxR, y - boxR * 2f, checkX + boxR, y, linePaint)
                        }
                        y += step
                    }
                }
            }
            PaperType.CORNELL -> {
                val step = PageSpec.LINE_SPACING * scale
                val headerY = page.top + 260f * scale
                val footerY = page.bottom - 420f * scale
                val cueX = page.left + spec.width * 0.28f * scale
                if (step >= 6f) {
                    val notesL = maxOf(l, cueX)
                    if (notesL < r) {
                        var y = headerY + step
                        if (y < t) y += kotlin.math.ceil((t - y) / step) * step
                        val notesB = minOf(b, footerY)
                        while (y <= notesB) { c.drawLine(notesL, y, r, y, linePaint); y += step }
                    }
                }
                if (headerY in t..b) c.drawLine(l, headerY, r, headerY, marginPaint)
                if (footerY in t..b) c.drawLine(l, footerY, r, footerY, marginPaint)
                val vTop = maxOf(t, headerY); val vBot = minOf(b, footerY)
                if (cueX in l..r && vTop < vBot) c.drawLine(cueX, vTop, cueX, vBot, marginPaint)
            }
            PaperType.GRID -> {
                val step = PageSpec.GRID_SPACING * scale
                if (step >= 5f) {
                    var y = page.top + kotlin.math.ceil((t - page.top) / step) * step
                    while (y <= b) { c.drawLine(l, y, r, y, linePaint); y += step }
                    var x = page.left + kotlin.math.ceil((l - page.left) / step) * step
                    while (x <= r) { c.drawLine(x, t, x, b, linePaint); x += step }
                }
            }
            PaperType.MILLIMETER -> {
                val fineStep = 10f * scale // 1 mm
                val majorStep = 100f * scale // 10 mm
                if (fineStep >= 4.5f) {
                    var y = page.top + kotlin.math.ceil((t - page.top) / fineStep) * fineStep
                    while (y <= b) { c.drawLine(l, y, r, y, fineLinePaint); y += fineStep }
                    var x = page.left + kotlin.math.ceil((l - page.left) / fineStep) * fineStep
                    while (x <= r) { c.drawLine(x, t, x, b, fineLinePaint); x += fineStep }
                }
                if (majorStep >= 6f) {
                    var y = page.top + kotlin.math.ceil((t - page.top) / majorStep) * majorStep
                    while (y <= b) { c.drawLine(l, y, r, y, linePaint); y += majorStep }
                    var x = page.left + kotlin.math.ceil((l - page.left) / majorStep) * majorStep
                    while (x <= r) { c.drawLine(x, t, x, b, linePaint); x += majorStep }
                }
            }
            PaperType.DOTTED -> {
                val step = PageSpec.GRID_SPACING * scale
                if (step >= 7f) {
                    val radius = (1.1f * scale).coerceIn(1.1f, 2.6f)
                    var y = page.top + kotlin.math.ceil((t - page.top) / step) * step
                    while (y <= b) {
                        var x = page.left + kotlin.math.ceil((l - page.left) / step) * step
                        while (x <= r) { c.drawCircle(x, y, radius, dotPaint); x += step }
                        y += step
                    }
                }
            }
            PaperType.ISOMETRIC -> {
                // Malha triangular isométrica (60°) para geometria espacial, física e desenho técnico
                val side = 70f * scale
                val rowH = side * 0.8660254f
                if (rowH >= 7f) {
                    c.save()
                    c.clipRect(l, t, r, b)
                    var y = page.top + kotlin.math.ceil((t - page.top) / rowH) * rowH
                    while (y <= b) {
                        c.drawLine(l, y, r, y, fineLinePaint)
                        y += rowH
                    }
                    val pageH = b - t
                    val dx = pageH / 1.7320508f
                    var x0 = l - dx - ((l - dx - page.left) % side)
                    while (x0 <= r + dx) {
                        c.drawLine(x0, t, x0 + dx, b, fineLinePaint)
                        c.drawLine(x0, b, x0 + dx, t, fineLinePaint)
                        x0 += side
                    }
                    c.restore()
                }
            }
            PaperType.HEXAGONAL -> {
                // Malha hexagonal favo-de-mel ideal para Química Orgânica
                val rad = 46f * scale
                if (rad >= 6f) {
                    val dx = 1.5f * rad
                    val dy = 1.7320508f * rad
                    val halfDy = dy * 0.5f
                    c.save()
                    c.clipRect(l, t, r, b)
                    val colStart = maxOf(0, floor((l - page.left) / dx).toInt() - 1)
                    val colEnd = ((r - page.left) / dx).toInt() + 1
                    val rowStart = maxOf(0, floor((t - page.top) / dy).toInt() - 1)
                    val rowEnd = ((b - page.top) / dy).toInt() + 1
                    linePaint.style = Paint.Style.STROKE
                    for (col in colStart..colEnd) {
                        val cx = page.left + col * dx + rad
                        val yOff = if ((col and 1) == 1) halfDy else 0f
                        for (row in rowStart..rowEnd) {
                            val cy = page.top + row * dy + halfDy + yOff
                            // Desenha apenas metade superior/direita de cada hexágono para não duplicar arestas
                            val xL = cx - rad * 0.5f; val xR = cx + rad * 0.5f
                            val xFarL = cx - rad; val xFarR = cx + rad
                            c.drawLine(xFarL, cy, xL, cy - halfDy, fineLinePaint)
                            c.drawLine(xL, cy - halfDy, xR, cy - halfDy, fineLinePaint)
                            c.drawLine(xR, cy - halfDy, xFarR, cy, fineLinePaint)
                            c.drawLine(xFarL, cy, xL, cy + halfDy, fineLinePaint)
                        }
                    }
                    c.restore()
                }
            }
            PaperType.MUSIC -> {
                val lineGap = 22f * scale
                val staffStride = 220f * scale
                if (lineGap >= 2.5f) {
                    val marginX = 140f * scale
                    val sl = maxOf(l, page.left + marginX)
                    val sr = minOf(r, page.right - marginX)
                    if (sl < sr) {
                        var staffTop = page.top + 220f * scale
                        while (staffTop + 4 * lineGap <= page.bottom - 160f * scale) {
                            for (k in 0 until 5) {
                                val y = staffTop + k * lineGap
                                if (y in t..b) c.drawLine(sl, y, sr, y, linePaint)
                            }
                            staffTop += staffStride
                        }
                    }
                }
            }
        }
    }

    private fun drawRuled(
        c: Canvas, page: RectF, l: Float, t: Float, r: Float, b: Float,
        scale: Float, spacing: Float, leftMarginUnits: Float,
    ) {
        val step = spacing * scale
        if (step >= 5.5f) {
            var y = page.top + PageSpec.TOP_MARGIN * scale
            if (y < t) y += kotlin.math.ceil((t - y) / step) * step
            while (y <= b - 80f * scale) {
                c.drawLine(l, y, r, y, linePaint)
                y += step
            }
            val headerY = page.top + (PageSpec.TOP_MARGIN - spacing * 0.6f) * scale
            if (headerY in t..b) c.drawLine(l, headerY, r, headerY, marginPaint)
            if (leftMarginUnits > 0f) {
                val mx = page.left + leftMarginUnits * scale
                if (mx in l..r) c.drawLine(mx, t, mx, b, marginPaint)
            }
        }
    }
}
