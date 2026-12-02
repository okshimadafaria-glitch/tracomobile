package app.traco.core.doc

import app.traco.core.ink.Box
import app.traco.core.ink.PageImage
import app.traco.core.ink.PageModel
import app.traco.core.ink.Stroke
import app.traco.core.store.PageStore
import java.util.concurrent.ConcurrentHashMap

/** Identificador global de traço no documento (ids são únicos só dentro da página). */
fun gid(page: Int, id: Long): Long = (page.toLong() shl 40) or id

/**
 * Uma página do documento aberto.
 * [model] só é tocado pela thread principal. [snapshot] e [images] são listas imutáveis
 * publicadas após cada alteração, lidas pela exportação e camadas de desenho.
 */
class DocPage(val index: Int, val id: String, spec: PageSpec) {
    /** Pode mudar (papel); o tamanho nunca muda. */
    @Volatile var spec: PageSpec = spec
    val model = PageModel()
    @Volatile var snapshot: List<Stroke> = emptyList(); private set
    @Volatile var images: List<PageImage> = emptyList(); private set
    @Volatile var loaded = false
    var store: PageStore? = null
    var dirty = false

    fun publish() {
        snapshot = model.all()
        images = model.allImages()
    }
}

/**
 * Registro das regiões alteradas (coordenadas do documento) com a versão em que mudaram.
 * Um tile renderizado na versão v está desatualizado se alguma alteração posterior a v
 * cruza sua área. Anel de tamanho fixo: quando entradas antigas saem, [floor] passa a
 * marcar como desatualizado tudo o que for mais velho que elas (decisão conservadora).
 */
class InvalidationLog(private val capacity: Int = 512) {
    private val versions = LongArray(capacity)
    private val boxes = arrayOfNulls<Box>(capacity)
    private var head = 0
    private var count = 0
    @Volatile var floor = 0L; private set

    @Synchronized fun add(version: Long, box: Box) {
        if (count == capacity) floor = versions[head] else count++
        versions[head] = version
        boxes[head] = box
        head = (head + 1) % capacity
    }

    @Synchronized fun isStale(rect: Box, since: Long): Boolean {
        if (since < floor) return true
        for (i in 0 until count) {
            if (versions[i] > since && boxes[i]!!.intersects(rect)) return true
        }
        return false
    }
}

/** Estado compartilhado do documento aberto. */
class DocState(val layout: DocumentLayout, val pages: List<DocPage>, val pdfFile: java.io.File?) {
    /** Incrementada (thread principal) a cada alteração de conteúdo. */
    @Volatile var version = 1L; private set
    val log = InvalidationLog()
    /** gids removidos (para descartar traços "pendentes" já apagados). Ids nunca são reutilizados. */
    val removed: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Marca alteração na página [page], na região [pageBox] (coordenadas da página). */
    fun changed(page: Int, pageBox: Box?) {
        version++
        val r = layout.rects[page]
        val b = pageBox?.let { Box(it.left + r.left, it.top + r.top, it.right + r.left, it.bottom + r.top) } ?: r
        log.add(version, b)
    }

    /** Invalida tudo (ex.: troca de papel). */
    fun changedAll() {
        version++
        log.add(version, Box(-1e9f, -1e9f, 1e9f, 1e9f))
    }
}

/** Alteração de uma página dentro de uma operação do documento. */
class PageEdit(val page: Int, val edit: app.traco.core.ink.Edit)

/** Histórico do documento inteiro: uma operação pode tocar várias páginas (ex.: borracha). */
class DocHistory(private val limit: Int = 1000) {
    private val undoStack = ArrayDeque<List<PageEdit>>()
    private val redoStack = ArrayDeque<List<PageEdit>>()

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun push(op: List<PageEdit>) {
        val clean = op.filter { !it.edit.isEmpty }
        if (clean.isEmpty()) return
        undoStack.addLast(clean)
        if (undoStack.size > limit) undoStack.removeFirst()
        redoStack.clear()
    }

    /** Retorna as alterações a APLICAR para desfazer. */
    fun undo(): List<PageEdit>? {
        val op = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(op)
        return op.reversed().map { PageEdit(it.page, it.edit.inverse()) }
    }

    fun redo(): List<PageEdit>? {
        val op = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(op)
        return op
    }

    fun clear() { undoStack.clear(); redoStack.clear() }
}
