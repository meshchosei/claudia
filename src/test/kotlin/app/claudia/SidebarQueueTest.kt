package app.claudia

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import app.claudia.ui.MCP_INCOMING_STATE
import app.claudia.ui.MOTHER_LINE
import app.claudia.ui.SIDE_CARDS
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ATTACH_BUTTON
import app.claudia.ui.CLONES_MANAGE
import app.claudia.ui.CLOSE_BACKGROUND
import app.claudia.ui.CLOSE_DELETE
import app.claudia.ui.CLOSE_KEEP
import app.claudia.ui.CLOSE_STOP
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FilePickers
import app.claudia.ui.MCP_MANAGE
import app.claudia.ui.SIDE_ICON_SIZE
import app.claudia.ui.WORKSPACE_CHANGE
import app.claudia.ui.WORKSPACE_PATH
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Icon-Buttons der rechten Seitenleiste, Büroklammer während eines Laufs, Schließschutz bei Warteschlange. */
@OptIn(ExperimentalTestApi::class)
class SidebarQueueTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val picker = FilePickers.attach
    private val gates = CopyOnWriteArrayList<CompletableDeferred<String>>()

    @After fun tearDown() {
        FilePickers.attach = picker
        gates.forEach { it.complete("ok") }
        apps.forEach { runCatching { it.shutdown() } }
    }

    private fun claudia(): Claudia {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                val gate = CompletableDeferred<String>()
                gates += gate
                val answer = gate.await()
                if (answer == "FEHLER") error("kaputt")
                return ChatReply(answer, emptyList())
            }
        }
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!condition() && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10)
        assertTrue(what, condition())
    }

    private fun answer(n: Int, text: String = "ok") { waitFor("Anfrage $n") { gates.size >= n }; gates[n - 1].complete(text) }

    /** Zweiter Tab mit laufendem Auftrag und einem wartenden. */
    private fun busyTabWithQueue(c: Claudia): ChatSession {
        val s = c.newTab()!!
        assertTrue(c.send("eins", session = s))
        assertTrue(c.enqueue("zwei", s))
        waitFor("läuft") { gates.size == 1 }
        return s
    }

    @Test fun sidebarUsesUniformIconButtonsInTheirRows() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        val target = tmp.newFolder("ziel")
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { it(target) }) } }
        if (!c.stage.sideOpen.value) c.stage.toggleSide()
        waitForIdle()
        // keine breiten Text-Buttons mehr
        listOf("Ordner wechseln …", "MCP verwalten …", "Klone verwalten …", "Chat öffnen").forEach {
            assertEquals(it, 0, onAllNodesWithText(it).fetchSemanticsNodes().size)
        }
        val path = onNodeWithContentDescription(WORKSPACE_PATH).getBoundsInRoot()
        val folder = onNodeWithContentDescription(WORKSPACE_CHANGE).getBoundsInRoot()
        assertTrue("Ordner-Icon rechts neben dem Pfad: $path / $folder", folder.left >= path.right && folder.top < path.bottom && path.top < folder.bottom)
        listOf(WORKSPACE_CHANGE, MCP_MANAGE, CLONES_MANAGE).forEach {
            val r = onNodeWithContentDescription(it).getBoundsInRoot()
            assertEquals("Breite $it", SIDE_ICON_SIZE.value, (r.right - r.left).value, 0.5f)
            assertEquals("Höhe $it", SIDE_ICON_SIZE.value, (r.bottom - r.top).value, 0.5f)
            onNodeWithContentDescription(it).performScrollTo()
            assertFrameless(it)
        }
        // der Textbereich der Zeilen ist keine Klickfläche: weder Ordnerdialog noch Einstellungen
        val before = c.workspace.value.path
        listOf(hasContentDescription(WORKSPACE_PATH), hasContentDescription(MCP_INCOMING_STATE), hasContentDescription(MOTHER_LINE),
            hasText("Noch kein Klon verbunden.")).forEach {
            val node = onNode(it and hasAnyAncestor(hasContentDescription(SIDE_CARDS)), useUnmergedTree = true)
            node.performScrollTo().performClick(); waitForIdle()
            assertNull(c.settings.value)
            onNode(it and hasAnyAncestor(hasContentDescription(SIDE_CARDS)) and hasAnyAncestor(hasClickAction()), useUnmergedTree = true).assertDoesNotExist()
        }
        assertEquals(before, c.workspace.value.path)
        onNodeWithContentDescription(WORKSPACE_CHANGE).performScrollTo().performClick(); waitForIdle()
        assertEquals(target.canonicalPath, File(c.workspace.value.path).canonicalPath)
        onNodeWithContentDescription(MCP_MANAGE).performScrollTo().performClick(); waitForIdle()
        assertEquals(Claudia.SettingsPage.MCP, c.settings.value)
        c.closeSettings(); waitForIdle()
        onNodeWithContentDescription(CLONES_MANAGE).performScrollTo().performClick(); waitForIdle()
        assertEquals(Claudia.SettingsPage.CLONES, c.settings.value)
    }

    /** Ränder und Ecken des Icon-Buttons haben die Farbe der Fläche: kein Rahmen, keine eigene Füllung. */
    private fun ComposeUiTest.assertFrameless(id: String) {
        val px = onNodeWithContentDescription(id).captureToImage().toPixelMap()
        val points = listOf(0 to px.height / 2, px.width - 1 to px.height / 2, px.width / 2 to 0, px.width / 2 to px.height - 1, 1 to 1)
        assertEquals("$id ohne Rahmen", 1, points.map { (x, y) -> px[x, y] }.toSet().size)
    }

    @Test fun paperclipWorksWhileBusyAndTheFileGoesIntoTheQueue() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        val s = c.activeTab.value
        val file = tmp.newFile("Notiz.kt").apply { writeText("val a = 1\n") }
        FilePickers.attach = { _, done -> done(listOf(file)) }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        assertTrue(c.send("eins", session = s))
        waitFor("läuft") { gates.size == 1 }
        waitForIdle()
        onNodeWithContentDescription(ATTACH_BUTTON).assertIsEnabled().performClick(); waitForIdle()
        assertEquals(listOf("Notiz.kt"), s.attachments.value.map { it.name })
        assertTrue(c.enqueue("zwei", s))
        assertEquals(listOf("Notiz.kt"), s.queue.value.single().attachments.map { it.name })
        assertTrue(s.attachments.value.isEmpty())
    }

    @Test fun closingAnIdleTabWithPausedQueueAsksFirst() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        val s = busyTabWithQueue(c)
        c.stop(session = s)
        assertTrue(s.queuePaused.value)
        assertFalse(s.busy.value)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        assertTrue(c.requestCloseTab(s.id))
        waitForIdle()
        assertEquals(s.id, c.closeAsk.value)
        onNodeWithText("WARTESCHLANGE NICHT LEER").assertExists()
        // ohne laufenden Auftrag gibt es nichts, was im Hintergrund weiterliefe
        assertEquals(0, onAllNodesWithContentDescription(CLOSE_BACKGROUND).fetchSemanticsNodes().size)
        onNodeWithContentDescription(CLOSE_KEEP).performClick(); waitForIdle()
        assertNull(c.closeAsk.value)
        assertEquals(listOf("zwei"), c.tabById(s.id)!!.queue.value.map { it.text })
        c.requestCloseTab(s.id); waitForIdle()
        onNodeWithContentDescription(CLOSE_STOP).performClick(); waitForIdle()
        assertNull(c.tabById(s.id))
    }

    @Test fun emptiedQueueClosesWithoutAsking() {
        val c = claudia()
        val s = busyTabWithQueue(c)
        c.stop(session = s)
        c.clearQueue(s)
        assertTrue(c.requestCloseTab(s.id))
        assertNull(c.closeAsk.value)
        assertNull(c.tabById(s.id))
    }

    @Test fun busyTabWithQueueOffersAllFourChoices() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        val s = busyTabWithQueue(c)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        c.requestCloseTab(s.id); waitForIdle()
        onNodeWithText("Wartende Aufträge in der Warteschlange: 1").assertExists()
        listOf(CLOSE_KEEP, CLOSE_BACKGROUND, CLOSE_STOP, CLOSE_DELETE).forEach { onNodeWithContentDescription(it).assertExists() }
    }

    @Test fun backgroundRunFailureBringsTheQueueBackIntoTheBar() {
        val c = claudia()
        val s = busyTabWithQueue(c)
        assertTrue(c.resolveCloseTab(s.id, Claudia.CloseChoice.BACKGROUND))
        assertFalse(c.sessions.value.any { it === s })
        answer(1, "FEHLER")
        waitFor("zurück in der Leiste") { c.sessions.value.any { it === s } }
        assertEquals(listOf("zwei"), s.queue.value.map { it.text })
        assertTrue(s.queuePaused.value)
    }

    @Test fun backgroundRunWorksOffTheQueue() {
        val c = claudia()
        val s = busyTabWithQueue(c)
        assertTrue(c.resolveCloseTab(s.id, Claudia.CloseChoice.BACKGROUND))
        answer(1); answer(2)
        waitFor("fertig") { !s.busy.value && s.queue.value.isEmpty() && c.tabById(s.id) == null }
    }
}
