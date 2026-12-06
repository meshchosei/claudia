package app.claudia

import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.CHAT_BANNER
import app.claudia.ui.CLEAR_CHAT
import app.claudia.ui.COPIED
import app.claudia.ui.COPY_ALL
import app.claudia.ui.COPY_ONE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.Clip
import app.claudia.ui.CopyContextMenu
import app.claudia.ui.transcript
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Kopieren mit sichtbarem Feedback: Alles-kopieren- und Löschen-Icon in GESPRÄCH, Kopieren je Nachricht, Rechtsklick-Kopieren. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
class CopyUiTest {
    @get:Rule val tmp = TemporaryFolder()
    private var app: Claudia? = null
    private val clipboard = mutableListOf<String>()
    private val realSink = Clip.sink; private val realAwt = Clip.awt; private val realCompose = Clip.compose
    private val realPublish = Clip.publishPrimary; private val realPrimary = Clip.primary
    // echte Zwischenablage/PRIMARY des Desktops im Test nicht anfassen
    @org.junit.Before fun quietClipboard() { Clip.awt = { false }; Clip.compose = { _, _ -> false }; Clip.publishPrimary = {}; Clip.primary = { null } }
    @After fun tearDown() { app?.shutdown(); Clip.sink = realSink; Clip.awt = realAwt; Clip.compose = realCompose; Clip.publishPrimary = realPublish; Clip.primary = realPrimary }

    private fun claudia() = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(),
        object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList()) },
        mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { app = it }

    @Test fun copyAllAndSingleMessageWithFeedback() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        Clip.sink = { clipboard += it; true }
        val c = claudia()
        c.history.add(HistoryEvent.Kind.PROMPT, "Wie spät ist es?")
        val answer = c.history.add(HistoryEvent.Kind.ANSWER, "Es ist 12:00 Uhr.")
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        mainClock.autoAdvance = false

        // Alles kopieren → ganzes Gespräch in der Zwischenablage, „✓ Kopiert“ sichtbar, Icon wird zum Häkchen
        onNodeWithContentDescription(COPY_ALL).assertIsEnabled().performClick()
        mainClock.advanceTimeBy(100)
        assertEquals(transcript(c.history.events.value), clipboard.last())
        assertTrue(clipboard.last().contains("DU  ") && clipboard.last().contains("Wie spät ist es?") && clipboard.last().contains("CLAUDiA  ") && clipboard.last().contains("Es ist 12:00 Uhr."))
        onNodeWithText("✓ $COPIED").assertExists()
        // nach 1,5 s wieder weg
        mainClock.advanceTimeBy(1600)
        onNodeWithText("✓ $COPIED").assertDoesNotExist()

        // einzelne Nachricht
        onNodeWithContentDescription("$COPY_ONE ${answer.seq}").performClick()
        mainClock.advanceTimeBy(100)
        assertEquals("Es ist 12:00 Uhr.", clipboard.last())
        onNodeWithText(COPIED).assertExists()                 // an der Nachricht
        onNodeWithText("✓ $COPIED").assertExists()            // in der Titelzeile
        mainClock.advanceTimeBy(1600)
        onNodeWithText(COPIED).assertDoesNotExist()

        // Verlauf löschen (Icon) → leeres Gespräch mit Banner; Kopieren dann gesperrt
        onNodeWithContentDescription(CLEAR_CHAT).performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithContentDescription(CHAT_BANNER).assertExists()
        onNodeWithText("Es ist 12:00 Uhr.").assertDoesNotExist()
    }

    /** Rechtsklick „Kopieren“ in einer Textauswahl: Zwischenablage direkt befüllt, Original-Aktion läuft, Feedback gemeldet. */
    @Test fun contextMenuCopyFillsClipboardAndReports() = androidx.compose.ui.test.runDesktopComposeUiTest {
        Clip.sink = { clipboard += it; true }
        var captured: TextContextMenu.TextManager? = null
        var originalCopied = 0
        var reported = 0
        val recorder = object : TextContextMenu {
            @Composable override fun Area(textManager: TextContextMenu.TextManager, state: ContextMenuState, content: @Composable () -> Unit) { captured = textManager; content() }
        }
        val selection = object : TextContextMenu.TextManager {
            override val selectedText = AnnotatedString("markierter Text")
            override val cut: (() -> Unit)? = null
            override val copy: (() -> Unit)? = { originalCopied++ }
            override val paste: (() -> Unit)? = null
            override val selectAll: (() -> Unit)? = null
        }
        setContent {
            CompositionLocalProvider(LocalTextContextMenu provides recorder) {
                CopyContextMenu(onCopied = { reported++ }) {
                    // so ruft SelectionContainer das Menü auf
                    LocalTextContextMenu.current.Area(selection, ContextMenuState()) { Text("Inhalt") }
                }
            }
        }
        waitForIdle()
        onNodeWithText("Inhalt").assertExists()
        captured!!.copy!!.invoke()
        assertEquals(1, originalCopied)
        assertEquals(listOf("markierter Text"), clipboard)
        assertEquals(1, reported)
        assertEquals(null, captured!!.cut)
    }
}
