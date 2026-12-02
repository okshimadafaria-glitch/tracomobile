package app.traco.core.ink

import kotlin.math.floor

/**
 * Índice espacial em grade uniforme. Consultas por região (borracha, redesenho parcial,
 * recorte da área visível) custam proporcionalmente à área consultada, não ao total de traços.
 */
class SpatialGrid(private val cellSize: Float = 256f) {
    private val cells = HashMap<Long, MutableList<Stroke>>()

    private fun key(cx: Int, cy: Int): Long = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)
    private fun cell(v: Float) = floor(v / cellSize).toInt()

    private inline fun forCells(b: Box, action: (Long) -> Unit) {
        val x0 = cell(b.left); val x1 = cell(b.right)
        val y0 = cell(b.top); val y1 = cell(b.bottom)
        for (cx in x0..x1) for (cy in y0..y1) action(key(cx, cy))
    }

    fun insert(s: Stroke) = forCells(s.bounds) { k -> cells.getOrPut(k) { ArrayList(4) }.add(s) }

    fun remove(s: Stroke) = forCells(s.bounds) { k ->
        val list = cells[k] ?: return@forCells
        list.remove(s)
        if (list.isEmpty()) cells.remove(k)
    }

    fun query(b: Box, out: MutableSet<Stroke>) = forCells(b) { k ->
        cells[k]?.forEach { if (it.bounds.intersects(b)) out.add(it) }
    }

    /** Consulta sem alocação de HashSet, usando [stamp] único em cada Stroke. */
    fun queryStamped(b: Box, stamp: Int, out: MutableList<Stroke>) = forCells(b) { k ->
        val list = cells[k] ?: return@forCells
        for (i in 0 until list.size) {
            val s = list[i]
            if (s.queryStamp != stamp && s.bounds.intersects(b)) {
                s.queryStamp = stamp
                out.add(s)
            }
        }
    }

    fun clear() = cells.clear()
}

private val Z_ORDER = compareBy<Stroke>({ it.z }, { it.id })
private val IMG_Z_ORDER = compareBy<PageImage>({ it.z }, { it.id })

/** Conteúdo vetorial e de imagens de uma página. Acesso somente pela thread principal. */
class PageModel {
    private val byId = HashMap<Long, Stroke>()
    private val imagesById = LinkedHashMap<Long, PageImage>()
    private val grid = SpatialGrid()
    private var nextId = 1L
    private var nextZ = 1L
    private var stampSeq = 1

    val strokeCount: Int get() = byId.size
    val imageCount: Int get() = imagesById.size

    fun newId(): Long = nextId++
    fun newZ(): Long = nextZ++
    fun minZ(): Long {
        var m = 0L
        for (s in byId.values) if (s.z < m) m = s.z
        for (img in imagesById.values) if (img.z < m) m = img.z
        return m - 1L
    }

    fun add(s: Stroke) {
        if (byId.put(s.id, s) != null) error("id duplicado ${s.id}")
        grid.insert(s)
        if (s.id >= nextId) nextId = s.id + 1
        if (s.z >= nextZ) nextZ = s.z + 1
    }

    fun remove(id: Long): Stroke? {
        val s = byId.remove(id) ?: return null
        grid.remove(s)
        return s
    }

    fun addImage(img: PageImage) {
        imagesById[img.id] = img
        if (img.id >= nextId) nextId = img.id + 1
        if (img.z >= nextZ) nextZ = img.z + 1
    }

    fun removeImage(id: Long): PageImage? = imagesById.remove(id)

    fun getImage(id: Long): PageImage? = imagesById[id]

    fun allImages(): List<PageImage> = imagesById.values.sortedWith(IMG_Z_ORDER)

    fun topImageAt(x: Float, y: Float, margin: Float = 10f): PageImage? =
        imagesById.values.filter { it.containsPoint(x, y, margin) }.maxWithOrNull(IMG_Z_ORDER)

    operator fun get(id: Long): Stroke? = byId[id]

    fun query(b: Box): List<Stroke> {
        val out = ArrayList<Stroke>()
        queryInto(b, out)
        return out
    }

    /** Preenche [out] em ordem Z sem alocar conjuntos intermediários (ideal para 90/120 Hz). */
    fun queryInto(b: Box, out: MutableList<Stroke>) {
        out.clear()
        var st = ++stampSeq
        if (st == 0) {
            byId.values.forEach { it.queryStamp = 0 }
            st = ++stampSeq
        }
        grid.queryStamped(b, st, out)
        if (out.size > 1) out.sortWith(Z_ORDER)
    }

    fun all(): List<Stroke> = byId.values.sortedWith(Z_ORDER)

    fun apply(edit: Edit) {
        edit.removed.forEach { remove(it.id) }
        edit.added.forEach { add(it) }
        edit.removedImages.forEach { removeImage(it.id) }
        edit.addedImages.forEach { addImage(it) }
    }

    fun loadAll(strokes: Collection<Stroke>, images: Collection<PageImage> = emptyList()) {
        byId.clear(); imagesById.clear(); grid.clear()
        strokes.forEach { add(it) }
        images.forEach { addImage(it) }
    }
}

/**
 * Toda alteração de conteúdo é um Edit (traços e imagens removidos + adicionados).
 * Desfazer = aplicar o inverso. A mesma estrutura alimenta o histórico e o journal em disco.
 */
class Edit(
    val removed: List<Stroke>,
    val added: List<Stroke>,
    val removedImages: List<PageImage> = emptyList(),
    val addedImages: List<PageImage> = emptyList(),
) {
    val isEmpty get() = removed.isEmpty() && added.isEmpty() && removedImages.isEmpty() && addedImages.isEmpty()
    fun inverse() = Edit(added, removed, addedImages, removedImages)

    fun bounds(): Box? {
        var b: Box? = null
        for (s in removed) b = b?.union(s.bounds) ?: s.bounds
        for (s in added) b = b?.union(s.bounds) ?: s.bounds
        for (img in removedImages) b = b?.union(img.bounds) ?: img.bounds
        for (img in addedImages) b = b?.union(img.bounds) ?: img.bounds
        return b
    }
}

class History(private val limit: Int = 1000) {
    private val undoStack = ArrayDeque<Edit>()
    private val redoStack = ArrayDeque<Edit>()

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun push(e: Edit) {
        if (e.isEmpty) return
        undoStack.addLast(e)
        if (undoStack.size > limit) undoStack.removeFirst()
        redoStack.clear()
    }

    /** Retorna o Edit a ser APLICADO para desfazer. */
    fun undo(): Edit? {
        val e = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(e)
        return e.inverse()
    }

    fun redo(): Edit? {
        val e = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(e)
        return e
    }

    fun clear() { undoStack.clear(); redoStack.clear() }
}
