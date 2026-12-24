package app.claudia

import androidx.compose.ui.test.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import app.claudia.agent.HistoryEvent
import app.claudia.agent.HistoryEvent.Kind
import app.claudia.agent.startNotes
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.FreeCatalog
import app.claudia.llm.ProviderData
import app.claudia.ui.*
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Startbildschirm, Statusmeldungen beim Start und Code-Inspektoren nach einem Neustart. */
@OptIn(ExperimentalTestApi::class)
class StartStateTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val catalogNote = "Free-LLM-Katalog aktualisiert: 31 nutzbare Anbieter · Stand 2026-12-23"

    private fun claudia(cfg: File): Claudia = Claudia(Config(cfg), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(),
        instancesDir = tmp.newFolder(), autoFollowUp = false, gui = true).also { apps += it }

    private fun Claudia.notes(text: String) = history.events.value.count { it.text == text }

    // ------------------------------------------------------------------ Startbildschirm

    @Test fun startScreenSitsAboveTheMiddleButNeverLeavesTheTop() {
        val at = raisedCenter(40).align(IntSize(400, 200), IntSize(1000, 700), LayoutDirection.Ltr)
        assertEquals(IntOffset(300, 210), at)                 // genau mittig wäre 250
        assertEquals(0, raisedCenter(40).align(IntSize(400, 200), IntSize(1000, 240), LayoutDirection.Ltr).y)
        assertTrue(START_LIFT.value in 36f..44f)
    }

    // ------------------------------------------------------------------ Statusmeldungen

    @Test fun equalNotesCountOnceAtTheirLatestPlace() {
        fun e(text: String, kind: Kind = Kind.SYSTEM) = HistoryEvent(0, kind, text)
        assertEquals(listOf("B", "A"), startNotes(listOf(e("A"), e("B"), e("A"))).map { it.text })
        // Doppelte verdrängen keine anderen Meldungen aus den drei Zeilen
        assertEquals(listOf("A", "B", "C"), startNotes(listOf(e("A"), e("B"), e("C"), e("C"), e("C"))).map { it.text })
        assertEquals(2, startNotes(listOf(e("A"), e("A", Kind.ERROR))).size)
    }

    @Test fun startScreenShowsEqualNotesOnce() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia(tmp.newFolder())
        c.history.add(Kind.SYSTEM, catalogNote); c.history.add(Kind.SYSTEM, "Modell bereit"); c.history.add(Kind.SYSTEM, catalogNote)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        onNodeWithContentDescription(CHAT_BANNER).assertIsDisplayed()
        onAllNodesWithText(catalogNote).assertCountEquals(1)
        onAllNodesWithText("Modell bereit").assertCountEquals(1)
    }

    @Test fun restartDropsTheOldCatalogNoteAndRepeatedNotes() {
        val cfg = tmp.newFolder()
        claudia(cfg).run {
            listOf(catalogNote, "Hinweis", "Free LLM catalog updated: 31 usable providers", "Hinweis", catalogNote).forEach { history.add(Kind.SYSTEM, it) }
            shutdown()
        }
        val again = claudia(cfg)
        assertEquals(1, again.notes("Hinweis"))
        assertTrue(again.history.events.value.none { it.text.contains("Katalog aktualisiert") || it.text.contains("catalog updated") })
    }

    @Test fun restartKeepsAStartedConversationUnchanged() {
        val cfg = tmp.newFolder()
        claudia(cfg).run {
            history.add(Kind.SYSTEM, catalogNote); history.add(Kind.PROMPT, "Hallo"); history.add(Kind.ANSWER, "ok")
            history.add(Kind.PROMPT, "Hallo"); history.add(Kind.ANSWER, "ok")
            shutdown()
        }
        val again = claudia(cfg)
        assertEquals(1, again.notes(catalogNote)); assertEquals(2, again.notes("Hallo")); assertEquals(2, again.notes("ok"))
    }

    /** Standard-Anbieter und Live-Katalog beschreiben denselben Anbieter verschieden: das allein ist keine Änderung. */
    @Test fun catalogReportsAChangeOnlyForChangedData() {
        val file = File(tmp.newFolder(), "providers.json")
        fun status(date: String, extra: String = "") = """{"catalog_updated_at":"$date","providers":[
            {"provider":"Groq","slug":"groq","base_url":"https://api.groq.com/openai/v1","verified_protocols":["OpenAI-compatible"]}$extra]}"""
        fun start(status: String): Boolean {
            val http = FakeHttp(mapOf(ProviderData.PACKAGED.updateUrl!! to HttpResult(200, ProviderData.PACKAGED_TEXT),
                "https://mirror.example.org/status.json" to HttpResult(200, status)))
            return FreeCatalog(file, http).also { it.sources.save("status https://mirror.example.org/status.json\n") }.refresh()
        }
        assertTrue(start(status("2026-12-23")))
        assertFalse("gleicher Stand", start(status("2026-12-23")))
        assertTrue("neuer Anbieter", start(status("2026-12-24",
            """,{"provider":"Neu AI","slug":"neu-ai","base_url":"https://api.neu-ai.example/v1","verified_protocols":["OpenAI-compatible"]}""")))
    }

    // ------------------------------------------------------------------ Code-Inspektoren nach dem Neustart

    @Test fun dockedAndDetachedInspectorsSurviveARestart() {
        val cfg = tmp.newFolder()
        val first = claudia(cfg)
        val a = first.activeTab.value; val b = first.newTab(); val c = first.newTab()
        first.openCodeWindow(a.id)
        first.selectTab(b.id); first.openCodeWindow(b.id); assertTrue(first.popCode(b.id))
        first.selectTab(a.id)
        first.shutdown()

        val again = claudia(cfg)
        assertTrue(again.isCodeInspectorOpen(a.id)); assertFalse(again.isCodeInspectorDetached(a.id))
        assertTrue(again.codeDocked(a.id)); assertNotNull(again.dockedCode())
        assertTrue(again.isCodeInspectorOpen(b.id)); assertTrue(again.isCodeInspectorDetached(b.id)); assertFalse(again.codeDocked(b.id))
        assertFalse(again.isCodeInspectorOpen(c.id))
        assertEquals("eigener Tab", again.tabById(b.id), again.codeWindows.value.getValue(b.id).tab)
        // zurückgeholt bzw. geschlossen gilt beim nächsten Start ebenso
        assertTrue(again.dockCode(b.id)); assertTrue(again.requestCloseCodeWindow(a.id))
        again.shutdown()
        val third = claudia(cfg)
        assertEquals(setOf(b.id), third.codeWindows.value.keys); assertFalse(third.isCodeInspectorDetached(b.id))
    }

    @Test fun restoredInspectorIsShownBesideTheChat() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val cfg = tmp.newFolder()
        val id = claudia(cfg).run { openCodeWindow(activeTab.value.id); shutdown(); activeTab.value.id }
        val again = claudia(cfg)
        setContent { ClaudiaTheme(false) { ClaudiaApp(again, "LIGHT", {}, {}) } }
        waitForIdle()
        onNodeWithContentDescription(CODE_DOCKED).assertIsDisplayed()
        onNodeWithContentDescription(CODE_WINDOW + id).assertExists()
    }

    @Test fun inspectorOfADetachedTabAndInTilesComesBackAsWindow() {
        val cfg = tmp.newFolder()
        val first = claudia(cfg)
        val a = first.activeTab.value; val b = first.newTab()
        first.detachTab(b.id); first.openCodeWindow(b.id)
        // angedockt geöffnet, erst danach Kacheln: nur vorübergehend ein eigenes Fenster
        first.openCodeWindow(a.id); first.stage.setLayout(PaneLayout.TWO)
        first.shutdown()
        val again = claudia(cfg)
        assertTrue(again.isDetached(b.id)); assertTrue(again.isCodeInspectorDetached(b.id))
        assertTrue(again.isCodeInspectorOpen(a.id)); assertFalse(again.codeDocked(a.id))
        again.stage.setLayout(PaneLayout.ONE); assertTrue(again.codeDocked(a.id))
    }

    /** Auch nach der Rückfrage zu ungespeicherten Änderungen beim Beenden. */
    @Test fun quittingWithUnsavedChangesKeepsTheInspector() = listOf(Claudia.CodeCloseChoice.SAVE, Claudia.CodeCloseChoice.DISCARD).forEach { choice ->
        val cfg = tmp.newFolder()
        val first = claudia(cfg); first.setWorkspace(tmp.newFolder())
        val s = first.activeTab.value
        val f = File(s.workspace.value, "a.py").apply { writeText("x = 1\n") }
        first.openCodeWindow(s.id)!!.run { open(f); current!!.text = "x = 2\n" }
        var quit = false
        first.requestQuit { first.shutdown(); quit = true }
        assertFalse(quit); assertTrue(first.resolveCodeClose(choice)); assertTrue(quit)
        assertEquals(if (choice == Claudia.CodeCloseChoice.SAVE) "x = 2\n" else "x = 1\n", f.readText())
        assertNull(first.codeAsk.value)
        assertTrue(claudia(cfg).isCodeInspectorOpen(s.id))
    }
}
