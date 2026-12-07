package app.claudia.llm

import app.claudia.core.Config
import app.claudia.tools.ToolOutput

/** Die drei Stufen des Lokal-Routers (Reihenfolge = Anzeige-Reihenfolge im Bearbeitungs-Dialog). */
enum class RouterSlot(val label: String, val configKey: String, val hint: String) {
    /** Standard für normale Fragen, Websuche, Text und einfache Befehle. */
    GENERAL("Alltag & Recherche", "router_general", "Normale Fragen, Websuche, Text und einfache Befehle"),
    /** Automatisch, sobald Code-Dateien bearbeitet oder Build-/Test-Befehle ausgeführt werden. */
    CODING("Coding & Tests", "router_coding", "Code bearbeiten, Build- und Testbefehle"),
    /** Automatisch, wenn Build/Test 2× fehlschlägt oder ein Provider ein Rate-/HTTP-Limit meldet. */
    ESCALATION("Eskalation & Fallback", "router_escalation", "Build/Test 2× fehlgeschlagen oder Rate-Limit");
}

/**
 * Was im laufenden Auftrag bisher geschehen ist – Grundlage für die Regelauswahl. Wird pro Auftrag ([reset]) geleert,
 * damit nach einem schweren Lauf wieder das Alltags-Modell gilt.
 */
class RouterSignals {
    /** Code-Datei bearbeitet oder Build-/Test-Befehl ausgeführt. */
    @Volatile var codeWork = false
    /** Wie oft ein Build-/Test-Befehl in diesem Auftrag fehlgeschlagen ist. */
    @Volatile var buildTestFailures = 0
    /** Ein Provider hat ein Rate-/HTTP-Limit (429) gemeldet. */
    @Volatile var rateLimited = false

    fun reset() { codeWork = false; buildTestFailures = 0; rateLimited = false }
}

/**
 * Lokal-Router: wählt je Schritt eines Auftrags eines von drei konfigurierten Modellen. Die Regeln sind bewusst fest
 * und einfach; die Zuordnung Stufe → Modell liegt in `config.properties` (Schlüssel `router_*`).
 */
object LocalRouter {
    /** Dateiendungen, die als Code gelten. */
    val CODE_EXTENSIONS = setOf("kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "go", "rs", "c", "h", "cc", "cpp", "hpp",
        "cs", "rb", "php", "swift", "sh", "gradle", "sql", "vue", "svelte", "scala", "dart", "lua")
    /** Werkzeuge, die Dateien ändern. */
    val EDIT_TOOLS = setOf("write_file", "edit_file")
    /** Build-/Test-Befehle (auch über Wrapper wie `./gradlew`, `npm run test`, `cargo test`). */
    private val BUILD_TEST = Regex("""(?<![\w.-])(\./)?(gradlew|gradle|mvn|make|cargo|pytest|ctest|tsc|dotnet|go|swift|npm|pnpm|yarn)\b(\s+(run\s+)?(test|build|check|assemble|compile|install|pytest|tsc))?|\bpytest\b|\bctest\b""")

    /** Ist der Befehl ein Build- oder Testlauf? */
    fun isBuildOrTest(command: String): Boolean = BUILD_TEST.containsMatchIn(command.lowercase())

    /** Ist der Dateiname eine Code-Datei? */
    fun isCodeFile(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in CODE_EXTENSIONS

    /** Aus einem Werkzeugaufruf die Signale fortschreiben (Code-Arbeit, fehlgeschlagene Builds/Tests). */
    fun observe(signals: RouterSignals, tool: String, args: org.json.JSONObject, out: ToolOutput) {
        if (tool in EDIT_TOOLS && isCodeFile(args.optString("path"))) signals.codeWork = true
        if (tool == "run_shell") {
            val cmd = args.optString("command")
            if (isBuildOrTest(cmd)) {
                signals.codeWork = true
                if (failed(out.text)) signals.buildTestFailures++
            }
        }
    }

    /** Shell-Ausgabe mit Exit-Code ungleich 0 oder Abbruch = fehlgeschlagen. */
    private fun failed(text: String): Boolean {
        val m = Regex("""Exit-Code (-?\d+)""").find(text)
        return text.startsWith("Abgebrochen") || (m != null && m.groupValues[1] != "0")
    }

    /** Stufe für den nächsten Schritt nach den bisherigen Signalen. */
    fun choose(s: RouterSignals): RouterSlot = when {
        s.rateLimited || s.buildTestFailures >= 2 -> RouterSlot.ESCALATION
        s.codeWork -> RouterSlot.CODING
        else -> RouterSlot.GENERAL
    }

    /** Gespeicherte Modell-Schlüssel je Stufe (Persistenz in `config.properties`). Ein Modell belegt nie mehr als eine Stufe. */
    class Slots(private val config: Config) {
        init {
            // Altbestand mit demselben Modell auf mehreren Stufen: es behält nur die erste Stufe (Reihenfolge 1 → 2 → 3)
            val seen = mutableSetOf<String>()
            RouterSlot.entries.forEach { s -> get(s)?.let { k -> if (!seen.add(k)) set(s, null) } }
        }
        fun get(slot: RouterSlot): String? = config[slot.configKey]
        fun set(slot: RouterSlot, modelKey: String?) { config[slot.configKey] = modelKey?.takeIf { it.isNotBlank() } }
        fun all(): Map<RouterSlot, String> = RouterSlot.entries.mapNotNull { s -> get(s)?.let { s to it } }.toMap()
        fun clear() = RouterSlot.entries.forEach { set(it, null) }

        /**
         * Stufe [slot] für [modelKey] umschalten: War das Modell schon auf [slot], wird sie geleert. Sonst wird das Modell von
         * jeder anderen Stufe entfernt und belegt [slot] exklusiv; ein dort vorher eingetragenes Modell wird ersetzt.
         */
        fun toggle(slot: RouterSlot, modelKey: String) {
            if (get(slot) == modelKey) { set(slot, null); return }
            RouterSlot.entries.filter { it != slot && get(it) == modelKey }.forEach { set(it, null) }
            set(slot, modelKey)
        }
    }
}
