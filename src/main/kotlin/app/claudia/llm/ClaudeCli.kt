package app.claudia.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Die lokal installierte und angemeldete `claude` CLI (Claude Code mit bestehendem Claude-Abo) als LLM-Backend.
 * Aufgerufen wird ausschließlich die offizielle CLI (`claude -p --model <alias> --output-format text --permission-mode acceptEdits
 * --add-dir <Arbeitsordner>`) im Arbeitsordner;
 * CLAUDiA liest dafür keinerlei Tokens oder Anmeldedaten aus Dateien. Werkzeugaufrufe (inkl. der in Claude Code
 * konfigurierten MCP-Server und Berechtigungen) führt die CLI selbst aus – CLAUDiAs eigene Werkzeuge und Freigaben
 * gelten für diese Modelle nicht.
 */
object ClaudeCli {
    const val PROVIDER_NAME = "CLAUDE_CLI"
    const val LABEL = "Claude CLI (Abo)"

    /** Angebotene Modelle (Reihenfolge = Dropdown, Sonnet ist Standard) → Alias für `claude --model`. */
    val MODELS = listOf("claude-sonnet" to "sonnet", "claude-opus" to "opus", "claude-haiku" to "haiku")

    const val NOTICE = "Claude CLI (Abo) aktiv: Werkzeugaufrufe führt die claude CLI direkt aus – mit ihren eigenen Werkzeugen, " +
        "konfigurierten MCP-Servern und Berechtigungen. CLAUDiAs Werkzeuge und Freigabe-Dialoge gelten dafür nicht."

    /** Provider mit dem gefundenen Binary als „Basis-URL“ (es gibt keinen HTTP-Endpunkt). */
    fun provider(binary: File) = Provider(PROVIDER_NAME, LABEL, binary.path)

    fun isCli(p: Provider) = p.name == PROVIDER_NAME

    /** `claude` im `PATH` oder unter `~/.local/bin/claude` (ausführbar), sonst null. */
    fun find(env: Map<String, String>, home: File): File? {
        val dirs = env["PATH"].orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }.map(::File) + File(home, ".local/bin")
        return dirs.asSequence().map { File(it, "claude") }.firstOrNull { it.isFile && it.canExecute() }
    }

    fun models(binary: File): List<LlmModel> = provider(binary).let { p ->
        MODELS.map { (id, _) -> LlmModel(p, id, free = false, tools = true, contextLength = 200_000) }
    }

    /** `claude-opus` → `opus`; unbekannte IDs unverändert (z. B. vollständige Modellnamen). */
    fun alias(id: String): String = MODELS.firstOrNull { it.first == id }?.second ?: id

    /**
     * Kommandozeile für [model] im Arbeitsordner [workDir]: `--permission-mode acceptEdits` und `--add-dir <Arbeitsordner>`,
     * damit die CLI im gewählten Arbeitsordner Dateien anlegen und bearbeiten darf (Shell-Befehle o. Ä. regeln weiter die
     * Berechtigungen von Claude Code).
     */
    fun command(model: LlmModel, workDir: File): List<String> =
        listOf(model.provider.baseUrl, "-p", "--model", alias(model.id), "--output-format", "text",
            "--permission-mode", "acceptEdits", "--add-dir", workDir.path)

    /**
     * Gespräch → ein Prompt für `claude -p` (stdin). Die CLI ist zustandslos; frühere Runden gehen als Verlauf mit.
     * CLAUDiAs System-Prompt (beschreibt CLAUDiAs eigene Werkzeuge) und Werkzeug-Nachrichten werden nicht übergeben.
     */
    fun prompt(messages: List<JSONObject>): String {
        val turns = messages.filter { it.optString("role") in setOf("user", "assistant") }
            .mapNotNull { m -> m.optString("content").trim().takeIf { it.isNotEmpty() }?.let { m.getString("role") to it } }
        if (turns.isEmpty()) return ""
        val last = turns.last()
        val earlier = turns.dropLast(1)
        if (earlier.isEmpty()) return last.second
        return buildString {
            append("Bisheriger Gesprächsverlauf (zur Einordnung):\n")
            earlier.forEach { (r, c) -> append(if (r == "user") "[Nutzer]: " else "[Assistent]: ").append(c).append("\n\n") }
            append("Aktuelle Nachricht:\n").append(last.second)
        }
    }
}

/**
 * [ChatBackend] über die `claude` CLI. Der Prozess läuft in [workDir]; ein Abbruch (Stopp-Knopf) beendet ihn.
 * [timeoutMs] = Obergrenze für einen Agenten-Lauf der CLI.
 */
class ClaudeCliChat(
    private val workDir: () -> File,
    private val timeoutMs: Long = 30 * 60_000L,
) : ChatBackend {
    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = run(model, messages, timeoutMs)

    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = run(model, messages, timeoutMs)

    private suspend fun run(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = withContext(Dispatchers.IO) {
        val prompt = ClaudeCli.prompt(messages).ifEmpty { throw LlmException("Leerer Prompt für die claude CLI") }
        val dir = workDir().takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))
        val proc = try {
            ProcessBuilder(ClaudeCli.command(model, dir)).directory(dir).redirectErrorStream(false).start()
        } catch (e: Exception) { throw LlmException("claude CLI nicht startbar (${model.provider.baseUrl}): ${e.message}") }
        try {
            // stdout/stderr parallel lesen, damit volle Puffer den Prozess nicht blockieren
            val out = StringBuilder(); val err = StringBuilder()
            val readers = listOf(proc.inputStream to out, proc.errorStream to err).map { (s, b) ->
                Thread({ runCatching { b.append(s.bufferedReader().readText()) } }, "claudia-claude-cli").apply { isDaemon = true; start() }
            }
            proc.outputStream.bufferedWriter().use { it.write(prompt) }
            val end = System.currentTimeMillis() + timeoutMs
            while (!proc.waitFor(100, TimeUnit.MILLISECONDS)) {
                if (!coroutineContext.isActive) break
                if (System.currentTimeMillis() > end) { proc.destroyForcibly(); throw LlmException("claude CLI: Zeitüberschreitung nach ${timeoutMs / 1000} s") }
                delay(1)
            }
            if (!coroutineContext.isActive) { proc.destroyForcibly(); throw kotlinx.coroutines.CancellationException("abgebrochen") }
            readers.forEach { it.join(2000) }
            val code = proc.exitValue()
            if (code != 0) throw LlmException("claude CLI (Exit $code): ${err.toString().trim().ifEmpty { out.toString().trim() }.take(500)}")
            ChatReply(out.toString().trim(), emptyList())
        } finally { if (proc.isAlive) proc.destroyForcibly() }
    }
}

/** Leitet Modelle der `claude` CLI an [cli], alle übrigen an [http] weiter. */
class RoutingChat(private val http: ChatBackend, private val cli: ChatBackend) : ChatBackend {
    private fun pick(m: LlmModel) = if (ClaudeCli.isCli(m.provider)) cli else http
    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = pick(model).complete(model, messages, tools)
    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long) = pick(model).ask(model, messages, timeoutMs)
}
