package app.claudia

import androidx.compose.ui.test.*
import app.claudia.core.Config
import app.claudia.ui.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Arbeitsordner in den Tab-Preferences: ohne eigene Festlegung steht der aktive Pfad da, mit ihr ein × zurück auf Global. */
@OptIn(ExperimentalTestApi::class)
class TabPrefsWorkspaceUiTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    @Test fun showsActivePathAndResetsToGlobal() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = Claudia(Config(tmp.newFolder()), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            autoFollowUp = false, gui = true).also { apps += it; it.setWorkspace(tmp.newFolder()) }
        val s = c.activeTab.value
        c.renameTab(s.id, "Ordner")
        val global = s.workspace.value.path
        val own = tmp.newFolder().canonicalPath
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }

        c.openTabPrefs(s.id); waitForIdle()
        onNodeWithText("Global: $global").assertExists()
        onNodeWithContentDescription(PREFS_WORKSPACE_RESET).assertDoesNotExist()
        onNodeWithContentDescription(PREFS_WORKSPACE).performScrollTo().performTextInput(own)
        onNodeWithText("Global: $global").assertDoesNotExist()
        onNodeWithContentDescription(PREFS_WORKSPACE_RESET).performClick(); waitForIdle()
        onNodeWithText("Global: $global").assertExists()

        onNodeWithContentDescription(PREFS_WORKSPACE).performTextInput(own)
        onNodeWithContentDescription(PREFS_SAVE).performClick(); waitForIdle()
        assertEquals(own, s.workspace.value.path)

        // eigener Ordner gespeichert: × führt zurück, angezeigt wird der globale statt des eigenen Pfads
        val inherited = c.inheritedWorkspace(s).path
        c.openTabPrefs(s.id); waitForIdle()
        onNodeWithContentDescription(PREFS_WORKSPACE_RESET).performScrollTo().performClick(); waitForIdle()
        onNodeWithText("Global: $inherited").assertExists()
        onNodeWithContentDescription(PREFS_SAVE).performClick(); waitForIdle()
        assertNull(s.prefs.value.workspace)
        assertEquals(inherited, s.workspace.value.path)
    }
}
