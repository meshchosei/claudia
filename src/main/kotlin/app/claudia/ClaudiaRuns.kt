package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import app.claudia.peer.DelegatedTask
import app.claudia.peer.STATUS_BUSY
import app.claudia.tools.JobManager
import java.io.File
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.launch

// Aufträge: senden, Warteschlange, Anhänge, Teilaufträge, Abschluss.

// ------------------------------------------------------------------ Agent
/** Rumpf von [Claudia.send]. */
internal fun Claudia.sendImpl(prompt: String, delegated: Boolean, attachments: List<app.claudia.agent.Attachment>, model: LlmModel?, session: ChatSession?, shown: String?, onResult: ((answer: String?, error: String?) -> Unit)?): Boolean {
    val s = session ?: current()
    val m = model ?: s.model.value ?: run { s.history.add(HistoryEvent.Kind.ERROR, tr("Kein Modell verfügbar – Ollama/LM Studio starten oder einen Key eintragen.")); return false }
    if (s.busy.value || (prompt.isBlank() && attachments.isEmpty())) return false
    cliNotice(m, s)
    s.busy.value = true; s.unseen.value = false
    s.lastProgressMs = System.currentTimeMillis()
    s.runningDelegated = delegated
    // Tab-Titel aus der ersten eigenen Nachricht (nicht aus Teilaufträgen, Zeitplänen oder automatischen Meldungen)
    if (s.autoTitle && !delegated && !prompt.trimStart().startsWith("[")) { s.title.value = ChatSession.titleFrom(prompt); s.autoTitle = false; saveTabs() }
    // ATOMIC: auch ein sofortiger Abbruch (Esc direkt nach dem Senden) läuft durch catch/finally – sonst bliebe busy hängen
    // Jeder Lauf hat eine Nummer; ein per Abbrechen abgekoppelter Lauf (siehe [stop]) darf danach nichts mehr verändern
    val gen = s.runGen.incrementAndGet()
    val previous = s.job
    val answered = java.util.concurrent.atomic.AtomicBoolean(false)
    val result: (String?, String?) -> Unit = { a, e -> if (answered.compareAndSet(false, true)) onResult?.invoke(a, e) }
    s.runResult = result
    // Der Lauf trägt seinen Tab im Kontext: Werkzeuge (Arbeitsordner), Freigaben und Hinweise gehören zu diesem Tab
    s.job = scope.launch(CURRENT_SESSION.asContextElement(s), start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
        var ok = false
        val current = { s.runGen.get() == gen }
        try {
            // ein gerade abgebrochener Vorgänger wird noch zu Ende abgeräumt (kurz), damit nie zwei Läufe gleichzeitig am Gespräch schreiben
            previous?.let { p -> kotlinx.coroutines.withTimeoutOrNull(STOP_GRACE_MS) { p.join() } }
            val a = s.agent.run(prompt.trim(), m, attachments = attachments, shown = shown ?: prompt.trim()); ok = true; if (current()) result(a, null)
        }
        catch (e: kotlinx.coroutines.CancellationException) { if (current()) { s.history.add(HistoryEvent.Kind.SYSTEM, tr("Abgebrochen.")); result(null, "abgebrochen") } }
        catch (e: Exception) {
            if (current()) { val msg = providerError(e, m, delegated); s.history.add(HistoryEvent.Kind.ERROR, msg); result(null, msg) }
        }
        finally { if (current()) finishRun(s, ok) }
    }
    return true
}

/** Rumpf von [Claudia.attach]. */
internal fun Claudia.attachImpl(files: List<File>): List<String> {
    val errors = mutableListOf<String>()
    for (f in files) {
        if (_attachments.value.any { it.path == f.absolutePath }) continue
        if (_attachments.value.size >= app.claudia.agent.Attachments.MAX_COUNT) { errors += tr("Höchstens {0} Anhänge je Nachricht.", app.claudia.agent.Attachments.MAX_COUNT); break }
        app.claudia.agent.Attachments.load(f).onSuccess { _attachments.value = _attachments.value + it }.onFailure { errors += (it.message ?: f.name) }
    }
    return errors
}

/** Rumpf von [Claudia.sendWithAttachments]. */
internal fun Claudia.sendWithAttachmentsImpl(prompt: String): Boolean {
    val tab = _active.value
    outletOf(tab)?.let { return sendToChannel(tab, it, prompt) }
    val editing = tab.editingSeq.value
    // Beim Bearbeiten erst prüfen, dass der Lauf überhaupt starten kann – sonst ginge der Verlauf verloren
    if (editing != null && (tab.busy.value || tab.model.value == null || prompt.isBlank() && tab.attachments.value.isEmpty())) return false
    val a = tab.attachments.value
    val text = when (val r = slash.parse(prompt)) {
        app.claudia.agent.SlashCommands.Result.Help -> { showSlashHelp(); return true }
        is app.claudia.agent.SlashCommands.Result.Unknown -> {
            history.add(HistoryEvent.Kind.ERROR, tr("Unbekannter Befehl /{0} – /help zeigt alle Befehle", r.name)); return false
        }
        is app.claudia.agent.SlashCommands.Result.Prompt -> {
            history.add(HistoryEvent.Kind.SYSTEM, tr("Befehl /{0} → Vorlage {1}", r.command.name, r.command.file.path.replace(System.getProperty("user.home"), "~")))
            r.text
        }
        app.claudia.agent.SlashCommands.Result.None -> prompt
    }
    if (editing != null) truncateFrom(tab, editing)
    return send(text, attachments = a, session = tab).also { if (it) tab.attachments.value = emptyList() }
}

// ------------------------------------------------------------------ Prompt-Warteschlange („Anhängen“)
/** Rumpf von [Claudia.enqueue]. */
internal fun Claudia.enqueueImpl(prompt: String, session: ChatSession?): Boolean {
    val s = session ?: _active.value
    outletOf(s)?.let { return sendToChannel(s, it, prompt) }
    val a = s.attachments.value
    if (prompt.isBlank() && a.isEmpty()) return false
    when (val r = slash.parse(prompt)) {
        app.claudia.agent.SlashCommands.Result.Help -> { showSlashHelp(); return true }
        is app.claudia.agent.SlashCommands.Result.Unknown -> {
            s.history.add(HistoryEvent.Kind.ERROR, tr("Unbekannter Befehl /{0} – /help zeigt alle Befehle", r.name)); return false
        }
        else -> {}
    }
    s.queue.value = s.queue.value + QueuedPrompt(s.queueIds.incrementAndGet(), prompt, a)
    s.attachments.value = emptyList()
    startNextQueued(s)
    saveTabs()
    return true
}

/** Rumpf von [Claudia.startNextQueued]. */
internal fun Claudia.startNextQueuedImpl(s: ChatSession) {
    if (s.busy.value || s.queuePaused.value) return
    val next = s.queue.value.firstOrNull() ?: return
    val text = when (val r = slash.parse(next.text)) {
        app.claudia.agent.SlashCommands.Result.None -> next.text
        is app.claudia.agent.SlashCommands.Result.Prompt -> {
            s.history.add(HistoryEvent.Kind.SYSTEM, tr("Befehl /{0} → Vorlage {1}", r.command.name, r.command.file.path.replace(System.getProperty("user.home"), "~")))
            r.text
        }
        // Befehl inzwischen gelöscht: Eintrag behalten, der Nutzer entscheidet
        else -> { s.queuePaused.value = true; return }
    }
    if (send(text, attachments = next.attachments, session = s)) dropQueued(s, next.id) else s.queuePaused.value = true
}

internal fun Claudia.dropQueued(s: ChatSession, id: Long) {
    s.queue.value = s.queue.value.filterNot { it.id == id }
    if (s.queue.value.isEmpty()) s.queuePaused.value = false
}

// ------------------------------------------------------------------ Eigene Nachricht bearbeiten & neu senden
/** Rumpf von [Claudia.beginEdit]. */
internal fun Claudia.beginEditImpl(seq: Long): String? {
    val tab = _active.value
    // an den Raum Gesendetes lässt sich nicht nachträglich ersetzen
    if (tab.busy.value || tab.channel != null) return null
    val e = tab.history.events.value.firstOrNull { it.seq == seq && it.kind == HistoryEvent.Kind.PROMPT && it.seq >= tab.chatFrom.value } ?: return null
    tab.editingSeq.value = seq
    return e.text.lineSequence().filterNot { it.startsWith("📎 ") }.joinToString("\n").trim()
}

/** Rumpf von [Claudia.truncateFrom]. */
internal fun Claudia.truncateFromImpl(tab: ChatSession, seq: Long) {
    val dropped = tab.history.truncateFrom(seq)
    tab.agent.truncateLastUserMessages(dropped)
    tab.archivedCount = tab.archivedCount.coerceAtMost(tab.agent.conversation.size)
    tab.routedModel.value = null
    tab.editingSeq.value = null
    if (tab.history.events.value.none { it.kind == HistoryEvent.Kind.PROMPT && it.seq >= tab.chatFrom.value }) tab.autoTitle = true
    saveTabs()
}

// ------------------------------------------------------------------ Teilaufträge von Schwester-Instanzen
/** Rumpf von [Claudia.acceptDelegated]. */
internal fun Claudia.acceptDelegatedImpl(task: String, from: String, chain: List<String>, model: String?): DelegatedTask {
    require(task.isNotBlank()) { "task fehlt" }
    // auftragsbezogenes Modell (Vorgabe der Mutter) – nur für diesen Teilauftrag, 429 weicht wie immer aus
    val use = model?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
        resolveModel(name) ?: error("Modell „$name“ nicht im Katalog von ${instances.selfId}. Verfügbar: " +
            modelIdsForPeers().take(40).joinToString().ifEmpty { "keine" })
    }
    require(task.length <= 20_000) { "task zu lang (höchstens 20 000 Zeichen)" }
    require(instances.selfId !in chain) { "Kreis: Teilauftrag stammt ursprünglich von dieser Instanz" }
    val id = "t" + java.util.UUID.randomUUID().toString().take(8)
    val t = DelegatedTask(id, from, task)
    delegatedTasks[id] = t
    // Klon hängt noch an einem alten Teilauftrag (ohne Fortschritt seit ≥ 60 s) → sauber abbrechen, neuer Auftrag läuft sofort
    val tab = _active.value
    val stuck = System.currentTimeMillis() - tab.lastProgressMs
    if (tab.busy.value && tab.runningDelegated && stuck >= SUPERSEDE_AFTER_MS) {
        history.add(HistoryEvent.Kind.SYSTEM, tr("Alter Teilauftrag hängt seit {0} s – abgebrochen, neuer Teilauftrag von {1} startet.", stuck / 1000, from))
        stop(tr("abgelöst: hing seit {0} s, neuer Teilauftrag von {1}", stuck / 1000, from))
    }
    val prompt = "[Teilauftrag von CLAUDiA-Instanz $from – nur diesen Auftrag ausführen, keine Gegenfragen, Ergebnis exakt im geforderten Format]\n$task"
    val started = send(prompt, delegated = true, model = use, session = tab) { a, e ->
        delegatedTasks[id] = t.copy(state = if (e == null) DelegatedTask.State.DONE else DelegatedTask.State.FAILED, answer = a, error = e, doneMs = System.currentTimeMillis())
    }
    if (!started) {
        delegatedTasks.remove(id)
        error(if (current().model.value == null) "$STATUS_BUSY: Instanz ${instances.selfId} hat kein Modell" else "$STATUS_BUSY: Instanz ${instances.selfId} arbeitet gerade")
    }
    history.add(HistoryEvent.Kind.SYSTEM, tr("Teilauftrag {0} von Klon {1} übernommen", id, from) + (use?.let { " · " + tr("Modell {0}", it.id) } ?: ""))
    return t
}

/** Rumpf von [Claudia.delegatedResult]. */
internal fun Claudia.delegatedResultImpl(id: String, waitMs: Long): DelegatedTask? {
    val end = System.currentTimeMillis() + waitMs
    while (true) {
        val t = delegatedTasks[id] ?: return null
        if (t.state != DelegatedTask.State.RUNNING || System.currentTimeMillis() >= end) return t
        Thread.sleep(100)
    }
}

/** Rumpf von [Claudia.jobDone]. */
internal fun Claudia.jobDoneImpl(j: JobManager.BgJob) {
    history.add(if (j.state == JobManager.State.FAILED) HistoryEvent.Kind.ERROR else HistoryEvent.Kind.SYSTEM,
        tr("Hintergrundjob #{0} {1}: {2} – {3}", j.id, tr(when (j.state) { JobManager.State.DONE -> "fertig"; JobManager.State.CANCELLED -> "abgebrochen"; else -> "fehlgeschlagen" }), j.title, j.summary))
    if (!autoFollowUp || j.state == JobManager.State.CANCELLED) return
    val p = "[Automatische Meldung] Hintergrundjob #${j.id} (${j.title}) ist ${if (j.state == JobManager.State.DONE) "fertig" else "fehlgeschlagen"}: ${j.summary}\n" +
        "Ergebnisdatei: ${j.resultFile}\nWerte das Ergebnis jetzt so aus, wie der Nutzer es ursprünglich wollte (mit analyze), und antworte ihm knapp."
    val tab = _active.value
    if (tab.busy.value) tab.followUps += p else send(p, session = tab)
}

/** Rumpf von [Claudia.finishRun]. */
internal fun Claudia.finishRunImpl(s: ChatSession, ok: Boolean) {
    if (!ok && s.queue.value.isNotEmpty()) s.queuePaused.value = true
    s.runningDelegated = false; s.busy.value = false
    flushInbound(s)
    // im Hintergrund fertig geworden → Tab zeigt „neu fertig“, bis er angesehen wird
    if (_active.value !== s && s.id !in _detached.value && _sessions.value.any { it === s }) s.unseen.value = true
    // eingereihte Aufträge zuerst (synchron, damit nichts dazwischenrutscht); Folgeaufträge danach
    startNextQueued(s)
    saveTabs()
    scope.launch(CURRENT_SESSION.asContextElement(s)) {
        if (_active.value === s) runCatching { refreshWorkspace() }
        // Hintergrund-Tab (v0.9.37): ohne weitere Folgeaufträge ist er fertig → Ergebnis sichern
        if (!s.busy.value) s.followUps.poll()?.let { send(it, session = s) } ?: settleBackground(s)
    }
}

/**
 * Klare Fehlermeldung bei Anbieterfehlern (HTTP 401/403 = Key/Anmeldung, 5xx = Anbieter gestört): sofort, ohne Warten –
 * im Teilauftrag eines Klons geht genau dieser Text an die Mutter (delegate_result → error).
 */
internal fun Claudia.providerError(e: Exception, m: LlmModel, delegated: Boolean): String {
    val raw = e.message ?: e.javaClass.simpleName
    val st = (e as? app.claudia.llm.LlmException)?.status ?: return raw
    val why = when (st) {
        401, 403 -> tr("Anbieter lehnt ab (HTTP {0}: Key fehlt, ist falsch oder Anmeldung nötig)", st)
        in 500..599 -> tr("Anbieter gestört (HTTP {0})", st)
        else -> return raw
    }
    val who = "${m.id} (${m.provider.label})"
    return if (delegated) tr("Teilauftrag abgebrochen auf {0}: {1} bei {2}. Bitte anderes Modell oder anderen Klon wählen. Details: {3}", instances.selfId, why, who, raw)
    else tr("{0} bei {1}. Details: {2}", why, who, raw)
}
