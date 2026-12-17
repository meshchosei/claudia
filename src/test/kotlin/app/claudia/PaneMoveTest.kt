package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.PANE_CLOSE
import app.claudia.ui.PANE_MOVE_LEFT
import app.claudia.ui.PANE_NEW_TAB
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

/** v1.5.2: Kacheln über das Pfeil-Symbol nach links verschieben. */
@OptIn(ExperimentalTestApi::class)
class PaneMoveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; I18n.lang = Lang.DE }

    private fun claudia(configDir: File = tmp.newFolder()): Claudia {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
        }
        val home = tmp.newFolder()
        return Claudia(Config(configDir), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun stage(layout: PaneLayout, vararg ids: String?) = WorkStage().apply {
        setLayout(layout)
        ids.forEachIndexed { i, id -> if (id != null) assign(i, id) }
    }
    private fun WorkStage.order() = assigned.value.take(layout.value.panes)

    // ---------------------------------------------------------------- Logik

    @Test fun movesOnePositionToTheLeft() {
        val s = stage(PaneLayout.THREE, "a", "b", "c")
        s.moveLeft(2); assertEquals(listOf("a", "c", "b"), s.order())
        s.moveLeft(1); assertEquals(listOf("c", "a", "b"), s.order())
    }

    @Test fun firstPaneWrapsToTheEndAndOthersMoveUp() {
        val two = stage(PaneLayout.TWO, "a", "b")
        two.moveLeft(0); assertEquals(listOf("b", "a"), two.order())
        val three = stage(PaneLayout.THREE, "a", "b", "c")
        three.moveLeft(0); assertEquals(listOf("b", "c", "a"), three.order())
        val grid = stage(PaneLayout.GRID, "a", "b", "c", "d")
        grid.moveLeft(0); assertEquals(listOf("b", "c", "d", "a"), grid.order())
    }

    @Test fun gridTileTravelsThroughAllPositions() {
        val s = stage(PaneLayout.GRID, "a", "b", "c", "x")
        val path = mutableListOf(s.order().indexOf("x"))
        repeat(4) { s.moveLeft(s.order().indexOf("x")); path += s.order().indexOf("x") }
        assertEquals(listOf(3, 2, 1, 0, 3), path)
        assertEquals(setOf("a", "b", "c", "x"), s.order().toSet())
    }

    @Test fun emptyPanesFocusAndHiddenPanesAreKept() {
        // leere Kachel (Tab geschlossen) wandert mit und bleibt leer
        val s = stage(PaneLayout.THREE, "a", "b", "c")
        s.vacate("b")
        assertEquals(setOf(1), s.vacated.value)
        s.moveLeft(2)
        assertEquals(listOf("a", "c", null), s.order()); assertEquals(setOf(2), s.vacated.value)
        s.moveLeft(0)
        assertEquals(listOf("c", null, "a"), s.order()); assertEquals(setOf(1), s.vacated.value)
        // Fokus folgt seinem Tab
        val f = stage(PaneLayout.THREE, "a", "b", "c")
        assertEquals(2, f.focus); f.moveLeft(2); assertEquals(1, f.focus); f.moveLeft(0); assertEquals(0, f.focus)
        // Kacheln außerhalb des Layouts bleiben, wie sie sind
        val h = stage(PaneLayout.GRID, "a", "b", "c", "d").apply { setLayout(PaneLayout.TWO) }
        h.moveLeft(0); assertEquals(listOf("b", "a", "c", "d"), h.assigned.value)
    }

    @Test fun ignoresSingleViewAndInvalidPanesAndReportsChanges() {
        val s = stage(PaneLayout.ONE, "a", "b")
        var changes = 0; s.onChange = { changes++ }
        s.moveLeft(0); assertEquals(listOf("a", "b", null, null), s.assigned.value)
        s.setLayout(PaneLayout.TWO); changes = 0
        s.moveLeft(-1); s.moveLeft(2); assertEquals(0, changes)
        s.moveLeft(1); assertEquals(listOf("b", "a"), s.order()); assertEquals(1, changes)
    }

    // ---------------------------------------------------------------- Oberfläche

    @Test fun arrowMovesTilesInTheGridAndOrderSurvivesRestart() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val dir = tmp.newFolder()
        val c = claudia(dir)
        val first = c.activeTab.value
        val ids = listOf(first.id) + List(3) { c.newTab().id }
        c.selectTab(first.id)
        c.stage.setLayout(PaneLayout.GRID)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        fun order() = c.stage.assigned.value
        fun move(pane: Int) { onNodeWithContentDescription(PANE_MOVE_LEFT + pane).performClick(); waitForIdle() }
        assertEquals(ids, order())
        val x = ids[3]
        move(4); assertEquals(2, order().indexOf(x))
        assertEquals("verschobener Tab ist der angezeigte", x, c.activeTab.value.id)
        move(3); assertEquals(1, order().indexOf(x))
        move(2); assertEquals(listOf(x, ids[0], ids[1], ids[2]), order())
        move(1); assertEquals(ids, order())
        move(1); assertEquals(listOf(ids[1], ids[2], ids[3], ids[0]), order())
        // sofort geschrieben, ohne sauberes Beenden
        val panes = JSONObject(File(dir, TABS_FILE).readText()).getJSONObject("stage").getJSONArray("panes")
        assertEquals(order(), (0 until 4).map { panes.getJSONObject(it).getString("id") })
        c.shutdown()
        val after = claudia(dir)
        assertEquals(PaneLayout.GRID, after.stage.layout.value); assertEquals(order(), after.stage.assigned.value)
    }

    @Test fun tileMovesIntoAnEmptyPane() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(PANE_NEW_TAB + 2).assertExists()
        onNodeWithContentDescription(PANE_MOVE_LEFT + 1).performClick(); waitForIdle()
        onNodeWithContentDescription(PANE_NEW_TAB + 1).assertExists()
        assertEquals(listOf(null, c.activeTab.value.id), c.stage.assigned.value.take(2))
    }

    @Test fun arrowSitsRightBeforeTheCloseButtonEvenInNarrowTiles() = runDesktopComposeUiTest(width = 1200, height = 800) {
        val c = claudia()
        c.newTab(); c.newTab()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(PANE_MOVE_LEFT + 1).assertDoesNotExist()                 // Einzelansicht: kein Pfeil
        c.stage.setLayout(PaneLayout.THREE); waitForIdle()
        (1..3).forEach { n ->
            onNodeWithContentDescription(PANE_MOVE_LEFT + n).assertIsDisplayed()
            val arrow = onNodeWithContentDescription(PANE_MOVE_LEFT + n).getBoundsInRoot()
            val close = onNodeWithContentDescription(PANE_CLOSE + n).getBoundsInRoot()
            assertTrue("$arrow / $close", close.left - arrow.right in (-1).dp..4.dp)
            assertEquals(close.right - close.left, arrow.right - arrow.left)
            assertEquals(close.top, arrow.top)
        }
    }

    private fun tooltip(lang: Lang, text: String) = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.newTab(); c.setLanguage(lang)
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(PANE_MOVE_LEFT + 2).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(1000); waitForIdle()
        onNodeWithText(text).assertExists()
    }

    @Test fun germanTooltip() = tooltip(Lang.DE, "Kachel nach links verschieben")
    @Test fun englishTooltip() = tooltip(Lang.EN, "Move pane left")
}
