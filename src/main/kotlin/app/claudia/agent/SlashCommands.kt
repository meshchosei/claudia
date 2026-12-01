package app.claudia.agent

import java.io.File

/**
 * Eigene `/befehle` (Makros): Textdateien `<name>.md` bzw. `<name>.txt` in `~/.config/claudia/commands/` (global) und
 * `<Arbeitsordner>/.claudia/commands/` (Projekt, hat Vorrang). `/<name> [zusatz]` lädt die Datei als Aufgaben-Vorlage;
 * `{{input}}` wird durch den Zusatztext ersetzt (ohne Platzhalter wird er angehängt). Eingebaut: `/help`.
 */
class SlashCommands(private val globalDir: File, private val projectDir: () -> File?) {
    data class Command(val name: String, val file: File, val project: Boolean) {
        /** Erste sinnvolle Zeile der Vorlage (ohne Markdown-Zeichen) als Kurzbeschreibung. */
        val summary: String get() = runCatching { file.readLines() }.getOrDefault(emptyList()).map { it.trim().trimStart('#', '>', '-', '*', ' ') }
            .firstOrNull { it.isNotEmpty() }?.take(90).orEmpty()
    }

    sealed interface Result {
        /** Vorlage ausgefüllt → als Aufgabe senden. */
        data class Prompt(val command: Command, val text: String) : Result
        /** `/help` (Liste anzeigen). */
        data object Help : Result
        /** `/name` gibt es nicht. */
        data class Unknown(val name: String) : Result
        /** Kein Befehl (z. B. ein Pfad wie `/etc/hosts …`) → normal senden. */
        data object None : Result
    }

    /** Beispiel-Befehle beim allerersten Start (Ordner existiert noch nicht) anlegen. */
    fun seed(): Boolean {
        if (globalDir.exists()) return false
        globalDir.mkdirs()
        EXAMPLES.forEach { (n, t) -> File(globalDir, n).writeText(t) }
        return true
    }

    /** Alle Befehle, Projekt vor global; Name = Dateiname ohne Endung (klein). */
    fun list(): List<Command> {
        val out = LinkedHashMap<String, Command>()
        fun scan(dir: File?, project: Boolean) = dir?.listFiles()?.filter { it.isFile && it.extension.lowercase() in EXT }?.sortedBy { it.name }?.forEach { f ->
            val n = f.nameWithoutExtension.lowercase()
            if (NAME.matches(n) && n !in BUILTIN && (project || n !in out)) out[n] = Command(n, f, project)
        }
        scan(globalDir, false)
        scan(projectDir()?.let { File(it, ".claudia/commands") }, true)
        return out.values.sortedBy { it.name }
    }

    fun find(name: String): Command? = list().firstOrNull { it.name == name.lowercase() }

    /** Eingabe auswerten: `/name rest` → Vorlage, `/help`, unbekannt oder kein Befehl. */
    fun parse(input: String): Result {
        val t = input.trim()
        val m = INVOCATION.find(t) ?: return Result.None
        val name = m.groupValues[1].lowercase()
        val rest = t.substring(m.value.length).trim()
        if (name in BUILTIN) return Result.Help
        val c = find(name) ?: return if (rest.startsWith("/") || '/' in name) Result.None else Result.Unknown(name)
        return Result.Prompt(c, expand(runCatching { c.file.readText() }.getOrDefault(""), rest))
    }

    companion object {
        val EXT = setOf("md", "txt")
        val NAME = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")
        /** `/name` am Anfang, danach Leerraum oder Ende (ein Pfad wie `/etc/x` passt nicht). */
        private val INVOCATION = Regex("""^/([A-Za-z0-9][A-Za-z0-9_-]{0,39})(?=\s|$)""")
        val BUILTIN = setOf("help", "hilfe", "?")
        const val PLACEHOLDER = "{{input}}"

        fun expand(template: String, input: String): String {
            val t = template.trim()
            return when {
                // ohne Zusatztext: Zeilen, die nur aus dem Platzhalter (ggf. mit Beschriftung) bestehen, ganz weglassen
                PLACEHOLDER in t && input.isEmpty() -> t.lines().filterNot { PLACEHOLDER in it && it.replace(PLACEHOLDER, "").trim().let { r -> r.isEmpty() || r.endsWith(":") } }
                    .joinToString("\n").replace(PLACEHOLDER, "").trim()
                PLACEHOLDER in t -> t.replace(PLACEHOLDER, input).trim()
                input.isNotEmpty() -> "$t\n\n$input"
                else -> t
            }
        }

        fun defaultDir(configDir: File) = File(configDir, "commands")

        val EXAMPLES = listOf(
            "review.md" to """
                # Code-Review der aktuellen Änderungen
                Prüfe die nicht committeten Änderungen im Arbeitsordner (git_status, git_diff) wie ein erfahrener Reviewer:
                - echte Fehler (Logik, Grenzfälle, Nebenläufigkeit, Sicherheit) zuerst, mit Datei:Zeile
                - fehlende oder schwache Tests
                - nur danach kurze Hinweise zu Lesbarkeit
                Ändere nichts, liste die Befunde nach Schwere geordnet.
                Zusätzlicher Fokus: {{input}}
                """.trimIndent() + "\n",
            "status.md" to """
                # System- und Projektstatus
                Verschaffe dir einen kurzen Überblick und fasse ihn in höchstens 10 Zeilen zusammen:
                Rechner (uptime, df -h /, free -h), Arbeitsordner und Git-Status, laufende Hintergrundjobs (job_status),
                verbundene MCP-Server und Klone.
                {{input}}
                """.trimIndent() + "\n",
            "git-summary.md" to """
                # Git-Zusammenfassung
                Fasse die letzten Commits (git_log) und die offenen Änderungen (git_status, git_diff) verständlich zusammen:
                Was wurde gemacht, was ist noch offen, gibt es Auffälligkeiten? Schlage eine passende Commit-Nachricht für die
                offenen Änderungen vor (nicht selbst committen).
                {{input}}
                """.trimIndent() + "\n",
        )
    }
}
