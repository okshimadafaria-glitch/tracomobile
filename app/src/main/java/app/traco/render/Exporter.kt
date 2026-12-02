package app.traco.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import app.traco.core.doc.PageSpec
import app.traco.core.doc.gid
import app.traco.core.ink.PageImage
import app.traco.core.ink.Stroke
import java.io.File
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Exportação em segundo plano (PDF vetorial + imagens posicionadas, e PNG por página).
 */
class Exporter(
    private val specs: List<PageSpec>,
    private val strokes: List<List<Stroke>>,
    private val pdfFile: File?,
    private val paperTone: Int = 0,
    private val images: List<List<PageImage>> = emptyList(),
    private val notebookDir: File? = null,
) {
    private val painter = StrokePainter()
    private val paper = PaperPainter()
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pt = 72f / 254f

    private fun drawImages(c: Canvas, pageImages: List<PageImage>?) {
        if (pageImages.isNullOrEmpty() || notebookDir == null) return
        val dir = File(notebookDir, "images")
        val dst = RectF()
        for (img in pageImages) {
            val f = File(dir, img.fileName)
            if (!f.exists()) continue
            val bmp = try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Throwable) { null } ?: continue
            c.save()
            if (abs(img.rotationDeg) > 0.01f) c.rotate(img.rotationDeg, img.centerX, img.centerY)
            imgPaint.alpha = (img.alpha.coerceIn(0f, 1f) * 255f).roundToInt()
            dst.set(img.x, img.y, img.x + img.width, img.y + img.height)
            c.drawBitmap(bmp, null, dst, imgPaint)
            imgPaint.alpha = 255
            c.restore()
            bmp.recycle()
        }
    }

    fun exportPdf(out: OutputStream, pdfDpi: Int = 200, progress: (Int, Int) -> Unit = { _, _ -> }) {
        val document = PdfDocument()
        val source = pdfFile?.takeIf { it.exists() }?.let { PdfSource(it) }
        try {
            for ((i, spec) in specs.withIndex()) {
                val wPt = (spec.width * pt).toInt().coerceAtLeast(1)
                val hPt = (spec.height * pt).toInt().coerceAtLeast(1)
                val page = document.startPage(PdfDocument.PageInfo.Builder(wPt, hPt, i + 1).create())
                val c = page.canvas
                c.scale(pt, pt)
                if (spec.isPdf && source != null) {
                    val pxPerUnit = pdfDpi / 254f
                    val bw = (spec.width * pxPerUnit).toInt().coerceAtLeast(1)
                    val bh = (spec.height * pxPerUnit).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    val m = Matrix().apply { setScale(pxPerUnit * PageSpec.UNITS_PER_PDF_POINT, pxPerUnit * PageSpec.UNITS_PER_PDF_POINT) }
                    source.render(spec.pdfIndex, bmp, m)
                    c.drawBitmap(bmp, null, RectF(0f, 0f, spec.width, spec.height), imgPaint)
                    bmp.recycle()
                } else {
                    paper.draw(c, Matrix(), spec, Rect(0, 0, spec.width.toInt(), spec.height.toInt()), false, paperTone)
                }
                c.save()
                c.clipRect(0f, 0f, spec.width, spec.height)
                drawImages(c, images.getOrNull(i))
                strokes.getOrNull(i)?.forEach { painter.drawCommitted(c, it, gid(i, it.id)) }
                c.restore()
                document.finishPage(page)
                painter.clearCache()
                progress(i + 1, specs.size)
            }
            document.writeTo(out)
        } finally {
            document.close()
            source?.close()
        }
    }

    fun exportPng(pageIndex: Int, out: OutputStream, scale: Float = 1.25f) {
        val spec = specs[pageIndex]
        val w = (spec.width * scale).toInt(); val h = (spec.height * scale).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val m = Matrix().apply { setScale(scale, scale) }
        val source = pdfFile?.takeIf { it.exists() && spec.isPdf }?.let { PdfSource(it) }
        try {
            if (source != null) {
                bmp.eraseColor(Color.WHITE)
                val pm = Matrix(m).apply { preScale(PageSpec.UNITS_PER_PDF_POINT, PageSpec.UNITS_PER_PDF_POINT) }
                source.render(spec.pdfIndex, bmp, pm)
            } else {
                paper.draw(c, m, spec, Rect(0, 0, w, h), false, paperTone)
            }
            c.concat(m)
            drawImages(c, images.getOrNull(pageIndex))
            strokes.getOrNull(pageIndex)?.forEach { painter.drawCommitted(c, it, gid(pageIndex, it.id)) }
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        } finally {
            source?.close()
            bmp.recycle()
        }
    }
}
