package app.claudia

import app.claudia.Claudia.CodeCloseChoice
import app.claudia.Claudia.CodeReview
import app.claudia.i18n.tr
import app.claudia.tools.FileGuard
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Code-Fenster je Tab und die Erkennung vom Modell geänderter Dateien.

/** Datei-Aufrufe des Modells an das Code-Fenster genau dieses Tabs melden. */
internal fun Claudia.onToolEvent(s: ChatSession, e: app.claudia.llm.ToolEvent) {
    if (!gui) return
    // CLI-Programme schreiben selbst: die Markierung kommt so schon während des Laufs
    if (e is app.claudia.llm.ToolEvent.Finished && e.ok && e.path != null) runCatching {
        app.claudia.code.CodeInspector.resolve(s.workspace.value, e.path).takeIf { it.isFile }?.let { fileWritten(it.path, s); markChanged(s, setOf(it.path)) }
    }
    val calls = callsOf(s.id)
    synchronized(calls) {
        when (e) {
            is app.claudia.llm.ToolEvent.Writing -> calls[e.id] = e
            is app.claudia.llm.ToolEvent.Finished -> calls.remove(e.id)
            app.claudia.llm.ToolEvent.Idle -> calls.clear()
        }
        runCatching { _codeWindows.value[s.id]?.onTool(e) }
    }
}

/**
 * Shell-Befehle und CLI-Programme schreiben an den Datei-Werkzeugen vorbei: den Arbeitsordner beobachten, bei offenem
 * Code-Fenster laufend ([watchMs]), sonst einmal am Ende. Nicht zugerechnet wird, was in der Zeit nachweislich der
 * Nutzer (Code-Fenster) oder ein anderer Tab geschrieben hat, und nichts, solange ein anderer Tab im selben Ordner
 * arbeitet – dann ist der Urheber unklar (gemeldete Datei-Aufrufe erscheinen trotzdem, siehe [onToolEvent]).
 */
internal fun Claudia.watchFiles(s: ChatSession): () -> Unit {
    if (!gui) return {}
    val root = s.workspace.value.canonicalFile
    fun shared() = (_sessions.value + _background.value).any { o -> o !== s && o.busy.value && o.workspace.value.canonicalPath.let { p ->
        p == root.path || p.startsWith(root.path + File.separator) || root.path.startsWith(p + File.separator) } }
    var since = System.nanoTime()
    var unclear = shared()
    val first = app.claudia.code.FileSnapshot.take(root)
    val whole = first != null                              // Ordner zu groß: nur die offenen Dateien beobachten
    var known = first.orEmpty()
    // eben erst entstandene Dateien sind oft Zwischendateien, die gleich umbenannt werden: erst melden, wenn sie bleiben
    var fresh = emptySet<String>()
    fun check(last: Boolean) {
        val w = _codeWindows.value[s.id]
        if (w == null && !last) return
        val now = System.nanoTime()
        val full = if (whole) app.claudia.code.FileSnapshot.take(root) else null
        val after = full ?: w?.watched() ?: return
        val news = after.filter { (p, v) -> known[p] != v && (full != null || p in known) }.keys
        val created = news.filterTo(HashSet()) { it !in known }
        val held = if (last) emptySet() else created - fresh
        // war eben noch ein anderer Tab beteiligt, gehört auch dieser Abschnitt noch niemandem
        val busy = shared(); val skip = busy || unclear
        val from = since
        known = if (full != null) full - held else known + after
        fresh = held; since = now; unclear = busy
        if (skip) return
        val changed = (news - held).filterTo(HashSet()) { p -> lastWriter[p]?.let { (who, at) -> who == s.id || at < from } ?: true }
        if (changed.isEmpty()) return
        markChanged(s, changed)
        runCatching { w?.filesChanged(changed, created = changed intersect created) }
    }
    val lock = Any()
    val stopped = java.util.concurrent.atomic.AtomicBoolean()
    val job = scope.launch(Dispatchers.IO) {
        var pause = watchMs
        while (!stopped.get()) {
            if (whole) _codeWindows.value[s.id]?.let { w -> val at = synchronized(lock) { known }; runCatching { w.remember(at) } }
            delay(pause)
            val start = System.nanoTime()
            synchronized(lock) { if (!stopped.get()) runCatching { check(last = false) } }
            pause = maxOf(watchMs, (System.nanoTime() - start) / 1_000_000 * 4)     // große Ordner seltener
        }
    }
    return {
        stopped.set(true); job.cancel()
        synchronized(lock) { runCatching { check(last = true) } }
    }
}

/** Rumpf von [Claudia.popCode]. */
internal fun Claudia.popCodeImpl(id: String): Boolean {
    if (!codeDocked(id)) return false
    _codePopped.value = _codePopped.value + id
    saveTabs()
    raiseCode(id)
    return true
}

/** Rumpf von [Claudia.dockCode]. */
internal fun Claudia.dockCodeImpl(id: String): Boolean {
    if (id !in _codeWindows.value || !canDockCode(id)) return false
    _codePopped.value = _codePopped.value - id
    saveTabs()
    selectTab(id)
    raiseWindow(null)
    return true
}

internal fun Claudia.dropCode(ids: Set<String>) {
    _codeWindows.value = _codeWindows.value - ids
    _codePopped.value = _codePopped.value - ids
}

/** Rumpf von [Claudia.openCodeWindow]. */
internal fun Claudia.openCodeWindowImpl(id: String): app.claudia.code.CodeInspector? {
    val s = _sessions.value.firstOrNull { it.id == id } ?: return null
    val open = _codeWindows.value[id] ?: newInspector(s).also {
        if (!canDockCode(id)) _codePopped.value = _codePopped.value + id
        val calls = callsOf(id)
        synchronized(calls) {
            _codeWindows.value = _codeWindows.value + (id to it)
            // mitten im Lauf geöffnet: was gerade geschrieben wird, sofort zeigen
            calls.values.forEach { e -> runCatching { it.onTool(e.copy(untouched = false)) } }
        }
        saveTabs()
    }
    if (!codeDocked(id)) raiseCode(id)
    return open
}

/** Rumpf von [Claudia.resolveCodeClose]. */
internal fun Claudia.resolveCodeCloseImpl(choice: CodeCloseChoice): Boolean {
    val ask = _codeAsk.value ?: return false
    _codeAsk.value = null
    val quit = quitAction; quitAction = null
    if (choice == CodeCloseChoice.CANCEL) return false
    val windows = _codeWindows.value.filterKeys { ask.id == null || it == ask.id }
    if (choice == CodeCloseChoice.SAVE) for ((id, w) in windows) for (doc in w.dirtyDocs) if (!w.save(doc)) {
        w.open(doc.file)
        raiseCode(id)
        return false
    }
    // beim Beenden bleiben die Inspektoren geöffnet, damit sie beim nächsten Start wieder da sind
    if (ask.id == null) {
        for (w in windows.values) w.dirtyDocs.forEach(w::discard)
        quit?.invoke()
        return true
    }
    dropCode(windows.keys)
    saveTabs()
    return if (ask.tab != null) leaveTab(ask.id, ask.tab) else true
}

/** Rumpf von [Claudia.requestCodeReview]. */
internal fun Claudia.requestCodeReviewImpl(id: String, sensitiveOk: Boolean): CodeReview {
    val w = _codeWindows.value[id]
    val s = _sessions.value.firstOrNull { it.id == id }
    val doc = w?.current
    if (w == null || s == null || doc == null || !w.reviewable) return CodeReview.Refused(tr("Nichts zu prüfen: Bitte zuerst etwas ändern oder markieren."))
    if (outletOf(s) != null) return CodeReview.Refused(tr("Dieser Tab gehört zu einem Nachrichtenkanal – Eingaben gingen dort nach außen. Bitte einen normalen Chat-Tab nutzen."))
    if (s.model.value == null) return CodeReview.Refused(tr("Der Tab hat kein Modell. Bitte zuerst eines auswählen."))
    if (!sensitiveOk && FileGuard.isSensitive(doc.file.path)) return CodeReview.AskSensitive
    // gespeichert wird genau der Stand, der auch in der Anfrage steht
    if (doc.dirty && !w.save(doc)) return CodeReview.Refused(w.notice?.text ?: tr("Nicht gesendet: Die Datei wurde außerhalb geändert."))
    val text = doc.base
    val prompt = app.claudia.code.CodeInspector.reviewPrompt(doc)
    val started = !s.busy.value && send(prompt, session = s)
    // Anhänge und Entwurf im Eingabefeld des Tabs bleiben unberührt
    if (!started) {
        s.queue.value = s.queue.value + QueuedPrompt(s.queueIds.incrementAndGet(), prompt)
        startNextQueued(s); saveTabs()
    }
    w.reviewed(doc, text)
    return if (started) CodeReview.Sent else CodeReview.Queued
}
