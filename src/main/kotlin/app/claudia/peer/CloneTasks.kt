package app.claudia.peer

import app.claudia.Schedule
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
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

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
    /** Optionaler Taktanker `HH:MM` (Ortszeit des Klons): Läufe liegen auf diesem Raster, ohne zu driften. */
    val startAt: String? = null,
    /** Erster Rasterpunkt (epoch ms) – legt zusammen mit [startAt] den Tag fest, ab dem gezählt wird. */
    val anchorMs: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("prompt", prompt).put("interval_minutes", intervalMin)
        .put("model", model ?: JSONObject.NULL).put("enabled", enabled).put("created_ms", createdMs).put("next_run_ms", nextRunMs)
        .put("last_run_ms", lastRunMs ?: JSONObject.NULL).put("last_result", lastResult ?: JSONObject.NULL).put("runs", runs)
        .put("start_at", startAt ?: JSONObject.NULL).put("anchor_ms", anchorMs)

    /** Nächster Lauf nach [now]: mit Anker der nächste Rasterpunkt, sonst ein Intervall später. */
    fun nextAfter(now: Long, zone: ZoneId): Long =
        if (startAt == null) now + intervalMin * 60_000L else Takt.next(startAt, anchorMs.takeIf { it > 0 } ?: createdMs, intervalMin, now, zone)

    /** Takt mit Anker, z. B. `alle 2 h · ab 08:00`. */
    fun whenText(): String = everyText() + (startAt?.let { " · " + tr("ab {0}", it) } ?: "")

    /** „alle 120 min“ bzw. „alle 2 h“. */
    fun everyText(): String = everyText(intervalMin)

    fun validate() {
        require(prompt.isNotBlank()) { "prompt fehlt" }
        require(prompt.length <= 20_000) { "prompt zu lang (höchstens 20 000 Zeichen)" }
        require(name.isNotBlank() && name.length <= 80) { "name fehlt oder ist zu lang (höchstens 80 Zeichen)" }
        require(intervalMin in MIN_INTERVAL..MAX_INTERVAL) { "interval_minutes muss zwischen $MIN_INTERVAL und $MAX_INTERVAL liegen" }
        require(startAt == null || Schedule.validTime(startAt)) { "start_at „$startAt“ ungültig (HH:MM)" }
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
            startAt = o.optString("start_at").trim().takeIf { it.isNotEmpty() && it != "null" },
            anchorMs = o.optLong("anchor_ms", 0),
        ).also { it.validate() }
    }
}

/** Raster eines Taktankers (rein, testbar). Gerechnet wird in Ortszeit, damit `08:00` auch nach der Zeitumstellung `08:00` bleibt. */
object Takt {
    /** Erster Zeitpunkt ab [now], der auf die Uhrzeit [startAt] fällt (epoch ms). */
    fun anchor(startAt: String, now: Long, zone: ZoneId): Long {
        val time = LocalTime.parse(startAt)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first = today.atTime(time).atZone(zone).toInstant().toEpochMilli()
        return if (first >= now) first else today.plusDays(1).atTime(time).atZone(zone).toInstant().toEpochMilli()
    }

    /** Nächster Rasterpunkt echt nach [after]; das Raster setzt sich auch vor dem Anker fort. */
    fun next(startAt: String, anchorMs: Long, intervalMin: Int, after: Long, zone: ZoneId): Long {
        val base = Instant.ofEpochMilli(anchorMs).atZone(zone).toLocalDate().atTime(LocalTime.parse(startAt))
        val now = Instant.ofEpochMilli(after).atZone(zone).toLocalDateTime()
        // etwas früher beginnen: bei der Zeitumstellung liegen Ortszeit und echte Zeit eine Stunde auseinander
        var k = Math.floorDiv(Duration.between(base, now).toMinutes(), intervalMin.toLong()) - (180 / intervalMin + 2)
        var best = Long.MAX_VALUE
        while (true) {
            val slot = base.plusMinutes(k++ * intervalMin)
            // kurze Takte laufen auch in der doppelten Stunde im Herbst, längere dort nur einmal
            val offsets = if (intervalMin <= 60) zone.rules.getValidOffsets(slot) else emptyList()
            val instants = if (offsets.isEmpty()) listOf(slot.atZone(zone).toInstant()) else offsets.map { slot.toInstant(it) }
            instants.map { it.toEpochMilli() }.filter { it > after }.forEach { best = minOf(best, it) }
            if (best != Long.MAX_VALUE && slot > now.plusHours(3)) return best
        }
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
class CloneTaskStore(val file: File, private val zone: () -> ZoneId = { ZoneId.systemDefault() }) {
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
     * Neuen Auftrag anlegen. [startNow] = erster Lauf beim nächsten Takt, sonst nach einem Intervall bzw. mit [startAt] am
     * nächsten Rasterpunkt.
     */
    @Synchronized fun add(name: String?, prompt: String, intervalMin: Int, model: String?, startNow: Boolean, now: Long, startAt: String? = null): CloneTask {
        val at = startAt?.trim()?.takeIf { it.isNotEmpty() }
        var t = CloneTask(CloneTask.newId(), name?.trim()?.takeIf { it.isNotEmpty() } ?: CloneTask.nameFrom(prompt), prompt.trim(), intervalMin,
            model?.trim()?.takeIf { it.isNotEmpty() }, createdMs = now, startAt = at)
        t.validate()
        if (at != null) t = t.copy(anchorMs = Takt.anchor(at, now, zone()))
        // mit Anker zählt auch „genau jetzt“ als erster Rasterpunkt
        t = t.copy(nextRunMs = if (startNow) now else t.nextAfter(if (at != null) now - 1 else now, zone()))
        require(_list.value.size < MAX_TASKS) { "höchstens $MAX_TASKS wiederkehrende Aufträge je Klon" }
        write(_list.value + t)
        return t
    }

    /** Auftrag über ID oder (eindeutigen) Namen. */
    fun find(idOrName: String): CloneTask? = get(idOrName) ?: _list.value.filter { it.name.equals(idOrName.trim(), true) }.singleOrNull()

    /**
     * Bestehenden Auftrag ändern → neuer Stand oder null. null = Feld unverändert; bei [model] und [startAt] löscht "" den Wert.
     * Nächster Lauf und Taktanker bleiben, solange sich weder Intervall noch Start-Uhrzeit ändern.
     */
    @Synchronized fun edit(idOrName: String, now: Long, name: String? = null, prompt: String? = null, intervalMin: Int? = null,
                           model: String? = null, startAt: String? = null, enabled: Boolean? = null, startNow: Boolean = false): CloneTask? {
        val old = find(idOrName) ?: return null
        var t = old.copy(name = name?.trim()?.takeIf { it.isNotEmpty() } ?: old.name, prompt = prompt?.trim()?.takeIf { it.isNotEmpty() } ?: old.prompt,
            intervalMin = intervalMin ?: old.intervalMin, model = if (model == null) old.model else model.trim().takeIf { it.isNotEmpty() },
            startAt = if (startAt == null) old.startAt else startAt.trim().takeIf { it.isNotEmpty() }, enabled = enabled ?: old.enabled)
        t.validate()
        val newStart = t.startAt != old.startAt
        val newInterval = t.intervalMin != old.intervalMin
        if (newStart) t = t.copy(anchorMs = t.startAt?.let { Takt.anchor(it, now, zone()) } ?: 0)
        t = when {
            startNow -> t.copy(nextRunMs = now)
            t.startAt != null && (newStart || newInterval) -> t.copy(nextRunMs = t.nextAfter(now - 1, zone()))
            newInterval -> t.copy(nextRunMs = maxOf(now, (old.lastRunMs ?: now) + t.intervalMin * 60_000L))
            else -> t                                          // Anker entfernt oder nur Text geändert: Termin bleibt
        }
        write(_list.value.map { if (it.id == old.id) t else it })
        return t
    }

    /** Nach einem Lauf den nächsten Termin setzen. */
    @Synchronized fun advance(id: String, now: Long) = update(id) { it.copy(lastRunMs = now, nextRunMs = it.nextAfter(now, zone()), runs = it.runs + 1) }

    /** Auftrag über ID oder (eindeutigen) Namen entfernen → entfernter Auftrag oder null. */
    @Synchronized fun remove(idOrName: String): CloneTask? {
        val t = find(idOrName) ?: return null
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
    const val UPDATE = "clone_task_update"
    const val REMOVE = "clone_task_remove"
    const val OUTBOX = "clone_outbox"
    const val OUTBOX_ACK = "clone_outbox_ack"
    /** Tab-Titel in der Mutter für Ergebnisse eines Klons. */
    fun tabTitle(cloneId: String) = "KLON · $cloneId"
}

/**
 * Werkzeug für das LLM der Mutter: wiederkehrende Aufträge auf einem Klon verwalten (action=list/add/update/remove). Die Ergebnisse
 * holt die Mutter automatisch ab (Tab `KLON · <klon-id>`).
 */
class ScheduleTaskTool(private val net: PeerNetwork, private val isMother: () -> Boolean = { true }) : Tool {
    override val name = "schedule_task"
    override val description = "Wiederkehrende Aufträge auf einem Klon. action=list: IMMER dieses Werkzeug verwenden, um die geplanten Klon-Aufträge " +
        "abzufragen (Name, Intervall, ID) – auch wenn der Nutzer nur fragt, was eingerichtet ist. action=remove: IMMER dieses Werkzeug verwenden, " +
        "um einen Auftrag zu löschen (id oder name). action=add: prompt alle interval_minutes Minuten auf dem Klon ausführen, z. B. 120 = alle 2 Stunden; " +
        "optional name, model, start_now=false für ersten Lauf erst nach einem Intervall. start_at=HH:MM (Ortszeit des Klons) verankert den Takt: " +
        "08:00 mit 120 = 08:00, 10:00, 12:00 …; erster Lauf dann am nächsten Rasterpunkt. action=update: bestehenden Auftrag ändern (id oder name), " +
        "IMMER statt remove+add, damit der Zeitplan erhalten bleibt; nur die zu ändernden Felder angeben (start_at=none entfernt den Anker, " +
        "model=default das Auftrags-Modell). " +
        "Die Aufträge liegen AUF DEM KLON (dessen schedules.json) – niemals lokal Dateien wie /var/lib/…/schedules.json lesen, suchen oder ändern, " +
        "das ist nicht die Quelle. Der Klon führt die Aufträge selbstständig mit seinem Modell aus und legt jedes Ergebnis in seine Outbox; " +
        "CLAUDiA holt die Ergebnisse automatisch ab und zeigt sie im Tab „KLON · <klon-id>“ – nicht nachfragen oder pollen. " +
        "instance: Instanz-ID, Anzeigename oder Hostname des Klons."
    override val parameters = params("instance" to str("Klon: ID, Anzeigename oder Hostname"), "action" to str("list, add, update oder remove"),
        "start_at" to str("Feste Start-Uhrzeit HH:MM als Taktanker (optional)"), "enabled" to app.claudia.tools.bool("Auftrag aktiv (nur update)"),
        "prompt" to str("Auftrag für add, in sich verständlich"), "interval_minutes" to int("Intervall in Minuten für add (1–10080)"),
        "name" to str("Kurzer Name (optional)"), "model" to str("Modell des Klons nur für diesen Auftrag (optional)"),
        "start_now" to app.claudia.tools.bool("Erster Lauf sofort (Standard true, mit start_at false)"), "id" to str("ID oder Name für update/remove"),
        required = listOf("instance", "action"))

    override fun confirmation(args: JSONObject): ConfirmRequest? = when (args.optString("action")) {
        "add" -> ConfirmRequest(name, tr("Wiederkehrender Auftrag auf Klon {0} ({1} min): {2}", args.optString("instance"),
            args.optInt("interval_minutes"), args.optString("prompt").lineSequence().firstOrNull().orEmpty().take(120)))
        "update" -> ConfirmRequest(name, tr("Wiederkehrenden Auftrag {0} auf Klon {1} ändern: {2}", args.optString("id"), args.optString("instance"),
            listOf("name", "prompt", "interval_minutes", "model", "start_at", "enabled", "start_now")
                .filter { args.optString(it).isNotBlank() }.joinToString { "$it=" + args.optString(it).lineSequence().first().take(120) }))
        "remove" -> ConfirmRequest(name,tr("Wiederkehrenden Auftrag {0} auf Klon {1} entfernen", args.optString("id"), args.optString("instance")))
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
                val at = args.optString("start_at").trim()
                if (at.isNotEmpty() && !Schedule.validTime(at)) return ToolOutput("start_at: HH:MM", isError = true)
                CloneTasks.ADD to JSONObject().put("prompt", p).put("interval_minutes", iv).put("start_now", args.optBoolean("start_now", at.isEmpty()))
                    .apply { listOf("name", "model", "start_at").forEach { k -> args.optString(k).trim().takeIf { it.isNotEmpty() }?.let { put(k, it) } } }
            }
            // leere Werte = unverändert (Modelle füllen optionale Felder gern leer aus)
            "update" -> CloneTasks.UPDATE to JSONObject().put("id", args.optString("id").ifBlank { return ToolOutput("id fehlt", isError = true) }).apply {
                listOf("name", "prompt").forEach { k -> args.optString(k).takeIf { it.isNotBlank() }?.let { put(k, it) } }
                args.optInt("interval_minutes", 0).takeIf { it != 0 }?.let { put("interval_minutes", it) }
                args.optString("model").trim().takeIf { it.isNotEmpty() }?.let { put("model", if (it.equals("default", true)) "" else it) }
                args.optString("start_at").trim().takeIf { it.isNotEmpty() }?.let { put("start_at", if (it.equals("none", true)) "" else it) }
                listOf("enabled", "start_now").forEach { k -> if (args.has(k)) put(k, args.optBoolean(k)) }
            }
            "remove" -> CloneTasks.REMOVE to JSONObject().put("id", args.optString("id").ifBlank { return ToolOutput("id fehlt", isError = true) })
            else -> return ToolOutput("action: list, add, update oder remove", isError = true)
        }
        return runCatching { net.call(id, tool, a, 60_000) }.fold(
            {
                // ältere Klone kennen start_at nicht und legen den Auftrag stillschweigend ohne Anker an
                if (tool == CloneTasks.ADD && a.has("start_at") && it.optJSONObject("task")?.optString("start_at") != a.optString("start_at"))
                    ToolOutput("Klon $id: " + tr(app.claudia.OUTDATED_CLONE) + " – start_at wurde ignoriert, der Auftrag läuft ohne Taktanker.\n" +
                        clip(it.toString(2)), isError = true)
                else ToolOutput(clip(it.toString(2)))
            },
            { ToolOutput("Klon $id: " + (if (app.claudia.outdated(it)) tr(app.claudia.OUTDATED_CLONE) else it.message), isError = true) })
    }
}
