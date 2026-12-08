package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.LocalRouter
import app.claudia.llm.Provider
import app.claudia.llm.RouterSlot
import app.claudia.peer.CloneTask
import app.claudia.peer.CloneTasks
import app.claudia.ui.CLONE_TASK_CONFIRM
import app.claudia.ui.CLONE_TASK_DELETE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * v0.9.19: (1) ein Modell belegt nur eine Lokal-Router-Stufe, (2) der Lokal-Router ist pro Chat-Tab gespeichert,
 * (3) der automatische Start-Scan meldet ein nicht erreichbares FreeLLMAPI nicht, (4) wiederkehrende Klon-Aufträge
 * werden in der Klon-Verwaltung angezeigt und lassen sich mit × löschen; schedule_task fragt immer über das Werkzeug ab.
 */
class Release0919Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    @Test fun versionIs0919() {
        assertEquals("0.9.29", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.29\""))
        assertEquals("# CLAUDiA v0.9.29", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.29"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.29\""))
    }

    /** Claudia mit Stub-Modell; Peer-Verkehr über echtes HTTP (Mutter ↔ Klon), Modell-Erkennung über [discovery]. */
    private fun app(cfg: Config = Config(tmp.newFolder()), dir: File = tmp.newFolder(), gui: Boolean = false,
                    discovery: (() -> LlmDiscovery)? = null): Claudia =
        Claudia(cfg, JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = ChatReply("ok", emptyList())
        }, mcpPort = 0, discovery = discovery ?: { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
            autoFollowUp = false, instancesDir = dir, gui = gui).also { apps += it; it.startServer() }

    // ------------------------------------------------------------------ (1) exklusive Stufen

    @Test fun modelOccupiesExactlyOneRouterStage() {
        val s = LocalRouter.Slots(Config(tmp.newFolder()))
        s.toggle(RouterSlot.GENERAL, "a")
        assertEquals(mapOf(RouterSlot.GENERAL to "a"), s.all())
        s.toggle(RouterSlot.CODING, "a")                                       // 1 → 2: auf Stufe 1 entfernt
        assertEquals(mapOf(RouterSlot.CODING to "a"), s.all())
        s.toggle(RouterSlot.CODING, "a")                                       // gleiche Stufe erneut: abwählen
        assertEquals(emptyMap<RouterSlot, String>(), s.all())
        s.toggle(RouterSlot.GENERAL, "a"); s.toggle(RouterSlot.ESCALATION, "b")
        s.toggle(RouterSlot.ESCALATION, "a")                                   // a → 3 ersetzt b auf Stufe 3 und räumt a auf Stufe 1
        assertEquals(mapOf(RouterSlot.ESCALATION to "a"), s.all())
    }

    @Test fun legacyDoubleAssignmentIsCleanedUpOnLoad() {
        val cfg = Config(tmp.newFolder())
        cfg[RouterSlot.GENERAL.configKey] = "x"; cfg[RouterSlot.CODING.configKey] = "x"; cfg[RouterSlot.ESCALATION.configKey] = "y"
        assertEquals(mapOf(RouterSlot.GENERAL to "x", RouterSlot.ESCALATION to "y"), LocalRouter.Slots(cfg).all())
    }

    @Test fun claudiaToggleKeepsModelExclusive() {
        val c = app()
        c.toggleRouterSlot(RouterSlot.GENERAL, "ollama:llama3.2:3b")
        c.toggleRouterSlot(RouterSlot.ESCALATION, "ollama:llama3.2:3b")
        assertEquals(mapOf(RouterSlot.ESCALATION to "ollama:llama3.2:3b"), c.routerAssignments.value)
        c.toggleRouterSlot(RouterSlot.ESCALATION, "ollama:llama3.2:3b")       // abwählen → keine Stufe, Router aus
        assertEquals(emptyMap<RouterSlot, String>(), c.routerAssignments.value)
        assertFalse(c.routerEnabled.value)
    }

    // ------------------------------------------------------------------ (2) Lokal-Router pro Tab

    @Test fun routerStateStaysWithItsTab() {
        val cfg = Config(tmp.newFolder()); val dir = tmp.newFolder()
        val c = app(cfg, dir, gui = true)
        c.toggleRouterSlot(RouterSlot.GENERAL, "ollama:llama3.2:3b")
        c.activateRouter()
        assertTrue(c.routerEnabled.value)
        val tab1 = c.activeTab.value
        c.newTab()                                                             // Tab 2: einzelnes Modell, ohne Router
        assertFalse(c.routerEnabled.value)
        c.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        c.selectTab(tab1.id)
        assertTrue("Lokal-Router bleibt für Tab 1 aktiv", c.routerEnabled.value)
        c.setRouterEnabled(false)                                              // nur Tab 1 aus
        c.selectTab(c.sessions.value[1].id)
        assertFalse(c.routerEnabled.value)
        c.selectTab(tab1.id)
        assertFalse(c.routerEnabled.value)
        c.activateRouter()
        // der Zustand pro Tab übersteht einen Neustart (tabs.json)
        c.shutdown()
        val again = app(cfg, tmp.newFolder(), gui = true)
        assertEquals(listOf(true, false), again.sessions.value.map { it.routerOn.value })
        assertTrue(again.routerEnabled.value)
    }

    // ------------------------------------------------------------------ (3) FreeLLMAPI-Meldung beim Start

    @Test fun discoveryReportsUnreachableGatewayOnlyWhenAsked() {
        val quiet = LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap(), freeLlmApi = { true }).discover(reportGateway = false)
        assertTrue(quiet.notes.toString(), quiet.notes.none { it.startsWith("FreeLLMAPI") })
        assertFalse(quiet.gatewayAnswered)
        val loud = LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap(), freeLlmApi = { true }).discover()
        assertTrue(loud.notes.contains("FreeLLMAPI (127.0.0.1:3001) nicht erreichbar"))
    }

    @Test fun startScanStaysSilentUntilGatewayHasAnsweredOnce() = runBlocking {
        val cfg = Config(tmp.newFolder()); cfg.freeLlmApi = true
        var gateway = FakeHttp()                                               // läuft nicht
        val c = app(cfg, discovery = { LlmDiscovery(gateway, tmp.newFolder(), env = emptyMap(), freeLlmApi = { cfg.freeLlmApi }) })
        c.discoverModels()                                                     // automatischer Scan (Start)
        assertTrue(c.llmNotes.value.toString(), c.llmNotes.value.none { it.startsWith("FreeLLMAPI") })
        assertFalse(cfg.freeLlmApiSeen)
        // Schalter „Lokales FreeLLMAPI erkennen“ eingeschaltet → der Verbindungstest meldet das Ergebnis
        c.setFreeLlmApi(true)
        await { c.llmNotes.value.contains("FreeLLMAPI (127.0.0.1:3001) nicht erreichbar") }
        // das Gateway antwortet einmal → danach meldet auch der automatische Scan einen Ausfall
        gateway = FakeHttp(mapOf("http://127.0.0.1:3001/v1/models" to app.claudia.core.HttpResult(200, """{"data":[{"id":"auto"}]}""")))
        c.discoverModels()
        assertTrue(cfg.freeLlmApiSeen)
        gateway = FakeHttp()
        c.discoverModels()
        assertTrue(c.llmNotes.value.contains("FreeLLMAPI (127.0.0.1:3001) nicht erreichbar"))
    }

    private fun await(ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { if (System.currentTimeMillis() > end) throw AssertionError("Zeitüberschreitung"); Thread.sleep(20) }
    }

    // ------------------------------------------------------------------ (4) Klon-Aufträge abfragen und löschen

    @Test fun scheduleToolAsksTheCloneLiveAndCloneTasksCanBeListedAndRemoved() = runBlocking {
        val dir = tmp.newFolder()
        val clone = app(dir = dir)
        val mother = app(dir = dir, gui = true)
        runBlocking { mother.peers.refresh() }
        val d = mother.tools["schedule_task"]!!.description
        assertTrue(d, d.contains("IMMER dieses Werkzeug") && d.contains("action=list") && d.contains("action=remove"))
        assertTrue(d, d.contains("niemals lokal Dateien") && d.contains("schedules.json"))
        val id = clone.instances.selfId
        val t = clone.cloneTasks.add("Festplatten-Check", "Wie voll ist /var?", 120, null, true, 1_000L)
        val listed = mother.tools["schedule_task"]!!.run(JSONObject().put("instance", id).put("action", "list"))
        assertTrue(listed.text, listed.text.contains("Festplatten-Check"))
        val tasks = mother.cloneCall(id, CloneTasks.LIST).getJSONArray("tasks")
        assertEquals("Festplatten-Check", tasks.getJSONObject(0).getString("name"))
        assertEquals(120, tasks.getJSONObject(0).getInt("interval_minutes"))
        assertEquals("alle 2 h", CloneTask.everyText(120)); assertEquals("alle 90 min", CloneTask.everyText(90))
        mother.cloneCall(id, CloneTasks.REMOVE, JSONObject().put("id", t.id))
        assertTrue(clone.cloneTasks.list.value.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun cloneAdministrationShowsRecurringTasksWithDeleteButton() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val dir = tmp.newFolder()
        val clone = app(dir = dir)
        val mother = app(dir = dir, gui = true)
        runBlocking { mother.peers.refresh() }
        clone.cloneTasks.add("Festplatten-Check", "Wie voll ist /var?", 120, null, true, System.currentTimeMillis())
        setContent { ClaudiaTheme(false) { ClaudiaApp(mother, "LIGHT", {}, { null }) } }
        mother.openSettings(SettingsPage.CLONES); waitForIdle()
        waitUntil(10_000) { runCatching { onNodeWithText("Festplatten-Check").assertExists(); true }.getOrDefault(false) }
        onNodeWithText("alle 2 h").assertExists()
        onNodeWithContentDescription(CLONE_TASK_DELETE + "Festplatten-Check").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_TASK_CONFIRM).performClick(); waitForIdle()
        waitUntil(10_000) { clone.cloneTasks.list.value.isEmpty() }
        waitUntil(5_000) { runCatching { onNodeWithText("Festplatten-Check").assertDoesNotExist(); true }.getOrDefault(false) }
    }
}
