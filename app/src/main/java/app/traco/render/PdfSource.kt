package app.traco.render

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File

/**
 * Acesso ao PDF original (que nunca é modificado). O PdfRenderer do Android só permite
 * uma página aberta por vez, então todo acesso é serializado aqui.
 */
class PdfSource(private val file: File) : Closeable {
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var closed = false

    private fun ensure(): PdfRenderer? {
        if (closed) return null
        renderer?.let { return it }
        val p = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd = p
        return PdfRenderer(p).also { renderer = it }
    }

    /**
     * Desenha a página [index] em [bitmap] (por cima do conteúdo existente — pinte o fundo
     * de branco antes). [matrix] leva pontos PDF para pixels do bitmap.
     */
    @Synchronized
    fun render(index: Int, bitmap: Bitmap, matrix: Matrix): Boolean = try {
        val r = ensure()
        if (r == null || index !in 0 until r.pageCount) {
            false
        } else {
            r.openPage(index).use { it.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
            true
        }
    } catch (e: Exception) {
        false
    }

    @Synchronized
    override fun close() {
        closed = true
        try { renderer?.close() } catch (_: Exception) {}
        try { pfd?.close() } catch (_: Exception) {}
        renderer = null
        pfd = null
    }

    companion object {
        /** Tamanho de cada página em pontos PDF. Lança exceção se o arquivo for inválido ou protegido. */
        fun pageSizes(file: File): List<Pair<Int, Int>> {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { p ->
                PdfRenderer(p).use { r ->
                    return List(r.pageCount) { i -> r.openPage(i).use { it.width to it.height } }
                }
            }
        }
    }
}
