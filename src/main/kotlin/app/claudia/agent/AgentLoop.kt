package app.claudia.agent

import app.claudia.i18n.tr
import app.claudia.llm.ChatBackend
import app.claudia.llm.LlmModel
import app.claudia.llm.FileEdit
import app.claudia.llm.TextToolCalls
import app.claudia.llm.ToolEvent
import app.claudia.llm.ToolStream
import app.claudia.tools.ConfirmationGate
import app.claudia.tools.Forbidden
import app.claudia.tools.ToolOutput
import app.claudia.tools.ToolRegistry
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/**
 * Arbeitsschleife: Prompt → Modell → (Werkzeugaufrufe → Ergebnisse → Modell)* → Antwort.
 * Jeder Werkzeugaufruf geht vorher durch [Tool.confirmation] und ggf. den [ConfirmationGate] (Mensch).
 * Abgelehnte oder gesperrte Aufrufe bekommt das Modell als Ergebnis zurück, damit es umplanen kann.
 */
class AgentLoop(
    private val llm: ChatBackend,
    private val tools: ToolRegistry,
    private val gate: ConfirmationGate,
    private val history: History,
    private val systemPrompt: () -> String,
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
    /** Nachrichten im Volltext je Anfrage (gleitendes Fenster, ältere → Rolling Summary); siehe [ContextWindow]. */
    private val window: Int = ContextWindow.WINDOW,
    /** Schritt-Limit zur Laufzeit (Einstellungen → Sicherheit); null = [maxSteps]. */
    private val steps: (() -> Int)? = null,
    /** Live-Aktivität für den Ticker über der Eingabe (`▸ Lese …`); null = fertig. */
    private val onActivity: (String?) -> Unit = {},
    /** Zeitlimit je Modell-Anfrage (ms); null = das des Anbieters. Teilaufträge eines Klons setzen hier ein kurzes Limit. */
    private val requestTimeoutMs: () -> Long? = { null },
    /** Lokal-Router: Modell für eine Stufe (null = nicht konfiguriert → gewähltes Modell bleibt). */
    private val routed: ((app.claudia.llm.RouterSlot) -> LlmModel?)? = null,
    /** Lokal-Router: Ziel, wenn die fällige Stufe leer ist (null = Router aus → gewähltes Modell). */
    private val routerDefault: () -> LlmModel? = { null },
    /** Meldet vor jeder Modell-Anfrage, welches Modell sie bekommt. */
    private val onStepModel: (LlmModel) -> Unit = {},
    /** false = reiner Chat (v0.9.38): kein `tools`-Schema an die API, keine Werkzeugaufrufe. */
    private val toolsAllowed: () -> Boolean = { true },
    /** Pausen (ms) vor den Neuversuchen bei vorübergehenden Fehlern; leer = keine Neuversuche. */
    private val retryDelaysMs: () -> List<Long> = { emptyList() },
    /** Ein Datei-Werkzeug hat diese Datei geschrieben. */
    private val onFileChanged: (String) -> Unit = {},
    /** Beginnt die Beobachtung des Arbeitsordners vor einem Shell-Befehl oder CLI-Lauf; das Ergebnis beendet sie. */
    private val watchFiles: () -> (() -> Unit) = { {} },
    /** Antworten als Datenstrom anfordern, damit [onTool] entstehende Dateien schon während der Antwort meldet? */
    private val streamTools: () -> Boolean = { false },
    /**
     * Dasselbe für CLI-Programme. Ihr ganzer Auftrag ist eine einzige Anfrage: würde hier erst auf ein offenes Code-Fenster
     * gewartet, bliebe ein während des Laufs geöffnetes bis zum Ende leer.
     */
    private val streamCli: () -> Boolean = { false },
    /** Schreibende Datei-Aufrufe dieses Tabs (Live-Anzeige im Code-Fenster). */
    private val onTool: (ToolEvent) -> Unit = {},
) {
    private val signals = app.claudia.llm.RouterSignals()
    /** Gesperrte/abgelehnte Aufrufe dieses Auftrags (Signatur → Anzahl) für die Schleifenbremse. */
    private val blockedCalls = HashMap<String, Int>()
    /** Letzter Werkzeugaufruf (Name + normalisierte Parameter) und wie oft er unmittelbar hintereinander kam. */
    private var lastCall: String? = null
    private var lastCallRepeats = 0

    companion object {
        /** Derselbe blockierte Aufruf höchstens so oft – dann bricht der Agent mit Begründung ab (statt bis zum Schritt-Limit). */
        const val MAX_SAME_BLOCK = 2
        /** Exakt gleicher Aufruf direkt nacheinander: der 2. wird nicht ausgeführt (Hinweis), der 3. beendet die Schleife. */
        const val MAX_SAME_CALL = 3
        const val REPEAT_HINT = "Hinweis: Exakt dieser Tool-Aufruf wurde gerade bereits ausgeführt. Nutze das vorhandene Ergebnis oder search_in_files."

        /** Werkzeugname + Parameter in fester Form (Schlüssel sortiert, Texte getrimmt), damit Umordnen/Leerraum nichts verschleiert. */
        fun callSignature(name: String, args: JSONObject): String = name + "\u0000" + normalize(args)

        private fun normalize(v: Any?): String = when (v) {
            is JSONObject -> v.keySet().sorted().joinToString(",", "{", "}") { k -> JSONObject.quote(k) + ":" + normalize(v.opt(k)) }
            is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { normalize(v.opt(it)) }
            is String -> JSONObject.quote(v.trim())
            else -> JSONObject.wrap(v)?.toString() ?: "null"
        }
        /** Anfänge von Werkzeug-Ergebnissen, die eine Sperre/Ablehnung bedeuten (siehe [execute]). */
        val BLOCKED = listOf("GESPERRT:", "Vom Nutzer abgelehnt:")

        /** Modell-Runden je Nutzerauftrag – genug auch für größere Umbauten mit vielen Lese-/Bau-/Testschritten. */
        const val DEFAULT_MAX_STEPS = 80
        /** Wählbare Schritt-Limits in den Einstellungen. */
        val STEP_CHOICES = listOf(30, 50, 80, 120, 200)

        /** Kurzer Live-Text zu einem Werkzeugaufruf, z. B. `▸ Lese src/Main.kt`, `▸ Führe aus ./gradlew test`. */
        fun activityText(tool: String, args: JSONObject): String {
            fun a(vararg k: String) = k.firstNotNullOfOrNull { args.optString(it).takeIf { v -> v.isNotBlank() } }?.replace(Regex("\\s+"), " ")?.take(70) ?: ""
            val verb = when {
                tool in setOf("read_file", "list_dir", "search_files", "search_history") || tool.startsWith("git_") -> tr("Lese") + " " + a("path", "query", "pattern", "args")
                tool == "fetch_url" -> tr("Lese") + " " + a("url")
                tool in setOf("write_file", "edit_file") -> tr("Bearbeite") + " " + a("path")
                tool in setOf("run_shell", "analyze") -> tr("Führe aus") + " " + a("command", "code")
                tool == "delegate_task" -> tr("Delegiere an Klon") + " " + a("peer", "peer_id", "instance_id")
                tool == "delegate_result" -> tr("Hole Ergebnis von Klon") + " " + a("peer", "peer_id")
                tool.startsWith("mcp_") -> tr("MCP") + " " + listOf(a("server"), a("tool")).filter { it.isNotEmpty() }.joinToString(" → ")
                tool.startsWith("clone_") -> tr("Klon-Verwaltung") + " " + a("peer_id", "peer")
                else -> tool
            }
            return "▸ " + verb.trim() + " …"
        }

        /**
         * Verbindlicher Coding-Workflow für den System-Prompt: Programmieraufgaben werden im Arbeitsordner umgesetzt, gebaut
         * und getestet – nicht nur im Chat beschrieben.
         */
        val CODING_WORKFLOW = """
            CODING-WORKFLOW – verbindlich bei jeder Programmieraufgabe (Code schreiben, ändern, reparieren, refaktorieren):
            Setze die Aufgabe IMMER direkt im Arbeitsordner um – beschreibe sie nicht nur im Chat.
            1. Inspizieren: Verschaffe dir zuerst selbst einen Überblick über die relevanten Dateien (list_dir, search_files,
               read_file). Rate nie Dateiinhalte, Pfade oder APIs – lies sie nach.
            2. Umsetzen: Schreibe Änderungen direkt mit edit_file (bestehende Dateien, old_text exakt inkl. Einrückung aus
               read_file übernehmen) oder write_file (neue Dateien). Kopiere NIEMALS nur Code-Blöcke in den Chat, wenn eine
               Datei entstehen oder sich ändern soll.
            3. Bauen & testen: Danach IMMER selbstständig bauen und testen mit run_shell und dem passenden Befehl des Projekts
               (z. B. ./gradlew test, pytest, npm test, cargo test, go test ./..., make test, mvn test). Schlägt etwas fehl,
               lies die Fehlermeldung, korrigiere die Ursache und führe Build/Tests erneut aus – in einer Schleife, bis Build und
               Tests grün sind. Schlägt edit_file fehl, die Datei an den genannten Zeilen neu lesen und mit exaktem Text erneut
               versuchen. Gibt es keine Tests, prüfe die Änderung anders (kompilieren, Programm kurz ausführen).
            4. Abschluss: Erst ganz am Ende antwortest du – knapp: geänderte/neue Dateien und das Ergebnis von Build und Tests
               (ehrlich, inkl. was noch fehlschlägt). Keine Zwischenberichte und keine Rückfragen, solange du selbst weiterkommst.
        """.trimIndent()
    }

    /** Gesprächsverlauf im OpenAI-Format (ohne System-Prompt). */
    val conversation = mutableListOf<JSONObject>()

    /** Für die laufende Aufgabe (einen Prompt) erteilte Freigaben – werden bei jedem neuen Prompt verworfen. */
    private val taskGrants = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun grant(keys: Collection<String>) { taskGrants += keys }
    fun grantedForTask(): Set<String> = taskGrants.toSet()

    fun reset() { conversation.clear(); taskGrants.clear() }

    /**
     * Kürzt das Gespräch so, dass die letzten [userMessages] Nutzer-Nachrichten samt allem danach wegfallen (Nachricht bearbeiten
     * & neu senden). Gezählt wird von hinten, damit bereits geleerte Gespräche ("Neu") die Zuordnung nicht stören.
     * Liefert die neue Länge.
     */
    fun truncateLastUserMessages(userMessages: Int): Int {
        if (userMessages <= 0) return conversation.size
        var left = userMessages
        var cut = conversation.size
        for (i in conversation.indices.reversed()) {
            if (conversation[i].optString("role") == "user" && --left == 0) { cut = i; break }
        }
        if (left > 0) cut = 0          // mehr Nachrichten als im Gespräch (z. B. nach "Neu"): alles ab dem Anfang
        while (conversation.size > cut) conversation.removeAt(conversation.size - 1)
        taskGrants.clear()
        return conversation.size
    }

    suspend fun run(prompt: String, model: LlmModel, onChange: () -> Unit = {}, attachments: List<Attachment> = emptyList(),
                    /** Text der Chat-Blase, falls er vom Auftrag an das Modell abweicht (Nachrichtenkanäle). */
                    shown: String = prompt): String {
        history.add(HistoryEvent.Kind.PROMPT, if (attachments.isEmpty()) shown else (shown.trim() + "\n📎 " + attachments.joinToString { it.name }).trim())
        taskGrants.clear(); blockedCalls.clear(); signals.reset(); lastCall = null; lastCallRepeats = 0
        conversation += Attachments.userMessage(prompt, attachments)
        onChange()
        // Hinweis einmal je Auftrag, sobald das Modell, das die Anfrage wirklich bekommt, keine Bilder verarbeiten kann
        var unsent = attachments.filter { it.isImage }
        fun noteImages(target: LlmModel) {
            if (target.vision || unsent.isEmpty()) return
            history.add(HistoryEvent.Kind.SYSTEM, tr("Bilder nicht übertragen: {0} kann keine Bilder verarbeiten – für Bilder ein Modell mit „Vision“ wählen ({1}).",
                target.id, unsent.joinToString { it.name }))
            unsent = emptyList()
            onChange()
        }
        val limit = steps?.invoke()?.coerceAtLeast(1) ?: maxSteps
        try {
        repeat(limit) { step ->
            coroutineContext.ensureActive()
            onActivity("▸ " + tr("Denke nach") + " … (" + tr("Schritt {0}/{1}", step + 1, limit) + ")")
            val stepModel = routed?.invoke(app.claudia.llm.LocalRouter.choose(signals)) ?: routerDefault() ?: model
            onStepModel(stepModel)
            val system = JSONObject().put("role", "system").put("content", systemPrompt())
            val toolsOn = toolsAllowed()
            // ohne Werkzeuge auch frühere Werkzeug-Runden nicht mitschicken (spart Tokens, manche APIs verlangen sonst `tools`)
            val context = ContextWindow.build(conversation, window).let { if (toolsOn) it else withoutToolTurns(it) }
            // Bilder richten sich nach dem Modell, das die Anfrage bekommt (Router-Stufe), nicht nach dem Modell des Tabs
            fun messagesFor(target: LlmModel): List<JSONObject> {
                noteImages(target)
                return listOf(system) + Attachments.wire(context, target.vision, target.id)
            }
            val msgs = messagesFor(stepModel)
            val schemas = if (toolsOn && stepModel.tools) tools.schemas() else JSONArray()
            // bei 429 mit belegter Eskalationsstufe sofort eskalieren statt abzuwarten
            val escalates = routed?.invoke(app.claudia.llm.RouterSlot.ESCALATION)?.let { it.key != stepModel.key } == true
            val reply = try { completeRetrying(stepModel, msgs, schemas, skip429 = escalates) } catch (e: app.claudia.llm.LlmException) {
                val esc = routed?.invoke(app.claudia.llm.RouterSlot.ESCALATION)
                if (e.status != 429 || esc == null || esc.key == stepModel.key) throw e
                signals.rateLimited = true
                onStepModel(esc)
                completeRetrying(esc, messagesFor(esc), if (toolsOn && esc.tools) tools.schemas() else JSONArray(), skip429 = false)
            }.let { r ->
                // Kleine lokale Modelle schreiben Werkzeugaufrufe oft als JSON in den Text → wie echte tool_calls behandeln
                // (nicht bei der claude CLI: die führt ihre Werkzeuge selbst aus)
                if (r.toolCalls.isNotEmpty() || stepModel.cli || !toolsOn) r
                else TextToolCalls.parse(r.content, tools.all.map { it.name }.toSet()).takeIf { it.isNotEmpty() }
                    ?.let { calls -> r.copy(toolCalls = calls) } ?: r
            }
            val assistant = JSONObject().put("role", "assistant").put("content", reply.content ?: "")
            if (reply.toolCalls.isNotEmpty()) assistant.put("tool_calls", JSONArray(reply.toolCalls.map { c ->
                JSONObject().put("id", c.id).put("type", "function").put("function", JSONObject().put("name", c.name).put("arguments", c.arguments.toString()))
            }))
            conversation += assistant
            if (reply.toolCalls.isEmpty()) {
                val text = reply.content?.trim().orEmpty().ifEmpty { "(keine Antwort)" }
                history.add(HistoryEvent.Kind.ANSWER, text)
                onChange()
                return text
            }
            reply.content?.takeIf { it.isNotBlank() }?.let { history.add(HistoryEvent.Kind.ANSWER, it) }
            for (call in reply.toolCalls) {
                coroutineContext.ensureActive()
                history.add(HistoryEvent.Kind.TOOL_CALL, call.arguments.toString(), tool = call.name)
                onActivity(activityText(call.name, call.arguments))
                onChange()
                // Schleifenschutz: identischer Aufruf direkt hintereinander → 2. Mal nur Hinweis, 3. Mal sauber abbrechen
                val sig = callSignature(call.name, call.arguments)
                if (sig == lastCall) lastCallRepeats++ else { lastCall = sig; lastCallRepeats = 1 }
                if (lastCallRepeats >= MAX_SAME_CALL) {
                    val msg = tr("Abgebrochen: „{0}“ wurde {1}× hintereinander mit denselben Parametern aufgerufen – das Modell dreht sich im Kreis. Formuliere die Aufgabe anders oder wähle ein anderes Modell; mit „weiter“ geht es danach weiter.",
                        call.name, lastCallRepeats)
                    reply.toolCalls.dropWhile { it !== call }.forEach { c ->
                        conversation += JSONObject().put("role", "tool").put("tool_call_id", c.id).put("name", c.name).put("content", "übersprungen (Abbruch)")
                    }
                    conversation += JSONObject().put("role", "assistant").put("content", msg)
                    history.add(HistoryEvent.Kind.ERROR, msg)
                    onChange()
                    return msg
                }
                val edit = FileEdit.of(call.name, call.arguments)
                if (edit != null) onTool(ToolEvent.Writing(call.id, edit, running = true, untouched = true))
                val out = if (!toolsAllowed()) ToolOutput("GESPERRT: Werkzeuge sind ausgeschaltet.", isError = true)
                    else if (lastCallRepeats == 2) ToolOutput(REPEAT_HINT)
                    else execute(call.name, call.arguments)
                app.claudia.llm.LocalRouter.observe(signals, call.name, call.arguments, out)
                // Gesperrte/abgelehnte Aufrufe regelt die Sperr-Bremse unten (genauere Meldung) – hier nicht doppelt zählen
                if (out.isError && BLOCKED.any { out.text.startsWith(it) }) lastCall = null
                // Schleifenbremse: derselbe Aufruf mit derselben Sperr-/Ablehnungsmeldung → nach 2 Versuchen klar abbrechen
                if (out.isError && BLOCKED.any { out.text.startsWith(it) }) {
                    val sig = call.name + "\u0000" + call.arguments.toString() + "\u0000" + out.text
                    val n = (blockedCalls[sig] ?: 0) + 1; blockedCalls[sig] = n
                    if (n >= MAX_SAME_BLOCK) {
                        history.add(HistoryEvent.Kind.TOOL_RESULT, out.text.take(4000), tool = call.name)
                        val msg = tr("Abgebrochen: „{0}“ wurde {1}× mit derselben Meldung blockiert – ohne andere Freigabe oder anderen Pfad kommt die Aufgabe nicht weiter. Meldung: {2}",
                            call.name, n, out.text.take(300))
                        // Verlauf gültig halten: jede offene tool_call-ID bekommt eine Antwort, dann die Begründung als Antwort
                        reply.toolCalls.dropWhile { it !== call }.forEach { c ->
                            conversation += JSONObject().put("role", "tool").put("tool_call_id", c.id).put("name", c.name)
                                .put("content", if (c === call) "FEHLER: " + out.text else "übersprungen (Abbruch)")
                        }
                        conversation += JSONObject().put("role", "assistant").put("content", msg)
                        history.add(HistoryEvent.Kind.ERROR, msg)
                        onChange()
                        return msg
                    }
                }
                out.changedFile?.let { onFileChanged(it); history.add(HistoryEvent.Kind.FILE_CHANGE, tr("geändert: {0}", it), tool = call.name, file = it) }
                if (edit != null) onTool(ToolEvent.Finished(call.id, out.changedFile != null, out.changedFile))
                history.add(HistoryEvent.Kind.TOOL_RESULT, out.text.take(4000), tool = call.name)
                conversation += JSONObject().put("role", "tool").put("tool_call_id", call.id).put("name", call.name)
                    .put("content", (if (out.isError) "FEHLER: " else "") + out.text)
                onChange()
            }
        }
        val msg = "Abgebrochen: mehr als $limit Schritte ohne abschließende Antwort. Mit „weiter“ setzt CLAUDiA die Aufgabe fort."
        history.add(HistoryEvent.Kind.ERROR, msg)
        onChange()
        return msg
        } finally { onTool(ToolEvent.Idle); onActivity(null) }
    }

    private fun withoutToolTurns(list: List<JSONObject>): List<JSONObject> = list.mapNotNull { m ->
        when {
            m.optString("role") == "tool" -> null
            !m.has("tool_calls") -> m
            else -> m.optString("content").takeIf { it.isNotBlank() }?.let { JSONObject().put("role", m.optString("role")).put("content", it) }
        }
    }

    /**
     * Anfrage mit kontrolliertem Weiterprobieren: Timeout/Netzfehler und HTTP 429/500/502/503/504 werden nach wachsender
     * Pause wiederholt, alles andere (400, 401, 402, 404, 410 …) sofort gemeldet. CLI-Programme nie: sie führen selbst
     * Werkzeuge aus, eine Wiederholung könnte Änderungen doppelt ausführen. Stopp bricht auch die Pause ab.
     */
    private suspend fun completeRetrying(model: LlmModel, msgs: List<JSONObject>, schemas: JSONArray, skip429: Boolean): app.claudia.llm.ChatReply {
        val delays = if (model.cli) emptyList() else retryDelaysMs()
        var attempt = 0
        while (true) {
            try {
                return completeWithin(model, msgs, schemas)
            } catch (e: app.claudia.llm.LlmException) {
                if (attempt >= delays.size || !e.temporary || (skip429 && e.status == 429)) throw e
                val wait = delays[attempt++]
                val why = e.status?.let { tr("Server überlastet (HTTP {0})", it) } ?: tr("Zeitüberschreitung / keine Verbindung")
                onActivity("▸ " + tr("{0} – Neuversuch {1}/{2} in {3} s…", why, attempt, delays.size, (wait + 999) / 1000))
                kotlinx.coroutines.delay(wait)
                onActivity("▸ " + tr("Neuversuch {0}/{1} läuft …", attempt, delays.size))
            }
        }
    }

    /** Modell-Anfrage, bei gesetztem [requestTimeoutMs] hart begrenzt (die laufende HTTP-Anfrage wird dabei verworfen). */
    private suspend fun completeWithin(model: LlmModel, msgs: List<JSONObject>, schemas: JSONArray): app.claudia.llm.ChatReply =
        // CLI-Modelle mit Live-Fortschritt melden ihre Werkzeugschritte (`CLI · Read App.kt`) direkt in die Statusanzeige des Tabs
        if (!model.cli) {
            if (!streamTools()) completeLimited(model, msgs, schemas)
            else try { kotlinx.coroutines.withContext(ToolStream(onTool)) { completeLimited(model, msgs, schemas) } }
            catch (e: Throwable) { onTool(ToolEvent.Idle); throw e }     // halb empfangene Aufrufe nicht stehen lassen
        } else {
            // CLI-Programme führen Werkzeuge selbst aus: „aus“ muss dort über die Kommandozeile gelten
            var ctx: kotlin.coroutines.CoroutineContext = app.claudia.llm.CliProgress { onActivity("▸ $it") }
            if (!toolsAllowed()) ctx += app.claudia.llm.CliNoTools
            if (streamCli() || streamTools()) ctx += ToolStream(onTool)
            val done = watchFiles()
            try { kotlinx.coroutines.withContext(ctx) { completeLimited(model, msgs, schemas) } } finally { done() }
        }

    private suspend fun completeLimited(model: LlmModel, msgs: List<JSONObject>, schemas: JSONArray): app.claudia.llm.ChatReply {
        val limit = requestTimeoutMs() ?: return llm.complete(model, msgs, schemas)
        return kotlinx.coroutines.withTimeoutOrNull(limit) { llm.complete(model, msgs, schemas) }
            ?: throw app.claudia.llm.LlmException("${model.provider.label}: keine Antwort von ${model.id} nach ${limit / 1000} s – Anfrage abgebrochen", 504)
    }

    /** Ein Werkzeug ausführen – mit Freigabe-Prüfung. */
    suspend fun execute(name: String, args: JSONObject): ToolOutput {
        val tool = tools[name] ?: return ToolOutput("Unbekanntes Werkzeug „$name“. Verfügbar: ${tools.all.joinToString { it.name }}", isError = true)
        val req = try { tool.confirmation(args) } catch (e: Forbidden) {
            return ToolOutput("GESPERRT: ${e.message}", isError = true)
        } catch (e: Exception) { return ToolOutput("Ungültige Argumente: ${e.message}", isError = true) }
        if (req != null && req.grantable && taskGrants.containsAll(req.grants)) {
            history.add(HistoryEvent.Kind.SYSTEM, tr("Für diese Aufgabe erlaubt: {0}", req.summary), tool = name)
        } else if (req != null && !gate.confirm(req)) return ToolOutput("Vom Nutzer abgelehnt: ${req.summary}. Nicht erneut versuchen, sondern nachfragen oder anders vorgehen.", isError = true)
        // Abbruch (Abbrechen/Esc) nie als Werkzeug-Fehler verschlucken – sonst liefe der Agent weiter
        val done = if (name == "run_shell") watchFiles() else null
        return try { tool.run(args).also { coroutineContext.ensureActive() } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { coroutineContext.ensureActive(); ToolOutput("Fehler: ${e.message ?: e.javaClass.simpleName}", isError = true) }
        finally { done?.invoke() }
    }
}
