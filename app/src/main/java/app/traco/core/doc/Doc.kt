package app.traco.core.doc

import app.traco.core.ink.Box

enum class PaperType(val id: Int, val label: String, val category: String) {
    BLANK(0, "Em branco", "Básicas"),
    LINED(1, "Pautado", "Escrita"),
    LINED_NARROW(7, "Pautado fino", "Escrita"),
    LINED_WIDE(8, "Pautado largo", "Escrita"),
    LINED_MARGIN(9, "Universitário", "Escrita"),
    CORNELL(4, "Cornell", "Escrita"),
    TWO_COLUMN(12, "Duas colunas", "Escrita"),
    GRID(2, "Quadriculado", "Exatas"),
    DOTTED(3, "Pontilhado", "Exatas"),
    MILLIMETER(5, "Milimetrado", "Exatas"),
    ISOMETRIC(10, "Isométrico", "Exatas"),
    HEXAGONAL(11, "Hexagonal", "Exatas"),
    PLANNER(13, "Checklist", "Estudo"),
    MUSIC(6, "Partitura", "Estudo");

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: BLANK
    }
}

/** Tamanhos em décimos de milímetro (dimensões base em retrato). */
enum class PageSize(val id: Int, val label: String, val subtitle: String, val width: Float, val height: Float) {
    A4(0, "A4", "210 × 297 mm", 2100f, 2970f),
    A5(1, "A5", "148 × 210 mm", 1480f, 2100f),
    LETTER(2, "Carta", "216 × 279 mm", 2159f, 2794f),
    A3(3, "A3", "297 × 420 mm", 2970f, 4200f),
    WIDESCREEN(4, "Slide 16:9", "Aula / Lousa", 1670f, 2970f),
    SQUARE(5, "Quadrado", "210 × 210 mm", 2100f, 2100f);

    fun dimensions(landscape: Boolean): Pair<Float, Float> {
        if (this == SQUARE) return width to height
        val shortSide = minOf(width, height)
        val longSide = maxOf(width, height)
        return if (landscape) longSide to shortSide else shortSide to longSide
    }

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: A4
    }
}

/**
 * Página: tamanho em unidades (0,1 mm), papel de fundo e, se vier de um PDF,
 * o índice da página no PDF de origem (-1 = página comum).
 */
data class PageSpec(val width: Float, val height: Float, val paper: PaperType, val pdfIndex: Int = -1) {
    val isPdf get() = pdfIndex >= 0

    companion object {
        const val LINE_SPACING = 80f
        const val GRID_SPACING = 50f
        const val TOP_MARGIN = 250f

        /** 1 ponto PDF (1/72 pol.) = 0,3528 mm = 3,528 unidades. */
        const val UNITS_PER_PDF_POINT = 254f / 72f
    }
}

/**
 * Páginas empilhadas verticalmente (rolagem contínua), centralizadas na horizontal.
 * Imutável: pode ser lida por qualquer thread.
 */
class DocumentLayout(val specs: List<PageSpec>, val gap: Float = 70f) {
    val rects: List<Box>
    val width: Float
    val height: Float

    init {
        width = specs.maxOfOrNull { it.width } ?: 2100f
        var y = gap
        val list = ArrayList<Box>(specs.size)
        for (s in specs) {
            val x = (width - s.width) / 2f
            list.add(Box(x, y, x + s.width, y + s.height))
            y += s.height + gap
        }
        rects = list
        height = y
    }

    val size get() = specs.size

    /** Página sob o ponto, ou -1 (entre páginas). */
    fun pageAt(x: Float, y: Float): Int {
        val i = nearestPage(y)
        return if (i >= 0 && rects[i].contains(x, y)) i else -1
    }

    /** Página mais próxima verticalmente (busca binária). */
    fun nearestPage(y: Float): Int {
        if (rects.isEmpty()) return -1
        var lo = 0; var hi = rects.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (rects[mid].bottom + gap / 2f < y) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Índices das páginas que cruzam a região. */
    fun pagesIn(b: Box): IntRange {
        if (rects.isEmpty()) return IntRange.EMPTY
        val first = nearestPage(b.top)
        var last = first
        while (last + 1 < rects.size && rects[last + 1].top <= b.bottom) last++
        return first..last
    }
}
