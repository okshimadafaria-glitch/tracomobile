package app.traco.data

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.mutableStateListOf
import app.traco.core.doc.PageSize
import app.traco.core.doc.PageSpec
import app.traco.core.doc.PaperType
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Página: tamanho em unidades (0,1 mm); [pdfIndex] >= 0 quando o fundo é uma página do PDF do caderno. */
data class PageMeta(val id: String, val paper: PaperType, val width: Float, val height: Float, val pdfIndex: Int = -1) {
    fun spec() = PageSpec(width, height, paper, pdfIndex)

    companion object {
        fun blank(paper: PaperType, size: PageSize, landscape: Boolean = false): PageMeta {
            val (w, h) = size.dimensions(landscape)
            return PageMeta(UUID.randomUUID().toString(), paper, w, h)
        }
    }
}

data class Notebook(
    val id: String,
    val title: String,
    val color: Int,
    val paper: PaperType,
    val size: PageSize,
    val createdAt: Long,
    val updatedAt: Long,
    val favorite: Boolean = false,
    val trashedAt: Long? = null,
    val pages: List<PageMeta>,
    val lastPage: Int = 0,
    val pdfFile: String? = null,
    /** Pasta / disciplina opcional para organização na tela inicial. */
    val folder: String = "",
    /** Tom da folha deste caderno (-1 = usar padrão global; 0 branco, 1 marfim, 2 reciclado, 3 escuro). */
    val paperTone: Int = -1,
)

enum class SortOrder(val label: String) { MODIFIED("Modificação"), CREATED("Criação"), NAME("Nome") }

/**
 * Biblioteca local-first: índice em JSON gravado com AtomicFile (nunca fica pela metade)
 * e uma pasta por caderno com os arquivos de cada página.
 */
class LibraryRepository(context: Context) {
    private val root = File(context.filesDir, "library").apply { mkdirs() }
    private val indexFile = AtomicFile(File(root, "index.json"))
    private val writer = Executors.newSingleThreadExecutor()

    val notebooks = mutableStateListOf<Notebook>()
    val folders = mutableStateListOf<String>()

    init {
        load()
        purgeOldTrash()
    }

    fun dirOf(notebookId: String) = File(root, "nb_$notebookId").apply { mkdirs() }

    fun get(id: String): Notebook? = notebooks.firstOrNull { it.id == id }

    fun create(
        title: String,
        color: Int,
        paper: PaperType,
        size: PageSize,
        folder: String = "",
        landscape: Boolean = false,
        initialPages: Int = 1,
        paperTone: Int = -1,
    ): Notebook {
        val now = System.currentTimeMillis()
        val cleanFolder = folder.trim()
        if (cleanFolder.isNotEmpty() && cleanFolder !in folders) folders.add(cleanFolder)
        val count = initialPages.coerceIn(1, 100)
        val nb = Notebook(
            id = UUID.randomUUID().toString(),
            title = title.ifBlank { "Sem título" },
            color = color,
            paper = paper,
            size = size,
            createdAt = now,
            updatedAt = now,
            pages = List(count) { PageMeta.blank(paper, size, landscape) },
            folder = cleanFolder,
            paperTone = paperTone,
        )
        notebooks.add(0, nb)
        persist()
        return nb
    }

    private fun update(id: String, touch: Boolean = true, f: (Notebook) -> Notebook) {
        val i = notebooks.indexOfFirst { it.id == id }
        if (i < 0) return
        val updated = f(notebooks[i])
        notebooks[i] = if (touch) updated.copy(updatedAt = System.currentTimeMillis()) else updated
        persist()
    }

    fun rename(id: String, title: String) = update(id) { it.copy(title = title.ifBlank { it.title }) }
    fun setColor(id: String, color: Int) = update(id) { it.copy(color = color) }
    fun setPaperTone(id: String, tone: Int) = update(id, touch = false) { it.copy(paperTone = tone) }
    fun setFolder(id: String, folder: String) {
        val clean = folder.trim()
        if (clean.isNotEmpty() && clean !in folders) folders.add(clean)
        update(id, touch = false) { it.copy(folder = clean) }
    }
    fun addFolder(name: String) {
        val clean = name.trim()
        if (clean.isNotEmpty() && clean !in folders) {
            folders.add(clean)
            persist()
        }
    }
    fun removeFolder(name: String) {
        folders.remove(name)
        for (i in notebooks.indices) {
            if (notebooks[i].folder == name) notebooks[i] = notebooks[i].copy(folder = "")
        }
        persist()
    }
    fun toggleFavorite(id: String) = update(id, touch = false) { it.copy(favorite = !it.favorite) }
    fun trash(id: String) = update(id, touch = false) { it.copy(trashedAt = System.currentTimeMillis()) }
    fun restore(id: String) = update(id, touch = false) { it.copy(trashedAt = null) }
    fun touch(id: String) = update(id) { it }
    fun setLastPage(id: String, index: Int) = update(id, touch = false) { it.copy(lastPage = index) }

    fun duplicate(id: String): Notebook? {
        val src = get(id) ?: return null
        val now = System.currentTimeMillis()
        val pages = src.pages.map { it.copy(id = UUID.randomUUID().toString()) }
        val copy = src.copy(
            id = UUID.randomUUID().toString(), title = src.title + " (cópia)",
            createdAt = now, updatedAt = now, favorite = false, pages = pages,
        )
        val from = dirOf(src.id); val to = dirOf(copy.id)
        src.pdfFile?.let { File(from, it).takeIf { f -> f.exists() }?.copyTo(File(to, it), overwrite = true) }
        src.pages.zip(pages).forEach { (a, b) ->
            File(from, "${a.id}.ink").takeIf { it.exists() }?.copyTo(File(to, "${b.id}.ink"), overwrite = true)
            File(from, "${a.id}.journal").takeIf { it.exists() }?.copyTo(File(to, "${b.id}.journal"), overwrite = true)
        }
        notebooks.add(0, copy)
        persist()
        return copy
    }

    /** Insere uma página após [afterIndex] e retorna o novo índice. */
    fun addPage(id: String, afterIndex: Int): Int {
        var newIndex = 0
        update(id) { nb ->
            val ref = nb.pages.getOrNull(afterIndex) ?: nb.pages.last()
            val list = nb.pages.toMutableList()
            newIndex = (afterIndex + 1).coerceIn(0, list.size)
            val paper = if (ref.pdfIndex >= 0) PaperType.BLANK else ref.paper
            list.add(newIndex, PageMeta(UUID.randomUUID().toString(), paper, ref.width, ref.height))
            nb.copy(pages = list)
        }
        return newIndex
    }

    fun setPagePaper(id: String, pageIndex: Int, paper: PaperType) = update(id) { nb ->
        nb.copy(pages = nb.pages.mapIndexed { i, p -> if (i == pageIndex) p.copy(paper = paper) else p })
    }

    fun importPdf(title: String, color: Int, copyTo: (File) -> Unit): Notebook {
        val id = UUID.randomUUID().toString()
        val dir = dirOf(id)
        val file = File(dir, "original.pdf")
        try {
            copyTo(file)
            val sizes = app.traco.render.PdfSource.pageSizes(file)
            if (sizes.isEmpty()) throw IllegalArgumentException("PDF sem páginas")
            val k = PageSpec.UNITS_PER_PDF_POINT
            val pages = sizes.mapIndexed { i, (w, h) ->
                PageMeta(UUID.randomUUID().toString(), PaperType.BLANK, w * k, h * k, pdfIndex = i)
            }
            val now = System.currentTimeMillis()
            return Notebook(
                id = id, title = title.ifBlank { "PDF importado" }, color = color,
                paper = PaperType.BLANK, size = PageSize.A4, createdAt = now, updatedAt = now,
                pages = pages, pdfFile = file.name,
            )
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    fun add(nb: Notebook) {
        notebooks.add(0, nb)
        persist()
    }

    fun pdfOf(nb: Notebook): File? = nb.pdfFile?.let { File(dirOf(nb.id), it) }

    fun deletePermanently(id: String) {
        val nb = get(id) ?: return
        notebooks.remove(nb)
        persist()
        writer.execute { File(root, "nb_$id").deleteRecursively() }
    }

    fun emptyTrash() = notebooks.filter { it.trashedAt != null }.forEach { deletePermanently(it.id) }

    private fun purgeOldTrash() {
        val limit = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        notebooks.filter { (it.trashedAt ?: Long.MAX_VALUE) < limit }.forEach { deletePermanently(it.id) }
    }

    // ------------------------------------------------------------------ JSON

    private fun load() {
        val text = try { String(indexFile.readFully()) } catch (e: Exception) { return }
        try {
            val rootObj = JSONObject(text)
            rootObj.optJSONArray("folders")?.let { fArr ->
                for (i in 0 until fArr.length()) {
                    val f = fArr.optString(i).trim()
                    if (f.isNotEmpty() && f !in folders) folders.add(f)
                }
            }
            val arr = rootObj.getJSONArray("notebooks")
            for (i in 0 until arr.length()) {
                val nb = fromJson(arr.getJSONObject(i))
                notebooks.add(nb)
                if (nb.folder.isNotEmpty() && nb.folder !in folders) folders.add(nb.folder)
            }
        } catch (e: Exception) {
            File(root, "index.corrupt.${System.currentTimeMillis()}.json").writeText(text)
        }
    }

    private fun persist() {
        val json = JSONObject()
            .put("version", 3)
            .put("folders", JSONArray().apply { folders.forEach { put(it) } })
            .put("notebooks", JSONArray().apply { notebooks.forEach { put(toJson(it)) } })
        val bytes = json.toString().toByteArray()
        writer.execute {
            val out = indexFile.startWrite()
            try {
                out.write(bytes)
                indexFile.finishWrite(out)
            } catch (e: Exception) {
                indexFile.failWrite(out)
            }
        }
    }

    private fun toJson(n: Notebook) = JSONObject()
        .put("id", n.id).put("title", n.title).put("color", n.color)
        .put("paper", n.paper.id).put("size", n.size.id)
        .put("createdAt", n.createdAt).put("updatedAt", n.updatedAt)
        .put("favorite", n.favorite).put("trashedAt", n.trashedAt ?: JSONObject.NULL)
        .put("lastPage", n.lastPage)
        .put("pdfFile", n.pdfFile ?: JSONObject.NULL)
        .put("folder", n.folder)
        .put("paperTone", n.paperTone)
        .put("pages", JSONArray().apply {
            n.pages.forEach {
                put(JSONObject().put("id", it.id).put("paper", it.paper.id).put("w", it.width.toDouble()).put("h", it.height.toDouble()).put("pdf", it.pdfIndex))
            }
        })

    private fun fromJson(o: JSONObject): Notebook {
        val pagesJson = o.getJSONArray("pages")
        val pages = List(pagesJson.length()) { i ->
            val p = pagesJson.getJSONObject(i)
            val legacy = PageSize.fromId(p.optInt("size"))
            PageMeta(
                p.getString("id"), PaperType.fromId(p.optInt("paper")),
                p.optDouble("w", legacy.width.toDouble()).toFloat(), p.optDouble("h", legacy.height.toDouble()).toFloat(),
                p.optInt("pdf", -1),
            )
        }
        return Notebook(
            id = o.getString("id"), title = o.optString("title", "Sem título"), color = o.optInt("color"),
            paper = PaperType.fromId(o.optInt("paper")), size = PageSize.fromId(o.optInt("size")),
            createdAt = o.optLong("createdAt"), updatedAt = o.optLong("updatedAt"),
            favorite = o.optBoolean("favorite"),
            trashedAt = if (o.isNull("trashedAt")) null else o.optLong("trashedAt"),
            pages = pages, lastPage = o.optInt("lastPage"),
            pdfFile = if (o.isNull("pdfFile")) null else o.optString("pdfFile").ifBlank { null },
            folder = o.optString("folder", "").trim(),
            paperTone = o.optInt("paperTone", -1),
        )
    }
}
