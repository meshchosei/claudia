package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import app.claudia.workspace.Workspace
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

// Tabs speichern und wiederherstellen, Sitzungsarchiv.

/** Anfang der Meldung „Free-LLM-Katalog aktualisiert“ (DE/EN; gespeichert ist sie in der Sprache von damals). */
private val CATALOG_NOTES = listOf("Free-LLM-Katalog aktualisiert:", "Free LLM catalog updated:")

/** Rumpf von [Claudia.compactChat]. */
internal fun Claudia.compactChatImpl(keepTurns: Int): Int {
    val s = _active.value
    if (s.busy.value) return 0
    val conv = s.agent.conversation
    val users = conv.indices.filter { conv[it].optString("role") == "user" }
    if (users.size <= keepTurns) return 0
    val cut = users[users.size - keepTurns]
    archiveTab(s, clear = false)
    val summary = app.claudia.agent.ContextWindow.summarize(conv.subList(0, cut))
    val rest = conv.subList(cut, conv.size).toList()
    conv.clear()
    if (summary != null) conv += JSONObject().put("role", "system").put("content", app.claudia.agent.ContextWindow.SUMMARY_HEAD + "\n" + summary)
    conv += rest
    s.archivedCount = conv.size
    s.history.add(HistoryEvent.Kind.SYSTEM, tr("Verlauf verdichtet: {0} Nachrichten zusammengefasst (Volltext im Sitzungsarchiv)", cut))
    saveTabs()
    return cut
}

/** Rumpf von [Claudia.restoreNamedTab]. */
internal fun Claudia.restoreNamedTabImpl(name: String): ChatSession? {
    if (_sessions.value.size >= MAX_TABS) return null
    if ((_sessions.value + _background.value).any { it.named.value && NamedTabStore.same(it.title.value, name) }) return null
    val e = namedTabs.remove(name) ?: return null
    val s = runCatching { restoreTab(JSONObject(e.state.toString()).put("id", tabCounter.incrementAndGet().toString())) }.getOrElse {
        namedTabs.put(e.state, e.closedAt); return null
    }
    s.named.value = true; s.autoTitle = false
    s.model.value = s.preferredModelKey?.let { k -> _models.value.firstOrNull { it.key == k } } ?: _active.value.model.value
    val list = _sessions.value
    val at = list.indexOf(_active.value).let { if (it < 0) list.size else it + 1 }
    _sessions.value = list.take(at) + s + list.drop(at)
    selectTab(s.id)
    s.history.add(HistoryEvent.Kind.SYSTEM, tr("Benannter Tab „{0}“ wiederhergestellt.", s.title.value))
    // zugewiesenes Arbeitsprofil des Tabs wieder einstellen (das Profil gilt für alle Tabs)
    // Tabs mit eigenem Profil in den Preferences lassen das globale Profil in Ruhe
    if (s.prefs.value.role == null) e.state.optString("role").takeIf { it.isNotBlank() }?.let(AgentRole::parse)?.takeIf { it != _agentRole.value }?.let(::setAgentRole)
    saveTabs()
    return s
}

/** Rumpf von [Claudia.saveTabs]. */
internal fun Claudia.saveTabsImpl() {
    if (!persistTabs || wiping) return
    runCatching {
        val json = JSONObject().put("version", 1).put("active", _mainTab.value.id)
            .put("tabs", JSONArray(_sessions.value.map { it.toJson().apply {
                if (it.id in _detached.value) put("detached", true)
                if (isCodeInspectorOpen(it.id)) put("code_inspector_open", true)
                if (isCodeInspectorDetached(it.id)) put("code_inspector_detached", true)
            } }))
            .put("stage", stage.toJson { id -> _sessions.value.firstOrNull { it.id == id && it.named.value }?.title?.value })
        config.dir.mkdirs()
        val tmp = File(config.dir, "$TABS_FILE.tmp")
        java.nio.file.Files.newBufferedWriter(tmp.toPath()).use { it.write(json.toString(1)) }
        runCatching { java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
        java.nio.file.Files.move(tmp.toPath(), tabsFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }
}

/**
 * Gespeicherte Tabs wiederherstellen: Titel, Arbeitsordner (fehlt er, der Startordner), gewünschtes Modell, Entwurf und
 * das sichtbare Gespräch; der Gesprächskontext fürs Modell wird aus Fragen und Antworten neu aufgebaut.
 */
internal fun Claudia.restoreTabs() {
    if (!persistTabs) return
    val json = runCatching { JSONObject(tabsFile.readText()) }.getOrNull() ?: return
    val arr = json.optJSONArray("tabs") ?: return
    val restored = (0 until arr.length()).mapNotNull { i -> runCatching { restoreTab(arr.getJSONObject(i)) }.getOrNull() }.take(MAX_TABS)
    if (restored.isEmpty()) return
    _sessions.value = restored
    // Einzel-Fenster wiederherstellen; mindestens ein Tab bleibt im Hauptfenster
    val popped = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.takeIf { it.optBoolean("detached") }?.optString("id") }
        .filter { id -> restored.any { it.id == id } }.toSet()
    _detached.value = if (popped.size == restored.size) popped - restored.first().id else popped
    _active.value = restored.firstOrNull { it.id == json.optString("active") && it.id !in _detached.value } ?: mainTabs().first()
    _mainTab.value = _active.value
    tabCounter.set(restored.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: restored.size)
    // erst jetzt, mit geladenen Tabs: Aufteilung und Kacheln (benannte Tabs zuerst über den Namen, sonst über die ID)
    json.optJSONObject("stage")?.let { o ->
        stage.restore(o) { id, name ->
            (name?.let { n -> restored.firstOrNull { it.named.value && NamedTabStore.same(it.title.value, n) } }
                ?: restored.firstOrNull { it.id == id })?.id
        }
    }
    // Code-Inspektoren wieder öffnen, angedockt oder als eigenes Fenster wie beim Beenden
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i)?.takeIf { it.optBoolean("code_inspector_open") } ?: continue
        val s = restored.firstOrNull { it.id == o.optString("id") } ?: continue
        val w = runCatching { newInspector(s) }.getOrNull() ?: continue
        _codeWindows.value = _codeWindows.value + (s.id to w)
        if (o.optBoolean("code_inspector_detached")) _codePopped.value = _codePopped.value + s.id
    }
}

/**
 * Gespeicherte Einträge eines Tabs ohne Gespräch (Startbildschirm): die Katalog-Meldung des letzten Starts ist überholt
 * und entfällt, von gleichen Statusmeldungen bleibt die jüngste. Ein begonnenes Gespräch bleibt unverändert.
 */
internal fun Claudia.withoutStaleNotes(events: List<JSONObject>): List<JSONObject> {
    if (events.any { it.optString("kind") == HistoryEvent.Kind.PROMPT.name }) return events
    return events.filterNot { e -> e.optString("kind") == HistoryEvent.Kind.SYSTEM.name && CATALOG_NOTES.any { e.optString("text").startsWith(it) } }
        .asReversed().distinctBy { it.optString("kind") to it.optString("text") }.asReversed()
}

internal fun Claudia.restoreTab(o: JSONObject): ChatSession {
    val dir = o.optString("workspace").takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isDirectory } ?: Workspace.initial(last = config.workspace)
    val s = attachAgent(ChatSession(o.getString("id"), o.optString("title", "Chat").ifBlank { "Chat" }, dir, null))
    s.autoTitle = o.optBoolean("auto_title", true)
    s.preferredModelKey = o.optString("model").takeIf { it.isNotBlank() }
    s.draft = o.optString("draft", "")
    s.routerOn.value = o.optBoolean("router", false) && routerSlots.all().isNotEmpty()
    s.named.value = o.optBoolean("named", false)
    s.channel = o.optString("channel").takeIf { it.isNotBlank() }
    s.prefs.value = TabPrefs.fromJson(o.optJSONObject("prefs"))
    s.tokens.value = app.claudia.llm.TokenCount.fromJson(o.optJSONObject("tokens"))
    s.tokenLimit.value = o.optLong("token_limit", 0).takeIf { it > 0 }
    // Warteschlange bleibt erhalten, läuft nach einem Neustart aber erst nach „Fortsetzen“
    o.optJSONArray("queue")?.let { q ->
        s.queue.value = (0 until q.length()).map { i ->
            val e = q.getJSONObject(i)
            val files = e.optJSONArray("files") ?: JSONArray()
            QueuedPrompt(s.queueIds.incrementAndGet(), e.optString("text"),
                (0 until files.length()).mapNotNull { app.claudia.agent.Attachments.load(File(files.getString(it))).getOrNull() })
        }
        s.queuePaused.value = s.queue.value.isNotEmpty()
    }
    val ev = o.optJSONArray("events") ?: JSONArray()
    for (e in withoutStaleNotes((0 until ev.length()).map(ev::getJSONObject))) {
        val kind = runCatching { HistoryEvent.Kind.valueOf(e.getString("kind")) }.getOrNull() ?: continue
        val delivery = HistoryEvent.Delivery.entries.firstOrNull { it.name == e.optString("delivery") }
        s.history.restore(kind, e.optString("text"), e.optLong("time", System.currentTimeMillis()), e.optString("tool").ifEmpty { null }, e.optString("file").ifEmpty { null }, delivery)
        when (kind) {
            HistoryEvent.Kind.FILE_CHANGE -> e.optString("file").takeIf { it.isNotEmpty() }?.let { markChanged(s, setOf(it)) }
            HistoryEvent.Kind.PROMPT -> if (delivery != HistoryEvent.Delivery.FAILED) s.agent.conversation += JSONObject().put("role", "user").put("content", e.optString("text"))
            HistoryEvent.Kind.ANSWER -> s.agent.conversation += JSONObject().put("role", "assistant").put("content", e.optString("text"))
            else -> {}
        }
    }
    s.archivedCount = s.agent.conversation.size        // liegt schon im Archiv (beim Beenden gesichert)
    return s
}

/** Rumpf von [Claudia.archiveTab]. */
internal fun Claudia.archiveTabImpl(s: ChatSession, clear: Boolean): File? {
    if (wiping) return null
    val conv = s.agent.conversation.toList()
    val f = runCatching { archive.save(conv.drop(s.archivedCount.coerceAtMost(conv.size)), s.workspace.value.path) }.getOrNull()
    if (clear) { s.agent.conversation.clear(); s.archivedCount = 0 } else s.archivedCount = conv.size
    return f
}
