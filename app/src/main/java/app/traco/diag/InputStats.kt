package app.traco.diag

/**
 * Métricas medidas no aparelho (não estimadas):
 *  - latência entrada→desenho: do timestamp do evento da caneta (relógio do kernel)
 *    até o fim do desenho na camada frontal. NÃO inclui composição e varredura do
 *    painel (o "fóton"); para isso é preciso câmera de alta velocidade.
 *  - tempo de CPU do desenho ao vivo por quadro.
 *  - taxa de amostragem da caneta (inclui pontos históricos agrupados).
 *
 * Escrita pela thread de renderização e pela principal; lida pela UI. Sincronizado (barato).
 */
class InputStats {
    private val latency = Ring(512)
    private val drawTime = Ring(512)
    private val frameTime = Ring(256)
    private var samples = 0L
    private var sampleWindowStart = 0L
    @Volatile var sampleRateHz = 0f; private set

    @Volatile var lastToolType = "-"
    @Volatile var lastPressure = 0f
    @Volatile var lastTilt = 0f
    @Volatile var lastButtons = 0
    @Volatile var lastKey = "-"
    @Volatile var stylusDevices = "-"
    @Volatile var frontBuffer = "-"
    @Volatile var palmRejected = 0

    // Contadores para diagnóstico de "nada aparece"
    @Volatile var framesDrawn = 0
    @Volatile var liveDraws = 0
    @Volatile var tilesRendered = 0
    @Volatile var tileFailures = 0
    @Volatile var pagesLoaded = 0
    @Volatile var strokesCommitted = 0
    @Volatile var touches = 0
    /** Último erro interno (mostrado na tela e no Logcat com a etiqueta "Traco"). */
    @Volatile var lastError: String? = null
    @Volatile var errorSeq = 0

    fun reportError(where: String, t: Throwable) {
        lastError = "$where: ${t.javaClass.simpleName}: ${t.message}"
        errorSeq++
        android.util.Log.e("Traco", "Erro em $where", t)
    }

    @Synchronized fun recordRender(latencyMs: Long, drawNanos: Long) {
        latency.add(latencyMs.toFloat())
        drawTime.add(drawNanos / 1_000_000f)
    }

    /** Tempo de composição de um quadro da página (blocos + traços pendentes). */
    @Synchronized fun recordFrame(nanos: Long) { frameTime.add(nanos / 1_000_000f) }

    @Synchronized fun recordSamples(count: Int, uptimeMs: Long) {
        if (sampleWindowStart == 0L) sampleWindowStart = uptimeMs
        samples += count
        val elapsed = uptimeMs - sampleWindowStart
        if (elapsed >= 500) {
            sampleRateHz = samples * 1000f / elapsed
            samples = 0; sampleWindowStart = uptimeMs
        }
    }

    @Synchronized fun resetSampling() { samples = 0; sampleWindowStart = 0 }

    data class Snapshot(
        val latP50: Float, val latP95: Float, val drawP50: Float, val drawP95: Float, val n: Int,
        val frameP50: Float, val frameP95: Float,
    )

    @Synchronized fun snapshot() = Snapshot(
        latency.percentile(0.5f), latency.percentile(0.95f),
        drawTime.percentile(0.5f), drawTime.percentile(0.95f), latency.size,
        frameTime.percentile(0.5f), frameTime.percentile(0.95f),
    )

    @Synchronized fun clear() { latency.clear(); drawTime.clear(); frameTime.clear() }

    private class Ring(capacity: Int) {
        private val data = FloatArray(capacity)
        private var pos = 0
        var size = 0; private set
        fun add(v: Float) { data[pos] = v; pos = (pos + 1) % data.size; if (size < data.size) size++ }
        fun clear() { pos = 0; size = 0 }
        fun percentile(p: Float): Float {
            if (size == 0) return Float.NaN
            val copy = data.copyOf(size)
            copy.sort()
            return copy[((size - 1) * p).toInt()]
        }
    }
}
