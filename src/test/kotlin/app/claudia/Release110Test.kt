package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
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
import app.claudia.ui.FOLDER_BUTTON
import app.claudia.ui.LAYOUT_PREFIX
import app.claudia.ui.SHORTCUT_OVERVIEW
import app.claudia.ui.SHORTCUT_OVERVIEW_ITEM
import app.claudia.ui.SIDE_TOGGLE
import app.claudia.ui.ShortcutOverview
import app.claudia.ui.TAB_NEW
import app.claudia.ui.handleShortcut
import app.claudia.ui.keyName
import app.claudia.ui.namedKeys
import app.claudia.ui.tabKey
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v1.1.0: Tastenkürzel für Layout und Seitenleiste, Tooltips mit Kürzel, vollständige Kürzel-Übersicht in den Einstellungen. */
@OptIn(ExperimentalTestApi::class)
class Release110Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @Before fun german() { I18n.lang = Lang.DE }
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(): Claudia {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
        }
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun linux(): Map<ShortcutAction, KeyCombo> = ShortcutAction.entries.associateWith { KeyCombo.parse(it.linux)!! }

    @Test fun versionIs110() {
        assertEquals("1.6.0", AppVersion.NAME)
        assertEquals("# CLAUDiA v1.6.0", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 1.6.0"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"1.6.0\""))
        listOf("README.md", "HANDBUCH.md", "docs/index.html").forEach { assertTrue(it, File(it).readText().contains("Neu in 1.1.0")) }
    }

    // ---- 1. neue Kürzel

    @Test fun layoutAndSidebarShortcuts() {
        val c = claudia()
        c.shortcuts.applyPreset(ShortcutPreset.LINUX)
        listOf(Key.Two to PaneLayout.TWO, Key.Three to PaneLayout.THREE, Key.Four to PaneLayout.GRID, Key.One to PaneLayout.ONE).forEach { (k, l) ->
            assertTrue(handleShortcut(c, k, ctrl = true, shift = true)); assertEquals(l, c.stage.layout.value)
        }
        val side = c.stage.sideOpen.value
        assertTrue(handleShortcut(c, Key.B, ctrl = true, shift = true)); assertEquals(!side, c.stage.sideOpen.value)
        assertTrue(handleShortcut(c, Key.B, ctrl = true, shift = true)); assertEquals(side, c.stage.sideOpen.value)
        // macOS: ⌘+Alt+Ziffer (⌘+Umschalt+3/4 sind dort Bildschirmfotos), ⌘+Umschalt+B
        c.shortcuts.applyPreset(ShortcutPreset.MAC)
        assertTrue(handleShortcut(c, Key.Three, alt = true, meta = true)); assertEquals(PaneLayout.THREE, c.stage.layout.value)
        assertTrue(handleShortcut(c, Key.B, shift = true, meta = true)); assertEquals(!side, c.stage.sideOpen.value)
    }

    @Test fun presetsStayFreeOfConflicts() {
        listOf(ShortcutPreset.LINUX, ShortcutPreset.MAC).forEach { p ->
            val m = ShortcutManager(File(tmp.newFolder(), "shortcuts.json"), p)
            assertTrue("$p: ${m.conflicts()}", m.conflicts().isEmpty())
            assertEquals(ShortcutAction.entries.size, m.state.value.bindings.size)
        }
        assertEquals("Strg+Umschalt+2", KeyCombo.parse(ShortcutAction.LAYOUT_TWO.linux)!!.display())
        assertEquals("Strg+Umschalt+B", KeyCombo.parse(ShortcutAction.TOGGLE_SIDEBAR.linux)!!.display())
    }

    // ---- 3. vollständige Übersicht

    /**
     * Jede Kombination, die die globalen Auswertungen ([handleShortcut], [tabKey]) wirklich verbrauchen, steht in der Übersicht.
     * Belegbare Aktionen sind dafür abgeschaltet (sie stehen per Konstruktion drin); ⌘ zählt wie Strg (macOS-Gegenstück).
     */
    @Test fun everyRegisteredGlobalShortcutIsListed() {
        val c = claudia()
        ShortcutAction.entries.forEach { c.shortcuts.set(it, null) }
        c.newTab()
        val listed = ShortcutOverview.FIXED.flatMap { g -> g.items.flatMap { it.combos } }.toSet()
        val missing = mutableSetOf<String>()
        val bools = listOf(false, true)
        for (k in namedKeys) for (ctrl in bools) for (alt in bools) for (shift in bools) for (meta in bools) {
            val used = handleShortcut(c, k, ctrl, alt, shift, pickFolder = { null }, meta = meta) || tabKey(c, k, ctrl || meta, alt, shift)
            if (!used) continue
            val combo = KeyCombo(keyName(k)!!, ctrl = ctrl || meta, alt = alt, shift = shift)
            if (combo !in listed) missing += combo.display()
            if (c.sessions.value.size < 2) c.newTab()
        }
        assertTrue("nicht in der Übersicht: $missing", missing.isEmpty())
        // und jede belegbare Aktion
        val all = ShortcutOverview.groups(linux())
        ShortcutAction.entries.forEach { a -> assertTrue(a.name, all.first().items.any { it.label == a.label && it.combos == listOf(KeyCombo.parse(a.linux)) }) }
    }

    /** Jede Taste, die irgendein Feld der Oberfläche auswertet (`Key.…` in ui/), kommt in der Übersicht vor. */
    @Test fun everyKeyHandledInTheUiIsListed() {
        val skip = setOf("Shortcuts.kt", "ShortcutOverview.kt")
        val digits = listOf("Zero", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine")
        fun norm(n: String) = when {
            n == "Escape" -> "Esc"
            n == "NumPadEnter" -> "Enter"
            n.startsWith("Direction") -> n.removePrefix("Direction")
            n.startsWith("Move") -> n.removePrefix("Move")
            n in digits -> digits.indexOf(n).toString()
            else -> n
        }
        val used = (File("src/main/kotlin/app/claudia/ui").listFiles()!!.filter { it.name.endsWith(".kt") && it.name !in skip } +
            File("src/main/kotlin/app/claudia/Main.kt"))
            .flatMap { f -> Regex("""\bKey\.([A-Z][A-Za-z0-9]*)\b""").findAll(f.readText()).map { f.name to norm(it.groupValues[1]) }.toList() }
        assertTrue(used.size > 20)
        val keys = ShortcutOverview.groups(linux()).flatMap { g -> g.items.flatMap { i -> i.combos.map { it.key } } }.toSet()
        val missing = used.filter { it.second !in keys }.toSet()
        assertTrue("nicht in der Übersicht: $missing", missing.isEmpty())
    }

    @Test fun overviewNamesSendAndNewline() {
        val input = ShortcutOverview.FIXED.first { it.title == "EINGABE & SENDEN" }.items
        assertEquals("Strg+Enter", input.first { it.label == "Nachricht senden" }.keys())
        assertEquals("Enter / Umschalt+Enter", input.first { it.label == "Zeilenumbruch im Eingabefeld" }.keys())
        // englisch übersetzt
        ShortcutOverview.groups(linux()).forEach { g ->
            assertTrue(g.title, g.title in I18n.EN)
            g.items.forEach { assertTrue(it.label, it.label in I18n.EN) }
        }
        val readme = File("README.md").readText(); val hb = File("HANDBUCH.md").readText()
        listOf("`Strg+Umschalt+1`", "`Strg+Umschalt+4`", "`Strg+Umschalt+B`", "`Strg+Enter`", "`Umschalt+Enter`", "`Alt+W`", "`Strg+C`").forEach {
            assertTrue("README ohne $it", it in readme); assertTrue("Handbuch ohne $it", it in hb)
        }
    }

    @Test fun settingsListEveryShortcut() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.openSettings(Claudia.SettingsPage.INTERFACE)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(SHORTCUT_OVERVIEW).assertExists()
        ShortcutOverview.groups(c.shortcuts.state.value.bindings).forEach { g ->
            g.items.forEach { i ->
                assertTrue(i.label, onAllNodesWithContentDescription(SHORTCUT_OVERVIEW_ITEM + i.label).fetchSemanticsNodes().isNotEmpty())
            }
        }
    }

    // ---- 2. Tooltips mit Kürzel, klickdurchlässig

    @Test fun tooltipsNameTheShortcutAndLetClicksThrough() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.shortcuts.applyPreset(ShortcutPreset.LINUX)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        fun tipShown(text: String, sub: Boolean = false) =
            onAllNodes(hasText(text, substring = sub), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        fun hover(desc: String) {
            onNodeWithContentDescription(desc).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(800); waitForIdle()
        }
        hover(LAYOUT_PREFIX + "2"); assertTrue(tipShown("2 Tabs nebeneinander (Strg+Umschalt+2)"))
        hover(LAYOUT_PREFIX + "2×2"); assertTrue(tipShown("4 Tabs im 2×2-Raster (Strg+Umschalt+4)"))
        hover(SIDE_TOGGLE); assertTrue(tipShown("Seitenleiste einklappen (Strg+Umschalt+B)"))
        hover(TAB_NEW); assertTrue(tipShown("Neuer Chat-Tab (Strg+Umschalt+T)"))
        // Klick bei sichtbarer Blase erreicht das Symbol
        hover(LAYOUT_PREFIX + "3"); assertTrue(tipShown("3 Tabs nebeneinander (Strg+Umschalt+3)"))
        onNodeWithContentDescription(LAYOUT_PREFIX + "3").performClick(); waitForIdle()
        assertEquals(PaneLayout.THREE, c.stage.layout.value)
        hover(SIDE_TOGGLE)
        onNodeWithContentDescription(SIDE_TOGGLE).performClick(); waitForIdle()
        assertFalse(c.stage.sideOpen.value)
        // eingeklappte Leiste: Aufklappen, Ordner, Layouts
        hover(SIDE_TOGGLE); assertTrue(tipShown("Seitenleiste ausklappen (Strg+Umschalt+B)"))
        hover(FOLDER_BUTTON); assertTrue(tipShown("Arbeitsordner wechseln (Strg+O): ", sub = true))
        hover(LAYOUT_PREFIX + "1"); assertTrue(tipShown("Einzelansicht (Strg+Umschalt+1)"))
    }
}
