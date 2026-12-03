package app.claudia.tools

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hintergrundjobs von CLAUDiA (z. B. `mcp_watch`): laufen innerhalb der App, nicht als eigene Prozesse.
 * Fortschritt und Ergebnis sind über [jobs] sichtbar, das Ergebnis liegt als Datei im Scratch-Ordner.
 * [onDone] wird gerufen, sobald ein Job fertig ist (Claudia meldet das im Verlauf und lässt den Agenten auswerten).
 */
class JobManager(private val scope: CoroutineScope, private val scratch: () -> File, private val onDone: (BgJob) -> Unit = {}) {
    enum class State { RUNNING, DONE, FAILED, CANCELLED }

    data class BgJob(val id: Int, val title: String, val startedMs: Long, val state: State = State.RUNNING, val progress: String = "",
        val resultFile: String? = null, val summary: String = "", val endsMs: Long? = null) {
        /** Zeiten in Ortszeit mit Offset (z. B. `2026-11-29T20:47:26+01:00`), dazu `time_zone` – nie nacktes UTC. */
        fun toJson(zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): JSONObject = JSONObject().put("id", id).put("title", title)
            .put("state", state.name.lowercase()).put("progress", progress)
            .put("started", LocalTime.iso(startedMs, zone)).putOpt("ends", endsMs?.let { LocalTime.iso(it, zone) })
            .put("time_zone", LocalTime.zoneName(zone, startedMs))
            .putOpt("result_file", resultFile).put("summary", summary)
    }

    /** Was ein laufender Job melden kann. */
    interface Handle {
        val id: Int
        val file: File
        fun progress(text: String)
    }

    private val ids = AtomicInteger(0)
    private val running = java.util.concurrent.ConcurrentHashMap<Int, Job>()
    private val _jobs = MutableStateFlow<List<BgJob>>(emptyList())
    val jobs: StateFlow<List<BgJob>> = _jobs

    fun get(id: Int): BgJob? = _jobs.value.firstOrNull { it.id == id }

    /** Startet [body] im Hintergrund; Rückgabewert von [body] = Zusammenfassung. Höchstens [maxRunning] gleichzeitig. */
    fun start(title: String, prefix: String, endsMs: Long? = null, maxRunning: Int = 4,
              /** Vorgegebene Ergebnisdatei (z. B. fortgesetzte Beobachtung); null = neue Datei im Scratch-Ordner. */
              resultFile: File? = null, body: suspend (Handle) -> String): BgJob {
        require(_jobs.value.count { it.state == State.RUNNING } < maxRunning) { "Schon $maxRunning Hintergrundjobs aktiv – erst einen abwarten oder mit job_cancel beenden." }
        val id = ids.incrementAndGet()
        val file = resultFile ?: File(Scratch.ensure(scratch()), "$prefix-$id.jsonl")
        val job = BgJob(id, title, System.currentTimeMillis(), resultFile = file.path, endsMs = endsMs)
        _jobs.update { (it + job).takeLast(50) }
        val h = object : Handle {
            override val id = id
            override val file = file
            override fun progress(text: String) = set(id) { it.copy(progress = text) }
        }
        val j = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val end = try { val s = body(h); get(id)!!.copy(state = State.DONE, summary = s) }
            catch (e: kotlinx.coroutines.CancellationException) { get(id)!!.copy(state = State.CANCELLED, summary = "Abgebrochen. ${get(id)?.progress.orEmpty()}") }
            catch (e: Exception) { get(id)!!.copy(state = State.FAILED, summary = "Fehler: ${e.message ?: e.javaClass.simpleName}") }
            set(id) { end }
            running.remove(id)
            runCatching { onDone(end) }
        }
        running[id] = j
        j.start()
        return job
    }

    fun cancel(id: Int): Boolean = running[id]?.let { stoppedByUser += id; it.cancel(); true } ?: false

    /** Ausdrücklich gestoppte Jobs (job_cancel / Oberfläche) – im Unterschied zum Abbruch beim Beenden der App. */
    private val stoppedByUser = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    fun stoppedByUser(id: Int): Boolean = id in stoppedByUser

    /** Wartet bis zu [timeoutMs], bis der Job nicht mehr läuft; liefert den aktuellen Stand. */
    suspend fun await(id: Int, timeoutMs: Long): BgJob? {
        withTimeoutOrNull(timeoutMs) { jobs.first { l -> l.firstOrNull { it.id == id }?.state != State.RUNNING } }
        return get(id)
    }

    private fun set(id: Int, f: (BgJob) -> BgJob) = _jobs.update { l -> l.map { if (it.id == id) f(it) else it } }

    fun agentTools(): List<Tool> = listOf(StatusTool(), CancelTool())

    private inner class StatusTool : Tool {
        override val name = "job_status"
        override val description = "Stand der Hintergrundjobs (z. B. von mcp_watch): Zustand, Fortschritt, Ergebnisdatei. Mit wait_sec auf das Ende " +
            "eines Jobs warten (statt sleep). Fertige Jobs meldet CLAUDiA ohnehin automatisch."
        override val parameters = params("id" to int("Job-Nummer; leer = alle"), "wait_sec" to int("Bis zu so viele Sekunden auf das Ende warten (0–600)"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null
        override suspend fun run(args: JSONObject): ToolOutput {
            if (!args.has("id")) return ToolOutput(if (_jobs.value.isEmpty()) "Keine Hintergrundjobs." else JSONArray(_jobs.value.map { it.toJson() }).toString(2))
            val id = args.getInt("id")
            val j = (if (args.optInt("wait_sec", 0) > 0) await(id, args.getInt("wait_sec").coerceIn(0, 600) * 1000L) else get(id))
                ?: return ToolOutput("Kein Job #$id.", isError = true)
            return ToolOutput(j.toJson().toString(2))
        }
    }

    private inner class CancelTool : Tool {
        override val name = "job_cancel"
        override val description = "Beendet einen laufenden Hintergrundjob vorzeitig (bisher Gesammeltes bleibt in der Ergebnisdatei)."
        override val parameters = params("id" to int("Job-Nummer"), required = listOf("id"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null
        override suspend fun run(args: JSONObject): ToolOutput =
            if (cancel(args.getInt("id"))) ToolOutput("Job #${args.getInt("id")} wird beendet.") else ToolOutput("Job #${args.getInt("id")} läuft nicht.", isError = true)
    }
}
