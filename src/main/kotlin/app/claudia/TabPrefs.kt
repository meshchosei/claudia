package app.claudia

import org.json.JSONObject

/**
 * Tab-Preferences eines benannten Tabs (v0.9.38): Überschreibungen globaler Einstellungen, die ausschließlich für diesen Tab
 * gelten. null bzw. leer = globaler Wert. Gespeichert mit dem Tab in `tabs.json` / `named_tabs.json`.
 */
data class TabPrefs(
    /** Modell-Schlüssel `PROVIDER:id`. */ val model: String? = null,
    /** Arbeitsordner (absoluter Pfad). */ val workspace: String? = null,
    val role: AgentRole? = null,
    /** Werkzeuge an/aus; „Vorsichtiger Prüfer“ schaltet sie unabhängig davon ab. */ val tools: Boolean? = null,
    /** Eigener Zusatz zum System-Prompt. */ val systemPrompt: String = "",
) {
    val isEmpty: Boolean get() = model == null && workspace == null && role == null && tools == null && systemPrompt.isBlank()

    fun toJson(): JSONObject = JSONObject().putOpt("model", model).putOpt("workspace", workspace).putOpt("role", role?.name)
        .putOpt("tools", tools).putOpt("system_prompt", systemPrompt.takeIf { it.isNotBlank() })

    companion object {
        fun fromJson(o: JSONObject?): TabPrefs = if (o == null) TabPrefs() else TabPrefs(
            model = o.optString("model").takeIf { it.isNotBlank() },
            workspace = o.optString("workspace").takeIf { it.isNotBlank() },
            role = o.optString("role").takeIf { it.isNotBlank() }?.let(AgentRole::parse),
            tools = if (o.has("tools")) o.optBoolean("tools", true) else null,
            systemPrompt = o.optString("system_prompt"),
        )
    }
}
