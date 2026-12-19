package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.CliBackends
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.ToolCall
import app.claudia.ui.CHAT_PANE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FOLDER_APPLY
import app.claudia.ui.FOLDER_BUTTON
import app.claudia.ui.FOLDER_ERROR
import app.claudia.ui.FOLDER_FIELD
import app.claudia.ui.FOLDER_POPUP
import app.claudia.ui.LAYOUT_PREFIX
import app.claudia.ui.PANE_CLOSE
import app.claudia.ui.PANE_NEW_TAB
import app.claudia.ui.PREFS_DIALOG
import app.claudia.ui.SIDE_RAIL
import app.claudia.ui.SIDE_RAIL_WIDTH
import app.claudia.ui.STAGE_CONTROLS
import app.claudia.ui.PREFS_PROMPT
import app.claudia.ui.PREFS_SAVE
import app.claudia.ui.PREFS_SAVER
import app.claudia.ui.SIDE_CARDS
import app.claudia.ui.SIDE_TOGGLE
import app.claudia.ui.TAB_PREFS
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

/** v0.9.38: Tab-Preferences, Werkzeuge an/aus (kein `tools`-Array), Kacheln schließen, Ordner-Schnellwechsel. */
@OptIn(ExperimentalTestApi::class)
class Release0938Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private data class Request(val model: String, val messages: List<JSONObject>, val tools: Int) {
        val system: String get() = messages.first().optString("content")
    }
    private val requests = CopyOnWriteArrayList<Request>()
    /** Antwort je Anfrage; Standard: nur Text. */
    @Volatile private var reply: (Int) -> ChatReply = { ChatReply("ok", emptyList()) }

    private fun claudia(config: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"},{"name":"qwen3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                requests += Request(model.id, messages, tools.length())
                return reply(requests.size)
            }
        }
        return Claudia(config, http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun send(c: Claudia, s: ChatSession, prompt: String): Request {
        assertTrue(c.send(prompt, session = s))
        val t0 = System.currentTimeMillis()
        while (s.busy.value && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10)
        assertFalse("läuft noch", s.busy.value)
        return requests.last()
    }

    @Test fun versionIs0938() {
        assertEquals("1.6.0", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"1.6.0\""))
        assertEquals("# CLAUDiA v1.6.0", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 1.6.0"))
        assertTrue(File("docs/index.html").readText().contains("claudia_1.6.0_amd64.deb"))
    }

    // ---------------------------------------------------------------- Werkzeuge aus / Prüfer

    @Test fun toolsArrayIsOmittedWhenOffOrCarefulReviewer() {
        val cfg = Config(tmp.newFolder())
        val c = claudia(cfg)
        val s = c.activeTab.value
        assertTrue(send(c, s, "eins").tools > 5)
        c.setToolsEnabled(false)
        val off = send(c, s, "zwei")
        assertEquals(0, off.tools)
        assertTrue(off.system.contains("Werkzeuge sind für dieses Gespräch ausgeschaltet"))
        assertFalse(off.system.contains("CODING-WORKFLOW"))
        assertEquals("false", Config(cfg.dir)[TOOLS_KEY])
        c.setToolsEnabled(true)
        c.setAgentRole(AgentRole.CAREFUL_REVIEWER)
        val review = send(c, s, "drei")
        assertEquals(0, review.tools)
        assertTrue(review.system.contains("Vorsichtiger Prüfer"))
        c.setAgentRole(AgentRole.CODE_WORKSHOP)
        assertTrue(send(c, s, "vier").tools > 5)
    }

    @Test fun toolCallsAreNotExecutedWhenOffAndOldToolTurnsAreDropped() {
        val c = claudia()
        val s = c.activeTab.value
        // Werkzeug-Runde mit Werkzeugen
        val first = requests.size
        reply = { n -> if (n == first + 1) ChatReply("", listOf(ToolCall("a", "list_dir", JSONObject().put("path", ".")))) else ChatReply("fertig", emptyList()) }
        assertTrue(send(c, s, "liste").messages.any { it.optString("role") == "tool" })
        c.setToolsEnabled(false)
        val second = requests.size
        val target = File(s.workspace.value, "neu.txt")
        reply = { n -> if (n == second + 1) ChatReply("", listOf(ToolCall("b", "write_file", JSONObject().put("path", target.path).put("content", "x"))))
                       else ChatReply("ende", emptyList()) }
        send(c, s, "schreib")
        assertFalse(target.exists())
        assertTrue(requests[second].messages.none { it.optString("role") == "tool" || it.has("tool_calls") })
    }

    @Test fun claudeCliStartsWithoutToolsWhenOff() {
        assertEquals(listOf("claude", "--tools=", "--strict-mcp-config", "-p", "--model", "x"),
            CliBackends.withoutTools(listOf("claude", "-p", "--tools", "Bash", "Read", "--model", "x")))
        assertEquals(listOf("claude", "--tools=", "--strict-mcp-config", "-p"), CliBackends.withoutTools(listOf("claude", "--tools=Bash", "-p")))
        assertEquals(listOf("other", "-p"), CliBackends.withoutTools(listOf("other", "-p")))
    }

    // ---------------------------------------------------------------- Tab-Preferences

    @Test fun tabPrefsOverrideOnlyThisTabAndSurviveClosing() {
        val cfg = Config(tmp.newFolder())
        val c = claudia(cfg)
        val other = c.activeTab.value
        val llama = c.models.value.first { it.id == "llama3" }
        val qwen = c.models.value.first { it.id == "qwen3" }
        c.selectModel(llama)
        val globalDir = other.workspace.value
        val s = c.newTab()
        val prefs = TabPrefs(model = qwen.key, workspace = tmp.newFolder().canonicalPath, role = AgentRole.RESEARCH_NEWS,
            tools = false, systemPrompt = "Antworte nur auf Plattdeutsch.")
        assertNull("auch unbenannte Tabs haben Einstellungen", c.setTabPrefs(s.id, prefs))
        assertNull(c.renameTab(s.id, "meshchosei"))
        assertNotNull(c.setTabPrefs(s.id, prefs.copy(workspace = "/gibt/es/nicht")))
        assertNull(c.setTabPrefs(s.id, prefs))

        val mine = send(c, s, "moin")
        assertEquals("qwen3", mine.model)
        assertEquals(0, mine.tools)
        assertTrue(mine.system.contains("Antworte nur auf Plattdeutsch."))
        assertTrue(mine.system.contains("Recherche & News"))
        assertTrue(mine.system.contains(prefs.workspace!!))

        val theirs = send(c, other, "hallo")
        assertEquals("llama3", theirs.model)
        assertTrue(theirs.tools > 5)
        assertFalse(theirs.system.contains("Plattdeutsch"))
        assertEquals(globalDir, other.workspace.value)
        assertEquals(AgentRole.CODE_WORKSHOP, c.agentRole.value)
        // ein neuer Tab aus diesem Tab heraus erbt die Überschreibungen nicht
        c.selectTab(s.id)
        val next = c.newTab()
        assertTrue(next.prefs.value.isEmpty)
        assertEquals("llama3", next.model.value?.id)
        assertFalse(next.workspace.value.path == prefs.workspace)

        assertTrue(c.closeTab(s.id))
        val back = c.restoreNamedTab("meshchosei")!!
        assertEquals(prefs, back.prefs.value)
        assertEquals(AgentRole.CODE_WORKSHOP, c.agentRole.value)
        // zurück auf global
        assertNull(c.setTabPrefs(back.id, TabPrefs()))
        assertEquals("llama3", back.model.value?.id)
        assertFalse(back.workspace.value.path == prefs.workspace)
        assertTrue(send(c, back, "wieder global").tools > 5)
    }

    @Test fun prefsWindowOpensFromGearOfNamedTab() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val s = c.activeTab.value
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_PREFS + "Chat").assertExists()
        c.renameTab(s.id, "ZephCore"); waitForIdle()
        onNodeWithContentDescription(TAB_PREFS + "ZephCore").performClick(); waitForIdle()
        onNodeWithContentDescription(PREFS_DIALOG + "ZephCore").assertExists()
        onNodeWithContentDescription(PREFS_SAVER + "an").performScrollTo().performClick()
        onNodeWithContentDescription(PREFS_PROMPT).performScrollTo().performTextReplacement("kurz halten")
        onNodeWithContentDescription(PREFS_SAVE).performClick(); waitForIdle()
        onNodeWithContentDescription(PREFS_DIALOG + "ZephCore").assertDoesNotExist()
        assertEquals(TabPrefs(tools = false, systemPrompt = "kurz halten"), s.prefs.value)
    }

    // ---------------------------------------------------------------- Kacheln schließen

    @Test fun closedTileStaysEmptyAndOffersNewTab() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val a = c.activeTab.value
        val b = c.newTab(); val d = c.newTab()
        c.selectTab(a.id)
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        assertEquals(listOf(a.id, b.id), c.stage.assigned.value.take(2))
        // × der angezeigten Kachel: die Stelle bleibt leer, obwohl noch ein dritter Tab offen ist
        onNodeWithContentDescription(PANE_CLOSE + 1).performClick(); waitForIdle()
        assertEquals(listOf(b.id, d.id), c.sessions.value.map { it.id })
        assertEquals(b.id, c.activeTab.value.id)
        assertEquals(1, onAllNodesWithContentDescription(CHAT_PANE).fetchSemanticsNodes().size)
        onNodeWithContentDescription(PANE_NEW_TAB + 1).performClick(); waitForIdle()
        assertEquals(c.activeTab.value.id, c.stage.assigned.value[0])
        assertEquals(2, onAllNodesWithContentDescription(CHAT_PANE).fetchSemanticsNodes().size)
        // der letzte Tab bleibt offen
        c.closeTab(d.id); c.closeTab(c.activeTab.value.id); waitForIdle()
        assertEquals(1, c.sessions.value.size)
        onNodeWithContentDescription(PANE_CLOSE + 2).assertIsNotEnabled()
    }

    // ---------------------------------------------------------------- Kopfzeile: Seitenleiste und Ordner

    @Test fun folderPopupAppearsOnlyWithCollapsedSidebar() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        listOf("1", "2", "3", "2×2").forEach { onNodeWithContentDescription(LAYOUT_PREFIX + it).assertExists() }
        onNodeWithContentDescription(FOLDER_BUTTON).assertDoesNotExist()
        onNodeWithContentDescription(SIDE_TOGGLE).performClick(); waitForIdle()
        onNodeWithContentDescription(SIDE_CARDS).assertDoesNotExist()
        onNodeWithContentDescription(FOLDER_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(FOLDER_POPUP).assertExists()
        onNodeWithContentDescription(FOLDER_FIELD).performTextReplacement("/gibt/es/nicht")
        onNodeWithContentDescription(FOLDER_APPLY).performClick(); waitForIdle()
        onNodeWithContentDescription(FOLDER_ERROR).assertExists()
        val dir = tmp.newFolder().canonicalFile
        onNodeWithContentDescription(FOLDER_FIELD).performTextReplacement(dir.path)
        onNodeWithContentDescription(FOLDER_APPLY).performClick(); waitForIdle()
        assertEquals(dir, c.activeTab.value.workspace.value)
        onNodeWithContentDescription(FOLDER_POPUP).assertDoesNotExist()
    }

    @Test fun collapsedSidebarBecomesNarrowIconRail() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        fun bounds(id: String) = onNodeWithContentDescription(id).fetchSemanticsNode().boundsInRoot
        onNodeWithContentDescription(SIDE_RAIL).assertDoesNotExist()
        // Layout-Symbole und Umschalter teilen sich die Kopfzeile der Seitenleiste
        assertTrue(bounds(SIDE_TOGGLE).left >= bounds(STAGE_CONTROLS).right)
        assertTrue(bounds(SIDE_TOGGLE).right <= 1600f - 14f + 1f)
        assertTrue(bounds(SIDE_TOGGLE).bottom <= bounds(SIDE_CARDS).top + 1f)
        onNodeWithContentDescription(SIDE_TOGGLE).performClick(); waitForIdle()
        val rail = bounds(SIDE_RAIL)
        assertEquals(1600f, rail.right, 1f)
        assertEquals(SIDE_RAIL_WIDTH.value, rail.width, 1f)
        // untereinander: aufklappen, Ordner
        val stacked = listOf(SIDE_TOGGLE, FOLDER_BUTTON).map(::bounds)
        stacked.zipWithNext().forEach { (a, b) -> assertTrue(b.top >= a.bottom) }
        stacked.forEach { assertTrue(it.left >= rail.left && it.right <= rail.right) }
        onNodeWithContentDescription(SIDE_TOGGLE).performClick(); waitForIdle()
        onNodeWithContentDescription(SIDE_RAIL).assertDoesNotExist()
        onNodeWithContentDescription(SIDE_CARDS).assertExists()
    }
}
