package app.claudia

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Prompt-Vorlage zum schnellen Wiederverwenden im Chat (v0.9.34). [role] = vorgeschlagenes [AgentRole]-Profil (Name). */
data class PromptTemplate(val id: String, val title: String, val content: String, val role: String = "") {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("content", content).put("role", role)

    companion object {
        fun parse(o: JSONObject): PromptTemplate? = runCatching {
            PromptTemplate(o.getString("id"), o.getString("title").trim(), o.getString("content"), o.optString("role", ""))
                .takeIf { it.title.isNotEmpty() && it.content.isNotBlank() }
        }.getOrNull()
        fun newId(): String = "t" + java.util.UUID.randomUUID().toString().take(8)
    }
}

/** Prompt-Vorlagen in `prompt_templates.json`; fehlt die Datei, gibt es die [DEFAULTS]. */
class PromptTemplateStore(val file: File) {
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<PromptTemplate>> = _list

    private fun load(): List<PromptTemplate> {
        if (!file.isFile) return DEFAULTS
        return runCatching {
            val a = JSONObject(file.readText()).getJSONArray("templates")
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(PromptTemplate::parse) }
        }.getOrDefault(DEFAULTS)
    }

    /** Aus der Datei neu laden (z. B. nach einem Backup-Import). */
    fun reload() { _list.value = load() }

    @Synchronized private fun write(l: List<PromptTemplate>) {
        file.absoluteFile.parentFile?.mkdirs()
        file.writeText(JSONObject().put("templates", JSONArray(l.map { it.toJson() })).toString(2))
        _list.value = l
    }

    /** Neu anlegen (ans Ende) oder an derselben Position ersetzen (gleiche ID); Titel und Inhalt sind Pflicht. */
    @Synchronized fun save(t: PromptTemplate): PromptTemplate {
        require(t.title.isNotBlank()) { "Titel fehlt" }
        require(t.content.isNotBlank()) { "Inhalt fehlt" }
        val clean = t.copy(title = t.title.trim().take(80))
        val l = _list.value
        write(if (l.any { it.id == clean.id }) l.map { if (it.id == clean.id) clean else it } else l + clean)
        return clean
    }

    @Synchronized fun remove(id: String) = write(_list.value.filter { it.id != id })

    companion object {
        val DEFAULTS = listOf(
            PromptTemplate("tpl-code-review", "Code-Review",
                "Prüfe den folgenden Code auf Fehler, Sicherheitsprobleme und Verbesserungsmöglichkeiten:\n\n", AgentRole.CODE_WORKSHOP.name),
            PromptTemplate("tpl-research", "Recherche-Zusammenfassung",
                "Recherchiere aktuelle Informationen zu folgendem Thema und fasse sie kompakt mit Quellen zusammen:\n\n", AgentRole.RESEARCH_NEWS.name),
            PromptTemplate("tpl-safety-check", "Sicherheits-Check",
                "Prüfe die folgende Anfrage bzw. das folgende Vorhaben auf Risiken und schlage sichere Alternativen vor:\n\n", AgentRole.CAREFUL_REVIEWER.name),
        )
    }
}
