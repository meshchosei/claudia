package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.window.WindowPlacement
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.CHAT_PANE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.LAYOUT_PREFIX
import app.claudia.ui.PANE_LIVE
import app.claudia.ui.PANE_NEW_TAB
import app.claudia.ui.PANE_PICK
import app.claudia.ui.PANE_PICKER
import app.claudia.ui.PANE_PREFIX
import app.claudia.ui.SIDE_CARDS
import app.claudia.ui.SIDE_TOGGLE
import app.claudia.ui.STAGE
import app.claudia.ui.Shortcut
import app.claudia.ui.TAB_BAR
import app.claudia.ui.handleShortcut
import app.claudia.ui.workModePlacement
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

/** v0.9.35: Multi-Tab-Arbeitsmodus – Layouts 1/2/3/2×2, Tab je Kachel, Vollbild und einklappbare Seitenleiste. */
@OptIn(ExperimentalTestApi::class)
class Release0935Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(config: Config = Config(tmp.newFolder())) = Claudia(config, JdkHttp(), object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
    }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
        autoFollowUp = false, instancesDir = tmp.newFolder(), gui = true).also { apps += it }

    @Test fun versionIs0935() {
        assertEquals("1.0.0", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"1.0.0\""))
        assertEquals("# CLAUDiA v1.0.0", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 1.0.0"))
        assertTrue(File("docs/index.html").readText().contains("claudia_1.0.0_amd64.deb"))
        assertTrue(File("src/main/kotlin/app/claudia/ui/MultiPaneStage.kt").isFile)
    }

    // ---------------------------------------------------------------- Logik (WorkStage)

    @Test fun layoutsHaveOneTwoThreeAndGrid() {
        assertEquals(listOf("1", "2", "3", "2×2"), PaneLayout.entries.map { it.label })
        assertEquals(listOf(1, 2, 3, 4), PaneLayout.entries.map { it.panes })
        PaneLayout.entries.forEach { assertEquals(it.panes, it.cols * it.rows) }
        assertEquals(2 to 2, PaneLayout.GRID.cols to PaneLayout.GRID.rows)
        val st = WorkStage()
        assertEquals(PaneLayout.ONE, st.layout.value)
        PaneLayout.entries.forEach { l ->
            st.setLayout(l); assertEquals(l, st.layout.value)
            assertEquals(l.panes, WorkStage.resolve(l, st.assigned.value, listOf("1", "2", "3", "4", "5"), "1").size)
        }
    }

    @Test fun resolveFillsPanesAndKeepsActiveVisible() {
        val tabs = listOf("1", "2", "3", "4", "5")
        // ohne Zuweisung: angezeigter Tab in Kachel 0, dann die übrigen in Tab-Reihenfolge
        assertEquals(listOf("3", "1"), WorkStage.resolve(PaneLayout.TWO, emptyList(), tabs, "3"))
        assertEquals(listOf("3", "1", "2", "4"), WorkStage.resolve(PaneLayout.GRID, emptyList(), tabs, "3"))
        // gespeicherte Zuweisung bleibt; geschlossene Tabs fallen heraus, Duplikate auch
        assertEquals(listOf("5", "2", "4"), WorkStage.resolve(PaneLayout.THREE, listOf("5", "2", "4"), tabs, "2"))
        assertEquals(listOf("5", "1", "2"), WorkStage.resolve(PaneLayout.THREE, listOf("5", "9", "5"), tabs, "5"))
        // angezeigter Tab nicht sichtbar → in die zuletzt benutzte Kachel
        assertEquals(listOf("1", "3"), WorkStage.resolve(PaneLayout.TWO, listOf("1", "2"), tabs, "3", focus = 1))
        // weniger Tabs als Kacheln → freie Kacheln (null)
        assertEquals(listOf("1", "2", null, null), WorkStage.resolve(PaneLayout.GRID, emptyList(), listOf("1", "2"), "1"))
    }

    @Test fun assignPutsTabIntoPaneAndSwapsDuplicates() {
        val st = WorkStage()
        st.assign(1, "4", listOf("1", "2", "3", null))
        assertEquals(listOf("1", "4", "3", null), st.assigned.value)
        assertEquals(1, st.focus)
        // Tab 1 steht schon in Kachel 0 → Kachel 0 und 2 tauschen
        st.assign(2, "1")
        assertEquals(listOf("3", "4", "1", null), st.assigned.value)
        assertEquals(2, st.focus)
        // keep merkt sich die aufgefüllte Belegung und die Kachel des angezeigten Tabs
        st.keep(listOf("3", "4"), "4")
        assertEquals(1, st.focus)
        assertEquals(listOf("3", "4", "1", null), st.assigned.value)
    }

    @Test fun workModeCollapsesAndRestoresSidebar() {
        val st = WorkStage()
        assertTrue(st.sideVisible())
        st.toggleSide(); assertFalse(st.sideVisible()); st.toggleSide()                 // auch ohne Arbeitsmodus
        st.setWorkMode(true)
        assertTrue(st.workMode.value); assertFalse(st.sideVisible())
        assertEquals(PaneLayout.TWO, st.layout.value)                                   // aus der Einzelansicht → 2 nebeneinander
        st.toggleSide(); assertTrue(st.sideVisible())                                   // ◧ auf
        st.toggleSide(); assertFalse(st.sideVisible())                                  // ◧ zu
        st.toggleSide(); st.setWorkMode(false)
        assertFalse(st.workMode.value); assertTrue(st.sideVisible())
        assertEquals(PaneLayout.TWO, st.layout.value)                                   // Layout bleibt
        st.setLayout(PaneLayout.GRID); st.toggleWorkMode()
        assertEquals(PaneLayout.GRID, st.layout.value)                                  // gewähltes Raster bleibt im Arbeitsmodus
    }

    @Test fun windowIsMaximizedAndRestored() {
        assertEquals(WindowPlacement.Maximized to WindowPlacement.Floating, workModePlacement(true, WindowPlacement.Floating, null))
        assertEquals(WindowPlacement.Floating to null, workModePlacement(false, WindowPlacement.Maximized, WindowPlacement.Floating))
        // war schon maximiert → bleibt es auch nach dem Beenden
        assertEquals(WindowPlacement.Maximized to null, workModePlacement(false, WindowPlacement.Maximized, WindowPlacement.Maximized))
        assertEquals(null to null, workModePlacement(false, WindowPlacement.Floating, null))
    }

    @Test fun shortcutsToggleWorkMode() {
        val c = claudia()
        assertTrue(handleShortcut(c, Key.F11)); assertTrue(c.stage.workMode.value)
        assertTrue(handleShortcut(c, Key.F11)); assertFalse(c.stage.workMode.value)
        assertTrue(handleShortcut(c, Key.M, ctrl = true, shift = true)); assertTrue(c.stage.workMode.value)
        assertTrue(handleShortcut(c, Key.M, ctrl = true, shift = true)); assertFalse(c.stage.workMode.value)
        assertTrue(Shortcut.entries.any { it.keys == "F11 / Strg+Umschalt+M" })
        assertTrue("`F11` / `Strg+Umschalt+M`" in File("HANDBUCH.md").readText())
    }

    // ---------------------------------------------------------------- Oberfläche

    @Test fun layoutButtonsSwitchPanes() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        repeat(3) { c.newTab() }                                                          // 4 Tabs
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(STAGE + "1").assertExists()
        onNodeWithContentDescription(TAB_BAR).assertExists()                              // Einzelansicht mit Tab-Leiste
        assertEquals(1, onAllNodesWithContentDescription(CHAT_PANE).fetchSemanticsNodes().size)
        for ((label, panes) in listOf("2" to 2, "3" to 3, "2×2" to 4, "1" to 1)) {
            onNodeWithContentDescription(LAYOUT_PREFIX + label).performClick(); waitForIdle()
            onNodeWithContentDescription(STAGE + label).assertExists()
            assertEquals(label, panes, onAllNodesWithContentDescription(CHAT_PANE).fetchSemanticsNodes().size)
            assertEquals(label, panes, onAllNodesWithContentDescription(CHAT_INPUT).fetchSemanticsNodes().size)   // je Kachel ein Eingabefeld
            if (panes > 1) {
                (1..panes).forEach { onNodeWithContentDescription(PANE_PICKER + it).assertExists() }
            }
        }
        // 2×2: zwei Reihen à zwei Kacheln
        onNodeWithContentDescription(LAYOUT_PREFIX + "2×2").performClick(); waitForIdle()
        val b1 = onNodeWithContentDescription(PANE_PREFIX + 1).fetchSemanticsNode().boundsInRoot
        val b2 = onNodeWithContentDescription(PANE_PREFIX + 2).fetchSemanticsNode().boundsInRoot
        val b3 = onNodeWithContentDescription(PANE_PREFIX + 3).fetchSemanticsNode().boundsInRoot
        assertEquals(b1.top, b2.top, 1f); assertTrue(b2.left > b1.right)
        assertEquals(b1.left, b3.left, 1f); assertTrue(b3.top > b1.bottom)
    }

    @Test fun tilesShowTheirOwnTabsLiveAndCanBeReassigned() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val t1 = c.activeTab.value
        val t2 = c.newTab(); val t3 = c.newTab()
        c.renameTab(t1.id, "Alpha"); c.renameTab(t2.id, "Beta"); c.renameTab(t3.id, "Gamma")
        c.selectTab(t1.id)
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onAllNodesWithText("Alpha").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        onAllNodesWithText("Beta").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        // nicht angezeigter Tab in Kachel 2 läuft live mit
        t2.history.add(HistoryEvent.Kind.PROMPT, "frage-beta")
        t2.history.add(HistoryEvent.Kind.ANSWER, "live-antwort-beta")
        t2.busy.value = true; waitForIdle()
        onAllNodesWithText("live-antwort-beta", substring = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        onNodeWithContentDescription(PANE_LIVE + "2: WORKING").assertExists()
        assertEquals(t1.id, c.activeTab.value.id)                                         // angezeigter Tab bleibt
        t2.busy.value = false
        // Tab-Wähler: Gamma in Kachel 2
        onNodeWithContentDescription(PANE_PICKER + 2).performClick(); waitForIdle()
        onNodeWithContentDescription(PANE_PICK + "Gamma").performClick(); waitForIdle()
        assertEquals(listOf(t1.id, t3.id), c.stage.assigned.value.take(2))
        assertEquals(t3.id, c.activeTab.value.id)
        onAllNodesWithText("live-antwort-beta", substring = true).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        // Alpha in Kachel 2 → tauscht mit Kachel 1 (kein Tab doppelt)
        onNodeWithContentDescription(PANE_PICKER + 2).performClick(); waitForIdle()
        onNodeWithContentDescription(PANE_PICK + "Alpha").performClick(); waitForIdle()
        assertEquals(listOf(t3.id, t1.id), c.stage.assigned.value.take(2))
        // Strg+Tab-Wechsel auf einen unsichtbaren Tab → landet in der zuletzt benutzten Kachel
        c.selectTab(t2.id); waitForIdle()
        assertEquals(listOf(t3.id, t2.id), c.stage.assigned.value.take(2))
        // freie Kachel im 2×2-Raster (3 Tabs) bietet einen neuen Tab an
        c.stage.setLayout(PaneLayout.GRID); waitForIdle()
        onNodeWithContentDescription(PANE_NEW_TAB + 4).performClick(); waitForIdle()
        assertEquals(4, c.sessions.value.size)
        assertEquals(c.activeTab.value.id, c.stage.assigned.value[3])
    }

    @Test fun sendingInTileUsesItsTab() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val t1 = c.activeTab.value
        val t2 = c.newTab(); c.selectTab(t1.id)
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        // Klick in Kachel 2 → ihr Tab wird der angezeigte
        onAllNodesWithContentDescription(CHAT_INPUT)[1].performClick(); waitForIdle()
        assertEquals(t2.id, c.activeTab.value.id)
        onAllNodesWithContentDescription(CHAT_PANE).fetchSemanticsNodes().let { assertEquals(2, it.size) }
        assertNull(t2.editingSeq.value)
    }

    @Test fun workModeCollapsesSidebarWithToggle() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.newTab()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(SIDE_CARDS).assertExists()
        onNodeWithContentDescription(SIDE_TOGGLE).assertIsDisplayed()
        handleShortcut(c, Key.F11); waitForIdle()
        assertTrue(c.stage.workMode.value)
        onNodeWithContentDescription(SIDE_CARDS).assertDoesNotExist()                      // ganz eingeklappt
        onNodeWithContentDescription(STAGE + "2").assertExists()
        // Bühne nutzt fast die volle Breite
        val stage = onNodeWithContentDescription(STAGE + "2").fetchSemanticsNode().boundsInRoot
        assertTrue("Bühne ${stage.width}", stage.width > 1600 * 0.9f)
        // das Seitenleisten-Symbol oben klappt auf und wieder zu
        val toggle = onNodeWithContentDescription(SIDE_TOGGLE).fetchSemanticsNode().boundsInRoot
        assertTrue(toggle.left > 800 && toggle.top < 80)
        onNodeWithContentDescription(SIDE_TOGGLE).performClick(); waitForIdle()
        onNodeWithContentDescription(SIDE_CARDS).assertExists()
        onNodeWithContentDescription(SIDE_TOGGLE).performClick(); waitForIdle()
        onNodeWithContentDescription(SIDE_CARDS).assertDoesNotExist()
        // F11 beendet: Seitenleiste wieder da
        handleShortcut(c, Key.F11); waitForIdle()
        onNodeWithContentDescription(SIDE_CARDS).assertExists()
    }
}
