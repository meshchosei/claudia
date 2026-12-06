package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.peer.CloneOutbox
import app.claudia.peer.CloneTaskStore
import app.claudia.peer.CloneTasks
import app.claudia.peer.OutboxItem
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** v0.9.15: wiederkehrende Klon-Aufträge (schedule_task, schedules.json, Outbox) und automatische Lieferung an die Mutter. */
class Release0915Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val runs = AtomicInteger()

    /** Instanz mit Fake-Modell: antwortet „Lauf <n>: <Auftrag>“. */
    private fun instance(dir: File, gui: Boolean, cfg: File = tmp.newFolder()) =
        Claudia(Config(cfg), JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply =
                ChatReply("Lauf ${runs.incrementAndGet()}: " + messages.last().optString("content").lines().last(), emptyList())
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
            autoFollowUp = false, instancesDir = dir, gui = gui).also {
            apps += it; it.setWorkspace(tmp.newFolder()); it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")); it.startServer()
        }

    private fun waitFor(ms: Long = 10_000, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { if (System.currentTimeMillis() > end) throw AssertionError("Zeitüberschreitung: $what"); Thread.sleep(20) }
    }

    @Test fun storeKeepsTasksPersistentAndComputesDueTimes() {
        val f = File(tmp.newFolder(), "clone/schedules.json")
        val s = CloneTaskStore(f)
        val t0 = 1_000_000L
        val a = s.add(null, "Prüfe   freien Speicherplatz", 120, null, startNow = true, now = t0)
        val b = s.add("Logs", "Fehler im Journal zusammenfassen", 30, "llama3.2:3b", startNow = false, now = t0)
        assertEquals("Prüfe freien Speicherplatz", a.name)
        assertEquals(listOf(a.id), s.due(t0).map { it.id })                    // start_now → sofort fällig
        assertEquals(setOf(a.id, b.id), s.due(t0 + 30 * 60_000L).map { it.id }.toSet())
        // dauerhaft (neuer Store liest dieselbe Datei), Datei nur für den Besitzer
        val again = CloneTaskStore(f)
        assertEquals(listOf(120, 30), again.list.value.map { it.intervalMin })
        assertEquals("llama3.2:3b", again.get(b.id)!!.model)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.toPath())))
        // ungültige Intervalle abgelehnt, Entfernen per Name
        assertTrue(runCatching { s.add(null, "x", 0, null, true, t0) }.isFailure)
        assertTrue(runCatching { s.add(null, "x", 7 * 24 * 60 + 1, null, true, t0) }.isFailure)
        assertEquals(b.id, s.remove("logs")!!.id)
        assertNull(s.remove("gibt-es-nicht"))
        assertEquals(listOf(a.id), CloneTaskStore(f).list.value.map { it.id })
    }

    @Test fun outboxMarksDeliveredAndMovesItAside() {
        val o = CloneOutbox(File(tmp.newFolder(), "outbox"))
        fun item(id: String, t: Long) = OutboxItem(id, "k1", "Platz", "df -h", 120, null, t - 5, t, true, "frei: 42 GB")
        o.put(item("r2-b", 2)); o.put(item("r1-a", 1))
        assertEquals(listOf("r1-a", "r2-b"), o.pending().map { it.id })
        assertEquals(listOf("r1-a"), o.markDelivered(listOf("r1-a", "../evil", "fehlt"), now = 99))
        assertEquals(listOf("r2-b"), o.pending().map { it.id })
        assertFalse(File(o.dir, "r1-a.json").exists())
        val d = o.deliveredItems().single()
        assertEquals(99L, d.deliveredMs); assertTrue(d.toJson().getBoolean("delivered"))
    }

    @Test fun motherSchedulesRecurringTaskOnCloneAndReceivesResultsInOwnTab() = runBlocking {
        val dir = tmp.newFolder()
        val clone = instance(dir, gui = false)
        val mother = instance(dir, gui = true)
        assertTrue(mother.isMother)
        mother.peers.refresh()
        val cloneId = clone.instances.selfId
        val notes = CopyOnWriteArrayList<Pair<String, String>>()
        mother.desktopNotify = { t, b -> notes += t to b }
        var now = 10_000_000L
        clone.nowMs = { now }

        // 1. schedule_task add: Auftrag alle 120 Minuten auf dem Klon
        val tool = mother.tools["schedule_task"]!!
        val add = tool.run(JSONObject().put("instance", cloneId).put("action", "add").put("prompt", "Wie voll ist /var?")
            .put("interval_minutes", 120).put("name", "Platz"))
        assertFalse(add.text, add.isError)
        val task = clone.cloneTasks.list.value.single()
        assertEquals(120, task.intervalMin); assertEquals("Platz", task.name)
        // persistent im Arbeitsverzeichnis des Klons
        val file = File(clone.cloneWorkDir, "schedules.json")
        assertTrue(file.readText().contains("Wie voll ist /var?"))
        val list = tool.run(JSONObject().put("instance", cloneId).put("action", "list"))
        assertTrue(list.text, list.text.contains(task.id) && list.text.contains("\"interval_minutes\": 120"))

        // 2. Klon-Scheduler führt den Auftrag selbstständig aus → Ergebnis in der Outbox
        assertEquals(listOf(task.id), clone.cloneTaskTick())
        waitFor(what = "Ergebnis in der Outbox") { clone.outbox.pending().isNotEmpty() }
        val item = clone.outbox.pending().single()
        assertTrue(item.text, item.ok && item.text.endsWith("Wie voll ist /var?"))
        assertEquals(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b").key, item.model)
        assertTrue(File(clone.cloneWorkDir, "outbox/${item.id}.json").isFile)
        assertTrue(clone.history.events.value.any { it.kind == HistoryEvent.Kind.PROMPT && it.text.contains("Wiederkehrender Auftrag · Platz · alle 2 h") })
        // erst nach Ablauf des Intervalls wieder fällig
        waitFor(what = "Klon frei") { !clone.busy.value }
        assertTrue(clone.cloneTaskTick().isEmpty())
        now += 119 * 60_000L; assertTrue(clone.cloneTaskTick().isEmpty())
        now += 60_000L

        // 3. Mutter holt automatisch ab: eigener Tab, ungelesen, Desktop-Hinweis, beim Klon zugestellt
        val active = mother.activeTab.value
        assertEquals(1, mother.pollOutboxes())
        val tab = mother.sessions.value.single { it.title.value == "KLON · $cloneId" }
        assertTrue("Tab bleibt im Hintergrund", mother.activeTab.value === active && tab !== active)
        assertTrue(tab.unseen.value)
        assertEquals(ChatSession.Status.DONE, tab.status())
        val msg = tab.history.events.value.last()
        assertEquals(HistoryEvent.Kind.ANSWER, msg.kind)
        assertTrue(msg.text, msg.text.startsWith("[Klon $cloneId · Platz · ") && msg.text.contains(item.text))
        assertEquals("CLAUDiA · Klon $cloneId", notes.single().first)
        assertTrue(notes.single().second.startsWith("Platz: Lauf"))
        assertTrue(clone.outbox.pending().isEmpty())
        assertEquals(item.id, clone.outbox.deliveredItems().single().id)
        assertEquals(0, mother.pollOutboxes())                                  // nichts doppelt

        // 4. nächster Lauf nach 2 h landet im selben Tab
        assertEquals(listOf(task.id), clone.cloneTaskTick())
        waitFor(what = "zweites Ergebnis") { clone.outbox.pending().isNotEmpty() }
        assertEquals(1, mother.pollOutboxes())
        assertEquals(1, mother.sessions.value.count { it.title.value == "KLON · $cloneId" })
        assertEquals(2, tab.history.events.value.count { it.kind == HistoryEvent.Kind.ANSWER })
        assertEquals(2, clone.cloneTasks.get(task.id)!!.runs)

        // 5. Tab angesehen → gelesen; remove per Name
        mother.selectTab(tab.id); assertFalse(tab.unseen.value)
        val rm = tool.run(JSONObject().put("instance", cloneId).put("action", "remove").put("id", "Platz"))
        assertFalse(rm.text, rm.isError)
        assertTrue(clone.cloneTasks.list.value.isEmpty())
        assertFalse(file.readText().contains("Wie voll ist /var?"))
    }

    @Test fun pollingIsSilentWhenCloneIsGoneAndTasksSurviveRestart() = runBlocking {
        val dir = tmp.newFolder()
        val cfg = tmp.newFolder()
        val clone = instance(dir, gui = false, cfg = cfg)
        val mother = instance(dir, gui = true)
        mother.peers.refresh()
        assertFalse(mother.tools["schedule_task"]!!.run(JSONObject().put("instance", clone.instances.selfId).put("action", "add")
            .put("prompt", "uptime").put("interval_minutes", 5).put("start_now", false)).isError)
        // ungültige Eingaben
        assertTrue(mother.tools["schedule_task"]!!.run(JSONObject().put("instance", clone.instances.selfId).put("action", "add")
            .put("prompt", "x").put("interval_minutes", 0)).isError)
        clone.shutdown(); apps.remove(clone)
        val before = mother.history.events.value.count { it.kind == HistoryEvent.Kind.ERROR }
        assertEquals(0, mother.pollOutboxes())                                  // still, keine Fehlermeldung
        assertEquals(before, mother.history.events.value.count { it.kind == HistoryEvent.Kind.ERROR })
        assertTrue(mother.sessions.value.none { it.title.value.startsWith("KLON") })
        // Neustart des Klons mit demselben Arbeitsverzeichnis: Auftrag ist noch da, nicht sofort fällig (start_now=false)
        val restarted = instance(dir, gui = false, cfg = cfg)
        val t = restarted.cloneTasks.list.value.single()
        assertEquals("uptime", t.prompt)
        assertTrue(restarted.cloneTaskTick(t.createdMs + 4 * 60_000L).isEmpty())
        assertEquals(listOf(t.id), restarted.cloneTaskTick(t.createdMs + 5 * 60_000L))
        waitFor(what = "Outbox nach Neustart") { restarted.outbox.pending().isNotEmpty() }
    }

    @Test fun onlyMotherMaySchedule() = runBlocking {
        val dir = tmp.newFolder()
        val headless = instance(dir, gui = false)
        val out = headless.tools["schedule_task"]!!.run(JSONObject().put("instance", "x").put("action", "list"))
        assertTrue(out.isError)
        assertEquals(0, headless.pollOutboxes())
        assertNotNull(headless.servedTools().firstOrNull { it.name == CloneTasks.OUTBOX })
        assertTrue(CloneTasks.ADD in HEADLESS_ADMIN_TOOLS && CloneTasks.REMOVE in HEADLESS_ADMIN_TOOLS)
        assertTrue(PEER_RULES.contains("schedule_task"))
    }
}
