package app.traco

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.traco.data.LibraryRepository
import app.traco.diag.InputStats
import app.traco.settings.AppSettings
import app.traco.ui.canvas.InkCanvasView
import app.traco.ui.components.TimerTicker
import app.traco.ui.editor.EditorScreen
import app.traco.ui.library.LibraryScreen
import app.traco.ui.theme.TracoTheme

class MainActivity : ComponentActivity() {
    private lateinit var settings: AppSettings
    private lateinit var repo: LibraryRepository
    private val stats = InputStats()
    private var activeCanvas: InkCanvasView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = AppSettings(this)
        repo = LibraryRepository(this)
        setContent {
            TracoTheme(settings.theme) {
                TimerTicker(settings.timer)
                var openId by rememberSaveable { mutableStateOf<String?>(null) }
                val id = openId
                if (id != null && repo.get(id) != null) {
                    EditorScreen(
                        notebookId = id, repo = repo, settings = settings, stats = stats,
                        onClose = { openId = null },
                        registerCanvas = { activeCanvas = it },
                    )
                } else {
                    LibraryScreen(repo = repo, settings = settings, onOpen = { openId = it })
                }
            }
        }
    }

    /** Teclado externo e botões da caneta que chegam como teclas. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (activeCanvas?.handleKeyEvent(event) == true) return true
        return super.dispatchKeyEvent(event)
    }
}
