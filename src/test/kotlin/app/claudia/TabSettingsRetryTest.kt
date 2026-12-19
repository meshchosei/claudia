package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.PANE_NEW_TAB
import app.claudia.ui.PREFS_DIALOG
import app.claudia.ui.TAB_NEW
import app.claudia.ui.TAB_PREFS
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
import java.util.concurrent.atomic.AtomicInteger

/** Zahnrad an jedem Tab, Einstellungen direkt beim neuen Tab, Neuversuche bei vorübergehenden Fehlern. */
@OptIn(ExperimentalTestApi::class)
class TabSettingsRetryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val requests = AtomicInteger()
    @Volatile private var reply: (Int) -> ChatReply = { ChatReply("ok", emptyList()) }

    private fun claudia(): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply =
                reply(requests.incrementAndGet())
        }
        return Claudia(Config(tmp.newFolder()), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() }; it.retryDelaysMs = listOf(20L, 40L) }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!condition()) { assertTrue(what, System.currentTimeMillis() - t0 < 5000); Thread.sleep(10) }
    }

    private fun send(c: Claudia) {
        assertTrue(c.send("hallo"))
        waitFor("läuft noch") { !c.activeTab.value.busy.value }
    }

    private fun errors(c: Claudia) = c.activeTab.value.history.events.value.filter { it.kind == app.claudia.agent.HistoryEvent.Kind.ERROR }

    // ---------------------------------------------------------------- Zahnrad und neuer Tab

    @Test fun gearOnUnnamedTabOpensSettingsAndEnterReturnsToInput() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_PREFS + "Chat").performClick(); waitForIdle()
        onNodeWithContentDescription(PREFS_DIALOG + "Chat").assertExists()
        onNodeWithContentDescription(PREFS_DIALOG + "Chat").performKeyInput { pressKey(Key.Enter) }; waitForIdle()
        onNodeWithContentDescription(PREFS_DIALOG + "Chat").assertDoesNotExist()
        onNodeWithContentDescription(CHAT_INPUT).assertIsFocused()
        assertTrue(c.activeTab.value.prefs.value.isEmpty)
    }

    @Test fun newTabButtonOpensItsSettings() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val first = c.activeTab.value
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_NEW).performClick(); waitForIdle()
        assertEquals(2, c.sessions.value.size)
        assertFalse(c.activeTab.value === first)
        assertEquals(c.activeTab.value.id, c.prefsFor.value)
        onNodeWithContentDescription(PREFS_DIALOG + "Chat").assertExists()
    }

    @Test fun tilesHaveGearAndNewTileTabOpensSettings() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_PREFS + "Chat").assertExists()
        onNodeWithContentDescription(PANE_NEW_TAB + 2).performClick(); waitForIdle()
        assertEquals(c.activeTab.value.id, c.prefsFor.value)
    }

    // ---------------------------------------------------------------- Neuversuche

    @Test fun overloadAndTimeoutAreRetried() {
        listOf<() -> LlmException>({ LlmException("HTTP 503", 503) }, { LlmException("Zeitüberschreitung", network = true) }).forEach { error ->
            val c = claudia()
            requests.set(0)
            reply = { n -> if (n < 3) throw error() else ChatReply("fertig", emptyList()) }
            send(c)
            assertEquals(3, requests.get())
            assertTrue(errors(c).isEmpty())
        }
    }

    @Test fun givesUpAfterTwoRetries() {
        val c = claudia()
        reply = { throw LlmException("HTTP 503", 503) }
        send(c)
        assertEquals(3, requests.get())
        assertEquals(1, errors(c).size)
    }

    @Test fun permanentErrorsAreNotRetried() {
        listOf(400, 401, 402, 404, 410).forEach { status ->
            val c = claudia()
            requests.set(0)
            reply = { throw LlmException("HTTP $status", status) }
            send(c)
            assertEquals("HTTP $status", 1, requests.get())
            assertEquals(1, errors(c).size)
        }
    }

    @Test fun statusLineShowsRetryAndStopCancelsThePause() {
        val c = claudia()
        c.retryDelaysMs = listOf(60_000L)
        reply = { throw LlmException("HTTP 503", 503) }
        val s = c.activeTab.value
        assertTrue(c.send("hallo"))
        waitFor("keine Statuszeile") { s.activity.value?.contains("1/1") == true }
        c.stop(session = s)
        assertFalse(s.busy.value)
        Thread.sleep(100)
        assertEquals(1, requests.get())
    }
}
