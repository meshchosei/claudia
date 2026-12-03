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
    /** Dauerhafte Ablage (`watches.json`); null = Beobachtungen nur bis zum Beenden. */
    private val store: WatchStore? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : Tool {
    override val name = "mcp_watch"
    override val description = "Beobachtet ein lesendes MCP-Werkzeug über längere Zeit im Hintergrund (z. B. meshchosei/get_logs 15 Min alle 30 s): " +
        "ruft es wiederholt auf, speichert nur neue Einträge als JSONL im Scratch-Ordner und meldet sich automatisch, wenn es fertig ist. " +
        "Aktive Beobachtungen überstehen einen Neustart von CLAUDiA (watches.json) und laufen weiter, bis sie enden oder mit job_cancel gestoppt werden. " +
        "Statt eigener Monitor-Skripte verwenden. Ergebnis danach mit analyze auswerten."
    override val parameters = params(
        "server" to str("MCP-Server, z. B. meshchosei"), "tool" to str("Lesendes Werkzeug, z. B. get_logs"), "arguments" to obj("Argumente für das Werkzeug"),
        "duration_min" to int("Dauer in Minuten (1–60, Standard 15; 0 = dauerhaft bis zum ausdrücklichen Stopp mit job_cancel)"), "interval_sec" to int("Abstand der Abfragen in Sekunden (5–600, Standard 30)"),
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
        val minutes = args.optInt("duration_min", 15).let { if (it <= 0) 0 else it.coerceIn(1, 60) }
        val intervalSec = args.optInt("interval_sec", 30).coerceIn(5, 600)
        val now = now()
        val w = WatchStore.Watch(WatchStore.newId(), server, tool, toolArgs, intervalSec, if (minutes == 0) 0 else now + minutes * 60_000L, "", now)
        val job = launch(w)
        val until = if (w.endsMs == 0L) "bis zum ausdrücklichen Stopp (job_cancel #${job.id})" else "bis ${app.claudia.tools.LocalTime.hm(w.endsMs)} (Ortszeit)"
        return ToolOutput("Hintergrundjob #${job.id} gestartet: ${job.title}, läuft ab ${app.claudia.tools.LocalTime.hm(job.startedMs)} $until. Ergebnis (JSONL, eine Zeile je Eintrag): ${job.resultFile}. " +
            (if (store != null) "Die Beobachtung wird gespeichert und nach einem Neustart von CLAUDiA automatisch fortgesetzt. " else "") +
            "Ich melde mich automatisch, wenn er fertig ist – nicht mit sleep warten. Zwischenstand: job_status.")
    }

    /**
     * Gespeicherte Beobachtungen ([store]) nach einem (Neu-)Start fortsetzen – Oberfläche und `--headless`. Abgelaufene werden
     * entfernt; vor dem Start wird bis [connectWaitMs] auf den MCP-Server gewartet (er verbindet sich beim Start erst).
     * Liefert die Zahl der fortgesetzten Beobachtungen.
     */
    suspend fun resume(connectWaitMs: Long = 120_000): Int {
        val st = store ?: return 0
        var n = 0
        for (w in st.list()) {
            if (w.endsMs != 0L && w.endsMs <= now()) { st.remove(w.id); continue }        // während CLAUDiA aus war abgelaufen
            var ok = readOnly(w.server, w.tool); var waited = 0L
            while (ok == null && waited < connectWaitMs) { sleep(2000); waited += 2000; ok = readOnly(w.server, w.tool) }
            when (ok) {
                false -> { st.remove(w.id); continue }                                   // Werkzeug inzwischen schreibend → nicht mehr beobachten
                null -> continue                                                         // Server (noch) nicht da → beim nächsten Start erneut
                true -> runCatching { launch(w, resumed = true) }.onSuccess { n++ }
            }
        }
        return n
    }

    private fun launch(w: WatchStore.Watch, resumed: Boolean = false): app.claudia.tools.JobManager.BgJob {
        val permanent = w.endsMs == 0L
        val intervalMs = w.intervalSec * 1000L
        val title = "${w.server} → ${w.tool} beobachten (" + (if (permanent) "bis zum Stopp" else "${((w.endsMs - w.startedMs) / 60_000).coerceAtLeast(1)} Min") +
            ", alle ${w.intervalSec} s)" + if (resumed) " – fortgesetzt" else ""
        val file = w.resultFile.takeIf { resumed && it.isNotBlank() }?.let { java.io.File(it) }
        val job = jobs.start(title, "watch-${w.server}-${w.tool}", if (permanent) null else w.endsMs, resultFile = file) { h ->
            store?.put(w.copy(resultFile = h.file.path))
            val seen = HashSet<String>()
            // fortgesetzt: bereits gesammelte Einträge nicht erneut schreiben
            if (h.file.isFile) runCatching { h.file.forEachLine { if (it.isNotBlank()) seen += it } }
            var polls = 0; var errors = 0; var errorsInRow = 0; var lastError = ""
            try {
                java.io.FileWriter(h.file, true).buffered().use { out ->
                    while (true) {
                        polls++
                        val (text, isErr) = try { call(w.server, w.tool, w.arguments) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { (e.message ?: "Fehler") to true }
                        if (isErr) {
                            errors++; errorsInRow++; lastError = text.take(300)
                            // befristet: nach 5 Fehlern in Folge aufgeben; dauerhaft: weiterlaufen, aber seltener fragen
                            if (errorsInRow >= 5 && !permanent) throw IllegalStateException("5 Fehler in Folge, zuletzt: $lastError")
                        } else {
                            errorsInRow = 0
                            for (item in items(text)) if (seen.add(item)) { out.write(item); out.newLine() }
                            out.flush()
                        }
                        h.progress("$polls Abfragen, ${seen.size} Einträge" + if (errors > 0) ", $errors Fehler" else "")
                        val left = if (permanent) Long.MAX_VALUE else w.endsMs - now()
                        if (left <= 0) break
                        val pause = if (permanent && errorsInRow >= 5) minOf(intervalMs * errorsInRow, 300_000L) else intervalMs
                        sleep(minOf(pause, left))
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // ausdrücklich gestoppt → vergessen; App wird beendet → gespeichert lassen (Fortsetzung beim nächsten Start)
                if (jobs.stoppedByUser(h.id)) store?.remove(w.id)
                throw e
            } catch (e: Exception) { store?.remove(w.id); throw e }
            store?.remove(w.id)
            "${seen.size} verschiedene Einträge aus $polls Abfragen" + (if (errors > 0) " ($errors Fehler, zuletzt: $lastError)" else "") + " → ${h.file.path}"
        }
        return job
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

/**
 * Aktive MCP-Beobachtungen dauerhaft in `~/.config/claudia/watches.json` (0600): `{"watches":[…]}`. Beim Start von CLAUDiA
 * (Oberfläche und `--headless`) werden sie fortgesetzt ([McpWatchTool.resume]), bis sie enden oder ausdrücklich gestoppt werden.
 */
class WatchStore(val file: java.io.File) {
    /** [endsMs] = 0 → dauerhaft bis zum Stopp; [resultFile] = JSONL-Ergebnis (wird beim Fortsetzen weitergeschrieben). */
    data class Watch(val id: String, val server: String, val tool: String, val arguments: JSONObject, val intervalSec: Int,
                     val endsMs: Long, val resultFile: String, val startedMs: Long) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("server", server).put("tool", tool).put("arguments", arguments)
            .put("interval_sec", intervalSec).put("ends_ms", endsMs).put("result_file", resultFile).put("started_ms", startedMs)
        companion object {
            fun fromJson(o: JSONObject) = Watch(o.getString("id"), o.getString("server"), o.getString("tool"), o.optJSONObject("arguments") ?: JSONObject(),
                o.optInt("interval_sec", 30).coerceIn(5, 600), o.optLong("ends_ms", 0), o.optString("result_file"), o.optLong("started_ms", 0))
        }
    }

    @Synchronized fun list(): List<Watch> = runCatching {
        val a = JSONObject(file.readText()).optJSONArray("watches") ?: JSONArray()
        (0 until a.length()).mapNotNull { runCatching { Watch.fromJson(a.getJSONObject(it)) }.getOrNull() }
    }.getOrDefault(emptyList())

    @Synchronized fun put(w: Watch) = write(list().filter { it.id != w.id } + w)
    @Synchronized fun remove(id: String) { val l = list(); if (l.any { it.id == id }) write(l.filter { it.id != id }) }

    private fun write(l: List<Watch>) {
        file.parentFile?.mkdirs()
        val tmp = java.io.File(file.path + ".tmp")
        tmp.writeText(JSONObject().put("watches", JSONArray(l.map { it.toJson() })).toString(2))
        runCatching { java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    companion object { fun newId(): String = "w" + java.util.UUID.randomUUID().toString().take(8) }
}
