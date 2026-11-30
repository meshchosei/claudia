package app.claudia

import app.claudia.llm.LlmDiscovery
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.dp
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.INPUT_HINT
import app.claudia.ui.ClaudiaTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Prüft die wirklich gerenderten Pixel im Dunkelmodus: In jedem genannten Text muss es helle Pixel geben
 * (Leuchtdichte > 0,45). Schwarze Schrift auf dunklem Grund hätte nur dunkle Pixel.
 */
class DarkPixelTest {
    @get:Rule val tmp = TemporaryFolder()
    private var app: Claudia? = null
    @After fun tearDown() { app?.shutdown() }

    private fun maxLum(n: SemanticsNodeInteraction): Float {
        val px = n.captureToImage().toPixelMap()
        var max = 0f
        for (x in 0 until px.width) for (y in 0 until px.height) max = maxOf(max, px[x, y].luminance())
        return max
    }

    /** Echtes 1360 × 860-Fenster (Standard-Testfenster 1024 × 768 schneidet das Eingabefeld ab). */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun everyNamedTextIsLightInDarkMode() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val rule = this
        val c = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { app = it }
        c.server.start()
        runBlocking { c.discoverModels(); c.mcp.refresh() }
        c.history.add(HistoryEvent.Kind.PROMPT, "Frage im Verlauf")
        c.history.add(HistoryEvent.Kind.ANSWER, "Antwort im Verlauf")
        rule.setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, { null }) } }
        rule.waitForIdle()
        val targets = listOf("CLAUDiA", "  v${AppVersion.NAME}", "Kein Modell gefunden – Ollama", "meshchosei", "Frage im Verlauf", "Antwort im Verlauf", "Aufgabe für CLAUDiA")
        val node = { t: String -> if (t == "CLAUDiA") rule.onNodeWithText(t, substring = false, useUnmergedTree = true) else rule.onNodeWithText(t, substring = true, useUnmergedTree = true) }
        // Schmale rechte Spalte: untere Karten erst sichtbar scrollen (sonst kein Bild), Fehler beim Scrollen ignorieren
        val dark = targets.map { t -> t to runCatching { runCatching { node(t).performScrollTo() }; maxLum(node(t)) }.getOrElse { -1f } }.filter { it.second < 0.45f }
        assertTrue("zu dunkel: $dark", dark.isEmpty())
        // eingetippter Text im Eingabefeld
        // Mit Verlauf bleibt die Eingabezeile im Fenster (vorher schob die Liste sie hinaus: 0 × 0 px)
        val send = rule.onNodeWithText("Senden", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Senden $send", send.height > 10f && send.bottom <= 860f)
        // Hinweistext sichtbar platziert (vorher 0 × 0 px)
        val hint = rule.onNodeWithText(INPUT_HINT, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Hinweis $hint", hint.width > 100f && hint.height > 10f)
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction() and !androidx.compose.ui.test.hasText("sk-or-v1-…")).onFirst().performTextInput("Eingetippt")
        rule.waitForIdle()
        assertTrue(maxLum(rule.onNodeWithText("Eingetippt", useUnmergedTree = true)) > 0.45f)
        // Hinweis verschwindet beim Tippen
        rule.onNodeWithText(INPUT_HINT, useUnmergedTree = true).assertDoesNotExist()
        // Einstellungs-Overlay: Modell-Hinweise, Anbieter und MCP-URL ebenfalls hell auf Dunkel
        c.openSettings(Claudia.SettingsPage.MODELS); rule.waitForIdle()
        val inSettings = listOf("· Ollama nicht erreichbar", "· LM Studio nicht erreichbar", "· Ohne Key:", "Cerebras", "EINSTELLUNGEN")
            .map { t -> t to runCatching { runCatching { node(t).performScrollTo() }; maxLum(node(t)) }.getOrElse { -1f } }.filter { it.second < 0.45f }
        assertTrue("zu dunkel (Einstellungen): $inSettings", inSettings.isEmpty())
        c.openSettings(Claudia.SettingsPage.MCP); rule.waitForIdle()
        assertTrue(maxLum(node(c.server.url)) > 0.45f)
    }
}
