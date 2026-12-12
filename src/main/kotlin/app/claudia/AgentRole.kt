package app.claudia

/**
 * Agenten-Profile (v0.9.34): legen fest, welche bestätigungspflichtigen Werkzeuge überhaupt bis zur Freigabe-Frage kommen.
 * Lesende Werkzeuge ohne Bestätigung laufen in jedem Profil. Gespeichert in `config.properties` unter [KEY].
 *
 * [blocked] = Werkzeuge, deren Bestätigungsanfrage das Profil sofort ablehnt; `null` = jede Bestätigungsanfrage.
 */
enum class AgentRole(val label: String, val description: String, private val blocked: Set<String>?, val promptHint: String) {
    CODE_WORKSHOP("Code-Werkstatt",
        "Voller Werkzeugumfang: Dateien schreiben, Befehle ausführen, Git – Freigaben wie gewohnt.",
        emptySet(), ""),
    RESEARCH_NEWS("Recherche & News",
        "Web lesen (fetch_url), Dateien lesen und durchsuchen; Schreiben, Shell-Befehle mit Freigabe und MCP-Aufrufe werden abgelehnt.",
        setOf("write_file", "edit_file", "run_shell", "mcp_call", "analyze"),
        "AKTIVES PROFIL „Recherche & News“: Recherchiere mit fetch_url und lesenden Werkzeugen, fasse mit Quellen zusammen. " +
            "Ändere keine Dateien und führe keine freigabepflichtigen Befehle aus."),
    CAREFUL_REVIEWER("Vorsichtiger Prüfer",
        "Reines Prüfen ohne Werkzeuge: Es wird kein Werkzeug-Schema mitgesendet (spart Tokens), Freigaben werden abgelehnt.",
        null,
        "AKTIVES PROFIL „Vorsichtiger Prüfer“: Nur analysieren und Risiken benennen, anhand dessen, was im Gespräch steht. " +
            "Schlage Änderungen als Text vor.");

    /** Darf eine Aktion von [tool], die eine Bestätigung braucht, zur Freigabe-Frage weiter? */
    fun permits(tool: String): Boolean = blocked?.let { tool !in it } ?: false

    companion object {
        const val KEY = "agent_role"
        val DEFAULT = CODE_WORKSHOP
        fun parse(s: String?): AgentRole = entries.firstOrNull { it.name.equals(s?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}
