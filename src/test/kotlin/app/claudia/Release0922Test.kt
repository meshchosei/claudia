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
import app.claudia.ui.CLONE_MODEL_MENU
import app.claudia.ui.CLONE_MODEL_SCROLLBAR
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_ACTIVE
import app.claudia.ui.MODEL_FILTER
import app.claudia.ui.MODEL_MENU_BOX
import app.claudia.ui.MODEL_MENU_MAX_HEIGHT
import app.claudia.ui.MODEL_PICK
import app.claudia.ui.NOT_ON_CLONE
import app.claudia.ui.NOT_ON_CLONE_LOCAL
import app.claudia.ui.cloneMenuModels
import app.claudia.ui.cloneModelGroups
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

/** v0.9.22: Begrenztes Modell-Menü im Klon-Admin; Bildanhänge richten sich nach dem Router-Stufen-Modell. */
class Release0922Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val blind = LlmModel(groq, "blind-70b")
    private val seeing = LlmModel(groq, "seeing-8b", vision = true)

    @Test fun versionIs0922() {
        assertEquals("0.9.22", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.22\""))
        assertEquals("# CLAUDiA v0.9.22", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.22"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.22\""))
    }

    // ------------------------------------------------------------------ Klon-Admin: Modell-Menü

    private fun setModels(app: Claudia, models: List<LlmModel>) {
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(app) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = models
    }

    @Test fun mothersModelsAreOnlyAvailableWhenTheCloneReportsThem() {
        val ollama = LlmModel(Provider.OLLAMA, "shared:7b")
        val reported = listOf(JSONObject().put("key", ollama.key).put("id", ollama.id).put("provider", ollama.provider.label).put("local", true),
            // gleicher Anbietername, anderer Slug (eigener Endpunkt) → derselbe Eintrag
            JSONObject().put("key", "custom-2:m").put("id", "m").put("provider", "Mein Server"))
        val mine = LlmModel(Provider("custom-1", "Mein Server", "https://x.example/v1"), "m")
        val local = LlmModel(Provider.FREELLMAPI, "auto")
        val all = cloneMenuModels(reported, listOf(ollama, mine, local, blind))
        assertEquals(listOf(ollama.key, "custom-2:m", local.key, blind.key), all.map { it.getString("key") })
        assertEquals(listOf(true, true, false, false), all.map { it.optBoolean("available", true) })
        // Anbieter mit wählbaren Modellen stehen oben
        assertEquals(listOf("Ollama (lokal)", "Mein Server", local.provider.label, "Groq"), cloneModelGroups(all).map { it.first })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun cloneMenuStaysBoundedWithHundredsOfModelsAndGreysOutUnreportedOnes() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val tags = HttpResult(200, """{"models":[""" + (1..850).joinToString(",") { """{"name":"modell-%03d:7b"}""".format(it) } + "]}")
        val token = "cd".repeat(32)
        val clone = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock(token),
            discovery = { LlmDiscovery(FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to tags)), tmp.newFolder(), env = emptyMap()) }).also { apps += it }
        runBlocking { clone.discoverModels() }; assertTrue(clone.startServer())
        val ctrl = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            motherLock = app.claudia.peer.MotherLock(File(tmp.newFolder(), "m.lock")),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it }
        val cli = LlmModel(Provider("CLI", "Probe CLI", "/usr/bin/probe", cli = app.claudia.llm.CliSpec(listOf("/usr/bin/probe"))), "probe-cli")
        val gateway = LlmModel(Provider.FREELLMAPI, "gateway-auto")
        setModels(ctrl, listOf(blind, cli, gateway))
        ctrl.secureClones.add(SecureClone("x", token, 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, token, "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        waitUntil(10_000) { runCatching { onNodeWithContentDescription(MODEL_ACTIVE).assertExists(); true }.getOrDefault(false) }
        onNodeWithText("850 Modelle", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(MODEL_PICK).performClick(); waitForIdle()
        val box = onNodeWithContentDescription(MODEL_MENU_BOX).getBoundsInRoot()
        assertTrue("Höhe $box", box.bottom - box.top <= MODEL_MENU_MAX_HEIGHT + 1.dp && box.bottom <= 860.dp)
        onNodeWithContentDescription(CLONE_MODEL_SCROLLBAR).assertExists()
        // bis ans Ende scrollbar
        val last = clone.models.value.maxBy { it.id }
        onNodeWithContentDescription(CLONE_MODEL_MENU).performScrollToNode(hasContentDescription("$MODEL_PICK: ${last.key}"))
        onNodeWithContentDescription("$MODEL_PICK: ${last.key}").assertIsEnabled()
        // Modelle, die nur die Mutter kennt: sichtbar, aber ausgegraut
        listOf(blind to NOT_ON_CLONE, cli to NOT_ON_CLONE_LOCAL, gateway to NOT_ON_CLONE_LOCAL).forEach { (m, hint) ->
            onNodeWithContentDescription(MODEL_FILTER).performTextInput(m.id); waitForIdle()
            onNodeWithContentDescription("$MODEL_PICK: ${m.key}").assertIsNotEnabled()
            onNodeWithText(hint, useUnmergedTree = true).assertExists()
            onNodeWithContentDescription(MODEL_FILTER).performTextClearance(); waitForIdle()
        }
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
        assertEquals(1, notes(app).size)
    }
}
