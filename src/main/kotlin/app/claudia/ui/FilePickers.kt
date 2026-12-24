package app.claudia.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.claudia.Claudia
import app.claudia.i18n.tr
import java.awt.Dimension
import java.io.File

/**
 * Ordnerwahl: ruft den übergebenen Rückruf nur auf, wenn wirklich ein Ordner gewählt wurde. Dessen Ergebnis wie bei
 * [PickRequest.onPick]: null = übernommen, sonst der Grund, warum es gerade nicht geht.
 */
typealias FolderPicker = ((File) -> String?) -> Unit

/** Arbeitsordner wechseln (Seitenleiste auf- wie eingeklappt, Strg+O): gilt dem Tab, der beim Aufruf angezeigt wird. */
internal fun changeWorkspace(app: Claudia, pickFolder: FolderPicker) {
    val tab = app.activeTab.value
    pickFolder { app.pickWorkspace(tab, it) }
}

enum class PickMode { FOLDER, FILE, SAVE }

/**
 * Eine Bitte an den [BauhausFilePickerDialog]. [types] = Endungen ohne Punkt in Kleinbuchstaben (null = alle; beim Speichern
 * wird sonst die erste ergänzt), [multiple] = mehrere Dateien, [suggested] = vorgeschlagener Dateiname beim Speichern.
 * [onPick] folgt nur bei einer Auswahl, nicht beim Abbrechen; null = übernommen, sonst zeigt das Fenster den gelieferten Grund
 * und bleibt offen. Das Fenster sperrt nichts: bis zur Auswahl kann sich in der App alles geändert haben (anderer Tab
 * angezeigt, Auftrag gestartet, Einstellungen geschlossen) – [onPick] muss sein Ziel deshalb selbst festhalten und prüfen.
 */
class PickRequest(val title: String, val mode: PickMode, val start: File? = null, val types: List<String>? = null, val multiple: Boolean = false,
                  val suggested: String = "", val onPick: (List<File>) -> String?)

/** Das eine Auswahlfenster der App ([FilePickerWindow]); alle Fenster teilen sich diesen Zustand. */
class FilePickerState {
    var request by mutableStateOf<PickRequest?>(null)
        private set
    /** Zählt die Aufrufe: bei jedem kommt das Fenster nach vorn. */
    var raise by mutableStateOf(0)
        private set
    val isOpen: Boolean get() = request != null
    /** Öffnen; ein schon offenes Fenster übernimmt die neue Bitte (die alte gilt als abgebrochen). */
    fun open(r: PickRequest) { request = r; raise++ }
    fun close() { request = null }
    /** Nur schließen, wenn noch [r] gezeigt wird (nicht eine inzwischen neu gestellte Bitte). */
    fun close(r: PickRequest) { if (request === r) request = null }
    fun folder(start: File, onPick: (File) -> String?) = open(PickRequest(tr("Arbeitsordner wählen"), PickMode.FOLDER, start) { onPick(it.first()) })
}

/** Auswahlfenster der App; [ClaudiaTheme] stellt es bereit. */
val LocalFilePicker = staticCompositionLocalOf { FilePickerState() }

/** Fenstertitel, z. B. `Arbeitsordner wählen – CLAUDiA`. */
fun pickerTitle(r: PickRequest): String = r.title + " – CLAUDiA"

/** Inhalt des Auswahlfensters; eine neue Bitte beginnt mit frischem Zustand. */
@Composable
internal fun FilePickerHost(state: FilePickerState) {
    state.request?.let { r -> key(r) { BauhausFilePickerDialog(r) { state.close(r) } } }
}

/** Eigenes, nicht-modales Fenster der Datei- und Ordnerauswahl; höchstens eines, solange [FilePickerState.isOpen]. */
@Composable
fun FilePickerWindow(files: FilePickerState, dark: Boolean, palette: Palette) {
    val request = files.request ?: return
    val state = rememberWindowState(size = DpSize(720.dp, 520.dp), position = WindowPosition(Alignment.Center))
    val icon = remember { BitmapPainter(Signet.icon(256).toComposeImageBitmap()) }
    Window(onCloseRequest = { files.close() }, title = pickerTitle(request), icon = icon, state = state,
        // Rückfall, falls gerade kein Bedienelement den Fokus hat; sonst wertet der Inhalt Esc aus
        onKeyEvent = { e -> (e.type == KeyEventType.KeyDown && e.key == Key.Escape).also { if (it) files.close() } }) {
        window.minimumSize = Dimension(560, 400)
        LaunchedEffect(files.raise) { state.isMinimized = false; window.toFront(); window.requestFocus() }
        ClaudiaTheme(dark, palette, files) { FilePickerHost(files) }
    }
}

/** Alle Dateiauswahlen der App (Tests ersetzen die Funktionen). */
object FilePickers {
    /** Mehrere Dateien zum Anhängen wählen. */
    var attach: (FilePickerState, (List<File>) -> String?) -> Unit = { p, done ->
        p.open(PickRequest(tr("Dateien anhängen"), PickMode.FILE, multiple = true, onPick = done))
    }
    /** Ziel für den Setup-Export. */
    var saveZip: (FilePickerState, suggested: String, (File) -> String?) -> Unit = { p, name, done ->
        p.open(PickRequest(tr("Setup exportieren (.zip)"), PickMode.SAVE, types = listOf("zip"), suggested = name) { done(it.first()) })
    }
    /** Setup-Archiv zum Import wählen. */
    var openZip: (FilePickerState, (File) -> String?) -> Unit = { p, done ->
        p.open(PickRequest(tr("Setup importieren (.zip)"), PickMode.FILE, types = listOf("zip")) { done(it.first()) })
    }
    /** Eigenes Hintergrundbild wählen. */
    var openImage: (FilePickerState, (File) -> String?) -> Unit = { p, done ->
        p.open(PickRequest(tr("Hintergrundbild wählen"), PickMode.FILE, types = BACKDROP_TYPES) { done(it.first()) })
    }
}
