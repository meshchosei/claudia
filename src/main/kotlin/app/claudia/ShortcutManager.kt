package app.claudia

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File

/** Belegbare Aktionen mit Vorgaben für Linux/Windows (`Ctrl`) und macOS (`Meta` = Cmd). Reihenfolge = Anzeige. */
enum class ShortcutAction(val label: String, val linux: String, val mac: String) {
    NEW_CHAT("Neuer Chat", "Ctrl+N", "Meta+N"),
    CLEAR_CHAT("Chat leeren", "Ctrl+L", "Meta+L"),
    CANCEL("Laufende Antwort abbrechen", "Esc", "Esc"),
    MODEL_PICKER("Modell-Auswahl öffnen", "Ctrl+M", "Meta+Shift+M"),
    SETTINGS("Einstellungen öffnen", "Ctrl+Comma", "Meta+Comma"),
    HELP("Handbuch öffnen", "F1", "F1"),
    COPY_CHAT("Gesamten Chat kopieren", "Ctrl+Shift+C", "Meta+Shift+C"),
    FOCUS_INPUT("Eingabefeld fokussieren", "Ctrl+Shift+I", "Meta+Shift+I"),
    SCHEDULE("Zeitplan öffnen", "Ctrl+T", "Meta+T"),
    ABOUT("Über-Dialog öffnen", "Ctrl+I", "Meta+I"),
    // v1.1.0: Fenster-Layout und Seitenleiste. macOS: Cmd+Umschalt+3/4 gehören dort den Bildschirmfotos → Cmd+Alt+Ziffer
    LAYOUT_ONE("Einzelansicht (1 Tab)", "Ctrl+Shift+1", "Meta+Alt+1"),
    LAYOUT_TWO("2 Tabs nebeneinander", "Ctrl+Shift+2", "Meta+Alt+2"),
    LAYOUT_THREE("3 Tabs nebeneinander", "Ctrl+Shift+3", "Meta+Alt+3"),
    LAYOUT_GRID("4 Tabs im 2×2-Raster", "Ctrl+Shift+4", "Meta+Alt+4"),
    TOGGLE_SIDEBAR("Seitenleiste ein-/ausklappen", "Ctrl+Shift+B", "Meta+Shift+B");

    fun default(p: ShortcutPreset): String = if (p == ShortcutPreset.MAC) mac else linux
}

enum class ShortcutPreset(val label: String) {
    LINUX("Linux / Windows (Ctrl)"), MAC("macOS (Meta/Cmd)"), CUSTOM("Individuell");
    companion object {
        /** Vorgabe nach Betriebssystem. */
        fun forOs(os: String = System.getProperty("os.name").orEmpty()): ShortcutPreset = if (os.lowercase().let { "mac" in it || "darwin" in it }) MAC else LINUX
    }
}

/**
 * Tastenkombination in fester Schreibweise: Modifikatoren in der Reihenfolge `Ctrl+Meta+Alt+Shift`, dann die Taste
 * (`N`, `F1`, `Esc`, `Comma`, `PageUp` …). Groß-/Kleinschreibung und Reihenfolge der Eingabe sind egal.
 */
data class KeyCombo(val key: String, val ctrl: Boolean = false, val meta: Boolean = false, val alt: Boolean = false, val shift: Boolean = false) {
    override fun toString(): String = (listOfNotNull("Ctrl".takeIf { ctrl }, "Meta".takeIf { meta }, "Alt".takeIf { alt }, "Shift".takeIf { shift }) + key).joinToString("+")

    /** Anzeige für Menschen (deutsch: Strg, Umschalt; macOS-Zeichen für Meta). */
    fun display(): String = (listOfNotNull("Strg".takeIf { ctrl }, "⌘".takeIf { meta }, "Alt".takeIf { alt }, "Umschalt".takeIf { shift }) +
        (KEY_DISPLAY[key] ?: key)).joinToString("+")

    companion object {
        private val ALIASES = mapOf("escape" to "Esc", "esc" to "Esc", "control" to "Ctrl", "strg" to "Ctrl", "cmd" to "Meta", "command" to "Meta",
            "super" to "Meta", "win" to "Meta", "," to "Comma", "." to "Period", "/" to "Slash", "-" to "Minus", "=" to "Equals",
            "return" to "Enter", "space" to "Space", "pgup" to "PageUp", "pgdn" to "PageDown", "up" to "Up", "down" to "Down")
        private val KEY_DISPLAY = mapOf("Comma" to ",", "Period" to ".", "Slash" to "/", "Minus" to "-", "Equals" to "=", "Up" to "↑", "Down" to "↓",
            "Left" to "←", "Right" to "→", "Space" to "Leertaste", "Enter" to "Enter",
            "PageUp" to "Bild↑", "PageDown" to "Bild↓", "Home" to "Pos1", "End" to "Ende")
        /** Tasten, die ohne Modifikator belegt werden dürfen (sonst würde normales Tippen ausgelöst). */
        private val PLAIN_OK = Regex("""F([1-9]|1[0-2])|Esc|Pause|Insert""")

        fun normalizeKey(k: String): String {
            val t = k.trim()
            ALIASES[t.lowercase()]?.let { return it }
            return when {
                t.length == 1 -> t.uppercase()
                t.matches(Regex("(?i)f([1-9]|1[0-2])")) -> t.uppercase()
                else -> t.lowercase().replaceFirstChar { it.uppercase() }.let { s ->
                    // PageUp, PageDown … in der festen Schreibweise
                    listOf("PageUp", "PageDown", "Home", "End", "Up", "Down", "Left", "Right", "Delete", "Backspace", "Tab", "Insert", "Pause", "Comma",
                        "Period", "Slash", "Minus", "Equals", "Enter", "Space").firstOrNull { it.equals(s, true) } ?: s
                }
            }
        }

        /** „ctrl+shift+c“, „Strg+,“, „Cmd+N“ → Kombination; null = leer/ungültig (keine Taste, nur Modifikatoren). */
        fun parse(s: String): KeyCombo? {
            val parts = s.split('+').map { it.trim() }.let { p -> if (s.trim().endsWith("++")) p.dropLast(2) + "+" else p }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) return null
            var c = KeyCombo("")
            var key: String? = null
            for (raw in parts) {
                when (ALIASES[raw.lowercase()] ?: raw.lowercase().replaceFirstChar { it.uppercase() }) {
                    "Ctrl" -> c = c.copy(ctrl = true)
                    "Meta" -> c = c.copy(meta = true)
                    "Alt" -> c = c.copy(alt = true)
                    "Shift", "Umschalt" -> c = c.copy(shift = true)
                    else -> { if (key != null) return null; key = normalizeKey(raw) }
                }
            }
            return key?.let { c.copy(key = it) }
        }

        /** Darf diese Kombination belegt werden? (Taste vorhanden; ohne Strg/Meta/Alt nur F-Tasten, Esc …) */
        fun usable(c: KeyCombo): Boolean = c.key.isNotEmpty() && (c.ctrl || c.meta || c.alt || PLAIN_OK.matches(c.key))
    }
}

/**
 * Zentrale Tastenkürzel-Verwaltung: Plattform-Vorgabe (Linux/Windows oder macOS) oder individuelle Belegung, gespeichert in
 * `shortcuts.json` im Konfigurationsordner. Kürzel stehen nicht auf Knöpfen, sondern in deren Tooltips.
 */
class ShortcutManager(private val file: File, private val osDefault: ShortcutPreset = ShortcutPreset.forOs()) {
    data class State(val preset: ShortcutPreset, val bindings: Map<ShortcutAction, KeyCombo>)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state

    val preset: ShortcutPreset get() = _state.value.preset
    fun binding(a: ShortcutAction): KeyCombo? = _state.value.bindings[a]

    private fun presetBindings(p: ShortcutPreset): Map<ShortcutAction, KeyCombo> =
        ShortcutAction.entries.associateWith { KeyCombo.parse(it.default(p))!! }

    private fun load(): State = runCatching {
        val o = JSONObject(file.readText())
        val p = runCatching { ShortcutPreset.valueOf(o.optString("preset").uppercase()) }.getOrDefault(osDefault)
        if (p != ShortcutPreset.CUSTOM) return@runCatching State(p, presetBindings(p))
        val b = o.optJSONObject("bindings") ?: JSONObject()
        // fehlende Aktionen (ältere Datei) bekommen die Vorgabe des Betriebssystems – aber nur, wenn diese Kombination dort
        // noch frei ist (sonst bleibt die neue Aktion unbelegt, statt eine eigene Belegung zu überschreiben); "" = bewusst unbelegt
        val own = ShortcutAction.entries.filter { b.has(it.name) }.mapNotNull { a -> KeyCombo.parse(b.optString(a.name))?.let { a to it } }.toMap()
        val added = ShortcutAction.entries.filter { !b.has(it.name) }.mapNotNull { a ->
            KeyCombo.parse(a.default(osDefault))?.takeIf { it !in own.values }?.let { a to it }
        }.toMap()
        State(p, ShortcutAction.entries.mapNotNull { a -> (own[a] ?: added[a])?.let { a to it } }.toMap())
    }.getOrElse { State(osDefault, presetBindings(osDefault)) }

    @Synchronized private fun write(s: State) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(JSONObject().put("preset", s.preset.name.lowercase())
                .put("bindings", JSONObject().apply { ShortcutAction.entries.forEach { a -> put(a.name, s.bindings[a]?.toString() ?: "") } }).toString(2))
        }
        _state.value = s
    }

    /** Plattform-Vorgabe übernehmen; „Individuell“ behält die aktuelle Belegung als Ausgangspunkt. */
    fun applyPreset(p: ShortcutPreset) = write(if (p == ShortcutPreset.CUSTOM) _state.value.copy(preset = p) else State(p, presetBindings(p)))

    /** Auf die Vorgabe des Betriebssystems zurücksetzen. */
    fun reset() = applyPreset(osDefault)

    /**
     * Eigene Belegung (schaltet auf „Individuell“). Gibt die Aktionen zurück, die dieselbe Kombination schon haben
     * (Doppelbelegung – gespeichert wird trotzdem, die Oberfläche zeigt den Hinweis). Ungültige Kombination → Fehler.
     */
    fun set(a: ShortcutAction, combo: KeyCombo?): List<ShortcutAction> {
        if (combo != null) require(KeyCombo.usable(combo)) { "„$combo“ braucht Strg, Meta oder Alt (ohne nur F-Tasten und Esc)" }
        val b = _state.value.bindings.toMutableMap().apply { if (combo == null) remove(a) else put(a, combo) }
        write(State(ShortcutPreset.CUSTOM, b))
        return if (combo == null) emptyList() else conflictsOf(a, combo)
    }

    /** Andere Aktionen mit derselben Kombination. */
    fun conflictsOf(a: ShortcutAction, combo: KeyCombo): List<ShortcutAction> = _state.value.bindings.filter { (o, c) -> o != a && c == combo }.keys.toList()

    /** Alle Doppelbelegungen: Kombination → Aktionen (nur mit ≥ 2 Aktionen). */
    fun conflicts(): Map<KeyCombo, List<ShortcutAction>> =
        _state.value.bindings.entries.groupBy({ it.value }, { it.key }).filterValues { it.size > 1 }

    /** Anzeige der Belegung für Tooltips (`Strg+T`, `⌘+T`); null = unbelegt. */
    fun hint(a: ShortcutAction): String? = binding(a)?.display()

    /** Aktion zur gedrückten Kombination (bei Doppelbelegung die erste in Anzeige-Reihenfolge). */
    fun match(c: KeyCombo): ShortcutAction? = ShortcutAction.entries.firstOrNull { _state.value.bindings[it] == c }
}
