package app.claudia

import app.claudia.Claudia.CloseChoice
import app.claudia.Claudia.CodeCloseAsk
import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import app.claudia.workspace.Workspace
import java.io.File
import kotlinx.coroutines.launch

// Chat-Tabs: anlegen, wechseln, herauslösen, schließen, Hintergrund, Einstellungen je Tab.

internal fun Claudia.applyTabPrefs(s: ChatSession, prefs: TabPrefs): String? {
    val old = s.prefs.value
    val dir = prefs.workspace?.trim()?.takeIf { it.isNotEmpty() }?.let { p ->
        File(if (p == "~" || p.startsWith("~/")) System.getProperty("user.home") + p.drop(1) else p)
    }
    if (dir != null && (!dir.isAbsolute || !dir.isDirectory)) return tr("Ordner nicht gefunden: {0}", dir.path)
    val target = dir?.canonicalFile ?: inheritedWorkspace(s)
    val moves = target != s.workspace.value
    if (moves && s.busy.value) return tr("Der Tab arbeitet gerade – den Arbeitsordner erst danach ändern.")
    s.prefs.value = prefs.copy(workspace = dir?.canonicalPath, systemPrompt = prefs.systemPrompt.trim())
    if (prefs.model != null) {
        s.preferredModelKey = prefs.model
        _models.value.firstOrNull { it.key == prefs.model }?.let { s.model.value = it }
        s.routerOn.value = false; s.routedModel.value = null
    } else if (old.model != null) {
        _models.value.firstOrNull { it.key == config.lastModel }?.let { s.model.value = it; s.preferredModelKey = it.key }
        applyChannelModel(s)
    }
    if (moves) {
        s.workspace.value = target
        s.agent.reset()
        s.history.add(HistoryEvent.Kind.SYSTEM, tr("Arbeitsordner: {0}", target.path))
        if (s === _active.value) scope.launch { runCatching { refreshWorkspace() } }
    }
    saveTabs()
    return null
}

/** Rumpf von [Claudia.setWorkspace]. */
internal fun Claudia.setWorkspaceImpl(dir: File, s: ChatSession) {
    s.workspace.value = dir.canonicalFile
    // hat der Tab einen eigenen Ordner (Tab-Preferences), bleibt die Wahl bei ihm
    if (s.prefs.value.workspace != null) s.prefs.value = s.prefs.value.copy(workspace = dir.canonicalPath)
    else config.workspace = dir.canonicalPath
    s.agent.reset()
    s.history.add(HistoryEvent.Kind.SYSTEM, tr("Arbeitsordner: {0}", dir.canonicalPath))
    saveTabs()
    scope.launch { refreshWorkspace() }
}

// ------------------------------------------------------------------ Chat-Tabs
/** Rumpf von [Claudia.newTab]. */
internal fun Claudia.newTabImpl(): ChatSession {
    if (_sessions.value.size >= MAX_TABS) return _active.value
    val from = _active.value
    // Tab-Preferences gelten nur für ihren Tab: ein neuer Tab übernimmt dann die globalen Werte
    val dir = if (from.prefs.value.workspace != null) Workspace.initial(last = config.workspace) else from.workspace.value
    val global = if (from.prefs.value.model != null || channelModelKey(from) != null) _models.value.firstOrNull { it.key == config.lastModel } else null
    val model = global ?: from.model.value
    val s = attachAgent(ChatSession(tabCounter.incrementAndGet().toString(), "Chat", dir, model))
    s.preferredModelKey = model?.key ?: from.preferredModelKey
    s.history.add(HistoryEvent.Kind.SYSTEM, tr("Neuer Chat-Tab · Arbeitsordner: {0}", s.workspace.value.path))
    val list = _sessions.value
    val at = list.indexOf(from).let { if (it < 0) list.size else it + 1 }
    _sessions.value = list.take(at) + s + list.drop(at)
    selectTab(s.id)
    return s
}

/** Rumpf von [Claudia.selectTab]. */
internal fun Claudia.selectTabImpl(id: String) {
    val s = _sessions.value.firstOrNull { it.id == id } ?: return
    s.unseen.value = false
    s.channel?.let { name -> app.claudia.channel.ChannelType.entries.firstOrNull { it.name == name }?.let(::markChannelRead) }
    // ausgelöster Tab: sein Fenster nach vorn holen; sonst ist er ab jetzt der Tab des Hauptfensters
    if (s.id in _detached.value) raiseWindow(s.id) else _mainTab.value = s
    if (_active.value === s) return
    activate(s)
}

internal fun Claudia.activate(s: ChatSession) {
    _active.value = s
    saveTabs()
    scope.launch { runCatching { refreshWorkspace() } }
}

/** Rumpf von [Claudia.detachTab]. */
internal fun Claudia.detachTabImpl(id: String): Boolean {
    val tabs = mainTabs()
    val i = tabs.indexOfFirst { it.id == id }
    if (i < 0 || tabs.size < 2) return false
    val s = tabs[i]
    _detached.value = _detached.value + id
    if (_mainTab.value === s) _mainTab.value = tabs.filterNot { it === s }.let { it[i.coerceAtMost(it.size - 1)] }
    s.unseen.value = false
    if (_active.value === s) saveTabs() else activate(s)
    raiseWindow(id)
    return true
}

/** Rumpf von [Claudia.attachTab]. */
internal fun Claudia.attachTabImpl(id: String): Boolean {
    if (id !in _detached.value) return false
    release(id)
    selectTab(id)
    saveTabs()
    raiseWindow(null)
    requestInputFocus()
    return true
}

/** Rumpf von [Claudia.closeDetachedWindow]. */
internal fun Claudia.closeDetachedWindowImpl(id: String) {
    val s = tabById(id) ?: return
    if (s.busy.value || s.pending.value != null || s.queue.value.isNotEmpty()) { requestCloseTab(id); return }
    val content = s.draft.isNotBlank() || s.attachments.value.isNotEmpty() ||
        s.history.events.value.any { it.kind == HistoryEvent.Kind.PROMPT && it.seq >= s.chatFrom.value }
    if (content) attachTab(id) else requestCloseTab(id)
}

/** Rumpf von [Claudia.renameTab]. */
internal fun Claudia.renameTabImpl(id: String, title: String): String? {
    val s = tabById(id) ?: return null
    val t = title.replace(Regex("\\s+"), " ").trim().take(60)
    if (t.isEmpty()) {
        s.named.value = false
        s.autoTitle = s.history.events.value.none { it.kind == HistoryEvent.Kind.PROMPT && it.seq >= s.chatFrom.value }; if (s.autoTitle) s.title.value = "Chat"
    } else {
        tabNameConflict(t, s)?.let { return it }
        s.title.value = t; s.autoTitle = false; s.named.value = true
    }
    saveTabs()
    return null
}

/** Rumpf von [Claudia.recordTokens]. */
internal fun Claudia.recordTokensImpl(m: LlmModel, u: app.claudia.llm.TokenUsage) {
    val modelHit = tokenTracker.record(m, u)
    val s = current()
    val before = s.tokens.value.total
    s.tokens.value = s.tokens.value + u
    val tabHit = app.claudia.llm.Tokens.crossed(before, s.tokens.value.total, s.tokenLimit.value)
    if (modelHit) tokenTracker.of(m.key).let { t ->
        s.history.add(HistoryEvent.Kind.ERROR, tr("⚠ Token-Warnlimit für {0} erreicht: {1} von {2} Tokens. Zähler und Limit: LLM-Auswahl → Zähler am Modell.",
            m.id, app.claudia.llm.Tokens.compact(t.count.total), app.claudia.llm.Tokens.compact(t.limit ?: 0)))
    }
    if (tabHit) s.history.add(HistoryEvent.Kind.ERROR, tr("⚠ Token-Warnlimit dieses Tabs erreicht: {0} von {1} Tokens. Zähler und Limit: Klick auf den Zähler im Tab.",
        app.claudia.llm.Tokens.compact(s.tokens.value.total), app.claudia.llm.Tokens.compact(s.tokenLimit.value ?: 0)))
    saveTabs()
}

/** Rumpf von [Claudia.closeTab]. */
internal fun Claudia.closeTabImpl(id: String, forget: Boolean): Boolean {
    val list = _sessions.value
    val s = list.firstOrNull { it.id == id } ?: return false
    if (list.size < 2) return false
    stop(tr("Tab geschlossen"), s)
    if (forget) {
        if (s.named.value) namedTabs.remove(s.title.value)
        s.agent.conversation.clear(); s.archivedCount = 0
    } else {
        // benannter Tab (v0.9.36): kompletter Zustand samt Arbeitsprofil bleibt in named_tabs.json und ist wiederherstellbar
        if (s.named.value) namedTabs.put(s.toJson(NamedTabStore.SAVED_EVENTS).put("role", _agentRole.value.name))
        archiveTab(s, clear = true)
    }
    removeFromBar(s)
    return true
}

/** Tab aus der Leiste nehmen; war er angezeigt, wird der Nachbar angezeigt. */
internal fun Claudia.removeFromBar(s: ChatSession) {
    val list = _sessions.value
    if (s !in list) return
    val wasDetached = s.id in _detached.value
    val i = mainTabs().indexOf(s)
    release(s.id)
    dropCode(setOf(s.id))        // das Code-Fenster gehört zum Tab und schließt mit ihm
    _sessions.value = list - s
    // das Hauptfenster bleibt nie leer: notfalls kehrt ein ausgelöster Tab zurück
    if (mainTabs().isEmpty()) _sessions.value.firstOrNull()?.let { release(it.id) }
    // in der Kachel-Ansicht bleibt die Kachel des geschlossenen Tabs leer; angezeigt wird dann ein sichtbarer Nachbar
    val visible = if (wasDetached) null else stage.vacate(s.id)?.let { id -> mainTabs().firstOrNull { it.id == id } }
    if (_mainTab.value === s) _mainTab.value = visible ?: mainTabs().let { it[i.coerceIn(0, it.size - 1)] }
    if (_active.value === s) { val next = _mainTab.value; next.unseen.value = false; _active.value = next; scope.launch { runCatching { refreshWorkspace() } } }
    saveTabs()
}

/** Rumpf von [Claudia.requestCloseTab]. */
internal fun Claudia.requestCloseTabImpl(id: String): Boolean {
    val s = _sessions.value.firstOrNull { it.id == id } ?: return false
    if (_sessions.value.size < 2) return false
    if (!s.busy.value && s.pending.value == null && s.queue.value.isEmpty()) { leaveTab(id, CloseChoice.STOP_CLOSE); return true }
    _closeAsk.value = id
    return true
}

/** Tab nach [choice] schließen; mit ungespeicherten Änderungen in seinem Code-Fenster wird zuerst gefragt ([codeAsk]). */
internal fun Claudia.leaveTab(id: String, choice: CloseChoice): Boolean {
    if (choice != CloseChoice.KEEP && codeDirty(id)) { _codeAsk.value = CodeCloseAsk(id, choice); return false }
    return when (choice) {
        CloseChoice.KEEP -> false
        CloseChoice.BACKGROUND -> sendToBackground(id)
        CloseChoice.STOP_CLOSE -> closeTab(id, forget = false)
        CloseChoice.STOP_DELETE -> closeTab(id, forget = true)
    }
}

/** Rumpf von [Claudia.sendToBackground]. */
internal fun Claudia.sendToBackgroundImpl(id: String): Boolean {
    val list = _sessions.value
    val s = list.firstOrNull { it.id == id } ?: return false
    if (list.size < 2) return false
    if (!s.busy.value) return closeTab(id)
    s.history.add(HistoryEvent.Kind.SYSTEM, tr("Tab-Fenster geschlossen – der Auftrag läuft im Hintergrund weiter."))
    _background.value = _background.value + s
    removeFromBar(s)
    // falls der Lauf genau jetzt fertig wurde (finishRun hat ihn dann noch nicht als Hintergrund-Tab gesehen)
    if (!s.busy.value) settleBackground(s)
    return true
}

/** Rumpf von [Claudia.settleBackground]. */
internal fun Claudia.settleBackgroundImpl(s: ChatSession) {
    if (s.queue.value.isEmpty()) return finalizeBackground(s)
    if (_background.value.none { it === s } || _sessions.value.size >= MAX_TABS) return
    _background.value = _background.value.filterNot { it === s }
    _sessions.value = _sessions.value + s
    s.unseen.value = true
    s.history.add(HistoryEvent.Kind.SYSTEM, tr("Warteschlange angehalten – der Tab ist zurück in der Leiste."))
    saveTabs()
}

/** Rumpf von [Claudia.finalizeBackground]. */
internal fun Claudia.finalizeBackgroundImpl(s: ChatSession) {
    if (_background.value.none { it === s }) return
    _background.value = _background.value.filterNot { it === s }
    s.history.add(HistoryEvent.Kind.SYSTEM, tr("Hintergrund-Auftrag beendet – Ergebnis gesichert."))
    if (s.named.value) namedTabs.put(s.toJson(NamedTabStore.SAVED_EVENTS).put("role", _agentRole.value.name))
    archiveTab(s, clear = true)
}

/** Rumpf von [Claudia.reattachTab]. */
internal fun Claudia.reattachTabImpl(id: String): ChatSession? {
    val s = _background.value.firstOrNull { it.id == id } ?: return null
    if (_sessions.value.size >= MAX_TABS) return null
    _background.value = _background.value.filterNot { it === s }
    val list = _sessions.value
    val at = list.indexOf(_active.value).let { if (it < 0) list.size else it + 1 }
    _sessions.value = list.take(at) + s + list.drop(at)
    selectTab(s.id)
    saveTabs()
    return s
}

/** Rumpf von [Claudia.renameTabEntry]. */
internal fun Claudia.renameTabEntryImpl(e: TabInfo, name: String): String? {
    if (e.state != TabInfo.State.CLOSED) return e.id?.let { renameTab(it, name) }
    val t = name.replace(Regex("\\s+"), " ").trim().take(60)
    if (t.isEmpty()) return tr("Ein geschlossener benannter Tab braucht einen Namen.")
    if (!NamedTabStore.same(t, e.name)) tabNameConflict(t)?.let { return it }
    return if (namedTabs.rename(e.name, t)) null else tr("Tab „{0}“ nicht gefunden.", e.name)
}

/** Rumpf von [Claudia.deleteTabEntry]. */
internal fun Claudia.deleteTabEntryImpl(e: TabInfo): Boolean = when (e.state) {
    TabInfo.State.CLOSED -> deleteNamedTab(e.name)
    TabInfo.State.BACKGROUND -> _background.value.firstOrNull { it.id == e.id }?.let { s ->
        _background.value = _background.value.filterNot { it === s }   // zuerst: finishRun soll ihn nicht mehr sichern
        stop(tr("Tab gelöscht"), s)
        s.agent.conversation.clear(); s.archivedCount = 0
        if (s.named.value) namedTabs.remove(s.title.value)
        true
    } ?: false
    TabInfo.State.OPEN, TabInfo.State.WORKING -> e.id?.let { id ->
        if (_sessions.value.none { it.id == id }) return false
        if (_sessions.value.size < 2) newTab()
        leaveTab(id, CloseChoice.STOP_DELETE)
    } ?: false
}
