package app.claudia

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Ein geschlossener benannter Tab (v0.9.36): Name, Schließzeit, Token-Gesamtstand (für die Liste) und der volle Zustand. */
data class ClosedNamedTab(val name: String, val closedAt: Long, val totalTokens: Long, val state: JSONObject)

/**
 * Geschlossene benannte Tabs (`named_tabs.json`, 0600, atomar): Beim Schließen eines vom Nutzer benannten Tabs landet sein
 * kompletter Zustand (Name, Verlauf, Arbeitsordner, Modell, Arbeitsprofil, Token-Stand und -Limit) hier; „Wiederherstellen“
 * öffnet ihn wieder und entfernt ihn aus der Liste, „Löschen“ entfernt ihn endgültig. Namen sind eindeutig (ohne
 * Groß-/Kleinschreibung) – ein erneut geschlossener Tab gleichen Namens ersetzt den alten Eintrag.
 */
class NamedTabStore(private val file: File?) {
    private val _closed = MutableStateFlow(load())
    /** Geschlossene benannte Tabs, zuletzt geschlossener zuerst. */
    val closed: StateFlow<List<ClosedNamedTab>> = _closed

    /** Aus der Datei neu laden (nach einem Backup-Import, v0.9.37). */
    @Synchronized fun reload() { _closed.value = load() }

    fun find(name: String): ClosedNamedTab? = _closed.value.firstOrNull { same(it.name, name) }

    @Synchronized fun put(state: JSONObject, now: Long = System.currentTimeMillis()) {
        val name = state.optString("title").trim()
        if (name.isEmpty()) return
        val e = ClosedNamedTab(name, now, totalOf(state), JSONObject(state.toString()).put("closed_at", now))
        _closed.value = listOf(e) + _closed.value.filterNot { same(it.name, name) }
        save()
    }

    /** Geschlossenen benannten Tab umbenennen (v0.9.37, Fenster- & Tab-Verwaltung); Eindeutigkeit prüft der Aufrufer. */
    @Synchronized fun rename(old: String, new: String): Boolean {
        val e = find(old) ?: return false
        val t = new.trim().takeIf { it.isNotEmpty() } ?: return false
        val state = JSONObject(e.state.toString()).put("title", t).put("named", true).put("auto_title", false)
        _closed.value = _closed.value.map { if (it === e) ClosedNamedTab(t, e.closedAt, e.totalTokens, state) else it }
        save()
        return true
    }

    /** Eintrag entfernen (beim Wiederherstellen oder endgültigen Löschen); liefert ihn zurück. */
    @Synchronized fun remove(name: String): ClosedNamedTab? {
        val e = find(name) ?: return null
        _closed.value = _closed.value - e
        save()
        return e
    }

    private fun load(): List<ClosedNamedTab> {
        val f = file?.takeIf { it.isFile } ?: return emptyList()
        val arr = runCatching { JSONObject(f.readText()).optJSONArray("tabs") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("title").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            ClosedNamedTab(name, o.optLong("closed_at"), totalOf(o), o)
        }.distinctBy { it.name.lowercase() }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("version", 1).put("tabs", JSONArray(_closed.value.map { it.state })).toString(1))
            runCatching { java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }

    companion object {
        const val FILE = "named_tabs.json"
        /** So viele Verlaufseinträge behält ein geschlossener benannter Tab (offene Tabs: [ChatSession.SAVED_EVENTS]). */
        const val SAVED_EVENTS = 2000
        fun same(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)
        private fun totalOf(state: JSONObject): Long = app.claudia.llm.TokenCount.fromJson(state.optJSONObject("tokens")).total
    }
}

/**
 * Eine Zeile der zentralen Fenster- & Tab-Verwaltung (v0.9.37): offener, arbeitender, im Hintergrund laufender oder
 * geschlossener benannter Tab – mit Arbeitsordner, Modell (Schlüssel `PROVIDER:id`), Token-Stand und Anzahl der Nachrichten
 * (Fragen + Antworten des aktuellen Gesprächs). [id] = Tab-ID (null bei geschlossenen Tabs).
 */
data class TabInfo(val name: String, val state: State, val id: String?, val named: Boolean, val workspace: String,
                   val model: String?, val tokens: app.claudia.llm.TokenCount, val tokenLimit: Long?, val messages: Int,
                   /** Wartet auf eine Freigabe (nur offene/Hintergrund-Tabs). */ val waiting: Boolean = false,
                   /** Schließzeit (nur geschlossene Tabs). */ val closedAt: Long = 0) {
    /** offen = in der Leiste und frei; arbeitet = in der Leiste mit laufendem Auftrag; Hintergrund = Fenster zu, Auftrag läuft; geschlossen. */
    enum class State(val label: String) { OPEN("offen"), WORKING("arbeitet"), BACKGROUND("arbeitet im Hintergrund"), CLOSED("geschlossen") }

    /** Läuft hier gerade ein Auftrag? */
    val busy: Boolean get() = state == State.WORKING || state == State.BACKGROUND

    companion object {
        private val COUNTED = setOf(app.claudia.agent.HistoryEvent.Kind.PROMPT.name, app.claudia.agent.HistoryEvent.Kind.ANSWER.name)

        fun of(s: ChatSession, background: Boolean): TabInfo {
            val busy = s.busy.value || s.pending.value != null
            val msgs = s.history.events.value.count { it.seq >= s.chatFrom.value && it.kind.name in COUNTED }
            return TabInfo(s.title.value, when { background -> State.BACKGROUND; busy -> State.WORKING; else -> State.OPEN }, s.id, s.named.value,
                s.workspace.value.path, s.model.value?.key ?: s.preferredModelKey, s.tokens.value, s.tokenLimit.value, msgs, waiting = s.pending.value != null)
        }

        fun of(e: ClosedNamedTab): TabInfo {
            val o = e.state
            val ev = o.optJSONArray("events")
            val msgs = if (ev == null) 0 else (0 until ev.length()).count { ev.optJSONObject(it)?.optString("kind") in COUNTED }
            return TabInfo(e.name, State.CLOSED, null, true, o.optString("workspace"), o.optString("model").takeIf { it.isNotBlank() },
                app.claudia.llm.TokenCount.fromJson(o.optJSONObject("tokens")), o.optLong("token_limit", 0).takeIf { it > 0 }, msgs, closedAt = e.closedAt)
        }
    }
}
