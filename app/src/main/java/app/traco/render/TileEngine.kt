package app.traco.render

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Process
import app.traco.core.doc.DocState
import app.traco.core.doc.PageSpec
import app.traco.core.ink.Box
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.pow

/**
 * Motor dedicado de blocos (tiles) para páginas PDF.
 *
 * Folhas comuns (branca, pautada, quadriculada, pontilhada) e a tinta vetorial agora são
 * desenhadas diretamente na GPU com nitidez infinita e latência zero. Este motor cuida
 * exclusivamente da rasterização assíncrona de páginas PDF:
 *  1. Mantém uma prévia base por página PDF para nunca exibir página em branco ao rolar/dar zoom.
 *  2. Renderiza blocos de 512×512 px em alta definição para o nível de zoom atual numa thread própria.
 */
class TileEngine(
    private val doc: DocState,
    private val pdf: PdfSource?,
    private val stats: app.traco.diag.InputStats? = null,
    private val onTileReady: () -> Unit,
) {
    companion object {
        const val SIZE = 512
        private const val MAX_TILES = 96       // ~96 MB para blocos PDF de zoom
        private const val MAX_PAGE_BASES = 24  // prévias inteiras de páginas PDF

        fun levelFor(scale: Float): Int = ceil(2f * log2(scale.coerceAtLeast(0.05f)) - 1e-3f).toInt()
        fun levelScale(level: Int): Float = 2f.pow(level / 2f)
    }

    data class Key(val level: Int, val tx: Int, val ty: Int)
    class Tile(val bitmap: Bitmap)

    @Volatile var dark = false
    @Volatile var paperTone = 0
    @Volatile var paperGrain = false

    val hasPdf: Boolean get() = pdf != null

    private val tiles = object : LinkedHashMap<Key, Tile>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Tile>?) = size > MAX_TILES
    }
    private val pageBases = object : LinkedHashMap<Int, Bitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bitmap>?) = size > MAX_PAGE_BASES
    }

    private val lock = Object()
    private val wantedPages = ArrayList<Int>()
    private val wantedTiles = ArrayList<Key>()
    @Volatile private var running = true

    private val pdfMatrix = Matrix()

    private val worker: Thread? = if (pdf != null) {
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            loop()
        }, "traco-pdf-tiles").apply { start() }
    } else null

    fun getTile(key: Key): Tile? = synchronized(tiles) { tiles[key] }

    fun getPageBase(pageIndex: Int): Bitmap? = synchronized(pageBases) { pageBases[pageIndex] }

    fun docRect(key: Key): Box {
        val s = levelScale(key.level)
        return Box(key.tx * SIZE / s, key.ty * SIZE / s, (key.tx + 1) * SIZE / s, (key.ty + 1) * SIZE / s)
    }

    /** Atualiza os pedidos priorizando prévias inteiras visíveis antes dos blocos de alta resolução. */
    fun request(basePages: List<Int>, keys: List<Key>) {
        if (pdf == null) return
        synchronized(lock) {
            wantedPages.clear()
            wantedPages.addAll(basePages)
            wantedTiles.clear()
            wantedTiles.addAll(keys)
            if (wantedPages.isNotEmpty() || wantedTiles.isNotEmpty()) lock.notifyAll()
        }
    }

    fun clearAll() {
        synchronized(tiles) { tiles.clear() }
        synchronized(pageBases) { pageBases.clear() }
    }

    fun shutdown() {
        running = false
        synchronized(lock) { lock.notifyAll() }
    }

    private fun loop() {
        val source = pdf ?: return
        while (running) {
            var nextPage = -1
            var nextTile: Key? = null
            synchronized(lock) {
                while (running && wantedPages.isEmpty() && wantedTiles.isEmpty()) lock.wait()
                if (!running) return
                if (wantedPages.isNotEmpty()) {
                    nextPage = wantedPages.removeAt(0)
                } else if (wantedTiles.isNotEmpty()) {
                    nextTile = wantedTiles.removeAt(0)
                }
            }
            try {
                if (nextPage >= 0) {
                    if (getPageBase(nextPage) == null) {
                        renderPageBase(source, nextPage)
                        stats?.tilesRendered = (stats?.tilesRendered ?: 0) + 1
                        onTileReady()
                    }
                } else if (nextTile != null) {
                    val key = nextTile!!
                    if (getTile(key) == null) {
                        if (renderPdfTile(source, key)) {
                            stats?.tilesRendered = (stats?.tilesRendered ?: 0) + 1
                            onTileReady()
                        }
                    }
                }
            } catch (t: OutOfMemoryError) {
                clearAll()
                stats?.reportError("bloco PDF (memória)", t)
            } catch (t: Throwable) {
                stats?.tileFailures = (stats?.tileFailures ?: 0) + 1
                stats?.reportError("bloco PDF", t)
                try { Thread.sleep(80) } catch (_: InterruptedException) {}
            }
        }
    }

    private fun renderPageBase(source: PdfSource, pageIndex: Int) {
        val page = doc.pages.getOrNull(pageIndex) ?: return
        val spec = page.spec
        if (!spec.isPdf) return
        val targetW = 1080
        val scale = targetW / spec.width
        val targetH = (spec.height * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.WHITE)
        val m = Matrix().apply {
            setScale(scale * PageSpec.UNITS_PER_PDF_POINT, scale * PageSpec.UNITS_PER_PDF_POINT)
        }
        if (source.render(spec.pdfIndex, bmp, m)) {
            synchronized(pageBases) { pageBases[pageIndex] = bmp }
        } else {
            bmp.recycle()
        }
    }

    private fun renderPdfTile(source: PdfSource, key: Key): Boolean {
        val s = levelScale(key.level)
        val ox = key.tx * SIZE.toFloat()
        val oy = key.ty * SIZE.toFloat()
        val rect = docRect(key)
        val layout = doc.layout
        var hasPdfContent = false
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.TRANSPARENT)
        val c = android.graphics.Canvas(bmp)
        val white = android.graphics.Paint().apply { color = android.graphics.Color.WHITE }

        for (p in layout.pagesIn(rect)) {
            val r = layout.rects[p]
            if (!r.intersects(rect)) continue
            val spec = doc.pages[p].spec
            if (!spec.isPdf) continue
            hasPdfContent = true
            c.drawRect(r.left * s - ox, r.top * s - oy, r.right * s - ox, r.bottom * s - oy, white)
            pdfMatrix.setScale(s, s)
            pdfMatrix.postTranslate(r.left * s - ox, r.top * s - oy)
            pdfMatrix.preScale(PageSpec.UNITS_PER_PDF_POINT, PageSpec.UNITS_PER_PDF_POINT)
            source.render(spec.pdfIndex, bmp, pdfMatrix)
        }
        if (!hasPdfContent) {
            bmp.recycle()
            return false
        }
        synchronized(tiles) { tiles[key] = Tile(bmp) }
        return true
    }
}
