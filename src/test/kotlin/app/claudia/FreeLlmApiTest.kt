package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatClient
import app.claudia.llm.FallbackChat
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.Tier
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FREELLMAPI_SWITCH
import app.claudia.ui.ModelGroups
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Schalter „Lokales FreeLLMAPI (:3001) erkennen“ und Parsen von `:3001/v1/models`. */
class FreeLlmApiTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val models = """{"object":"list","data":[
        {"id":"groq/llama-3.3-70b-versatile","object":"model"},{"id":"auto","object":"model"},{"id":"gemini/text-embedding-004"},
        {"id":"auto:fast"},{"id":"auto:smart"},{"id":"fusion"},{"id":"openrouter/qwen/qwen3-coder:free"},{"id":"auto"}]}"""
    private val url = "http://127.0.0.1:3001/v1/models"

    @Test fun parsesRouterModelsFirstAndDropsEmbeddings() {
        val ms = LlmDiscovery.parseFreeLlmApi(models)
        assertEquals(listOf("auto", "auto:fast", "auto:smart", "fusion", "groq/llama-3.3-70b-versatile", "openrouter/qwen/qwen3-coder:free"), ms.map { it.id })
        assertTrue(ms.all { it.provider == Provider.FREELLMAPI && it.free && it.local && it.tier == Tier.GATEWAY })
        assertTrue(ms.single { it.id == "auto:smart" }.reasoning)
        assertTrue(ms.last().coder)
        assertEquals("FREELLMAPI:auto", ms.first().key)
        // auch eine nackte Liste
        assertEquals(listOf("auto", "x"), LlmDiscovery.parseFreeLlmApi("""["x","auto"]""").map { it.id })
        // eigene Gruppe im Dropdown, kein automatisches Ausweichen (der Router weicht selbst aus)
        assertEquals(listOf("LOKAL", "LOKALES GATEWAY · FREELLMAPI"), ModelGroups(ms + LlmModel(Provider.OLLAMA, "llama3")).map { it.first })
        assertFalse(ms.any { FallbackChat.eligible(it) })
    }

    @Test fun switchOffMeansPort3001IsNeverQueried() {
        val http = FakeHttp(mapOf(url to HttpResult(200, models)))
        val off = LlmDiscovery(http, tmp.newFolder(), env = emptyMap()).discover()
        assertTrue(http.requests.none { it.first.contains(":3001") })
        assertTrue(off.models.none { it.provider == Provider.FREELLMAPI })
        assertTrue(off.notes.none { it.contains("FreeLLMAPI") })
        val on = LlmDiscovery(http, tmp.newFolder(), env = emptyMap(), freeLlmApi = { true }).discover()
        assertEquals(6, on.models.count { it.provider == Provider.FREELLMAPI })
        assertTrue(on.notes.toString(), on.notes.contains("FreeLLMAPI (127.0.0.1:3001): 6 Modell(e)"))
        // läuft nicht / verlangt Token
        assertTrue(LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap(), freeLlmApi = { true }).discover().notes.contains("FreeLLMAPI (127.0.0.1:3001) nicht erreichbar"))
        assertTrue(LlmDiscovery(FakeHttp(mapOf(url to HttpResult(401, "{}"))), tmp.newFolder(), env = emptyMap(), freeLlmApi = { true }).discover()
            .notes.any { it.contains("Token nötig") && it.contains("401") })
    }

    @Test fun tokenGoesOnlyToTheGateway() = runBlocking {
        val http = FakeHttp(mapOf(url to HttpResult(200, models), "http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}"""),
            "http://127.0.0.1:3001/v1/chat" to HttpResult(200, """{"choices":[{"message":{"content":"hi"}}]}"""),
            "http://127.0.0.1:11434/v1/chat" to HttpResult(200, """{"choices":[{"message":{"content":"hi"}}]}""")))
        val r = LlmDiscovery(http, tmp.newFolder(), env = emptyMap(), freeLlmApi = { true }, freeLlmApiKey = { " freellmapi-geheim " }).discover()
        assertEquals("Bearer freellmapi-geheim", http.requests.single { it.first == url }.third["Authorization"])
        assertEquals("freellmapi-geheim", r.keys["FREELLMAPI"])
        val chat = ChatClient(http, { p -> r.keys[p.name] })
        chat.complete(r.models.first { it.provider == Provider.FREELLMAPI }, listOf(JSONObject().put("role", "user").put("content", "x")), JSONArray())
        chat.complete(r.models.first { it.provider == Provider.OLLAMA }, listOf(JSONObject().put("role", "user").put("content", "x")), JSONArray())
        assertEquals("Bearer freellmapi-geheim", http.requests.single { it.first.startsWith("http://127.0.0.1:3001/v1/chat") }.third["Authorization"])
        assertNull(http.requests.single { it.first.startsWith("http://127.0.0.1:11434/v1/chat") }.third["Authorization"])   // nie an Ollama
        assertTrue(http.requests.filter { it.first.contains("11434") }.none { it.third.values.any { v -> "geheim" in v } })
    }

    @Test fun switchAndTokenArePersistedAndUsedByClaudia() = runBlocking {
        val cfg = Config(tmp.newFolder("cfg"))
        assertFalse(cfg.freeLlmApi)                                           // Standard: aus
        val http = FakeHttp(mapOf(url to HttpResult(200, models)))
        val home = tmp.newFolder("home")
        val c = Claudia(cfg, http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap(), freeLlmApi = { cfg.freeLlmApi }, freeLlmApiKey = { cfg.freeLlmApiKey }) }).also { apps += it }
        c.discoverModels()
        assertTrue(c.models.value.none { it.provider == Provider.FREELLMAPI })
        c.setFreeLlmApi(true); c.setFreeLlmApiKey("freellmapi-abc")
        repeat(100) { if (c.models.value.none { it.provider == Provider.FREELLMAPI }) kotlinx.coroutines.delay(20) }
        assertEquals("auto", c.models.value.first { it.provider == Provider.FREELLMAPI }.id)
        // dauerhaft gespeichert
        val again = Config(cfg.dir)
        assertTrue(again.freeLlmApi); assertEquals("freellmapi-abc", again.freeLlmApiKey)
        c.setFreeLlmApi(false); c.setFreeLlmApiKey("")
        assertFalse(Config(cfg.dir).freeLlmApi); assertNull(Config(cfg.dir).freeLlmApiKey)
    }

    // ------------------------------------------------------------------ editierbare URL (anderer Port, Mini-Server im LAN)

    @Test fun gatewayUrlIsNormalizedAndValidated() {
        fun n(s: String) = Provider.normalizeGatewayUrl(s)
        assertEquals(Provider.FREELLMAPI_DEFAULT_URL to null, n(""))
        assertEquals("http://127.0.0.1:3002/v1" to null, n("http://127.0.0.1:3002/v1/"))
        assertEquals("http://192.168.178.5:3001/v1" to null, n("192.168.178.5:3001"))                  // Schema und /v1 ergänzt
        assertEquals("http://192.168.178.5:3001/v1" to null, n("http://192.168.178.5:3001/v1/models"))
        assertEquals("https://gw.example/api/v1" to null, n("https://gw.example/api/v1/chat/completions"))
        assertEquals("URL muss mit http:// oder https:// beginnen", n("ftp://x/v1").second)
        assertEquals("Zugangsdaten gehören ins Token-Feld, nicht in die URL", n("http://user:pw@host:3001/v1").second)
        assertEquals("192.168.178.5:3001", Provider.hostPort("http://192.168.178.5:3001/v1"))
        // Gateway bleibt Gateway – auch unter anderer Adresse
        val lan = Provider.freeLlmApi("http://192.168.178.5:3001/v1")
        assertEquals("FreeLLMAPI (192.168.178.5:3001)", lan.label)
        assertEquals(Tier.GATEWAY, LlmModel(lan, "auto").tier)
        assertEquals("FREELLMAPI:auto", LlmModel(lan, "auto").key)
    }

    @Test fun lanGatewayIsQueriedAndGetsTheTokenOnlyThere() = runBlocking {
        val lanModels = "http://192.168.178.5:3001/v1/models"
        val http = FakeHttp(mapOf(lanModels to HttpResult(200, models), url to HttpResult(200, models),
            "http://192.168.178.5:3001/v1/chat" to HttpResult(200, """{"choices":[{"message":{"content":"hi"}}]}""")))
        val r = LlmDiscovery(http, tmp.newFolder(), env = emptyMap(), freeLlmApi = { true }, freeLlmApiKey = { "freellmapi-lan" },
            freeLlmApiUrl = { "192.168.178.5:3001" }).discover()
        assertTrue(http.requests.none { it.first == url })                      // Standardadresse nicht angesprochen
        assertEquals("Bearer freellmapi-lan", http.requests.single { it.first == lanModels }.third["Authorization"])
        val gw = r.models.filter { it.gateway }
        assertEquals(6, gw.size); assertTrue(gw.all { it.provider.baseUrl == "http://192.168.178.5:3001/v1" })
        assertTrue(r.notes.contains("FreeLLMAPI (192.168.178.5:3001): 6 Modell(e)"))
        ChatClient(http, { p -> r.keys[p.name] }).complete(gw.first(), listOf(JSONObject().put("role", "user").put("content", "x")), JSONArray())
        assertEquals("Bearer freellmapi-lan", http.requests.single { it.first.startsWith("http://192.168.178.5:3001/v1/chat") }.third["Authorization"])
    }

    @Test fun claudiaSavesTheUrlPersistently() {
        val cfg = Config(tmp.newFolder("cfg"))
        assertEquals(Provider.FREELLMAPI_DEFAULT_URL, cfg.freeLlmApiUrl)
        val home = tmp.newFolder("home")
        val c = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        assertEquals("URL ohne Host", c.setFreeLlmApiUrl("http:///v1"))
        assertEquals(Provider.FREELLMAPI_DEFAULT_URL, Config(cfg.dir).freeLlmApiUrl)
        assertNull(c.setFreeLlmApiUrl("http://192.168.178.20:3001"))
        assertEquals("http://192.168.178.20:3001/v1", Config(cfg.dir).freeLlmApiUrl)
        assertNull(c.setFreeLlmApiUrl(""))                                      // leer = zurück zum Standard
        assertEquals(Provider.FREELLMAPI_DEFAULT_URL, Config(cfg.dir).freeLlmApiUrl)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun switchInModelDiscoveryCard() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val cfg = Config(tmp.newFolder("cfg")); val home = tmp.newFolder("home")
        val c = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        runBlocking { c.discoverModels() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_PREFIX + "Modelle & Katalog").performClick(); waitForIdle()
        val sw = onNodeWithContentDescription(FREELLMAPI_SWITCH).performScrollTo()
        sw.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, false))
        sw.performClick(); waitForIdle()
        onNodeWithContentDescription(FREELLMAPI_SWITCH).assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, true))
        assertTrue(cfg.freeLlmApi)
        onNodeWithContentDescription(app.claudia.ui.FREELLMAPI_TOKEN).performClick(); waitForIdle()   // kompaktes Token-Feld
        // URL-Feld: Standard vorbelegt, Änderung übernehmen → gespeichert und vereinheitlicht
        onNodeWithContentDescription(app.claudia.ui.FREELLMAPI_URL).performScrollTo().performTextReplacement("192.168.178.7:3001")
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.FREELLMAPI_URL_SAVE).performClick(); waitForIdle()
        assertEquals("http://192.168.178.7:3001/v1", cfg.freeLlmApiUrl)
        onNodeWithContentDescription(app.claudia.ui.FREELLMAPI_URL_SAVE).assertDoesNotExist()
    }
}
