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

    /**
     * Programm finden: Pfad (`/…`, `~/…`, `./…`) direkt, sonst `PATH`, typische Home-Ordner (`~/.local/bin`,
     * `~/.npm-global/bin`, nvm/volta/fnm …) und [extra] (Login-Shell-`PATH`, Systemordner) – siehe [CliPaths].
     */
    fun find(program: String, env: Map<String, String>, home: File, extra: List<File> = emptyList()): File? =
        CliPaths.find(program, env, home, extra)

    /** Stabiler Anbieter-Schlüssel aus dem Programmnamen, z. B. `claude` → `CLAUDE_CLI` (Modell-Schlüssel bleiben gleich). */
    fun providerName(program: String, taken: Set<String>): String {
        val base = File(program).name.uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_').ifEmpty { "PROGRAMM" } + "_CLI"
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }.first { it !in taken }
    }

    /** Aktive Backends, deren Programm existiert → Modelle; dazu Hinweise für fehlende Programme. */
    fun detect(text: String, env: Map<String, String>, home: File, extra: List<File> = emptyList()): Pair<List<LlmModel>, List<String>> {
        val models = mutableListOf<LlmModel>(); val notes = mutableListOf<String>(); val taken = mutableSetOf<String>()
        for (b in parse(text).filter { it.enabled }) {
            val bin = find(b.program, env, home, extra)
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

    /**
     * „Werkzeuge: Aus“ für `claude -p`: keine eingebauten Werkzeuge (`--tools=`) und keine MCP-Server
     * (`--strict-mcp-config`). Eigene `--tools`-Angaben der Vorlage entfallen. Andere Programme bleiben unverändert.
     */
    fun withoutTools(command: List<String>): List<String> {
        if (!isClaudePrint(command)) return command
        val out = mutableListOf<String>(); var i = 0
        while (i < command.size) {
            val t = command[i]
            when {
                t == "--" -> { out += command.subList(i, command.size); break }
                t == "--tools" -> while (i + 1 < command.size && !command[i + 1].startsWith("-") && "{prompt}" !in command[i + 1]) i++
                t.startsWith("--tools=") -> Unit
                else -> out += t
            }
            i++
        }
        return listOf(out[0], "--tools=", "--strict-mcp-config") + out.drop(1)
    }

    /** Schlüssel in `config.properties`: `false` schaltet den Live-Fortschritt (`--output-format stream-json`) für `claude -p` ab. */
    const val LIVE_PROGRESS_KEY = "cli_live_progress"

    /** Ist der Live-Fortschritt laut `config.properties` an? Fehlt der Wert, ist er an. */
    fun liveProgressEnabled(value: String?): Boolean = allowedToolsEnabled(value)

    /** `claude` im Print-Modus (`-p`/`--print`)? Nur dort gibt es `--output-format stream-json`. */
    fun isClaudePrint(command: List<String>): Boolean =
        command.isNotEmpty() && File(command[0]).name == "claude" && command.any { it == "-p" || it == "--print" }

    /**
     * Schaltet `claude -p` auf `--output-format stream-json --verbose` um (eine JSON-Zeile je Ereignis; ohne `--verbose`
     * verweigert `claude -p` stream-json). Ein vorhandenes `--output-format …` wird ersetzt. Andere Programme bleiben unverändert.
     */
    fun withStreamJson(command: List<String>, /** auch entstehende Werkzeugaufrufe melden */ partial: Boolean = false): List<String> {
        if (!isClaudePrint(command)) return command
        val out = mutableListOf<String>(); var i = 0
        while (i < command.size) {
            val t = command[i]
            when {
                t == "--" -> { out += command.subList(i, command.size); break }
                t == "--output-format" -> i++                                       // Wert überspringen
                t.startsWith("--output-format=") -> Unit
                else -> out += t
            }
            i++
        }
        val extra = listOf("--output-format", "stream-json") + (if ("--verbose" in out) emptyList() else listOf("--verbose")) +
            (if (partial && PARTIAL !in out) listOf(PARTIAL) else emptyList())
        return listOf(out[0]) + extra + out.drop(1)
    }

    /** Option von `claude -p` für Teilstücke der Antwort; ältere Versionen kennen sie nicht. */
    const val PARTIAL = "--include-partial-messages"

    /** Präfix der Live-Statusschritte in der Denk-/Statusanzeige. */
    const val STATUS_PREFIX = "CLI · "

    /**
     * Eine `stream-json`-Zeile → kompakter Statusschritt (`CLI · Read App.kt`, `CLI · Bash ./gradlew test`) oder `null`
     * (kein Werkzeugaufruf, kein JSON). Mehrere Werkzeugaufrufe in einer Zeile → der letzte zählt.
     */
    fun streamStatus(line: String): String? {
        val j = parseJson(line) ?: return null
        return when (j.optString("type")) {
            "assistant" -> {
                val content = j.optJSONObject("message")?.optJSONArray("content") ?: return null
                (0 until content.length()).mapNotNull { content.optJSONObject(it) }.filter { it.optString("type") == "tool_use" }
                    .lastOrNull()?.let { toolStatus(it.optString("name"), it.optJSONObject("input") ?: JSONObject()) }
            }
            "system" -> if (j.optString("subtype") == "init") STATUS_PREFIX + "Start" + j.optString("model").takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty() else null
            else -> null
        }
    }

    /** Werkzeugaufruf der claude CLI → `CLI · Name Ziel`; Dateien nur mit Namen, lange Befehle gekürzt. */
    fun toolStatus(name: String, input: JSONObject): String {
        fun s(vararg k: String) = k.firstNotNullOfOrNull { input.optString(it).takeIf { v -> v.isNotBlank() } }?.replace(Regex("\\s+"), " ")?.trim()
        val target = when (name) {
            "Read", "Edit", "Write", "MultiEdit", "NotebookEdit" -> s("file_path", "notebook_path", "path")?.let { File(it).name }
            "Bash" -> s("command")
            "Glob", "Grep" -> s("pattern")
            "WebFetch" -> s("url")
            "WebSearch" -> s("query")
            "Task", "Agent" -> s("description")
            else -> s("file_path", "path", "command", "pattern", "url", "query", "description")
        }.orEmpty().let { if (it.length > 70) it.take(69) + "…" else it }
        return (STATUS_PREFIX + name.ifBlank { "Werkzeug" } + if (target.isEmpty()) "" else " $target").trim()
    }

    /**
     * Antworttext aus der `stream-json`-Ausgabe: der `result`-Text des letzten `{"type":"result"}`; fehlt er, die Textblöcke
     * der Assistenten-Nachrichten; ist gar nichts JSON, der Rohtext (Fallback auf normale Textausgabe).
     */
    fun streamResult(output: String): String {
        val events = output.lines().mapNotNull { parseJson(it) }
        if (events.isEmpty()) return output.trim()
        events.lastOrNull { it.optString("type") == "result" && it.has("result") }?.let { return it.optString("result").trim() }
        val texts = events.filter { it.optString("type") == "assistant" }.flatMap { e ->
            val c = e.optJSONObject("message")?.optJSONArray("content") ?: return@flatMap emptyList()
            (0 until c.length()).mapNotNull { c.optJSONObject(it) }.filter { it.optString("type") == "text" }.map { it.optString("text").trim() }
        }.filter { it.isNotEmpty() }
        if (texts.isNotEmpty()) return texts.joinToString("\n\n")
        // keine Antwort im Stream: Nicht-JSON-Zeilen (z. B. Hinweise des Programms) als Text
        return output.lines().filter { parseJson(it) == null }.joinToString("\n").trim()
    }

    /** Meldet das `result`-Ereignis einen Fehler (`is_error`)? Dann dessen Text, sonst `null`. */
    fun streamError(output: String): String? = output.lines().mapNotNull { parseJson(it) }
        .lastOrNull { it.optString("type") == "result" }?.takeIf { it.optBoolean("is_error") }
        ?.let { r -> r.optString("result").ifBlank { r.optString("subtype").ifBlank { "Fehler" } } }

    /**
     * Token-Verbrauch aus der `stream-json`-Ausgabe (v0.9.36): `usage` des letzten `result`-Ereignisses (Summe des ganzen
     * Laufs inkl. Cache-Tokens); fehlt es, die Summe der `usage`-Angaben der Assistenten-Nachrichten. null = keine Angabe.
     */
    fun streamUsage(output: String): TokenUsage? {
        val events = output.lines().mapNotNull { parseJson(it) }
        events.lastOrNull { it.optString("type") == "result" && it.has("usage") }?.let { r -> Tokens.parse(r.optJSONObject("usage"))?.let { return it } }
        val parts = events.filter { it.optString("type") == "assistant" }.mapNotNull { e -> Tokens.parse(e.optJSONObject("message")?.optJSONObject("usage")) }
        if (parts.isEmpty()) return null
        return TokenUsage(parts.sumOf { it.input }, parts.sumOf { it.output }, cacheRead = parts.sumOf { it.cacheRead }, cacheWrite = parts.sumOf { it.cacheWrite })
    }

    private fun parseJson(line: String): JSONObject? {
        val t = line.trim()
        if (!t.startsWith("{")) return null
        return runCatching { JSONObject(t) }.getOrNull()
    }

    /** Argumentliste für [model]; `null` für den Prompt = über stdin. [stream] = `claude -p` auf stream-json umstellen. */
    fun command(model: LlmModel, dir: File, prompt: String, allowTools: Boolean = false, stream: Boolean = false, noTools: Boolean = false, partial: Boolean = false): Pair<List<String>, String?> {
        val spec = model.provider.cli ?: error("${model.id} ist kein CLI-Modell")
        val arg = spec.modelArgs[model.id] ?: model.id
        var viaArg = false
        val cmd = guardPrompt(spec.command).let { if (allowTools) withAllowedTools(it) else it }.let { if (stream) withStreamJson(it, partial) else it }.let { if (noTools) withoutTools(it) else it }.mapIndexed { i, t ->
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
              private val allowTools: () -> Boolean = { true },
              /** Live-Fortschritt (`cli_live_progress`): `claude -p` mit stream-json starten und Werkzeugschritte melden. */
              private val liveProgress: () -> Boolean = { false }) : ChatBackend {
    /** Die installierte `claude` kennt [CliBackends.PARTIAL] nicht. */
    @Volatile private var noPartial = false

    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = run(model, messages, timeoutMs)
    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = run(model, messages, timeoutMs)

    private suspend fun run(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = withContext(Dispatchers.IO) {
        val label = model.provider.label
        val prompt = CliBackends.prompt(messages).ifEmpty { throw LlmException("Leerer Prompt für $label") }
        val dir = workDir().takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))
        val stream = liveProgress() && model.provider.cli?.command?.let(CliBackends::isClaudePrint) == true
        val noTools = coroutineContext[CliNoTools] != null
        val live = if (stream && !noTools) coroutineContext[ToolStream] else null
        val partial = live != null && !noPartial
        val (cmd, stdin) = CliBackends.command(model, dir, prompt, allowTools() && !noTools, stream, noTools, partial)
        if (stdin == null && prompt.length > CliBackends.MAX_ARG)
            throw LlmException("$label: Prompt zu lang für ein Kommandozeilen-Argument (${prompt.length} Zeichen) – {prompt} aus dem Befehl entfernen, dann geht er über stdin.")
        val proc = try {
            ProcessBuilder(cmd).directory(dir).apply {
                // Programmordner vorn in den PATH: npm-Skripte (nvm/fnm) finden so ihr `node`, auch mit knappem Desktop-PATH
                File(cmd.first()).parentFile?.takeIf { File(cmd.first()).isAbsolute }?.let { d ->
                    environment()["PATH"] = listOf(d.path, environment()["PATH"].orEmpty()).filter { it.isNotEmpty() }.joinToString(File.pathSeparator)
                }
            }.start()
        }
            catch (e: Exception) { throw LlmException("$label nicht startbar (${cmd.first()}): ${e.message}") }
        val report = coroutineContext[CliProgress]
        val files = live?.let(::CliToolEvents)
        try {
            // stdout/stderr parallel lesen, damit volle Puffer den Prozess nicht blockieren
            val out = StringBuilder(); val err = StringBuilder()
            val readers = listOf(proc.inputStream to out, proc.errorStream to err).map { (s, b) ->
                val lines = stream && s === proc.inputStream
                Thread({ runCatching {
                    if (!lines) b.append(s.bufferedReader().readText())
                    // stream-json: Zeile für Zeile, Werkzeugschritte sofort an die Statusanzeige
                    else s.bufferedReader().forEachLine { line ->
                        if (files?.line(line) == true) return@forEachLine
                        synchronized(b) { b.append(line).append('\n') }
                        CliBackends.streamStatus(line)?.let { st -> runCatching { report?.onStatus?.invoke(st) } }
                    }
                } }, "claudia-cli").apply { isDaemon = true; start() }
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
            val text = if (stream) synchronized(out) { out.toString() } else out.toString()
            // unbekannte Option: das Programm hat noch nichts getan, also ohne sie neu starten
            if (code != 0 && partial && CliBackends.PARTIAL in err) { noPartial = true; return@withContext run(model, messages, timeoutMs) }
            if (code != 0) throw LlmException("$label (Exit $code): ${err.toString().trim()
                .ifEmpty { if (stream) CliBackends.streamError(text) ?: CliBackends.streamResult(text) else text.trim() }.take(500)}")
            if (!stream) return@withContext ChatReply(text.trim(), emptyList())
            CliBackends.streamError(text)?.let { throw LlmException("$label: ${it.take(500)}") }
            ChatReply(CliBackends.streamResult(text), emptyList(), usage = CliBackends.streamUsage(text))
        } finally { if (proc.isAlive) app.claudia.tools.killTree(proc) }
    }
}

/**
 * Kanal für Live-Statusschritte eines CLI-Laufs (`CLI · Read App.kt`): der Aufrufer (Agent-Schleife eines Tabs) legt ihn in
 * den Coroutine-Kontext, [CliChat] meldet darüber jeden Werkzeugschritt aus dem stream-json-Ausgabestrom. Wird aus einem
 * Lese-Thread aufgerufen.
 */
/** Markiert einen Auftrag als „Werkzeuge aus“ (v0.9.38): [CliChat] startet `claude -p` dann ohne Werkzeuge. */
object CliNoTools : kotlin.coroutines.CoroutineContext.Element, kotlin.coroutines.CoroutineContext.Key<CliNoTools> {
    override val key: kotlin.coroutines.CoroutineContext.Key<*> get() = this
}

class CliProgress(val onStatus: (String) -> Unit) : kotlin.coroutines.AbstractCoroutineContextElement(CliProgress) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<CliProgress>
}

/** Leitet CLI-Modelle an [cli], alle übrigen an [http] weiter. */
class RoutingChat(private val http: ChatBackend, private val cli: ChatBackend) : ChatBackend {
    private fun pick(m: LlmModel) = if (m.cli) cli else http
    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = pick(model).complete(model, messages, tools)
    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long) = pick(model).ask(model, messages, timeoutMs)
}
