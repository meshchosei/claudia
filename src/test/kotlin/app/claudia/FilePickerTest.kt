package app.claudia

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.claudia.core.Config
import app.claudia.core.FileBrowser
import app.claudia.core.HttpResult
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Inhalt des Auswahlfensters für Dateien und Ordner ([FilePickerHost]) samt seiner Logik ([FileBrowser]); das native Fenster prüft [FilePickerWindowTest]. */
@OptIn(ExperimentalTestApi::class)
class FilePickerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldHome = System.getProperty("user.home")
    private lateinit var home: File

    /** Eigenes Home: nichts hängt vom Rechner ab. */
    @Before fun prepare() {
        I18n.lang = Lang.DE
        home = tmp.newFolder("home").canonicalFile
        listOf("Dokumente", "Desktop", "gitprojekte/alpha/src", "gitprojekte/beta", ".geheim").forEach { File(home, it).mkdirs() }
        System.setProperty("user.home", home.path)
    }
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; System.setProperty("user.home", oldHome); I18n.lang = Lang.DE }

    private val git get() = File(home, "gitprojekte")

    private fun ComposeUiTest.has(desc: String) = onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(desc: String) { waitUntil(5000) { has(desc) }; waitForIdle() }
    private fun ComposeUiTest.entry(name: String): SemanticsNodeInteraction { await(PICKER_ENTRY + name); return onNodeWithContentDescription(PICKER_ENTRY + name) }
    private fun ComposeUiTest.gone(name: String) { waitUntil(5000) { !has(PICKER_ENTRY + name) }; waitForIdle() }
    private fun ComposeUiTest.node(desc: String) = onNodeWithContentDescription(desc)
    private fun ComposeUiTest.state(desc: String) = node(desc).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
    private fun ComposeUiTest.path() = node(PICKER_PATH).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
    private fun ComposeUiTest.click(desc: String) { node(desc).performClick(); waitForIdle() }
    private fun ComposeUiTest.keys(desc: String, block: KeyInjectionScope.() -> Unit) { node(desc).performKeyInput(block); waitForIdle() }
    private fun ComposeUiTest.type(desc: String, text: String) { node(desc).performTextReplacement(text); waitForIdle() }
    private fun ComposeUiTest.shot(name: String) {
        System.getProperty("claudia.shots")?.let { javax.imageio.ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
    }

    /** Gefülltes Auswahlfenster; liefert Zustand und Ergebnis. */
    private class Opened(val state: FilePickerState) { var result: List<File>? = null }
    private fun ComposeUiTest.open(mode: PickMode, start: File?, types: List<String>? = null, multiple: Boolean = false, suggested: String = "", dark: Boolean = false): Opened {
        val o = Opened(FilePickerState())
        setContent { ClaudiaTheme(dark, files = o.state) { Text("Fenster"); FilePickerHost(o.state) } }
        o.state.open(PickRequest("Test", mode, start, types, multiple, suggested) { o.result = it; null })
        await(PICKER)
        return o
    }

    // ---------------------------------------------------------------- Logik

    @Test fun listsFoldersFirstAndFilters() {
        val d = tmp.newFolder()
        File(d, "Zoo").mkdir(); File(d, "alpha").mkdir(); File(d, ".git").mkdir()
        listOf("b.PNG", "a.txt", "c.webp", ".env").forEach { File(d, it).writeText("x") }
        fun names(files: Boolean, types: List<String>? = null, hidden: Boolean = false) = FileBrowser.list(d, files, types, hidden)!!.map { it.file.name }
        assertEquals(listOf("alpha", "Zoo"), names(false))
        assertEquals(listOf("alpha", "Zoo", "a.txt", "b.PNG", "c.webp"), names(true))
        assertEquals("Endung ohne Groß/Klein", listOf("alpha", "Zoo", "b.PNG", "c.webp"), names(true, BACKDROP_TYPES))
        assertEquals(listOf(".git", "alpha", "Zoo", ".env", "a.txt", "b.PNG", "c.webp"), names(true, hidden = true))
        assertNull(FileBrowser.list(File(d, "fehlt"), true))
    }

    @Test fun resolvesPathsAndStartFolder() {
        assertEquals(home, FileBrowser.resolve("~", git, home)); assertEquals(File(home, "x"), FileBrowser.resolve(" ~/x ", git, home))
        assertEquals(File(git, "beta"), FileBrowser.resolve("alpha/../beta", git, home)); assertEquals(home, FileBrowser.resolve("..", git, home))
        assertNull(FileBrowser.resolve("  ", git, home))
        assertEquals("nächster vorhandener Ordner", git, FileBrowser.startDir(File(git, "weg/noch/weiter"), home))
        assertEquals(home, FileBrowser.startDir(null, home))
    }

    @Test fun createsFoldersWithClearErrors() {
        assertTrue(FileBrowser.createFolder(git, " neu ").getOrThrow().isDirectory); assertTrue(File(git, "neu").isDirectory)
        assertTrue(FileBrowser.createFolder(git, "neu").exceptionOrNull()!!.message!!.contains("gibt es hier schon"))
        listOf("", "  ", "a/b", "..", ".").forEach { assertTrue(it, FileBrowser.createFolder(git, it).isFailure) }
        val locked = tmp.newFolder().apply { setWritable(false) }
        try {
            assumeTrue(!locked.canWrite())                               // root darf immer schreiben
            assertTrue(FileBrowser.createFolder(locked, "x").exceptionOrNull()!!.message!!.startsWith("Keine Schreibrechte"))
        } finally { locked.setWritable(true) }
    }

    @Test fun placesFollowTheDesktopSettings() {
        fun of(label: String) = FileBrowser.places(home).firstOrNull { it.label == label }
        assertEquals(listOf("Home", "gitprojekte", "Schreibtisch", "Dokumente", "Downloads"), FileBrowser.places(home).map { it.label })
        assertEquals(File(home, "Desktop"), of("Schreibtisch")!!.dir); assertFalse("fehlt, bleibt gedimmt", of("Downloads")!!.exists)
        File(home, ".config").mkdir(); File(home, "Laden").mkdir()
        File(home, ".config/user-dirs.dirs").writeText("# Kommentar\nXDG_DOWNLOAD_DIR=\"\$HOME/Laden\"\nXDG_DESKTOP_DIR=\"\$HOME/\"\n")
        assertEquals(File(home, "Laden"), of("Downloads")!!.dir); assertTrue(of("Downloads")!!.exists)
        assertEquals("abgeschalteter Schreibtisch zeigt nicht aufs Home", File(home, "Desktop"), of("Schreibtisch")!!.dir)
        git.deleteRecursively(); assertNull(of("gitprojekte"))
    }

    @Test fun sizesFollowTheLanguage() {
        assertEquals("999 B", fileSize(999)); assertEquals("1,5 kB", fileSize(1500)); assertEquals("1,0 MB", fileSize(999_999))
        I18n.lang = Lang.EN; assertEquals("2.5 MB", fileSize(2_500_000))
    }

    // ---------------------------------------------------------------- Ordner wählen

    @Test fun chooseFolderWithTheMouse() = runDesktopComposeUiTest(width = 720, height = 520) {
        File(git, "notiz.txt").writeText("x")
        val o = open(PickMode.FOLDER, git)
        entry("alpha"); assertEquals(git.path, path()); assertFalse("nur Ordner", has(PICKER_ENTRY + "notiz.txt"))
        assertEquals("Auswahl: ${git.path}", state(PICKER_CHOICE))
        entry("beta").performClick(); waitForIdle()
        entry("beta").assertIsSelected(); assertEquals("Auswahl: ${File(git, "beta").path}", state(PICKER_CHOICE))
        // Doppelklick öffnet, „Hoch“ führt zurück
        entry("alpha").performMouseInput { doubleClick() }
        entry("src"); assertEquals(File(git, "alpha").path, path())
        click(PICKER_UP); entry("beta"); assertEquals(git.path, path())
        assertEquals("nach „Hoch“ gilt der gezeigte Ordner", "Auswahl: ${git.path}", state(PICKER_CHOICE))
        // Schnellzugriff; fehlende Orte sind gesperrt, versteckte Ordner standardmäßig aus
        click(PICKER_PLACE + "Home"); entry("gitprojekte"); assertFalse(has(PICKER_ENTRY + ".geheim"))
        node(PICKER_PLACE + "Home").assertIsSelected(); node(PICKER_PLACE + "Downloads").assertIsNotEnabled()
        click(PICKER_HIDDEN); entry(".geheim"); click(PICKER_HIDDEN); gone(".geheim")
        click(PICKER_PLACE + "gitprojekte"); entry("beta").performClick(); waitForIdle()
        click(PICKER_OK)
        assertEquals(listOf(File(git, "beta")), o.result); assertFalse(o.state.isOpen); assertFalse(has(PICKER))
    }

    @Test fun newFolderIsCreatedAndSelected() = runDesktopComposeUiTest(width = 720, height = 520) {
        val o = open(PickMode.FOLDER, git); entry("alpha")
        click(PICKER_NEW); type(PICKER_NEW_NAME, "beta"); click(PICKER_NEW_OK)
        assertTrue(state(PICKER_ERROR)!!.contains("gibt es hier schon")); assertTrue(has(PICKER_NEW_NAME))
        // Esc schließt zuerst nur die Namenszeile
        keys(PICKER_NEW_NAME) { pressKey(Key.Escape) }; assertFalse(has(PICKER_NEW_NAME)); assertTrue(o.state.isOpen)
        click(PICKER_NEW); type(PICKER_NEW_NAME, "gamma"); keys(PICKER_NEW_NAME) { pressKey(Key.Enter) }
        entry("gamma").assertIsSelected(); assertTrue(File(git, "gamma").isDirectory); assertTrue("Dialog bleibt offen", o.state.isOpen)
        click(PICKER_OK); assertEquals(listOf(File(git, "gamma")), o.result)
    }

    @Test fun typedPathNavigatesOrIsAccepted() = runDesktopComposeUiTest(width = 720, height = 520) {
        val o = open(PickMode.FOLDER, home); entry("gitprojekte")
        type(PICKER_PATH, "~/gitprojekte/alpha"); keys(PICKER_PATH) { pressKey(Key.Enter) }
        entry("src"); assertEquals(File(git, "alpha").path, path())
        type(PICKER_PATH, "/gibt/es/nicht"); click(PICKER_OK)
        assertTrue(state(PICKER_ERROR)!!.startsWith("Nicht gefunden: /gibt/es/nicht")); assertNull(o.result)
        // ohne Enter getippt und gleich bestätigt
        type(PICKER_PATH, "../beta"); click(PICKER_OK)
        assertEquals(listOf(File(git, "beta")), o.result)
    }

    @Test fun keyboardOnly() = runDesktopComposeUiTest(width = 720, height = 520) {
        val o = open(PickMode.FOLDER, git); entry("alpha")
        node(PICKER_LIST).assertIsFocused()
        keys(PICKER_LIST) { pressKey(Key.DirectionDown) }; entry("alpha").assertIsSelected()
        keys(PICKER_LIST) { pressKey(Key.MoveEnd) }; entry("beta").assertIsSelected()
        keys(PICKER_LIST) { pressKey(Key.DirectionUp) }; entry("alpha").assertIsSelected()
        keys(PICKER_LIST) { pressKey(Key.DirectionDown); pressKey(Key.MoveHome); pressKey(Key.Enter) }
        entry("src"); assertEquals(File(git, "alpha").path, path())
        keys(PICKER_LIST) { pressKey(Key.Backspace) }; entry("beta"); assertEquals(git.path, path())
        // die Tastatur-Stelle steht noch auf dem verlassenen Ordner
        keys(PICKER_LIST) { pressKey(Key.DirectionDown) }; entry("beta").assertIsSelected()
        keys(PICKER_LIST) { keyDown(Key.CtrlLeft); pressKey(Key.Enter); keyUp(Key.CtrlLeft) }
        assertEquals(listOf(File(git, "beta")), o.result); assertFalse(has(PICKER))
        // Esc bricht ab, ohne etwas zu melden
        o.result = null; o.state.open(PickRequest("Test", PickMode.FOLDER, git) { o.result = it; null }); entry("alpha")
        keys(PICKER_LIST) { pressKey(Key.Escape) }; assertFalse(o.state.isOpen); assertNull(o.result)
    }

    /** Lange Listen: sichtbarer 6-dp-Scrollbalken, die Auswahl bleibt per Tastatur im Blick. */
    @Test fun longListsScroll() = runDesktopComposeUiTest(width = 560, height = 364) {
        val many = tmp.newFolder().canonicalFile; (100..199).forEach { File(many, "ordner$it").mkdir() }
        open(PickMode.FOLDER, many); entry("ordner100")
        assertEquals(6f, node(PICKER_SCROLL).fetchSemanticsNode().boundsInRoot.width, 0.1f)
        val area = node(PICKER_LIST).fetchSemanticsNode().boundsInRoot
        fun visible(n: String) { val r = entry(n).assertIsSelected().fetchSemanticsNode().boundsInRoot; assertTrue("$n $r in $area", r.top >= area.top - 1 && r.bottom <= area.bottom + 1 && r.height > 20) }
        keys(PICKER_LIST) { pressKey(Key.MoveEnd) }; visible("ordner199")
        keys(PICKER_LIST) { pressKey(Key.MoveHome) }; visible("ordner100")
        repeat(30) { keys(PICKER_LIST) { pressKey(Key.DirectionDown) } }; visible("ordner130")
        keys(PICKER_LIST) { pressKey(Key.PageDown) }; keys(PICKER_LIST) { pressKey(Key.PageUp) }; visible("ordner130")
        // im kleinsten Fenster bleiben alle Bedienelemente sichtbar
        val d = node(PICKER).fetchSemanticsNode().boundsInRoot
        listOf(PICKER_UP, PICKER_PATH, PICKER_NEW, PICKER_HIDDEN, PICKER_CHOICE, PICKER_OK, PICKER_CANCEL).forEach {
            val r = node(it).fetchSemanticsNode().boundsInRoot
            assertTrue("$it $r in $d", r.left >= d.left && r.right <= d.right && r.bottom <= d.bottom && r.width > 10 && r.height > 10)
        }
        shot("picker-small")
    }

    // ---------------------------------------------------------------- Datei wählen und speichern

    @Test fun chooseFileWithTypeFilter() = runDesktopComposeUiTest(width = 720, height = 520) {
        val d = tmp.newFolder().canonicalFile; File(d, "bilder").mkdir()
        listOf("a.png", "b.JPG", "c.txt").forEach { File(d, it).writeText("x") }
        val o = open(PickMode.FILE, d, types = listOf("png"))
        entry("a.png"); entry("bilder"); assertFalse(has(PICKER_ENTRY + "b.JPG")); assertFalse(has(PICKER_ENTRY + "c.txt"))
        node(PICKER_OK).assertIsNotEnabled()
        entry("bilder").performClick(); waitForIdle(); node(PICKER_OK).assertIsNotEnabled()
        click(PICKER_ALL); entry("c.txt").performClick(); waitForIdle(); node(PICKER_OK).assertIsEnabled()
        // Ausgeblendetes bleibt nicht heimlich gewählt
        click(PICKER_ALL); gone("c.txt"); node(PICKER_OK).assertIsNotEnabled()
        entry("a.png").performMouseInput { doubleClick() }; waitForIdle()
        assertEquals(listOf(File(d, "a.png")), o.result); assertFalse(has(PICKER))
    }

    @Test fun severalFilesWithCtrlAndShift() = runDesktopComposeUiTest(width = 720, height = 520) {
        val d = tmp.newFolder().canonicalFile; File(d, "ordner").mkdir()
        listOf("a", "b", "c", "d").forEach { File(d, "$it.txt").writeText("x") }
        val o = open(PickMode.FILE, d, multiple = true)
        entry("a.txt").performClick(); waitForIdle()
        fun with(key: Key, name: String) {
            node(PICKER_LIST).performKeyInput { keyDown(key) }; entry(name).performMouseInput { click() }; node(PICKER_LIST).performKeyInput { keyUp(key) }; waitForIdle()
        }
        with(Key.CtrlLeft, "c.txt"); assertEquals("Auswahl: 2 Dateien", state(PICKER_CHOICE))
        with(Key.CtrlLeft, "a.txt"); entry("a.txt").assertIsNotSelected()
        entry("b.txt").performClick(); waitForIdle(); with(Key.ShiftLeft, "d.txt"); assertEquals("Auswahl: 3 Dateien", state(PICKER_CHOICE))
        keys(PICKER_LIST) { pressKey(Key.Enter) }
        assertEquals(listOf("b.txt", "c.txt", "d.txt"), o.result!!.map { it.name })
    }

    @Test fun savingAddsTheTypeAndAsksBeforeReplacing() = runDesktopComposeUiTest(width = 720, height = 520) {
        val d = tmp.newFolder().canonicalFile; val old = File(d, "alt.zip").apply { writeText("x") }
        val o = open(PickMode.SAVE, d, types = listOf("zip"), suggested = "setup.zip")
        entry("alt.zip"); node(PICKER_LIST).assertIsFocused(); onNodeWithText("Speichern").assertExists()
        type(PICKER_NAME, "a/b"); click(PICKER_OK); assertTrue(state(PICKER_ERROR)!!.startsWith("Bitte einen Dateinamen"))
        entry("alt.zip").performClick(); waitForIdle(); click(PICKER_OK)
        assertTrue(has(PICKER_REPLACE)); assertNull(o.result); shot("picker-replace")
        // Esc schließt nur die Rückfrage
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.Escape) }; waitForIdle(); assertFalse(has(PICKER_REPLACE)); assertTrue(o.state.isOpen); click(PICKER_OK)
        onAllNodesWithText("Abbrechen").onLast().performClick(); waitForIdle(); assertFalse(has(PICKER_REPLACE)); assertTrue(o.state.isOpen)
        click(PICKER_OK); click(PICKER_REPLACE); assertEquals(listOf(old), o.result); assertFalse(has(PICKER))
        o.state.open(PickRequest("Test", PickMode.SAVE, d, listOf("zip")) { o.result = it; null }); await(PICKER)
        type(PICKER_NAME, "neu"); keys(PICKER_NAME) { pressKey(Key.Enter) }
        assertEquals("Endung ergänzt", listOf(File(d, "neu.zip")), o.result); assertFalse("legt selbst nichts an", File(d, "neu.zip").exists())
    }

    // ---------------------------------------------------------------- Aussehen

    @Test fun lightAndDarkUseTheThemeColours() = listOf(false, true).forEach { dark ->
        runDesktopComposeUiTest(width = 720, height = 520) {
            val d = tmp.newFolder().canonicalFile; File(d, "bilder").mkdir(); File(d, "foto.png").writeBytes(ByteArray(1_500_000)); File(d, "zweites.png").writeText("x")
            open(PickMode.FILE, d, types = BACKDROP_TYPES, dark = dark)
            entry("foto.png").performClick(); waitForIdle()
            shot("picker-file-$dark")
            val c = if (dark) BauhausDark else BauhausLight
            val px = onAllNodes(isRoot()).onLast().captureToImage().toPixelMap()
            fun at(desc: String) = node(desc).fetchSemanticsNode().boundsInRoot
            val frame = at(PICKER); assertEquals("füllt das Fenster", 720f to 520f, frame.width to frame.height)
            assertEquals("Fläche", c.panel, px[4, 515])
            val list = at(PICKER_LIST); assertEquals("Liste", c.paper, px[list.center.x.toInt(), list.bottom.toInt() - 10])
            val row = at(PICKER_ENTRY + "foto.png"); assertEquals("Auswahl blau", c.blue, px[row.left.toInt() + 2, row.top.toInt() + 6])
            val place = at(PICKER_PLACE + "Downloads")
            assertEquals("Orte", if (dark) androidx.compose.ui.graphics.Color(0xFF262626) else LIGHT_VARIANT, px[place.left.toInt() + 10, place.bottom.toInt() + 12])
        }
        runDesktopComposeUiTest(width = 720, height = 520) { open(PickMode.FOLDER, git, dark = dark); entry("alpha"); click(PICKER_NEW); shot("picker-folder-$dark") }
        runDesktopComposeUiTest(width = 720, height = 520) { open(PickMode.SAVE, git, listOf("zip"), suggested = "claudia-setup.zip", dark = dark); entry("alpha"); shot("picker-save-$dark") }
    }

    // ---------------------------------------------------------------- in der App

    /** Alle Stellen der App nutzen dasselbe Auswahlfenster; die Tab-Einstellungen bleiben dabei offen. */
    @Test fun worksOnTopOfTabSettingsAndEverywhereElse() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[]}""")))
        val c = Claudia(Config(tmp.newFolder()), http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true).also { apps += it; it.setWorkspace(git) }
        val files = FilePickerState()
        setContent { ClaudiaTheme(false, files = files) { ClaudiaApp(c, "LIGHT", {}, pickFolder = { files.folder(c.workspace.value, it) })
            // eigene Ebene statt des nativen Fensters
            if (files.isOpen) Dialog({}, DialogProperties(usePlatformDefaultWidth = false)) { Box(Modifier.size(720.dp, 520.dp)) { FilePickerHost(files) } } } }
        waitForIdle()
        c.openTabPrefs(c.activeTab.value.id); waitForIdle()
        node(PREFS_PICK_FOLDER).performScrollTo().performClick(); entry("beta"); shot("picker-over-prefs")
        keys(PICKER_LIST) { pressKey(Key.MoveEnd) }; keys(PICKER_LIST) { keyDown(Key.CtrlLeft); pressKey(Key.Enter); keyUp(Key.CtrlLeft) }
        assertFalse(files.isOpen); assertNotNull("Einstellungen bleiben offen", c.prefsFor.value)
        assertEquals(File(git, "beta").path, node(PREFS_WORKSPACE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text)
        c.closeTabPrefs(); waitForIdle()
        // Arbeitsordner der Seitenleiste
        if (!c.stage.sideOpen.value) c.stage.toggleSide(); waitForIdle()
        node(WORKSPACE_CHANGE).performScrollTo().performClick(); entry("alpha").performClick(); waitForIdle(); click(PICKER_OK)
        assertEquals(File(git, "alpha"), c.workspace.value)
        // eingeklappte Leiste: dasselbe Fenster, ohne Zwischendialog
        c.stage.toggleSide(); waitForIdle(); click(FOLDER_BUTTON); entry("src").performClick(); waitForIdle(); click(PICKER_OK)
        assertEquals(File(git, "alpha/src"), c.workspace.value)
        // Anhänge, Hintergrundbild und Setup nutzen denselben Dialog mit passendem Filter
        click(ATTACH_BUTTON); await(PICKER); assertEquals(true, files.request!!.multiple); assertFalse(has(PICKER_ALL)); click(PICKER_CANCEL)
        c.openSettings(Claudia.SettingsPage.INTERFACE); waitForIdle()
        node(BACKDROP_CHOICE + BACKDROP_PICK).performScrollTo().performClick(); await(PICKER); assertEquals(BACKDROP_TYPES, files.request!!.types); click(PICKER_CANCEL)
        c.openSettings(Claudia.SettingsPage.CLONES); waitForIdle()
        node(SETUP_EXPORT).performScrollTo().performClick(); await(PICKER); assertEquals(PickMode.SAVE, files.request!!.mode); click(PICKER_OK)
        assertEquals(1, home.listFiles()!!.count { it.name.startsWith("claudia-setup-") && it.extension == "zip" })
        node(SETUP_IMPORT).performScrollTo().performClick(); await(PICKER); assertEquals(listOf("zip"), files.request!!.types); click(PICKER_CANCEL)
        assertFalse(files.isOpen)
    }

    /** Das Ordner-Symbol der eingeklappten Leiste öffnet direkt dasselbe Fenster wie die aufgeklappte; Abbrechen ändert nichts. */
    @Test fun collapsedSidebarOpensThePickerDirectly() = listOf(false, true).forEach { dark ->
        runDesktopComposeUiTest(width = 1360, height = 860) {
            val c = claudia(); val files = FilePickerState()
            setContent { ClaudiaTheme(dark, files = files) { ClaudiaApp(c, if (dark) "DARK" else "LIGHT", {}, pickFolder = { files.folder(c.workspace.value, it) })
                if (files.isOpen) Dialog({}, DialogProperties(usePlatformDefaultWidth = false)) { Box(Modifier.size(720.dp, 520.dp)) { FilePickerHost(files) } } } }
            waitForIdle()
            if (!c.stage.sideOpen.value) c.stage.toggleSide(); waitForIdle()
            node(WORKSPACE_CHANGE).performScrollTo().performClick(); await(PICKER); val expanded = files.request!!; click(PICKER_CANCEL)
            c.stage.toggleSide(); waitForIdle(); assertFalse(has(WORKSPACE_CHANGE))
            click(FOLDER_BUTTON); await(PICKER); shot("picker-rail-$dark")
            val r = files.request!!
            assertEquals(Triple(expanded.title, expanded.mode, expanded.start), Triple(r.title, r.mode, r.start)); assertEquals(PickMode.FOLDER, r.mode)
            click(PICKER_CANCEL); assertFalse(files.isOpen); assertEquals(git, c.workspace.value)
            // arbeitender Tab: das Fenster nennt den Grund und bleibt offen
            click(FOLDER_BUTTON); entry("alpha").performClick(); waitForIdle()
            c.activeTab.value.busy.value = true; click(PICKER_OK)
            assertTrue(state(PICKER_ERROR)!!.startsWith("Der Tab arbeitet gerade")); assertTrue(files.isOpen); assertEquals(git, c.workspace.value)
            c.activeTab.value.busy.value = false; click(PICKER_OK)
            assertFalse(files.isOpen); assertEquals(File(git, "alpha"), c.workspace.value)
        }
    }

    // ---------------------------------------------------------------- nicht-modal

    private fun claudia() = Claudia(Config(tmp.newFolder()), FakeHttp(emptyMap()), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
        discovery = { LlmDiscovery(FakeHttp(emptyMap()), home, env = emptyMap()) }, autoFollowUp = false, gui = true).also { apps += it; it.setWorkspace(git) }

    /** Die Wahl gilt dem Tab, der das Fenster geöffnet hat – auch wenn inzwischen ein anderer angezeigt wird, arbeitet oder er zu ist. */
    @Test fun choiceBelongsToTheTabThatAsked() {
        val c = claudia(); val first = c.activeTab.value; val files = FilePickerState()
        assertTrue(handleShortcut(c, Key.O, ctrl = true, pickFolder = { files.folder(c.workspace.value, it) }))
        val other = c.newTab(); c.selectTab(other.id); val before = other.workspace.value
        // das offene Fenster sperrt die Kürzel der App nicht
        assertTrue(files.isOpen); assertTrue(handleShortcut(c, Key.F1)); assertTrue(c.help.value); c.closeHelp()
        val alpha = File(git, "alpha")
        first.busy.value = true
        assertTrue("laufender Auftrag bleibt unberührt", files.request!!.onPick(listOf(alpha))!!.startsWith("Der Tab arbeitet gerade"))
        assertEquals(git, first.workspace.value)
        first.busy.value = false
        assertNull(files.request!!.onPick(listOf(alpha)))
        assertEquals(alpha, first.workspace.value); assertEquals(before, other.workspace.value); assertEquals(other, c.activeTab.value)
        c.closeTab(first.id)
        assertTrue(files.request!!.onPick(listOf(git))!!.contains("ist geschlossen")); assertEquals(before, other.workspace.value)
    }

    @Test fun refusedChoiceKeepsTheWindowOpen() = runDesktopComposeUiTest(width = 720, height = 520) {
        val state = FilePickerState(); var why: String? = "Geht gerade nicht."; var picked = 0
        setContent { ClaudiaTheme(false, files = state) { FilePickerHost(state) } }
        state.open(PickRequest("Test", PickMode.FOLDER, git) { picked++; why }); entry("alpha").performClick(); waitForIdle()
        click(PICKER_OK); assertEquals("Geht gerade nicht.", state(PICKER_ERROR)); assertTrue(state.isOpen)
        why = null; click(PICKER_OK); assertFalse(state.isOpen); assertEquals(2, picked)
    }

    /** Erneuter Aufruf: neuer Kontext im selben Fenster, die alte Bitte ist verworfen und kann das Fenster nicht mehr schließen. */
    @Test fun secondCallReplacesTheRequest() = runDesktopComposeUiTest(width = 720, height = 520) {
        val o = open(PickMode.FOLDER, git); entry("beta").performClick(); waitForIdle()
        val old = o.state.request!!; val raised = o.state.raise; var second: List<File>? = null
        val d = tmp.newFolder().canonicalFile; File(d, "bild.png").writeText("x")
        o.state.open(PickRequest("Bild wählen", PickMode.FILE, d, listOf("png")) { second = it; null })
        entry("bild.png"); assertFalse(has(PICKER_ENTRY + "beta")); assertEquals(d.path, path()); node(PICKER_LIST).assertIsFocused()
        assertEquals(raised + 1, o.state.raise); assertEquals("Bild wählen – CLAUDiA", pickerTitle(o.state.request!!))
        o.state.close(old); assertTrue(o.state.isOpen)
        entry("bild.png").performClick(); waitForIdle(); click(PICKER_OK)
        assertEquals(listOf(File(d, "bild.png")), second); assertNull(o.result); assertFalse(o.state.isOpen)
    }

    /** Kein System- oder Swing-Dialog mehr im Quelltext. */
    @Test fun noNativeDialogsLeft() {
        val hits = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("""\b(JFileChooser|java\.awt\.FileDialog|FileDialog\(|zenity|kdialog)""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), hits)
    }
}
