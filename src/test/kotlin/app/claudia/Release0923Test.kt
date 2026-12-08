package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.CliSpec
import app.claudia.llm.FallbackChat
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.peer.CloneList
import app.claudia.peer.MotherLock
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.ui.ADMIN_TAB
import app.claudia.ui.CLONE_MODEL_CHECK
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_ACTIVE
import app.claudia.ui.MODEL_FIELD
import app.claudia.ui.MODEL_ITEM
import app.claudia.ui.NOT_ON_CLONE
import app.claudia.ui.NOT_ON_CLONE_LOCAL
import app.claudia.ui.SWITCH_VIA_MAIN
import app.claudia.ui.cloneHint
import app.claudia.ui.cloneUsable
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * v0.9.23: Klon-Admin ohne eigenes Dropdown (Textanzeige mit Fähigkeiten und automatischem Antwort-Check); die Hauptauswahl
 * oben steuert das LLM des Klons, solange das Overlay offen ist; Bildanhänge fallen beim Ausweichen auf ein Textmodell weg.
 */
class Release0923Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val blind = LlmModel(groq, "blind-70b")
    private val seeing = LlmModel(groq, "seeing-8b", vision = true)
    private val cli = LlmModel(Provider("CLI", "Probe CLI", "/usr/bin/probe", cli = CliSpec(listOf("/usr/bin/probe"))), "probe-cli")
    private val ollama = LlmModel(Provider.OLLAMA, "llama3:8b")
    private val token = "cd".repeat(32)

    @Test fun versionIs0923() {
        assertEquals("0.9.23", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.23\""))
        assertEquals("# CLAUDiA v0.9.23", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.23"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.23\""))
    }

    // ------------------------------------------------------------------ Klon-Modell: nur was der Klon meldet

    @Test fun cloneUsableOnlyForWhatTheCloneReportsAndNeverLocalOrCli() {
        val mine = LlmModel(Provider("custom-1", "Mein Server", "https://x.example/v1"), "m")
        val reported = listOf(
            JSONObject().put("key", blind.key).put("id", blind.id).put("provider", "Groq"),
            // gleicher Anbietername, anderer Slug (eigener Endpunkt) → gilt als gemeldet
            JSONObject().put("key", "custom-2:m").put("id", "m").put("provider", "Mein Server"),
            // lokaler Server: auch wenn der Klon ihn meldet, ist er auf dem Klon nicht über die Mutter wählbar
            JSONObject().put("key", ollama.key).put("id", ollama.id).put("provider", ollama.provider.label).put("local", true))
        assertTrue(cloneUsable(blind, reported))
        assertTrue(cloneUsable(mine, reported))
        assertFalse(cloneUsable(seeing, reported))                                  // vom Klon nicht gemeldet
        assertFalse(cloneUsable(ollama, reported))                                  // lokal
        assertFalse(cloneUsable(cli, listOf(JSONObject().put("key", cli.key).put("id", cli.id).put("provider", "Probe CLI"))))  // CLI
        assertEquals(NOT_ON_CLONE, cloneHint(seeing))
        assertEquals(NOT_ON_CLONE_LOCAL, cloneHint(ollama))
    }

    /** Klon mit genau diesen Modellen; sein Antwort-Check bekommt eine Antwort. */
    private fun cloneWith(models: List<LlmModel>, active: LlmModel): Claudia {
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock(token),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) },
            llmOverride = object : ChatBackend {
                override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("OK", emptyList())
            }).also { apps += it }
        assertTrue(c.startServer())
        setModels(c, models); c.selectModel(active)
        return c
    }

    /** Mutter mit eigenen Modellen, die den Klon als verbunden kennt. */
    private fun motherFor(clone: Claudia, models: List<LlmModel>): Claudia {
        val ctrl = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            motherLock = MotherLock(File(tmp.newFolder(), "m.lock")),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it }
        setModels(ctrl, models)
        ctrl.secureClones.add(SecureClone("x", token, 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, token, "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        return ctrl
    }

    private fun setModels(app: Claudia, models: List<LlmModel>) {
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(app) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = models
    }

    // ------------------------------------------------------------------ Klon-Admin: Textanzeige statt Dropdown

    @OptIn(ExperimentalTestApi::class)
    @Test fun cloneAdminShowsTheModelAsTextWithCapabilitiesAndAnAutomaticCheck() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val clone = cloneWith(listOf(blind, seeing), active = seeing)
        val ctrl = motherFor(clone, listOf(blind))
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        waitUntil(10_000) { runCatching { onNodeWithContentDescription(MODEL_ACTIVE).assertExists(); true }.getOrDefault(false) }
        // Textanzeige: Modell, Anbieter, Fähigkeiten – und der Hinweis auf die Hauptauswahl
        onNodeWithText(seeing.id, useUnmergedTree = true).assertExists()
        assertTrue(onAllNodes(hasText("Groq"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodes(hasText("Vision", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        onNodeWithText(SWITCH_VIA_MAIN, useUnmergedTree = true).assertExists()
        // automatischer Antwort-Check auf dem Klon
        waitUntil(10_000) { runCatching { onNodeWithText("✓ antwortet", substring = true, useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
        // das frühere Auswahl-Dropdown gibt es nicht mehr
        assertTrue(onAllNodes(hasContentDescription("Klon-Modell wählen", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun cloneAdminShowsTheShortErrorWhenTheModelDoesNotAnswer() = runDesktopComposeUiTest(width = 1360, height = 860) {
        // Klon mit einem Modell, das nicht antwortet
        val broken = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock(token),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) },
            llmOverride = object : ChatBackend {
                override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = throw LlmException("HTTP 429 (Rate-Limit)", 429)
            }).also { apps += it }
        assertTrue(broken.startServer()); setModels(broken, listOf(seeing)); broken.selectModel(seeing)
        val ctrl = motherFor(broken, listOf(seeing))
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        waitUntil(10_000) { runCatching { onNodeWithText("✕ HTTP 429 (Rate-Limit)", substring = true, useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
    }

    // ------------------------------------------------------------------ Hauptauswahl steuert den Klon

    @OptIn(ExperimentalTestApi::class)
    @Test fun mainSelectionSetsTheCloneModelWhileTheAdminIsOpen() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val clone = cloneWith(listOf(blind, seeing), active = blind)
        val unknown = LlmModel(groq, "unknown-8b")                           // nur die Mutter kennt
        val ctrl = motherFor(clone, listOf(blind, seeing, unknown, cli, ollama))
        val motherBefore = ctrl.model.value?.key
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        // oben steht das LLM des Klons
        waitUntil(10_000) { runCatching { onNodeWithText("→  " + blind.id, substring = true, useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        waitUntil(5000) { runCatching { onNodeWithContentDescription(MODEL_ITEM + seeing.key).assertExists(); true }.getOrDefault(false) }
        // nicht auf dem Klon lauffähig: ausgegraut mit Grund
        onNodeWithContentDescription(MODEL_ITEM + unknown.key).assertIsNotEnabled()
        assertTrue(onAllNodes(hasText(NOT_ON_CLONE), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        onNodeWithContentDescription(MODEL_ITEM + cli.key).assertIsNotEnabled()
        onNodeWithContentDescription(MODEL_ITEM + ollama.key).assertIsNotEnabled()
        assertTrue(onAllNodes(hasText(NOT_ON_CLONE_LOCAL), useUnmergedTree = true).fetchSemanticsNodes().size == 2)
        onNodeWithContentDescription(MODEL_ITEM + seeing.key).assertIsEnabled()
        // wählbar: ein Klick setzt es sofort auf dem Klon – die Mutter bleibt, wie sie war
        onNodeWithContentDescription(MODEL_ITEM + seeing.key).performClick(); waitForIdle()
        waitUntil(10_000) { clone.model.value?.key == seeing.key }
        waitUntil(5000) { runCatching { onNodeWithText("→  " + seeing.id, substring = true, useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
        assertEquals(motherBefore, ctrl.model.value?.key)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun mainMenuOpensAtTheCloneModelEvenWithHundredsOfModels() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val many = (1..120).map { LlmModel(groq, "modell-%03d".format(it)) }
        val clone = cloneWith(many, active = many.last())
        val ctrl = motherFor(clone, many)
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        waitUntil(10_000) { runCatching { onNodeWithText("→  " + many.last().id, substring = true, useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        // beim Öffnen steht das aktive Klon-Modell im Blick – auch ganz unten in der Liste
        waitUntil(5000) { runCatching { onNodeWithContentDescription(MODEL_ITEM + many.last().key).assertExists(); true }.getOrDefault(false) }
        // nur die sichtbaren Zeilen werden aufgebaut
        assertTrue(onAllNodes(hasContentDescription(MODEL_ITEM, substring = true)).fetchSemanticsNodes().size < 30)
    }

    // ------------------------------------------------------------------ Bildanhänge beim Ausweichen

    private val picture = JSONObject().put("role", "user").put("content", JSONArray()
        .put(JSONObject().put("type", "text").put("text", "Was zeigt das Bild?"))
        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/png;base64,AAAA"))))

    private fun hasImage(m: JSONObject) = (m.opt("content") as? JSONArray)?.toString()?.contains("image_url") == true

    @Test fun fallbackToATextOnlyModelDropsTheImagesAndNotesItOnce() = runBlocking {
        val sent = mutableListOf<Pair<String, Boolean>>()
        val inner = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                sent += model.id to messages.any(::hasImage)
                if (model.id == seeing.id) throw LlmException("zu viele Anfragen", 429)
                return ChatReply("ok", emptyList())
            }
        }
        val notes = mutableListOf<String>()
        val fallback = FallbackChat(inner, { listOf(seeing, blind) }, note = { notes += it }, sleep = {})
        assertEquals("ok", fallback.complete(seeing, listOf(picture), JSONArray()).content)
        // das Textmodell bekommt den Text, aber kein Bild
        assertEquals(listOf(seeing.id to true, blind.id to false), sent)
        assertEquals(1, notes.count { it.startsWith("Bildanhänge entfernt") })

        // gemerktes Ausweichmodell: die nächste Anfrage mit Bild geht ebenfalls ohne Bild – wieder genau ein Hinweis
        sent.clear(); notes.clear()
        fallback.complete(seeing, listOf(picture), JSONArray())
        assertEquals(listOf(blind.id to false), sent)
        assertEquals(1, notes.count { it.startsWith("Bildanhänge entfernt") })

        // reiner Text: kein Hinweis
        notes.clear()
        fallback.complete(seeing, listOf(JSONObject().put("role", "user").put("content", "nur Text")), JSONArray())
        assertTrue(notes.none { it.startsWith("Bildanhänge") })
    }

    @Test fun forModelKeepsImagesOnlyForAVisionTarget() {
        val toText = FallbackChat.forModel(blind, listOf(picture)).single()
        assertFalse(toText.toString().contains("image_url"))
        assertTrue(toText.getString("content").contains("Was zeigt das Bild?"))
        assertTrue(toText.getString("content").contains("NICHT übertragen"))
        assertTrue(FallbackChat.forModel(seeing, listOf(picture)).single().toString().contains("image_url"))
    }
}
