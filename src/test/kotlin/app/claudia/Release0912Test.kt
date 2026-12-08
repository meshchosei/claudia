package app.claudia

import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import org.junit.Assert.assertTrue
import androidx.compose.ui.text.AnnotatedString
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.CHAT_STEP
import app.claudia.ui.COPY_ALL
import app.claudia.ui.COPY_ONE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.Clip
import app.claudia.ui.CopyContextMenu
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** v0.9.13: Kopier-Kontextmenü (Auswahl, Nachricht) und feste Schrittweite der Tastatur-Navigation. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
class Release0912Test {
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

    @Test fun versionAndStep() {
        assertEquals(48f, CHAT_STEP.value, 0f)
        assertEquals("0.9.31", AppVersion.NAME)
    }

    /** Das Menü reicht den Text-Manager nach außen (für Strg+C). */
    @Test fun menuExposesSelectionManager() = androidx.compose.ui.test.runDesktopComposeUiTest {
        val holder = mutableStateOf<TextContextMenu.TextManager?>(null)
        val base = object : TextContextMenu {
            @Composable override fun Area(textManager: TextContextMenu.TextManager, state: ContextMenuState, content: @Composable () -> Unit) { content() }
        }
        val selection = object : TextContextMenu.TextManager {
            override val selectedText = AnnotatedString("markiert")
            override val cut: (() -> Unit)? = null
            override val copy: (() -> Unit)? = {}
            override val paste: (() -> Unit)? = null
            override val selectAll: (() -> Unit)? = null
        }
        setContent {
            CompositionLocalProvider(LocalTextContextMenu provides base) {
                CopyContextMenu(onCopied = {}, manager = holder) { LocalTextContextMenu.current.Area(selection, ContextMenuState()) { Text("Inhalt") } }
            }
        }
        waitForIdle()
        assertEquals("markiert", holder.value!!.selectedText.text)
    }

    @Test fun rightClickOnMessageOffersCopyMessage() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        Clip.sink = { clipboard += it; true }
        val c = claudia()
        c.history.add(HistoryEvent.Kind.PROMPT, "Frage")
        c.history.add(HistoryEvent.Kind.ANSWER, "Die ganze Antwort")
        // Menü-Darstellung ersetzen: Popup-Fenster sind im Test nicht greifbar, die Einträge dagegen schon
        val rep = object : androidx.compose.foundation.ContextMenuRepresentation {
            @Composable override fun Representation(state: ContextMenuState, items: () -> List<androidx.compose.foundation.ContextMenuItem>) {
                if (state.status is ContextMenuState.Status.Open) captured = items()
            }
        }
        setContent { CompositionLocalProvider(androidx.compose.foundation.LocalContextMenuRepresentation provides rep) { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } } }
        waitForIdle()
        onNodeWithText("Die ganze Antwort").performMouseInput { rightClick() }
        waitForIdle()
        val labels = captured.map { it.label }
        assertTrue(labels.toString(), COPY_ALL in labels && COPY_ONE in labels)
        captured.first { it.label == COPY_ONE }.onClick()
        assertEquals("Die ganze Antwort", clipboard.last())
    }
    private var captured: List<androidx.compose.foundation.ContextMenuItem> = emptyList()
}
