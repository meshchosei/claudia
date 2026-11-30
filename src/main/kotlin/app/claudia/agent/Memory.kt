package app.claudia.agent

import app.claudia.core.Redact
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.params
import app.claudia.tools.str
import org.json.JSONObject
import java.io.File

/**
 * Stufe 1 des Gedächtnisses: dauerhaftes Kurz-Gedächtnis als kompakte Stichpunkt-Dateien.
 *  - global: `~/.config/claudia/memory.md` (Vorlieben, Rechner, allgemeine Regeln)
 *  - Projekt: `<Arbeitsordner>/.claudia/memory.md` (Projektregeln, Pfade, Entscheidungen)
 * Je Datei höchstens [MAX_FACTS] Stichpunkte à höchstens [MAX_LEN] Zeichen – beim Überlauf fallen die ältesten weg.
 * Beides fließt kompakt in den System-Prompt ([promptBlock]).
 */
class MemoryStore(private val globalFile: File, private val workspace: () -> File) {
    enum class Scope { GLOBAL, PROJECT }

    fun file(scope: Scope): File = when (scope) {
        Scope.GLOBAL -> globalFile
        Scope.PROJECT -> File(workspace(), ".claudia/memory.md")
    }

    fun facts(scope: Scope): List<String> = runCatching { file(scope).readLines() }.getOrDefault(emptyList())
        .mapNotNull { l -> l.trim().takeIf { it.startsWith("- ") }?.removePrefix("- ")?.trim()?.takeIf { it.isNotEmpty() } }

    /** Fakt speichern (Duplikate werden nicht doppelt abgelegt); liefert die neue Anzahl. */
    @Synchronized fun remember(scope: Scope, fact: String): Int {
        val f = clean(fact)
        require(f.isNotEmpty()) { "fact ist leer" }
        val list = (facts(scope).filterNot { it.equals(f, ignoreCase = true) } + f).takeLast(MAX_FACTS)
        write(scope, list)
        return list.size
    }

    /** Alle Fakten (beider Bereiche), die [query] enthalten, entfernen; liefert die entfernten. */
    @Synchronized fun forget(query: String): List<String> {
        val q = query.trim()
        require(q.isNotEmpty()) { "query ist leer" }
        val removed = mutableListOf<String>()
        for (s in Scope.values()) {
            val all = facts(s)
            val (gone, keep) = all.partition { it.contains(q, ignoreCase = true) }
            if (gone.isNotEmpty()) { write(s, keep); removed += gone }
        }
        return removed
    }

    /** Datei als Text für den Editor (leer = noch nichts gemerkt → kurze Vorlage). */
    fun text(scope: Scope): String = runCatching { file(scope).readText() }.getOrNull()
        ?: ((if (scope == Scope.GLOBAL) "# CLAUDiA – globales Gedächtnis" else "# CLAUDiA – Projekt-Gedächtnis") + "\n\n")

    /** Von Hand bearbeiteten Text prüfen (höchstens [MAX_FACTS] Stichpunkte à [MAX_LEN] Zeichen) und speichern; liefert Fehler. */
    @Synchronized fun saveText(scope: Scope, text: String): List<String> {
        val bullets = text.lines().withIndex().filter { it.value.trim().startsWith("- ") }
        val errors = mutableListOf<String>()
        if (bullets.size > MAX_FACTS) errors += "Zu viele Stichpunkte: ${bullets.size} (höchstens $MAX_FACTS)"
        bullets.filter { it.value.trim().length - 2 > MAX_LEN }.forEach { errors += "Zeile ${it.index + 1}: länger als $MAX_LEN Zeichen" }
        if (errors.isNotEmpty()) return errors
        val f = file(scope); f.parentFile?.mkdirs(); f.writeText(text.trimEnd() + "\n")
        return emptyList()
    }

    /** Block für den System-Prompt (leer, wenn nichts gemerkt ist). */
    fun promptBlock(): String {
        val g = facts(Scope.GLOBAL); val p = facts(Scope.PROJECT)
        if (g.isEmpty() && p.isEmpty()) return ""
        return buildString {
            append("GEDÄCHTNIS (dauerhaft gemerkte Fakten – beachten; mit remember_fact ergänzen, mit forget_fact löschen):\n")
            if (g.isNotEmpty()) { append("Global:\n"); g.forEach { append("- ").append(it).append('\n') } }
            if (p.isNotEmpty()) { append("Projekt:\n"); p.forEach { append("- ").append(it).append('\n') } }
        }.trimEnd()
    }

    private fun write(scope: Scope, list: List<String>) {
        val f = file(scope)
        f.parentFile?.mkdirs()
        val title = if (scope == Scope.GLOBAL) "# CLAUDiA – globales Gedächtnis" else "# CLAUDiA – Projekt-Gedächtnis"
        f.writeText("$title\n\n" + list.joinToString("") { "- $it\n" })
    }

    companion object {
        const val MAX_FACTS = 40
        const val MAX_LEN = 200

        /** Eine Zeile, ohne Geheimnisse, gekürzt. */
        fun clean(s: String): String = Redact.text(s).replace(Regex("\\s+"), " ").trim().removePrefix("- ").take(MAX_LEN)
    }

    /** `remember_fact(scope, fact)` – ohne Rückfrage (schreibt nur in die Gedächtnis-Dateien). */
    inner class RememberTool : Tool {
        override val name = "remember_fact"
        override val description = "Merkt sich einen kurzen, dauerhaft wichtigen Fakt (Projektregel, Pfad, Entscheidung, Vorliebe des Nutzers) " +
            "über Sitzungen hinweg. scope: \"project\" (nur dieser Arbeitsordner, .claudia/memory.md) oder \"global\" (alle Projekte). " +
            "Ein Stichpunkt, höchstens $MAX_LEN Zeichen; höchstens $MAX_FACTS je Bereich (älteste fallen weg). Keine Geheimnisse."
        override val parameters = params("scope" to str("\"project\" oder \"global\""), "fact" to str("Der Fakt als ein kurzer Satz"),
            required = listOf("scope", "fact"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null
        override suspend fun run(args: JSONObject): ToolOutput {
            val scope = when (args.optString("scope").trim().lowercase()) {
                "global" -> Scope.GLOBAL; "project", "projekt", "" -> Scope.PROJECT
                else -> return ToolOutput("scope muss \"project\" oder \"global\" sein", isError = true)
            }
            val fact = clean(args.optString("fact"))
            if (fact.isEmpty()) return ToolOutput("fact fehlt", isError = true)
            val n = remember(scope, fact)
            return ToolOutput("Gemerkt (${if (scope == Scope.GLOBAL) "global" else "Projekt"}, $n/$MAX_FACTS): $fact")
        }
    }

    /** `forget_fact(query)` – löscht passende Fakten aus beiden Bereichen. */
    inner class ForgetTool : Tool {
        override val name = "forget_fact"
        override val description = "Löscht gemerkte Fakten (global und Projekt), die den Suchtext enthalten – z. B. wenn sie veraltet oder falsch sind."
        override val parameters = params("query" to str("Suchtext (Teil des Fakts)"), required = listOf("query"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null
        override suspend fun run(args: JSONObject): ToolOutput {
            val q = args.optString("query").trim()
            if (q.isEmpty()) return ToolOutput("query fehlt", isError = true)
            val gone = forget(q)
            return if (gone.isEmpty()) ToolOutput("Kein gemerkter Fakt enthält „$q“.")
            else ToolOutput("Vergessen (${gone.size}): " + gone.joinToString(" | "))
        }
    }

    fun tools(): List<Tool> = listOf(RememberTool(), ForgetTool())
}
