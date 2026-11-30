package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.History
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.JdkHttp
import app.claudia.core.Redact
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatClient
import app.claudia.llm.FallbackChat
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.mcp.McpRegistry
import app.claudia.mcp.McpServer
import app.claudia.mcp.ServedTool
import app.claudia.mcp.McpWatchTool
import app.claudia.tools.AnalyzeTool
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.JobManager
import app.claudia.tools.Scratch
import app.claudia.tools.ConfirmationGate
import app.claudia.tools.EditFileTool
import app.claudia.tools.FileGuard
import app.claudia.tools.GitTool
import app.claudia.tools.ListDirTool
import app.claudia.tools.ProcessRunner
import app.claudia.tools.ReadFileTool
import app.claudia.tools.RunShellTool
import app.claudia.tools.SearchFilesTool
import app.claudia.tools.ToolRegistry
import app.claudia.tools.WriteFileTool
import app.claudia.workspace.GitInfo
import app.claudia.workspace.Workspace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

/** Ein Prüfhinweis, den Claude Code über `post_claudia_review` geschickt hat. */
data class Review(val timeMs: Long, val text: String, val severity: String, val file: String?, val line: Int?)

/**
 * App-Zustand von CLAUDiA: Modelle (automatisch erkannt), Arbeitsordner + Git, Agent mit Werkzeugen, externe MCP-Server
 * und der eigene MCP-Server für Claude Code. Die Oberfläche beobachtet nur StateFlows.
 */
class Claudia(
    val config: Config = Config(),
    private val http: Http = JdkHttp(),
    llmOverride: ChatBackend? = null,
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    mcpPort: Int = McpServer.DEFAULT_PORT,
    /** Modell-Erkennung (Tests: ohne echtes Home/Umgebung, damit nie ein echter Key gelesen wird). */
    private val discovery: () -> LlmDiscovery = { LlmDiscovery(http) },
    /** Scratch-Ordner für Hilfsdateien und Auswertungen (Tests: Temp-Ordner). */
    val scratchDir: File = Scratch.defaultDir(),
    /** Hintergrundjob fertig → Agent wertet automatisch aus. */
    private val autoFollowUp: Boolean = true,
) {
    val history = History()

    // ---- Modelle
    private val _models = MutableStateFlow<List<LlmModel>>(emptyList())
    val models: StateFlow<List<LlmModel>> = _models
    private val _model = MutableStateFlow<LlmModel?>(null)
    val model: StateFlow<LlmModel?> = _model
    private val _discovering = MutableStateFlow(false)
    val discovering: StateFlow<Boolean> = _discovering
    private val _llmNotes = MutableStateFlow<List<String>>(emptyList())
    val llmNotes: StateFlow<List<String>> = _llmNotes
    @Volatile private var openRouterKey: String? = null

    // ---- Arbeitsordner & Git
    private val _workspace = MutableStateFlow(Workspace.initial(last = config.workspace))
    val workspace: StateFlow<File> = _workspace
    private val _git = MutableStateFlow<List<GitInfo>>(emptyList())
    val git: StateFlow<List<GitInfo>> = _git

    // ---- Freigaben, Reviews, Agent-Status
    private val _pending = MutableStateFlow<Pair<ConfirmRequest, CompletableDeferred<Boolean>>?>(null)
    val pending: StateFlow<Pair<ConfirmRequest, CompletableDeferred<Boolean>>?> = _pending
    private val _reviews = MutableStateFlow<List<Review>>(emptyList())
    val reviews: StateFlow<List<Review>> = _reviews
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private var job: Job? = null

    /** Oberfläche fragt den Menschen; Tests ersetzen das. */
    var gate: ConfirmationGate = ConfirmationGate { req ->
        val d = CompletableDeferred<Boolean>()
        _pending.value = req to d
        try { d.await() } finally { _pending.value = null }
    }

    val mcp = McpRegistry(http, config)
    private val runner = ProcessRunner { _workspace.value }
    private val guard = FileGuard({ _workspace.value }, scratch = scratchDir)
    val jobs = JobManager(scope, { scratchDir }, ::jobDone)
    val tools = ToolRegistry(listOf(ReadFileTool(guard), ListDirTool(guard), SearchFilesTool(guard), WriteFileTool(guard), EditFileTool(guard), RunShellTool(runner)) +
        GitTool.all(runner) { _workspace.value } + mcp.agentTools() +
        listOf(McpWatchTool(jobs, mcp::readOnly, mcp::call), AnalyzeTool(runner, { scratchDir }, { _workspace.value })) + jobs.agentTools())
    private val note: (String) -> Unit = { history.add(HistoryEvent.Kind.SYSTEM, it) }
    /** Bei 429 auf `:free`-Modellen automatisch auf andere kostenlose Modelle ausweichen. */
    val fallback = FallbackChat(llmOverride ?: ChatClient(http, { openRouterKey }, note), { _models.value }, note)
    private val llm: ChatBackend = fallback
    val agent = AgentLoop(llm, tools, { gate.confirm(it) }, history, ::systemPrompt)

    val server = McpServer({ config.mcpToken }, ::servedTools, mcpPort)

    // ------------------------------------------------------------------ Start & Erkennung

    fun start() {
        runCatching { server.start() }.onFailure { history.add(HistoryEvent.Kind.ERROR, "MCP-Server nicht gestartet (Port ${server.port} belegt?): ${it.message}") }
        scope.launch { discoverModels() }
        scope.launch { refreshWorkspace() }
        scope.launch { mcp.refresh() }
    }

    fun shutdown() { job?.cancel(); server.stop() }

    suspend fun discoverModels() {
        _discovering.value = true
        try {
            val r = withContext(Dispatchers.IO) { discovery().discover(config["openrouter_api_key"]) }
            openRouterKey = r.openRouterKey
            _models.value = r.models
            _llmNotes.value = r.notes
            val keep = _model.value?.takeIf { m -> r.models.any { it.key == m.key } }
            _model.value = keep ?: LlmDiscovery.pickDefault(r.models, config.lastModel)
        } finally { _discovering.value = false }
    }

    fun selectModel(m: LlmModel) { _model.value = m; config.lastModel = m.key; fallback.reset() }

    /** OpenRouter-Key eintragen (nur nötig, wenn keiner in Umgebung/Shell-Dateien steht) und neu erkennen. */
    fun setOpenRouterKey(key: String) {
        config["openrouter_api_key"] = key.trim().takeIf { it.isNotEmpty() }
        scope.launch { discoverModels() }
    }
    val hasOpenRouterKey: Boolean get() = openRouterKey != null

    fun setWorkspace(dir: File) {
        _workspace.value = dir.canonicalFile
        config.workspace = dir.canonicalPath
        agent.reset()
        history.add(HistoryEvent.Kind.SYSTEM, "Arbeitsordner: ${dir.canonicalPath}")
        scope.launch { refreshWorkspace() }
    }

    suspend fun refreshWorkspace() = withContext(Dispatchers.IO) {
        _git.value = Workspace.findRepos(_workspace.value).mapNotNull { Workspace.gitInfo(it) }
    }

    // ------------------------------------------------------------------ Agent

    /** Auswertungen fertiger Hintergrundjobs, die warten, bis der Agent frei ist. */
    private val followUps = java.util.concurrent.ConcurrentLinkedQueue<String>()

    @Synchronized fun send(prompt: String) {
        val m = _model.value ?: run { history.add(HistoryEvent.Kind.ERROR, "Kein Modell verfügbar – Ollama/LM Studio starten oder OPENROUTER_API_KEY setzen."); return }
        if (_busy.value || prompt.isBlank()) return
        _busy.value = true
        job = scope.launch {
            try { agent.run(prompt.trim(), m) }
            catch (e: kotlinx.coroutines.CancellationException) { history.add(HistoryEvent.Kind.SYSTEM, "Abgebrochen.") }
            catch (e: Exception) { history.add(HistoryEvent.Kind.ERROR, e.message ?: e.javaClass.simpleName) }
            finally { _busy.value = false; refreshWorkspace(); followUps.poll()?.let { scope.launch { send(it) } } }
        }
    }

    /** Hintergrundjob fertig: im Verlauf melden und (wenn gewünscht) den Agenten auswerten lassen. */
    private fun jobDone(j: JobManager.BgJob) {
        history.add(if (j.state == JobManager.State.FAILED) HistoryEvent.Kind.ERROR else HistoryEvent.Kind.SYSTEM,
            "Hintergrundjob #${j.id} ${when (j.state) { JobManager.State.DONE -> "fertig"; JobManager.State.CANCELLED -> "abgebrochen"; else -> "fehlgeschlagen" }}: ${j.title} – ${j.summary}")
        if (!autoFollowUp || j.state == JobManager.State.CANCELLED) return
        val p = "[Automatische Meldung] Hintergrundjob #${j.id} (${j.title}) ist ${if (j.state == JobManager.State.DONE) "fertig" else "fehlgeschlagen"}: ${j.summary}\n" +
            "Ergebnisdatei: ${j.resultFile}\nWerte das Ergebnis jetzt so aus, wie der Nutzer es ursprünglich wollte (mit analyze), und antworte ihm knapp."
        if (_busy.value) followUps += p else send(p)
    }

    fun stop() { job?.cancel(); _pending.value?.second?.complete(false) }

    /** Freigabe beantworten; [forTask] = gleichartige Aktionen bis zum Ende der Aufgabe ohne weitere Rückfrage. */
    fun answer(allow: Boolean, forTask: Boolean = false) {
        val p = _pending.value ?: return
        if (allow && forTask && p.first.grantable) agent.grant(p.first.grants)
        p.second.complete(allow)
    }

    /** Erste Verlaufsnummer des aktuellen Gesprächs: „Neu“ leert die Anzeige, der Verlauf (MCP) bleibt erhalten. */
    private val _chatFrom = MutableStateFlow(0L)
    val chatFrom: StateFlow<Long> = _chatFrom

    fun newChat() { if (!_busy.value) { agent.reset(); _chatFrom.value = history.nextSeq; history.add(HistoryEvent.Kind.SYSTEM, "Neues Gespräch") } }

    fun systemPrompt(): String {
        val ws = _workspace.value
        val g = _git.value.joinToString("\n") { "- ${it.root.path}: Branch ${it.branch}, ${it.changed.size} geänderte Datei(en)" }.ifEmpty { "- (kein Git-Repository)" }
        val servers = mcp.servers.value.filter { it.status == McpRegistry.Status.CONNECTED }.joinToString { it.name }.ifEmpty { "keine" }
        return """
            Du bist CLAUDiA, ein persönlicher KI-Coding- und System-Agent, der lokal auf dem Linux-Desktop des Nutzers läuft.
            Du bist KEIN reiner Web-Chatbot: Du hast echten Zugriff auf diesen Rechner über deine Werkzeuge – run_shell
            (beliebige lokale Befehle, z. B. curl, date, ls, apt, systemctl), Dateisystem (list_dir, read_file, search_files,
            edit_file, write_file), Git und MCP-Server. Nutze diese Werkzeuge aktiv und selbstständig, um Fragen zu beantworten
            und Aufgaben zu erledigen. Behaupte nie, du hättest keinen Echtzeit-, Internet- oder Systemzugriff – hole aktuelle
            Informationen stattdessen selbst (z. B. `curl -s https://…` oder `date` über run_shell). Rufe Werkzeuge über die
            bereitgestellte Tool-Calling-Schnittstelle auf, statt Befehle nur als Text vorzuschlagen.
            Arbeitsordner: ${ws.path}
            Git-Repositories:
            $g
            Verbundene MCP-Server: $servers (Werkzeuge über mcp_list_tools / mcp_call).
            Scratch-Ordner für Hilfsdateien: ${scratchDir.path} (lesen/schreiben ohne Rückfrage).
            Arbeitsweise für Beobachten und Auswerten – keine eigenen Monitor- oder Auswerte-Skripte schreiben:
            - Etwas über Zeit beobachten (z. B. Funk/Logs 15 Minuten mitlesen): mcp_watch. Es läuft im Hintergrund und meldet
              sich automatisch, wenn es fertig ist – nicht mit sleep warten und keinen Status melden, den du nicht geprüft hast
              (Zwischenstand: job_status).
            - Daten auswerten, zählen, filtern, Statistik: analyze (Python-Snippet, abgeschottet, ohne Rückfrage), z. B. mit der
              Ergebnisdatei von mcp_watch als input.
            - Hilfsdateien nur im Scratch-Ordner anlegen, nie im Arbeitsordner des Nutzers.
            - Bevor du meldest, dass etwas läuft oder funktioniert, prüfe es (Ausgabe, job_status, Exit-Code).
            Regeln: Erst lesen und verstehen (list_dir, read_file, search_files, git_status), dann gezielt ändern (edit_file bevorzugt,
            write_file nur für neue Dateien). Schreibende Aktionen und kritische Befehle bestätigt der Nutzer – lehnt er ab, nicht
            erneut versuchen. Keine Geheimnisse (Schlüssel, Tokens) ausgeben. Antworte knapp in der Sprache des Nutzers.
            Jetzt: ${java.time.LocalDate.now()}, ${app.claudia.tools.LocalTime.hm(System.currentTimeMillis())} (Ortszeit des Nutzers).
            Zeiten: Dem Nutzer immer Ortszeit nennen. Zeitstempel mit „Z“ bzw. „+00:00“ (z. B. von Funk-Nodes und Repeatern) sind UTC –
            vor der Ausgabe in Ortszeit umrechnen (in analyze z. B. datetime.fromisoformat(t.replace("Z","+00:00")).astimezone()).
        """.trimIndent()
    }

    // ------------------------------------------------------------------ Reviews (von Claude Code)

    fun addReview(text: String, severity: String, file: String?, line: Int?): Review {
        val r = Review(System.currentTimeMillis(), Redact.text(text.trim()), severity, file, line)
        _reviews.update { (it + r).takeLast(200) }
        history.add(HistoryEvent.Kind.REVIEW, r.text, file = file, severity = severity)
        return r
    }

    fun dismissReview(r: Review) = _reviews.update { it - r }

    // ------------------------------------------------------------------ MCP-Server-Werkzeuge (für Claude Code)

    fun servedTools(): List<ServedTool> = listOf(
        ServedTool("get_claudia_status", "Aktueller Zustand von CLAUDiA: aktives Modell, Arbeitsordner, Git-Stand der Repositories, verbundene MCP-Server, ob der Agent gerade arbeitet.",
            JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) { statusJson() },
        ServedTool("get_claudia_history", "Letzte Prompts, Werkzeugaufrufe, Dateiänderungen und Antworten von CLAUDiA (neueste zuletzt). Geheimnisse sind geschwärzt.",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 500).put("description", "Anzahl Einträge, Standard 50"))
                .put("kinds", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")
                    .put("enum", JSONArray(HistoryEvent.Kind.values().map { it.name.lowercase() }))).put("description", "Nur diese Arten"))), readOnly = true) { a ->
            val kinds = a.optJSONArray("kinds")?.let { k -> (0 until k.length()).mapNotNull { i -> runCatching { HistoryEvent.Kind.valueOf(k.getString(i).uppercase()) }.getOrNull() }.toSet() }
            val list = history.last(a.optInt("limit", 50).coerceIn(1, 500), kinds)
            JSONObject().put("events", JSONArray(list.map { e ->
                JSONObject().put("time", Instant.ofEpochMilli(e.timeMs).toString()).put("kind", e.kind.name.lowercase()).put("text", e.text.take(4000))
                    .putOpt("tool", e.tool).putOpt("file", e.file).putOpt("severity", e.severity)
            }))
        },
        ServedTool("post_claudia_review", "Schreibt einen Prüfhinweis oder Verbesserungsvorschlag sichtbar in CLAUDiAs Oberfläche (Karte „Hinweise von Claude Code“).",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("text", JSONObject().put("type", "string").put("description", "Hinweis/Vorschlag (Markdown erlaubt)"))
                .put("severity", JSONObject().put("type", "string").put("enum", JSONArray(listOf("info", "warning", "critical"))))
                .put("file", JSONObject().put("type", "string").put("description", "Betroffene Datei (optional)"))
                .put("line", JSONObject().put("type", "integer").put("description", "Zeile (optional)")))
                .put("required", JSONArray(listOf("text"))), readOnly = false) { a ->
            val text = a.optString("text").trim()
            require(text.isNotEmpty()) { "text fehlt" }
            require(text.length <= 20_000) { "text zu lang (höchstens 20 000 Zeichen)" }
            val sev = a.optString("severity", "info").lowercase().takeIf { it in setOf("info", "warning", "critical") } ?: "info"
            val r = addReview(text, sev, a.optString("file").takeIf { it.isNotBlank() }, if (a.has("line")) a.optInt("line") else null)
            JSONObject().put("ok", true).put("shown", true).put("time", Instant.ofEpochMilli(r.timeMs).toString())
        },
    )

    fun statusJson(): JSONObject {
        val m = _model.value
        return JSONObject()
            .put("version", AppVersion.NAME)
            .put("model", m?.let { JSONObject().put("provider", it.provider.name.lowercase()).put("id", it.id).put("free", it.free).put("tools", it.tools) } ?: JSONObject.NULL)
            .putOpt("fallback_model", m?.let { fallback.replacementFor(it)?.id })
            .put("available_models", _models.value.size)
            .put("workspace", _workspace.value.path)
            .put("busy", _busy.value)
            .put("waiting_for_confirmation", _pending.value?.first?.summary ?: JSONObject.NULL)
            .put("git", JSONArray(_git.value.map { g ->
                JSONObject().put("repo", g.root.path).put("branch", g.branch).put("changed_files", g.changed.size).put("changes", JSONArray(g.changed.take(50)))
                    .put("last_commits", JSONArray(g.commits)).putOpt("ahead", g.ahead).putOpt("behind", g.behind)
            }))
            .put("mcp_servers", JSONArray(mcp.servers.value.map { s -> JSONObject().put("name", s.name).put("url", s.url).put("status", s.status.name.lowercase()).put("tools", s.tools.size) }))
            .put("open_reviews", _reviews.value.size)
            .put("jobs", JSONArray(jobs.jobs.value.takeLast(10).map { it.toJson() }))
            .put("task_grants", JSONArray(agent.grantedForTask().sorted()))
    }
}
