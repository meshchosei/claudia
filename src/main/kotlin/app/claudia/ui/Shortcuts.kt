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
import app.claudia.KeyCombo
import app.claudia.ShortcutAction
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
    MODEL_MENU("Alt+M", "Modell-Auswahl öffnen bzw. schließen"),
    MODEL_NAV("↑ / ↓ / Bild↑ / Bild↓ / Pos1 / Ende / Enter", "In der Modell-Auswahl: Modell markieren und übernehmen"),
    ESCAPE("Esc", "Geöffnetes Overlay schließen (Editor, Admin, Hilfe, Einstellungen) – sonst laufende Generierung abbrechen"),
    SEND("Strg+Enter", "Nachricht senden"),
    NEW_TAB("Strg+Umschalt+T", "Neuer Chat-Tab (eigenes Gespräch, Modell und Arbeitsordner)"),
    CLOSE_TAB("Strg+W", "Chat-Tab schließen (ab zwei Tabs)"),
    NEXT_TAB("Strg+Tab / Strg+Bild↓", "Nächster Chat-Tab (mit Umschalt bzw. Strg+Bild↑: vorheriger)"),
    WORK_MODE("F11 / Strg+Umschalt+M", "Multi-Tab-Arbeitsmodus ein/aus (Vollbild, Seitenleiste eingeklappt, Tabs nebeneinander)"),
}

/**
 * Globale Kürzel auswerten; true = verbraucht. [pickFolder] = Ordnerwahl (null = Strg+O nicht verfügbar).
 * Esc schließt zuerst das oberste Overlay (Editor → Admin → Hilfe → Einstellungen); danach greifen die belegbaren Kürzel
 * des [app.claudia.ShortcutManager] (u. a. „Laufende Antwort abbrechen“ = Esc). Fest und still bleiben F2 (Einstellungen
 * auf/zu), Alt+M (Modell-Auswahl auf/zu), Strg+O (Ordner) und Strg+R (Modelle neu laden).
 */
fun handleShortcut(app: Claudia, e: KeyEvent, pickFolder: (() -> File?)? = null): Boolean =
    if (e.type == KeyEventType.KeyDown) handleShortcut(app, e.key, e.isCtrlPressed, e.isAltPressed, e.isShiftPressed, pickFolder, meta = e.isMetaPressed)
    // Zeichen- und Loslass-Ereignis zu Alt+M verbrauchen, damit kein „m“ in ein Textfeld gerät
    else !app.shortcutRecording && altKey(e, Key.M, 'm') {}

/** Dieselbe Auswertung ohne Ereignis-Objekt (Taste + Modifikatoren) – auch für Tests. */
fun handleShortcut(app: Claudia, key: Key, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false, pickFolder: (() -> File?)? = null,
                   meta: Boolean = false): Boolean {
    if (app.shortcutRecording) return false                     // Einstellungen zeichnen gerade ein Kürzel auf
    val plain = !ctrl && !alt && !shift && !meta
    if (plain && key == Key.Escape) when {
        app.modelMenu.value -> { app.setModelMenu(false); return true }          // liegt über allen Overlays
        app.editing.value != null -> { app.closeConfig(); return true }
        app.admin.value != null -> { app.closeAdmin(); return true }
        app.help.value -> { app.closeHelp(); return true }
        app.settings.value != null -> { app.closeSettings(); return true }
    }
    val name = keyName(key)
    if (name != null) app.shortcuts.match(KeyCombo(name, ctrl, meta, alt, shift))?.let { if (perform(app, it)) return true }
    val cmd = (ctrl || meta) && !alt && !shift
    return when {
        alt && !ctrl && !shift && !meta && key == Key.M -> { app.toggleModelMenu(); true }
        // v0.9.35: Multi-Tab-Arbeitsmodus (Vollbild, Seitenleiste eingeklappt)
        plain && key == Key.F11 -> { app.stage.toggleWorkMode(); true }
        ctrl && shift && !alt && !meta && key == Key.M -> { app.stage.toggleWorkMode(); true }
        plain && key == Key.F2 -> { if (app.settings.value != null) app.closeSettings() else { app.closeHelp(); app.openSettings() }; true }
        cmd && key == Key.O && pickFolder != null -> { pickFolder()?.let { app.setWorkspace(it) }; true }
        cmd && key == Key.R -> { if (!app.discovering.value) app.scope.launch { runCatching { app.discoverModels() } }; true }
        else -> false
    }
}

/** Aktion ausführen; false = gerade nichts zu tun (Taste bleibt frei, z. B. Esc ohne laufende Antwort). */
fun perform(app: Claudia, a: ShortcutAction): Boolean = when (a) {
    ShortcutAction.NEW_CHAT -> { if (!app.busy.value) app.newChat(); true }
    ShortcutAction.CLEAR_CHAT -> { if (!app.busy.value) app.clearChat(); true }
    ShortcutAction.CANCEL -> if (app.busy.value) { app.stop(); true } else false
    ShortcutAction.MODEL_PICKER -> { app.setModelMenu(true); true }
    ShortcutAction.SETTINGS -> { app.closeHelp(); app.openSettings(); true }
    ShortcutAction.HELP -> { if (app.help.value) app.closeHelp() else app.openHelp(handbook = true); true }
    ShortcutAction.COPY_CHAT -> { copy(transcript(app.chatEvents())); true }
    ShortcutAction.FOCUS_INPUT -> { app.closeHelp(); app.closeSettings(); app.requestInputFocus(); true }
    ShortcutAction.SCHEDULE -> { app.closeHelp(); app.openSettings(Claudia.SettingsPage.COMMANDS); true }
    ShortcutAction.ABOUT -> { if (app.about.value) app.closeAbout() else app.openAbout(); true }
}

/** Compose-Taste → feste Schreibweise des [KeyCombo] (null = nicht belegbar, z. B. reine Modifikatoren). */
fun keyName(k: Key): String? = KEY_NAMES[k]

private val KEY_NAMES: Map<Key, String> = buildMap {
    listOf(Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S,
        Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z).forEachIndexed { i, k -> put(k, ('A' + i).toString()) }
    listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine).forEachIndexed { i, k -> put(k, i.toString()) }
    listOf(Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12).forEachIndexed { i, k -> put(k, "F${i + 1}") }
    put(Key.Escape, "Esc"); put(Key.Comma, "Comma"); put(Key.Period, "Period"); put(Key.Slash, "Slash"); put(Key.Minus, "Minus"); put(Key.Equals, "Equals")
    put(Key.Enter, "Enter"); put(Key.Spacebar, "Space"); put(Key.Tab, "Tab"); put(Key.Delete, "Delete"); put(Key.Backspace, "Backspace")
    put(Key.PageUp, "PageUp"); put(Key.PageDown, "PageDown"); put(Key.MoveHome, "Home"); put(Key.MoveEnd, "End"); put(Key.Insert, "Insert")
    put(Key.DirectionUp, "Up"); put(Key.DirectionDown, "Down"); put(Key.DirectionLeft, "Left"); put(Key.DirectionRight, "Right")
}

/** Dezente Tasten-Marke im Knopf, z. B. `F1` oder `Strg+N`: kleine Festbreitenschrift mit feinem Rahmen in [color]. */
@Composable
fun Kbd(keys: String, color: Color = LocalContentColor.current, modifier: Modifier = Modifier) {
    Text(app.claudia.i18n.tr(keys), fontSize = 9.sp, lineHeight = 11.sp, fontFamily = FontFamily.Monospace, color = color.copy(alpha = 0.75f),
        maxLines = 1, softWrap = false, style = androidx.compose.ui.text.TextStyle(lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
            androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both)),
        modifier = modifier.wrapContentHeight().border(1.dp, color.copy(alpha = 0.4f), Square).padding(horizontal = 4.dp, vertical = 2.dp))
}
