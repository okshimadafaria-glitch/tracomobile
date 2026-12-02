package app.traco.settings

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.traco.core.ink.EraserMode
import app.traco.core.ink.PenType
import kotlin.math.pow
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class FingerMode(val id: Int, val label: String, val hint: String) {
    ERASE(0, "Dedo apaga", "Um dedo apaga; dois dedos movem e dão zoom."),
    NAVIGATE(1, "Dedo navega", "Um dedo rola a página; dois dedos dão zoom."),
    SMART(2, "Inteligente", "Começou sobre a tinta: apaga. Começou no vazio: rola a página.");

    companion object { fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: NAVIGATE }
}

enum class PenButtonAction(val id: Int, val label: String) {
    ERASE_WHILE_HELD(0, "Apagar enquanto pressionado"),
    TOGGLE_ERASER(1, "Alternar caneta/borracha"),
    NONE(2, "Nenhuma ação");

    companion object { fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: ERASE_WHILE_HELD }
}

enum class ThemeMode(val id: Int, val label: String) {
    SYSTEM(0, "Sistema"), LIGHT(1, "Claro"), DARK(2, "Escuro");

    companion object { fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: DARK }
}

enum class ToolbarPosition(val id: Int, val label: String) {
    TOP(0, "Topo"), BOTTOM(1, "Base");

    companion object { fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: TOP }
}

/** Estilo do apontador: Marcador temporário sólido (estilo Notability) ou Laser luminoso. */
enum class LaserMode(val id: Int, val label: String) {
    MARKER(0, "Marcador que some"),
    GLOW(1, "Laser luminoso");

    companion object { fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: MARKER }
}

/**
 * Cronômetro de aula (Ajustes → Cronômetro). Regressivo (timer) ou progressivo (cronômetro).
 * O relógio de referência é [nowMs], atualizado pelo TimerTicker enquanto roda; ler [displaySeconds]
 * na composição é puro (não altera estado).
 */
class ClassroomTimer {
    var isCountdown by mutableStateOf(true)
    var durationSec by mutableIntStateOf(5 * 60)
    var running by mutableStateOf(false); private set
    var showFloatingBadge by mutableStateOf(true)
    var beepOnFinish by mutableStateOf(true)
    /** Incrementa a cada término (o ticker usa para tocar o aviso uma vez só). */
    var finishCount by mutableIntStateOf(0); private set
    var nowMs by mutableLongStateOf(SystemClock.uptimeMillis())
    private var baseElapsedMs by mutableLongStateOf(0L)
    private var startedUptimeMs by mutableLongStateOf(0L)

    private fun elapsedMs(now: Long): Long =
        baseElapsedMs + if (running) (now - startedUptimeMs).coerceAtLeast(0L) else 0L

    /** Segundos a mostrar: restantes (regressivo) ou decorridos (progressivo). */
    val displaySeconds: Int
        get() {
            val el = (elapsedMs(nowMs) / 1000L).toInt()
            return if (isCountdown) (durationSec - el).coerceAtLeast(0) else el
        }

    /** Fração concluída (0..1) no modo regressivo. */
    val progress: Float
        get() = if (!isCountdown || durationSec <= 0) 0f
        else (elapsedMs(nowMs).toFloat() / (durationSec * 1000f)).coerceIn(0f, 1f)

    /** Chamado pelo ticker: avança o relógio e encerra o regressivo ao chegar a zero. */
    fun tick(now: Long = SystemClock.uptimeMillis()) {
        nowMs = now
        if (running && isCountdown && elapsedMs(now) >= durationSec * 1000L) {
            baseElapsedMs = durationSec * 1000L
            running = false
            finishCount++
        }
    }

    val isFinished: Boolean
        get() = isCountdown && !running && baseElapsedMs >= durationSec * 1000L && durationSec > 0

    val isActiveOrPaused: Boolean
        get() = running || baseElapsedMs > 0L

    fun toggle() {
        val now = SystemClock.uptimeMillis()
        if (running) {
            baseElapsedMs += (now - startedUptimeMs).coerceAtLeast(0L)
            running = false
        } else {
            if (isCountdown && baseElapsedMs >= durationSec * 1000L) baseElapsedMs = 0L
            startedUptimeMs = now
            running = true
        }
        nowMs = now
    }

    fun reset() {
        running = false
        baseElapsedMs = 0L
        nowMs = SystemClock.uptimeMillis()
    }

    fun setMode(countdown: Boolean) {
        if (countdown == isCountdown) return
        isCountdown = countdown
        reset()
    }

    fun setPresetMinutes(minutes: Int) {
        isCountdown = true
        durationSec = (minutes * 60).coerceIn(10, 180 * 60)
        reset()
    }

    fun adjustSeconds(deltaSec: Int) {
        durationSec = (durationSec + deltaSec).coerceIn(15, 180 * 60)
        if (baseElapsedMs > durationSec * 1000L) baseElapsedMs = 0L
    }
}

/**
 * Preferências persistentes e observáveis pelo Compose.
 */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("traco_settings", Context.MODE_PRIVATE)
    val timer = ClassroomTimer()

    private inner class IntPref(private val key: String, default: Int) : ReadWriteProperty<Any?, Int> {
        private val state = mutableIntStateOf(prefs.getInt(key, default))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.intValue
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            state.intValue = value; prefs.edit().putInt(key, value).apply()
        }
    }

    private inner class FloatPref(private val key: String, default: Float) : ReadWriteProperty<Any?, Float> {
        private val state = mutableFloatStateOf(prefs.getFloat(key, default))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.floatValue
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) {
            state.floatValue = value; prefs.edit().putFloat(key, value).apply()
        }
    }

    private inner class StringPref(private val key: String, default: String) : ReadWriteProperty<Any?, String> {
        private val state = mutableStateOf(prefs.getString(key, default) ?: default)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
            state.value = value; prefs.edit().putString(key, value).apply()
        }
    }

    private inner class BoolPref(private val key: String, default: Boolean) : ReadWriteProperty<Any?, Boolean> {
        private val state = mutableStateOf(prefs.getBoolean(key, default))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            state.value = value; prefs.edit().putBoolean(key, value).apply()
        }
    }

    // ---------------------------------------------------------------- entrada
    private var fingerModeId by IntPref("finger_mode_v2", FingerMode.NAVIGATE.id)
    var fingerMode: FingerMode
        get() = FingerMode.fromId(fingerModeId)
        set(v) { fingerModeId = v.id }

    var fingerDrawEnabled by BoolPref("finger_draw_enabled", false)
    var palmRejection by BoolPref("palm_rejection", true)
    var palmSizeMm by FloatPref("palm_size_mm_v2", 18f)
    var palmWindowMs by IntPref("palm_window_ms_v2", 240)

    /** Sensibilidade global legada (-1..+1). */
    var pressureSensitivity by FloatPref("pressure_sensitivity", 0f)
    val pressureGamma: Float get() = 2.0.pow(-pressureSensitivity.toDouble()).toFloat()

    var smoothing by FloatPref("smoothing", 0.35f)
    var prediction by BoolPref("prediction", true)

    private var penButtonId by IntPref("pen_button", PenButtonAction.ERASE_WHILE_HELD.id)
    var penButton: PenButtonAction
        get() = PenButtonAction.fromId(penButtonId)
        set(v) { penButtonId = v.id }

    var twoFingerTapUndo by BoolPref("two_finger_undo", true)
    var fingerDrawsWithoutStylus by BoolPref("finger_draw_no_stylus", true)

    // ---------------------------------------------------------------- interface
    private var themeId by IntPref("theme_v2", ThemeMode.DARK.id)
    var theme: ThemeMode
        get() = ThemeMode.fromId(themeId)
        set(v) { themeId = v.id }

    private var toolbarId by IntPref("toolbar_pos", ToolbarPosition.TOP.id)
    var toolbarPosition: ToolbarPosition
        get() = ToolbarPosition.fromId(toolbarId)
        set(v) { toolbarId = v.id }

    var showSubToolbar by BoolPref("show_sub_toolbar", true)
    var keepScreenOn by BoolPref("keep_screen_on", true)
    var rectangularSelection by BoolPref("rect_selection", false)
    var showDiagnostics by BoolPref("diagnostics", false)

    private var barToolsRaw by StringPref("bar_tools_v3", "pen,highlighter,eraser,lasso,shapes,table,image,laser")
    var barTools: List<String>
        get() = barToolsRaw.split(',').filter { it.isNotBlank() }
        set(v) { barToolsRaw = v.joinToString(",") }

    var shapeHold by BoolPref("shape_hold", true)
    var shapeHoldMs by IntPref("shape_hold_ms", 500)

    var paperTone by IntPref("paper_tone", 1)
    var paperGrain by BoolPref("paper_grain", true)

    // ---------------------------------------------------------------- Laser estilo Notability + Brilho
    private var laserModeId by IntPref("laser_mode", LaserMode.MARKER.id)
    var laserMode: LaserMode
        get() = LaserMode.fromId(laserModeId)
        set(v) { laserModeId = v.id }

    var laserColor by IntPref("laser_color", 0xFFFF3B30.toInt())
    /** Espessura em dp do marcador temporário / laser. */
    var laserWidthDp by FloatPref("laser_width_dp", 14f)

    // ---------------------------------------------------------------- ferramentas & calibração por caneta
    private var eraserModeId by IntPref("eraser_mode", EraserMode.STROKE.id)
    var eraserMode: EraserMode
        get() = EraserMode.fromId(eraserModeId)
        set(v) { eraserModeId = v.id }
    var eraserRadius by FloatPref("eraser_radius", 40f)

    private val defaultColors = mapOf(
        PenType.BALLPOINT to 0xFF1F2329.toInt(),
        PenType.FOUNTAIN to 0xFF1E3A8A.toInt(),
        PenType.PENCIL to 0xE0404040.toInt(),
        PenType.HIGHLIGHTER to 0x66FFD400,
        PenType.BRUSH to 0xFFB42318.toInt(),
        PenType.FINELINER to 0xFF1F2329.toInt(),
    )
    private val defaultWidths = mapOf(
        PenType.BALLPOINT to 5f, PenType.FOUNTAIN to 9f, PenType.PENCIL to 4.5f, PenType.HIGHLIGHTER to 55f,
        PenType.BRUSH to 16f, PenType.FINELINER to 3.5f,
    )
    private val defaultSharpness = mapOf(
        PenType.BALLPOINT to 0.35f, PenType.FOUNTAIN to 0.55f, PenType.PENCIL to 0.25f, PenType.HIGHLIGHTER to 0f,
        PenType.BRUSH to 0.80f, PenType.FINELINER to 0f,
    )
    private val defaultSensitivity = mapOf(
        PenType.BALLPOINT to 0.50f, PenType.FOUNTAIN to 0.55f, PenType.PENCIL to 0.45f, PenType.HIGHLIGHTER to 0.50f,
        PenType.BRUSH to 0.70f, PenType.FINELINER to 0.50f,
    )
    private val defaultFlatness = mapOf(
        PenType.BALLPOINT to 0f, PenType.FOUNTAIN to 0.60f, PenType.PENCIL to 0f, PenType.HIGHLIGHTER to 0f,
        PenType.BRUSH to 0.15f, PenType.FINELINER to 0f,
    )
    private val defaultStabilization = mapOf(
        PenType.BALLPOINT to 0.35f, PenType.FOUNTAIN to 0.45f, PenType.PENCIL to 0.25f, PenType.HIGHLIGHTER to 0.40f,
        PenType.BRUSH to 0.50f, PenType.FINELINER to 0.40f,
    )

    val penColors = mutableStateListOf<Int>().apply {
        PenType.entries.forEach { add(prefs.getInt("pen_${it.id}_color", defaultColors.getValue(it))) }
    }
    val penWidths = mutableStateListOf<Float>().apply {
        PenType.entries.forEach { add(prefs.getFloat("pen_${it.id}_width", defaultWidths.getValue(it))) }
    }
    val penDashes = mutableStateListOf<Int>().apply {
        PenType.entries.forEach { add(prefs.getInt("pen_${it.id}_dash", 0)) }
    }
    /** Calibração individual por caneta (estilo Goodnotes 6): Nitidez, Sensibilidade, Achatamento, Estabilização (0..1). */
    val penSharpness = mutableStateListOf<Float>().apply {
        PenType.entries.forEach { add(prefs.getFloat("pen_${it.id}_sharp", defaultSharpness.getValue(it))) }
    }
    val penSensitivity = mutableStateListOf<Float>().apply {
        PenType.entries.forEach { add(prefs.getFloat("pen_${it.id}_sens", defaultSensitivity.getValue(it))) }
    }
    val penFlatness = mutableStateListOf<Float>().apply {
        PenType.entries.forEach { add(prefs.getFloat("pen_${it.id}_flat", defaultFlatness.getValue(it))) }
    }
    val penStabilization = mutableStateListOf<Float>().apply {
        PenType.entries.forEach { add(prefs.getFloat("pen_${it.id}_stab", defaultStabilization.getValue(it))) }
    }

    fun gammaForPen(pen: PenType): Float {
        // 0.5 = neutra (gamma 1.0); > 0.5 mais macia/sensível; < 0.5 mais firme.
        val s = (penSensitivity[pen.id] - 0.5f) * 2f
        return 2.0.pow(-s.toDouble()).toFloat()
    }

    fun setPenSharpness(pen: PenType, v: Float) {
        val c = v.coerceIn(0f, 1f)
        penSharpness[pen.id] = c
        prefs.edit().putFloat("pen_${pen.id}_sharp", c).apply()
    }

    fun setPenSensitivity(pen: PenType, v: Float) {
        val c = v.coerceIn(0f, 1f)
        penSensitivity[pen.id] = c
        prefs.edit().putFloat("pen_${pen.id}_sens", c).apply()
    }

    fun setPenFlatness(pen: PenType, v: Float) {
        val c = v.coerceIn(0f, 1f)
        penFlatness[pen.id] = c
        prefs.edit().putFloat("pen_${pen.id}_flat", c).apply()
    }

    fun setPenStabilization(pen: PenType, v: Float) {
        val c = v.coerceIn(0f, 1f)
        penStabilization[pen.id] = c
        smoothing = c
        prefs.edit().putFloat("pen_${pen.id}_stab", c).apply()
    }

    fun resetPenCalibration(pen: PenType) {
        setPenSharpness(pen, defaultSharpness.getValue(pen))
        setPenSensitivity(pen, defaultSensitivity.getValue(pen))
        setPenFlatness(pen, defaultFlatness.getValue(pen))
        setPenStabilization(pen, defaultStabilization.getValue(pen))
    }

    fun setPenDash(pen: PenType, dash: Int) {
        penDashes[pen.id] = dash
        prefs.edit().putInt("pen_${pen.id}_dash", dash).apply()
    }

    fun setPenColor(pen: PenType, color: Int) {
        penColors[pen.id] = color
        prefs.edit().putInt("pen_${pen.id}_color", color).apply()
        pushRecent(color or (0xFF shl 24))
    }

    fun setPenWidth(pen: PenType, width: Float) {
        penWidths[pen.id] = width
        prefs.edit().putFloat("pen_${pen.id}_width", width).apply()
    }

    val favoriteColors = mutableStateListOf<Int>().apply {
        val defaults = listOf(0xFF1F2329, 0xFF1E3A8A, 0xFF2563EB, 0xFFD92D20, 0xFF0F7B4F, 0xFFE8590C, 0xFF7A3FD1, 0xFFD6336C).map { it.toInt() }
        val saved = loadList("fav_colors", defaults)
        addAll(saved.take(8))
        while (size < 8) add(defaults[size])
    }
    val recentColors = mutableStateListOf<Int>().apply { addAll(loadList("recent_colors", emptyList())) }

    fun setFavorite(index: Int, color: Int) {
        if (index in favoriteColors.indices) {
            favoriteColors[index] = color
            saveList("fav_colors", favoriteColors)
        }
    }

    private fun pushRecent(color: Int) {
        recentColors.remove(color)
        recentColors.add(0, color)
        while (recentColors.size > 8) recentColors.removeAt(recentColors.lastIndex)
        saveList("recent_colors", recentColors)
    }

    private fun loadList(key: String, default: List<Int>): List<Int> {
        val raw = prefs.getString(key, null) ?: return default
        return raw.split(',').mapNotNull { it.trim().toLongOrNull()?.toInt() }
    }

    private fun saveList(key: String, list: List<Int>) {
        prefs.edit().putString(key, list.joinToString(",") { (it.toLong() and 0xffffffffL).toString() }).apply()
    }
}
