package app.claudia

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.QUEUE_BADGE
import app.claudia.ui.QUEUE_BAR
import app.claudia.ui.QUEUE_BUTTON
import app.claudia.ui.QUEUE_CLEAR
import app.claudia.ui.QUEUE_REMOVE
import app.claudia.ui.QUEUE_RESUME
import kotlinx.coroutines.CompletableDeferred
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
import java.util.concurrent.CopyOnWriteArrayList

/** Prompt-Warteschlange („Anhängen“): FIFO nach Laufende, Löschen, Anhalten bei Stopp und Fehler. */
@OptIn(ExperimentalTestApi::class)
class PromptQueueTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { gates.forEach { it.complete("ok") }; apps.forEach { runCatching { it.shutdown() } } }

    /** Jede Anfrage wartet, bis der Test sie freigibt. */
    private val gates = CopyOnWriteArrayList<CompletableDeferred<String>>()
    private val prompts = CopyOnWriteArrayList<String>()

    private fun claudia(configDir: java.io.File = tmp.newFolder()): Claudia {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                prompts += messages.last { it.optString("role") == "user" }.optString("content")
                val gate = CompletableDeferred<String>()
                gates += gate
                val answer = gate.await()
                if (answer == "FEHLER") error("kaputt")
                return ChatReply(answer, emptyList())
            }
        }
        val home = tmp.newFolder()
        return Claudia(Config(configDir), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!condition() && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10)
        assertTrue(what, condition())
    }

    /** Die [n]-te Anfrage beantworten, sobald sie angekommen ist. */
    private fun answer(n: Int, text: String = "ok") { waitFor("Anfrage $n") { gates.size >= n }; gates[n - 1].complete(text) }

    private fun texts(s: ChatSession) = s.queue.value.map { it.text }

    @Test fun queuedPromptsRunInOrderAfterTheCurrentOne() {
        val c = claudia()
        val s = c.activeTab.value
        assertTrue(c.send("eins", session = s))
        assertTrue(c.enqueue("zwei", s))
        assertTrue(c.enqueue("drei", s))
        assertFalse(c.enqueue("   ", s))
        assertEquals(listOf("zwei", "drei"), texts(s))
        answer(1); answer(2); answer(3)
        waitFor("fertig") { !s.busy.value && s.queue.value.isEmpty() }
        assertEquals(listOf("eins", "zwei", "drei"), prompts.toList())
    }

    @Test fun removedEntryIsNeverSent() {
        val c = claudia()
        val s = c.activeTab.value
        c.send("eins", session = s)
        c.enqueue("zwei", s); c.enqueue("drei", s)
        c.removeQueued(s, s.queue.value.first().id)
        answer(1); answer(2)
        waitFor("fertig") { !s.busy.value }
        assertEquals(listOf("eins", "drei"), prompts.toList())
    }

    @Test fun stopPausesTheQueueUntilResumed() {
        val c = claudia()
        val s = c.activeTab.value
        c.send("eins", session = s)
        c.enqueue("zwei", s)
        waitFor("läuft") { gates.size == 1 }
        c.stop(session = s)
        assertTrue(s.queuePaused.value)
        Thread.sleep(200)
        assertFalse(s.busy.value)
        assertEquals(listOf("zwei"), texts(s))
        // ein von Hand gesendeter Auftrag gibt die Warteschlange nicht frei
        assertTrue(c.send("dazwischen", session = s))
        answer(2)
        waitFor("fertig") { !s.busy.value }
        assertEquals(listOf("zwei"), texts(s))
        c.resumeQueue(s)
        answer(3)
        waitFor("fertig") { !s.busy.value && s.queue.value.isEmpty() }
        assertEquals(listOf("eins", "dazwischen", "zwei"), prompts.toList())
        assertFalse(s.queuePaused.value)
    }

    @Test fun errorPausesTheQueueAndItSurvivesInTabsJson() {
        val c = claudia()
        val s = c.activeTab.value
        c.send("eins", session = s)
        c.enqueue("zwei", s)
        answer(1, "FEHLER")
        waitFor("angehalten") { !s.busy.value && s.queuePaused.value }
        assertEquals(listOf("zwei"), texts(s))
        assertEquals("zwei", s.toJson().getJSONArray("queue").getJSONObject(0).getString("text"))
        c.clearQueue(s)
        assertFalse(s.queuePaused.value)
        assertFalse(s.toJson().has("queue"))
    }

    @Test fun queueButtonBarAndRemoveInTheWindow() = runDesktopComposeUiTest(width = 1280, height = 860) {
        val c = claudia()
        val s = c.activeTab.value
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        fun count(desc: String) = onAllNodesWithContentDescription(desc, substring = true).fetchSemanticsNodes().size
        fun type(text: String) { onNodeWithContentDescription(CHAT_INPUT).performTextReplacement(text); waitForIdle() }
        assertEquals(0, count(QUEUE_BUTTON))
        c.send("eins", session = s)
        waitUntil(5000) { count(QUEUE_BUTTON) == 1 }
        onNodeWithContentDescription(QUEUE_BUTTON).assertIsNotEnabled()
        type("zwei")
        onNodeWithContentDescription(QUEUE_BUTTON).assertIsEnabled()
        onNodeWithContentDescription(QUEUE_BUTTON).performClick()
        type("drei")
        onNodeWithContentDescription(QUEUE_BUTTON).performClick()
        waitForIdle()
        assertEquals("", s.draft)
        assertEquals(listOf("zwei", "drei"), texts(s))
        assertEquals(1, count(QUEUE_BAR))
        assertTrue(count(QUEUE_BADGE) > 0)
        onNodeWithContentDescription(QUEUE_REMOVE + 1).performClick()
        waitForIdle()
        assertEquals(listOf("drei"), texts(s))
        c.stop(session = s)
        waitForIdle()
        onNodeWithContentDescription(QUEUE_RESUME).performClick()
        answer(2)
        waitUntil(5000) { count(QUEUE_BAR) == 0 }
        assertEquals("drei", prompts.last())
    }

    @Test fun trashIconClearsAllQueuedPrompts() = runDesktopComposeUiTest(width = 1280, height = 860) {
        // einfarbiges eigenes Hintergrundbild: das mitgelieferte scheint durch und würde den Farbvergleich stören
        val dir = tmp.newFolder()
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(1280, 860, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", java.io.File(dir, app.claudia.ui.BACKDROP_FILE))
        val c = claudia(dir)
        val s = c.activeTab.value
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        fun count(desc: String) = onAllNodesWithContentDescription(desc, substring = true).fetchSemanticsNodes().size
        c.send("eins", session = s)
        c.enqueue("zwei", s); c.enqueue("drei", s)
        waitUntil(5000) { count(QUEUE_CLEAR) == 1 }
        // reines Symbol, kein Text-Button mehr
        assertEquals(0, onAllNodesWithText("Alle löschen").fetchSemanticsNodes().size)
        // rahmenlos: Ränder und Ecken haben die Farbe der Fläche
        val px = onNodeWithContentDescription(QUEUE_CLEAR).captureToImage().toPixelMap()
        assertEquals(1, listOf(0 to px.height / 2, px.width - 1 to px.height / 2, px.width / 2 to 0, px.width / 2 to px.height - 1, 1 to 1)
            .map { (x, y) -> px[x, y] }.toSet().size)
        onNodeWithContentDescription(QUEUE_CLEAR).performClick()
        waitUntil(5000) { count(QUEUE_BAR) == 0 }
        assertTrue(s.queue.value.isEmpty())
        answer(1)
        waitFor("fertig") { !s.busy.value }
        assertEquals(listOf("eins"), prompts.toList())
    }
}
