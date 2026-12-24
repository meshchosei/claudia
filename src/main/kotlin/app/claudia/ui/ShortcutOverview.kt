package app.claudia.ui

import app.claudia.KeyCombo
import app.claudia.ShortcutAction
import app.claudia.i18n.tr

/**
 * v1.1.0: vollständige Tastenkürzel-Übersicht – eine Quelle für Einstellungen (Oberfläche & Darstellung), Hilfe und Tests.
 * Belegbare Kürzel kommen live aus dem [app.claudia.ShortcutManager], die festen stehen hier mit ihren echten Kombinationen;
 * `Release110Test` prüft, dass jede in der Oberfläche ausgewertete Taste hier aufgeführt ist.
 */
object ShortcutOverview {
    /** Ein Eintrag: Kombinationen (Anzeige mit „ / “ getrennt) oder – ohne Taste – ein freier Text wie „/“. */
    data class Item(val label: String, val combos: List<KeyCombo>, val text: String? = null) {
        fun keys(): String = text?.let { tr(it) } ?: combos.joinToString(" / ") { localDisplay(it) }
    }
    data class Group(val title: String, val items: List<Item>)

    private fun c(s: String) = KeyCombo.parse(s)!!
    private fun item(label: String, vararg keys: String) = Item(label, keys.map(::c))

    // feste Kombinationen, die auch in Tooltips stehen
    val NEW_TAB = c("Ctrl+Shift+T")
    val CLOSE_TAB = c("Ctrl+W")
    val SEND = c("Ctrl+Enter")
    val OPEN_FOLDER = c("Ctrl+O")
    val RELOAD_MODELS = c("Ctrl+R")
    val MODEL_MENU = c("Alt+M")

    const val CONFIGURABLE = "BELEGBAR (oben änderbar)"

    /** Feste Kürzel – die globalen (Fenster, Tabs) wertet [handleShortcut] bzw. [tabKey] aus, die übrigen das jeweilige Feld. */
    val FIXED: List<Group> = listOf(
        Group("FENSTER & ANSICHT", listOf(
            item("Einstellungen öffnen bzw. schließen", "F2"),
            item("Multi-Tab-Arbeitsmodus ein/aus (Vollbild, Seitenleiste eingeklappt)", "F11", "Ctrl+Shift+M"),
            item("Modell-Auswahl öffnen bzw. schließen", "Alt+M"),
            item("Arbeitsordner wechseln", "Ctrl+O"),
            item("Modelle neu laden", "Ctrl+R"),
            item("Oberstes Overlay schließen (Modell-Auswahl, Editor, Klon-Admin, Hilfe, Einstellungen)", "Esc"),
        )),
        Group("CHAT-TABS", listOf(
            item("Neuer Chat-Tab", "Ctrl+Shift+T"),
            item("Chat-Tab schließen (ab zwei Tabs)", "Ctrl+W"),
            item("Nächster Chat-Tab", "Ctrl+Tab", "Ctrl+PageDown"),
            item("Vorheriger Chat-Tab", "Ctrl+Shift+Tab", "Ctrl+PageUp"),
            item("Tab-Leiste: vorheriger / nächster Tab (mit Fokus auf der Leiste auch ohne Alt)", "Alt+Left", "Alt+Right"),
            item("Tab umbenennen (Doppelklick auf den Tab): übernehmen / abbrechen", "Enter", "Esc"),
        )),
        Group("EINGABE & SENDEN", listOf(
            item("Nachricht senden", "Ctrl+Enter"),
            item("Zeilenumbruch im Eingabefeld", "Enter", "Shift+Enter"),
            Item("Am Anfang der Eingabe: eigener /befehl (/help listet alle)", emptyList(), text = "/"),
        )),
        Group("GESPRÄCHSVERLAUF", listOf(
            item("Seitenweise blättern", "PageUp", "PageDown"),
            item("Anfang / Ende (bei leerem Eingabefeld auch ohne Strg)", "Ctrl+Home", "Ctrl+End", "Home", "End"),
            item("Zeilenweise blättern (bei leerem Eingabefeld)", "Up", "Down"),
            item("Markierten Verlaufstext kopieren", "Ctrl+C"),
        )),
        Group("MODELL-AUSWAHL", listOf(
            item("Modell markieren", "Up", "Down", "PageUp", "PageDown", "Home", "End"),
            item("Markiertes Modell übernehmen", "Enter"),
            item("Auswahl schließen", "Esc"),
            item("Klon-Modus: nur wählbare Modelle", "Alt+W"),
        )),
        Group("EDITOR & FORMULARE", listOf(
            item("Editor: speichern", "Ctrl+S"),
            item("Editor: rückgängig", "Ctrl+Z"),
            item("Editor: wiederholen", "Ctrl+Y", "Ctrl+Shift+Z"),
            item("Editor, Formular oder Overlay schließen", "Esc"),
            item("Einzeilige Felder (Modell-ID, Warnlimit …): übernehmen", "Enter"),
        )),
        Group("CODE-FENSTER", listOf(
            item("Änderung oder Markierung vom Modell prüfen lassen", "Ctrl+Enter"),
            item("Datei im Code-Fenster speichern", "Ctrl+S"),
            item("Code-Fenster schließen", "Ctrl+W"),
        )),
        Group("DATEI- UND ORDNERAUSWAHL", listOf(
            item("Eintrag markieren", "Up", "Down", "PageUp", "PageDown", "Home", "End"),
            item("Ordner öffnen bzw. Datei übernehmen", "Enter"),
            item("Übergeordneter Ordner", "Backspace"),
            item("Auswahl übernehmen", "Ctrl+Enter"),
            item("Dateiauswahl schließen", "Esc"),
        )),
    )

    /** Komplette Übersicht: zuerst die belegbaren Kürzel mit der aktuellen Belegung, dann die festen. */
    fun groups(bindings: Map<ShortcutAction, KeyCombo>): List<Group> =
        listOf(Group(CONFIGURABLE, ShortcutAction.entries.map { a -> Item(a.label, listOfNotNull(bindings[a]), text = if (bindings[a] == null) "— frei —" else null) })) + FIXED
}

/** Tooltip-Text mit Kürzel in Klammern, z. B. „2 Tabs nebeneinander (Strg+Umschalt+2)“; ohne Belegung nur [label]. */
fun withKeys(label: String, combo: KeyCombo?): String = combo?.let { tr("{0} ({1})", label, localDisplay(it)) } ?: label
