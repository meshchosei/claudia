package app.claudia

import app.claudia.agent.MemoryStore
import app.claudia.core.Http
import app.claudia.core.Redact
import app.claudia.llm.CatalogSources
import app.claudia.llm.ChatBackend
import app.claudia.llm.CliBackends
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File

/**
 * „Prüfen“ im Konfig-Editor: erst eine schnelle lokale Prüfung (Syntax, Erreichbarkeit der URLs, CLI-Programme im `PATH`,
 * Grenzen des Gedächtnisses), danach – mit geschwärzten Keys/Tokens – eine Einschätzung des aktuell gewählten Modells
 * (brauchbar? bessere Flags/Quellen?). Ein vollständiger Verbesserungsvorschlag des Modells (```-Block) kann übernommen werden.
 */
class ConfigChecker(
    private val http: Http,
    private val env: Map<String, String> = System.getenv(),
    private val home: File = File(System.getProperty("user.home")),
    private val urlTimeoutMs: Long = 6000,
    /** Zusätzliche Suchordner für CLI-Programme (im Betrieb: [app.claudia.llm.CliPaths.machineDirs]). */
    private val cliDirs: () -> List<File> = { emptyList() },
) {
    enum class Level { OK, INFO, WARN, ERROR }
    /** Ein Befund; [line] 1-basiert (null = ganze Datei). */
    data class Finding(val level: Level, val message: String, val line: Int? = null)
    data class Result(val findings: List<Finding>, val llmAnswer: String? = null, val llmModel: String? = null,
                      val suggestion: String? = null, val llmError: String? = null) {
        val worst: Level get() = findings.maxOfOrNull { it.level } ?: Level.OK
    }

    /** Lokale Prüfung (Netz/Dateisystem; im IO-Dispatcher aufrufen). */
    fun local(kind: Claudia.ConfigKind, text: String): List<Finding> = when (kind) {
        Claudia.ConfigKind.CATALOG_SOURCES -> catalog(text)
        Claudia.ConfigKind.CLI_BACKENDS -> cli(text)
        Claudia.ConfigKind.MEMORY_GLOBAL, Claudia.ConfigKind.MEMORY_PROJECT -> memory(text)
        Claudia.ConfigKind.REMOTE_FILE -> emptyList()
    }

    private fun syntax(errors: List<String>): List<Finding> = errors.map { e ->
        Finding(Level.ERROR, e.substringAfter(": ", e), Regex("""^Zeile (\d+)""").find(e)?.groupValues?.get(1)?.toIntOrNull())
    }

    private fun lineOf(text: String, needle: String): Int? = text.lines().indexOfFirst { needle in it }.takeIf { it >= 0 }?.plus(1)

    private fun catalog(text: String): List<Finding> {
        val out = syntax(CatalogSources.validate(text)).toMutableList()
        val sources = CatalogSources.parse(text).filter { it.enabled }
        if (sources.isEmpty()) out += Finding(Level.WARN, "Keine aktive Quelle – CLAUDiA nutzt nur Cache, eigene Endpunkte, Ollama und lokale CLIs.")
        for (s in sources) {
            val line = lineOf(text, s.url)
            val body: String = (if (s.url.startsWith("file:")) {
                runCatching { File(java.net.URI(s.url)).readText() }.getOrNull().also { if (it == null) out += Finding(Level.ERROR, "Datei nicht lesbar: ${s.url}", line) }
            } else {
                val r = http.get(s.url, timeoutMs = urlTimeoutMs)
                when {
                    r == null -> { out += Finding(Level.ERROR, "Nicht erreichbar: ${s.url}", line); null }
                    r.status != 200 -> { out += Finding(Level.ERROR, "HTTP ${r.status}: ${s.url}", line); null }
                    else -> r.body
                }
            }) ?: continue
            val n = runCatching {
                when (s.type) {
                    CatalogSources.Type.STATUS -> FreeCatalog.parseStatus(body).size
                    CatalogSources.Type.DATA_JSON -> FreeCatalog.parseDataJson(body).size
                    CatalogSources.Type.README -> (FreeCatalog.parseReadmeProviders(body) + FreeCatalog.parseReadmeSections(body)).distinctBy { it.slug }.size
                }
            }.getOrDefault(-1)
            out += when {
                n > 0 -> Finding(Level.OK, "${s.label}: erreichbar, $n Anbieter lesbar", line)
                n == 0 -> Finding(Level.WARN, "${s.label}: erreichbar, aber keine Anbieter erkannt (Format „${s.type.keyword}“ passend?)", line)
                else -> Finding(Level.ERROR, "${s.label}: erreichbar, aber nicht im Format „${s.type.keyword}“ lesbar", line)
            }
        }
        return out
    }

    private fun cli(text: String): List<Finding> {
        val out = syntax(CliBackends.validate(text)).toMutableList()
        val active = CliBackends.parse(text).filter { it.enabled }
        if (active.isEmpty()) out += Finding(Level.INFO, "Kein CLI-Backend aktiv.")
        for (b in active) {
            val line = lineOf(text, b.name + " |") ?: lineOf(text, b.name)
            val bin = CliBackends.find(b.program, env, home, cliDirs())
            out += if (bin == null) Finding(Level.WARN, "${b.name}: Programm „${b.program}“ nicht gefunden (PATH, ~/.local/bin, npm/nvm/volta/fnm, Login-Shell) – erscheint nicht im Dropdown", line)
                else Finding(Level.OK, "${b.name}: ${bin.path} · ${b.models.size} Modell(e)", line)
            val cmd = b.command.joinToString(" ")
            if ("{model}" !in cmd) out += Finding(Level.WARN, "${b.name}: kein {model} im Befehl – alle Modelle dieser Zeile rufen dasselbe auf", line)
            if ("{prompt}" !in cmd) out += Finding(Level.INFO, "${b.name}: kein {prompt} – der Prompt geht über stdin", line)
            if (CliBackends.guardPrompt(b.command) != b.command)
                out += Finding(Level.WARN, "${b.name}: {prompt} steht hinter einer Option mit mehreren Werten (z. B. --add-dir) – „--“ davor setzen (CLAUDiA ergänzt es beim Aufruf automatisch)", line)
        }
        return out
    }

    private fun memory(text: String): List<Finding> {
        val out = mutableListOf<Finding>()
        val bullets = text.lines().withIndex().filter { it.value.trim().startsWith("- ") }
        out += if (bullets.size > MemoryStore.MAX_FACTS) Finding(Level.ERROR, "${bullets.size} Stichpunkte – höchstens ${MemoryStore.MAX_FACTS}")
            else Finding(Level.OK, "${bullets.size}/${MemoryStore.MAX_FACTS} Stichpunkte")
        bullets.filter { it.value.trim().length - 2 > MemoryStore.MAX_LEN }.forEach { out += Finding(Level.ERROR, "länger als ${MemoryStore.MAX_LEN} Zeichen", it.index + 1) }
        bullets.filter { redact(it.value) != it.value }.forEach { out += Finding(Level.WARN, "enthält vermutlich ein Geheimnis (Key/Token) – gehört nicht ins Gedächtnis", it.index + 1) }
        text.lines().withIndex().filter { val t = it.value.trim(); t.isNotEmpty() && !t.startsWith("- ") && !t.startsWith("#") }
            .forEach { out += Finding(Level.INFO, "kein Stichpunkt („- …“) – wird nicht als Fakt gelesen", it.index + 1) }
        return out
    }

    /** Text für das Modell: Keys, Tokens und Schlüssel in URLs geschwärzt. */
    fun redact(s: String): String = Redact.text(s)
        .replace(Regex("""(?i)([?&](?:key|api[_-]?key|token|access[_-]?token|secret)=)[^&\s]+"""), "$1•••")
        .replace(Regex("""AIza[0-9A-Za-z_-]{30,}"""), "•••")
        .replace(Regex("""(?i)(token|secret|passwor[td])(\s*[=:]\s*)\S{8,}"""), "$1$2•••")

    /** Prüfung komplett: lokal, dann (wenn ein Modell gewählt ist) die Einschätzung des Modells. */
    suspend fun check(kind: Claudia.ConfigKind, fileName: String, text: String, model: LlmModel?, llm: ChatBackend?, llmTimeoutMs: Long = 90_000): Result {
        val findings = withContext(Dispatchers.IO) { local(kind, text) }
        if (model == null || llm == null) return Result(findings, llmError = "Kein Modell gewählt – nur lokale Prüfung.")
        val msgs = listOf(JSONObject().put("role", "system").put("content", SYSTEM),
            JSONObject().put("role", "user").put("content", prompt(kind, fileName, redact(text), findings)))
        return try {
            val reply = withTimeout(llmTimeoutMs + 1000) { llm.ask(model, msgs, llmTimeoutMs) }
            val answer = reply.content?.trim().orEmpty()
            val (shown, suggestion) = splitSuggestion(answer)
            // Vorschlag nur anbieten, wenn er wirklich anders ist und keine geschwärzten Stellen enthält (sonst gingen Keys verloren)
            val usable = suggestion?.takeIf { it.trim() != text.trim() && "•••" !in it }
            Result(findings, shown.ifBlank { "(keine Anmerkungen)" }, model.id, usable)
        } catch (e: TimeoutCancellationException) {
            Result(findings, llmModel = model.id, llmError = "${model.id}: keine Antwort in ${llmTimeoutMs / 1000} s")
        } catch (e: Exception) {
            Result(findings, llmModel = model.id, llmError = "${model.id}: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    companion object {
        const val SYSTEM = "Du prüfst eine Konfigurationsdatei der Desktop-App CLAUDiA. Antworte knapp auf Deutsch in höchstens 8 Stichpunkten: " +
            "Sind die Einträge brauchbar? Können Daten abgerufen werden? Gibt es bessere Flags, Quellen oder Formulierungen? Erfinde keine " +
            "URLs oder Programmoptionen, bei denen du unsicher bist – sag dann, dass es zu prüfen ist. Nur wenn du konkrete Verbesserungen hast, " +
            "gib danach die VOLLSTÄNDIGE verbesserte Datei in genau einem ```text-Block zurück (Kommentare beibehalten, geschwärzte Stellen ••• nicht verändern)."

        private val FORMAT = mapOf(
            Claudia.ConfigKind.CATALOG_SOURCES to "Eine Quelle je Zeile: `status <url>` (JSON im Format von awesome-freellm-apis status.json) oder `readme <url>` (Markdown mit Tabelle). https:// oder file:///; # schaltet ab.",
            Claudia.ConfigKind.CLI_BACKENDS to "Eine Zeile je lokalem CLI-Programm: `Name | Modelle | Befehl`. Modelle kommagetrennt, `anzeige=wert` setzt `wert` für {model}. Platzhalter {model}, {prompt} (fehlt er: stdin), {dir} (Arbeitsordner). Aufruf ohne Shell; # schaltet ab. Das Programm soll nicht-interaktiv antworten und reinen Text ausgeben.",
            Claudia.ConfigKind.MEMORY_GLOBAL to "Dauerhaftes globales Gedächtnis von CLAUDiA: höchstens 40 kurze Stichpunkte `- …` (je ≤ 200 Zeichen), keine Geheimnisse; gilt für alle Projekte.",
            Claudia.ConfigKind.MEMORY_PROJECT to "Dauerhaftes Projekt-Gedächtnis von CLAUDiA: höchstens 40 kurze Stichpunkte `- …` (je ≤ 200 Zeichen) zu Regeln, Pfaden, Build-Befehlen, Entscheidungen; keine Geheimnisse.",
        )

        fun prompt(kind: Claudia.ConfigKind, fileName: String, redacted: String, findings: List<Finding>): String = buildString {
            append("Datei: ").append(fileName).append("\nFormat: ").append(FORMAT.getValue(kind)).append("\n\nErgebnis der lokalen Prüfung:\n")
            findings.forEach { f -> append("- ").append(f.level.name).append(f.line?.let { " (Zeile $it)" } ?: "").append(": ").append(f.message).append('\n') }
            if (findings.isEmpty()) append("- keine Befunde\n")
            append("\nInhalt (Keys/Tokens geschwärzt):\n```text\n").append(redacted.trimEnd()).append("\n```")
        }

        /** Antwort → (Text ohne Vorschlagsblock, vollständiger Vorschlag aus dem ersten ```-Block). */
        fun splitSuggestion(answer: String): Pair<String, String?> {
            val m = Regex("""```[a-zA-Z]*[ \t]*\r?\n(.*?)```""", RegexOption.DOT_MATCHES_ALL).find(answer) ?: return answer to null
            val block = m.groupValues[1].trimEnd()
            return answer.removeRange(m.range).trim() to block.takeIf { it.isNotBlank() }?.plus("\n")
        }
    }
}
