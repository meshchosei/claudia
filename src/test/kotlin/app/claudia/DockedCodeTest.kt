package app.claudia

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.*
import java.io.File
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

/** Code-Inspektor im Hauptfenster (1/3 Gespräch, 2/3 Code), Herauslösen und Zurückholen. */
@OptIn(ExperimentalTestApi::class)
class DockedCodeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(): Claudia = Claudia(Config(tmp.newFolder()), FakeHttp(), object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
    }, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), autoFollowUp = false, gui = true).also {
        apps += it; it.setWorkspace(tmp.newFolder()); it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        it.renameTab(it.activeTab.value.id, "Parser")
    }

    private fun ComposeUiTest.has(desc: String) = onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.bounds(desc: String) = onNodeWithContentDescription(desc).fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.shot(name: String) {
        System.getProperty("claudia.shots")?.let { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
    }

    @Test fun opensBesideTheChatInOneThirdToTwoThirds() = listOf(false, true).forEach { dark ->
        runDesktopComposeUiTest(width = 1600, height = 900) {
            val c = claudia(); val s = c.activeTab.value
            File(s.workspace.value, "Main.kt").writeText("/** Start. */\nfun main() {\n    val n = 42\n    println(\"Hallo \$n\")\n}\n")
            s.history.add(HistoryEvent.Kind.PROMPT, "Bitte ein Programm"); s.history.add(HistoryEvent.Kind.ANSWER, "Fertig.")
            setContent { ClaudiaTheme(dark) { ClaudiaApp(c, if (dark) "DARK" else "LIGHT", {}, {}) } }
            waitForIdle()
            val alone = bounds(CHAT_PANE)
            onNodeWithContentDescription(CODE_OPEN_ID + "Parser").performClick(); waitForIdle()
            assertTrue(c.codeDocked(s.id)); assertSame(c.codeWindows.value[s.id], c.dockedCode())
            val chat = bounds(CHAT_PANE); val code = bounds(CODE_DOCKED)
            assertEquals("Verhältnis 1/3 : 2/3", 2f, code.width / chat.width, 0.01f)
            assertEquals("nahtlos nebeneinander", chat.right, code.left, 1f)
            assertEquals(alone.left, chat.left, 0.5f); assertEquals(alone.right, code.right, 1f); assertEquals(alone.height, code.height, 0.5f)
            // Dateibaum links, Code rechts daneben
            waitUntil(5000) { has(CODE_FILE + "Main.kt") }
            onNodeWithContentDescription(CODE_FILE + "Main.kt").performClick()
            waitUntil(5000) { has(CODE_TEXT) }
            waitForIdle()
            assertTrue(bounds(CODE_TREE).right <= bounds(CODE_LINES).left)
            // genau eine 1-px-Trennlinie zwischen Gespräch und Code
            val px = onRoot().captureToImage().toPixelMap(); val line = (if (dark) BauhausDark else BauhausLight).line
            val y = (code.top + 14).toInt()
            assertEquals(1, ((chat.right - 3).toInt()..(chat.right + 3).toInt()).count { px[it, y] == line })
            shot("docked-$dark")
            onNodeWithContentDescription(CODE_CLOSE).performClick(); waitForIdle()
            assertTrue(c.codeWindows.value.isEmpty()); assertEquals(alone, bounds(CHAT_PANE))
        }
    }

    @Test fun popsOutAndDocksAgainWithoutLosingAnything() = runDesktopComposeUiTest(width = 1400, height = 900) {
        val c = claudia(); val s = c.activeTab.value
        val f = File(s.workspace.value, "a.py").apply { writeText("x = 1\n") }
        var window by mutableStateOf(false)                          // Inhalt des eigenen Fensters statt des Hauptfensters
        setContent { ClaudiaTheme(false) { if (window) CodeWindowContent(c, c.codeWindows.value.getValue(s.id)) else ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        val w = c.openCodeWindow(s.id)!!; w.open(f); w.current!!.text = "x = 2\n"; waitForIdle()
        assertFalse(has(CODE_DOCK))
        onNodeWithContentDescription(CODE_POP).performClick(); waitForIdle()
        assertFalse(has(CODE_DOCKED)); assertFalse(c.codeDocked(s.id)); assertEquals(setOf(s.id), c.codePopped.value)
        assertEquals("Fenster wird nach vorn geholt", s.id, c.codeRaise.value.first)
        window = true; waitForIdle()
        assertFalse(has(CODE_POP)); onNodeWithContentDescription(CODE_TEXT).assertTextEquals("x = 2\n")
        onNodeWithContentDescription(CODE_DOCK).performClick(); window = false; waitForIdle()
        assertTrue(has(CODE_DOCKED)); assertSame(w, c.dockedCode()); assertTrue(w.dirty)
        onNodeWithContentDescription(CODE_TEXT).assertTextEquals("x = 2\n")
    }

    @Test fun withTilesItOpensAsOwnWindowAndDockingIsDimmed() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia(); val s = c.activeTab.value; c.newTab(); c.selectTab(s.id)
        c.stage.setLayout(PaneLayout.TWO)
        var window by mutableStateOf(false)
        setContent { ClaudiaTheme(false) { if (window) CodeWindowContent(c, c.codeWindows.value.getValue(s.id)) else ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        onNodeWithContentDescription(CODE_OPEN_ID + "Parser").performClick(); waitForIdle()
        assertFalse(has(CODE_DOCKED)); assertNull(c.dockedCode()); assertEquals(s.id, c.codeRaise.value.first)
        window = true; waitForIdle()
        onNodeWithContentDescription(CODE_DOCK).assertIsNotEnabled().performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(600); waitForIdle()
        onNodeWithText(CODE_DOCK_TILES, useUnmergedTree = true).assertExists()
        assertFalse(c.dockCode(s.id))
        // Einzelansicht: das Fenster bleibt, bis es zurückgeholt wird
        c.stage.setLayout(PaneLayout.ONE); waitForIdle(); assertFalse(c.codeDocked(s.id))
        onNodeWithContentDescription(CODE_DOCK).assertIsEnabled().performClick(); waitForIdle()
        assertTrue(c.codeDocked(s.id))
        // angedockt und dann Kacheln: vorübergehend eigenes Fenster
        c.stage.setLayout(PaneLayout.THREE); assertFalse(c.codeDocked(s.id)); assertNotNull(c.codeWindows.value[s.id])
        c.stage.setLayout(PaneLayout.ONE); assertTrue(c.codeDocked(s.id))
    }

    @Test fun belongsToItsTabAndToDetachedTabsAsWindow() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia(); val a = c.activeTab.value; val b = c.newTab(); c.selectTab(a.id)
        val wa = c.openCodeWindow(a.id)!!
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle(); assertTrue(has(CODE_WINDOW + a.id))
        c.selectTab(b.id); waitForIdle()
        assertFalse("anderer Tab sieht ihn nicht", has(CODE_DOCKED)); assertNull(c.dockedCode())
        val wb = c.openCodeWindow(b.id)!!; waitForIdle()
        assertTrue(has(CODE_WINDOW + b.id)); assertFalse(has(CODE_WINDOW + a.id)); assertTrue(wa !== wb)
        c.selectTab(a.id); waitForIdle(); assertSame(wa, c.dockedCode()); assertTrue(has(CODE_WINDOW + a.id))
        // herausgelöster Chat-Tab: Code-Inspektor als eigenes Fenster
        c.detachTab(a.id); waitForIdle()
        assertFalse(c.codeDocked(a.id)); assertFalse(c.dockCode(a.id)); assertFalse(has(CODE_WINDOW + a.id))
        c.closeTab(a.id); assertEquals(setOf(b.id), c.codeWindows.value.keys)
    }

    @Test fun keysAndQuestionsStayWithTheInspector() = runDesktopComposeUiTest(width = 1400, height = 900) {
        val c = claudia(); val s = c.activeTab.value; c.newTab(); c.selectTab(s.id)
        val f = File(s.workspace.value, "a.py").apply { writeText("x = 1\n") }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        val w = c.openCodeWindow(s.id)!!; w.open(f); waitForIdle()
        onNodeWithContentDescription(CODE_TEXT).performClick(); waitForIdle()
        assertTrue(c.codeFocused)
        w.current!!.text = "x = 2\n"; waitForIdle()
        // Strg+W fragt nach den Änderungen und lässt den Chat-Tab offen; Esc bricht die Rückfrage ab
        assertTrue(tabKey(c, Key.W, ctrl = true)); waitForIdle()
        assertTrue(has(CODE_CLOSE_DIALOG)); assertNotNull(c.tabById(s.id))
        assertTrue(handleShortcut(c, Key.Escape)); waitForIdle(); assertFalse(has(CODE_CLOSE_DIALOG)); assertNotNull(c.dockedCode())
        onNodeWithContentDescription(CODE_DISCARD).performClick(); waitForIdle(); assertTrue(has(CODE_DISCARD_CONFIRM))
        assertTrue(handleShortcut(c, Key.Escape)); waitForIdle(); assertFalse(has(CODE_DISCARD_CONFIRM)); assertTrue(w.dirty)
        w.discard(w.current!!); waitForIdle()
        onNodeWithContentDescription(CODE_TEXT).performClick(); waitForIdle()
        assertTrue(tabKey(c, Key.W, ctrl = true)); waitForIdle()
        assertNull(c.dockedCode()); assertNotNull(c.tabById(s.id)); assertFalse(c.codeFocused)
    }

    /** Beim Zurückkehren zum Tab darf der Editor den Fokus nicht nehmen: Getipptes gehört ins Gespräch. */
    @Test fun returningToTheTabDoesNotFocusTheEditor() = runDesktopComposeUiTest(width = 1400, height = 900) {
        val c = claudia(); val a = c.activeTab.value; val b = c.newTab(); c.selectTab(a.id)
        val f = File(a.workspace.value, "a.py").apply { writeText("x = 1\n") }
        c.openCodeWindow(a.id)!!.open(f)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle(); c.selectTab(b.id); waitForIdle(); c.selectTab(a.id); waitForIdle()
        assertTrue(has(CODE_TEXT))
        assertEquals(false, onNodeWithContentDescription(CODE_TEXT).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused))
    }

    /** Kleinstes Hauptfenster: Verhältnis bleibt, alle Knöpfe liegen vollständig im Inspektor. */
    @Test fun fitsIntoTheSmallestWindow() = runDesktopComposeUiTest(width = 1000, height = 640) {
        val c = claudia(); val s = c.activeTab.value
        File(s.workspace.value, "Main.kt").writeText("fun main() {}\n")
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        c.openCodeWindow(s.id); waitForIdle()
        val code = bounds(CODE_DOCKED); val chat = bounds(CHAT_PANE)
        assertEquals(2f, code.width / chat.width, 0.01f)
        listOf(CODE_FOLLOW, CODE_DISCARD, CODE_SAVE, CODE_REVIEW, CODE_POP, CODE_CLOSE).forEach { d ->
            val r = bounds(d)
            assertTrue("$d: $r in $code", r.left >= code.left && r.right <= code.right && r.width > 15f && r.height > 15f)
        }
        assertTrue("Knöpfe über dem Dateibaum", bounds(CODE_REVIEW).bottom <= bounds(CODE_TREE).top)
        assertFalse("Banner nur, wenn es ganz passt", has(CHAT_BANNER))
        val field = bounds(CHAT_INPUT)
        shot("docked-small")
        assertTrue("Eingabefeld bleibt nutzbar: ${field.width}", field.width > 90f && field.right <= chat.right)
    }
}
