package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.Provider
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.ONLINE_SOURCES_SWITCH
import app.claudia.ui.STARTER_APPLY
import app.claudia.ui.STARTER_DIALOG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Frischer Erststart ohne Starter-Setup ist wirklich nackt: nur lokale LLMs – freie Online-Quellen erst nach ausdrücklicher Wahl. */
class NakedStartTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val routes = mapOf(
        "http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"qwen2.5-coder:7b"}]}"""),
        "http://127.0.0.1:8080/v1/models" to HttpResult(200, """{"data":[{"id":"gemma-3-12b.gguf"}]}"""),
        "https://api.llm7.io/v1/models" to HttpResult(200, """{"data":[{"id":"llm7-chat"}]}"""),
        "https://api.groq.com/openai/v1/models" to HttpResult(200, """{"data":[{"id":"llama-3.3-70b-versatile"}]}"""))

    private fun discovery(http: FakeHttp, env: Map<String, String> = emptyMap(), online: () -> Boolean) =
        LlmDiscovery(http, tmp.newFolder(), env = env, catalog = { FreeCatalog.DEFAULTS }, onlineFree = online)

    @Test fun discoveryAsksNoAnonymousProviderWhenNaked() {
        val http = FakeHttp(routes)
        val r = discovery(http) { false }.discover()
        assertEquals(setOf("OLLAMA:qwen2.5-coder:7b", "LLAMACPP:gemma-3-12b.gguf"), r.models.map { it.key }.toSet())
        assertTrue("kein einziger Online-Abruf: ${http.requests.map { it.first }}", http.requests.none { it.first.startsWith("https://") })
        assertTrue(r.notes.any { it.startsWith("Freie Online-Quellen aus") })
        assertTrue(r.models.all { it.local })
        // Key aus der Umgebung zählt im nackten Zustand nicht – nur ein in CLAUDiA eingetragener Key lädt seinen Anbieter
        val env = FakeHttp(routes)
        val fromEnv = discovery(env, env = mapOf("GROQ_API_KEY" to "gsk_x")) { false }.discover()
        assertTrue(fromEnv.models.none { it.id == "llama-3.3-70b-versatile" }); assertTrue(env.requests.none { it.first.startsWith("https://") })
        val k = FakeHttp(routes)
        val keyed = discovery(k) { false }.discover { slug -> if (slug == "groq") "gsk_cfg" else null }
        assertTrue(keyed.models.any { it.id == "llama-3.3-70b-versatile" })
        assertTrue(keyed.models.none { it.id == "llm7-chat" }); assertTrue(k.requests.none { it.first.contains("llm7") })
        // freie Quellen an → anonyme Anbieter laden
        assertTrue(discovery(FakeHttp(routes)) { true }.discover().models.any { it.id == "llm7-chat" })
        assertEquals(Provider.LLAMACPP, r.models.single { it.id == "gemma-3-12b.gguf" }.provider)
    }

    private fun claudia(cfg: Config, wired: Boolean = true): Claudia {
        val http = FakeHttp(routes)
        return Claudia(cfg, http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            // wired = wie die eingebaute Erkennung (Schalter durchgereicht); sonst liefert die Erkennung alles und Claudia muss filtern
            discovery = { discovery(http) { if (wired) cfg.onlineSources else true } }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    @Test fun freshStartIsNakedUntilStarterSetupThenOnlineImmediately() {
        val cfg = Config(tmp.newFolder())
        assertTrue("ältere Installation ohne Eintrag: wie bisher an", cfg.onlineSources)
        acceptFirstStart(cfg)
        assertFalse(cfg.onlineSources); assertTrue(cfg.disclaimerAccepted)
        val c = claudia(cfg)
        runBlocking { c.discoverModels() }
        assertEquals(setOf("qwen2.5-coder:7b", "gemma-3-12b.gguf"), c.models.value.map { it.id }.toSet())
        assertTrue(c.model.value!!.local)
        c.checkStarter(); assertTrue(c.starterOffer.value)
        // „Selbst einrichten“ → bleibt nackt
        c.declineStarter(); runBlocking { c.discoverModels() }
        assertTrue(c.models.value.all { it.local })
        // „Freie Quellen & Starter-Setup laden“ → sofort online
        c.applyStarter()
        assertTrue(Config(cfg.dir).onlineSources)
        val t0 = System.currentTimeMillis(); while (c.models.value.none { it.id == "llm7-chat" } && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertTrue(c.models.value.any { it.id == "llm7-chat" })
        // bereits entschieden: ein erneutes Bestätigen setzt nichts zurück
        acceptFirstStart(cfg); assertTrue(cfg.onlineSources)
    }

    @Test fun claudiaDropsAnonymousModelsWhenNakedEvenIfDiscoveryReturnsThem() {
        val cfg = Config(tmp.newFolder()); cfg.onlineSources = false
        val c = claudia(cfg, wired = false)
        runBlocking { c.discoverModels() }
        assertTrue(c.models.value.none { it.id == "llm7-chat" })
        assertTrue(c.models.value.any { it.id == "qwen2.5-coder:7b" })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun settingsSwitchAndStarterButtonTurnOnFreeSources() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val cfg = Config(tmp.newFolder()); acceptFirstStart(cfg)
        val c = claudia(cfg); runBlocking { c.discoverModels() }; c.checkStarter()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(STARTER_DIALOG).assertExists()
        onNodeWithContentDescription(STARTER_APPLY).performClick()
        waitUntil(5000) { c.models.value.any { it.id == "llm7-chat" } }
        // ausschalten und gezielt wieder einschalten über Einstellungen → 1 Modelle & Katalog
        c.setOnlineSources(false)
        waitUntil(5000) { c.models.value.none { it.id == "llm7-chat" } }
        c.openSettings(Claudia.SettingsPage.MODELS); waitForIdle()
        onNodeWithContentDescription(ONLINE_SOURCES_SWITCH).performScrollTo().performClick()
        waitUntil(5000) { c.models.value.any { it.id == "llm7-chat" } }
        assertTrue(Config(cfg.dir).onlineSources)
    }
}
