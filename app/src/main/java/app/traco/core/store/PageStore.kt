package app.traco.core.store

import app.traco.core.ink.Edit
import app.traco.core.ink.PageImage
import app.traco.core.ink.PenType
import app.traco.core.ink.Stroke
import app.traco.core.ink.StrokeStyle
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executor
import java.util.zip.CRC32

data class PageContent(
    val strokes: List<Stroke>,
    val images: List<PageImage> = emptyList(),
)

/**
 * Formato binário versionado de uma página ("TRCP").
 *  - v1: somente traços
 *  - v2: traços + imagens posicionadas/rotacionadas na página (100% retrocompatível com v1)
 */
object PageCodec {
    const val MAGIC = 0x54524350 // "TRCP"
    const val VERSION = 3

    fun writeStroke(out: DataOutputStream, s: Stroke, version: Int = VERSION) {
        out.writeLong(s.id); out.writeLong(s.z); out.writeLong(s.createdAt)
        out.writeByte(s.style.pen.id or (s.style.dash shl 4))
        out.writeInt(s.style.color)
        out.writeFloat(s.style.width)
        out.writeFloat(s.style.pressureGamma)
        if (version >= 3) {
            out.writeFloat(s.style.tipSharpness)
            out.writeFloat(s.style.tipFlatness)
        }
        out.writeInt(s.size)
        for (i in 0 until s.size) {
            out.writeFloat(s.xs[i]); out.writeFloat(s.ys[i]); out.writeFloat(s.ps[i])
        }
        for (i in 0 until s.size) out.writeInt(s.ts[i])
    }

    fun readStroke(inp: DataInputStream, version: Int = VERSION): Stroke {
        val id = inp.readLong(); val z = inp.readLong(); val createdAt = inp.readLong()
        val pb = inp.readByte().toInt() and 0xFF
        val pen = PenType.fromId(pb and 0x0F)
        val dash = (pb shr 4) and 0x0F
        val color = inp.readInt(); val width = inp.readFloat(); val gamma = inp.readFloat()
        val sharpness = if (version >= 3) inp.readFloat() else 0.5f
        val flatness = if (version >= 3) inp.readFloat() else -1f
        val n = inp.readInt()
        if (n <= 0 || n > 5_000_000) throw IOException("traço corrompido (n=$n)")
        val xs = FloatArray(n); val ys = FloatArray(n); val ps = FloatArray(n); val ts = IntArray(n)
        for (i in 0 until n) { xs[i] = inp.readFloat(); ys[i] = inp.readFloat(); ps[i] = inp.readFloat() }
        for (i in 0 until n) ts[i] = inp.readInt()
        return Stroke(id, z, StrokeStyle(pen, color, width, gamma, dash, sharpness, flatness), xs, ys, ps, ts, createdAt)
    }

    fun writeImage(out: DataOutputStream, img: PageImage) {
        out.writeLong(img.id); out.writeLong(img.z); out.writeLong(img.createdAt)
        out.writeUTF(img.fileName)
        out.writeFloat(img.x); out.writeFloat(img.y)
        out.writeFloat(img.width); out.writeFloat(img.height)
        out.writeFloat(img.rotationDeg)
        out.writeFloat(img.alpha)
    }

    fun readImage(inp: DataInputStream): PageImage {
        val id = inp.readLong(); val z = inp.readLong(); val createdAt = inp.readLong()
        val fileName = inp.readUTF()
        val x = inp.readFloat(); val y = inp.readFloat()
        val width = inp.readFloat(); val height = inp.readFloat()
        val rot = inp.readFloat()
        val alpha = inp.readFloat()
        return PageImage(id, z, fileName, x, y, width, height, rot, alpha, createdAt)
    }

    fun write(out: OutputStream, strokes: Collection<Stroke>, images: Collection<PageImage> = emptyList()) {
        val d = DataOutputStream(BufferedOutputStream(out, 64 * 1024))
        d.writeInt(MAGIC)
        d.writeInt(VERSION)
        d.writeInt(strokes.size)
        strokes.forEach { writeStroke(d, it) }
        d.writeInt(images.size)
        images.forEach { writeImage(d, it) }
        d.flush()
    }

    fun read(inp: InputStream): List<Stroke> = readContent(inp).strokes

    fun readContent(inp: InputStream): PageContent {
        val d = DataInputStream(BufferedInputStream(inp, 64 * 1024))
        if (d.readInt() != MAGIC) throw IOException("arquivo de página inválido")
        val version = d.readInt()
        if (version > VERSION) throw IOException("versão $version mais nova que o aplicativo")
        val strokeCount = d.readInt()
        val strokes = List(strokeCount) { readStroke(d, version) }
        val images = if (version >= 2) {
            val imgCount = try { d.readInt() } catch (_: EOFException) { 0 }
            List(imgCount.coerceIn(0, 10_000)) { readImage(d) }
        } else emptyList()
        return PageContent(strokes, images)
    }
}

class JournalRecord(
    val removedStrokes: List<Long>,
    val addedStrokes: List<Stroke>,
    val removedImages: List<Long>,
    val addedImages: List<PageImage>,
)

/**
 * Journal de alterações (append-only) protegido por CRC32.
 */
class Journal(val file: File) {
    private var out: FileOutputStream? = null

    fun append(edit: Edit) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { d ->
            d.writeInt(edit.removed.size)
            edit.removed.forEach { d.writeLong(it.id) }
            d.writeInt(edit.added.size)
            edit.added.forEach { PageCodec.writeStroke(d, it) }
            d.writeInt(edit.removedImages.size)
            edit.removedImages.forEach { d.writeLong(it.id) }
            d.writeInt(edit.addedImages.size)
            edit.addedImages.forEach { PageCodec.writeImage(d, it) }
        }
        val payload = bytes.toByteArray()
        val crc = CRC32().apply { update(payload) }.value.toInt()
        val o = out ?: FileOutputStream(file, true).also { out = it }
        val header = ByteArrayOutputStream(8)
        DataOutputStream(header).use { it.writeInt(payload.size); it.writeInt(crc) }
        o.write(header.toByteArray())
        o.write(payload)
        o.flush()
    }

    fun readAllRecords(): List<JournalRecord> {
        if (!file.exists()) return emptyList()
        val result = ArrayList<JournalRecord>()
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { d ->
            while (true) {
                val size = try { d.readInt() } catch (_: EOFException) { break }
                val crc = try { d.readInt() } catch (_: EOFException) { break }
                if (size <= 0 || size > 256 * 1024 * 1024) break
                val payload = ByteArray(size)
                try { d.readFully(payload) } catch (_: EOFException) { break }
                if (CRC32().apply { update(payload) }.value.toInt() != crc) break
                val bais = payload.inputStream()
                val p = DataInputStream(bais)
                val removed = List(p.readInt()) { p.readLong() }
                val added = List(p.readInt()) { PageCodec.readStroke(p) }
                val remImg = if (bais.available() > 0) List(p.readInt()) { p.readLong() } else emptyList()
                val addImg = if (bais.available() > 0) List(p.readInt()) { PageCodec.readImage(p) } else emptyList()
                result.add(JournalRecord(removed, added, remImg, addImg))
            }
        }
        return result
    }

    fun clear() {
        close()
        file.delete()
    }

    fun close() {
        try { out?.close() } catch (_: IOException) {}
        out = null
    }
}

/**
 * Persistência local de uma página: instantâneo (.ink) + journal (.journal).
 */
class PageStore(
    dir: File,
    pageId: String,
    private val io: Executor,
    private val onError: (Throwable) -> Unit = {},
) {
    private val snapshot = File(dir, "$pageId.ink")
    private val journal = Journal(File(dir, "$pageId.journal"))

    init { dir.mkdirs() }

    fun load(): List<Stroke> = loadContent().strokes

    fun loadContent(): PageContent {
        val strokeMap = LinkedHashMap<Long, Stroke>()
        val imageMap = LinkedHashMap<Long, PageImage>()
        if (snapshot.exists()) {
            try {
                val content = FileInputStream(snapshot).use { PageCodec.readContent(it) }
                content.strokes.forEach { strokeMap[it.id] = it }
                content.images.forEach { imageMap[it.id] = it }
            } catch (e: IOException) {
                onError(e)
            }
        }
        try {
            for (rec in journal.readAllRecords()) {
                rec.removedStrokes.forEach { strokeMap.remove(it) }
                rec.addedStrokes.forEach { strokeMap[it.id] = it }
                rec.removedImages.forEach { imageMap.remove(it) }
                rec.addedImages.forEach { imageMap[it.id] = it }
            }
        } catch (e: IOException) {
            onError(e)
        }
        return PageContent(strokeMap.values.toList(), imageMap.values.toList())
    }

    fun record(edit: Edit) {
        if (edit.isEmpty) return
        io.execute {
            try { journal.append(edit) } catch (e: Throwable) { onError(e) }
        }
    }

    fun saveSnapshot(strokes: List<Stroke>, images: List<PageImage> = emptyList(), done: (() -> Unit)? = null) {
        io.execute {
            try {
                val tmp = File(snapshot.parentFile, snapshot.name + ".tmp")
                FileOutputStream(tmp).use { fos ->
                    PageCodec.write(fos, strokes, images)
                    fos.fd.sync()
                }
                if (!tmp.renameTo(snapshot)) {
                    snapshot.delete()
                    if (!tmp.renameTo(snapshot)) throw IOException("falha ao substituir ${snapshot.name}")
                }
                journal.clear()
            } catch (e: Throwable) {
                onError(e)
            } finally {
                done?.invoke()
            }
        }
    }

    fun close() = io.execute { journal.close() }

    fun deleteFiles() = io.execute {
        journal.clear()
        snapshot.delete()
    }
}
