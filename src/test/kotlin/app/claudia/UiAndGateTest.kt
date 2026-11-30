package app.claudia

import app.claudia.llm.LlmDiscovery
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.ModelGroups
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UiAndGateTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private var app: Claudia? = null
    @After fun tearDown() { app?.shutdown() }

    private fun claudia(llm: ChatBackend): Claudia = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), llm, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also {
        app = it; it.setWorkspace(tmp.newFolder("ws"))
    }

    @Test fun rendersInLightAndDarkWithEventsAndReview() {
        val c = claudia(object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList()) })
        c.history.add(HistoryEvent.Kind.PROMPT, "Was macht das Projekt?")
        c.history.add(HistoryEvent.Kind.TOOL_CALL, "{\"path\":\"README.md\"}", tool = "read_file")
        c.history.add(HistoryEvent.Kind.TOOL_RESULT, "x".repeat(2000), tool = "read_file")
        c.history.add(HistoryEvent.Kind.ANSWER, "Ein Test.")
        c.addReview("Bitte Tests ergänzen.", "warning", "src/A.kt", 3)
        var dark = false
        rule.setContent { ClaudiaTheme(dark) { Box(Modifier.size(1360.dp, 860.dp)) { ClaudiaApp(c, if (dark) "DARK" else "LIGHT", {}, { null }) } } }
        rule.onNodeWithText("Ein Test.").assertExists()
        rule.onNodeWithText("Bitte Tests ergänzen.").assertExists()
        rule.onNodeWithText("EXTERNE HINWEISE (1)").assertExists()
        rule.onNodeWithText("MCP-SERVER (EINGEHEND)").assertExists()
        rule.onNodeWithContentDescription("Design: Hell").assertIsDisplayed()
        dark = true
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Design: Dunkel").assertIsDisplayed()
    }

    @Test fun writeRequestOpensDialogAndWaitsForTheHuman() {
        val calls = ArrayDeque(listOf(
            ChatReply(null, listOf(ToolCall("1", "write_file", JSONObject().put("path", "neu.txt").put("content", "hallo")))),
            ChatReply("Datei angelegt.", emptyList())))
        val c = claudia(object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = calls.removeFirst() })
        c.setAutoAllowHome(false)                                   // Dialog-Verhalten mit ausgeschalteter Automatik
        c.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        rule.setContent { ClaudiaTheme(false) { Box(Modifier.size(1360.dp, 860.dp)) { ClaudiaApp(c, "LIGHT", {}, { null }) } } }
        c.send("Leg neu.txt an")
        runBlocking { repeat(100) { if (c.pending.value == null) delay(20) } }
        rule.waitForIdle()
        rule.onNodeWithText("Aktion bestätigen").assertExists()
        assertTrue(c.statusJson().getString("waiting_for_confirmation").startsWith("Neue Datei anlegen"))
        assertTrue(!File(c.workspace.value, "neu.txt").exists())
        rule.onNodeWithText("Erlauben").performClick()
        runBlocking { repeat(100) { if (c.busy.value) delay(20) } }
        assertEquals("hallo", File(c.workspace.value, "neu.txt").readText())
        assertEquals(HistoryEvent.Kind.ANSWER, c.history.events.value.last().kind)
    }

    @Test fun modelBarGroups() {
        val g = ModelGroups(listOf(LlmModel(Provider.OPENROUTER, "x:free", free = true), LlmModel(Provider.OLLAMA, "a"), LlmModel(Provider.OPENROUTER, "openai/gpt-4o-mini", free = false)))
        assertEquals(listOf("LOKAL", "KOSTENLOS MIT KEY · TOOLS & CODING", "OPENROUTER · STANDARD (kostenpflichtig)"), g.map { it.first })
    }
}
