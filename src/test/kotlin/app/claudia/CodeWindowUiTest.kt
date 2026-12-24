package app.claudia

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.*
import java.io.File
import kotlin.system.measureTimeMillis
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Oberfläche des Code-Fensters: Knopf im Tab-Kopf, Dateibaum, Editor, Rückfragen und Prüf-Anfrage. */
@OptIn(ExperimentalTestApi::class)
class CodeWindowUiTest {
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
    private fun ComposeUiTest.state(desc: String) = onNodeWithContentDescription(desc).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription).orEmpty()

    @Test fun everyTabHeaderHasTheButtonForItsOwnTab() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia(); val a = c.activeTab.value
        val b = c.newTab(); c.renameTab(b.id, "Server")
        var popped by mutableStateOf(false)
        setContent { ClaudiaTheme(false) { if (popped) DetachedTabContent(c, a) { null } else ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        onNodeWithContentDescription(CODE_OPEN_ID + "Server").performClick(); waitForIdle()
        assertEquals(setOf(b.id), c.codeWindows.value.keys)
        // Kacheln: je Kachel ein Knopf, gebunden an deren Tab
        c.stage.setLayout(PaneLayout.TWO); waitForIdle()
        onNodeWithContentDescription(CODE_OPEN_ID + "Parser").performClick(); waitForIdle()
        assertEquals(setOf(a.id, b.id), c.codeWindows.value.keys)
        c.requestCloseCodeWindow(a.id); c.detachTab(a.id); popped = true; waitForIdle()
        onNodeWithContentDescription(CODE_OPEN_ID + "Parser").performClick(); waitForIdle()
        assertNotNull(c.codeWindows.value[a.id])
    }

    @Test fun tooltipAppearsAfter400Ms() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        fun tips() = onAllNodes(hasText("Code prüfen"), useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals(400, WINDOW_TIP_DELAY)
        mainClock.autoAdvance = false                                // sonst läuft die Uhr beim Warten über die 400 ms hinaus
        onNodeWithContentDescription(CODE_OPEN_ID + "Parser").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(300); assertEquals(0, tips())
        mainClock.autoAdvance = true
        mainClock.advanceTimeBy(200); waitForIdle(); assertEquals(1, tips())
    }

    @Test fun browseEditSaveAndReview() = runDesktopComposeUiTest(width = 1180, height = 820) {
        val c = claudia(); val s = c.activeTab.value; val root = s.workspace.value
        val f = File(root, "src/Main.kt").apply { parentFile.mkdirs(); writeText("fun main() {\n    println(1)\n}\n") }
        File(root, "build").mkdirs()
        val other = c.newTab(); c.renameTab(other.id, "Server")
        val w = c.openCodeWindow(s.id)!!
        setContent { ClaudiaTheme(false) { CodeWindowContent(c, w) } }
        waitForIdle()
        onNodeWithContentDescription(CODE_REVIEW).assertIsNotEnabled(); assertTrue(!has(CODE_FOLDER + "build"))
        onNodeWithContentDescription(CODE_BUILD_DIRS).performClick()
        waitUntil(5000) { has(CODE_FOLDER + "build") }
        onNodeWithContentDescription(CODE_FOLDER + "src").performClick()
        waitUntil(5000) { has(CODE_FILE + "src/Main.kt") }
        assertEquals("", state(CODE_FILE + "src/Main.kt"))
        // Modell ändert die Datei: Markierung und neuer Inhalt ohne Zutun
        onNodeWithContentDescription(CODE_FILE + "src/Main.kt").performClick()
        waitUntil(5000) { has(CODE_TEXT) }
        f.writeText("fun main() {\n    println(22)\n}\n"); s.changedFiles.value = setOf(f.path)
        waitUntil(5000) { state(CODE_FILE + "src/Main.kt") == CODE_CHANGED && state(CODE_FOLDER + "src") == CODE_CHANGED }
        waitUntil(5000) { w.current!!.text.contains("println(22)") }
        waitForIdle(); assertEquals("1–4", state(CODE_LINES))
        // eigene Änderung
        onNodeWithContentDescription(CODE_SAVE).assertIsNotEnabled()
        onNodeWithContentDescription(CODE_TEXT).performTextReplacement("fun main() {\n    println(3)\n}\n"); waitForIdle()
        assertTrue(CODE_UNSAVED in state(CODE_FILE + "src/Main.kt"))
        onNodeWithContentDescription(CODE_SAVE).assertIsEnabled(); onNodeWithContentDescription(CODE_DISCARD).assertIsEnabled()
        onNodeWithContentDescription(CODE_REVIEW).assertIsEnabled().performClick()
        waitUntil(5000) { s.history.events.value.any { it.kind == app.claudia.agent.HistoryEvent.Kind.PROMPT && "+    println(3)" in it.text } }
        assertTrue(other.history.events.value.none { it.kind == app.claudia.agent.HistoryEvent.Kind.PROMPT })
        waitUntil(5000) { has(CODE_NOTICE) }
        assertEquals("fun main() {\n    println(3)\n}\n", f.readText())
        waitForIdle(); onNodeWithContentDescription(CODE_REVIEW).assertIsNotEnabled()
    }

    @Test fun discardAndCloseAsk() = runDesktopComposeUiTest(width = 1180, height = 820) {
        val c = claudia(); val s = c.activeTab.value; c.newTab()
        val f = File(s.workspace.value, "a.py").apply { writeText("x = 1\n") }
        val w = c.openCodeWindow(s.id)!!; w.open(f)
        var main by mutableStateOf(false)
        setContent { ClaudiaTheme(true) { if (main) ClaudiaApp(c, "DARK", {}, {}) else CodeWindowContent(c, w) } }
        waitForIdle()
        onNodeWithContentDescription(CODE_TEXT).performTextReplacement("x = 2\n"); waitForIdle()
        onNodeWithContentDescription(CODE_DISCARD).performClick(); waitForIdle()
        onNodeWithContentDescription(CODE_DISCARD_CONFIRM).performClick()
        waitUntil(5000) { w.current!!.text == "x = 1\n" }
        waitForIdle(); onNodeWithContentDescription(CODE_TEXT).assertTextEquals("x = 1\n").performTextReplacement("x = 3\n"); waitForIdle()
        c.requestCloseCodeWindow(s.id); waitForIdle()
        onNodeWithContentDescription(CODE_CLOSE_CANCEL).performClick(); waitForIdle(); assertNotNull(c.codeWindows.value[s.id])
        // Tab schließen: die Rückfrage steht im Hauptfenster
        main = true; waitForIdle()
        c.requestCloseTab(s.id); waitForIdle()
        onNodeWithContentDescription(CODE_CLOSE_SAVE).performClick(); waitForIdle()
        assertEquals("x = 3\n", f.readText()); assertNull(c.tabById(s.id)); assertTrue(c.codeWindows.value.isEmpty())
    }

    /** „Folge der KI“: Live-Vorschau, Sprung zur Änderung, Pause bei eigenen Änderungen und Umschalter. */
    @Test fun followsTheModelAndPausesForOwnChanges() = runDesktopComposeUiTest(width = 1180, height = 820) {
        val c = claudia(); val s = c.activeTab.value; val root = s.workspace.value
        val old = (1..300).joinToString("") { "val z$it = $it\n" }
        val a = File(root, "a.kt").apply { writeText(old) }; File(root, "b.kt").writeText("b\n")
        val w = c.openCodeWindow(s.id)!!
        setContent { ClaudiaTheme(false) { CodeWindowContent(c, w) } }
        waitForIdle()
        assertEquals("an", state(CODE_FOLLOW)); assertEquals("Folge der KI: wartet auf Änderungen", state(CODE_STATUS))
        val edit = app.claudia.llm.FileEdit("a.kt", old = "val z200 = 200\n", new = "val neu = 1\nval neu2")
        w.onTool(app.claudia.llm.ToolEvent.Writing("1", edit, false)); waitForIdle()
        assertEquals("KI schreibt: a.kt …", state(CODE_STATUS)); assertEquals("1–302", state(CODE_LINES).substringBefore(" · "))
        assertTrue(state(CODE_LINES), state(CODE_LINES).endsWith("neu: 200–201"))
        onNodeWithContentDescription(CODE_FILE + "a.kt").assertIsSelected()
        fun blue() = onNodeWithContentDescription(CODE_LINES).captureToImage().toPixelMap().let { p -> (0 until p.height).count { p[p.width - 2, it] == BauhausLight.blue } }
        assertTrue("Sprung zur Änderung, Randstreifen sichtbar: ${blue()}", blue() in 20..60)
        // Vorschau ist nur Anzeige: Eingaben ändern weder sie noch die Datei darunter
        runCatching { onNodeWithContentDescription(CODE_TEXT).performTextReplacement("x") }; waitForIdle()
        assertTrue(!w.dirty && "val neu2" in w.shownLive!!.text); assertEquals("1–302", state(CODE_LINES).substringBefore(" · "))
        // fertig: gespeicherte Datei, dieselbe Stelle, wieder bearbeitbar
        a.writeText(old.replace("val z200 = 200\n", "val neu = 1\nval neu2 = 2\n")); w.onTool(app.claudia.llm.ToolEvent.Finished("1", true, a.path)); waitForIdle()
        assertTrue(w.current!!.text.contains("val neu2 = 2")); assertTrue(blue() in 20..60)
        // eigene Änderung: Pause mit Hinweis, kein Umschalten
        onNodeWithContentDescription(CODE_TEXT).performTextReplacement("meins\n"); waitForIdle()
        assertEquals("pausiert", state(CODE_FOLLOW)); assertEquals("", state(CODE_FILE + "b.kt"))
        w.onTool(app.claudia.llm.ToolEvent.Writing("2", app.claudia.llm.FileEdit("b.kt", "neu"), false)); waitForIdle()
        assertTrue(state(CODE_STATUS), state(CODE_STATUS).let { "KI schreibt: b.kt" in it && "pausiert" in it })
        onNodeWithContentDescription(CODE_TEXT).assertTextEquals("meins\n"); onNodeWithContentDescription(CODE_FILE + "a.kt").assertIsSelected()
        // nach dem Speichern folgt das Fenster wieder
        onNodeWithContentDescription(CODE_SAVE).performClick()
        waitUntil(5000) { state(CODE_FOLLOW) == "an" }
        waitForIdle(); onNodeWithContentDescription(CODE_TEXT).assertTextEquals("neu")
        onNodeWithContentDescription(CODE_FOLLOW).performClick(); waitForIdle()
        assertEquals("aus", state(CODE_FOLLOW)); onNodeWithContentDescription(CODE_TEXT).assertTextEquals("meins\n")
    }

    /** Größte erlaubte Dateien: kein Absturz durch Layout-Grenzen, Tippen bleibt brauchbar, Scrollbalken in beiden Richtungen. */
    @Test fun largeFilesStayUsable() = runDesktopComposeUiTest(width = 1180, height = 820) {
        val c = claudia(); val s = c.activeTab.value
        val f = File(s.workspace.value, "Gross.kt").apply { writeText((1 until app.claudia.code.CodeFiles.MAX_LINES).joinToString("\n") { "val zeile$it = \"wert $it\" // Hinweis" } + "x".repeat(3000)) }
        val coloured = File(s.workspace.value, "Bunt.kt").apply { writeText((1..3300).joinToString("\n") { "val zeile$it = \"wert $it\" // Hinweis" }) }
        val w = c.openCodeWindow(s.id)!!
        setContent { ClaudiaTheme(false) { CodeWindowContent(c, w) } }
        for (file in listOf(f, coloured)) {
            w.open(file); waitForIdle()
            onNodeWithContentDescription(CODE_V_SCROLL).assertExists()
            val ms = measureTimeMillis { repeat(5) { w.current!!.text = "a" + w.current!!.text; waitForIdle() } } / 5
            println("CODE-FENSTER ${file.name}: ${file.length()} B, $ms ms je Eingabe")
            assertTrue("$ms ms je Eingabe", ms < 1000)
        }
        w.open(f); waitForIdle(); onNodeWithContentDescription(CODE_H_SCROLL).assertExists()
        onNodeWithContentDescription(CODE_V_SCROLL).fetchSemanticsNode().let { assertEquals(6f, it.size.width / it.layoutInfo.density.density, 0.5f) }
    }
}
