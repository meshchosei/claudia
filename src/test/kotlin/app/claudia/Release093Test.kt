package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.input.key.Key
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.ui.CHAT_LIST
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.TAB_CLOSE
import app.claudia.ui.TAB_NEW
import app.claudia.ui.TAB_PREFIX
import app.claudia.ui.TAB_RENAME
import app.claudia.ui.TAB_STATUS
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v0.9.4: Chat-Tabs – parallele, unabhängige Sitzungen (Verlauf, Modell, Arbeitsordner, Lauf), Status, Wiederherstellung. */
class Release093Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val model = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
    private val other = LlmModel(Provider.OLLAMA, "llama3.2:3b")

    /**
     * Fake-Modell: „BAU …“ → run_shell `sleep; pwd` (läuft spürbar lange), „SUDO …“ → run_shell `sudo true` (braucht Freigabe),
     * nach einem Werkzeug-Ergebnis „fertig: <Ergebnis>“, sonst „Antwort auf <Frage>“.
     */
    private val backend = object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            val last = messages.last()
            if (last.optString("role") == "tool") return ChatReply("fertig: " + last.optString("content").trim(), emptyList())
            val q = last.optString("content")
            return when {
                q.startsWith("BAU") -> ChatReply("", listOf(ToolCall("c1", "run_shell", JSONObject().put("command", "sleep 1.5; pwd"))))
                q.startsWith("SUDO") -> ChatReply("", listOf(ToolCall("c2", "run_shell", JSONObject().put("command", "sudo true"))))
                else -> ChatReply("Antwort auf $q", emptyList())
            }
        }
    }

    private fun claudia(cfg: File = tmp.newFolder()): Claudia = Claudia(Config(cfg), FakeHttp(), backend, mcpPort = 0,
        discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder())
        .also { apps += it }

    private fun waitFor(ms: Long = 10_000, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { if (System.currentTimeMillis() > end) throw AssertionError("Zeitüberschreitung: $what"); Thread.sleep(20) }
    }

    private fun texts(s: ChatSession, kind: HistoryEvent.Kind) = s.history.events.value.filter { it.kind == kind }.map { it.text }

    @Test fun buildInTabOneKeepsRunningWhileTabTwoChats() {
        val c = claudia()
        val ws1 = tmp.newFolder("firmware"); val ws2 = tmp.newFolder("webseite")
        c.setWorkspace(ws1); c.selectModel(model)
        val t1 = c.activeTab.value
        assertTrue(c.send("BAU die Firmware"))
        waitFor(what = "Tab 1 führt den Build aus") { t1.activity.value?.contains("sleep") == true }

        // Tab 2: erbt Ordner und Modell, bekommt dann eigenen Ordner und eigenes Modell – Tab 1 bleibt unverändert
        val t2 = c.newTab()
        assertSame(t2, c.activeTab.value); assertEquals(listOf(t1, t2), c.sessions.value)
        assertEquals(ws1.canonicalFile, t2.workspace.value); assertEquals(model, t2.model.value)
        c.setWorkspace(ws2); c.selectModel(other)
        assertEquals(ws1.canonicalFile, t1.workspace.value); assertEquals(model, t1.model.value)
        assertEquals(ws2.canonicalFile, c.workspace.value); assertEquals(other, c.model.value)

        // parallel: Tab 2 antwortet, während Tab 1 noch baut
        assertFalse("Anzeige folgt Tab 2", c.busy.value)
        assertTrue(c.send("Hallo aus Tab 2"))
        waitFor(what = "Tab 2 fertig") { !t2.busy.value }
        assertTrue("Tab 1 baut noch", t1.busy.value)
        assertEquals(ChatSession.Status.WORKING, t1.status())
        assertEquals(listOf("Antwort auf Hallo aus Tab 2"), texts(t2, HistoryEvent.Kind.ANSWER))
        assertTrue(texts(t1, HistoryEvent.Kind.PROMPT).none { it.contains("Tab 2") })
        assertTrue(texts(t2, HistoryEvent.Kind.PROMPT).none { it.contains("Firmware") })

        // Tab 1 wird im Hintergrund fertig – im eigenen Ordner, nicht im Ordner des angezeigten Tabs
        waitFor(what = "Tab 1 fertig") { !t1.busy.value }
        val out = texts(t1, HistoryEvent.Kind.TOOL_RESULT).single()
        assertTrue(out, out.contains(ws1.canonicalPath)); assertFalse(out, out.contains(ws2.canonicalPath))
        assertEquals("fertig: Exit-Code 0\n${ws1.canonicalPath}", texts(t1, HistoryEvent.Kind.ANSWER).single())
        assertEquals("neu fertig, solange nicht angesehen", ChatSession.Status.DONE, t1.status())
        assertEquals(ChatSession.Status.IDLE, t2.status())
        c.selectTab(t1.id)
        assertEquals(ChatSession.Status.IDLE, t1.status())
        assertSame(t1, c.activeTab.value); assertEquals(ws1.canonicalFile, c.workspace.value)

        // Titel aus der ersten Nachricht; Gesprächskontexte getrennt
        assertEquals("BAU die Firmware", t1.title.value); assertEquals("Hallo aus Tab 2", t2.title.value)
        assertTrue(t1.agent.conversation.none { it.optString("content").contains("Tab 2") })
        assertEquals(2, t2.agent.conversation.size)
    }

    @Test fun approvalWaitsInItsOwnTab() {
        val c = claudia()
        c.setWorkspace(tmp.newFolder("ws")); c.selectModel(model)
        val t1 = c.activeTab.value
        assertTrue(c.send("SUDO brauche Root"))
        waitFor(what = "Rückfrage in Tab 1") { t1.pending.value != null }
        assertEquals(ChatSession.Status.WAITING, t1.status())
        val t2 = c.newTab()
        // die Rückfrage gehört Tab 1: im angezeigten Tab 2 kein Dialog, Tab 2 arbeitet frei weiter
        assertNull(c.pending.value)
        assertTrue(c.send("Nebenbei eine Frage"))
        waitFor(what = "Tab 2 fertig") { !t2.busy.value }
        assertEquals(ChatSession.Status.WAITING, t1.status())
        // zurück zu Tab 1 → Dialog erscheint, Ablehnen setzt Tab 1 fort
        c.selectTab(t1.id)
        assertNotNull(c.pending.value)
        assertTrue(c.pending.value!!.first.critical)
        c.answer(false)
        waitFor(what = "Tab 1 fertig") { !t1.busy.value }
        assertTrue(texts(t1, HistoryEvent.Kind.ANSWER).single().startsWith("fertig: FEHLER: Vom Nutzer abgelehnt"))
    }

    @Test fun closeTabStopsItsRunAndKeepsTheLastTab() {
        val c = claudia()
        c.setWorkspace(tmp.newFolder("ws")); c.selectModel(model)
        val t1 = c.activeTab.value
        assertFalse("letzter Tab bleibt", c.closeTab(t1.id))
        val t2 = c.newTab()
        assertTrue(c.send("BAU lange"))
        waitFor(what = "Tab 2 arbeitet") { t2.activity.value?.contains("sleep") == true }
        assertTrue(c.closeTab(t2.id))
        assertFalse("Lauf abgebrochen", t2.busy.value)
        assertEquals(listOf(t1), c.sessions.value); assertSame(t1, c.activeTab.value)
        // Nummern wiederholen sich nicht, Wechsel per Tastatur-Logik
        val t3 = c.newTab(); val t4 = c.newTab()
        assertEquals(3, setOf(t1.id, t3.id, t4.id).size)
        c.cycleTab(1); assertSame(t1, c.activeTab.value)
        c.cycleTab(-1); assertSame(t4, c.activeTab.value)
        c.renameTab(t4.id, "  Firmware   ESP32 "); assertEquals("Firmware ESP32", t4.title.value)
        assertTrue(c.send("Titel bleibt")); waitFor(what = "fertig") { !t4.busy.value }
        assertEquals("Firmware ESP32", t4.title.value)
    }

    @Test fun openTabsSurviveRestart() {
        val cfg = tmp.newFolder("cfg")
        val ws1 = tmp.newFolder("a"); val ws2 = tmp.newFolder("b")
        val c = claudia(cfg)
        c.setWorkspace(ws1); c.selectModel(model)
        assertTrue(c.send("Erste Frage")); waitFor(what = "fertig") { !c.busy.value }
        val t2 = c.newTab(); c.setWorkspace(ws2)
        c.renameTab(t2.id, "Notizen")
        t2.draft = "noch nicht gesendet"
        c.shutdown(); apps.remove(c)
        val f = File(cfg, TABS_FILE)
        assertTrue(f.isFile)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.toPath())))

        val d = claudia(cfg)
        val tabs = d.sessions.value
        assertEquals(listOf("Erste Frage", "Notizen"), tabs.map { it.title.value })
        assertEquals(listOf(ws1.canonicalFile, ws2.canonicalFile), tabs.map { it.workspace.value })
        assertSame("zuletzt angezeigter Tab", tabs[1], d.activeTab.value)
        assertEquals("noch nicht gesendet", tabs[1].draft)
        assertEquals(model.key, tabs[0].preferredModelKey)
        assertEquals(listOf("Erste Frage"), texts(tabs[0], HistoryEvent.Kind.PROMPT))
        assertEquals(listOf("Antwort auf Erste Frage"), texts(tabs[0], HistoryEvent.Kind.ANSWER))
        // Gesprächskontext fürs Modell wieder da: Folgefrage kennt die erste
        assertEquals(listOf("user", "assistant"), tabs[0].agent.conversation.map { it.getString("role") })
        // neue Tabs nummerieren weiter
        assertFalse(d.newTab().id in tabs.map { it.id })
    }

    @Test fun headlessKeepsNoTabFile() {
        val cfg = tmp.newFolder("cfg")
        val c = Claudia(Config(cfg), FakeHttp(), backend, mcpPort = 0, gui = false,
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder())
        apps += c
        c.newTab(); c.shutdown(); apps.remove(c)
        assertFalse(File(cfg, TABS_FILE).exists())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun tabBarCreatesSwitchesRenamesAndCloses() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        c.setWorkspace(tmp.newFolder("ws")); c.selectModel(model)
        c.history.add(HistoryEvent.Kind.PROMPT, "Nachricht im ersten Tab")
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_PREFIX + "Chat").assertIsSelected()
        onNodeWithContentDescription(TAB_CLOSE + "Chat").assertDoesNotExist()          // × erst ab 2 Tabs
        onNodeWithContentDescription(TAB_STATUS + "IDLE", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("Nachricht im ersten Tab", useUnmergedTree = true).assertExists()

        onNodeWithContentDescription(TAB_NEW).performClick(); waitForIdle()
        assertEquals(2, c.sessions.value.size)
        c.closeTabPrefs(); waitForIdle()                                              // Einstellungen des neuen Tabs schließen
        // neuer Tab: eigenes, leeres Gespräch
        onNodeWithText("Nachricht im ersten Tab", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(c.send("Frage im zweiten Tab"))
        waitUntil(5000) { !c.busy.value }
        waitUntil(5000) { runCatching { onNodeWithContentDescription(TAB_PREFIX + "Frage im zweiten Tab").assertIsSelected() }.isSuccess }
        onNodeWithContentDescription(CHAT_LIST).assertExists()

        // Doppelklick → umbenennen, Enter übernimmt
        onNodeWithContentDescription(TAB_PREFIX + "Frage im zweiten Tab").performMouseInput { doubleClick() }; waitForIdle()
        onNodeWithContentDescription(TAB_RENAME).performTextReplacement("Zweiter")
        onNodeWithContentDescription(TAB_RENAME).performKeyInput { pressKey(Key.Enter) }; waitForIdle()
        assertEquals("Zweiter", c.activeTab.value.title.value)

        // zurück zu Tab 1 per Klick
        onNodeWithContentDescription(TAB_PREFIX + "Chat").performClick(); waitForIdle()
        onNodeWithText("Nachricht im ersten Tab", useUnmergedTree = true).assertExists()
        onNodeWithText("Frage im zweiten Tab", useUnmergedTree = true).assertDoesNotExist()

        // × schließt
        onNodeWithContentDescription(TAB_CLOSE + "Zweiter").performClick(); waitForIdle()
        assertEquals(1, c.sessions.value.size)
        onNodeWithContentDescription(TAB_PREFIX + "Zweiter").assertDoesNotExist()
    }

    @Test fun maxTabsIs12() {
        assertEquals(12, MAX_TABS)
    }

    @Test fun versionIs093() {
        assertEquals("1.6.0", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"1.6.0\""))
    }
}
