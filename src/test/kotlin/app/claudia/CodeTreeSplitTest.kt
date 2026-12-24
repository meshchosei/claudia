package app.claudia

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.FileEdit
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolEvent
import app.claudia.ui.*
import java.io.File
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

/** Einklappbarer Dateibaum im Code-Inspektor und ziehbare Trennlinien. */
@OptIn(ExperimentalTestApi::class)
class CodeTreeSplitTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(dir: File = tmp.newFolder()): Claudia = Claudia(Config(dir), FakeHttp(), object : ChatBackend {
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
    /** Trennlinie in mehreren Schritten um [dx] Pixel ziehen; gegriffen wird genau auf der Linie. */
    private fun ComposeUiTest.dragSplit(desc: String, dx: Float) {
        val r = bounds(desc); val from = Offset(r.left + 0.5f, r.center.y)
        onRoot().performMouseInput { moveTo(from); press(); repeat(5) { moveBy(Offset(dx / 5, 0f)) }; release() }
        waitForIdle()
    }

    @Test fun treeCollapsesToARailAndStaysCollapsed() = listOf(false, true).forEach { dark ->
        runDesktopComposeUiTest(width = 1180, height = 820) {
            val dir = tmp.newFolder()
            val c = claudia(dir); val s = c.activeTab.value; val root = s.workspace.value
            File(root, "a.kt").writeText("val a = 1\n"); File(root, "build").mkdirs()
            val w = c.openCodeWindow(s.id)!!; w.open(File(root, "a.kt"))
            setContent { ClaudiaTheme(dark) { CodeWindowContent(c, w) } }
            waitForIdle()
            assertEquals(220f, bounds(CODE_TREE).width, 1f); assertFalse(has(CODE_TREE_RAIL))
            val before = bounds(CODE_LINES).left
            shot("tree-open-$dark")
            onNodeWithContentDescription(CODE_TREE_COLLAPSE).performClick(); waitForIdle()
            assertFalse(has(CODE_TREE)); assertFalse(has(CODE_TREE_SPLIT)); assertTrue(Config(dir).codeTreeCollapsed)
            val rail = bounds(CODE_TREE_RAIL)
            assertEquals("Streifen samt Linie", 38f, bounds(CODE_LINES).left - rail.left, 0.5f)
            assertTrue(bounds(CODE_LINES).left < before - 150)
            // Fläche und 1-px-Linie
            val px = onRoot().captureToImage().toPixelMap(); val colors = if (dark) BauhausDark else BauhausLight
            val y = (rail.bottom - 20).toInt()
            assertEquals(colors.line, px[rail.right.toInt(), y]); assertTrue(px[rail.right.toInt() - 1, y] != colors.line)
            // Symbole untereinander, alle im Streifen
            val icons = listOf(CODE_TREE_EXPAND, CODE_BUILD_DIRS, CODE_TREE_REFRESH).map { bounds(it) }
            icons.zipWithNext { a, b -> assertTrue(a.bottom <= b.top) }
            icons.forEach { assertTrue("$it in $rail", it.left >= rail.left && it.right <= rail.right) }
            shot("tree-rail-$dark")
            // Filter wirkt auch eingeklappt
            onNodeWithContentDescription(CODE_BUILD_DIRS).assertIsNotSelected().performClick()
            waitUntil(5000) { w.showBuild }
            // neuer Start: weiter eingeklappt
            assertFalse(claudia(dir).codeTreeOpen.value)
            onNodeWithContentDescription(CODE_TREE_EXPAND).performClick(); waitForIdle()
            assertTrue(has(CODE_FOLDER + "build")); assertEquals(before, bounds(CODE_LINES).left, 0.5f); assertFalse(Config(dir).codeTreeCollapsed)
        }
    }

    @Test fun railTooltipAppearsBesideAfter400Ms() = runDesktopComposeUiTest(width = 1180, height = 820) {
        val c = claudia(); val w = c.openCodeWindow(c.activeTab.value.id)!!; c.setCodeTreeOpen(false)
        setContent { ClaudiaTheme(false) { CodeWindowContent(c, w) } }
        waitForIdle()
        fun tips() = onAllNodes(hasText(CODE_TREE_EXPAND), useUnmergedTree = true).fetchSemanticsNodes()
        mainClock.autoAdvance = false
        onNodeWithContentDescription(CODE_TREE_EXPAND).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(300); assertEquals(0, tips().size)
        mainClock.autoAdvance = true
        mainClock.advanceTimeBy(200); waitForIdle(); assertEquals(1, tips().size)
        // am linken Fensterrand rechts neben dem Symbol, sonst wie bisher links davon
        val pos = TipPosition(above = false, gap = 8, beside = true); val win = IntSize(800, 600); val tip = IntSize(100, 20)
        assertEquals(IntOffset(42, 5), pos.calculatePosition(IntRect(4, 0, 34, 30), win, LayoutDirection.Ltr, tip))
        assertEquals(IntOffset(652, 5), pos.calculatePosition(IntRect(760, 0, 790, 30), win, LayoutDirection.Ltr, tip))
    }

    @Test fun dotShowsModelChangesSinceCollapsing() = runDesktopComposeUiTest(width = 1180, height = 820) {
        val c = claudia(); val s = c.activeTab.value; val f = File(s.workspace.value, "a.kt").apply { writeText("val a = 1\n") }
        val w = c.openCodeWindow(s.id)!!
        fun write(id: String, text: String) {
            w.onTool(ToolEvent.Writing(id, FileEdit("a.kt", text), true)); f.writeText(text); w.onTool(ToolEvent.Finished(id, true, f.path))
        }
        setContent { ClaudiaTheme(false) { CodeWindowContent(c, w) } }
        waitForIdle()
        write("1", "val a = 2\n"); waitForIdle(); assertFalse("aufgeklappt kein Punkt", has(CODE_TREE_NEWS))
        onNodeWithContentDescription(CODE_TREE_COLLAPSE).performClick(); waitForIdle()
        assertFalse("nur Änderungen nach dem Einklappen", has(CODE_TREE_NEWS))
        // eigenes Speichern und fehlgeschlagene Aufrufe zählen nicht
        w.current!!.text = "val a = 3\n"; assertTrue(w.save(w.current!!)); w.onTool(ToolEvent.Finished("x", false, f.path)); waitForIdle()
        assertFalse(has(CODE_TREE_NEWS))
        // dieselbe Datei noch einmal
        write("2", "val a = 4\n"); waitForIdle()
        assertTrue(has(CODE_TREE_NEWS))
        val icon = bounds(CODE_TREE_REFRESH); val dot = bounds(CODE_TREE_NEWS)
        assertTrue(dot.left >= icon.left && dot.right <= icon.right && dot.width in 5f..7f)
        assertEquals(BauhausLight.blue, onRoot().captureToImage().toPixelMap()[dot.center.x.toInt(), dot.center.y.toInt()])
        shot("tree-news")
        onNodeWithContentDescription(CODE_TREE_REFRESH).performClick()
        waitUntil(5000) { !w.treeNews }; waitForIdle(); assertFalse(has(CODE_TREE_NEWS))
        // Shell-Befehle: Gesehenes nicht noch einmal melden, Neues schon
        f.setLastModified(System.currentTimeMillis() - 60_000)
        w.filesChanged(setOf(f.path), emptySet()); assertFalse(w.treeNews)
        val n = File(s.workspace.value, "neu.bin").apply { writeBytes(byteArrayOf(0, 1)); setLastModified(1_000_000) }
        w.filesChanged(setOf(n.path), setOf(n.path)); waitForIdle(); assertTrue(has(CODE_TREE_NEWS))
    }

    @Test fun treeSplitterStaysWithinItsLimits() = runDesktopComposeUiTest(width = 1180, height = 820) {
        val dir = tmp.newFolder()
        val c = claudia(dir); val s = c.activeTab.value
        val f = File(s.workspace.value, "a.kt").apply { writeText("val a = 1\n") }
        val w = c.openCodeWindow(s.id)!!; w.open(f)
        setContent { ClaudiaTheme(false) { CodeWindowContent(c, w) } }
        waitForIdle()
        assertEquals(6f, bounds(CODE_TREE_SPLIT).width, 0.1f)
        assertEquals("Greifzone beginnt auf der Linie", bounds(CODE_TREE).right, bounds(CODE_TREE_SPLIT).left, 0.5f)
        dragSplit(CODE_TREE_SPLIT, 100f)
        assertEquals("folgt dem Zeiger genau", 320f, bounds(CODE_TREE).width, 1f); assertEquals(320f, Config(dir).codeTreeWidth!!, 1f)
        dragSplit(CODE_TREE_SPLIT, 700f); assertEquals("höchstens die Hälfte", 590f, bounds(CODE_TREE).width, 1f)
        dragSplit(CODE_TREE_SPLIT, -560f); assertEquals("mindestens 140 dp", 140f, bounds(CODE_TREE).width, 1f)
        shot("tree-min")
        listOf(CODE_BUILD_DIRS, CODE_TREE_REFRESH, CODE_TREE_COLLAPSE).forEach { assertTrue(it, bounds(it).right <= bounds(CODE_TREE).right && bounds(it).left >= 0f) }
        // Breite übersteht Einklappen und Neustart
        dragSplit(CODE_TREE_SPLIT, 60f)
        onNodeWithContentDescription(CODE_TREE_COLLAPSE).performClick(); waitForIdle()
        onNodeWithContentDescription(CODE_TREE_EXPAND).performClick(); waitForIdle()
        assertEquals(200f, bounds(CODE_TREE).width, 1f); assertEquals(200f, claudia(dir).codeTreeWidth.value!!, 1f)
        // Tastatur, dann Doppelklick = Standard
        onNodeWithContentDescription(CODE_TREE_SPLIT).performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithContentDescription(CODE_TREE_SPLIT).performKeyInput { pressKey(Key.DirectionRight) }; waitForIdle()
        assertEquals(216f, bounds(CODE_TREE).width, 1f)
        onNodeWithContentDescription(CODE_TREE_SPLIT).performMouseInput { doubleClick() }; waitForIdle()
        assertEquals(220f, bounds(CODE_TREE).width, 1f); assertNull(Config(dir).codeTreeWidth)
    }

    @Test fun widthRulesForNarrowInspectors() {
        assertEquals(220.dp, codeTreeWidth(null, 1180.dp)); assertEquals(140.dp, codeTreeWidth(null, 400.dp))
        assertEquals("im schmaleren Fenster begrenzt", 300.dp, codeTreeWidth(500f, 600.dp)); assertEquals(500.dp, codeTreeWidth(500f, 1180.dp))
        assertEquals("die Hälfte geht vor", 100.dp, codeTreeWidth(null, 200.dp))
        val cfg = Config(tmp.newFolder())
        cfg["code_tree_width"] = "NaN"; cfg["code_chat_share"] = "viel"; assertNull(cfg.codeTreeWidth); assertNull(cfg.codeChatShare)
        cfg["code_chat_share"] = "5"; assertEquals(0.7f, cfg.codeChatShare!!, 0f)
    }

    @Test fun chatSplitterMovesBetween20And70PercentAndResets() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val dir = tmp.newFolder()
        val c = claudia(dir); val s = c.activeTab.value
        val f = File(s.workspace.value, "a.kt").apply { writeText("val a = 1\n") }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle(); assertFalse(has(CODE_CHAT_SPLIT))
        val total = bounds(CHAT_PANE).width
        c.openCodeWindow(s.id)!!.open(f); waitForIdle()
        fun share() = bounds(CHAT_PANE).width / total
        assertEquals(1 / 3f, share(), 0.005f); assertEquals(6f, bounds(CODE_CHAT_SPLIT).width, 0.1f)
        val before = bounds(CHAT_PANE).width
        dragSplit(CODE_CHAT_SPLIT, 100f); assertEquals(before + 100, bounds(CHAT_PANE).width, 1.5f)
        assertEquals("nahtlos", bounds(CHAT_PANE).right, bounds(CODE_DOCKED).left, 1f)
        shot("chat-split")
        assertEquals(share(), Config(dir).codeChatShare!!, 0.005f)
        dragSplit(CODE_CHAT_SPLIT, 900f); assertEquals(0.7f, share(), 0.005f)
        shot("chat-max")
        dragSplit(CODE_CHAT_SPLIT, -1100f); assertEquals(0.2f, share(), 0.005f)
        shot("chat-min")
        assertEquals("20 %", onNodeWithContentDescription(CODE_CHAT_SPLIT).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(0.2f, claudia(dir).codeChatShare.value!!, 0f)
        onNodeWithContentDescription(CODE_CHAT_SPLIT).performMouseInput { doubleClick() }; waitForIdle()
        assertEquals(1 / 3f, share(), 0.005f); assertNull(Config(dir).codeChatShare)
        // ohne Code-Inspektor gehört dem Gespräch wieder die ganze Breite
        c.setCodeChatShare(0.5f); c.requestCloseCodeWindow(s.id); waitForIdle(); assertEquals(total, bounds(CHAT_PANE).width, 0.5f)
    }

    /** Kleinstes Hauptfenster mit den äußersten Teilungen: nichts stürzt ab, der Kopf des Inspektors bleibt bedienbar. */
    @Test fun extremesFitIntoTheSmallestWindow() = runDesktopComposeUiTest(width = 1000, height = 640) {
        val c = claudia(); val s = c.activeTab.value
        val f = File(s.workspace.value, "a.kt").apply { writeText("val a = 1\n") }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        c.openCodeWindow(s.id)!!.open(f)
        for (share in listOf(0.7f, 0.2f)) for (open in listOf(true, false)) {
            c.setCodeChatShare(share); c.setCodeTreeOpen(open); waitForIdle()
            shot("small-$share-$open")
            val code = bounds(CODE_DOCKED)
            listOf(CODE_POP, CODE_CLOSE, if (open) CODE_TREE_COLLAPSE else CODE_TREE_EXPAND).forEach { d ->
                val r = bounds(d); assertTrue("$share $d: $r in $code", r.left >= code.left && r.right <= code.right && r.width > 15f)
            }
        }
    }
}
