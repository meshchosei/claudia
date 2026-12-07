package app.claudia.peer

import app.claudia.i18n.tr
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.clip
import app.claudia.tools.int
import app.claudia.tools.params
import app.claudia.tools.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Wiederkehrender Klon-Auftrag (v0.9.15): ein Prompt, den ein (Headless-)Klon alle [intervalMin] Minuten selbstständig
 * mit seinem konfigurierten Modell (oder [model]) ausführt. Jedes Ergebnis landet in der Outbox ([CloneOutbox]); die
 * Mutter holt es ab und zeigt es im Tab `KLON · <klon-id>`.
 */
data class CloneTask(
    val id: String,
    val name: String,
    val prompt: String,
    val intervalMin: Int,
    /** Optional: Modell nur für diesen Auftrag (ID oder provider:id); leer = Standard-Modell des Klons. */
    val model: String? = null,
    val enabled: Boolean = true,
    val createdMs: Long = 0,
    /** Nächster planmäßiger Lauf (epoch ms). */
    val nextRunMs: Long = 0,
    val lastRunMs: Long? = null,
    /** Kurzfassung des letzten Ergebnisses (`✕ …` = Fehler). */
    val lastResult: String? = null,
    val runs: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("prompt", prompt).put("interval_minutes", intervalMin)
        .put("model", model ?: JSONObject.NULL).put("enabled", enabled).put("created_ms", createdMs).put("next_run_ms", nextRunMs)
        .put("last_run_ms", lastRunMs ?: JSONObject.NULL).put("last_result", lastResult ?: JSONObject.NULL).put("runs", runs)

    /** „alle 120 min“ bzw. „alle 2 h“. */
    fun everyText(): String = everyText(intervalMin)

    fun validate() {
        require(prompt.isNotBlank()) { "prompt fehlt" }
        require(prompt.length <= 20_000) { "prompt zu lang (höchstens 20 000 Zeichen)" }
        require(name.isNotBlank() && name.length <= 80) { "name fehlt oder ist zu lang (höchstens 80 Zeichen)" }
        require(intervalMin in MIN_INTERVAL..MAX_INTERVAL) { "interval_minutes muss zwischen $MIN_INTERVAL und $MAX_INTERVAL liegen" }
    }

    companion object {
        const val MIN_INTERVAL = 1
        /** Höchstens eine Woche. */
        const val MAX_INTERVAL = 7 * 24 * 60

        fun newId(): String = "k" + java.util.UUID.randomUUID().toString().take(8)

        /** „alle 120 min“ bzw. „alle 2 h“ für ein Intervall in Minuten. */
        fun everyText(intervalMin: Int): String = if (intervalMin % 60 == 0) tr("alle {0} h", intervalMin / 60) else tr("alle {0} min", intervalMin)

        /** Name aus dem Prompt, wenn keiner angegeben ist. */
        fun nameFrom(prompt: String): String = prompt.replace(Regex("\\s+"), " ").trim().let { if (it.length <= 40) it else it.take(39).trimEnd() + "…" }

        fun fromJson(o: JSONObject): CloneTask = CloneTask(
            id = o.optString("id").ifBlank { newId() },
            name = o.optString("name").trim().ifBlank { nameFrom(o.optString("prompt")) },
            prompt = o.optString("prompt").trim(),
            intervalMin = o.optInt("interval_minutes", 0),
            model = o.optString("model").trim().takeIf { it.isNotEmpty() && it != "null" },
            enabled = o.optBoolean("enabled", true),
            createdMs = o.optLong("created_ms", 0),
            nextRunMs = o.optLong("next_run_ms", 0),
            lastRunMs = o.optLong("last_run_ms", 0).takeIf { it > 0 },
            lastResult = o.optString("last_result").takeIf { it.isNotBlank() && it != "null" },
            runs = o.optInt("runs", 0),
        ).also { it.validate() }
    }
}

private fun writeAtomic(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    tmp.writeText(text)
    runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** `schedules.json` im Klon-Arbeitsverzeichnis (Rechte 0600): `{"tasks":[…]}` – übersteht Neustarts des Klons. */
class CloneTaskStore(val file: File) {
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<CloneTask>> = _list

    private fun load(): List<CloneTask> = runCatching {
        val a = JSONObject(file.readText()).optJSONArray("tasks") ?: JSONArray()
        (0 until a.length()).mapNotNull { i -> runCatching { CloneTask.fromJson(a.getJSONObject(i)) }.getOrNull() }
    }.getOrDefault(emptyList())

    @Synchronized private fun write(l: List<CloneTask>) {
        writeAtomic(file, JSONObject().put("tasks", JSONArray(l.map { it.toJson() })).toString(2))
        _list.value = l
    }

    fun get(id: String): CloneTask? = _list.value.firstOrNull { it.id == id }

    /**
     * Neuen Auftrag anlegen. [startNow] = erster Lauf beim nächsten Takt, sonst nach einem Intervall.
     */
    @Synchronized fun add(name: String?, prompt: String, intervalMin: Int, model: String?, startNow: Boolean, now: Long): CloneTask {
        val t = CloneTask(CloneTask.newId(), name?.trim()?.takeIf { it.isNotEmpty() } ?: CloneTask.nameFrom(prompt), prompt.trim(), intervalMin,
            model?.trim()?.takeIf { it.isNotEmpty() }, createdMs = now, nextRunMs = if (startNow) now else now + intervalMin * 60_000L)
        t.validate()
        require(_list.value.size < MAX_TASKS) { "höchstens $MAX_TASKS wiederkehrende Aufträge je Klon" }
        write(_list.value + t)
        return t
    }

    /** Auftrag über ID oder (eindeutigen) Namen entfernen → entfernter Auftrag oder null. */
    @Synchronized fun remove(idOrName: String): CloneTask? {
        val t = get(idOrName) ?: _list.value.filter { it.name.equals(idOrName.trim(), true) }.singleOrNull() ?: return null
        write(_list.value.filter { it.id != t.id })
        return t
    }

    @Synchronized fun update(id: String, f: (CloneTask) -> CloneTask) { get(id)?.let { t -> write(_list.value.map { if (it.id == id) f(t) else it }) } }

    /** Fällige Aufträge (rein, testbar). */
    fun due(now: Long): List<CloneTask> = _list.value.filter { it.enabled && now >= it.nextRunMs }

    companion object { const val MAX_TASKS = 50 }
}

/** Ein fertiges Ergebnis eines wiederkehrenden Auftrags. */
data class OutboxItem(
    val id: String,
    val taskId: String,
    val taskName: String,
    val prompt: String,
    val intervalMin: Int,
    val model: String?,
    val startedMs: Long,
    val finishedMs: Long,
    val ok: Boolean,
    val text: String,
    val deliveredMs: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("task_id", taskId).put("task_name", taskName).put("prompt", prompt)
        .put("interval_minutes", intervalMin).put("model", model ?: JSONObject.NULL).put("started_ms", startedMs).put("finished_ms", finishedMs)
        .put("ok", ok).put("text", text).put("delivered", deliveredMs != null).put("delivered_ms", deliveredMs ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): OutboxItem = OutboxItem(o.getString("id"), o.optString("task_id"), o.optString("task_name"), o.optString("prompt"),
            o.optInt("interval_minutes"), o.optString("model").takeIf { it.isNotBlank() && it != "null" }, o.optLong("started_ms"), o.optLong("finished_ms"),
            o.optBoolean("ok", true), o.optString("text"), o.optLong("delivered_ms", 0).takeIf { it > 0 })
    }
}

/**
 * Outbox des Klons (`outbox/`, je Ergebnis eine JSON-Datei). Abgeholte Ergebnisse werden als zugestellt markiert und
 * nach `outbox/delivered/` verschoben; dort bleiben die jüngsten [KEEP_DELIVERED].
 */
class CloneOutbox(val dir: File) {
    private val delivered get() = File(dir, "delivered")
    private val ID = Regex("^[a-z0-9-]{1,64}$")

    @Synchronized fun put(item: OutboxItem): File = File(dir, "${item.id}.json").also { writeAtomic(it, item.toJson().toString(2)) }

    /** Noch nicht zugestellte Ergebnisse, älteste zuerst. */
    @Synchronized fun pending(limit: Int = 20): List<OutboxItem> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { f -> runCatching { OutboxItem.fromJson(JSONObject(f.readText())) }.getOrNull() }
            .filter { it.deliveredMs == null }.sortedWith(compareBy({ it.finishedMs }, { it.id })).take(limit)

    /** Als zugestellt markieren → IDs, die tatsächlich markiert wurden. */
    @Synchronized fun markDelivered(ids: Collection<String>, now: Long = System.currentTimeMillis()): List<String> {
        val done = ids.filter { ID.matches(it) }.mapNotNull { id ->
            val f = File(dir, "$id.json").takeIf { it.isFile } ?: return@mapNotNull null
            val item = runCatching { OutboxItem.fromJson(JSONObject(f.readText())) }.getOrNull() ?: return@mapNotNull null
            writeAtomic(File(delivered, f.name), item.copy(deliveredMs = now).toJson().toString(2))
            f.delete(); id
        }
        (delivered.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedByDescending { it.lastModified() }.drop(KEEP_DELIVERED).forEach { it.delete() }
        return done
    }

    /** Bereits zugestellte (jüngste zuerst). */
    fun deliveredItems(): List<OutboxItem> = (delivered.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
        .mapNotNull { runCatching { OutboxItem.fromJson(JSONObject(it.readText())) }.getOrNull() }.sortedByDescending { it.finishedMs }

    companion object {
        const val KEEP_DELIVERED = 200
        fun newId(now: Long): String = "r$now-" + java.util.UUID.randomUUID().toString().take(6)
    }
}

/** MCP-Werkzeuge auf dem Klon. */
object CloneTasks {
    const val LIST = "clone_task_list"
    const val ADD = "clone_task_add"
    const val REMOVE = "clone_task_remove"
    const val OUTBOX = "clone_outbox"
    const val OUTBOX_ACK = "clone_outbox_ack"
    /** Tab-Titel in der Mutter für Ergebnisse eines Klons. */
    fun tabTitle(cloneId: String) = "KLON · $cloneId"
}

/**
 * Werkzeug für das LLM der Mutter: wiederkehrende Aufträge auf einem Klon verwalten (action=list/add/remove). Die Ergebnisse
 * holt die Mutter automatisch ab (Tab `KLON · <klon-id>`).
 */
class ScheduleTaskTool(private val net: PeerNetwork, private val isMother: () -> Boolean = { true }) : Tool {
    override val name = "schedule_task"
    override val description = "Wiederkehrende Aufträge auf einem Klon. action=list: IMMER dieses Werkzeug verwenden, um die geplanten Klon-Aufträge " +
        "abzufragen (Name, Intervall, ID) – auch wenn der Nutzer nur fragt, was eingerichtet ist. action=remove: IMMER dieses Werkzeug verwenden, " +
        "um einen Auftrag zu löschen (id oder name). action=add: prompt alle interval_minutes Minuten auf dem Klon ausführen, z. B. 120 = alle 2 Stunden; " +
        "optional name, model, start_now=false für ersten Lauf erst nach einem Intervall. " +
        "Die Aufträge liegen AUF DEM KLON (dessen schedules.json) – niemals lokal Dateien wie /var/lib/…/schedules.json lesen, suchen oder ändern, " +
        "das ist nicht die Quelle. Der Klon führt die Aufträge selbstständig mit seinem Modell aus und legt jedes Ergebnis in seine Outbox; " +
        "CLAUDiA holt die Ergebnisse automatisch ab und zeigt sie im Tab „KLON · <klon-id>“ – nicht nachfragen oder pollen. " +
        "instance: Instanz-ID, Anzeigename oder Hostname des Klons."
    override val parameters = params("instance" to str("Klon: ID, Anzeigename oder Hostname"), "action" to str("list, add oder remove"),
        "prompt" to str("Auftrag für add, in sich verständlich"), "interval_minutes" to int("Intervall in Minuten für add (1–10080)"),
        "name" to str("Kurzer Name (optional)"), "model" to str("Modell des Klons nur für diesen Auftrag (optional)"),
        "start_now" to app.claudia.tools.bool("Erster Lauf sofort (Standard true)"), "id" to str("ID oder Name für remove"),
        required = listOf("instance", "action"))

    override fun confirmation(args: JSONObject): ConfirmRequest? = when (args.optString("action")) {
        "add" -> ConfirmRequest(name, tr("Wiederkehrender Auftrag auf Klon {0} ({1} min): {2}", args.optString("instance"),
            args.optInt("interval_minutes"), args.optString("prompt").lineSequence().firstOrNull().orEmpty().take(120)))
        "remove" -> ConfirmRequest(name, tr("Wiederkehrenden Auftrag {0} auf Klon {1} entfernen", args.optString("id"), args.optString("instance")))
        else -> null
    }

    override suspend fun run(args: JSONObject): ToolOutput {
        if (!isMother()) return ToolOutput(tr(app.claudia.MOTHER_ONLY), isError = true)
        val id = args.optString("instance").ifBlank { return ToolOutput("instance fehlt", isError = true) }
        val (tool, a) = when (args.optString("action")) {
            "list" -> CloneTasks.LIST to JSONObject()
            "add" -> {
                val p = args.optString("prompt").ifBlank { return ToolOutput("prompt fehlt", isError = true) }
                val iv = args.optInt("interval_minutes", 0).takeIf { it in CloneTask.MIN_INTERVAL..CloneTask.MAX_INTERVAL }
                    ?: return ToolOutput("interval_minutes: ${CloneTask.MIN_INTERVAL}–${CloneTask.MAX_INTERVAL}", isError = true)
                CloneTasks.ADD to JSONObject().put("prompt", p).put("interval_minutes", iv).put("start_now", args.optBoolean("start_now", true))
                    .apply { listOf("name", "model").forEach { k -> args.optString(k).takeIf { it.isNotBlank() }?.let { put(k, it) } } }
            }
            "remove" -> CloneTasks.REMOVE to JSONObject().put("id", args.optString("id").ifBlank { return ToolOutput("id fehlt", isError = true) })
            else -> return ToolOutput("action: list, add oder remove", isError = true)
        }
        return runCatching { net.call(id, tool, a, 60_000) }.fold(
            { ToolOutput(clip(it.toString(2))) },
            { ToolOutput("Klon $id: " + (if (app.claudia.outdated(it)) tr(app.claudia.OUTDATED_CLONE) else it.message), isError = true) })
    }
}
