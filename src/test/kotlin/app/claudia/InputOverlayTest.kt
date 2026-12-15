package app.claudia

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.CHAT_LIST
import app.claudia.ui.CHAT_PANE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.INPUT_AREA
import app.claudia.ui.INPUT_SCROLLBAR
import app.claudia.ui.QUEUE_BAR
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/** Eingabebereich als Overlay: Der Verlauf behält seine Höhe, das Feld wächst darüber bis zur Obergrenze und rollt dann. */
@OptIn(ExperimentalTestApi::class)
class InputOverlayTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val gates = CopyOnWriteArrayList<CompletableDeferred<String>>()
    @After fun tearDown() { gates.forEach { it.complete("ok") }; apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(): Claudia {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                val gate = CompletableDeferred<String>()
                gates += gate
                return ChatReply(gate.await(), emptyList())
            }
        }
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    @Test fun inputGrowsOverTheChatAndScrollsAtTheLimit() = runDesktopComposeUiTest(width = 1280, height = 860) {
        val c = claudia()
        val s = c.activeTab.value
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        fun bounds(desc: String) = onNodeWithContentDescription(desc).fetchSemanticsNode().boundsInRoot
        fun count(desc: String) = onAllNodesWithContentDescription(desc).fetchSemanticsNodes().size
        fun range() = onNodeWithContentDescription(CHAT_LIST).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun type(text: String) { onNodeWithContentDescription(CHAT_INPUT).performTextReplacement(text); waitForIdle() }
        c.send((1..80).joinToString("\n") { "Zeile $it" }, session = s)
        waitUntil(5000) { gates.size == 1 }
        gates[0].complete("fertig")
        waitUntil(5000) { !s.busy.value }
        waitForIdle()

        val list = bounds(CHAT_LIST)
        val area = bounds(INPUT_AREA)
        val scrolled = range().value()
        // einzeilig: Der Verlauf endet über dem Eingabebereich, nichts ist verdeckt
        assertTrue("$list / $area", list.bottom <= area.top + 1f)
        assertEquals(0, count(INPUT_SCROLLBAR))

        type((1..6).joinToString("\n") { "Text $it" })
        assertEquals(list, bounds(CHAT_LIST))
        assertEquals(scrolled, range().value(), 0.5f)
        assertTrue(bounds(INPUT_AREA).top < list.bottom - 40f)
        assertEquals(area.bottom, bounds(INPUT_AREA).bottom, 0.5f)
        assertEquals(0, count(INPUT_SCROLLBAR))

        type((1..200).joinToString("\n") { "Text $it" })
        val full = bounds(INPUT_AREA)
        val pane = bounds(CHAT_PANE)
        assertEquals(list, bounds(CHAT_LIST))
        assertTrue("Kopfleiste frei: $full / $pane", full.top > pane.top + pane.height * 0.15f)
        assertTrue("fast volle Höhe: $full / $list", full.height > list.height * 0.7f)
        assertEquals(1, count(INPUT_SCROLLBAR))
        // das Feld folgt dem Cursor: ans Ende des Texts und mit Strg+Pos1 wieder an den Anfang
        fun inputRange() = onNode(hasAnyAncestor(hasContentDescription(CHAT_INPUT)) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val typed = onNodeWithContentDescription(CHAT_INPUT)
        typed.performTextInput("\nENDE")
        waitForIdle()
        assertTrue(inputRange().maxValue() > 1000f)
        assertEquals("Cursor am Textende sichtbar", inputRange().maxValue(), inputRange().value(), 2f)
        typed.performSemanticsAction(SemanticsActions.SetSelection) { it(0, 0, false) }
        waitForIdle()
        assertEquals("Cursor am Textanfang sichtbar", 0f, inputRange().value(), 2f)

        type("")
        assertEquals(area, bounds(INPUT_AREA))
        assertEquals(0, count(INPUT_SCROLLBAR))
    }

    @Test fun queueBarOverlaysTheChatWithoutHidingTheEnd() = runDesktopComposeUiTest(width = 1280, height = 860) {
        val c = claudia()
        val s = c.activeTab.value
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        fun bounds(desc: String) = onNodeWithContentDescription(desc).fetchSemanticsNode().boundsInRoot
        fun range() = onNodeWithContentDescription(CHAT_LIST).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        c.send((1..80).joinToString("\n") { "Zeile $it" }, session = s)
        waitUntil(5000) { gates.size == 1 }
        waitForIdle()
        val list = bounds(CHAT_LIST)
        val before = range().maxValue()
        c.enqueue("zwei", s); c.enqueue("drei", s)
        waitUntil(5000) { onAllNodesWithContentDescription(QUEUE_BAR).fetchSemanticsNodes().size == 1 }
        waitForIdle()
        assertEquals(list, bounds(CHAT_LIST))
        assertTrue(bounds(INPUT_AREA).top < list.bottom)
        // Platz am Ende des Verlaufs wächst mit, und die Ansicht folgt ans Ende
        assertTrue(range().maxValue() > before + 30f)
        assertEquals(range().maxValue(), range().value(), 24f)
        c.clearQueue(s)
    }
}
