package app.claudia

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.DetachedTabContent
import app.claudia.ui.TAB_ATTACH_ID
import app.claudia.ui.TAB_DETACH_ID
import app.claudia.ui.TAB_PREFIX
import app.claudia.ui.detachedKey
import app.claudia.ui.detachedTitle
import app.claudia.ui.handleShortcut
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tabs in eigene Fenster herauslösen und zurückholen. */
class DetachedTabTest {
    private val dir = createTempDirectory("claudia-detach").toFile()

    private fun app(gui: Boolean = false) = Claudia(Config(dir), gui = gui)

    private fun Claudia.titled(vararg names: String): List<ChatSession> {
        val tabs = listOf(activeTab.value) + (2..names.size).map { newTab() }
        tabs.forEachIndexed { i, s -> renameTab(s.id, names[i]) }
        selectTab(tabs.first().id)
        return tabs
    }

    private fun Claudia.titles() = mainTabs().map { it.title.value }

    @Test fun detachHidesTheTabInTheMainWindowAndKeepsTheSession() {
        val app = app()
        val (a, b, c) = app.titled("A", "B", "C")
        assertTrue(app.detachTab(a.id))
        assertTrue(app.isDetached(a.id))
        assertEquals(listOf("B", "C"), app.titles())
        assertEquals(3, app.sessions.value.size)
        assertTrue(app.tabById(a.id) === a)                 // dieselbe Sitzung, keine Kopie
        assertTrue(app.mainTab.value === b)                 // Hauptfenster rückt nach
        assertTrue(app.activeTab.value === a)               // das neue Fenster ist dran
        assertFalse(app.detachTab(a.id))                    // schon ausgelöst
        assertTrue(app.onScreen(a))
        assertFalse(app.onScreen(c))
    }

    @Test fun theLastTabOfTheMainWindowStays() {
        val app = app()
        assertFalse(app.detachTab(app.activeTab.value.id))
        val (a, b) = app.titled("A", "B")
        assertTrue(app.detachTab(b.id))
        assertFalse(app.detachTab(a.id))
        assertFalse(app.detachTab("unbekannt"))
    }

    @Test fun attachPutsTheTabBackInItsPlace() {
        val app = app()
        val (_, b) = app.titled("A", "B", "C")
        app.detachTab(b.id)
        assertTrue(app.attachTab(b.id))
        assertEquals(listOf("A", "B", "C"), app.titles())
        assertTrue(app.mainTab.value === b)
        assertTrue(app.activeTab.value === b)
        assertFalse(app.attachTab(b.id))
    }

    @Test fun focusDecidesWhichTabIsActive() {
        val app = app()
        val (a, b) = app.titled("A", "B")
        app.detachTab(b.id)
        app.windowFocused(null)
        assertTrue(app.activeTab.value === a)
        app.windowFocused(b.id)
        assertTrue(app.activeTab.value === b)
        assertTrue(app.mainTab.value === a)
    }

    @Test fun cyclingSkipsDetachedTabs() {
        val app = app()
        val (a, b, c) = app.titled("A", "B", "C")
        app.detachTab(b.id)
        app.windowFocused(null)
        app.cycleTab(1)
        assertTrue(app.activeTab.value === c)
        app.cycleTab(1)
        assertTrue(app.activeTab.value === a)
    }

    @Test fun closingTheLastMainTabBringsADetachedTabBack() {
        val app = app()
        val (a, b) = app.titled("A", "B")
        app.detachTab(b.id)
        assertTrue(app.closeTab(a.id))
        assertFalse(app.isDetached(b.id))
        assertTrue(app.mainTab.value === b)
        assertTrue(app.activeTab.value === b)
    }

    @Test fun windowCloseDocksATabWithMessagesAndClosesAnEmptyOne() {
        val app = app()
        val (_, b, c) = app.titled("A", "B", "C")
        app.detachTab(b.id)
        app.detachTab(c.id)
        b.history.add(HistoryEvent.Kind.PROMPT, "Hallo")
        app.closeDetachedWindow(b.id)
        assertEquals(listOf("A", "B"), app.titles())
        app.closeDetachedWindow(c.id)
        assertNull(app.tabById(c.id))
    }

    @Test fun windowCloseAsksWhileTheTabWorks() {
        val app = app()
        val (_, b) = app.titled("A", "B")
        app.detachTab(b.id)
        b.busy.value = true
        app.closeDetachedWindow(b.id)
        assertEquals(b.id, app.closeAsk.value)
        assertTrue(app.isDetached(b.id))
        assertTrue(detachedKey(app, b.id, Key.Escape))       // Esc schließt zuerst den Dialog
        assertNull(app.closeAsk.value)
    }

    @Test fun overlaysBelongToTheWindowTheyWereOpenedIn() {
        val app = app()
        val (_, b) = app.titled("A", "B")
        app.detachTab(b.id)
        app.windowFocused(null)
        app.openSettings()
        app.windowFocused(b.id)
        assertFalse(handleShortcut(app, Key.Escape))         // schließt nicht das Overlay des anderen Fensters
        handleShortcut(app, Key.F2)                          // holt die Einstellungen hierher
        assertEquals(b.id, app.overlayHost.value)
        assertTrue(handleShortcut(app, Key.Escape))
        assertNull(app.settings.value)
    }

    @Test fun detachedWindowsSurviveARestart() {
        val first = app(gui = true)
        val (_, b) = first.titled("A", "B")
        first.detachTab(b.id)
        first.saveTabs()
        val again = app(gui = true)
        assertEquals(setOf(b.id), again.detached.value)
        assertEquals(listOf("A"), again.titles())
        assertEquals("A", again.activeTab.value.title.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun buttonDetachesAndTheWindowBringsItBack() = runComposeUiTest {
        val app = app()
        val (a, _) = app.titled("A", "B")
        var window by mutableStateOf(false)
        setContent {
            ClaudiaTheme(false) {
                if (window) DetachedTabContent(app, a, pickFolder = { null })
                else ClaudiaApp(app, "LIGHT", {}, pickFolder = { null })
            }
        }
        onNodeWithContentDescription(TAB_DETACH_ID + "A").performClick()
        waitForIdle()
        assertTrue(app.isDetached(a.id))
        assertEquals(0, onAllNodesWithContentDescription(TAB_PREFIX + "A").fetchSemanticsNodes().size)
        window = true
        waitForIdle()
        onNodeWithContentDescription(CHAT_INPUT).assertExists()
        onNodeWithContentDescription(TAB_ATTACH_ID + "A").performClick()
        waitForIdle()
        assertFalse(app.isDetached(a.id))
        assertEquals("CLAUDiA – A", detachedTitle(a.title.value, 0))
    }
}
