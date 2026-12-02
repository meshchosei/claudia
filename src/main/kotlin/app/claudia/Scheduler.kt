package app.claudia

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Geplante Aufgabe („Automation“): ein Prompt, der einmal pro Tag zu einer festen Uhrzeit oder irgendwann in einem
 * Zeitbereich auf dieser Instanz (`local`) oder einem verbundenen Klon (ID, Anzeigename oder Hostname) läuft.
 */
data class Schedule(
    val id: String,
    val name: String,
    val prompt: String,
    /** `local` = diese Instanz (Mutter), sonst Klon-ID, Anzeigename oder Hostname. */
    val target: String = LOCAL,
    val mode: Mode = Mode.FIXED,
    /** `HH:MM` – feste Uhrzeit bzw. Beginn des Zeitbereichs. */
    val time: String = "08:00",
    /** `HH:MM` – Ende des Zeitbereichs (nur [Mode.RANGE]). */
    val end: String = "",
    val days: Days = Days.DAILY,
    val enabled: Boolean = true,
    /** Datum (`yyyy-MM-dd`) des letzten planmäßigen Laufs – höchstens ein Lauf pro Tag. */
    val lastRunDate: String? = null,
    /** Kurzfassung des letzten Ergebnisses. */
    val lastResult: String? = null,
) {
    enum class Mode(val label: String) { FIXED("Feste Uhrzeit"), RANGE("Zeitbereich") }
    enum class Days(val label: String) {
        DAILY("Täglich"), WEEKDAYS("Mo–Fr"), WEEKEND("Sa–So");
        fun matches(d: DayOfWeek): Boolean = when (this) {
            DAILY -> true
            WEEKDAYS -> d != DayOfWeek.SATURDAY && d != DayOfWeek.SUNDAY
            WEEKEND -> d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY
        }
    }
    val isLocal: Boolean get() = target.isBlank() || target == LOCAL

    /** Kurzbeschreibung des Zeitpunkts, z. B. `07:30 · Mo–Fr` oder `09:00–11:00 · Täglich`. */
    fun whenText(): String = (if (mode == Mode.RANGE) "$time–$end" else time) + " · " + days.label

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("prompt", prompt).put("target", target)
        .put("mode", mode.name.lowercase()).put("time", time).put("end", end).put("days", days.name.lowercase()).put("enabled", enabled)
        .put("last_run_date", lastRunDate ?: JSONObject.NULL).put("last_result", lastResult ?: JSONObject.NULL)

    companion object {
        const val LOCAL = "local"
        private val HHMM = Regex("""([01]\d|2[0-3]):[0-5]\d""")
        fun validTime(s: String): Boolean = HHMM.matches(s.trim())

        /** Aus JSON (Datei oder MCP); fehlende Felder → Standardwerte, ungültige → Fehler mit Klartext. */
        fun fromJson(o: JSONObject, id: String = o.optString("id")): Schedule = Schedule(
            id = id.ifBlank { newId() },
            name = o.optString("name").trim(),
            prompt = o.optString("prompt").trim(),
            target = o.optString("target").trim().ifEmpty { LOCAL },
            mode = runCatching { Mode.valueOf(o.optString("mode", "fixed").uppercase()) }.getOrElse { if (o.optString("mode") == "range") Mode.RANGE else Mode.FIXED },
            time = o.optString("time", "08:00").trim(),
            end = o.optString("end").trim(),
            days = when (o.optString("days", "daily").lowercase()) { "weekdays", "mo-fr", "mo–fr" -> Days.WEEKDAYS; "weekend", "sa-so", "sa–so" -> Days.WEEKEND; else -> Days.DAILY },
            enabled = o.optBoolean("enabled", true),
            lastRunDate = o.optString("last_run_date").takeIf { it.isNotBlank() && it != "null" },
            lastResult = o.optString("last_result").takeIf { it.isNotBlank() && it != "null" },
        ).also { it.validate() }

        fun newId(): String = "s" + java.util.UUID.randomUUID().toString().take(8)
    }

    /** Wirft mit verständlicher Meldung, wenn etwas fehlt oder nicht passt. */
    fun validate() {
        require(name.isNotBlank()) { "Name fehlt" }
        require(name.length <= 80) { "Name zu lang (höchstens 80 Zeichen)" }
        require(prompt.isNotBlank()) { "Prompt fehlt" }
        require(prompt.length <= 20_000) { "Prompt zu lang" }
        require(validTime(time)) { "Uhrzeit „$time“ ungültig (HH:MM)" }
        if (mode == Mode.RANGE) {
            require(validTime(end)) { "Ende „$end“ ungültig (HH:MM)" }
            require(LocalTime.parse(end) > LocalTime.parse(time)) { "Ende muss nach dem Beginn liegen ($time–$end)" }
        }
    }
}

/** Fälligkeit (rein, testbar). */
object ScheduleRules {
    /** Feste Uhrzeit verpasst (Rechner aus, Instanz beschäftigt)? Bis so viele Minuten danach wird nachgeholt. */
    const val CATCH_UP_MIN = 120L

    fun due(s: Schedule, now: LocalDateTime): Boolean {
        if (!s.enabled || !s.days.matches(now.dayOfWeek) || s.lastRunDate == now.toLocalDate().toString()) return false
        val t = now.toLocalTime()
        val start = runCatching { LocalTime.parse(s.time) }.getOrNull() ?: return false
        return when (s.mode) {
            Schedule.Mode.FIXED -> !t.isBefore(start) && (start.plusMinutes(CATCH_UP_MIN).let { lim -> lim.isBefore(start) || t.isBefore(lim) })
            Schedule.Mode.RANGE -> {
                val end = runCatching { LocalTime.parse(s.end) }.getOrNull() ?: return false
                !t.isBefore(start) && !t.isAfter(end)
            }
        }
    }
}

/** `schedules.json` im Konfigurationsordner (Rechte 0600): `{"schedules":[…]}`. */
class ScheduleStore(val file: File) {
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<Schedule>> = _list

    private fun load(): List<Schedule> = runCatching {
        val a = JSONObject(file.readText()).optJSONArray("schedules") ?: JSONArray()
        (0 until a.length()).mapNotNull { i -> runCatching { Schedule.fromJson(a.getJSONObject(i)) }.getOrNull() }
    }.getOrDefault(emptyList())

    @Synchronized private fun write(l: List<Schedule>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject().put("schedules", JSONArray(l.map { it.toJson() })).toString(2))
        runCatching { java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        _list.value = l
    }

    fun get(id: String): Schedule? = _list.value.firstOrNull { it.id == id }

    /** Neu anlegen oder ersetzen (gleiche ID); Laufdaten bleiben beim Bearbeiten erhalten. */
    @Synchronized fun save(s: Schedule): Schedule {
        s.validate()
        val old = get(s.id)
        val merged = if (old != null && s.lastRunDate == null) s.copy(lastRunDate = old.lastRunDate, lastResult = s.lastResult ?: old.lastResult) else s
        write(if (old != null) _list.value.map { if (it.id == s.id) merged else it } else _list.value + merged)
        return merged
    }

    @Synchronized fun delete(id: String): Boolean = (get(id) != null).also { if (it) write(_list.value.filter { s -> s.id != id }) }
    @Synchronized fun setEnabled(id: String, on: Boolean) { get(id)?.let { save(it.copy(enabled = on)) } }
    @Synchronized fun update(id: String, f: (Schedule) -> Schedule) { get(id)?.let { s -> write(_list.value.map { if (it.id == id) f(s) else it }) } }
}
