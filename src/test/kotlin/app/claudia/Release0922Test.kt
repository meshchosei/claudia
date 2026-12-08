package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.agent.Attachments
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.RouterSlot
import app.claudia.peer.CloneList
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.ui.ADMIN_TAB
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v0.9.23: Begrenztes Modell-Menü im Klon-Admin; Bildanhänge richten sich nach dem Router-Stufen-Modell. */
class Release0922Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val blind = LlmModel(groq, "blind-70b")
    private val seeing = LlmModel(groq, "seeing-8b", vision = true)

    @Test fun versionIs0922() {
        assertEquals("0.9.25", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.25\""))
        assertEquals("# CLAUDiA v0.9.25", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.25"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.25\""))
    }

    // ------------------------------------------------------------------ Klon-Admin: Modell-Menü

    private fun setModels(app: Claudia, models: List<LlmModel>) {
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(app) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = models
    }

    // ------------------------------------------------------------------ Bildanhänge im Lokal-Router

    /** Anfragen: Modell-ID → wurde ein Bild-Teil mitgeschickt? */
    private val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())

    private fun claudia(limitImages: Boolean = false): Claudia = Claudia(Config(tmp.newFolder()), FakeHttp(),
        object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                val image = messages.any { (it.opt("content") as? JSONArray)?.toString()?.contains("image_url") == true }
                sent += model.id to image
                // jede Anfrage mit Bild ins Rate-Limit: so scheitert auch die allgemeine Ausweichlogik und der Router eskaliert
                if (limitImages && image) throw LlmException("zu viele Anfragen", 429)
                return ChatReply("ok", emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) },
        scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder()).also { app ->
        apps += app; app.setWorkspace(tmp.newFolder()); setModels(app, listOf(blind, seeing))
    }

    private fun askWithImage(app: Claudia) {
        val png = tmp.newFile("bild${sent.size}.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val image = Attachments.load(png).getOrThrow()
        runBlocking { app.agent.run("Was zeigt das Bild?", app.model.value!!, attachments = listOf(image)) }
    }

    private fun notes(app: Claudia) = app.history.events.value.map { it.text }.filter { it.startsWith("Bilder nicht übertragen") }

    @Test fun imagesGoToAVisionStageEvenIfTheTabModelIsBlind() {
        val app = claudia()
        app.selectModel(blind)
        app.toggleRouterSlot(RouterSlot.GENERAL, seeing.key)
        app.setRouterEnabled(true)
        askWithImage(app)
        assertEquals(listOf(seeing.id to true), sent.toList())
        assertTrue(notes(app).toString(), notes(app).isEmpty())
    }

    @Test fun imagesAreHeldBackForABlindStageEvenIfTheTabModelSees() {
        val app = claudia()
        app.selectModel(seeing)
        app.toggleRouterSlot(RouterSlot.GENERAL, blind.key)
        app.setRouterEnabled(true)
        askWithImage(app)
        assertEquals(listOf(blind.id to false), sent.toList())
        assertEquals(1, notes(app).size)
        assertTrue(notes(app).single().contains(blind.id))
    }

    @Test fun escalationAfterRateLimitChecksTheEscalationModelAgain() {
        val app = claudia(limitImages = true)
        app.selectModel(seeing)
        app.toggleRouterSlot(RouterSlot.GENERAL, seeing.key)
        app.toggleRouterSlot(RouterSlot.ESCALATION, blind.key)
        app.setRouterEnabled(true)
        askWithImage(app)
        // erste Anfrage mit Bild, Eskalation ohne – auch wenn die Ausweichlogik dazwischen weitere Versuche macht
        assertEquals(seeing.id to true, sent.first())
        assertEquals(blind.id to false, sent.last())
        // genau ein Bild-Hinweis: vom Router („Bilder nicht übertragen“) oder vom Ausweichen („Bildanhänge entfernt“, 0.9.23)
        assertEquals(1, app.history.events.value.count { it.text.startsWith("Bilder nicht übertragen") || it.text.startsWith("Bildanhänge entfernt") })
    }
}
