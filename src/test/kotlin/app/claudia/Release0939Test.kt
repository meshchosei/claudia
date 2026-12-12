package app.claudia

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performMouseInput
import app.claudia.ui.FOLDER_BUTTON
import app.claudia.ui.PANE_PICKER
import app.claudia.ui.SIDE_RAIL
import app.claudia.ui.TAB_TOKENS
import app.claudia.ui.tabTokenTip
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.CARD_BAR
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.CHAT_PANE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.INPUT_HINT
import app.claudia.ui.INPUT_HINT_SHORT
import app.claudia.ui.PANE_NEW_TAB
import app.claudia.ui.PANE_PREFIX
import app.claudia.ui.SIDE_TOGGLE
import app.claudia.ui.STAGE
import app.claudia.ui.PANE_RESTORE
import app.claudia.ui.PANE_RESTORE_ENTRY
import app.claudia.ui.SEND_ICON
import app.claudia.ui.PREFS_GLOBAL
import app.claudia.ui.PREFS_MODEL
import app.claudia.ui.PREFS_MODEL_STATUS
import app.claudia.ui.PREFS_OWN
import app.claudia.ui.PREFS_SAVE
import app.claudia.ui.TAB_ENTRY_DELETE
import app.claudia.ui.TAB_ENTRY_OPEN
import app.claudia.ui.TAB_ENTRY_RENAME
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertNull
import app.claudia.ui.BauhausDark
import app.claudia.ui.BauhausLight
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v0.9.39: Eingabefeld in schmalen Kacheln, leere Kachel, Titelleiste der angezeigten Kachel. */
@OptIn(ExperimentalTestApi::class)
class Release0939Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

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

    @Test fun versionIs0939() {
        assertEquals("1.0.0", AppVersion.NAME)
        assertEquals("# CLAUDiA v1.0.0", File("README.md").readLines().first())
    }

    private fun narrowTiles(layout: PaneLayout, width: Int) = runDesktopComposeUiTest(width = width, height = 800) {
        val c = claudia()
        repeat(layout.panes - 1) { c.newTab() }
        c.stage.setLayout(layout)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val inputs = onAllNodesWithContentDescription(CHAT_INPUT).fetchSemanticsNodes().map { it.boundsInRoot }
        val hints = onAllNodesWithText(INPUT_HINT_SHORT, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(layout.panes, inputs.size)
        assertEquals(layout.panes, hints.size)
        assertEquals(0, onAllNodesWithText(INPUT_HINT, useUnmergedTree = true).fetchSemanticsNodes().size)
        inputs.zip(hints).forEach { (field, hint) ->
            assertTrue("$hint ragt aus $field", hint.top >= field.top && hint.bottom <= field.bottom && hint.left >= field.left && hint.right <= field.right)
            assertTrue("einzeilig: $hint", hint.height < 30f)
        }
        assertEquals(layout.panes, onAllNodesWithContentDescription(SEND_ICON).fetchSemanticsNodes().size)
        onAllNodesWithContentDescription(SEND_ICON)[0].assertIsNotEnabled()
    }

    @Test fun placeholderFitsInThreeNarrowColumns() = narrowTiles(PaneLayout.THREE, 1200)
    @Test fun placeholderFitsInNarrowGrid() = narrowTiles(PaneLayout.GRID, 960)

    @Test fun wideSingleViewKeepsLongHintAndTextButton() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        assertEquals(1, onAllNodesWithText(INPUT_HINT, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithContentDescription(SEND_ICON).fetchSemanticsNodes().size)
    }

    @Test fun emptyTileHasNoInputAndRestoresNamedTab() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val named = c.newTab()
        c.renameTab(named.id, "ZephCore")
        c.closeTab(named.id)
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        assertEquals(1, onAllNodesWithContentDescription(CHAT_INPUT).fetchSemanticsNodes().size)
        onNodeWithContentDescription(PANE_NEW_TAB + 2).assertExists()
        onNodeWithContentDescription(PANE_RESTORE + 2).performClick(); waitForIdle()
        onNodeWithContentDescription(PANE_RESTORE_ENTRY + "ZephCore").performClick(); waitForIdle()
        assertEquals("ZephCore", c.activeTab.value.title.value)
        assertEquals(c.activeTab.value.id, c.stage.assigned.value[1])
        assertEquals(2, onAllNodesWithContentDescription(CHAT_PANE).fetchSemanticsNodes().size)
    }

    @Test fun prefsShowActiveModelAndWhetherItIsOverridden() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val s = c.activeTab.value
        c.renameTab(s.id, "ZephCore")
        val key = s.model.value!!.key
        c.openTabPrefs(s.id)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(PREFS_MODEL_STATUS).assertTextContains("llama3", substring = true)
        onNodeWithContentDescription(PREFS_MODEL_STATUS).assertTextContains("Globaler Standard", substring = true)
        onNodeWithContentDescription(PREFS_MODEL + PREFS_GLOBAL).assertIsSelected()
        onNodeWithContentDescription(PREFS_MODEL + key).performScrollTo().assertIsSelected()
        onNodeWithContentDescription(PREFS_MODEL + PREFS_OWN).performScrollTo().performClick()
        onNodeWithContentDescription(PREFS_SAVE).performClick(); waitForIdle()
        assertEquals(key, s.prefs.value.model)
        c.openTabPrefs(s.id); waitForIdle()
        onNodeWithContentDescription(PREFS_MODEL_STATUS).assertTextContains("überschrieben", substring = true)
        onNodeWithContentDescription(PREFS_MODEL + PREFS_OWN).assertIsSelected()
    }

    @Test fun tabManagerEntryOpensTabAndHasNoTextButtons() = runDesktopComposeUiTest(width = 1600, height = 1000) {
        val c = claudia()
        val a = c.newTab(); c.renameTab(a.id, "meshchosei")
        c.newTab()
        c.openSettings(Claudia.SettingsPage.AGENT_ROLES)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        assertEquals(0, onAllNodesWithText("Wechseln").fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("Umbenennen").fetchSemanticsNodes().size)
        onNodeWithContentDescription(TAB_ENTRY_RENAME + "meshchosei").assertExists()
        onNodeWithContentDescription(TAB_ENTRY_DELETE + "meshchosei").assertExists()
        onNodeWithContentDescription(TAB_ENTRY_OPEN + "meshchosei").performScrollTo().performClick(); waitForIdle()
        assertEquals(a, c.activeTab.value)
        assertNull(c.settings.value)
    }

    private fun titleBar(dark: Boolean) = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.newTab()
        c.stage.setLayout(PaneLayout.TWO)
        setContent { ClaudiaTheme(dark) { ClaudiaApp(c, if (dark) "DARK" else "LIGHT", {}, { null }) } }
        waitForIdle()
        val bars = onAllNodesWithContentDescription(CARD_BAR + "GESPRÄCH").fetchSemanticsNodes().map { it.boundsInRoot }
        val px = onRoot().captureToImage().toPixelMap()
        val accent = (if (dark) BauhausDark else BauhausLight).blue.toArgb()
        // angezeigt ist der neue Tab; er steht in Kachel 1
        val active = bars[0]
        val y = (active.top + active.height / 2).toInt()
        assertEquals("Akzentbalken links", accent, px[active.left.toInt() + 1, y].toArgb())
        assertNotEquals(accent, px[bars[1].left.toInt() + 1, y].toArgb())
        val x = (active.left + active.width / 2).toInt()
        for (dy in -2..3) assertNotEquals("Linie unter der Titelleiste (+$dy)", accent, px[x, active.bottom.toInt() + dy].toArgb())
    }

    @Test fun activeTitleBarHasOnlyTheLeftStripeLight() = titleBar(false)
    @Test fun activeTitleBarHasOnlyTheLeftStripeDark() = titleBar(true)

    // ---- Aufteilung, Kacheln und Seitenleiste über den Neustart

    private fun stored(dir: File) = JSONObject(File(dir, TABS_FILE).readText()).getJSONObject("stage")

    /** Neue Instanz auf demselben Konfig-Ordner zeigt exakt denselben Stand, auch nach dem ersten Zeichnen. */
    private fun assertRestart(dir: File, before: Claudia) {
        val after = claudia(dir)
        val expected = before.stage.assigned.value
        assertEquals(before.stage.layout.value, after.stage.layout.value)
        assertEquals(expected, after.stage.assigned.value)
        assertEquals(before.stage.vacated.value, after.stage.vacated.value)
        assertEquals(before.stage.sideOpen.value, after.stage.sideOpen.value)
        assertEquals(before.stage.focus, after.stage.focus)
        assertEquals(before.activeTab.value.id, after.activeTab.value.id)
        runDesktopComposeUiTest(width = 1600, height = 900) {
            setContent { ClaudiaTheme(false) { ClaudiaApp(after, "LIGHT", {}, { null }) } }
            waitForIdle()
            val layout = after.stage.layout.value
            onNodeWithContentDescription(STAGE + layout.label).assertExists()
            (1..layout.panes).forEach { onNodeWithContentDescription(PANE_PREFIX + it).assertExists() }
            val empty = (0 until layout.panes).filter { expected[it] == null }
            empty.forEach { onNodeWithContentDescription(PANE_NEW_TAB + (it + 1)).assertExists() }
            assertEquals(layout.panes - empty.size, onAllNodesWithContentDescription(CHAT_INPUT).fetchSemanticsNodes().size)
            assertEquals(expected, after.stage.assigned.value)
        }
    }

    private fun restartWith(layout: PaneLayout) {
        val dir = tmp.newFolder()
        val c = claudia(dir)
        val first = c.activeTab.value
        val named = c.newTab(); c.renameTab(named.id, "ZephCore")
        val third = c.newTab()
        c.stage.setLayout(layout)
        // eigene Reihenfolge, Kachel 2 durch Schließen geleert
        c.stage.assign(0, named.id)
        c.stage.assign(1, first.id)
        c.stage.assign(2, third.id)
        c.selectTab(third.id)
        c.closeTab(first.id)
        c.stage.toggleSide()
        assertEquals(listOf(named.id, null, third.id), c.stage.assigned.value.take(3))
        assertEquals(setOf(1), c.stage.vacated.value)
        // sofort geschrieben, ohne sauberes Beenden
        assertEquals(layout.name, stored(dir).getString("layout"))
        assertEquals(false, stored(dir).getBoolean("side_open"))
        assertRestart(dir, c)
        c.shutdown()
        assertRestart(dir, c)
    }

    @Test fun threeColumnsSurviveRestart() = restartWith(PaneLayout.THREE)
    @Test fun gridSurvivesRestart() = restartWith(PaneLayout.GRID)

    @Test fun restoredNamedTabKeepsItsTileAfterRestart() {
        val dir = tmp.newFolder()
        val c = claudia(dir)
        val named = c.newTab(); c.renameTab(named.id, "ZephCore")
        c.closeTab(named.id)
        c.newTab()
        c.stage.setLayout(PaneLayout.GRID)
        val back = c.restoreNamedTab("ZephCore")!!
        c.stage.assign(3, back.id)
        c.shutdown()
        val after = claudia(dir)
        assertEquals(back.id, after.stage.assigned.value[3])
        assertEquals("ZephCore", after.sessions.value.first { it.id == back.id }.title.value)
    }

    @Test fun tileIsFoundByNameIfTheIdChanged() {
        val dir = tmp.newFolder()
        val c = claudia(dir)
        val named = c.newTab(); c.renameTab(named.id, "ZephCore")
        c.stage.setLayout(PaneLayout.THREE)
        c.stage.assign(2, named.id)
        c.shutdown()
        val file = File(dir, TABS_FILE)
        val json = JSONObject(file.readText())
        json.getJSONObject("stage").getJSONArray("panes").getJSONObject(2).put("id", "999")
        file.writeText(json.toString())
        assertEquals(named.id, claudia(dir).stage.assigned.value[2])
    }

    @Test fun sidebarToggleInTheWindowIsSavedAtOnce() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val dir = tmp.newFolder()
        val c = claudia(dir)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(SIDE_TOGGLE).performClick(); waitForIdle()
        assertEquals(false, stored(dir).getBoolean("side_open"))
    }

    // ---- Token-Tooltip in der Kachel-Titelleiste, schmale Seitenleiste

    private fun tileTooltip(layout: PaneLayout) = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val s = c.newTab(); c.renameTab(s.id, "ZephCore")
        c.stage.setLayout(layout)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val tip = tabTokenTip("ZephCore", s.tokens.value, s.tokenLimit.value)
        fun tips() = onAllNodesWithText(tip, useUnmergedTree = true).fetchSemanticsNodes().size
        fun hover(node: SemanticsNodeInteraction) {
            node.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(800); waitForIdle()
        }
        fun leave() {
            onAllNodes(isRoot())[0].performMouseInput { moveTo(Offset(5f, 890f)) }
            mainClock.advanceTimeBy(800); waitForIdle()
        }
        val name = onNodeWithContentDescription(PANE_PICKER + 1)
        val badge = onNodeWithContentDescription(TAB_TOKENS + PANE_PREFIX + 1, useUnmergedTree = true)
        assertEquals(0, tips())
        hover(name); assertEquals(1, tips())
        leave(); assertEquals(0, tips())
        hover(badge); assertEquals(1, tips())
        // bei offenem Popover keine Blase
        badge.performClick(); waitForIdle()
        assertEquals(0, tips())
    }

    @Test fun tileTitleShowsTokenTooltipSideBySide() = tileTooltip(PaneLayout.TWO)
    @Test fun tileTitleShowsTokenTooltipInGrid() = tileTooltip(PaneLayout.GRID)

    @Test fun collapsedSidebarHasNoCloneOrSettingsIcon() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.stage.toggleSide()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val rail = onNodeWithContentDescription(SIDE_RAIL).fetchSemanticsNode().boundsInRoot
        val buttons = onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
            .filter { rail.contains(it.boundsInRoot.center) }
            .map { it.config[SemanticsProperties.ContentDescription].single() }
        // seit 1.0.0 folgen die Layout-Symbole (Release100Test)
        assertEquals(listOf(SIDE_TOGGLE, FOLDER_BUTTON) + PaneLayout.entries.map { app.claudia.ui.LAYOUT_PREFIX + it.label }, buttons)
    }

    /** Urheberangabe ist überall Copyleft. LICENSE bleibt außen vor (FSF-Vermerk im GPL-Text). */
    @Test fun noCopyrightInSourcesDocsAndStarterPack() {
        val word = Regex("copyright|\\(c\\) *20\\d\\d|© *20\\d\\d", RegexOption.IGNORE_CASE)
        val files = File("src/main").walkTopDown().filter { it.isFile }.toList() +
            listOf("README.md", "HANDBUCH.md", "THIRD-PARTY-LICENSES.md", "DATENSCHUTZ.md", "PRIVACY.md", "docs/index.html").map(::File)
        files.forEach { f -> assertEquals(f.path, null, word.find(f.readText())?.value) }
        java.util.zip.ZipFile("claudia-starter-config.zip").use { zip ->
            zip.entries().asSequence().forEach { e ->
                assertEquals(e.name, null, word.find(zip.getInputStream(e).readBytes().toString(Charsets.UTF_8))?.value)
            }
        }
    }

    @Test fun aboutDialogShowsCopyleft() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_BUTTON).performClick(); waitForIdle()
        onNodeWithText("Copyleft 🄯 2026 AHGH").assertExists()
        assertEquals(0, onAllNodesWithText("Copyright", substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
