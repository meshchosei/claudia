package app.claudia

import app.claudia.i18n.tr
import app.claudia.agent.AgentLoop
import app.claudia.agent.MemoryStore
import app.claudia.agent.SessionArchive
import app.claudia.agent.History
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.JdkHttp
import app.claudia.core.Redact
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatClient
import app.claudia.llm.cleanEndpointText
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import app.claudia.core.SecureLock
import java.io.File

/** Ein externer Prüfhinweis, den ein MCP-Client (z. B. Claude Code, Codex, ein Klon) über `post_claudia_review` geschickt hat. */
data class Review(val timeMs: Long, val text: String, val severity: String, val file: String?, val line: Int?)

/**
 * App-Zustand von CLAUDiA: Modelle (automatisch erkannt), Arbeitsordner + Git, Agent mit Werkzeugen, externe MCP-Server
 * und der eigene MCP-Server für Claude Code. Die Oberfläche beobachtet nur StateFlows.
 */
class Claudia(
    val config: Config = Config(),
    internal val http: Http = JdkHttp(),
    llmOverride: ChatBackend? = null,
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    mcpPort: Int = McpServer.DEFAULT_PORT,
    /** Modell-Erkennung (Tests: ohne echtes Home/Umgebung, damit nie ein echter Key gelesen wird). */
    discovery: (() -> LlmDiscovery)? = null,
    /** Scratch-Ordner für Hilfsdateien und Auswertungen (Tests: Temp-Ordner). */
    val scratchDir: File = Scratch.defaultDir(),
    /** Hintergrundjob fertig → Agent wertet automatisch aus. */
    internal val autoFollowUp: Boolean = true,
    /** Verzeichnis der laufenden Instanzen (Port + Token je Instanz); Standard `~/.config/claudia/instances`. */
    instancesDir: File = File(config.dir, "instances"),
    /** PID-Prüfung für Instanz-Einträge (Tests: austauschbar). */
    instanceAlive: (Long) -> Boolean = InstanceRegistry.Companion::pidAlive,
    /** Abstand der automatischen Handshakes mit Schwester-Instanzen. */
    internal val peerIntervalMs: Long = 15_000,
    /** Sitzungsarchiv für search_history; Standard `~/.local/share/claudia/history` (bei Test-Konfigurationen daneben). */
    internal val archiveDir: File = if (config.dir.canonicalFile == File(System.getProperty("user.home"), ".config/claudia").canonicalFile) SessionArchive.defaultDir()
        else File(config.dir, "history"),
    /** Kennung dieser Instanz (z. B. `--name` im Headless-Modus); Standard: zufällig. */
    instanceId: String? = null,
    /** MCP-Server immer im LAN (z. B. `--headless`), unabhängig von der gespeicherten Einstellung. */
    private val forceLan: Boolean = false,
    /** „Prüfen“ im Konfig-Editor (Tests: mit eigener Umgebung/PATH). */
    configChecker: ConfigChecker? = null,
    /** Abgesicherter Headless-Klon (eincompilierter Schlüssel/Ablauf); normale Builds: [SecureLock.NONE]. */
    val lock: SecureLock = EmbeddedSecurity.lock,
    /** Abgesicherter Klon: `--bind-all` = auf allen Schnittstellen statt nur 127.0.0.1. */
    private val bindAll: Boolean = false,
    /** `--port` ausdrücklich angegeben: belegt → nächster freie der folgenden [McpServer.FALLBACK_SPAN] Ports. */
    fixedPort: Boolean = false,
    /** `--strict-port`: genau dieser Port, kein Ausweichen (belegt → Server startet nicht, Headless Exit-Code 1). */
    strictPort: Boolean = false,
    /** `--no-auth`: im LAN ohne Token (nur private Absender); auch `lan_no_auth=true` in config.properties. Nie bei abgesicherten Klonen. */
    private val noAuth: Boolean = false,
    /** Ports, die Mutter nach verschobenen lokalen Klonen absucht (Standard 47920..47949). */
    internal val cloneScanPorts: IntRange = CLONE_SCAN_PORTS,
    /** Oberfläche (true) oder Headless-Klon (false). Nur eine Oberfläche kann Mutter sein. */
    val gui: Boolean = true,
    /** Mutter-Sperre; Standard `~/.local/state/claudia/mother.lock` (Test-Konfigurationen: daneben). Null = nie Mutter. */
    motherLock: app.claudia.peer.MotherLock? = if (!gui || lock.active) null else app.claudia.peer.MotherLock(
        if (config.dir.canonicalFile == File(System.getProperty("user.home"), ".config/claudia").canonicalFile) app.claudia.peer.MotherLock.defaultFile()
        else File(config.dir, "mother.lock")),
    /** Name des gebauten Klon-Pakets (Standard-Rufname); null = kein gebauter Klon. */
    val cloneName: String? = app.claudia.core.CloneDisplayName.packageName(),
) {
    /** Abgesicherter Klon: Zeitlimit abgelaufen (eine Anfrage wurde mit 403 abgelehnt) – Headless beendet sich dann. */
    @Volatile var onExpired: () -> Unit = {}

    // ---- Chat-Tabs: jeder Tab hat eigenen Verlauf, Agenten, Modell und Arbeitsordner (siehe [ChatSession])
    internal val tabCounter = java.util.concurrent.atomic.AtomicInteger(0)
    internal val _sessions = MutableStateFlow(listOf(ChatSession(tabCounter.incrementAndGet().toString(), "Chat", Workspace.initial(last = config.workspace), null)))
    /** Offene Chat-Tabs in Anzeigereihenfolge. */
    val sessions: StateFlow<List<ChatSession>> = _sessions
    internal val _active = MutableStateFlow(_sessions.value.first())
    /** Angezeigter Tab. `history`, `agent`, `busy`, `model`, `workspace` … beziehen sich auf ihn. */
    val activeTab: StateFlow<ChatSession> = _active
    internal val _detached = MutableStateFlow<Set<String>>(emptySet())
    /** IDs der Tabs, die in einem eigenen Fenster stehen. Das Hauptfenster behält immer mindestens einen Tab. */
    val detached: StateFlow<Set<String>> = _detached
    internal val _mainTab = MutableStateFlow(_active.value)
    /** Im Hauptfenster angezeigter Tab. [activeTab] folgt dagegen dem fokussierten Fenster. */
    val mainTab: StateFlow<ChatSession> = _mainTab

    /** Verlauf des angezeigten Tabs. */
    val history: History get() = _active.value.history
    /** Verlaufseinträge des angezeigten Tabs (folgt dem Tab-Wechsel). */
    val events: StateFlow<List<HistoryEvent>> = ActiveFlow(_active) { it.history.events }
    /**
     * Tab, in dessen Auftrag gerade gearbeitet wird: im Lauf eines Tabs (auch im Hintergrund) dieser Tab, sonst der
     * angezeigte. Werkzeuge, Freigaben, System-Prompt und Hinweise landen so immer im richtigen Tab.
     */
    fun current(): ChatSession = CURRENT_SESSION.get()?.takeIf { s -> _sessions.value.any { it === s } || _background.value.any { it === s } } ?: _active.value

    /**
     * Tabs, deren Fenster geschlossen wurde, deren Auftrag aber im Hintergrund zu Ende läuft (v0.9.37, Schließen-Dialog
     * „LLM weiterlaufen lassen & Fenster zu“). Ist der Lauf fertig, landet der Tab im benannten Speicher bzw. im Sitzungsarchiv.
     */
    internal val _background = MutableStateFlow<List<ChatSession>>(emptyList())
    val backgroundTabs: StateFlow<List<ChatSession>> = _background

    // ---- Token-Tracking & benannte Tabs (v0.9.36)
    /** Dauerhafter Token-Zähler je LLM-Backend/Modell (`token_stats.json`; abgesicherte Klone nur im Speicher). */
    val tokenTracker = app.claudia.llm.TokenTracker(if (lock.active) null else File(config.dir, app.claudia.llm.TokenTracker.FILE))
    /** Geschlossene benannte Tabs (`named_tabs.json`; nur Oberfläche, nie abgesicherte Klone/Headless). */
    val namedTabs = NamedTabStore(if (gui && !lock.active) File(config.dir, NamedTabStore.FILE) else null)

    // ---- Modelle
    internal val _models = MutableStateFlow<List<LlmModel>>(emptyList())
    val models: StateFlow<List<LlmModel>> = _models
    /** Modell des angezeigten Tabs (jeder Tab hat sein eigenes). */
    val model: StateFlow<LlmModel?> = ActiveFlow(_active) { it.model }
    internal val _discovering = MutableStateFlow(false)
    val discovering: StateFlow<Boolean> = _discovering
    /** Grund, warum der Modell-Abruf eines Anbieters scheiterte (Schlüssel = Provider-Name): Statuspunkt und Tooltip im Anbieter-Dropdown. */
    internal val _providerErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val providerErrors: StateFlow<Map<String, String>> = _providerErrors
    internal val _llmNotes = MutableStateFlow<List<String>>(emptyList())
    val llmNotes: StateFlow<List<String>> = _llmNotes
    /** Keys je Anbieter (Provider-Name → Key) aus der letzten Erkennung – nur für Anfragen an genau diesen Anbieter. */
    @Volatile internal var llmKeys: Map<String, String> = emptyMap()
    internal val _keySources = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Slug → Herkunft des Keys (z. B. „Umgebung GROQ_API_KEY“); der Key selbst wird nie angezeigt. */
    val keySources: StateFlow<Map<String, String>> = _keySources

    /** Free-LLM-Katalog (awesome-freellm-apis) mit bearbeitbarer Kopie in `providers.json`. */
    val catalog = app.claudia.llm.FreeCatalog(File(config.dir, "providers.json"), http,
        // providers_url in config.properties: eigene Adresse, „off“ = nie nachladen, fehlt = update_url aus providers.json
        updateUrl = { when (val u = config["providers_url"]?.trim()) { null, "" -> app.claudia.llm.ProviderData.PACKAGED.updateUrl; "off" -> null; else -> u } })

    /** Hat dieser Anbieter einen Key (Konfiguration, Umgebung, Shell)? Schützt seine Basis-URL beim Nachladen von GitHub. */
    internal fun hasProviderKey(slug: String): Boolean = config["provider.$slug.key"] != null || llmKeys.containsKey(slug) ||
        (slug == "openrouter" && (config["openrouter_api_key"] != null || llmKeys.containsKey(app.claudia.llm.Provider.OPENROUTER.name)))
    /** Lokale CLI-Programme als Backends (`cli_backends.txt`, im UI bearbeitbar). */
    val cliBackends = app.claudia.llm.CliBackendStore(File(config.dir, "cli_backends.txt"))
    internal val discovery: () -> LlmDiscovery = discovery ?: { LlmDiscovery(http, catalog = { catalog.list() }, cliText = { cliBackends.text() },
        freeLlmApi = { config.freeLlmApi }, freeLlmApiKey = { config.freeLlmApiKey }, freeLlmApiUrl = { config.freeLlmApiUrl }, onlineFree = { config.onlineSources },
        openRouterPinned = { config.openRouterPinned }, cliDirs = { app.claudia.llm.CliPaths.machineDirs() },
        onLive = { slug, ids -> catalog.setLive(slug, ids) }) }

    init {
        // frühere OpenRouter-Pins (config.properties) in den Katalog übernehmen – dort gelten Pins jetzt für jeden Anbieter
        config.openRouterPinned.takeIf { it.isNotEmpty() }?.let { old ->
            catalog.providers.value.firstOrNull { it.slug == "openrouter" }?.let { or -> catalog.setPinned("openrouter", or.pinned + old); config.openRouterPinned = emptyList() }
        }
    }

    // ---- Arbeitsordner & Git
    /** Arbeitsordner des angezeigten Tabs. */
    val workspace: StateFlow<File> = ActiveFlow(_active) { it.workspace }
    /** Arbeitsordner des Tabs, für den gerade gearbeitet wird ([current]). */
    internal fun ws(): File = current().workspace.value
    internal val _git = MutableStateFlow<List<GitInfo>>(emptyList())
    val git: StateFlow<List<GitInfo>> = _git

    // ---- Freigaben, Reviews, Agent-Status
    /** Offene Freigabe-Rückfrage des angezeigten Tabs (andere Tabs zeigen „wartet auf Freigabe“ im Tab). */
    val pending: StateFlow<Pair<ConfirmRequest, CompletableDeferred<Boolean>>?> = ActiveFlow(_active) { it.pending }
    internal val _reviews = MutableStateFlow<List<Review>>(emptyList())
    val reviews: StateFlow<List<Review>> = _reviews
    /** Arbeitet der angezeigte Tab? */
    val busy: StateFlow<Boolean> = ActiveFlow(_active) { it.busy }
    /** Frist nach Abbrechen/Esc, bis ein nicht reagierender Lauf abgekoppelt wird. */
    var STOP_GRACE_MS = 1500L
    /** Zeitlimit je Modell-Anfrage in einem Teilauftrag (Klon) – die Mutter bekommt zügig eine klare Antwort. */
    var DELEGATED_REQUEST_TIMEOUT_MS = 120_000L

    /** Oberfläche fragt den Menschen; Tests ersetzen das. */
    var gate: ConfirmationGate = ConfirmationGate { req ->
        val s = current()
        val d = CompletableDeferred<Boolean>()
        s.pending.value = req to d
        try { d.await() } finally { s.pending.value = null }
    }

    val mcp = McpRegistry(http, config)
    private val runner = ProcessRunner { ws() }
    /** „Automatisch erlauben“ für den laufenden Auftrag – nie bei Aufträgen aus einem Nachrichtenkanal. */
    private fun autoAllowNow(): Boolean = config.autoAllowHome && current().channel == null
    private val guard = FileGuard({ ws() }, scratch = scratchDir, autoAllow = ::autoAllowNow)
    val jobs = JobManager(scope, { scratchDir }, ::jobDone)
    /** Gedächtnis: Kurz-Gedächtnis (global + Projekt) und durchsuchbares Sitzungsarchiv. */
    val memory = MemoryStore(File(config.dir, "memory.md")) { ws() }
    val archive = SessionArchive(archiveDir)
    // ---- Mehrere Instanzen: Verzeichnis, Handshake, Arbeitsteilung
    val instances = if (instanceId != null) InstanceRegistry(instancesDir, selfId = instanceId, alive = instanceAlive) else InstanceRegistry(instancesDir, alive = instanceAlive)
    val peers = PeerNetwork(instances, http, ::helloJson, extra = ::extraTargets)

    // ---- Mutter-Rolle: genau eine GUI ist Mutter (Admin); weitere GUIs starten als Schwester, Headless als Klon
    val motherLock: app.claudia.peer.MotherLock? = motherLock
    @Volatile internal var motherSince: Long = 0
    internal val _role = MutableStateFlow(when {
        motherLock != null && motherLock.tryAcquire(app.claudia.peer.MotherLock.Info(instances.selfId, ProcessHandle.current().pid(), 0, System.currentTimeMillis())) ->
            app.claudia.peer.Role.MOTHER.also { motherSince = System.currentTimeMillis() }
        gui && !lock.active -> app.claudia.peer.Role.SISTER
        else -> app.claudia.peer.Role.CLONE
    })
    /** Rolle dieser Instanz. */
    val role: StateFlow<app.claudia.peer.Role> = _role
    val isMother: Boolean get() = _role.value == app.claudia.peer.Role.MOTHER

    /** Admin-Aktionen (Klone bauen/löschen/administrieren, Rollen vergeben) nur als Mutter. */
    fun requireMother() { check(isMother) { tr(MOTHER_ONLY) + motherInfo()?.let { " – " + tr("Mutter: {0}", it) }.orEmpty() } }

    /** Wer ist gerade Mutter? (diese Instanz, eine andere hier auf dem Rechner oder im LAN) */
    fun motherInfo(): String? = motherInfoImpl()

    /** Mutter-Rolle abgeben (Beenden/Übergabe). */
    fun releaseMother() {
        if (!isMother) return
        motherLock?.release()
        _role.value = if (gui && !lock.active) app.claudia.peer.Role.SISTER else app.claudia.peer.Role.CLONE
        runCatching { lan.send() }
    }

    /** Mutter-Rolle übernehmen (Übergabe von der bisherigen Mutter); nur Oberflächen. */
    fun takeMother(): Boolean = takeMotherImpl()

    /** Laufende Schwester-Oberflächen (lokal oder im LAN-Team), an die die Mutter-Rolle übergeben werden kann. */
    fun handoverCandidates(): List<Peer> = peers.peers.value.filter { it.role == app.claudia.peer.ROLE_SISTER }

    /** Übergabe: Rolle abgeben, Schwester übernimmt sofort; klappt das nicht, bleibt diese Instanz Mutter. */
    suspend fun transferMother(peerId: String) = transferMotherImpl(peerId)

    /** LAN: Sieht diese Mutter eine ältere Team-Mutter, wird sie Schwester (es gibt nur eine Mutter). */
    fun checkLanMother(list: List<app.claudia.peer.LanInstance>) = checkLanMotherImpl(list)

    // ---- LAN & Internet: Team-Secret, UDP-Discovery, Remote-Klonen
    @Volatile private var teamCache: Pair<String, app.claudia.peer.Team>? = null
    /** Team aus dem gespeicherten Team-Secret (null = keins oder zu kurz). */
    fun team(): app.claudia.peer.Team? {
        val sec = config.teamSecret?.takeIf { it.length >= app.claudia.peer.Team.MIN_LEN } ?: return null
        teamCache?.takeIf { it.first == sec }?.let { return it.second }
        return app.claudia.peer.Team(sec).also { teamCache = sec to it }
    }
    val remotes = app.claudia.peer.RemoteStore(File(config.dir, "remotes.json"))
    val lan = app.claudia.peer.LanDiscovery(instances.selfId, ::lanAnnounce, ::team)

    /** Eigene Ankündigung – nur im LAN-Modus bei laufendem Server (sonst wäre die Instanz von außen gar nicht erreichbar). */
    private fun lanAnnounce(): app.claudia.peer.LanAnnounce? = if (lock.active || !server.running || !server.boundLan) null else
        app.claudia.peer.LanAnnounce(instances.selfId, app.claudia.peer.LanDiscovery.hostname(), server.actualPort, current().model.value?.id,
            if (current().busy.value || current().model.value == null) STATUS_BUSY else STATUS_READY, System.currentTimeMillis(), role = roleName(),
            since = if (isMother) motherSince else 0, noAuth = lanNoAuth)

    internal fun roleName(): String = when (_role.value) { app.claudia.peer.Role.MOTHER -> app.claudia.peer.ROLE_MOTHER
        app.claudia.peer.Role.SISTER -> app.claudia.peer.ROLE_SISTER; app.claudia.peer.Role.CLONE -> app.claudia.peer.ROLE_CLONE }

    /** Weitere Handshake-Ziele: Team-Mitglieder im LAN (Team-Token) und gespeicherte Remote-Klonen (eigener Token). */
    internal fun extraTargets(): List<app.claudia.peer.PeerTarget> = extraTargetsImpl()

    /** LAN-Modus umschalten: Server neu binden (0.0.0.0 bzw. 127.0.0.1) und Instanz-Eintrag aktualisieren. */
    fun setLanMode(on: Boolean) = setLanModeImpl(on)

    /** MCP-Adresse dieser Instanz im LAN (für Anzeige/Kopplung), null wenn nicht im LAN-Modus. */
    fun lanUrl(): String? = if (!server.boundLan) null else app.claudia.peer.LanDiscovery.lanAddress()?.let { "http://$it:${server.actualPort}/mcp" }

    fun setTeamSecret(secret: String?) {
        config.teamSecret = secret?.trim()
        teamCache = null
        scope.launch { runCatching { lan.send(); peers.refresh() } }
    }

    /** Remote-Klon dauerhaft hinzufügen (vorher am besten [testRemote]). */
    fun addRemote(r: app.claudia.peer.RemoteInstance) {
        requireMother()
        remotes.add(r)
        history.add(HistoryEvent.Kind.SYSTEM, tr("Remote-Klon {0} hinzugefügt", r.url))
        scope.launch { runCatching { peers.refresh() } }
    }

    /**
     * IP/Host und Port eines eingetragenen Remote-/Tunnel-Klons ändern (Token und Name bleiben), z. B. für lokale Tests
     * direkt auf 127.0.0.1:47930 statt über den SSH-Tunnel. Ungültige Eingaben → [IllegalArgumentException] mit Klartext.
     */
    fun editRemote(old: app.claudia.peer.RemoteInstance, host: String, port: Int): app.claudia.peer.RemoteInstance = editRemoteImpl(old, host, port)

    /** Klon vollständig löschen: Remote-Eintrag, gebauter Klon (secure_clones.json mit Schlüssel) und Eintrag in der Klon-Liste. */
    fun removeRemote(r: app.claudia.peer.RemoteInstance) = removeRemoteImpl(r)

    /** „LAN-Klone suchen“: eigenes /24-Subnetz auf 47920..47935 prüfen (ohne diese Instanz). [prefix] nur für Tests. */
    suspend fun scanLan(prefix: String? = null, hosts: IntRange = 1..254, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<app.claudia.peer.LanScan.Found> =
        withContext(Dispatchers.IO) {
            val p = prefix ?: app.claudia.peer.LanScan.ownPrefix() ?: return@withContext emptyList()
            val own = setOfNotNull(app.claudia.peer.LanDiscovery.lanAddress()?.let { "$it:${server.actualPort}" })
            app.claudia.peer.LanScan.scan(p, http, hosts = hosts, skip = own, onProgress = onProgress)
        }

    /** Einzelne LAN-Instanz ohne Token anfragen: open/no_auth (auch für ältere Builds ohne no_auth in der Ankündigung). */
    suspend fun probeLan(host: String, port: Int): app.claudia.peer.LanScan.Found? = withContext(Dispatchers.IO) { app.claudia.peer.LanScan.probe(http, host, port) }

    /** Handshake mit einer (noch nicht gespeicherten) Remote-Klon → Peer oder Fehler. */
    suspend fun testRemote(r: app.claudia.peer.RemoteInstance): Result<Peer> = withContext(Dispatchers.IO) {
        runCatching { peers.hello(app.claudia.peer.PeerTarget(r.url, r.token, app.claudia.peer.PeerKind.REMOTE, label = r.name)) }
    }
    /** Läuft gerade ein von einer Schwester-Instanz übernommener Teilauftrag? (dann nicht weiterdelegieren) */
    /** Läuft im aktuellen Tab ein übernommener Teilauftrag? */
    internal val runningDelegated: Boolean get() = current().runningDelegated
    internal val delegatedTasks = java.util.concurrent.ConcurrentHashMap<String, DelegatedTask>()

    /** Aktive MCP-Beobachtungen (`watches.json`) – überstehen Neustarts. */
    val watchStore = app.claudia.mcp.WatchStore(File(config.dir, "watches.json"))
    internal val watchTool = McpWatchTool(jobs, mcp::readOnly, mcp::call, store = watchStore)

    val tools = ToolRegistry(listOf(ReadFileTool(guard), ListDirTool(guard), SearchFilesTool(guard), WriteFileTool(guard), EditFileTool(guard), RunShellTool(runner, ::autoAllowNow, { ws() })) +
        GitTool.all(runner) { ws() } + mcp.agentTools() +
        listOf(watchTool, AnalyzeTool(runner, { scratchDir }, { ws() })) + jobs.agentTools() +
        // fetch_url: Weiterleitungen selbst verfolgen (jede Station wird gegen lokale/private Adressen geprüft)
        listOf(app.claudia.tools.FetchUrlTool(if (http is app.claudia.core.JdkHttp) app.claudia.core.JdkHttp(followRedirects = false) else http,
            autoAllow = { config.autoAllowHome })) +
        app.claudia.tools.ModelTools.all({ _models.value }, { current().model.value }, { rawLlm }) +
        listOf(DelegateTaskTool(peers, { instances.selfId }, { runningDelegated }, { current().channel != null }), DelegateResultTool(peers), app.claudia.peer.CloneAdminTool(peers) { isMother },
            app.claudia.peer.ScheduleTaskTool(peers) { isMother }) +
        memory.tools() + archive.SearchTool())
    private val note: (String) -> Unit = { current().history.add(HistoryEvent.Kind.SYSTEM, it) }
    /** Bei 429 auf `:free`-Modellen automatisch auf andere kostenlose Modelle ausweichen. */
    /** Direkter Modell-Zugang ohne Ausweichen (für `query_model`: der Status des gefragten Modells soll ehrlich zurückkommen). */
    // Jede Antwort wird gezählt (v0.9.36) – direkt am Backend, damit bei Ausweichmodellen das antwortende Modell verbucht wird
    internal val rawLlm: ChatBackend = app.claudia.llm.TokenCountingChat(llmOverride ?: app.claudia.llm.RoutingChat(ChatClient(http, { p -> llmKeys[p.name] }, note),
        app.claudia.llm.CliChat({ ws() }, allowTools = { app.claudia.llm.CliBackends.allowedToolsEnabled(config[app.claudia.llm.CliBackends.ALLOWED_TOOLS_KEY]) },
            liveProgress = { cliLiveProgress })), ::recordTokens)
    /** Ausweichen bei 429; auf Headless-Klonen auch über lokale Modelle (Gateway, Ollama) – siehe [FallbackChat]. */
    val fallback = FallbackChat(rawLlm, { _models.value.filter { it.key !in _down.value && it.key !in _excluded.value } }, note, maxAlternatives = 5,
        includeLocal = { !gui }, keyAvailable = { m -> llmKeys.isEmpty() || llmKeys[m.provider.name] != null })
    private val llm: ChatBackend = fallback
    /** Live-Aktivität der laufenden Antwort im angezeigten Tab (`▸ Lese …`, `▸ Führe aus …`); null = nichts läuft. */
    val activity: StateFlow<String?> = ActiveFlow(_active) { it.activity }
    /** Agent des angezeigten Tabs. */
    val agent: AgentLoop get() = _active.value.agent

    /** Pausen vor den Neuversuchen bei vorübergehenden Fehlern (Anzahl = Anzahl der Versuche; Tests verkürzen sie). */
    var retryDelaysMs = listOf(4_000L, 10_000L)

    /** Eigener Agent je Tab: gemeinsame Werkzeuge und Modelle, eigener Verlauf, eigene Freigaben und Aktivität. */
    /** Stufen → Modelle (global, in `config.properties`); ob ein Tab den Router nutzt, steht je Tab in [ChatSession.routerOn]. */
    internal val routerSlots = app.claudia.llm.LocalRouter.Slots(config)
    /** Lokal-Router des angezeigten Tabs („aktiv“) – jeder Tab merkt sich seinen eigenen Zustand. */
    val routerEnabled: StateFlow<Boolean> = ActiveFlow(_active) { it.routerOn }
    fun routerSlot(slot: app.claudia.llm.RouterSlot): String? = routerSlots.get(slot)
    private val _routerAssignments = MutableStateFlow(routerSlots.all())
    /** Belegte Router-Stufen (`[1]` Alltag, `[2]` Coding, `[3]` Eskalation) → Modell-Schlüssel; Grundlage der Lesezeichen in der Modell-Liste. */
    val routerAssignments: StateFlow<Map<app.claudia.llm.RouterSlot, String>> = _routerAssignments
    /** Stufe direkt aus der Modell-Liste setzen – oder aufheben, wenn sie schon diesem Modell gehört (exklusiv: ein Modell nur auf einer Stufe). */
    fun toggleRouterSlot(slot: app.claudia.llm.RouterSlot, modelKey: String) {
        routerSlots.toggle(slot, modelKey)
        _routerAssignments.value = routerSlots.all()
        _sessions.value.forEach { it.routedModel.value = null }         // Stufen gelten für alle Tabs
        if (_routerAssignments.value.isEmpty()) _sessions.value.forEach { setRouterOn(it, false) }
    }
    fun clearRouterSlots() { routerSlots.clear(); _routerAssignments.value = emptyMap(); _sessions.value.forEach { setRouterOn(it, false) } }
    /** Stufen-Modell, das der angezeigte Tab zuletzt über den Router genutzt hat. */
    val routedModel: StateFlow<LlmModel?> = ActiveFlow(_active) { it.routedModel }
    /** Router-Ziel ohne laufenden Schritt: das Modell auf Stufe 1, sonst auf der ersten belegten, erkannten Stufe 2/3. */
    fun routerTarget(slots: Map<app.claudia.llm.RouterSlot, String> = _routerAssignments.value, models: List<LlmModel> = _models.value): LlmModel? =
        app.claudia.llm.RouterSlot.entries.firstNotNullOfOrNull { s -> slots[s]?.let { resolveModel(it, models) } }
    /** Modell der Kopfzeile: bei aktivem Lokal-Router das genutzte Stufen-Modell bzw. das Router-Ziel, sonst das Modell des Tabs. */
    fun headerModel(): LlmModel? = if (routerEnabled.value) routedModel.value ?: routerTarget() ?: model.value else model.value
    /** Lokal-Router im angezeigten Tab scharf schalten und mit dem Alltags-Modell (sonst der ersten belegten Stufe) beginnen. */
    fun activateRouter() {
        val first = routerSlots.get(app.claudia.llm.RouterSlot.GENERAL) ?: routerSlots.all().values.firstOrNull() ?: return
        setRouterEnabled(true)
        resolveModel(first)?.let(::selectModel)
    }
    /** Filter „Nur wählbare“ der Modell-Auswahl im Klon-Modus (`clone_only_usable` in `config.properties`). */
    private val _cloneOnlyUsable = MutableStateFlow(config["clone_only_usable"] == "on")
    val cloneOnlyUsable: StateFlow<Boolean> = _cloneOnlyUsable
    fun toggleCloneOnlyUsable() {
        val on = !_cloneOnlyUsable.value
        _cloneOnlyUsable.value = on
        config["clone_only_usable"] = if (on) "on" else null
    }
    /** Favoriten-Sterne (`favorite_models` in `config.properties`, Komma-getrennte Modell-Schlüssel). */
    internal val _favorites = MutableStateFlow(config["favorite_models"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())
    val favorites: StateFlow<Set<String>> = _favorites
    fun toggleFavorite(modelKey: String) {
        val now = _favorites.value.let { if (modelKey in it) it - modelKey else it + modelKey }
        _favorites.value = now
        config["favorite_models"] = now.joinToString(",").ifEmpty { null }
    }
    /** Lokal-Router des angezeigten Tabs ein- oder ausschalten (ohne Stufen-Belegung bleibt er aus). */
    fun setRouterEnabled(enabled: Boolean) = setRouterOn(_active.value, enabled)
    internal fun attachAgent(s: ChatSession): ChatSession {
        s.agent = AgentLoop(llm, tools, { roleGate(s, it) }, s.history, ::systemPrompt, steps = { config.maxToolSteps },
            onActivity = { s.activity.value = it; s.lastProgressMs = System.currentTimeMillis() },
            requestTimeoutMs = { if (s.runningDelegated) DELEGATED_REQUEST_TIMEOUT_MS else null },
            // den Router-Zustand des Tabs prüfen, dem dieser Agent gehört – auch wenn gerade ein anderer Tab angezeigt wird
            routed = { slot -> if (s.routerOn.value) routerSlots.get(slot)?.let { resolveModel(it) } else null },
            routerDefault = { if (s.routerOn.value) routerTarget() else null },
            onStepModel = { m -> s.routedModel.value = m.takeIf { s.routerOn.value } },
            toolsAllowed = { toolsOn(s) },
            // Teilaufträge eines Klons melden Fehler sofort an die Mutter – sie entscheidet über Modell oder Klon
            retryDelaysMs = { if (s.runningDelegated) emptyList() else retryDelaysMs },
            onFileChanged = { path -> fileWritten(path, s); markChanged(s, setOf(path)) },
            watchFiles = { watchFiles(s) },
            // nur bei offenem Code-Fenster: sonst bleiben die Anfragen wie bisher
            streamTools = { s.id in _codeWindows.value }, streamCli = { gui }, onTool = { onToolEvent(s, it) })
        return s
    }

    // ---- Vom Modell geänderte Dateien je Tab (Markierung im Code-Fenster)

    /** Zuletzt bekannter Schreiber einer Datei: Tab-ID bzw. "" = Nutzer im Code-Fenster, mit Zeitpunkt. */
    internal val lastWriter = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    internal fun fileWritten(path: String, s: ChatSession?) { lastWriter[path] = (s?.id ?: "") to System.nanoTime() }
    /** Laufende Datei-Aufrufe je Tab, damit ein währenddessen geöffnetes Code-Fenster sie sofort zeigt; zugleich Sperre für die Reihenfolge. */
    private val liveCalls = java.util.concurrent.ConcurrentHashMap<String, LinkedHashMap<String, app.claudia.llm.ToolEvent.Writing>>()
    internal fun callsOf(id: String) = liveCalls.computeIfAbsent(id) { LinkedHashMap() }
    internal fun markChanged(s: ChatSession, paths: Set<String>) { if (paths.isNotEmpty()) s.changedFiles.update { it + paths } }

    /** Abstand (ms), in dem der Arbeitsordner während eines CLI-Laufs oder Shell-Befehls geprüft wird. */
    internal val watchMs = 250L

    /** Ansicht der Chat-Bühne (Aufteilung, Kacheln, Seitenleiste). Muss vor dem Laden der Tabs stehen. */
    val stage = WorkStage()
    // Code-Inspektoren: ebenfalls vor dem Laden der Tabs, das sie wieder öffnet
    internal val _codeWindows = MutableStateFlow<Map<String, app.claudia.code.CodeInspector>>(emptyMap())
    /** Offene Code-Fenster: Tab-ID → Inspektor. Höchstens eines je Tab; Werkzeuge und MCP haben darauf keinen Zugriff. */
    val codeWindows: StateFlow<Map<String, app.claudia.code.CodeInspector>> = _codeWindows
    internal val _codePopped = MutableStateFlow<Set<String>>(emptySet())
    /** Tabs, deren Code-Inspektor ein eigenes Fenster behalten soll, bis er zurückgeholt wird. */
    val codePopped: StateFlow<Set<String>> = _codePopped
    init { _sessions.value.forEach(::attachAgent); restoreTabs(); stage.onChange = ::saveTabs }
    /** Ein laufender Teilauftrag ohne Fortschritt so lange gilt als hängend und wird von einem neuen Teilauftrag abgelöst. */
    var SUPERSEDE_AFTER_MS = 60_000L

    /**
     * Abgesicherter Klon: ausschließlich der eincompilierte Schlüssel (es wird kein eigenes Token erzeugt), kein Team-Token,
     * nur 127.0.0.1 (für `ssh -L`), außer mit `--bind-all`.
     */
    val server = McpServer({ lock.secret ?: config.mcpToken }, ::servedTools, mcpPort,
        candidates = McpServer.candidates(mcpPort, explicit = fixedPort, strict = strictPort),
        lan = { if (lock.active) bindAll else forceLan || config.lanMode },
        extraTokens = { if (lock.active) emptyList() else listOfNotNull(team()?.token) },
        lock = lock, onExpired = { onExpired() }, noAuth = { lanNoAuth })

    /** LAN-Betrieb ohne Token aktiv? (`--no-auth` oder `lan_no_auth=true`; nie bei abgesicherten Klonen) */
    val lanNoAuth: Boolean get() = !lock.active && (noAuth || config["lan_no_auth"] == "true")

    // ------------------------------------------------------------------ Start & Erkennung

    internal var peerJob: Job? = null
    internal val peerNotes: Job = scope.launch {
        var known = emptyMap<String, Peer>()
        peers.peers.collect { list ->
            val now = list.associateBy { it.id }
            (now.keys - known.keys).forEach { id -> history.add(HistoryEvent.Kind.SYSTEM, now.getValue(id).connectedText()) }
            (known.keys - now.keys).forEach { id -> history.add(HistoryEvent.Kind.SYSTEM, tr("Klon {0} nicht mehr erreichbar", known.getValue(id).displayName())) }
            known = now
        }
    }

    fun start() = startImpl()

    /**
     * Eigenen MCP-Server auf dem ersten freien Port (47920..47929) starten und Port + Token im Instanz-Verzeichnis
     * eintragen, damit andere CLAUDiA-Instanzen diese finden.
     */
    fun startServer(): Boolean = startServerImpl()

    /** Soll der eigene MCP-Server laufen? Abgesicherte Klone sind nur über ihn erreichbar, dort immer. */
    val mcpServerWanted: Boolean get() = lock.active || config.mcpServerEnabled

    internal val _mcpServerOn = MutableStateFlow(mcpServerWanted)
    /** Schalterstellung „Eigener MCP-Server“ für die Oberfläche. */
    val mcpServerOn: StateFlow<Boolean> = _mcpServerOn

    /** Eigenen MCP-Server ein- oder ausschalten (dauerhaft); wirkt sofort, Aus gibt den Port frei. */
    fun setMcpServerEnabled(on: Boolean) {
        if (lock.active || on == config.mcpServerEnabled) return
        config.mcpServerEnabled = on
        applyMcpServerSetting()
        history.add(HistoryEvent.Kind.SYSTEM, if (on) tr("Eigener MCP-Server eingeschaltet") else tr("Eigener MCP-Server ausgeschaltet"))
    }

    /** Externen MCP-Server pausieren bzw. wieder einschalten. */
    fun setExternalMcpEnabled(name: String, on: Boolean) {
        mcp.setEnabled(name, on)
        if (on) scope.launch { mcp.check(name) }
    }

    internal var lanJob: Job? = null

    // ------------------------------------------------------------------ Nachrichtenkanäle (Matrix …)

    /** Aktive Nachrichtenkanäle; auch abgesicherte Klone antworten darüber mit KI und hören auf `/wipe`. */
    val channels = app.claudia.channel.ChannelManager(scope, ::answerChannel, object : app.claudia.channel.ChannelEvents {
        override fun intercept(message: app.claudia.channel.IncomingMessage, permitted: Boolean) = wipeCommand(message, permitted)
        override fun arrived(message: app.claudia.channel.IncomingMessage) = noteUnread(message)
        // ohne Auto-Antwort steht die Nachricht als Chat-Blase im Kanal-Tab; ist kein Tab frei, als Hinweis im angezeigten
        override fun received(message: app.claudia.channel.IncomingMessage) {
            val s = channelTab(message.channel)
            if (s != null) showIncoming(s, message)
            else channelNote(tr("{0}-Nachricht von {1}: {2}", message.channel.label, message.sender, message.text.take(500)))
        }
        override fun rejected(message: app.claudia.channel.IncomingMessage) =
            channelNote(tr("{0}: Nachricht von {1} ignoriert (Absender nicht freigegeben)", message.channel.label, message.sender))
        override fun dropped(message: app.claudia.channel.IncomingMessage) {
            channelTab(message.channel)?.let { showIncoming(it, message) }
            channelNote(tr("{0}: Warteschlange voll – Nachricht von {1} nicht beantwortet", message.channel.label, message.sender))
        }
        override fun replyFailed(channel: app.claudia.channel.MessageChannel, error: Throwable) =
            channelError(channel.type, tr("{0}: Antwort nicht gesendet – {1}", channel.displayName, error.message ?: error.javaClass.simpleName))
        override fun forwardFailed(from: app.claudia.channel.ChannelType, to: app.claudia.channel.ChannelType, error: Throwable) =
            channelError(from, tr("Weiterleitung an {0} fehlgeschlagen – {1}", to.label, error.message ?: error.javaClass.simpleName))
    }, lockDir = config.dir, sender = { displayName })

    /** Rufname dieser Instanz (`clone.displayName`, sonst Klon-Name bzw. CLAUDiA). */
    val displayName: String get() = app.claudia.core.CloneDisplayName.of(config, cloneName)

    internal fun channelNote(text: String) { history.add(HistoryEvent.Kind.SYSTEM, text) }

    /** Chat-Blase einer Kanal-Nachricht: Herkunft und Absender in der ersten Zeile. */
    internal fun channelBubble(m: app.claudia.channel.IncomingMessage) = "[${m.channel.label} · ${m.sender}]\n${m.text}"

    /** Nachricht ohne KI-Lauf als Chat-Blase zeigen; sie gehört auch zum Gespräch (Kontext, Bearbeiten). */
    @Synchronized internal fun showIncoming(s: ChatSession, m: app.claudia.channel.IncomingMessage) = showIncomingImpl(s, m)

    internal fun flushInbound(s: ChatSession) { while (true) s.agent.conversation += s.inbound.poll() ?: break }

    internal fun channelOf(s: ChatSession): app.claudia.channel.ChannelType? =
        app.claudia.channel.ChannelType.entries.firstOrNull { it.name == s.channel }

    /** Kanal, in den Eingaben dieses Tabs gehen; null auch bei nur mitlesenden Kanälen – dort antwortet CLAUDiA wie in jedem Tab. */
    internal fun outletOf(s: ChatSession): app.claudia.channel.ChannelType? = channelOf(s)?.takeIf { !it.receiveOnly }

    /** Hält die Reihenfolge schnell nacheinander gesendeter Nachrichten ein. */
    internal val channelOutbox = kotlinx.coroutines.sync.Mutex()

    /**
     * Eingabe im Kanal-Tab: geht ohne KI-Lauf direkt in den Raum, auch während dort eine Antwort entsteht.
     * true = Eingabe verarbeitet (Feld leeren).
     */
    @Synchronized internal fun sendToChannel(s: ChatSession, type: app.claudia.channel.ChannelType, input: String): Boolean =
        sendToChannelImpl(s, type, input)

    /** Versandstand eintragen; Gesendetes gehört auch zum Gespräch, damit die KI-Antwort den Zusammenhang kennt. */
    @Synchronized internal fun channelSent(s: ChatSession, type: app.claudia.channel.ChannelType, seq: Long, text: String, result: Result<Unit>) =
        channelSentImpl(s, type, seq, text, result)

    internal val _channelUnread = MutableStateFlow<Map<app.claudia.channel.ChannelType, app.claudia.channel.ChannelUnread>>(emptyMap())
    /** Ungelesenes je Kanal (Karte KANÄLE und Symbol-Leiste). */
    val channelUnread: StateFlow<Map<app.claudia.channel.ChannelType, app.claudia.channel.ChannelUnread>> = _channelUnread

    /** Ist der Tab gerade zu sehen (angezeigter Tab bzw. eine der Kacheln)? */
    fun onScreen(s: ChatSession): Boolean = s.id in _detached.value || if (stage.layout.value == PaneLayout.ONE) s === _mainTab.value else s.id in shownPanes()

    internal fun shownPanes(): List<String?> = WorkStage.resolve(stage.layout.value, stage.assigned.value, mainTabs().map { it.id },
        _mainTab.value.id, stage.focus, stage.vacated.value)

    fun markChannelRead(type: app.claudia.channel.ChannelType) { _channelUnread.value = _channelUnread.value - type }

    /** Kanal-Tab zeigen – in einer freien Kachel, sonst in der des angezeigten Tabs – und als gelesen merken. */
    fun openChannelChat(type: app.claudia.channel.ChannelType) = openChannelChatImpl(type)

    fun matrixConfig(): app.claudia.channel.MatrixConfig = app.claudia.channel.MatrixConfig.load(config)

    private val _channelFocus = MutableStateFlow<app.claudia.channel.ChannelType?>(app.claudia.channel.ChannelType.MATRIX)
    /** Aufgeklappte Karte unter Einstellungen → Nachrichtenkanäle (null = alle zu). */
    val channelFocus: StateFlow<app.claudia.channel.ChannelType?> = _channelFocus
    fun focusChannel(type: app.claudia.channel.ChannelType?) { _channelFocus.value = type }

    /** Gespeicherte Einstellungen eines Kanals. */
    fun channelConfig(type: app.claudia.channel.ChannelType): app.claudia.channel.ChannelConfig =
        app.claudia.channel.ChannelConfig.load(type, config)

    /**
     * Matrix-Einstellungen speichern und den Kanal damit neu starten bzw. beenden. Ändern sich nur Modell, Arbeitsprofil
     * oder Sparmodus, bleibt die Verbindung bestehen (eine laufende Antwort geht nicht verloren).
     */
    fun saveMatrixConfig(c: app.claudia.channel.MatrixConfig): Job = saveMatrixConfigImpl(c)

    /** Einzelne Werte eines Kanals speichern (Schlüssel ohne `channel.<typ>.`; leer = entfernen) und anwenden. */
    fun saveChannelValues(type: app.claudia.channel.ChannelType, values: Map<String, String>): Job = saveChannelValuesImpl(type, values)

    /** Eigenes Modell des Kanal-Tabs laut Kanal-Einstellungen, sonst null (Standard-Modell). */
    internal fun channelModelKey(s: ChatSession): String? = channelOf(s)?.let {
        config[app.claudia.channel.ChannelKeys.key(it, app.claudia.channel.ChannelKeys.MODEL)]?.trim()?.takeIf { k -> k.isNotEmpty() }
    }

    /**
     * Modell des Kanal-Tabs setzen: das eigene des Kanals, sonst (auch wenn es gerade fehlt) das Standard-Modell.
     * Tab-Preferences gehen vor; ein laufender Auftrag behält sein Modell.
     */
    @Synchronized internal fun applyChannelModel(s: ChatSession) = applyChannelModelImpl(s)

    internal val channelApply = kotlinx.coroutines.sync.Mutex()

    /** Eigener Tab je Kanal (ohne ihn anzuzeigen); null = alle Tabs belegt. Nie der Tab, an dem gerade gearbeitet wird. */
    @Synchronized fun channelTab(type: app.claudia.channel.ChannelType): ChatSession? = channelTabImpl(type)

    /** Höchstdauer eines Auftrags aus einem Kanal (Tests: kürzer). */
    var CHANNEL_RUN_TIMEOUT_MS = 10 * 60_000L

    /** Nachricht als Auftrag im Kanal-Tab ausführen und die Antwort (ohne Geheimnisse) zurückgeben. */
    internal suspend fun answerChannel(message: app.claudia.channel.IncomingMessage, interim: suspend (String) -> Unit): String =
        answerChannelImpl(message, interim)

    // ------------------------------------------------------------------ Zeitplaner (Automationen) – auch headless

    /** Geplante Aufgaben (`schedules.json`). */
    val schedules = ScheduleStore(File(config.dir, "schedules.json"))
    /** Prompt-Vorlagen (`prompt_templates.json`, v0.9.34). */
    val templates = PromptTemplateStore(File(config.dir, "prompt_templates.json"))
    internal val _agentRole = MutableStateFlow(AgentRole.parse(config[AgentRole.KEY]))
    /** Aktives Arbeitsprofil (v0.9.34): filtert bestätigungspflichtige Werkzeuge vor der Freigabe-Frage. */
    val agentRole: StateFlow<AgentRole> = _agentRole
    fun setAgentRole(r: AgentRole) {
        _agentRole.value = r
        config[AgentRole.KEY] = r.name.takeIf { r != AgentRole.DEFAULT }
        history.add(HistoryEvent.Kind.SYSTEM, tr("Arbeitsprofil: {0}", tr(r.label)))
    }
    /** Bestätigungsanfrage durch das aktive Profil filtern; abgelehnt → Hinweis im Verlauf des Tabs, kein Dialog. */
    internal suspend fun roleGate(s: ChatSession, req: app.claudia.tools.ConfirmRequest): Boolean {
        val r = roleOf(s)
        if (r.permits(req.tool)) return gate.confirm(req)
        s.history.add(HistoryEvent.Kind.SYSTEM, tr("Profil „{0}“: {1} abgelehnt", tr(r.label), req.tool))
        return false
    }

    // ---- Werkzeuge an/aus und Tab-Preferences (v0.9.38)

    internal val _toolsEnabled = MutableStateFlow(config[TOOLS_KEY] != "false")
    /** Globaler Schalter „Werkzeuge: An / Aus“. */
    val toolsEnabled: StateFlow<Boolean> = _toolsEnabled
    fun setToolsEnabled(on: Boolean) { _toolsEnabled.value = on; config[TOOLS_KEY] = if (on) null else "false" }

    /** Arbeitsprofil, das für diesen Tab gilt. */
    fun roleOf(s: ChatSession): AgentRole = s.prefs.value.role ?: channelRole(s) ?: _agentRole.value

    private fun channelRole(s: ChatSession): AgentRole? = channelOf(s)?.let {
        app.claudia.channel.MatrixConfig.parseProfile(config[app.claudia.channel.ChannelKeys.key(it, app.claudia.channel.ChannelKeys.PROFILE)])
    }

    /** Antwortet dieser Kanal-Tab im Token-Sparmodus (ohne Werkzeuge)? */
    private fun channelSaves(s: ChatSession): Boolean = channelOf(s)?.let { app.claudia.channel.ChannelKeys.tokenSaver(config, it) } == true

    /** Sparmodus, der für diesen Tab ohne eigene Festlegung gilt (global bzw. Kanal). */
    fun inheritedSaver(s: ChatSession): Boolean = !_toolsEnabled.value || channelSaves(s)

    /** Bekommt dieser Tab Werkzeuge? Tab-Preference vor Kanal-Sparmodus vor global; immer nein beim „Vorsichtigen Prüfer“. */
    fun toolsOn(s: ChatSession): Boolean = (s.prefs.value.tools ?: !inheritedSaver(s)) &&
        roleOf(s) != AgentRole.CAREFUL_REVIEWER &&
        // CLI-Programme fragen nicht über CLAUDiA nach: in Kanal-Tabs daher ohne Werkzeuge
        !(s.channel != null && s.model.value?.cli == true)

    /** Modell-Schlüssel, der für diesen Tab ohne eigene Festlegung gilt (vgl. [applyTabPrefs]). */
    fun globalModelKey(s: ChatSession): String? {
        val current = s.model.value?.key ?: s.preferredModelKey
        if (s.prefs.value.model == null) return current
        return config.lastModel?.takeIf { k -> _models.value.any { it.key == k } } ?: current
    }

    private val _prefsFor = MutableStateFlow<String?>(null)
    /** Tab-ID, deren Preferences-Fenster offen ist (null = keins). */
    val prefsFor: StateFlow<String?> = _prefsFor
    fun openTabPrefs(id: String) { if (tabById(id) != null) _prefsFor.value = id }
    fun closeTabPrefs() { if (_prefsFor.value != null) { _prefsFor.value = null; requestInputFocus() } }

    /** Neuer Tab aus der Oberfläche („+“, Kürzel, Kachel): gleich mit offenen Tab-Einstellungen. */
    fun newTabWithPrefs() {
        if (_sessions.value.size >= MAX_TABS) return
        openTabPrefs(newTab().id)
    }

    /**
     * Einstellungen eines Tabs setzen. Entfällt eine Überschreibung für Modell oder Arbeitsordner, kehrt der Tab
     * zum globalen Wert zurück. Liefert null bei Erfolg, sonst den Grund.
     */
    fun setTabPrefs(id: String, prefs: TabPrefs): String? {
        val s = tabById(id) ?: return tr("Tab „{0}“ nicht gefunden.", id)
        return applyTabPrefs(s, prefs)
    }

    /** Arbeitsordner, der für diesen Tab ohne eigene Festlegung gilt (vgl. [applyTabPrefs]). */
    fun inheritedWorkspace(s: ChatSession): File =
        if (s.prefs.value.workspace != null) Workspace.initial(last = config.workspace).canonicalFile else s.workspace.value

    private val _insertText = MutableStateFlow<Pair<Int, String>>(0 to "")
    /** Text, den das Eingabefeld übernehmen soll (Zähler, Text) – z. B. aus einer Prompt-Vorlage. */
    val insertText: StateFlow<Pair<Int, String>> = _insertText
    fun insertIntoInput(text: String) { _insertText.value = (_insertText.value.first + 1) to text; _settings.value = null; requestInputFocus() }
    /** Wartenden Einfüge-Text genau einmal abholen (ein neu aufgebautes Eingabefeld übernimmt ihn nicht erneut). */
    fun consumeInsert(): String? = _insertText.value.second.takeIf { it.isNotEmpty() }?.also { _insertText.value = _insertText.value.first to "" }

    /**
     * Gesprächskontext des angezeigten Tabs verdichten: alles vor den letzten [keepTurns] Nutzer-Nachrichten wird
     * vollständig ins Sitzungsarchiv gelegt und durch eine kurze Zusammenfassung ersetzt. Die Anzeige bleibt unverändert.
     * Liefert die Zahl der ersetzten Nachrichten (0 = nichts zu tun oder Tab beschäftigt).
     */
    @Synchronized fun compactChat(keepTurns: Int = 2): Int = compactChatImpl(keepTurns)
    /** Uhr (Tests stellen sie). */
    @Volatile var clock: () -> java.time.LocalDateTime = { java.time.LocalDateTime.now() }
    /** Prüftakt des Zeitplaners. */
    @Volatile var schedulerTickMs = 20_000L
    internal var schedulerJob: Job? = null
    /** Gerade laufende Zeitplan-IDs (kein Doppelstart). */
    internal val runningSchedules = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Alle fälligen Aufgaben starten; → IDs der gestarteten. */
    fun schedulerTick(now: java.time.LocalDateTime = clock()): List<String> =
        schedules.list.value.filter { ScheduleRules.due(it, now) && it.id !in runningSchedules }.filter { runSchedule(it, manual = false, now = now) }.map { it.id }

    /** Eingetroffene Klon-Ergebnisse, deren Folge-Aufgabe noch aussteht. */
    val resultQueue = ResultQueue(File(config.dir, "schedule-results.json"))

    /** Wartende Folge-Aufgaben starten, soweit die Instanz frei ist → IDs der gestarteten. */
    @Synchronized fun drainResultTriggers(): List<String> = drainResultTriggersImpl()

    /**
     * Eine Aufgabe ausführen: lokal als normaler Auftrag (sichtbar im Verlauf, eingeleitet mit `[Zeitplan · Name]`), auf einem
     * Klon per delegate_task (Ergebnis als Antwort `[Zeitplan · Name]` im Verlauf). Planmäßige Läufe merken sich das Datum,
     * „▶ Jetzt ausführen“ nicht. false = gerade nicht möglich (Instanz beschäftigt) – der nächste Takt versucht es erneut.
     */
    fun runSchedule(s: Schedule, manual: Boolean = true, now: java.time.LocalDateTime = clock(), trigger: PendingResult? = null): Boolean =
        runScheduleImpl(s, manual, now, trigger)

    // ------------------------------------------------------------------ Wiederkehrende Klon-Aufträge & Outbox (v0.9.15)

    /** Arbeitsverzeichnis für wiederkehrende Aufträge: `schedules.json` + `outbox/` (Headless-Dienst: unter seinem Zustandsordner). */
    val cloneWorkDir: File get() = File(config.dir, "clone")
    /** Wiederkehrende Aufträge dieses Klons (`clone/schedules.json`). */
    val cloneTasks = app.claudia.peer.CloneTaskStore(File(cloneWorkDir, "schedules.json"))
    /** Fertige Ergebnisse, die auf die Abholung durch die Mutter warten (`clone/outbox/`). */
    val outbox = app.claudia.peer.CloneOutbox(File(cloneWorkDir, "outbox"))
    /** Uhr in ms (Tests stellen sie). */
    @Volatile var nowMs: () -> Long = System::currentTimeMillis
    /** Abholtakt der Mutter für die Outboxen verbundener Klone. */
    @Volatile var outboxPollMs = 30_000L
    /** Desktop-Hinweis (Titel, Text); Standard: `notify-send` (Linux), still ohne Fehler, wenn es fehlt. Tests ersetzen ihn. */
    @Volatile var desktopNotify: (String, String) -> Unit = { t, b -> if (gui) runCatching { desktopNotifySend(t, b) } }
    internal var cloneTaskJob: Job? = null
    internal var outboxJob: Job? = null
    internal val runningCloneTasks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Schon zugestellte Outbox-IDs – scheitert die Quittung an den Klon, wird nichts doppelt angezeigt. */
    internal val deliveredOutbox: MutableSet<String> = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(
        object : LinkedHashMap<String, Boolean>() { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 2000 }))

    /**
     * Fällige wiederkehrende Aufträge starten → IDs der gestarteten. Ist der Klon gerade beschäftigt oder (noch) ohne Modell,
     * versucht es der nächste Takt erneut. Läuft im Ausführungsmodus (keine Gegenfragen) mit dem Modell des Klons.
     */
    fun cloneTaskTick(now: Long = nowMs()): List<String> =
        cloneTasks.due(now).filter { it.id !in runningCloneTasks }.filter { runCloneTask(it, now) }.map { it.id }

    /**
     * Mutter: Outboxen aller verbundenen Klone abholen, jedes neue Ergebnis im Tab `KLON · <id>` zeigen (ungelesen-Punkt +
     * Desktop-Hinweis) und beim Klon als zugestellt quittieren → Anzahl neu zugestellter Ergebnisse. Nicht erreichbare
     * oder ältere Klone (ohne Outbox) werden still übersprungen.
     */
    suspend fun pollOutboxes(): Int = pollOutboxesImpl()

    /** Tab `KLON · <id>` – wird bei Bedarf angelegt, ohne ihn anzuzeigen; sind alle Tabs belegt, der angezeigte Tab. */
    fun cloneTab(cloneId: String): ChatSession = cloneTabImpl(cloneId)

    // ------------------------------------------------------------------ Selbstbereinigung (nur Klon/Headless)

    internal val selfWipeRules = app.claudia.core.SelfWipeService(config, { nowMs() })
    @Volatile internal var wiping = false
    internal val wipeDone = java.util.concurrent.CountDownLatch(1)
    /** Beendet den Prozess nach der Bereinigung; `halt`, weil Shutdown-Hooks sonst wieder speichern würden. */
    var wipeExit: (Int) -> Unit = { Runtime.getRuntime().halt(it) }
    var wipePrograms: () -> List<File> = { app.claudia.core.SelfWipeService.programFiles() }
    /** Laufende Unterprozesse (Befehle, CLI-Backends) beenden, damit sie nichts mehr schreiben. */
    var wipeKill: () -> Unit = { ProcessHandle.current().descendants().forEach { it.destroyForcibly() } }
    /** Takt, in dem die Ablaufzeit im laufenden Betrieb geprüft wird. */
    var wipeCheckMs = 30_000L

    /** PIN des Fernbefehls; die Oberfläche kennt keinen – sie wird nie bereinigt. */
    internal fun wipePin(): String? = if (gui) null else selfWipeRules.pin()

    internal fun wipeLog(text: String) {
        history.add(HistoryEvent.Kind.SYSTEM, text)
        if (!lock.quiet) System.err.println(text)
    }

    /** Sauber abmelden: Mutter-Sperre lösen, LAN-Abmeldung senden, Instanz-Eintrag entfernen – keine Geister beim nächsten Start. */
    fun shutdown() = shutdownImpl()

    /** Externe MCP-Server prüfen; neu nötige Tokens als ruhige Systemzeile im Gespräch melden. */
    suspend fun refreshMcp() {
        val before = mcp.servers.value.filter { it.status == McpRegistry.Status.NEEDS_TOKEN }.map { it.name }.toSet()
        mcp.refresh().filter { it.status == McpRegistry.Status.NEEDS_TOKEN && it.name !in before }.forEach {
            history.add(HistoryEvent.Kind.SYSTEM, tr("MCP-Server „{0}“ braucht ein Token (Einstellungen → MCP & Vernetzung).", it.name))
        }
    }

    /** LAN-Instanz schon gekoppelt bzw. verbunden (Klon-Liste, eingetragenes Ziel oder gleiche Adresse)? */
    fun lanPaired(l: app.claudia.peer.LanInstance): Boolean =
        peers.peers.value.any { it.id == l.id || it.url == l.url || (it.host == l.address && it.port == l.announce.port) } ||
            peers.targets().any { it.expectedId == l.id || it.url == l.url }

    /** Handshake-Daten dieser Instanz (`claudia_hello`). */
    fun helloJson(): JSONObject = JSONObject().put("instance_id", instances.selfId).put("port", server.actualPort)
        .put("model", current().model.value?.id ?: JSONObject.NULL).put("workspace", ws().path)
        .put("status", if (current().busy.value || current().model.value == null) STATUS_BUSY else STATUS_READY).put("version", AppVersion.NAME)
        .put("role", roleName()).put("gui", gui).put("hostname", app.claudia.peer.LanDiscovery.hostname())
        .put("models", JSONArray(modelIdsForPeers()))

    /** Modell-IDs dieses Katalogs für Mutter (Hello/Status): A–Z, ohne ausgeschlossene, höchstens 200. */
    fun modelIdsForPeers(): List<String> = _models.value.filter { it.key !in _excluded.value }
        // kostenpflichtige OpenRouter-Modelle (voller Katalog, oft 300+) erst nach allen übrigen – sie verdrängen sonst lokale/kostenlose
        .sortedWith(compareBy<LlmModel> { it.tier == app.claudia.llm.Tier.PAID && !it.preferred }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.id })
        .map { it.id }.distinct().take(200)

    /** Modell aus dem eigenen Katalog nach Schlüssel (`provider:id`), ID oder Anzeigename – ohne Groß-/Kleinschreibung. */
    fun resolveModel(name: String, all: List<LlmModel> = _models.value): LlmModel? {
        val n = name.trim().takeIf { it.isNotEmpty() } ?: return null
        return all.firstOrNull { it.key == n } ?: all.firstOrNull { it.id == n } ?: all.firstOrNull { it.key.equals(n, true) }
            ?: all.firstOrNull { it.id.equals(n, true) } ?: all.firstOrNull { it.id.substringAfterLast('/').equals(n, true) }
    }

    /**
     * Modelle suchen. [explicit] = nur der Schalter „Lokales FreeLLMAPI erkennen“ meldet einen nicht erreichbaren
     * Gateway; der automatische Scan (Programmstart, Aktualisieren) schweigt – außer das Gateway hat schon einmal geantwortet.
     */
    suspend fun discoverModels(explicit: Boolean = false) = discoverModelsImpl(explicit)
    @Volatile internal var noModelNoted = false

    /** Modell für den angezeigten Tab wählen (andere Tabs behalten ihres); zugleich Standard für neue Tabs und Neustarts. */
    fun selectModel(m: LlmModel) = selectModelImpl(m)

    /**
     * Anbieter im ersten Dropdown wählen: das Modell-Dropdown zeigt dann nur dessen Modelle, und das Modell wechselt auf das
     * zuletzt genutzte bzw. angepinnte/favorisierte dieses Anbieters. Hat der Anbieter keine Modelle (leere Liste), wird die
     * Modellliste live nachgeladen ([refreshProvider]).
     */
    fun pickProvider(name: String) = pickProviderImpl(name)

    /**
     * Modellliste nur dieses Anbieters live holen (`GET <base_url>/models` mit dem gespeicherten Key), in `providers.json`
     * zwischenspeichern und in die Liste einsetzen; veraltete Modelle des Anbieters fallen dabei weg. Fehler landen in
     * [providerErrors]. Liefert den Fehlergrund oder null.
     */
    suspend fun refreshProvider(name: String): String? = refreshProviderImpl(name)

    /** Beim Wechsel auf ein CLI-Modell einmal klar sagen, dass Werkzeuge dann vom CLI-Programm ausgeführt werden. */
    @Volatile internal var cliNoticeFor: String? = null

    /**
     * „Modell-ID hinzufügen“ bei einem beliebigen Anbieter: eine oder mehrere (Komma) Modell-IDs dauerhaft anpinnen
     * (`pinned` in providers.json). Sie erscheinen sofort im Modell-Menü, auch wenn `/models` sie nicht nennt.
     * Liefert eine Meldung (Fehler oder Hinweis) oder null.
     */
    fun pinModels(slug: String, input: String): String? = pinModelsImpl(slug, input)

    /** Frühere Bezeichnung (nur OpenRouter). */
    fun pinOpenRouterModel(input: String): String? = pinModels("openrouter", input)

    /** Hinweis (kein Fehler) beim Anpinnen ohne Key. */
    val PINNED_WITHOUT_KEY = "Hinzugefügt – nutzbar, sobald ein Key für diesen Anbieter eingetragen ist"

    /** Angepinnte Modell-ID wieder entfernen; Modelle neu erkennen (das Modell bleibt, wenn `/models` es kennt). */
    fun unpinModel(slug: String, id: String) {
        val p = catalog.providers.value.firstOrNull { it.slug == slug } ?: return
        catalog.setPinned(slug, p.pinned - id)
        scope.launch { discoverModels() }
    }

    /** Frühere Bezeichnung (nur OpenRouter). */
    fun unpinOpenRouterModel(id: String) = unpinModel("openrouter", id)

    /**
     * Modellfeld eines eigenen Endpunkts auflösen: leer oder `*` → alle Modelle über `GET <url>/models` (mit Key) abfragen;
     * sonst die eingetragenen IDs. Wirft mit klarer Meldung, wenn der Endpunkt keine Liste liefert. Blockiert (Netz) –
     * aus der Oberfläche auf Dispatchers.IO aufrufen.
     */
    fun resolveEndpointModels(url: String, key: String?, models: String): List<String> {
        val t = models.trim()
        if (t.isNotEmpty() && t != "*") return splitModelIds(t)
        val (ids, err) = discovery().listModelIds(cleanEndpointText(url), key?.let(::cleanEndpointText))
        return ids ?: throw IllegalArgumentException(tr("Modelle nicht automatisch abrufbar: {0} – bitte Modell-ID eintragen", tr(err ?: "unbekannter Fehler")))
    }

    /** Key für einen Katalog-Anbieter speichern (`config.properties`, 0600) bzw. löschen (leer) und neu erkennen. */
    fun setProviderKey(slug: String, key: String) {
        storeProviderKey(slug, key)
        scope.launch { discoverModels() }
    }

    /** Oberflächensprache wechseln und dauerhaft speichern. */
    fun setLanguage(l: app.claudia.i18n.Lang) { app.claudia.i18n.I18n.lang = l; config.language = l.code }

    /** Katalog-Quellen (`catalog_sources.txt`) als Text. */
    fun catalogSourcesText(): String = catalog.sources.text()

    /** Katalog-Quellen speichern, Katalog neu laden und Modelle neu erkennen; liefert Fehlermeldungen (leer = gespeichert). */
    fun saveCatalogSources(text: String): List<String> = saveCatalogSourcesImpl(text)

    // ------------------------------------------------------------------ Einstellungen (großes Overlay über dem Gespräch)

    /** Kategorien des Einstellungs-Overlays (linke Navigation). */
    enum class SettingsPage(val title: String) {
        MODELS("Modelle & Katalog"), COMMANDS("Befehle & Zeitplan"), MCP("MCP & Vernetzung"), CHANNELS("Nachrichtenkanäle"), INTERFACE("Oberfläche & Darstellung"),
        CLONES("Klone"), SECURITY("Sicherheit"),
        AGENT_ROLES("Profile & Sitzungen"), BACKUP("Backup & Restore"), SYSTEM_DOCTOR("System-Check")
    }

    private val _backgroundOpacity = MutableStateFlow(config.backgroundOpacity)
    /** Deckkraft des Hintergrundbilds in Prozent; wirkt sofort und bleibt gespeichert. */
    val backgroundOpacity: StateFlow<Int> = _backgroundOpacity
    fun setBackgroundOpacity(percent: Int) {
        val v = percent.coerceIn(10, 100)
        if (v == _backgroundOpacity.value) return
        _backgroundOpacity.value = v
        config.backgroundOpacity = v
    }
    private val _backgroundImage = MutableStateFlow(config.backgroundImage)
    /** Gewähltes Hintergrundbild (Werte wie [Config.backgroundImage]); wirkt sofort in allen Fenstern. */
    val backgroundImage: StateFlow<String?> = _backgroundImage
    fun setBackgroundImage(source: String?) { _backgroundImage.value = source; config.backgroundImage = source }
    private val _backgroundPosition = MutableStateFlow(config.backgroundPosition)
    /** Ausrichtung des Hintergrundbilds im Chat-Fenster. */
    val backgroundPosition: StateFlow<app.claudia.core.BackdropPosition> = _backgroundPosition
    fun setBackgroundPosition(p: app.claudia.core.BackdropPosition) { _backgroundPosition.value = p; config.backgroundPosition = p }
    private val _backgroundScale = MutableStateFlow(config.backgroundScale)
    /** Bildgröße in Prozent ([Config.backgroundScale]). */
    val backgroundScale: StateFlow<Int> = _backgroundScale
    fun setBackgroundScale(percent: Int) {
        val v = percent.coerceIn(25, 150)
        if (v == _backgroundScale.value) return
        _backgroundScale.value = v
        config.backgroundScale = v
    }
    private val _backgroundMainOnly = MutableStateFlow(config.backgroundMainOnly)
    /** „Nur im Hauptfenster“: Einzel-Fenster zeigen dann nur die Grundfarbe. */
    val backgroundMainOnly: StateFlow<Boolean> = _backgroundMainOnly
    fun setBackgroundMainOnly(on: Boolean) { _backgroundMainOnly.value = on; config.backgroundMainOnly = on }

    private val _settings = MutableStateFlow<SettingsPage?>(null)
    /** Geöffnete Einstellungs-Kategorie (null = Overlay zu). */
    val settings: StateFlow<SettingsPage?> = _settings
    fun openSettings(page: SettingsPage = _settings.value ?: lastSettingsPage) { _overlayHost.value = focusedWindow; lastSettingsPage = page; _help.value = false; _settings.value = page }
    fun closeSettings() { _settings.value = null }

    // ------------------------------------------------------------------ Hilfe & /slash-Befehle

    private val _about = MutableStateFlow(false)
    /** „Über“-Dialog offen (Kopfleiste oder Kürzel Strg+I / ⌘+I). */
    val about: StateFlow<Boolean> = _about
    fun openAbout() { _about.value = true }
    fun closeAbout() { _about.value = false }
    private val _help = MutableStateFlow(false)
    /** Hilfe-Overlay („?“-Knopf, F1) offen? */
    val help: StateFlow<Boolean> = _help
    private val _helpHandbook = MutableStateFlow(false)
    /** Hilfe direkt im Handbuch geöffnet (`?`-Knopf und F1). */
    val helpHandbook: StateFlow<Boolean> = _helpHandbook
    fun openHelp(handbook: Boolean = false) { _overlayHost.value = focusedWindow; _settings.value = null; _helpHandbook.value = handbook; _help.value = true }
    fun closeHelp() { _help.value = false }

    /** Eigene /befehle aus `~/.config/claudia/commands/` und `<Arbeitsordner>/.claudia/commands/`. */
    val slash = app.claudia.agent.SlashCommands(app.claudia.agent.SlashCommands.defaultDir(config.dir)) { ws() }

    // ------------------------------------------------------------------ Erststart-Starter-Paket

    internal val _starterOffer = MutableStateFlow(false)
    /** Starter-Dialog zeigen („Nicht nackt starten“). */
    val starterOffer: StateFlow<Boolean> = _starterOffer
    /** Einmalig anbieten, wenn noch nie angeboten und keine Online-Keys gefunden wurden. */
    fun checkStarter() { _starterOffer.value = StarterPack.needed(config, _keySources.value) }

    /** „Freie Quellen & Starter-Setup laden“: Starter-Konfiguration anlegen, Modelle neu erkennen. */
    fun applyStarter(): List<String> = applyStarterImpl()

    /** Einstellungen → Modelle & Katalog: den Einrichtungs-Dialog jederzeit wieder öffnen. */
    fun showStarter() { _starterOffer.value = true }

    /** „Selbst einrichten“: nie wieder fragen. */
    fun declineStarter() { config[StarterPack.OFFERED_KEY] = "true"; _starterOffer.value = false }

    /** `/help` im Gespräch: alle /befehle übersichtlich als Systemeintrag. */
    fun showSlashHelp() { history.add(HistoryEvent.Kind.SYSTEM, Help.slashText(this)) }
    @Volatile private var lastSettingsPage = SettingsPage.MODELS

    // ------------------------------------------------------------------ Konfig-Editor (großer Layer über dem Gespräch)

    /** Bearbeitbare Konfigurationsdateien. */
    enum class ConfigKind { CATALOG_SOURCES, CLI_BACKENDS, MEMORY_GLOBAL, MEMORY_PROJECT, REMOTE_FILE }

    /** Datei auf einem Klon-Rechner (Editor speichert per clone_write_file zurück). */
    data class RemoteDoc(val peerId: String, val path: String, val modifiedMs: Long)

    /** Ein geöffnetes Dokument: [text] = geladener Stand; [remote] = Datei auf einem Klon. */
    data class ConfigDoc(val kind: ConfigKind, val title: String, val file: File, val text: String, val hint: String, val remote: RemoteDoc? = null)

    internal val _editing = MutableStateFlow<ConfigDoc?>(null)
    /** Gerade im Editor-Layer geöffnete Datei (null = keiner offen). */
    val editing: StateFlow<ConfigDoc?> = _editing

    fun configFile(kind: ConfigKind): File = configFileImpl(kind)

    /** Datei im Editor-Layer öffnen. */
    fun openConfig(kind: ConfigKind) = openConfigImpl(kind)

    /** Speichern, Einstellung sofort neu laden und Layer schließen; liefert Fehler (leer = gespeichert, Layer zu). */
    fun saveConfig(text: String): List<String> = saveConfigImpl(text)

    fun closeConfig() { _editing.value = null }

    private val checker = configChecker ?: ConfigChecker(http, cliDirs = { app.claudia.llm.CliPaths.machineDirs() })

    /** „Prüfen“: lokale Prüfung des Editor-Texts, dann Einschätzung des aktuell gewählten Modells (Keys geschwärzt). */
    suspend fun checkConfig(text: String): ConfigChecker.Result {
        val doc = _editing.value ?: return ConfigChecker.Result(listOf(ConfigChecker.Finding(ConfigChecker.Level.ERROR, "Keine Datei geöffnet")))
        return checker.check(doc.kind, doc.file.name, text, current().model.value, rawLlm)
    }

    // ------------------------------------------------------------------ Erreichbarkeits-Check (3 Strikes → ★)

    /** Erreichbarkeit je Modell (`model_health.json`). */
    val health = app.claudia.llm.ModelHealth(File(config.dir, "model_health.json"))
    internal val _down = MutableStateFlow(health.downKeys())
    /** Modelle mit ≥ 3 Fehlversuchen in Folge – im Dropdown mit ★ ganz unten. */
    val down: StateFlow<Set<String>> = _down
    internal val _healthProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    /** Laufender Check: (geprüft, gesamt); null = kein Check. */
    val healthProgress: StateFlow<Pair<Int, Int>?> = _healthProgress
    /** Vom Nutzer ausgeschlossene Modelle (`excluded_models.txt`): nicht im Dropdown, nie Ausweichmodell. */
    val excludedModels = app.claudia.llm.ExcludedModels(File(config.dir, app.claudia.llm.ExcludedModels.FILE_NAME))
    internal val _excluded = MutableStateFlow(excludedModels.all())
    /** Ausgeschlossene Schlüssel samt Muster-Treffern unter den erkannten Modellen neu berechnen. */
    internal fun refreshExcluded(models: List<LlmModel> = _models.value) { _excluded.value = excludedModels.effective(models) }
    val excluded: StateFlow<Set<String>> = _excluded

    /** Modell [m] ausschließen (true) bzw. wieder aktivieren (false) – dauerhaft; ein aktives Ausweichmodell wird verworfen. */
    fun setModelExcluded(m: LlmModel, exclude: Boolean) = setModelExcludedImpl(m, exclude)

    /** Prüfer (Tests: ohne Pause). */
    var healthChecker = app.claudia.llm.HealthChecker(http, { p -> llmKeys[p.name] })

    /** Alle erkannten Modelle jetzt prüfen (netzschonend); liefert die nicht erreichbaren Schlüssel. */
    suspend fun checkHealthNow(): Set<String> = checkHealthNowImpl()

    /** Schalter „Im Nutzerverzeichnis automatisch erlauben“ (dauerhaft). */
    fun setAutoAllowHome(on: Boolean) {
        config.autoAllowHome = on
        history.add(HistoryEvent.Kind.SYSTEM, if (on) tr("Im Nutzerverzeichnis automatisch erlauben: an – kritische Aktionen fragen weiterhin.")
            else tr("Im Nutzerverzeichnis automatisch erlauben: aus – jede schreibende Aktion wird bestätigt."))
    }

    /** Prüf-Intervall (0 = Aus, 7, 14, 30 Tage) dauerhaft setzen. */
    fun setHealthInterval(days: Int) { config.healthIntervalDays = days }

    /** Schalter „Lokales FreeLLMAPI erkennen“ – dauerhaft gespeichert, danach sofort neu suchen. */
    fun setFreeLlmApi(on: Boolean) {
        config.freeLlmApi = on
        val hp = app.claudia.llm.Provider.hostPort(config.freeLlmApiUrl)
        history.add(HistoryEvent.Kind.SYSTEM, if (on) tr("FreeLLMAPI ({0}) wird bei der Modellsuche abgefragt.", hp) else tr("FreeLLMAPI ({0}) ausgeschaltet – wird nicht mehr abgefragt.", hp))
        scope.launch { discoverModels(explicit = on) }
    }

    /** Adresse des Gateways setzen (leer = Standard); liefert eine Fehlermeldung oder null (gespeichert, neu gesucht). */
    fun setFreeLlmApiUrl(input: String): String? = setFreeLlmApiUrlImpl(input)

    /** Token des freellmapi-Gateways speichern (leer = löschen) und neu suchen. */
    fun setFreeLlmApiKey(key: String) { config.freeLlmApiKey = key; scope.launch { discoverModels() } }

    /** CLI-Backends (`cli_backends.txt`) als Text. */
    fun cliBackendsText(): String = cliBackends.text()

    /**
     * Live-Fortschritt für `claude`-CLI-Backends (`cli_live_progress` in `config.properties`, fehlt = an): `claude -p` läuft
     * mit `--output-format stream-json --verbose`, Werkzeugschritte erscheinen live in der Statusanzeige des Tabs.
     */
    val cliLiveProgress: Boolean get() = app.claudia.llm.CliBackends.liveProgressEnabled(config[app.claudia.llm.CliBackends.LIVE_PROGRESS_KEY])
    fun setCliLiveProgress(on: Boolean) { config[app.claudia.llm.CliBackends.LIVE_PROGRESS_KEY] = on.toString() }

    /** CLI-Backends speichern und Modelle sofort neu erkennen (ohne Neustart); liefert Fehlermeldungen (leer = gespeichert). */
    fun saveCliBackends(text: String): List<String> = saveCliBackendsImpl(text)

    fun setProviderEnabled(slug: String, enabled: Boolean) {
        catalog.setEnabled(slug, enabled)
        // gezieltes Einschalten eines anonymen Anbieters im nackten Start = freie Online-Quellen erlaubt
        if (enabled && !config.onlineSources && catalog.list().any { it.slug == slug && it.anonymous }) setOnlineSources(true) else scope.launch { discoverModels() }
    }

    /** Freie Online-Quellen (anonyme Anbieter, Live-Katalog) ein-/ausschalten – dauerhaft, Modelle sofort neu erkennen. */
    fun setOnlineSources(on: Boolean) {
        config.onlineSources = on
        history.add(HistoryEvent.Kind.SYSTEM, if (on) tr("Freie Online-Quellen an – anonyme Anbieter und Live-Katalog werden geladen")
            else tr("Freie Online-Quellen aus – nur lokale LLMs und Anbieter mit eigenem Key"))
        scope.launch { if (on) runCatching { withContext(Dispatchers.IO) { catalog.refresh(::hasProviderKey) } }; discoverModels() }
    }

    /** Eigener OpenAI-kompatibler Endpunkt (URL + optional Key + Modell; mehrere Modell-IDs durch Komma getrennt). */
    fun addCustomEndpoint(name: String, url: String, key: String, model: String) = addCustomEndpointImpl(name, url, key, model)

    /**
     * Beliebige Online-Quelle bearbeiten (Standard-, Katalog- oder eigene): Name, Basis-URL, Modelle (Komma/Zeilen, optional)
     * und Key. [key] leer = Key unverändert, [removeKey] = Key löschen. Der Slug bleibt, damit Key und gespeichertes Modell passen.
     */
    fun updateProviderEntry(slug: String, name: String, url: String, key: String, models: String, removeKey: Boolean = false) =
        updateProviderEntryImpl(slug, name, url, key, models, removeKey)

    /** Frühere Bezeichnung (eigene Endpunkte). */
    fun updateCustomEndpoint(slug: String, name: String, url: String, key: String, models: String, removeKey: Boolean = false) =
        updateProviderEntry(slug, name, url, key, models, removeKey)

    /** Beliebige Online-Quelle dauerhaft löschen: aus `providers.json` (bleibt gelöscht), Key aus `config.properties`, Modelle sofort aus dem Dropdown. */
    fun removeProviderEntry(slug: String) = removeProviderEntryImpl(slug)

    /** Frühere Bezeichnung (eigene Endpunkte). */
    fun removeCustomEndpoint(slug: String) = removeProviderEntry(slug)

    /** „Quellen von GitHub nachladen“: aktuelle providers.json holen, einarbeiten (lokale Anpassungen bleiben), Modelle neu erkennen. */
    suspend fun reloadProvidersFromGitHub(): app.claudia.llm.FreeCatalog.ReloadResult = reloadProvidersFromGitHubImpl()

    /** Gelöschte Standard-Quellen zurückholen. */
    fun restoreDefaultProviders(): Int {
        val n = catalog.restoreDefaults()
        history.add(HistoryEvent.Kind.SYSTEM, tr("{0} Standard-Quelle(n) wiederhergestellt", n))
        scope.launch { discoverModels() }
        return n
    }

    internal fun splitModelIds(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** Arbeitsordner des angezeigten Tabs wechseln (andere Tabs behalten ihren). */
    /**
     * Arbeitsordner aus dem Auswahlfenster für den Tab [s], der es geöffnet hat (angezeigt ist inzwischen vielleicht ein
     * anderer). Liefert den Grund, falls es nicht geht: ein laufender Auftrag verlöre sonst sein Gespräch.
     */
    fun pickWorkspace(s: ChatSession, dir: File): String? {
        if (s !in _sessions.value) return tr("Der zugehörige Tab ist geschlossen. Bitte abbrechen und neu wählen.")
        if (s.busy.value) return tr("Der Tab arbeitet gerade – den Arbeitsordner erst danach ändern.")
        setWorkspace(dir, s)
        return null
    }

    fun setWorkspace(dir: File, s: ChatSession = _active.value) = setWorkspaceImpl(dir, s)

    /** Git-Stand des angezeigten Tabs (Seitenleiste, System-Prompt). */
    suspend fun refreshWorkspace() = withContext(Dispatchers.IO) {
        _git.value = Workspace.findRepos(_active.value.workspace.value).mapNotNull { Workspace.gitInfo(it) }
    }

    // ------------------------------------------------------------------ Agent

    /**
     * Prompt an den Agenten eines Tabs (Standard: [current] – im Lauf eines Tabs dieser, sonst der angezeigte); false = nicht
     * gestartet (kein Modell, Tab beschäftigt, leer). [onResult] bekommt Antwort oder Fehler. Jeder Tab arbeitet unabhängig:
     * ein laufender Build in Tab 1 läuft weiter, während Tab 2 einen eigenen Auftrag bekommt.
     * [delegated] = Teilauftrag einer Schwester-Instanz (wird nicht weiterdelegiert).
     */
    @Synchronized fun send(prompt: String, delegated: Boolean = false, attachments: List<app.claudia.agent.Attachment> = emptyList(),
                           /** Nur für diesen Auftrag (z. B. von der Mutter vorgegeben) – das Standard-Modell bleibt unverändert. */
                           model: LlmModel? = null,
                           session: ChatSession? = null,
                           /** Text der Chat-Blase, falls abweichend vom Auftrag. */
                           shown: String? = null,
                           onResult: ((answer: String?, error: String?) -> Unit)? = null): Boolean =
        sendImpl(prompt, delegated, attachments, model, session, shown, onResult)

    // ------------------------------------------------------------------ Chat-Tabs

    /** Neuer Chat-Tab mit Arbeitsordner und Modell des angezeigten Tabs; wird sofort angezeigt. */
    fun newTab(): ChatSession = newTabImpl()

    /** Tab anzeigen; „neu fertig“ ist damit gesehen. */
    fun selectTab(id: String) = selectTabImpl(id)

    // ------------------------------------------------------------------ Einzel-Fenster („Pop-out“)

    fun isDetached(id: String): Boolean = id in _detached.value

    /** Tabs des Hauptfensters (ohne die ausgelösten), in Leisten-Reihenfolge. */
    fun mainTabs(): List<ChatSession> = _sessions.value.filterNot { it.id in _detached.value }

    /** Fenster mit Tastatur-Fokus: Tab-ID eines Einzel-Fensters, null = Hauptfenster. */
    @Volatile var focusedWindow: String? = null
        private set
    internal val _overlayHost = MutableStateFlow<String?>(null)
    /** Fenster, in dem Einstellungen, Hilfe, Editor und Klon-Admin erscheinen (null = Hauptfenster). */
    val overlayHost: StateFlow<String?> = _overlayHost

    /** Liegen die Overlays im fokussierten Fenster? */
    fun overlaysHere(): Boolean = _overlayHost.value == focusedWindow

    /** Ein Fenster hat den Fokus bekommen: sein Tab wird der angezeigte (Kürzel, Freigaben, Modell). */
    fun windowFocused(id: String?) {
        focusedWindow = id?.takeIf { it in _detached.value }
        val s = focusedWindow?.let(::tabById) ?: _mainTab.value
        s.unseen.value = false
        if (_active.value !== s) activate(s)
    }

    private val _raise = MutableStateFlow<Pair<String?, Int>>(null to 0)
    /** Bitte, ein Fenster nach vorn zu holen (Tab-ID bzw. null = Hauptfenster, laufende Nummer). */
    val raise: StateFlow<Pair<String?, Int>> = _raise
    internal fun raiseWindow(id: String?) { _raise.value = id to _raise.value.second + 1 }

    /** Tab in ein eigenes Fenster herauslösen; false = unbekannt, schon ausgelöst oder letzter Tab des Hauptfensters. */
    fun detachTab(id: String): Boolean = detachTabImpl(id)

    /** Ausgelösten Tab zurück ins Hauptfenster holen und dort anzeigen. */
    fun attachTab(id: String): Boolean = attachTabImpl(id)

    /** Fenster des Tabs aufgeben (Zurückholen oder Schließen). */
    internal fun release(id: String) {
        _detached.value = _detached.value - id
        if (focusedWindow == id) focusedWindow = null
        if (_overlayHost.value == id) _overlayHost.value = null
    }

    /**
     * × bzw. Strg+W im Einzel-Fenster: arbeitet der Tab, fragt der Schließen-Dialog; mit Inhalt (Nachrichten, Entwurf,
     * Anhänge) kehrt er ins Hauptfenster zurück; ein leerer Tab wird geschlossen.
     */
    fun closeDetachedWindow(id: String) = closeDetachedWindowImpl(id)

    // ------------------------------------------------------------------ Code-Fenster (Code-Inspektor, 1:1 je Tab)

    /** Ist der Code-Inspektor des Tabs geöffnet (angedockt oder als eigenes Fenster)? */
    fun isCodeInspectorOpen(id: String): Boolean = id in _codeWindows.value

    /** Ist der geöffnete Code-Inspektor des Tabs als eigenes Fenster herausgelöst? */
    fun isCodeInspectorDetached(id: String): Boolean = isCodeInspectorOpen(id) && id in _codePopped.value

    /** Ist im Hauptfenster Platz für den Code-Inspektor des Tabs (Einzelansicht, Tab nicht herausgelöst)? */
    fun canDockCode(id: String): Boolean = stage.layout.value == PaneLayout.ONE && id !in _detached.value

    /** Steht der Code-Inspektor des Tabs im Hauptfenster neben dem Gespräch? Sonst hat er ein eigenes Fenster. */
    fun codeDocked(id: String): Boolean = id in _codeWindows.value && id !in _codePopped.value && canDockCode(id)

    /** Im Hauptfenster gerade sichtbarer Code-Inspektor (der des angezeigten Tabs) oder null. */
    fun dockedCode(): app.claudia.code.CodeInspector? = _mainTab.value.id.let { id -> _codeWindows.value[id]?.takeIf { codeDocked(id) } }

    /** Liegt der Tastatur-Fokus im angedockten Code-Inspektor? Dann gilt Strg+W ihm und nicht dem Chat-Tab. */
    @Volatile var codeFocused = false

    /** Code-Inspektor in ein eigenes Fenster herauslösen. */
    fun popCode(id: String): Boolean = popCodeImpl(id)

    /** Code-Inspektor zurück ins Hauptfenster holen und dort mit seinem Tab zeigen; false = dort ist kein Platz ([canDockCode]). */
    fun dockCode(id: String): Boolean = dockCodeImpl(id)

    /** Code-Inspektor sichtbar machen: sein Fenster nach vorn holen bzw. seinen Tab anzeigen. */
    internal fun raiseCode(id: String) {
        if (codeDocked(id)) { selectTab(id); raiseWindow(null) } else _codeRaise.value = id to _codeRaise.value.second + 1
    }

    private val _codeRaise = MutableStateFlow<Pair<String?, Int>>(null to 0)
    /** Bitte, das Code-Fenster eines Tabs nach vorn zu holen (Tab-ID, laufende Nummer). */
    val codeRaise: StateFlow<Pair<String?, Int>> = _codeRaise

    private val _codeTreeOpen = MutableStateFlow(!config.codeTreeCollapsed)
    /** Dateibaum im Code-Inspektor aufgeklappt? Gilt für alle Tabs und bleibt gespeichert. */
    val codeTreeOpen: StateFlow<Boolean> = _codeTreeOpen
    fun setCodeTreeOpen(open: Boolean) {
        // der Statuspunkt im schmalen Streifen meldet nur, was nach dem Einklappen passiert
        if (!open) _codeWindows.value.values.forEach { it.treeSeen() }
        _codeTreeOpen.value = open
        config.codeTreeCollapsed = !open
    }
    private val _codeTreeWidth = MutableStateFlow(config.codeTreeWidth)
    /** Gezogene Breite des Dateibaums in dp (null = Standard); [saveCodeSplits] speichert sie nach dem Ziehen. */
    val codeTreeWidth: StateFlow<Float?> = _codeTreeWidth
    fun setCodeTreeWidth(dp: Float?) { _codeTreeWidth.value = dp }
    private val _codeChatShare = MutableStateFlow(config.codeChatShare)
    /** Gezogener Anteil des Gesprächs neben dem angedockten Code-Inspektor (null = 1/3). */
    val codeChatShare: StateFlow<Float?> = _codeChatShare
    fun setCodeChatShare(share: Float?) { _codeChatShare.value = share?.coerceIn(0.2f, 0.7f) }
    /** Lage der Trennlinien speichern (nach dem Loslassen, nicht bei jeder Mausbewegung). */
    fun saveCodeSplits() { config.codeTreeWidth = _codeTreeWidth.value; config.codeChatShare = _codeChatShare.value }

    /**
     * Code-Inspektor des Tabs öffnen oder, falls schon offen, nach vorn holen; null = unbekannter Tab. Er öffnet sich im
     * Hauptfenster neben dem Gespräch; ist dort kein Platz ([canDockCode]), als eigenes Fenster.
     */
    @Synchronized fun openCodeWindow(id: String): app.claudia.code.CodeInspector? = openCodeWindowImpl(id)

    internal fun newInspector(s: ChatSession) = app.claudia.code.CodeInspector(s) { fileWritten(it.path, null) }

    /** Anlass der Rückfrage zu ungespeicherten Änderungen: Code-Fenster schließen, Tab schließen ([tab]) oder Programm beenden. */
    data class CodeCloseAsk(/** Tab-ID, null = Programm beenden. */ val id: String?, val tab: CloseChoice? = null)
    enum class CodeCloseChoice { SAVE, DISCARD, CANCEL }
    internal val _codeAsk = MutableStateFlow<CodeCloseAsk?>(null)
    val codeAsk: StateFlow<CodeCloseAsk?> = _codeAsk
    internal var quitAction: (() -> Unit)? = null

    internal fun codeDirty(id: String): Boolean = _codeWindows.value[id]?.dirty == true

    /** × bzw. Strg+W am Code-Fenster; mit ungespeicherten Änderungen wird erst gefragt. true = geschlossen. */
    fun requestCloseCodeWindow(id: String): Boolean {
        if (codeDirty(id)) { _codeAsk.value = CodeCloseAsk(id); return false }
        dropCode(setOf(id))
        saveTabs()
        return true
    }

    /** Programm beenden; mit ungespeicherten Änderungen in Code-Fenstern wird erst gefragt. */
    fun requestQuit(quit: () -> Unit) {
        if (_codeWindows.value.keys.none(::codeDirty)) return quit()
        quitAction = quit
        _codeAsk.value = CodeCloseAsk(null)
    }

    /** Antwort auf [codeAsk]; true = geschlossen. Klappt das Speichern nicht, bleibt alles offen und das Code-Fenster zeigt den Grund. */
    fun resolveCodeClose(choice: CodeCloseChoice): Boolean = resolveCodeCloseImpl(choice)

    /** Ergebnis von [requestCodeReview]. */
    sealed interface CodeReview {
        /** Prüfung läuft im verknüpften Tab. */
        data object Sent : CodeReview
        /** Der Tab arbeitet noch; die Prüfung steht in seiner Warteschlange. */
        data object Queued : CodeReview
        /** Der Pfad sieht nach Zugangsdaten aus – vor dem Senden an das Modell nachfragen. */
        data object AskSensitive : CodeReview
        data class Refused(val reason: String) : CodeReview
    }

    /**
     * „Änderung prüfen“: angezeigte Datei des Code-Fensters von Tab [id] speichern und die Prüf-Anfrage in genau diesem
     * Tab abschicken – unabhängig davon, welcher Tab gerade angezeigt wird.
     */
    @Synchronized fun requestCodeReview(id: String, sensitiveOk: Boolean = false): CodeReview = requestCodeReviewImpl(id, sensitiveOk)

    /** Nächsten (+1) bzw. vorigen (−1) Tab anzeigen. */
    fun cycleTab(step: Int) {
        val list = mainTabs()
        if (list.size < 2) return
        val i = list.indexOf(_mainTab.value).coerceAtLeast(0)
        selectTab(list[(i + step).mod(list.size)].id)
    }

    /**
     * Tab benennen (Doppelklick oder Tab-Popover, v0.9.36): ein eigener Name macht den Tab zum „benannten Tab“, der beim
     * Schließen erhalten bleibt ([namedTabs]). Namen sind einmalig (ohne Groß-/Kleinschreibung) über offene benannte Tabs
     * und geschlossene benannte Tabs. Leer = Titel wieder automatisch, Tab nicht mehr benannt.
     * Liefert null bei Erfolg, sonst den Grund (Name vergeben).
     */
    fun renameTab(id: String, title: String): String? = renameTabImpl(id, title)

    /** Ist [name] schon vergeben (anderer offener benannter Tab oder geschlossener benannter Tab)? Dann der Hinweis, sonst null. */
    fun tabNameConflict(name: String, self: ChatSession? = null): String? = when {
        (_sessions.value + _background.value).any { it !== self && it.named.value && NamedTabStore.same(it.title.value, name) } ->
            tr("Name „{0}“ ist schon an einen offenen Tab vergeben.", name.trim())
        namedTabs.find(name) != null -> tr("„{0}“ ist als geschlossener benannter Tab gespeichert – dort wiederherstellen oder löschen.", name.trim())
        else -> null
    }

    /**
     * Antwort verbuchen (v0.9.36): beim Modell ([tokenTracker], dauerhaft) und beim Tab, für den gerade gearbeitet wird
     * ([current]). Erreicht eine Antwort ein Warnlimit, steht genau einmal ein deutlicher Hinweis im Verlauf des Tabs.
     */
    internal fun recordTokens(m: LlmModel, u: app.claudia.llm.TokenUsage) = recordTokensImpl(m, u)

    /** Token-Zähler eines Tabs auf 0 (das Limit bleibt). */
    fun resetTabTokens(id: String) {
        val s = _sessions.value.firstOrNull { it.id == id } ?: return
        s.tokens.value = app.claudia.llm.TokenCount.ZERO
        saveTabs()
    }

    /** Warnlimit eines Tabs (null/≤ 0 = keins). */
    fun setTabTokenLimit(id: String, limit: Long?) {
        val s = _sessions.value.firstOrNull { it.id == id } ?: return
        s.tokenLimit.value = limit?.takeIf { it > 0 }
        saveTabs()
    }

    /** Token-Zähler eines Modells (LLM-Auswahl) auf 0. */
    fun resetModelTokens(modelKey: String) = tokenTracker.reset(modelKey)
    /** Warnlimit eines Modells (LLM-Auswahl). */
    fun setModelTokenLimit(modelKey: String, limit: Long?) =
        tokenTracker.setLimit(modelKey, limit, _models.value.firstOrNull { it.key == modelKey }?.provider?.label.orEmpty())

    /**
     * Geschlossenen benannten Tab wieder öffnen (Verlauf, Ordner, Modell, Arbeitsprofil, Token-Stand und -Limit); er wird
     * angezeigt und verschwindet aus der Liste. null = unbekannt oder schon [MAX_TABS] Tabs offen.
     */
    fun restoreNamedTab(name: String): ChatSession? = restoreNamedTabImpl(name)

    /** Geschlossenen benannten Tab endgültig löschen. */
    fun deleteNamedTab(name: String): Boolean = namedTabs.remove(name) != null

    /**
     * Tab schließen (ab 2 Tabs): ein laufender Auftrag darin wird abgebrochen, das Gespräch landet im Sitzungsarchiv.
     * false = letzter Tab (bleibt offen).
     */
    fun closeTab(id: String): Boolean = closeTab(id, forget = false)

    /**
     * [forget] = „Beenden & Tab endgültig löschen“ (v0.9.37): Lauf abbrechen, Tab schließen und nichts aufbewahren – kein
     * Eintrag in `named_tabs.json` (ein vorhandener wird entfernt), der noch nicht archivierte Gesprächsteil wird verworfen.
     */
    fun closeTab(id: String, forget: Boolean): Boolean = closeTabImpl(id, forget)

    /** Offener oder im Hintergrund weiterlaufender Tab mit dieser ID. */
    fun tabById(id: String): ChatSession? = _sessions.value.firstOrNull { it.id == id } ?: _background.value.firstOrNull { it.id == id }

    // ---- Schließen eines arbeitenden Tabs (v0.9.37): 4-Wege-Schutzabfrage

    /** Antworten des Schließen-Dialogs. */
    enum class CloseChoice {
        /** Fenster so lassen (Abbrechen): nichts ändert sich. */
        KEEP,
        /** LLM weiterlaufen lassen & Fenster zu: Tab verlässt die Leiste, der Auftrag läuft im Hintergrund fertig. */
        BACKGROUND,
        /** Beenden & Fenster schließen: Lauf abbrechen, Tab schließen (benannte Tabs bleiben wiederherstellbar). */
        STOP_CLOSE,
        /** Beenden & Tab endgültig löschen: Lauf abbrechen, Tab schließen und auch aus `named_tabs.json` entfernen. */
        STOP_DELETE,
    }

    internal val _closeAsk = MutableStateFlow<String?>(null)
    /** Tab-ID, für die gerade der Schließen-Dialog offen ist (null = keiner). */
    val closeAsk: StateFlow<String?> = _closeAsk

    /**
     * × bzw. Strg+W: ein freier Tab wird sofort geschlossen; arbeitet er noch (Auftrag läuft oder wartet auf Freigabe) oder
     * warten Aufträge in seiner Warteschlange, öffnet sich stattdessen der Schließen-Dialog ([closeAsk]).
     * true = geschlossen oder Dialog offen.
     */
    fun requestCloseTab(id: String): Boolean = requestCloseTabImpl(id)

    /** Antwort auf den Schließen-Dialog umsetzen; true = Tab hat die Leiste verlassen. */
    fun resolveCloseTab(id: String, choice: CloseChoice): Boolean {
        if (_closeAsk.value == id) _closeAsk.value = null
        return leaveTab(id, choice)
    }

    /**
     * „LLM weiterlaufen lassen & Fenster zu“: der Tab verschwindet aus der Leiste, sein Auftrag läuft weiter (Werkzeuge,
     * Arbeitsordner und Token-Zählung bleiben bei ihm). Ist der Lauf fertig, wird der Tab gesichert ([finalizeBackground]).
     * Ein freier Tab wird normal geschlossen.
     */
    fun sendToBackground(id: String): Boolean = sendToBackgroundImpl(id)

    /**
     * Hintergrund-Lauf zu Ende. Ist die Warteschlange noch nicht leer (nach Fehler oder Stopp angehalten), wird nichts
     * gesichert und verworfen: der Tab kehrt in die Leiste zurück; ist sie voll, bleibt er im Hintergrund.
     */
    @Synchronized internal fun settleBackground(s: ChatSession) = settleBackgroundImpl(s)

    /**
     * Hintergrund-Tab ist fertig: benannte Tabs kommen samt Ergebnis, Arbeitsprofil und Token-Stand in `named_tabs.json`
     * (wiederherstellbar), der Gesprächsteil in jedem Fall ins Sitzungsarchiv.
     */
    @Synchronized internal fun finalizeBackground(s: ChatSession) = finalizeBackgroundImpl(s)

    /** Hintergrund-Tab wieder in die Leiste holen (läuft weiter) und anzeigen; null = unbekannt oder Leiste voll. */
    fun reattachTab(id: String): ChatSession? = reattachTabImpl(id)

    // ---- Zentrale Fenster- & Tab-Verwaltung (v0.9.37, Einstellungen → Profile & Sitzungen)

    /** Alle Tabs auf einen Blick: offene (Leisten-Reihenfolge), im Hintergrund laufende, geschlossene benannte. */
    fun tabOverview(): List<TabInfo> =
        _sessions.value.map { TabInfo.of(it, background = false) } + _background.value.map { TabInfo.of(it, background = true) } +
            namedTabs.closed.value.map(TabInfo::of)

    /** Klick auf einen Eintrag: offener Tab → anzeigen, Hintergrund-Tab → zurück in die Leiste, geschlossener → wiederherstellen. */
    fun openTabEntry(e: TabInfo): Boolean = when (e.state) {
        TabInfo.State.OPEN, TabInfo.State.WORKING -> e.id?.let { selectTab(it); true } ?: false
        TabInfo.State.BACKGROUND -> e.id?.let { reattachTab(it) } != null
        TabInfo.State.CLOSED -> restoreNamedTab(e.name) != null
    }

    /** „Umbenennen“: offene/Hintergrund-Tabs wie im Tab-Popover, geschlossene direkt in `named_tabs.json`. null = ok, sonst Grund. */
    fun renameTabEntry(e: TabInfo, name: String): String? = renameTabEntryImpl(e, name)

    /**
     * „Endgültig löschen“: offener bzw. arbeitender Tab → Lauf abbrechen, schließen, nichts aufbewahren (war es der letzte,
     * tritt ein neuer leerer Tab an seine Stelle); Hintergrund-Tab → Lauf abbrechen und verwerfen; geschlossener → aus
     * `named_tabs.json` entfernen.
     */
    fun deleteTabEntry(e: TabInfo): Boolean = deleteTabEntryImpl(e)

    /** Offene Tabs speichern (nur die Oberfläche; abgesicherte Klone und Headless nie): `tabs.json`, 0600, atomar. */
    internal val persistTabs: Boolean get() = gui && !lock.active
    internal val tabsFile: File get() = File(config.dir, TABS_FILE)

    @Synchronized fun saveTabs() = saveTabsImpl()

    // ------------------------------------------------------------------ Abgesicherte Headless-Klone bauen

    /** Gebaute abgesicherte Klone (Schlüssel, Ablauf, Tunnel-Port) – `secure_clones.json`, Rechte 0600. */
    val secureClones = app.claudia.peer.SecureCloneStore(File(config.dir, "secure_clones.json"))
    /** Baut das Paket (Tests: Fake ohne Gradle). */
    @Volatile var cloneRunner: app.claudia.peer.CloneBuild.Runner = app.claudia.peer.CloneBuild.PROCESS

    data class CloneBuildState(val running: Boolean = false, val log: List<String> = emptyList(), val done: app.claudia.peer.SecureClone? = null, val error: String? = null,
                               /** Ergebnis des Direkt-Uploads (null = keiner angefordert). */
                               val deployed: String? = null)
    internal val _cloneBuild = MutableStateFlow(CloneBuildState())
    val cloneBuild: StateFlow<CloneBuildState> = _cloneBuild

    /**
     * „Abgesicherten Headless-Klon bauen“: 256-Bit-Schlüssel erzeugen, `build-secure-clone.sh` aus den Quellen aufrufen
     * (Schlüssel nur über die Umgebung) und bei Erfolg Schlüssel + Ablauf in `secure_clones.json` sowie als Remote-Klon
     * über den SSH-Tunnel (`127.0.0.1:<lokaler Port>`) speichern – nur diese CLAUDiA kennt den Schlüssel.
     * Fehler (Name, Quellen fehlen) → null und Meldung in [cloneBuild].
     */
    fun buildSecureClone(name: String, expiry: app.claudia.peer.CloneBuild.Expiry, arch: String, deb: Boolean,
                         out: File = File(System.getProperty("user.home"), "claudia-clones"), now: Long = System.currentTimeMillis(),
                         target: app.claudia.peer.CloneBuild.Target = app.claudia.peer.CloneBuild.Target.SERVER,
                         portFree: (Int) -> Boolean = { app.claudia.peer.SecureCloneStore.portFree(it) },
                         /** SSH-Ziel für den Direkt-Upload (nur Server-Ziel); null = nur bauen. */
                         deployTo: String? = null,
                         /** Optional: SSH-Port (leer = 22 bzw. ~/.ssh/config) und Schlüsseldatei (leer = ssh-agent/Standard-Schlüssel). */
                         sshPort: String = "", sshKey: String = "",
                         /** Direkt-Upload: alte Klon-Überreste auf dem Server entfernen (`install-service.sh --clean-old`). */
                         cleanOld: Boolean = false,
                         /** Kanäle und Wipe-Regeln, die das Paket mitbekommt (nur Server-Ziel). */
                         handover: app.claudia.core.CloneHandover = app.claudia.core.CloneHandover()): Job? =
        buildSecureCloneImpl(name, expiry, arch, deb, out, now, target, portFree, deployTo, sshPort, sshKey, cleanOld, handover)

    /** Wartezeit (Sekunden) auf den Klon nach dem Direkt-Upload. */
    @Volatile var deployWaitTries = 20
    /** Prüft nach dem Direkt-Upload, ob der lokale Tunnel-Port (47950, 47951 …) angenommen wird. Tests ersetzen ihn. */
    @Volatile var tunnelProbe: (Int) -> Boolean = { app.claudia.peer.CloneBuild.portOpen(it) }

    /**
     * „Prüfen“: Verbindung/Status genau dieses Klons sofort testen; LAN/lokale Schwestern über einen kompletten Durchlauf.
     * Ein lokaler Klon (127.0.0.1), der auf seinem Port nicht antwortet, wird vorher im Klon-Portbereich gesucht.
     */
    suspend fun checkClone(e: app.claudia.peer.CloneEntry): Result<Peer> {
        val url = e.remote?.let { r -> if (isMother) relocateClone(r)?.url ?: r.url else r.url } ?: e.url
        val t = (extraTargets() + peers.targets()).firstOrNull { it.url == url }
        if (t != null) return peers.check(t)
        return runCatching { peers.refresh().firstOrNull { it.url == url } ?: error(tr("nicht erreichbar")) }
    }

    /**
     * Bearer-Probe: antwortet auf 127.0.0.1:[port] ein MCP-Server, der genau [token] annimmt? (`initialize`, kurzer Timeout).
     * Der eigene Port zählt nie – dort antwortet Mutter selbst.
     */
    fun probeClone(port: Int, token: String, host: String = "127.0.0.1"): Boolean = probeCloneImpl(port, token, host)

    /**
     * Lokalen Klon wiederfinden: antwortet er auf seinem eingetragenen Port nicht (oder liegt dort Mutter selbst), werden
     * [cloneScanPorts] mit seinem Bearer-Token abgesucht. Gefunden auf anderem Port → Remote-Eintrag und `secure_clones.json`
     * werden umgeschrieben. Liefert den (ggf. neuen) Eintrag; null = nicht lokal, unverändert erreichbar oder nicht gefunden.
     */
    suspend fun relocateClone(r: app.claudia.peer.RemoteInstance): app.claudia.peer.RemoteInstance? = relocateCloneImpl(r)

    /** Beim Start der Mutter: alle eingetragenen Klone im Hintergrund anpingen, verschobene lokale Klone wiederfinden, verbinden. */
    suspend fun reconnectClones(): List<app.claudia.peer.RemoteInstance> {
        if (!isMother) return emptyList()
        val moved = remotes.list.value.mapNotNull { r -> runCatching { relocateClone(r) }.getOrNull() }
        withContext(Dispatchers.IO) { runCatching { peers.refresh() } }
        return moved
    }

    /** Einheitliche Klon-Liste: ein Löschen entfernt den Klon überall (Remote-Eintrag, secure_clones.json, Liste). */
    fun deleteClone(e: app.claudia.peer.CloneEntry) {
        when {
            e.remote != null -> removeRemote(e.remote)
            e.secure != null -> forgetSecureClone(e.secure.name)
        }
    }

    // ------------------------------------------------------------------ lokale Klone: Start, Pause, Stopp

    /** Steuerung lokaler Klone (für Tests austauschbar). */
    @Volatile var localClones = app.claudia.peer.LocalClones()
    private val _cloneOps = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Letzte Meldung je lokalem Klon (Start/Stopp/Pause), „✕ …“ bei Fehlern. */
    val cloneOps: StateFlow<Map<String, String>> = _cloneOps
    internal fun cloneNote(name: String, text: String?) { _cloneOps.update { if (text == null) it - name else it + (name to text) } }
    internal fun localClone(name: String) = secureClones.list.value.firstOrNull { it.name == name && it.local }

    /** Zustand für die Übersicht: läuft (erreichbar), pausiert (Kanäle aus) oder gestoppt. */
    fun cloneState(c: app.claudia.peer.SecureClone): app.claudia.peer.CloneState =
        app.claudia.peer.LocalClones.state(c, peers.peers.value.any { it.url == c.url })

    /** Lokalen Klon im Hintergrund starten; wartet kurz, bis er antwortet, und trägt Kanal- und API-Status ins Klon-Log ein. */
    fun startLocalClone(name: String, waitMs: Long = 20_000): Job? = startLocalCloneImpl(name, waitMs)

    /** Lokalen Klon beenden. */
    fun stopLocalClone(name: String): Job? = stopLocalCloneImpl(name)

    /**
     * Kanäle eines lokalen Klons pausieren bzw. fortsetzen: Merker speichern, `config.properties` des Klons neu schreiben und einen
     * laufenden Klon neu starten, damit er die Kanäle übernimmt.
     */
    fun toggleCloneChannels(name: String, waitMs: Long = 20_000): Job? = toggleCloneChannelsImpl(name, waitMs)

    /** Gebauten Klon vergessen (Schlüssel und Remote-Eintrag löschen). */
    fun forgetSecureClone(name: String) {
        requireMother()
        secureClones.list.value.firstOrNull { it.name == name }?.let { c -> closeTunnel(c); remotes.remove(c.url); peers.drop(c.url) }
        secureClones.remove(name)
        _cloneBuild.update { if (it.done?.name == name) CloneBuildState() else it }
    }

    // ------------------------------------------------------------------ Setup exportieren/importieren

    /** Setup als .zip sichern (Einstellungen, externe MCP-Server, Katalog-Quellen, CLI-Backends, globales Gedächtnis). */
    fun exportSetup(target: File, mode: app.claudia.core.SetupBackup.KeyMode, password: CharArray? = null,
                    channels: Set<app.claudia.channel.ChannelType>? = null): app.claudia.core.SetupBackup.Summary =
        app.claudia.core.SetupBackup.export(config, target, mode, password, channels).also {
            history.add(HistoryEvent.Kind.SYSTEM, tr("Setup exportiert: {0} ({1} Einstellungen, {2} Keys, {3} Dateien)", target.path, it.settings, it.secrets, it.files.size))
        }

    /** Setup aus .zip einspielen und danach Modelle/MCP-Server neu laden. */
    fun importSetup(zip: File, password: CharArray? = null): app.claudia.core.SetupBackup.Summary = importSetupImpl(zip, password)

    // ------------------------------------------------------------------ Update-Hinweis

    private val _update = MutableStateFlow<app.claudia.core.UpdateCheck.Release?>(null)
    /** Neuere Version auf GitHub (null = keine bekannt / Hinweis geschlossen). */
    val update: StateFlow<app.claudia.core.UpdateCheck.Release?> = _update

    /** Einmal beim Start, asynchron und still: nur bei einer neueren Version erscheint ein Hinweis. */
    fun checkForUpdate(current: String = app.claudia.AppVersion.NAME): Job? {
        val url = app.claudia.core.UpdateCheck.url(config) ?: return null
        return scope.launch(kotlinx.coroutines.Dispatchers.IO) { _update.value = app.claudia.core.UpdateCheck.check(http, url, current) }
    }
    fun dismissUpdate() { _update.value = null }

    /** „Jetzt nach Updates suchen“: Prüfung im Hintergrund-Thread; neuere Version → zusätzlich der Hinweis über dem Gespräch. */
    suspend fun checkUpdateNow(current: String = app.claudia.AppVersion.NAME): app.claudia.core.UpdateCheck.Status =
        withContext(Dispatchers.IO) { app.claudia.core.UpdateCheck.status(http, app.claudia.core.UpdateCheck.url(config), current) }
            .also { if (it is app.claudia.core.UpdateCheck.Status.Available) _update.value = it.release }

    // ------------------------------------------------------------------ Anhänge (Drag & Drop, Büroklammer)

    /** Für die nächste Nachricht im angezeigten Tab angehängte Dateien (Chips über dem Eingabefeld). */
    val attachments: StateFlow<List<app.claudia.agent.Attachment>> = ActiveFlow(_active) { it.attachments }
    internal val _attachments get() = _active.value.attachments

    /** Dateien anhängen; Rückgabe: Fehlermeldungen (nicht unterstützt, zu groß, zu viele). Doppelte werden ignoriert. */
    fun attach(files: List<File>): List<String> = attachImpl(files)
    fun detach(path: String) { _attachments.value = _attachments.value.filter { it.path != path } }

    /**
     * Nachricht samt Anhängen senden; die Anhänge werden nur bei erfolgreichem Start geleert. `/name [zusatz]` lädt die
     * Vorlage eines eigenen Befehls, `/help` zeigt alle Befehle; true = Eingabe verarbeitet (Feld leeren).
     */
    fun sendWithAttachments(prompt: String): Boolean = sendWithAttachmentsImpl(prompt)

    // ------------------------------------------------------------------ Prompt-Warteschlange („Anhängen“)

    /**
     * [prompt] samt vorgemerkten Anhängen ans Ende der Warteschlange von [session] stellen; ist der Tab frei und die
     * Warteschlange nicht angehalten, startet er sofort. true = Eingabe verarbeitet (Feld leeren).
     */
    @Synchronized fun enqueue(prompt: String, session: ChatSession? = null): Boolean = enqueueImpl(prompt, session)

    /** Ersten Eintrag senden, wenn der Tab frei ist; er verlässt die Warteschlange nur, wenn der Lauf wirklich startet. */
    @Synchronized internal fun startNextQueued(s: ChatSession) = startNextQueuedImpl(s)

    /** Einen Eintrag aus der Warteschlange nehmen. */
    @Synchronized fun removeQueued(s: ChatSession, id: Long) { dropQueued(s, id); saveTabs() }

    /** Warteschlange leeren. */
    @Synchronized fun clearQueue(s: ChatSession) { s.queue.value = emptyList(); s.queuePaused.value = false; saveTabs() }

    /** Angehaltene Warteschlange wieder freigeben. */
    @Synchronized fun resumeQueue(s: ChatSession) { s.queuePaused.value = false; startNextQueued(s); saveTabs() }

    // ------------------------------------------------------------------ Eigene Nachricht bearbeiten & neu senden

    /**
     * „Nachricht bearbeiten & ab hier neu senden“: merkt die Nachricht [seq] des angezeigten Tabs vor und liefert ihren Text fürs
     * Eingabefeld (null = nicht möglich: Tab beschäftigt oder keine eigene Nachricht). Verändert den Verlauf noch nicht.
     */
    fun beginEdit(seq: Long): String? = beginEditImpl(seq)

    /** Bearbeitungsmodus beenden; der Verlauf bleibt unverändert. */
    fun cancelEdit() { _active.value.editingSeq.value = null }

    /**
     * Verlauf ab Nachricht [seq] entfernen (diese und alle folgenden) und den Gesprächskontext des Tabs entsprechend kürzen.
     * Beim Claude-CLI-Backend gibt es keine eigene Sitzung: es bekommt den Kontext bei jedem Aufruf aus diesem Gespräch – mit
     * dem Kürzen trägt es also auch keinen alten Ballast mehr mit.
     */
    fun truncateFrom(tab: ChatSession, seq: Long) = truncateFromImpl(tab, seq)

    // ------------------------------------------------------------------ Teilaufträge von Schwester-Instanzen

    /** Teilauftrag annehmen (nur wenn frei); läuft sichtbar im eigenen Gespräch, schreibende Aktionen bestätigt der Mensch hier. */
    fun acceptDelegated(task: String, from: String, chain: List<String>, model: String? = null): DelegatedTask =
        acceptDelegatedImpl(task, from, chain, model)

    /** Stand eines Teilauftrags; wartet bis zu [waitMs], solange er läuft. */
    fun delegatedResult(id: String, waitMs: Long): DelegatedTask? = delegatedResultImpl(id, waitMs)

    /** Hintergrundjob fertig: im Verlauf melden und (wenn gewünscht) den Agenten auswerten lassen. */
    internal fun jobDone(j: JobManager.BgJob) = jobDoneImpl(j)

    /**
     * Abbrechen / Esc: laufenden Agenten-Job hart abbrechen (`job.cancel()` → laufende HTTP-Anfrage per `cancel(true)` bzw.
     * Interrupt verworfen, Prozesse per `destroyForcibly()` beendet). Reagiert der Lauf trotzdem nicht binnen
     * [STOP_GRACE_MS] (z. B. hängender Anbieter), wird er abgekoppelt und die Oberfläche sofort wieder freigegeben.
     */
    fun stop(reason: String = "abgebrochen", session: ChatSession? = null) {
        val s = session ?: _active.value
        s.pending.value?.second?.complete(false)
        val j = s.job ?: return
        if (!j.isActive) return
        val gen = s.runGen.get()
        // 1. sofort: Lauf abkoppeln und Oberfläche freigeben (< 0,1 s) – der Lauf darf danach nichts mehr verändern
        if (!s.runGen.compareAndSet(gen, gen + 1)) return
        // 2. hart abbrechen: laufende HTTP-Anfrage verwerfen (future.cancel(true) / Interrupt), Prozesse destroyForcibly()
        j.cancel()
        s.history.add(HistoryEvent.Kind.SYSTEM, tr("Abgebrochen."))
        s.runResult?.invoke(null, reason)
        finishRun(s, ok = false)
        // 3. Hinweis, falls ein Anbieter-Aufruf selbst darauf nicht reagiert (der nächste Auftrag wartet höchstens STOP_GRACE_MS)
        scope.launch {
            if (kotlinx.coroutines.withTimeoutOrNull(STOP_GRACE_MS) { j.join() } == null)
                s.history.add(HistoryEvent.Kind.SYSTEM, tr("Abgebrochen – der Anbieter reagiert nicht, die Anfrage wurde verworfen."))
        }
    }

    /** [ok] = regulär beendet; nach Stopp oder Fehler wird die Warteschlange angehalten statt abgearbeitet. */
    @Synchronized internal fun finishRun(s: ChatSession, ok: Boolean) = finishRunImpl(s, ok)

    /** Freigabe beantworten; [forTask] = gleichartige Aktionen bis zum Ende der Aufgabe ohne weitere Rückfrage. */
    fun answer(allow: Boolean, forTask: Boolean = false, session: ChatSession = _active.value) {
        val p = session.pending.value ?: return
        if (allow && forTask && p.first.grantable) session.agent.grant(p.first.grants)
        p.second.complete(allow)
    }

    /** Erste Verlaufsnummer des aktuellen Gesprächs: „Neu“ leert die Anzeige, der Verlauf (MCP) bleibt erhalten. */
    val chatFrom: StateFlow<Long> = ActiveFlow(_active) { it.chatFrom }
    /** Nachricht des angezeigten Tabs, die gerade bearbeitet wird (null = keine). */
    val editingSeq: StateFlow<Long?> = ActiveFlow(_active) { it.editingSeq }

    /** Laufende Sitzung des angezeigten Tabs ins Archiv (search_history); danach nicht doppelt. */
    @Synchronized fun archiveSession(): File? = archiveTab(_active.value, clear = true)

    /** Noch nicht archivierten Teil eines Tab-Gesprächs ins Archiv; [clear] = Gesprächskontext danach leeren. */
    @Synchronized internal fun archiveTab(s: ChatSession, clear: Boolean): File? = archiveTabImpl(s, clear)

    /** Chat leeren: Anzeige und Gesprächskontext zurücksetzen, ohne die Sitzung ins Archiv zu legen. */
    fun clearChat() { val s = _active.value; if (!s.busy.value) { s.agent.reset(); s.changedFiles.value = emptySet(); s.routedModel.value = null; s.chatFrom.value = s.history.nextSeq; s.history.add(HistoryEvent.Kind.SYSTEM, tr("Chat geleert")); saveTabs() } }

    /** Einstellungen zeichnen gerade ein Kürzel auf – globale Kürzel ruhen so lange. */
    @Volatile var shortcutRecording = false
    /** Tastenkürzel (`shortcuts.json`). */
    val shortcuts = ShortcutManager(File(config.dir, "shortcuts.json"))
    private val _modelMenu = MutableStateFlow(false)
    /** Modell-Auswahl oben geöffnet (per Kürzel oder Klick). */
    val modelMenu: StateFlow<Boolean> = _modelMenu
    fun setModelMenu(open: Boolean) { _modelMenu.value = open }
    fun toggleModelMenu() { _modelMenu.value = !_modelMenu.value }
    private val _focusInput = MutableStateFlow(0)
    /** Zähler – jede Erhöhung fokussiert das Eingabefeld. */
    val focusInput: StateFlow<Int> = _focusInput
    fun requestInputFocus() { _focusInput.value++ }
    /** Aktuelles Gespräch als Text (wie „Gesamten Chat kopieren“). */
    fun chatEvents(): List<HistoryEvent> = _active.value.let { s -> s.history.events.value.filter { it.seq >= s.chatFrom.value } }

    fun newChat() {
        val s = _active.value
        if (s.busy.value) return
        archiveSession(); s.agent.reset(); s.changedFiles.value = emptySet(); s.routedModel.value = null; s.chatFrom.value = s.history.nextSeq; s.history.add(HistoryEvent.Kind.SYSTEM, tr("Neues Gespräch"))
        s.autoTitle = true; s.title.value = "Chat"; saveTabs()
    }

    fun systemPrompt(): String = systemPromptImpl()

    /** Der vorangestellte Rufname zählt bei MeshCore zur Höchstlänge. */
    internal fun meshcoreHint(): String =
        MESHCORE_HINT.replace("120", (120 - app.claudia.core.CloneDisplayName.sign(displayName, "").length).toString())

    /**
     * Steckbrief je verbundenem Klon für den Mutter-Prompt: instance_id, Anzeigename, Hostname, Status, Standard-Modell und
     * verfügbare Modelle (gekürzt), dazu die Regeln für Modellwahl und Reconnect.
     */
    fun peerProfiles(): String = peerProfilesImpl()

    /**
     * Strikter Ausführungs-Prompt für Teilaufträge (`delegate_task`) – steht VOR dem normalen Prompt und hat Vorrang:
     * nur der delegierte Auftrag, auf diesem Host, mit lokalen Werkzeugen, ohne Gegenfragen, kurz und im geforderten Format.
     */
    fun delegatedPrompt(): String = DELEGATED_PROMPT.replace("{host}", app.claudia.peer.LanDiscovery.hostname()).replace("{id}", instances.selfId)
        .replace("{headless}", if (gui) "" else "Du läufst headless: Schreibende oder kritische Aktionen werden ohne Mensch abgelehnt – " +
            "versuche sie nicht zu umgehen, sondern nenne im Ergebnis, was nicht ging.")

    // ------------------------------------------------------------------ Reviews (externe Hinweise über MCP)

    fun addReview(text: String, severity: String, file: String?, line: Int?): Review {
        val r = Review(System.currentTimeMillis(), Redact.text(text.trim()), severity, file, line)
        _reviews.update { (it + r).takeLast(200) }
        history.add(HistoryEvent.Kind.REVIEW, r.text, file = file, severity = severity)
        return r
    }

    fun dismissReview(r: Review) = _reviews.update { it - r }

    // ------------------------------------------------------------------ MCP-Server-Werkzeuge (für Claude Code)

    fun servedTools(): List<ServedTool> = baseTools().filter { !lock.active || it.name != "claudia_hello" } + adminTools() + modelTools() + scheduleTools() + cloneTaskTools()

    /** Hilfsbefehle der Server-Verwaltung (systemctl, journalctl, ss, ps); Tests ersetzen ihn. */
    @Volatile var adminShell: app.claudia.peer.AdminShell = app.claudia.peer.AdminShell.PROCESS
    /** Fern-Neustart angefordert (`clone_control` restart): Headless startet neu (systemd: Exit 75 → Neustart). */
    @Volatile var onRemoteRestart: () -> Unit = { history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Neustart angefordert")) }

    /** Fern-Abschaltung angefordert (`clone_shutdown`): Headless beendet den Prozess, die Oberfläche das Fenster. */
    @Volatile var onRemoteShutdown: () -> Unit = { history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Abschaltung angefordert")) }

    /**
     * Abgesicherter Klon: mit dem eincompilierten Schlüssel ist alles direkt erlaubt (der Aufrufer hat ihn ja). Sonst
     * (normale CLAUDiA, Bearer-Token oder Team-Token) fragt die Freigabe den Menschen; headless ohne Mensch → abgelehnt.
     */
    internal fun adminAllowed(req: ConfirmRequest): Boolean = lock.active || headlessAdminFree(req) || kotlinx.coroutines.runBlocking { gate.confirm(req) }

    /**
     * `--headless` (claudia-headless, Server-Klon): die Verwaltungs-Werkzeuge der Admin-Tabs (Dienste, Logs, Datei lesen,
     * Modell, Anbieter-Keys) laufen ohne GUI-Rückfrage – sonst wären sie ohne Mensch immer „abgelehnt“. Shell-Befehle,
     * Dateien schreiben, Neustart und Abschalten bleiben gesperrt. Abschaltbar mit `headless_admin=off`.
     */
    private fun headlessAdminFree(req: ConfirmRequest): Boolean =
        !gui && config["headless_admin"] != "off" && req.tool in HEADLESS_ADMIN_TOOLS &&
            true.also { history.add(HistoryEvent.Kind.SYSTEM, tr("Headless: „{0}“ freigegeben (Admin-Werkzeug)", req.summary)) }

    /** `get_clone_status`: echter Live-Zustand – Version, Laufzeit, LLM und alle Nachrichtenkanäle samt Protokoll. */
    fun cloneDiagnosisJson(now: Long = System.currentTimeMillis()): JSONObject = cloneDiagnosisJsonImpl(now)

    /** Rufname auf dem Klon geändert: auch in den Bau-Angaben merken, sonst käme beim Bearbeiten oder Neustart der alte zurück. */
    fun cloneRenamed(url: String, name: String) {
        val c = secureClones.list.value.firstOrNull { it.url == url } ?: return
        val spec = c.spec ?: return
        secureClones.add(c.copy(spec = spec.copy(handover = spec.handover.copy(displayName = if (name == c.name) "" else name))))
    }

    /** Antwort von `clone_status`. */
    fun cloneStatusJson(now: Long = System.currentTimeMillis()): JSONObject = cloneStatusJsonImpl(now)

    // ---- Admin-Layer (großes Overlay für einen Klon) und Fern-Aufrufe
    data class AdminTarget(val name: String, val url: String)
    private val _admin = MutableStateFlow<AdminTarget?>(null)
    /** Gerade geöffnetes Admin-Overlay (null = zu). */
    val admin: StateFlow<AdminTarget?> = _admin
    fun openAdmin(e: app.claudia.peer.CloneEntry) { _overlayHost.value = focusedWindow; _admin.value = AdminTarget(e.name, e.url) }
    fun closeAdmin() { _admin.value = null }

    /**
     * LLM des Klons im Admin-Overlay: aktives Modell ([active]), Ergebnis des Antwort-Checks ([check]: `ok`, `ms` bzw.
     * `error`) und alle Modelle des Klons. Solange das Overlay zu einem verbundenen Klon offen ist, steuert die
     * Hauptauswahl oben dieses Modell ([setCloneModel]); ohne Overlay bzw. Verbindung ist der Wert null.
     */
    data class CloneLlm(val peerId: String, val active: JSONObject? = null, val models: List<JSONObject> = emptyList(),
        val check: JSONObject? = null, val loaded: Boolean = false, val error: String? = null)
    internal val _cloneLlm = MutableStateFlow<CloneLlm?>(null)
    val cloneLlm: StateFlow<CloneLlm?> = _cloneLlm

    init {
        // Klon-LLM laden, sobald das Overlay offen und der Klon verbunden ist – und neu, wenn der Klon wechselt
        scope.launch {
            combine(_admin, peers.peers) { a, ps -> a?.let { t -> ps.firstOrNull { it.url == t.url }?.id } }
                .distinctUntilChanged()
                .collect { id ->
                    // beim Wechsel sofort leer (kein Befehl landet am alten Klon), dann laden
                    _cloneLlm.value = id?.let { CloneLlm(it) }
                    if (id != null) loadCloneLlm(id)
                }
        }
    }

    /** Klon-LLM neu laden (z. B. nach Schlüsseländerungen auf dem Klon). */
    fun reloadCloneLlm() { _cloneLlm.value?.let { c -> scope.launch { loadCloneLlm(c.peerId) } } }

    /** Hauptauswahl im Klon-Modus: [m] als aktives Modell des Klons setzen (`clone_set_model`), danach neu laden. */
    fun setCloneModel(m: LlmModel) = setCloneModelImpl(m)
    /**
     * Anbieter-Keys dieser Mutter für die Übernahme auf einen Klon: Hugging Face, OpenRouter, Groq, Mistral (Konfiguration,
     * sonst Umgebungsvariable) und eigene Endpunkte (mit URL und Modell). Nur für [pushKeysToClone] – nie angezeigt.
     */
    internal fun motherProviderKeys(env: (String) -> String? = System::getenv): List<JSONObject> = motherProviderKeysImpl(env)

    /**
     * 1-Klick „Keys & Modell von Mutter übernehmen“ (Admin-Tab 4): alle Keys per `clone_set_provider_key` auf den Klon,
     * dann Klon-Modelle neu laden und optional das aktuelle Modell der Mutter dort setzen. Ergebnis ohne Keys.
     */
    suspend fun pushKeysToClone(peerId: String, setModel: Boolean = true): JSONObject = pushKeysToCloneImpl(peerId, setModel)

    internal fun cloneError(e: Throwable): String = (e.message ?: e.javaClass.simpleName).take(300)
    /** Klon hat die Schreibaktion abgelehnt (keine Freigabe / schreibgeschützt). */
    internal fun cloneRefused(e: Throwable): Boolean = (e.message ?: "").let { it.contains("abgelehnt") || it.contains("keine Freigabe") || it.contains("HTTP 403") }

    /** Beliebiges Admin-Werkzeug eines verbundenen Klons aufrufen. */
    suspend fun cloneCall(peerId: String, tool: String, args: JSONObject = JSONObject(), timeoutMs: Long = 60_000): JSONObject =
        cloneCallImpl(peerId, tool, args, timeoutMs)

    /** Remote-Datei im großen Editor-Layer öffnen; Fehler als Exception. */
    suspend fun openRemoteFile(peerId: String, path: String) = openRemoteFileImpl(peerId, path)

    /** Remote-Datei aus dem Editor zurückspeichern → Fehler (leer = gespeichert, Layer zu). */
    suspend fun saveRemoteFile(text: String): List<String> = saveRemoteFileImpl(text)

    // ---- Fern-Administration verbundener Klone (Buttons in der Klon-Karte)
    suspend fun cloneStatus(peerId: String): JSONObject = cloneCall(peerId, app.claudia.peer.CloneAdmin.STATUS)
    suspend fun cloneExec(peerId: String, command: String, timeoutS: Long = app.claudia.peer.CloneAdmin.DEFAULT_TIMEOUT_S): JSONObject {
        history.add(HistoryEvent.Kind.SYSTEM, tr("Befehl an Klon {0}: {1}", peerId, command))
        return cloneCall(peerId, app.claudia.peer.CloneAdmin.EXEC, JSONObject().put("command", command).put("timeout_seconds", timeoutS), (timeoutS + 15) * 1000)
    }
    suspend fun cloneShutdown(peerId: String): JSONObject = cloneShutdownImpl(peerId)

    /** Modell-Werkzeuge jedes Klons: aktives LLM + verfügbare Modelle sehen und aus der Ferne umschalten. */
    /** `clone_get_provider_status`: Anbieter → gesetzt?, Herkunft (ohne Key), Modellzahl; eigene Endpunkte einzeln. */
    fun providerStatusJson(): JSONObject = providerStatusJsonImpl()

    /** Anbieter-ID aus der Fernverwaltung prüfen: Kleinbuchstaben, Ziffern, `-` (z. B. `hugging-face`). */
    internal fun providerSlug(id: String): String = id.trim().lowercase().also { require(Regex("^[a-z0-9][a-z0-9-]{0,63}$").matches(it)) { "providerId ungültig: $id" } }

    fun statusJson(): JSONObject = statusJsonImpl()
}
/** Hinweis auf Schwester-Instanzen. */
/** Lokale Ports, die Mutter nach verschobenen Klonen absucht: 47920..47929 Mutter/Schwestern, 47930..47949 lokale Klone. */
val CLONE_SCAN_PORTS = 47920..47949
/** Offene Chat-Tabs (Titel, Ordner, Modell, sichtbares Gespräch) – über Neustarts hinweg. */
const val TABS_FILE = "tabs.json"
const val MAX_TABS = 12
/** Tab des laufenden Auftrags (im Coroutine-Kontext eines Laufs gesetzt, siehe [Claudia.current]). */
internal val CURRENT_SESSION = ThreadLocal<ChatSession?>()
const val PROBE_TIMEOUT_MS = 1500L
/** System-Eigenschaft: Tunnel-Suche auf eigene Kindprozesse begrenzen (nur Tests). */
const val TUNNELS_CHILDREN_ONLY = "claudia.tunnels.childrenOnly"

/** Schlüssel in `config.properties`: `false` = Werkzeuge global aus (v0.9.38). */
const val TOOLS_KEY = "tools_enabled"
internal fun isLoopback(host: String) = host == "127.0.0.1" || host == "localhost" || host == "::1"

const val MOTHER_ONLY = "Nur die aktive Mutter-Instanz hat Admin-Rechte"
/** Hinweis, wenn ein Klon ein neueres Admin-Werkzeug noch nicht kennt. */
const val OUTDATED_CLONE = "Dieser Klon nutzt eine ältere Build-Version – bitte Klon neu bauen/aktualisieren"

/** „Unbekanntes Werkzeug“ / „Methode nicht unterstützt“ vom Klon = älterer Build. */
fun outdated(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { t ->
    val m = t.message.orEmpty(); m.contains("Unbekanntes Werkzeug") || m.contains("Methode nicht unterstützt") || m.contains("Unknown tool", true)
}

/** Auf `--headless`-Instanzen ohne Rückfrage freigegebene Admin-Werkzeuge (Freigabe-Kennungen der ConfirmRequests). */
const val SCHEDULE_LIST = "clone_list_schedules"
const val SCHEDULE_SAVE = "clone_save_schedule"
const val SCHEDULE_DELETE = "clone_delete_schedule"

val HEADLESS_ADMIN_TOOLS = setOf(app.claudia.channel.CloneChannelAdmin.UPDATE_CONFIG, "clone_services", "clone_logs", "clone_read_file", "clone_set_model", SCHEDULE_SAVE, SCHEDULE_DELETE,
    app.claudia.peer.CloneTasks.ADD, app.claudia.peer.CloneTasks.UPDATE, app.claudia.peer.CloneTasks.REMOVE,
    app.claudia.peer.CloneAdmin.SET_PROVIDER_KEY, app.claudia.peer.CloneAdmin.DELETE_PROVIDER_KEY)

/** Desktop-Hinweis über `notify-send` (Linux); fehlt es, passiert nichts. */
fun desktopNotifySend(title: String, body: String) {
    val bin = listOf("/usr/bin/notify-send", "/bin/notify-send").firstOrNull { File(it).canExecute() } ?: return
    ProcessBuilder(bin, "-a", "CLAUDiA", title, body).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
}
