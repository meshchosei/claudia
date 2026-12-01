package app.claudia.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import kotlinx.coroutines.launch
import java.io.File

/**
 * Einheitliches Tastatur-Bedienkonzept: ein Kürzel je Hauptaktion, im Fenster (Main.kt) und in der Oberfläche registriert
 * und dezent im zugehörigen Knopf angezeigt ([Kbd]). Reihenfolge = Anzeige in Hilfe und Handbuch.
 */
enum class Shortcut(val keys: String, val action: String) {
    HELP("F1", "Hilfe / Handbuch öffnen bzw. schließen"),
    SETTINGS("F2", "Einstellungen öffnen bzw. schließen"),
    NEW_CHAT("Strg+N", "Neuer Chat (Gespräch leeren, alte Sitzung ins Archiv)"),
    OPEN_FOLDER("Strg+O", "Arbeitsordner wechseln"),
    RELOAD_MODELS("Strg+R", "Modelle neu laden"),
    ESCAPE("Esc", "Geöffnetes Overlay schließen (Editor, Admin, Hilfe, Einstellungen) – sonst laufende Generierung abbrechen"),
    SEND("Strg+Enter", "Nachricht senden"),
}

/**
 * Globale Kürzel auswerten; true = verbraucht. [pickFolder] = Ordnerwahl (null = Strg+O nicht verfügbar).
 * Esc schließt zuerst das oberste Overlay (Editor → Admin → Hilfe → Einstellungen), erst danach bricht es eine laufende
 * Antwort ab. `Strg+,` bleibt als stiller Zweitweg für die Einstellungen.
 */
fun handleShortcut(app: Claudia, e: KeyEvent, pickFolder: (() -> File?)? = null): Boolean =
    e.type == KeyEventType.KeyDown && handleShortcut(app, e.key, e.isCtrlPressed || e.isMetaPressed, e.isAltPressed, e.isShiftPressed, pickFolder)

/** Dieselbe Auswertung ohne Ereignis-Objekt (Taste + Modifikatoren) – auch für Tests. */
fun handleShortcut(app: Claudia, key: Key, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false, pickFolder: (() -> File?)? = null): Boolean {
    val plain = !ctrl && !alt && !shift
    return when {
        plain && key == Key.F1 -> { if (app.help.value) app.closeHelp() else app.openHelp(); true }
        plain && key == Key.F2 -> { if (app.settings.value != null) app.closeSettings() else { app.closeHelp(); app.openSettings() }; true }
        ctrl && key == Key.Comma -> { app.closeHelp(); app.openSettings(); true }
        ctrl && !shift && key == Key.N -> { if (!app.busy.value) app.newChat(); true }
        ctrl && !shift && key == Key.O && pickFolder != null -> { pickFolder()?.let { app.setWorkspace(it) }; true }
        ctrl && !shift && key == Key.R -> { if (!app.discovering.value) app.scope.launch { runCatching { app.discoverModels() } }; true }
        key == Key.Escape -> when {
            app.editing.value != null -> { app.closeConfig(); true }
            app.admin.value != null -> { app.closeAdmin(); true }
            app.help.value -> { app.closeHelp(); true }
            app.settings.value != null -> { app.closeSettings(); true }
            app.busy.value -> { app.stop(); true }
            else -> false
        }
        else -> false
    }
}

/** Dezente Tasten-Marke im Knopf, z. B. `F1` oder `Strg+N`: kleine Festbreitenschrift mit feinem Rahmen in [color]. */
@Composable
fun Kbd(keys: String, color: Color = LocalContentColor.current, modifier: Modifier = Modifier) {
    Text(app.claudia.i18n.tr(keys), fontSize = 9.sp, lineHeight = 11.sp, fontFamily = FontFamily.Monospace, color = color.copy(alpha = 0.75f),
        maxLines = 1, softWrap = false, style = androidx.compose.ui.text.TextStyle(lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
            androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both)),
        modifier = modifier.wrapContentHeight().border(1.dp, color.copy(alpha = 0.4f), Square).padding(horizontal = 4.dp, vertical = 2.dp))
}
