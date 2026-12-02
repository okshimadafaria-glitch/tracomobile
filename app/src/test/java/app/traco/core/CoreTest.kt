package app.traco.core

import app.traco.core.ink.Box
import app.traco.core.ink.CurveSampler
import app.traco.core.ink.EraseSession
import app.traco.core.ink.Eraser
import app.traco.core.ink.EraserMode
import app.traco.core.ink.Geo
import app.traco.core.ink.History
import app.traco.core.ink.PageModel
import app.traco.core.ink.PenType
import app.traco.core.ink.SampleBuffer
import app.traco.core.ink.Stroke
import app.traco.core.ink.StrokeBuilder
import app.traco.core.ink.StrokeStyle
import app.traco.core.store.PageCodec
import app.traco.core.store.PageStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor

class CoreTest {
    private val style = StrokeStyle(PenType.BALLPOINT, 0xFF000000.toInt(), 5f)
    private val direct = Executor { it.run() }

    private fun line(id: Long, x0: Float, x1: Float, y: Float, n: Int = 50): Stroke {
        val xs = FloatArray(n) { x0 + (x1 - x0) * it / (n - 1) }
        return Stroke(id, id, style, xs, FloatArray(n) { y }, FloatArray(n) { 0.5f }, IntArray(n) { it * 4 })
    }

    @Test fun segmentDistance() {
        assertEquals(0f, Geo.segSegDistSq(0f, 0f, 10f, 10f, 0f, 10f, 10f, 0f), 1e-6f)
        assertEquals(25f, Geo.segSegDistSq(0f, 0f, 10f, 0f, 0f, 5f, 10f, 5f), 1e-4f)
    }

    @Test fun samplerPassesThroughControlPoints() {
        val xs = floatArrayOf(0f, 100f, 200f); val ys = floatArrayOf(0f, 50f, 0f); val ws = floatArrayOf(4f, 4f, 4f)
        val out = SampleBuffer()
        CurveSampler.sample(xs, ys, ws, 3, 2f, out)
        assertEquals(200f, out.xs[out.size - 1], 1e-3f)
        assertEquals(0f, out.ys[out.size - 1], 1e-3f)
        var found = false
        for (i in 0 until out.size) if (kotlin.math.abs(out.xs[i] - 100f) < 1e-3f && kotlin.math.abs(out.ys[i] - 50f) < 1e-3f) found = true
        assertTrue(found)
    }

    @Test fun builderEndsAtPenLift() {
        val b = StrokeBuilder(style, 0.5f, 0L)
        for (i in 0..100) b.add(i * 3f, 0f, 0.5f, i * 4L)
        val s = b.finish(1, 1)!!
        assertEquals(300f, s.xs.last(), 1e-3f)
    }

    @Test fun builderDropsCapacitiveLiftOffHook() {
        val b = StrokeBuilder(style, 0.35f, 0L, viewScale = 1f)
        for (i in 0..20) b.add(i * 5f, 0f, 0.6f, i * 4L)
        // Última amostra volta 1,2 unidade para trás (gancho típico ao desencostar a ponta).
        b.add(98.8f, 0.3f, 0.05f, 84L)
        val s = b.finish(1, 1)!!
        assertTrue("não deve voltar no gancho final", s.xs.last() >= 98.8f && s.xs[s.size - 1] >= s.xs[s.size - 2] - 0.1f)
    }

    @Test fun centripetalSamplerDoesNotOvershootUnevenSpacing() {
        // Segmento longo seguido de segmento curto: Catmull-Rom uniforme criaria laço/overshoot enorme.
        val xs = floatArrayOf(0f, 200f, 202f, 202f)
        val ys = floatArrayOf(0f, 0f, 2f, 150f)
        val ws = floatArrayOf(5f, 5f, 5f, 5f)
        val out = SampleBuffer()
        CurveSampler.sample(xs, ys, ws, 4, 1f, out)
        for (i in 0 until out.size) {
            assertTrue("overshoot em X: ${out.xs[i]}", out.xs[i] in -2f..206f)
            assertTrue("overshoot em Y: ${out.ys[i]}", out.ys[i] in -4f..152f)
        }
    }

    @Test fun viewportZoomAndPanKeepsFocalPointPinned() {
        val vp = app.traco.ui.canvas.Viewport()
        vp.setDoc(2100f, 15000f)
        vp.setViewSize(1600, 2560)
        vp.fitWidth(500f)
        val before = vp.toDoc(600f, 900f, FloatArray(2))
        // Dedos movem de (600, 900) para (650, 940) ampliando 2.4x simultaneamente.
        vp.zoomAndPan(2.4f, 600f, 900f, 650f, 940f)
        val after = vp.toDoc(650f, 940f, FloatArray(2))
        assertEquals(before[0], after[0], 0.5f)
        assertEquals(before[1], after[1], 0.5f)
    }

    @Test fun strokeEraserRemovesTouchedStrokeOnly() {
        val page = PageModel()
        page.add(line(1, 0f, 100f, 0f)); page.add(line(2, 0f, 100f, 200f))
        val session = EraseSession(page, EraserMode.STROKE, 10f)
        assertNotNull(session.erase(50f, -30f, 50f, 30f)) // cruza só o traço 1 entre dois eventos
        assertNull(page[1]); assertNotNull(page[2])
        assertEquals(1, session.toEdit().removed.size)
    }

    @Test fun precisionEraserSplitsInTwo() {
        val s = line(1, 0f, 100f, 0f)
        val ids = generateSequence(10L) { it + 1 }.iterator()
        val parts = Eraser.split(s, 50f, -20f, 50f, 20f, 5f) { ids.next() }!!
        assertEquals(2, parts.size)
        assertTrue(parts[0].xs.last() < 50f - 5f)
        assertTrue(parts[1].xs.first() > 50f + 5f)
        assertNull(Eraser.split(s, 50f, 100f, 60f, 100f, 5f) { ids.next() })
    }

    @Test fun eraseThenUndoRestores() {
        val page = PageModel(); val history = History()
        page.add(line(1, 0f, 100f, 0f))
        val session = EraseSession(page, EraserMode.PRECISION, 5f)
        session.erase(50f, -20f, 50f, 20f)
        history.push(session.toEdit())
        assertEquals(2, page.strokeCount)
        page.apply(history.undo()!!)
        assertEquals(1, page.strokeCount); assertNotNull(page[1])
        page.apply(history.redo()!!)
        assertEquals(2, page.strokeCount); assertNull(page[1])
    }

    @Test fun revertLeavesPageUntouched() {
        val page = PageModel()
        page.add(line(1, 0f, 100f, 0f))
        val session = EraseSession(page, EraserMode.PRECISION, 5f)
        session.erase(30f, -20f, 30f, 20f)
        session.erase(70f, -20f, 70f, 20f) // apaga também um pedaço criado neste gesto
        session.revert()
        assertEquals(1, page.strokeCount); assertNotNull(page[1])
    }

    @Test fun spatialQuery() {
        val page = PageModel()
        for (i in 0 until 1000) page.add(line(i + 1L, 0f, 50f, i * 30f, 5))
        val hits = page.query(Box(0f, 300f, 50f, 330f))
        assertTrue(hits.size in 2..4)
    }

    @Test fun codecRoundTrip() {
        val strokes = listOf(line(1, 0f, 100f, 0f), line(2, 5f, 10f, 3f, 2))
        val img = app.traco.core.ink.PageImage(10, 10, "img_1.png", 120f, 240f, 400f, 300f, 15f, 1f, 999L)
        val bytes = ByteArrayOutputStream().also { PageCodec.write(it, strokes, listOf(img)) }.toByteArray()
        val content = PageCodec.readContent(ByteArrayInputStream(bytes))
        assertEquals(2, content.strokes.size)
        assertEquals(1, content.images.size)
        assertEquals("img_1.png", content.images[0].fileName)
        assertEquals(15f, content.images[0].rotationDeg, 1e-3f)
        assertTrue(content.strokes[0].xs.contentEquals(strokes[0].xs))
        assertEquals(strokes[1].style, content.strokes[1].style)
    }

    @Test fun strokeTransformMovesScalesAndRecolors() {
        val s = line(1, 0f, 100f, 50f, 10)
        val t = s.transformed(newId = 9, dx = 25f, dy = -10f, scaleX = 2f, scaleY = 2f, pivotX = 50f, pivotY = 50f, newColor = 0xFFFF0000.toInt())
        assertEquals(9L, t.id)
        assertEquals(-25f, t.xs.first(), 1e-3f)
        assertEquals(175f, t.xs.last(), 1e-3f)
        assertEquals(40f, t.ys.first(), 1e-3f)
        assertEquals(0xFFFF0000.toInt(), t.style.color)
    }

    @Test fun penCalibrationCodecAndLayerZOrder() {
        val calibrated = StrokeStyle(PenType.FOUNTAIN, 0xFF123456.toInt(), 9f, pressureGamma = 0.8f, dash = 0, tipSharpness = 0.82f, tipFlatness = 0.74f)
        val st = Stroke(1, 5, calibrated, floatArrayOf(0f, 20f, 40f), floatArrayOf(0f, 10f, 0f), floatArrayOf(0.4f, 0.8f, 0.4f), intArrayOf(0, 4, 8))
        val bytes = ByteArrayOutputStream().also { PageCodec.write(it, listOf(st)) }.toByteArray()
        val back = PageCodec.read(ByteArrayInputStream(bytes)).single()
        assertEquals(0.82f, back.style.tipSharpness, 1e-4f)
        assertEquals(0.74f, back.style.tipFlatness, 1e-4f)

        val page = PageModel()
        page.add(line(1, 0f, 10f, 0f))
        page.add(line(2, 0f, 10f, 10f))
        val sentBack = line(1, 0f, 10f, 0f).transformed(newId = page.newId(), newZ = page.minZ())
        page.remove(1)
        page.add(sentBack)
        assertEquals(sentBack.id, page.all().first().id)
    }

    @Test fun journalRecoversAfterCrashAndIgnoresTornTail() {
        val dir = Files.createTempDirectory("traco").toFile()
        val store = PageStore(dir, "p", direct)
        store.saveSnapshot(listOf(line(1, 0f, 10f, 0f)))
        store.record(app.traco.core.ink.Edit(emptyList(), listOf(line(2, 0f, 10f, 5f))))
        store.record(app.traco.core.ink.Edit(listOf(line(1, 0f, 10f, 0f)), emptyList()))
        store.close()
        // Simula queda no meio de uma escrita: bytes lixo no fim do journal.
        File(dir, "p.journal").appendBytes(byteArrayOf(0, 0, 1, 0, 9, 9))
        val loaded = PageStore(dir, "p", direct).load()
        assertEquals(listOf(2L), loaded.map { it.id })
        assertFalse(File(dir, "p.ink.tmp").exists())
    }
}

class DocTest {
    private val spec = app.traco.core.doc.PageSpec(2100f, 2970f, app.traco.core.doc.PaperType.BLANK)

    @Test fun layoutStacksPagesAndFindsThem() {
        val layout = app.traco.core.doc.DocumentLayout(List(5) { spec }, gap = 70f)
        assertEquals(1, layout.pageAt(1000f, layout.rects[1].top + 10f))
        assertEquals(-1, layout.pageAt(1000f, layout.rects[1].bottom + 30f)) // no vão
        assertEquals(2, layout.nearestPage(layout.rects[1].bottom + 50f))
        assertEquals(1..2, layout.pagesIn(Box(0f, layout.rects[1].top, 10f, layout.rects[2].top + 5f)))
    }

    @Test fun invalidationLogMarksOnlyIntersectingTiles() {
        val log = app.traco.core.doc.InvalidationLog(capacity = 4)
        log.add(5, Box(0f, 0f, 10f, 10f))
        assertTrue(log.isStale(Box(5f, 5f, 20f, 20f), 4))
        assertFalse(log.isStale(Box(50f, 50f, 60f, 60f), 4))
        assertFalse(log.isStale(Box(5f, 5f, 20f, 20f), 5))
        repeat(5) { log.add(10L + it, Box(1000f, 1000f, 1001f, 1001f)) }
        assertTrue(log.isStale(Box(50f, 50f, 60f, 60f), 6)) // histórico perdido: conservador
    }

    @Test fun docHistoryUndoesMultiPageOperation() {
        val h = app.traco.core.doc.DocHistory()
        val s = Stroke(1, 1, StrokeStyle(PenType.BALLPOINT, 0, 5f), floatArrayOf(0f, 1f), floatArrayOf(0f, 1f), floatArrayOf(.5f, .5f), intArrayOf(0, 4))
        h.push(listOf(app.traco.core.doc.PageEdit(0, app.traco.core.ink.Edit(emptyList(), listOf(s))),
            app.traco.core.doc.PageEdit(2, app.traco.core.ink.Edit(listOf(s), emptyList()))))
        val undo = h.undo()!!
        assertEquals(listOf(2, 0), undo.map { it.page })
        assertEquals(1, undo[1].edit.removed.size)
        assertTrue(h.canRedo)
    }
}

class ShapeTest {
    private fun circle(n: Int = 80, jitter: Float = 3f): Pair<FloatArray, FloatArray> {
        val r = java.util.Random(1)
        val xs = FloatArray(n) { 200f + 100f * kotlin.math.cos(it * 2 * Math.PI / (n - 1)).toFloat() + (r.nextFloat() - .5f) * jitter }
        val ys = FloatArray(n) { 200f + 100f * kotlin.math.sin(it * 2 * Math.PI / (n - 1)).toFloat() + (r.nextFloat() - .5f) * jitter }
        return xs to ys
    }

    @Test fun recognizesLine() {
        val xs = FloatArray(30) { it * 10f }; val ys = FloatArray(30) { (it % 2) * 2f }
        val res = app.traco.core.ink.ShapeRecognizer.recognize(xs, ys, 30)!!
        assertEquals(1, res.size)
    }

    @Test fun recognizesCircle() {
        val (xs, ys) = circle()
        val res = app.traco.core.ink.ShapeRecognizer.recognize(xs, ys, xs.size)!!
        // Círculo limpo: todos os pontos a ~100 do centro.
        val p = res[0]
        for (i in 0 until p.size / 2) {
            val d = kotlin.math.hypot(p[2 * i] - 200f, p[2 * i + 1] - 200f)
            assertTrue(kotlin.math.abs(d - 100f) < 8f)
        }
    }

    @Test fun recognizesRectangle() {
        val pts = ArrayList<Float>()
        fun seg(x0: Float, y0: Float, x1: Float, y1: Float) { for (i in 0 until 20) { val t = i / 20f; pts.add(x0 + (x1 - x0) * t); pts.add(y0 + (y1 - y0) * t) } }
        seg(0f, 0f, 300f, 2f); seg(300f, 2f, 302f, 200f); seg(302f, 200f, 1f, 198f); seg(1f, 198f, 0f, 3f)
        val xs = FloatArray(pts.size / 2) { pts[2 * it] }; val ys = FloatArray(pts.size / 2) { pts[2 * it + 1] }
        val res = app.traco.core.ink.ShapeRecognizer.recognize(xs, ys, xs.size)!!
        val p = res[0]
        assertEquals(0f, p[0], 0.5f); assertEquals(0f, p[1], 3.5f) // canto superior esquerdo alinhado
    }

    @Test fun scribbleIsNotAShape() {
        val xs = floatArrayOf(0f, 50f, 10f, 60f, 20f, 70f, 30f, 80f); val ys = floatArrayOf(0f, 40f, 80f, 10f, 90f, 5f, 70f, 120f)
        assertNull(app.traco.core.ink.ShapeRecognizer.recognize(xs, ys, xs.size))
    }

    @Test fun everyGalleryShapeBuilds() {
        for (k in app.traco.core.ink.ShapeKind.entries) {
            val res = app.traco.core.ink.ShapeFactory.build(k, 10f, 10f, 210f, 160f)
            assertTrue("${k.name} vazio", res.isNotEmpty() && res.all { it.size >= 4 })
        }
    }
}
