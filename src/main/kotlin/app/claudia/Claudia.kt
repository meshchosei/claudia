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
import app.claudia.peer.DelegateResultTool
import app.claudia.peer.DelegateTaskTool
import app.claudia.peer.DelegatedTask
import app.claudia.peer.InstanceRegistry
import app.claudia.peer.Peer
import app.claudia.peer.PeerNetwork
import app.claudia.peer.STATUS_BUSY
import app.claudia.peer.STATUS_READY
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
    discovery: (() -> LlmDiscovery)? = null,
    /** Scratch-Ordner für Hilfsdateien und Auswertungen (Tests: Temp-Ordner). */
    val scratchDir: File = Scratch.defaultDir(),
    /** Hintergrundjob fertig → Agent wertet automatisch aus. */
    private val autoFollowUp: Boolean = true,
    /** Verzeichnis der laufenden Instanzen (Port + Token je Instanz); Standard `~/.config/claudia/instances`. */
    instancesDir: File = File(config.dir, "instances"),
    /** PID-Prüfung für Instanz-Einträge (Tests: austauschbar). */
    instanceAlive: (Long) -> Boolean = InstanceRegistry.Companion::pidAlive,
    /** Abstand der automatischen Handshakes mit Schwester-Instanzen. */
    private val peerIntervalMs: Long = 15_000,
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
    /** Keys je Anbieter (Provider-Name → Key) aus der letzten Erkennung – nur für Anfragen an genau diesen Anbieter. */
    @Volatile private var llmKeys: Map<String, String> = emptyMap()
    private val _keySources = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Slug → Herkunft des Keys (z. B. „Umgebung GROQ_API_KEY“); der Key selbst wird nie angezeigt. */
    val keySources: StateFlow<Map<String, String>> = _keySources

    /** Free-LLM-Katalog (awesome-freellm-apis) mit bearbeitbarer Kopie in `providers.json`. */
    val catalog = app.claudia.llm.FreeCatalog(File(config.dir, "providers.json"), http)
    private val discovery: () -> LlmDiscovery = discovery ?: { LlmDiscovery(http, catalog = { catalog.list() }) }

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
    // ---- Mehrere Instanzen: Verzeichnis, Handshake, Arbeitsteilung
    val instances = InstanceRegistry(instancesDir, alive = instanceAlive)
    val peers = PeerNetwork(instances, http, ::helloJson)
    /** Läuft gerade ein von einer Schwester-Instanz übernommener Teilauftrag? (dann nicht weiterdelegieren) */
    @Volatile private var runningDelegated = false
    private val delegatedTasks = java.util.concurrent.ConcurrentHashMap<String, DelegatedTask>()

    val tools = ToolRegistry(listOf(ReadFileTool(guard), ListDirTool(guard), SearchFilesTool(guard), WriteFileTool(guard), EditFileTool(guard), RunShellTool(runner)) +
        GitTool.all(runner) { _workspace.value } + mcp.agentTools() +
        listOf(McpWatchTool(jobs, mcp::readOnly, mcp::call), AnalyzeTool(runner, { scratchDir }, { _workspace.value })) + jobs.agentTools() +
        listOf(DelegateTaskTool(peers, { instances.selfId }, { runningDelegated }), DelegateResultTool(peers)))
    private val note: (String) -> Unit = { history.add(HistoryEvent.Kind.SYSTEM, it) }
    /** Bei 429 auf `:free`-Modellen automatisch auf andere kostenlose Modelle ausweichen. */
    val fallback = FallbackChat(llmOverride ?: ChatClient(http, { p -> llmKeys[p.name] }, note), { _models.value }, note, maxAlternatives = 5)
    private val llm: ChatBackend = fallback
    val agent = AgentLoop(llm, tools, { gate.confirm(it) }, history, ::systemPrompt)

    val server = McpServer({ config.mcpToken }, ::servedTools, mcpPort)

    // ------------------------------------------------------------------ Start & Erkennung

    private var peerJob: Job? = null
    private val peerNotes: Job = scope.launch {
        var known = emptyMap<String, Peer>()
        peers.peers.collect { list ->
            val now = list.associateBy { it.id }
            (now.keys - known.keys).forEach { id -> val p = now.getValue(id)
                history.add(HistoryEvent.Kind.SYSTEM, "Schwester-Instanz $id verbunden (Port ${p.port}" + (p.model?.let { ", $it" } ?: "") + ")") }
            (known.keys - now.keys).forEach { id -> history.add(HistoryEvent.Kind.SYSTEM, "Schwester-Instanz $id nicht mehr erreichbar") }
            known = now
        }
    }

    fun start() {
        startServer()
        scope.launch {
            discoverModels()                                   // sofort mit Cache bzw. eingebauten Anbietern
            // Live-Katalog im Hintergrund; neue/geänderte Anbieter → erneut erkennen
            if (withContext(Dispatchers.IO) { runCatching { catalog.refresh() }.getOrDefault(false) }) {
                history.add(HistoryEvent.Kind.SYSTEM, "Free-LLM-Katalog aktualisiert: ${catalog.list().count { it.usable }} nutzbare Anbieter" +
                    (catalog.updatedAt?.let { " (Stand $it)" } ?: ""))
                discoverModels()
            }
        }
        scope.launch { refreshWorkspace() }
        scope.launch { refreshMcp() }
        peerJob = scope.launch { while (isActive) { runCatching { peers.refresh() }; delay(peerIntervalMs) } }
    }

    /**
     * Eigenen MCP-Server auf dem ersten freien Port (47920..47929) starten und Port + Token im Instanz-Verzeichnis
     * eintragen, damit andere CLAUDiA-Instanzen diese finden.
     */
    fun startServer(): Boolean {
        runCatching { server.start() }.onFailure {
            history.add(HistoryEvent.Kind.ERROR, "MCP-Server nicht gestartet (Ports ${server.candidates.first()}..${server.candidates.last()} belegt?): ${it.message}")
            return false
        }
        runCatching { instances.register(server.actualPort, config.mcpToken) }
        if (server.port != 0 && server.actualPort != server.port)
            history.add(HistoryEvent.Kind.SYSTEM, "MCP-Server auf Port ${server.actualPort} (Port ${server.port} belegt – weitere CLAUDiA-Instanz läuft)")
        return true
    }

    fun shutdown() { job?.cancel(); peerJob?.cancel(); peerNotes.cancel(); runCatching { instances.unregister() }; server.stop() }

    /** Externe MCP-Server prüfen; neu nötige Tokens als ruhige Systemzeile im Gespräch melden. */
    suspend fun refreshMcp() {
        val before = mcp.servers.value.filter { it.status == McpRegistry.Status.NEEDS_TOKEN }.map { it.name }.toSet()
        mcp.refresh().filter { it.status == McpRegistry.Status.NEEDS_TOKEN && it.name !in before }.forEach {
            history.add(HistoryEvent.Kind.SYSTEM, "MCP-Server „${it.name}“ braucht ein Token (rechte Leiste: MCP-SERVER).")
        }
    }

    /** Handshake-Daten dieser Instanz (`claudia_hello`). */
    fun helloJson(): JSONObject = JSONObject().put("instance_id", instances.selfId).put("port", server.actualPort)
        .put("model", _model.value?.id ?: JSONObject.NULL).put("workspace", _workspace.value.path)
        .put("status", if (_busy.value || _model.value == null) STATUS_BUSY else STATUS_READY).put("version", AppVersion.NAME)

    suspend fun discoverModels() {
        _discovering.value = true
        try {
            val r = withContext(Dispatchers.IO) { discovery().discover(config["openrouter_api_key"]) { slug -> config["provider.$slug.key"] } }
            llmKeys = r.keys
            _keySources.value = r.keySources
            _models.value = r.models
            _llmNotes.value = r.notes
            val keep = _model.value?.takeIf { m -> r.models.any { it.key == m.key } }
            _model.value = keep ?: LlmDiscovery.pickDefault(r.models, config.lastModel)
            // Wichtige Lage auch im Gespräch melden – nur bei Änderung, nicht bei jeder Suche erneut
            if (r.models.isEmpty() && !noModelNoted) {
                noModelNoted = true
                history.add(HistoryEvent.Kind.SYSTEM, "Kein LLM gefunden – Ollama oder LM Studio starten oder einen OpenRouter-Key eintragen (rechte Leiste: MODELL-ERKENNUNG).")
            } else if (r.models.isNotEmpty() && noModelNoted) {
                noModelNoted = false
                history.add(HistoryEvent.Kind.SYSTEM, "Modell bereit: ${_model.value?.id} (${r.models.size} erkannt)")
            }
        } finally { _discovering.value = false }
    }
    @Volatile private var noModelNoted = false

    fun selectModel(m: LlmModel) { _model.value = m; config.lastModel = m.key; fallback.reset() }

    /** OpenRouter-Key eintragen (nur nötig, wenn keiner in Umgebung/Shell-Dateien steht) und neu erkennen. */
    fun setOpenRouterKey(key: String) {
        config["openrouter_api_key"] = key.trim().takeIf { it.isNotEmpty() }
        scope.launch { discoverModels() }
    }
    val hasOpenRouterKey: Boolean get() = llmKeys.containsKey(app.claudia.llm.Provider.OPENROUTER.name)

    /** Key für einen Katalog-Anbieter speichern (`config.properties`, 0600) bzw. löschen (leer) und neu erkennen. */
    fun setProviderKey(slug: String, key: String) {
        config["provider.$slug.key"] = key.trim().takeIf { it.isNotEmpty() }
        if (slug == "openrouter" && key.isBlank()) config["openrouter_api_key"] = null
        scope.launch { discoverModels() }
    }

    fun setProviderEnabled(slug: String, enabled: Boolean) { catalog.setEnabled(slug, enabled); scope.launch { discoverModels() } }

    /** Eigener OpenAI-kompatibler Endpunkt (URL + optional Key + Modell). */
    fun addCustomEndpoint(name: String, url: String, key: String, model: String) {
        val p = catalog.addCustom(name, url, model, anonymous = key.isBlank())
        if (key.isNotBlank()) config["provider.${p.slug}.key"] = key.trim()
        history.add(HistoryEvent.Kind.SYSTEM, "Eigener Endpunkt „${p.name}“ (${p.baseUrl}, Modell ${model.trim()}) hinzugefügt")
        scope.launch { discoverModels() }
    }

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

    /**
     * Prompt an den Agenten; false = nicht gestartet (kein Modell, beschäftigt, leer). [onResult] bekommt Antwort oder Fehler.
     * [delegated] = Teilauftrag einer Schwester-Instanz (wird nicht weiterdelegiert).
     */
    @Synchronized fun send(prompt: String, delegated: Boolean = false, onResult: ((answer: String?, error: String?) -> Unit)? = null): Boolean {
        val m = _model.value ?: run { history.add(HistoryEvent.Kind.ERROR, "Kein Modell verfügbar – Ollama/LM Studio starten oder OPENROUTER_API_KEY setzen."); return false }
        if (_busy.value || prompt.isBlank()) return false
        _busy.value = true
        runningDelegated = delegated
        job = scope.launch {
            try { val a = agent.run(prompt.trim(), m); onResult?.invoke(a, null) }
            catch (e: kotlinx.coroutines.CancellationException) { history.add(HistoryEvent.Kind.SYSTEM, "Abgebrochen."); onResult?.invoke(null, "abgebrochen") }
            catch (e: Exception) { history.add(HistoryEvent.Kind.ERROR, e.message ?: e.javaClass.simpleName); onResult?.invoke(null, e.message ?: e.javaClass.simpleName) }
            finally { runningDelegated = false; _busy.value = false; refreshWorkspace(); followUps.poll()?.let { scope.launch { send(it) } } }
        }
        return true
    }

    // ------------------------------------------------------------------ Teilaufträge von Schwester-Instanzen

    /** Teilauftrag annehmen (nur wenn frei); läuft sichtbar im eigenen Gespräch, schreibende Aktionen bestätigt der Mensch hier. */
    fun acceptDelegated(task: String, from: String, chain: List<String>): DelegatedTask {
        require(task.isNotBlank()) { "task fehlt" }
        require(task.length <= 20_000) { "task zu lang (höchstens 20 000 Zeichen)" }
        require(instances.selfId !in chain) { "Kreis: Teilauftrag stammt ursprünglich von dieser Instanz" }
        val id = "t" + java.util.UUID.randomUUID().toString().take(8)
        val t = DelegatedTask(id, from, task)
        delegatedTasks[id] = t
        val prompt = "[Teilauftrag von CLAUDiA-Instanz $from] Erledige diesen Teilauftrag selbstständig und antworte mit dem Ergebnis:\n$task"
        val started = send(prompt, delegated = true) { a, e ->
            delegatedTasks[id] = t.copy(state = if (e == null) DelegatedTask.State.DONE else DelegatedTask.State.FAILED, answer = a, error = e, doneMs = System.currentTimeMillis())
        }
        if (!started) {
            delegatedTasks.remove(id)
            error(if (_model.value == null) "$STATUS_BUSY: Instanz ${instances.selfId} hat kein Modell" else "$STATUS_BUSY: Instanz ${instances.selfId} arbeitet gerade")
        }
        history.add(HistoryEvent.Kind.SYSTEM, "Teilauftrag $id von Schwester-Instanz $from übernommen")
        return t
    }

    /** Stand eines Teilauftrags; wartet bis zu [waitMs], solange er läuft. */
    fun delegatedResult(id: String, waitMs: Long): DelegatedTask? {
        val end = System.currentTimeMillis() + waitMs
        while (true) {
            val t = delegatedTasks[id] ?: return null
            if (t.state != DelegatedTask.State.RUNNING || System.currentTimeMillis() >= end) return t
            Thread.sleep(100)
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
        val sisters = peers.peers.value.joinToString("; ") { p -> "${p.id} (Port ${p.port}, ${p.status}, Modell ${p.model ?: "–"}, Ordner ${p.workspace ?: "–"})" }.ifEmpty { "keine" }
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
            Diese CLAUDiA-Instanz: ${instances.selfId} (MCP-Port ${server.actualPort}).
            Schwester-Instanzen (gleichwertige CLAUDiAs auf diesem Rechner): $sisters
            ${if (peers.peers.value.any { it.ready }) "Größere, unabhängige Teilaufgaben kannst du mit delegate_task an eine freie (ready) Schwester-Instanz übergeben und das Ergebnis mit delegate_result abholen." else ""}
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
        ServedTool("claudia_hello", "Handshake zwischen CLAUDiA-Instanzen: liefert Instanz-ID, Port, aktives Modell, Arbeitsordner und Status (ready/busy). " +
            "Wer eigene Daten (instance_id, port, model, workspace, status) mitschickt, wird als Schwester-Instanz eingetragen.",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("instance_id", JSONObject().put("type", "string")).put("port", JSONObject().put("type", "integer"))
                .put("model", JSONObject().put("type", "string")).put("workspace", JSONObject().put("type", "string"))
                .put("status", JSONObject().put("type", "string").put("enum", JSONArray(listOf(STATUS_READY, STATUS_BUSY))))), readOnly = true) { a ->
            if (a.has("instance_id")) peers.noteHello(a)
            helloJson()
        },
        ServedTool("delegate_task", "Übergibt dieser CLAUDiA-Instanz einen Teilauftrag (nur wenn sie frei ist, sonst Fehler „busy“). Er läuft sichtbar in ihrem Gespräch; " +
            "schreibende Aktionen bestätigt dort der Mensch. Antwort: task_id und Status; mit wait_seconds (bis 50) wird auf das Ergebnis gewartet.",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("task", JSONObject().put("type", "string").put("description", "Der Teilauftrag, in sich verständlich"))
                .put("from_instance", JSONObject().put("type", "string").put("description", "Instanz-ID des Auftraggebers"))
                .put("from_chain", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "Bisherige Auftraggeber (gegen Kreise)"))
                .put("wait_seconds", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 50)))
                .put("required", JSONArray(listOf("task"))), readOnly = false) { a ->
            val from = a.optString("from_instance").takeIf { it.isNotBlank() } ?: "extern"
            val chain = a.optJSONArray("from_chain")?.let { c -> (0 until c.length()).map { c.optString(it) } } ?: emptyList()
            val t = acceptDelegated(a.optString("task"), from, chain)
            (delegatedResult(t.id, a.optLong("wait_seconds", 0).coerceIn(0, 50) * 1000) ?: t).toJson(instances.selfId)
        },
        ServedTool("delegate_result", "Stand bzw. Ergebnis eines mit delegate_task übergebenen Teilauftrags (status running/done/failed, answer). wait_seconds (bis 50) wartet, solange er läuft.",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("task_id", JSONObject().put("type", "string")).put("wait_seconds", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 50)))
                .put("required", JSONArray(listOf("task_id"))), readOnly = true) { a ->
            val t = delegatedResult(a.optString("task_id"), a.optLong("wait_seconds", 0).coerceIn(0, 50) * 1000) ?: error("Unbekannte task_id „${a.optString("task_id")}“")
            t.toJson(instances.selfId)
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
            .put("instance_id", instances.selfId)
            .put("sister_instances", JSONArray(peers.peers.value.map { p -> JSONObject().put("id", p.id).put("port", p.port).put("status", p.status).putOpt("model", p.model).putOpt("workspace", p.workspace) }))
            .put("jobs", JSONArray(jobs.jobs.value.takeLast(10).map { it.toJson() }))
            .put("task_grants", JSONArray(agent.grantedForTask().sorted()))
    }
}
