package app.claudia.mcp

import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Forbidden
import app.claudia.tools.JobManager
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.int
import app.claudia.tools.obj
import app.claudia.tools.params
import app.claudia.tools.str
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * `mcp_watch`: ruft ein **lesendes** MCP-Werkzeug (z. B. meshchosei → `get_logs`) über eine Dauer wiederholt auf,
 * sammelt nur neue Einträge (dedupliziert) als JSONL in den Scratch-Ordner und läuft als Hintergrundjob in CLAUDiA –
 * ohne eigenes Skript, ohne Token-Handling und ohne Rückfrage. Am Ende meldet sich der Job automatisch.
 */
class McpWatchTool(
    private val jobs: JobManager,
    /** null = unbekannt/nicht verbunden, true = lesend. */
    private val readOnly: (server: String, tool: String) -> Boolean?,
    private val call: suspend (server: String, tool: String, args: JSONObject) -> Pair<String, Boolean>,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) : Tool {
    override val name = "mcp_watch"
    override val description = "Beobachtet ein lesendes MCP-Werkzeug über längere Zeit im Hintergrund (z. B. meshchosei/get_logs 15 Min alle 30 s): " +
        "ruft es wiederholt auf, speichert nur neue Einträge als JSONL im Scratch-Ordner und meldet sich automatisch, wenn es fertig ist. " +
        "Statt eigener Monitor-Skripte verwenden. Ergebnis danach mit analyze auswerten."
    override val parameters = params(
        "server" to str("MCP-Server, z. B. meshchosei"), "tool" to str("Lesendes Werkzeug, z. B. get_logs"), "arguments" to obj("Argumente für das Werkzeug"),
        "duration_min" to int("Dauer in Minuten (1–60, Standard 15)"), "interval_sec" to int("Abstand der Abfragen in Sekunden (5–600, Standard 30)"),
        required = listOf("server", "tool"))

    override fun confirmation(args: JSONObject): ConfirmRequest? {
        val s = args.getString("server"); val t = args.getString("tool")
        when (readOnly(s, t)) {
            null -> throw IllegalArgumentException("Werkzeug $s → $t nicht gefunden (mcp_list_tools zeigt die verfügbaren).")
            false -> throw Forbidden("mcp_watch nur für lesende Werkzeuge – $s → $t verändert etwas.")
            true -> return null
        }
    }

    override suspend fun run(args: JSONObject): ToolOutput {
        val server = args.getString("server"); val tool = args.getString("tool")
        val toolArgs = args.optJSONObject("arguments") ?: JSONObject()
        val durationMs = args.optInt("duration_min", 15).coerceIn(1, 60) * 60_000L
        val intervalMs = args.optInt("interval_sec", 30).coerceIn(5, 600) * 1000L
        val ends = System.currentTimeMillis() + durationMs
        val job = jobs.start("$server → $tool beobachten (${durationMs / 60_000} Min, alle ${intervalMs / 1000} s)", "watch-$server-$tool", ends) { h ->
            val seen = HashSet<String>()
            var polls = 0; var errors = 0; var errorsInRow = 0; var lastError = ""
            h.file.bufferedWriter().use { out ->
                while (true) {
                    polls++
                    val (text, isErr) = try { call(server, tool, toolArgs) } catch (e: Exception) { (e.message ?: "Fehler") to true }
                    if (isErr) {
                        errors++; errorsInRow++; lastError = text.take(300)
                        if (errorsInRow >= 5) throw IllegalStateException("5 Fehler in Folge, zuletzt: $lastError")
                    } else {
                        errorsInRow = 0
                        for (item in items(text)) if (seen.add(item)) { out.write(item); out.newLine() }
                        out.flush()
                    }
                    h.progress("$polls Abfragen, ${seen.size} Einträge" + if (errors > 0) ", $errors Fehler" else "")
                    val left = ends - System.currentTimeMillis()
                    if (left <= 0) break
                    sleep(minOf(intervalMs, left))
                }
            }
            "${seen.size} verschiedene Einträge aus $polls Abfragen" + (if (errors > 0) " ($errors Fehler, zuletzt: $lastError)" else "") + " → ${h.file.path}"
        }
        return ToolOutput("Hintergrundjob #${job.id} gestartet: ${job.title}, läuft von ${app.claudia.tools.LocalTime.hm(job.startedMs)} bis ${app.claudia.tools.LocalTime.hm(ends)} (Ortszeit). Ergebnis (JSONL, eine Zeile je Eintrag): ${job.resultFile}. " +
            "Ich melde mich automatisch, wenn er fertig ist – nicht mit sleep warten. Zwischenstand: job_status.")
    }

    companion object {
        /**
         * Einträge einer Antwort: JSON-Array → seine Elemente; Objekt mit einem Array-Feld (z. B. `logs`, `events`, `messages`) →
         * dessen Elemente; sonst die ganze Antwort als ein Eintrag. Jedes Element als kompakte JSON-Zeile.
         */
        fun items(text: String): List<String> {
            val v = runCatching { JSONTokener(text.trim()).nextValue() }.getOrNull()
            val arr = when (v) {
                is JSONArray -> v
                is JSONObject -> v.keySet().sorted().map { v.get(it) }.filterIsInstance<JSONArray>().maxByOrNull { it.length() }
                else -> null
            } ?: return listOf(if (v is JSONObject) v.toString() else JSONObject().put("text", text.trim()).toString())
            return (0 until arr.length()).map { i -> arr.get(i).let { if (it is JSONObject || it is JSONArray) it.toString() else JSONObject().put("value", it).toString() } }
        }
    }
}
