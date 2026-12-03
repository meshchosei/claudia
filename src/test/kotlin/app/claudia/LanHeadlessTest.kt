package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.LanGuard
import app.claudia.peer.CloneAdmin
import app.claudia.peer.LanScan
import app.claudia.peer.RemoteInstance
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.STARTER_DIALOG
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress

/** Anbieter-Status & Modell-Neuladen auf Klonen, LAN ohne Token (--no-auth), LAN-Suche, nackter Start trotz HF_TOKEN, Headless-Paket. */
class LanHeadlessTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val routes = mutableMapOf(
        "http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"qwen2.5-coder:7b"}]}"""),
        "http://127.0.0.1:8080/v1/models" to HttpResult(200, """{"data":[{"id":"gemma-3-12b.gguf"}]}"""),
        "https://api.groq.com/openai/v1/models" to HttpResult(200, """{"data":[{"id":"zeta-70b"},{"id":"alpha-8b"}]}"""),
        "https://router.huggingface.co/v1/models" to HttpResult(200, """{"data":[{"id":"Qwen/Qwen2.5-Coder-32B-Instruct","providers":[{"status":"live","supports_tools":true}]}]}"""),
        "https://api.llm7.io/v1/models" to HttpResult(200, """{"data":[{"id":"llm7-chat"}]}"""))

    private fun clone(cfg: Config = Config(tmp.newFolder()), home: File = tmp.newFolder(), env: Map<String, String> = emptyMap()): Claudia {
        val http = FakeHttp(routes)
        return Claudia(cfg, http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock("ef".repeat(32)), gui = false,
            discovery = { LlmDiscovery(http, home, env = env, catalog = { FreeCatalog.DEFAULTS }, onlineFree = { cfg.onlineSources }) })
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun Claudia.tool(name: String, args: JSONObject = JSONObject()) = servedTools().single { it.name == name }.handler(args)

    // ------------------------------------------------------------------ clone_get_provider_status / clone_refresh_models

    @Test fun providerStatusShowsEveryProviderWithoutRevealingKeys() {
        val c = clone()
        val s0 = c.tool(CloneAdmin.PROVIDER_STATUS)
        val rows = (0 until s0.getJSONArray("providers").length()).map { s0.getJSONArray("providers").getJSONObject(it) }
        assertEquals(listOf("hugging-face", "openrouter", "groq", "mistral-ai", "anthropic", "openai"), rows.map { it.getString("id") })
        assertTrue(rows.none { it.getBoolean("set") })
        assertEquals(listOf("Hugging Face", "OpenRouter", "Groq", "Mistral AI", "Anthropic", "OpenAI"), rows.map { it.getString("name") })
        // Key setzen → gesetzt, Herkunft, Modellzahl; Key nie in der Antwort
        c.tool(CloneAdmin.SET_PROVIDER_KEY, JSONObject().put("providerId", "groq").put("key", "gsk_live_1234567890"))
        val s1 = c.tool(CloneAdmin.PROVIDER_STATUS)
        val groq = (0 until s1.getJSONArray("providers").length()).map { s1.getJSONArray("providers").getJSONObject(it) }.single { it.getString("id") == "groq" }
        assertTrue(groq.getBoolean("set")); assertEquals("Konfiguration", groq.getString("source")); assertEquals(2, groq.getInt("models"))
        assertFalse(s1.toString().contains("gsk_live"))
        // eigener Endpunkt erscheint als eigene Zeile
        c.tool(CloneAdmin.SET_PROVIDER_KEY, JSONObject().put("providerId", "custom").put("key", "sk-custom-123456").put("url", "https://llm.example.org/v1").put("model", "m1").put("name", "Werkstatt"))
        val s2 = c.tool(CloneAdmin.PROVIDER_STATUS)
        assertTrue((0 until s2.getJSONArray("providers").length()).map { s2.getJSONArray("providers").getJSONObject(it) }.any { it.optBoolean("custom") && it.getBoolean("set") })
        assertTrue(c.servedTools().single { it.name == CloneAdmin.PROVIDER_STATUS }.readOnly)
    }

    @Test fun refreshModelsReloadsEverythingSortedAz() {
        val cfg = Config(tmp.newFolder()); cfg["provider.groq.key"] = "gsk_cfg_1234567890"
        val c = clone(cfg)
        routes["https://api.groq.com/openai/v1/models"] = HttpResult(200, """{"data":[{"id":"zeta-70b"},{"id":"alpha-8b"},{"id":"Mid-32b"}]}""")
        val r = c.tool(CloneAdmin.REFRESH_MODELS)
        val ids = (0 until r.getJSONArray("models").length()).map { r.getJSONArray("models").getJSONObject(it).getString("id") }
        assertEquals(ids.sortedWith(String.CASE_INSENSITIVE_ORDER), ids)
        assertTrue(ids.containsAll(listOf("Mid-32b", "alpha-8b", "zeta-70b", "qwen2.5-coder:7b", "gemma-3-12b.gguf")))
        assertEquals(ids.size, r.getInt("count"))
        assertTrue(r.getJSONObject("providers").has("llama.cpp (lokal)"))
        assertTrue(r.has("active"))
        // clone_get_models liefert danach dieselben Modelle
        assertEquals(ids.size, c.tool(CloneAdmin.GET_MODELS).getJSONArray("models").length())
    }

    // ------------------------------------------------------------------ --no-auth: nur private Netze

    @Test fun lanGuardAllowsPrivateAndBlocksPublic() {
        listOf("127.0.0.1", "127.8.0.1", "192.168.178.20", "10.0.0.7", "172.16.0.1", "172.31.255.254", "::1", "fd00::5", "::ffff:192.168.1.2")
            .forEach { assertTrue(it, LanGuard.isPrivate(InetAddress.getByName(it))) }
        listOf("8.8.8.8", "93.184.216.34", "172.32.0.1", "172.15.0.1", "100.64.0.1", "2001:4860:4860::8888", "::ffff:8.8.8.8")
            .forEach { assertFalse(it, LanGuard.isPrivate(InetAddress.getByName(it))) }
        assertFalse(LanGuard.isPrivate(null as InetAddress?))
    }

    private fun initialize(url: String, token: String?): Int {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject()).toString()
        val h = mutableMapOf("Accept" to "application/json, text/event-stream"); token?.let { h["Authorization"] = "Bearer $it" }
        return JdkHttp().post(url, body, h, 3000)?.status ?: -1
    }

    @Test fun noAuthAcceptsLocalWithoutTokenOnlyWhenEnabled() {
        fun headless(noAuth: Boolean, cfg: Config = Config(tmp.newFolder())) = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            lock = SecureLock.NONE, gui = false, noAuth = noAuth).also { apps += it; assertTrue(it.startServer()) }
        val open = headless(noAuth = true)
        assertTrue(open.lanNoAuth)
        assertEquals("127.0.0.1 ohne Token", 200, initialize(open.server.url, null))
        val closed = headless(noAuth = false)
        assertEquals(401, initialize(closed.server.url, null))
        assertEquals(200, initialize(closed.server.url, closed.config.mcpToken))
        // auch über config.properties
        val cfg = Config(tmp.newFolder()); cfg["lan_no_auth"] = "true"
        assertEquals(200, initialize(headless(false, cfg).server.url, null))
        // abgesicherter Klon: nie ohne Schlüssel
        val locked = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            lock = SecureLock("ab".repeat(32)), gui = false, noAuth = true).also { apps += it; it.startServer() }
        assertFalse(locked.lanNoAuth); assertEquals(401, initialize(locked.server.url, null))
        // Kommandozeile
        assertTrue(Headless.parse(arrayOf("--headless", "--no-auth"))!!.noAuth)
        assertTrue(Banner.help().contains("--no-auth"))
    }

    // ------------------------------------------------------------------ Mutter: LAN-Klon ohne Token, LAN-Suche

    @Test fun lanCloneWithoutTokenOnlyForPrivateAddressesAndScanFindsClones() {
        assertEquals("", RemoteInstance.of("192.168.178.20", 47920, "").token)
        assertEquals("", RemoteInstance.of("127.0.0.1", 47921, " ").token)
        listOf("8.8.8.8", "example.org").forEach { h ->
            try { RemoteInstance.of(h, 47920, ""); fail("ohne Token erlaubt: $h") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("private")) }
        }
        try { RemoteInstance.of("192.168.1.2", 47920, "kurz"); fail() } catch (_: IllegalArgumentException) {}
        // Suche: nur Ports mit CLAUDiA, sortiert, eigene Adresse übersprungen
        val found = LanScan.scan("192.168.50.", FakeHttp(), ports = 47920..47922, hosts = 1..5, skip = setOf("192.168.50.2:47920"),
            reachable = { h, p -> h.endsWith(".2") || (h.endsWith(".4") && p == 47921) || h.endsWith(".5") },
            probeFn = { h, p -> when { h.endsWith(".5") -> null; h.endsWith(".4") -> LanScan.Found(h, p, false, null); else -> LanScan.Found(h, p, true, "claudia") } })
        assertEquals(listOf("192.168.50.2:47921" to true, "192.168.50.2:47922" to true, "192.168.50.4:47921" to false), found.map { "${it.host}:${it.port}" to it.open })
        assertEquals(47920..47935, LanScan.PORTS)
        // echte Probe gegen einen laufenden Server ohne Token
        val open = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), gui = false, noAuth = true)
            .also { apps += it; it.startServer() }
        val f = LanScan.probe(JdkHttp(), "127.0.0.1", open.server.actualPort)!!
        assertTrue(f.open); assertEquals("claudia", f.name)
        val closed = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), gui = false)
            .also { apps += it; it.startServer() }
        assertFalse(LanScan.probe(JdkHttp(), "127.0.0.1", closed.server.actualPort)!!.open)
        // Mutter verbindet einen LAN-Klon ohne Token
        val mother = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder()).also { apps += it }
        val r = RemoteInstance.of("127.0.0.1", open.server.actualPort, "", "LAN-Test")
        assertTrue(runBlocking { mother.testRemote(r) }.isSuccess)
    }

    // ------------------------------------------------------------------ nackter Erststart trotz HF_TOKEN in ~/.bashrc

    @Test fun nakedStartIgnoresShellKeysAndStillOffersStarter() {
        val home = tmp.newFolder("home"); File(home, ".bashrc").writeText("export HF_TOKEN=hf_aus_der_bashrc_123456\n")
        val cfg = Config(tmp.newFolder()); acceptFirstStart(cfg)
        val http = FakeHttp(routes)
        val c = Claudia(cfg, http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = mapOf("OPENROUTER_API_KEY" to "sk-or-v1-x"), catalog = { FreeCatalog.DEFAULTS }, onlineFree = { cfg.onlineSources }) })
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
        assertTrue("kein Online-Abruf: ${http.requests.map { it.first }}", http.requests.none { it.first.startsWith("https://") })
        assertTrue(c.models.value.all { it.local })
        assertTrue(c.keySources.value.isEmpty())
        c.checkStarter(); assertTrue("Starter-Dialog beim frischen Erststart", c.starterOffer.value)
        // auch wenn Keys gefunden würden: frischer Start fragt trotzdem
        assertTrue(StarterPack.needed(cfg, mapOf("hugging-face" to "Shell HF_TOKEN")))
        // nach dem Einschalten wird der Shell-Key genutzt
        c.applyStarter()
        val t0 = System.currentTimeMillis(); while (c.models.value.none { it.provider.name == "hugging-face" } && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertTrue(c.models.value.any { it.provider.name == "hugging-face" })
        assertTrue(c.models.value.any { it.id == "llm7-chat" })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun starterDialogReachableFromSettings() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val cfg = Config(tmp.newFolder()); cfg[StarterPack.OFFERED_KEY] = "true"
        val c = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(Claudia.SettingsPage.MODELS); waitForIdle()
        onNodeWithContentDescription(STARTER_DIALOG).assertDoesNotExist()
        onNodeWithContentDescription("⚙ Einrichten – Starter-Setup …").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(STARTER_DIALOG).assertExists()
    }

    // ------------------------------------------------------------------ Headless-Paket

    @Test fun headlessPackagingIsDefined() {
        val g = File("build.gradle.kts").readText()
        listOf("headlessDeb", "headlessDist", "claudia-headless_\${appVersion}_amd64.tar.gz", "Depends: libc6 (>= 2.31)", "lib/systemd/system", "etc/default")
            .forEach { assertTrue(it, g.contains(it)) }
        val unit = File("packaging/headless/claudia-headless.service").readText()
        listOf("ExecStart=/opt/claudia-headless/bin/claudia-headless --headless \$CLAUDIA_ARGS", "EnvironmentFile=-/etc/default/claudia-headless", "User=claudia-headless", "Restart=on-failure")
            .forEach { assertTrue(it, unit.contains(it)) }
        assertFalse("nicht ungefragt gestartet", g.contains("systemctl enable --now claudia-headless\n") && g.contains("postinst") && g.contains("systemctl start"))
        assertTrue(File("packaging/headless/claudia-headless.default").readText().contains("--no-auth"))
        val rel = File("build-release.sh").readText()
        listOf("headlessDeb", "headlessDist", "claudia-headless_\${VERSION}_amd64.deb", "SHA256SUMS").forEach { assertTrue(it, rel.contains(it)) }
        assertEquals(0, ProcessBuilder("sh", "-n", "packaging/headless/install-service.sh").start().waitFor())
        assertNull(null)
    }
}
