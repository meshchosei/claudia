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

/** Befehls-Vorlage eines CLI-Backends; hängt am [Provider] der zugehörigen Modelle. */
data class CliSpec(
    /** Befehl als Argumentliste; das erste Element ist bereits der aufgelöste Programmpfad. */
    val command: List<String>,
    /** Modell-ID im Dropdown → Wert für `{model}`. */
    val modelArgs: Map<String, String> = emptyMap(),
)

/** Eine Zeile aus `cli_backends.txt`: `Name | Modelle | Befehl`. */
data class CliBackend(val name: String, val models: List<Pair<String, String>>, val command: List<String>, val enabled: Boolean = true) {
    /** Programm (erstes Wort des Befehls). */
    val program: String get() = command.first()
}

/**
 * Lokale CLI-Programme als LLM-Backends (z. B. `claude`, `codex`, `gemini` oder eigene Skripte) – frei konfigurierbar in
 * `~/.config/claudia/cli_backends.txt`. Je Zeile `Name | Modelle | Befehl` mit Platzhaltern `{model}`, `{prompt}`
 * (fehlt er, geht der Prompt über stdin) und `{dir}` (Arbeitsordner). Ausgeführt wird ohne Shell (keine Injektion über den
 * Prompt). Nur Programme, die im `PATH`, unter `~/.local/bin` oder am angegebenen Pfad ausführbar sind, erscheinen im
 * Dropdown – je Backend als eigene Gruppe. Werkzeugaufrufe führt das CLI-Programm selbst aus; CLAUDiA liest dafür keine
 * Tokens oder Anmeldedaten aus Dateien.
 */
object CliBackends {
    val DEFAULT_TEXT = """
        # CLAUDiA – lokale CLI-Backends, eine Zeile je Programm: Name, Modelle und Befehl, getrennt durch senkrechte Striche
        # Modelle: kommagetrennt; „anzeige=wert“ zeigt „anzeige“ im Dropdown und setzt „wert“ für {model} ein.
        # Platzhalter: {model}, {prompt} (fehlt er, geht der Prompt über stdin), {dir} (aktueller Arbeitsordner).
        # Das Programm (erstes Wort) muss im PATH, unter ~/.local/bin oder als Pfad (/…, ~/…) ausführbar sein – sonst erscheint es nicht.
        # Kein Shell-Aufruf: Argumente gehen direkt an das Programm ("…" gruppiert). # am Zeilenanfang = abgeschaltet.
        # „--“ vor {prompt}: Optionen mit mehreren Werten (z. B. --add-dir) können den Prompt sonst als weiteren Wert schlucken.
        # Werkzeugaufrufe führt das CLI-Programm selbst aus (eigene Werkzeuge, MCP-Server, Berechtigungen).
        Claude CLI (Abo) | claude-sonnet=sonnet, claude-opus=opus, claude-haiku=haiku | claude -p --model {model} --output-format text --permission-mode acceptEdits --add-dir {dir} -- {prompt}
        # Codex CLI | gpt-5-codex | codex exec -m {model} {prompt}
        # Gemini CLI | gemini-2.5-pro | gemini -p {prompt} -m {model}
    """.trimIndent() + "\n"

    const val NOTICE = "{0} aktiv: Werkzeugaufrufe führt das CLI-Programm {1} direkt aus – mit seinen eigenen Werkzeugen, " +
        "konfigurierten MCP-Servern und Berechtigungen. CLAUDiAs Werkzeuge und Freigabe-Dialoge gelten dafür nicht."

    /** Längstes Einzelargument, das Linux annimmt (MAX_ARG_STRLEN 128 KiB) – mit Reserve. */
    const val MAX_ARG = 120_000

    /** Alle Zeilen (auch abgeschaltete `# …`, sofern sie gültig aussehen). */
    fun parse(text: String): List<CliBackend> = text.lines().mapNotNull { raw ->
        val l = raw.trim()
        val off = l.startsWith("#")
        parseLine(l.removePrefix("#").trim())?.copy(enabled = !off)
    }

    private fun parseLine(l: String): CliBackend? {
        val parts = l.split("|").map { it.trim() }
        if (parts.size != 3 || parts.any { it.isEmpty() }) return null
        val models = parts[1].split(",").map { it.trim() }.filter { it.isNotEmpty() }.map { m ->
            if ('=' in m) m.substringBefore('=').trim() to m.substringAfter('=').trim() else m to m
        }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
        val cmd = tokenize(parts[2])
        if (models.isEmpty() || cmd.isEmpty()) return null
        return CliBackend(parts[0], models, cmd)
    }

    /** Fehler je aktiver Zeile (Kommentare/Leerzeilen sind frei). */
    fun validate(text: String): List<String> = text.lines().withIndex().mapNotNull { (i, raw) ->
        val l = raw.trim()
        if (l.isEmpty() || l.startsWith("#")) return@mapNotNull null
        val parts = l.split("|").map { it.trim() }
        when {
            parts.size != 3 -> "Zeile ${i + 1}: erwartet „Name | Modelle | Befehl“"
            parts[0].isEmpty() -> "Zeile ${i + 1}: Name fehlt"
            parseLine(l) == null -> "Zeile ${i + 1}: Modelle oder Befehl fehlen"
            else -> null
        }
    }

    /** Befehl in Argumente zerlegen; `"…"` und `'…'` gruppieren. */
    fun tokenize(s: String): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder(); var quote: Char? = null; var has = false
        for (c in s) when {
            quote != null -> if (c == quote) quote = null else cur.append(c)
            c == '"' || c == '\'' -> { quote = c; has = true }
            c.isWhitespace() -> { if (has || cur.isNotEmpty()) { out += cur.toString(); cur.clear(); has = false } }
            else -> cur.append(c)
        }
        if (has || cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** Programm finden: Pfad (`/…`, `~/…`, `./…`) direkt, sonst `PATH` und `~/.local/bin`. Nur ausführbare Dateien. */
    fun find(program: String, env: Map<String, String>, home: File): File? {
        fun ok(f: File) = f.isFile && f.canExecute()
        if ('/' in program) return File(if (program.startsWith("~/")) home.path + program.substring(1) else program).takeIf(::ok)
        val dirs = env["PATH"].orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }.map(::File) + File(home, ".local/bin")
        return dirs.asSequence().map { File(it, program) }.firstOrNull(::ok)
    }

    /** Stabiler Anbieter-Schlüssel aus dem Programmnamen, z. B. `claude` → `CLAUDE_CLI` (Modell-Schlüssel bleiben gleich). */
    fun providerName(program: String, taken: Set<String>): String {
        val base = File(program).name.uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_').ifEmpty { "PROGRAMM" } + "_CLI"
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }.first { it !in taken }
    }

    /** Aktive Backends, deren Programm existiert → Modelle; dazu Hinweise für fehlende Programme. */
    fun detect(text: String, env: Map<String, String>, home: File): Pair<List<LlmModel>, List<String>> {
        val models = mutableListOf<LlmModel>(); val notes = mutableListOf<String>(); val taken = mutableSetOf<String>()
        for (b in parse(text).filter { it.enabled }) {
            val bin = find(b.program, env, home)
            if (bin == null) { notes += "CLI ${b.name}: ${b.program} nicht gefunden"; continue }
            val name = providerName(b.program, taken).also { taken += it }
            val p = Provider(name, b.name, bin.path, cli = CliSpec(listOf(bin.path) + b.command.drop(1), b.models.toMap()))
            models += b.models.map { (id, _) -> LlmModel(p, id, free = false, tools = true) }
            notes += "CLI ${b.name}: ${bin.path}"
        }
        return models to notes
    }

    /** Optionen, die mehrere Werte annehmen (claude CLI) – ein folgendes `{prompt}` würde sonst als weiterer Wert gelesen. */
    val VARIADIC = setOf("--add-dir", "--allowedTools", "--allowed-tools", "--disallowedTools", "--disallowed-tools", "--mcp-config", "--betas", "--tools")

    /**
     * Befehls-Vorlage absichern: steht `{prompt}` als eigenes Argument hinter einer Mehrwert-Option (z. B. `--add-dir {dir}`)
     * und fehlt `--`, wird `--` davor eingefügt (auch für ältere `cli_backends.txt`).
     */
    fun guardPrompt(command: List<String>): List<String> {
        val i = command.indexOf("{prompt}")
        val prev = command.getOrNull(i - 1) ?: return command
        // „-p {prompt}“: {prompt} ist Wert einer Option → unverändert; „--add-dir=/a {prompt}“ trägt den Wert schon selbst
        if (i <= 0 || prev == "--" || (prev.startsWith("-") && '=' !in prev)) return command
        if (command.subList(0, i).none { it in VARIADIC || it.substringBefore('=') in VARIADIC }) return command
        return command.subList(0, i) + "--" + command.subList(i, command.size)
    }

    /** Schlüssel in `config.properties`: `false` schaltet die Standard-Freigabeliste ([ALLOWED_TOOLS]) für `claude -p` ab. */
    const val ALLOWED_TOOLS_KEY = "cli_allowed_tools"

    /** Standard-Freigabe für sichere Projekt-Workflows (Dateien, Build, Git, Release) – gilt in jedem Projektordner. */
    val ALLOWED_TOOLS = listOf("Read", "Edit", "Write", "Glob", "Grep",
        "Bash(./gradlew *)", "Bash(./build-release.sh *)", "Bash(git status *)", "Bash(git diff *)", "Bash(git log *)",
        "Bash(git add *)", "Bash(git commit *)", "Bash(git push *)", "Bash(gh release *)", "Bash(gh workflow *)",
        "Bash(gh run *)", "Bash(python3 *)")

    /** Ist [value] aus `config.properties` „an“? Fehlt der Wert, gilt die Freigabe als aktiv. */
    fun allowedToolsEnabled(value: String?): Boolean = value?.trim()?.lowercase() !in setOf("false", "off", "0", "no", "nein", "aus")

    /**
     * Fügt `--allowedTools` (eine kommagetrennte Liste, kein Mehrwert-Argument) hinzu: nur für `claude` im Print-Modus
     * (`-p`/`--print`) und nur, wenn die Vorlage nicht selbst `--allowedTools` setzt.
     */
    fun withAllowedTools(command: List<String>): List<String> {
        if (command.isEmpty() || File(command[0]).name != "claude") return command
        if (command.none { it == "-p" || it == "--print" }) return command
        if (command.any { it.substringBefore('=') in setOf("--allowedTools", "--allowed-tools") }) return command
        return listOf(command[0], "--allowedTools", ALLOWED_TOOLS.joinToString(",")) + command.drop(1)
    }

    /** Argumentliste für [model]; `null` für den Prompt = über stdin. */
    fun command(model: LlmModel, dir: File, prompt: String, allowTools: Boolean = false): Pair<List<String>, String?> {
        val spec = model.provider.cli ?: error("${model.id} ist kein CLI-Modell")
        val arg = spec.modelArgs[model.id] ?: model.id
        var viaArg = false
        val cmd = guardPrompt(spec.command).let { if (allowTools) withAllowedTools(it) else it }.mapIndexed { i, t ->
            if (i == 0) t else {
                if ("{prompt}" in t) viaArg = true
                t.replace("{model}", arg).replace("{dir}", dir.path).replace("{prompt}", prompt)
            }
        }
        return cmd to (if (viaArg) null else prompt)
    }

    /**
     * Gespräch → ein Prompt für das CLI-Programm. Das Programm ist zustandslos; frühere Runden gehen als Verlauf mit.
     * CLAUDiAs System-Prompt (beschreibt CLAUDiAs eigene Werkzeuge) und Werkzeug-Nachrichten werden nicht übergeben.
     */
    fun prompt(messages: List<JSONObject>): String {
        val turns = messages.filter { it.optString("role") in setOf("user", "assistant") }
            .mapNotNull { m -> m.optString("content").trim().takeIf { it.isNotEmpty() }?.let { m.getString("role") to it } }
        if (turns.isEmpty()) return ""
        val last = turns.last(); val earlier = turns.dropLast(1)
        if (earlier.isEmpty()) return last.second
        return buildString {
            append("Bisheriger Gesprächsverlauf (zur Einordnung):\n")
            earlier.forEach { (r, c) -> append(if (r == "user") "[Nutzer]: " else "[Assistent]: ").append(c).append("\n\n") }
            append("Aktuelle Nachricht:\n").append(last.second)
        }
    }
}

/** `cli_backends.txt`: lesen (bei Bedarf mit Vorlage anlegen), prüfen, speichern. */
class CliBackendStore(val file: File) {
    fun text(): String {
        if (!file.isFile) runCatching { file.parentFile?.mkdirs(); file.writeText(CliBackends.DEFAULT_TEXT) }
        return runCatching { file.readText() }.getOrDefault(CliBackends.DEFAULT_TEXT)
    }

    /** Prüfen und speichern; liefert die Fehler (leer = gespeichert). */
    fun save(text: String): List<String> {
        val errors = CliBackends.validate(text)
        if (errors.isEmpty()) { file.parentFile?.mkdirs(); file.writeText(text.trimEnd() + "\n") }
        return errors
    }
}

/**
 * [ChatBackend] für CLI-Modelle: startet das Programm im Arbeitsordner [workDir] ohne Shell. Ein Abbruch (Stopp-Knopf)
 * beendet den Prozess; [timeoutMs] = Obergrenze für einen Lauf.
 */
class CliChat(private val workDir: () -> File, private val timeoutMs: Long = 30 * 60_000L,
              private val allowTools: () -> Boolean = { true }) : ChatBackend {
    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = run(model, messages, timeoutMs)
    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = run(model, messages, timeoutMs)

    private suspend fun run(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = withContext(Dispatchers.IO) {
        val label = model.provider.label
        val prompt = CliBackends.prompt(messages).ifEmpty { throw LlmException("Leerer Prompt für $label") }
        val dir = workDir().takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))
        val (cmd, stdin) = CliBackends.command(model, dir, prompt, allowTools())
        if (stdin == null && prompt.length > CliBackends.MAX_ARG)
            throw LlmException("$label: Prompt zu lang für ein Kommandozeilen-Argument (${prompt.length} Zeichen) – {prompt} aus dem Befehl entfernen, dann geht er über stdin.")
        val proc = try { ProcessBuilder(cmd).directory(dir).start() }
            catch (e: Exception) { throw LlmException("$label nicht startbar (${cmd.first()}): ${e.message}") }
        try {
            // stdout/stderr parallel lesen, damit volle Puffer den Prozess nicht blockieren
            val out = StringBuilder(); val err = StringBuilder()
            val readers = listOf(proc.inputStream to out, proc.errorStream to err).map { (s, b) ->
                Thread({ runCatching { b.append(s.bufferedReader().readText()) } }, "claudia-cli").apply { isDaemon = true; start() }
            }
            // Prompt über stdin – sonst stdin sofort schließen (manche CLIs warten sonst auf Eingabe)
            proc.outputStream.bufferedWriter().use { w -> stdin?.let { w.write(it) } }
            val end = System.currentTimeMillis() + timeoutMs
            while (!proc.waitFor(50, TimeUnit.MILLISECONDS)) {
                if (!coroutineContext.isActive) break
                if (System.currentTimeMillis() > end) { app.claudia.tools.killTree(proc); throw LlmException("$label: Zeitüberschreitung nach ${timeoutMs / 1000} s") }
                delay(1)
            }
            if (!coroutineContext.isActive) { app.claudia.tools.killTree(proc); throw kotlinx.coroutines.CancellationException("abgebrochen") }
            readers.forEach { it.join(2000) }
            val code = proc.exitValue()
            if (code != 0) throw LlmException("$label (Exit $code): ${err.toString().trim().ifEmpty { out.toString().trim() }.take(500)}")
            ChatReply(out.toString().trim(), emptyList())
        } finally { if (proc.isAlive) app.claudia.tools.killTree(proc) }
    }
}

/** Leitet CLI-Modelle an [cli], alle übrigen an [http] weiter. */
class RoutingChat(private val http: ChatBackend, private val cli: ChatBackend) : ChatBackend {
    private fun pick(m: LlmModel) = if (m.cli) cli else http
    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = pick(model).complete(model, messages, tools)
    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long) = pick(model).ask(model, messages, timeoutMs)
}
