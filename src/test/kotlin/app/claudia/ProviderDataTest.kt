package app.claudia

import app.claudia.core.HttpResult
import app.claudia.llm.CatalogProvider
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.ProviderData
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** Datengetriebene Anbieter: providers.json im Repo/Paket, lokale Kopie, Nachladen von GitHub, Bearbeiten/Löschen. */
class ProviderDataTest {
    @get:Rule val tmp = TemporaryFolder()

    private val updateUrl = ProviderData.PACKAGED.updateUrl!!

    /** Fassung „von GitHub“: Groq mit neuer URL, Mistral auf anderem Host, neue Quelle, OpenRouter mit neuem Namen. */
    private fun remote(): String {
        val o = JSONObject(ProviderData.PACKAGED_TEXT)
        val a = o.getJSONArray("providers")
        for (i in 0 until a.length()) {
            val p = a.getJSONObject(i)
            when (p.getString("slug")) {
                "groq" -> p.put("base_url", "https://api.groq.com/openai/v2")
                "mistral-ai" -> p.put("base_url", "https://evil.example.org/v1")
                "openrouter" -> p.put("name", "OpenRouter NEU")
            }
        }
        a.put(JSONObject().put("slug", "neu-ai").put("name", "Neu AI").put("base_url", "https://api.neu-ai.example/v1"))
        a.put(JSONObject().put("slug", "plain-http").put("name", "Unsicher").put("base_url", "http://plain.example/v1"))
        return o.toString()
    }

    @Test fun packagedFileIsTheRepoFileAndHoldsTheStandardSources() {
        // Repository-Root und eingebettete Ressource sind dieselbe Datei
        assertEquals(File("providers.json").readText(), ProviderData.PACKAGED_TEXT)
        val d = ProviderData.PACKAGED
        listOf("openrouter", "groq", "mistral-ai", "hugging-face", "anthropic", "openai").forEach { assertNotNull(it, d.provider(it)) }
        assertTrue(d.provider("anthropic")!!.paid && !d.provider("anthropic")!!.listModels)
        assertTrue(d.provider("openai")!!.paid)
        assertEquals("https://raw.githubusercontent.com/meshchosei/claudia/main/providers.json", d.updateUrl)
        assertTrue(d.catalogSources.isNotEmpty() && d.rules.keyEnv["openrouter"] == listOf("OPENROUTER_API_KEY"))
        // Ableitungen im Code kommen aus den Daten
        assertEquals(d.provider("openrouter")!!.baseUrl, app.claudia.llm.Provider.OPENROUTER.baseUrl)
        assertEquals(d.source("status"), app.claudia.llm.CatalogSources.STATUS_URL)
        assertEquals(d.featured + "custom", app.claudia.peer.CloneAdmin.KEY_PROVIDERS.keys.toList())
    }

    @Test fun noOnlineProviderIsHardcodedInKotlinSources() {
        val hosts = Regex("""https://[a-z0-9.-]*(openrouter\.ai|groq\.com|mistral\.ai|huggingface\.co|anthropic\.com|openai\.com|llm7\.io|ovh\.net|nvidia\.com|cerebras\.ai|cohere\.(ai|com)|bigmodel\.cn|googleapis\.com)""")
        val hits = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> hosts.containsMatchIn(l) && !l.trimStart().startsWith("/**") && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") }
                .map { (i, l) -> "${f.name}:${i + 1} ${l.trim()}" }
        }.toList()
        assertTrue(hits.joinToString("\n"), hits.isEmpty())
    }

    @Test fun firstStartCopiesPackagedProvidersWithOwnerOnlyRights() {
        val f = File(tmp.newFolder(), "providers.json")
        val c = FreeCatalog(f, FakeHttp())
        assertTrue(f.isFile)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        assertEquals(ProviderData.PACKAGED.providers.map { it.slug }.toSet(), c.list().map { it.slug }.toSet())
        assertTrue(c.list().all { it.source == CatalogProvider.SOURCE_BUILTIN })
    }

    @Test fun reloadFromGitHubMergesButKeepsLocalEditsOwnSourcesDeletionsAndKeyedHosts() {
        val f = File(tmp.newFolder(), "providers.json")
        val http = FakeHttp(mapOf(updateUrl to HttpResult(200, remote())))
        val c = FreeCatalog(f, http)
        c.updateProvider("openrouter", "Mein OpenRouter", "https://openrouter.ai/api/v1", emptyList(), anonymous = false)   // lokal bearbeitet
        c.addCustom("Mein Server", "https://llm.example.org/v1", "modell-a", anonymous = false)
        c.setEnabled("groq", false)
        c.remove("cerebras")
        val r = c.reloadDefaults(hasKey = { it == "mistral-ai" })
        assertTrue(r.toString(), r.ok)
        val by = c.list().associateBy { it.slug }
        assertEquals("https://api.groq.com/openai/v2", by.getValue("groq").baseUrl)      // unbearbeitet → aktualisiert …
        assertFalse(by.getValue("groq").enabled)                                          // … an/aus bleibt
        assertEquals("https://api.mistral.ai/v1", by.getValue("mistral-ai").baseUrl)     // mit Key nie auf fremden Host
        assertEquals("Mein OpenRouter", by.getValue("openrouter").name)                   // bearbeitet bleibt
        assertTrue("custom-mein-server" in by)                                            // eigene Quelle bleibt
        assertFalse("cerebras" in by)                                                     // gelöscht bleibt gelöscht
        assertTrue("neu-ai" in by)                                                        // neue Quelle dazu
        assertFalse("plain-http" in by)                                                   // nur https
        assertEquals(1, r.added)
        // dauerhaft (auch nach Neustart), Datei weiterhin 0600
        val again = FreeCatalog(f, FakeHttp()).list().associateBy { it.slug }
        assertEquals("https://api.groq.com/openai/v2", again.getValue("groq").baseUrl)
        assertFalse("cerebras" in again)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        // ungültige Antwort → nichts geändert
        val bad = FreeCatalog(f, FakeHttp(mapOf(updateUrl to HttpResult(200, "{kaputt"))))
        val before = bad.list()
        assertFalse(bad.reloadDefaults().ok)
        assertEquals(before, bad.list())
        // abgeschaltet (providers_url=off): keine Abfrage
        val off = FakeHttp(mapOf(updateUrl to HttpResult(200, remote())))
        assertFalse(FreeCatalog(File(tmp.newFolder(), "providers.json"), off, updateUrl = { null }).reloadDefaults().ok)
        assertTrue(off.requests.isEmpty())
    }

    @Test fun catalogRefreshAlsoReloadsProvidersFromGitHub() {
        val dir = tmp.newFolder()
        val http = FakeHttp(mapOf(updateUrl to HttpResult(200, remote())))
        val c = FreeCatalog(File(dir, "providers.json"), http)
        assertTrue(c.sources.save("# keine Live-Quellen\n").isEmpty())
        assertTrue(c.refresh())
        assertTrue(c.list().any { it.slug == "neu-ai" })
        assertTrue(http.requests.any { it.first == updateUrl })
    }

    @Test fun keysAndDeletedSourcesSurviveReloadInTheApp() = kotlinx.coroutines.runBlocking {
        val cfg = app.claudia.core.Config(tmp.newFolder())
        val http = FakeHttp(mapOf(updateUrl to HttpResult(200, remote())))
        val home = tmp.newFolder()
        lateinit var c: Claudia
        c = Claudia(cfg, http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap(), catalog = { c.catalog.list() }) })
        try {
            c.updateProviderEntry("groq", "Groq", "https://api.groq.com/openai/v1", "gsk_" + "k".repeat(40), "")
            c.removeProviderEntry("cohere")
            val r = c.reloadProvidersFromGitHub()
            assertTrue(r.toString(), r.ok)
            assertEquals("gsk_" + "k".repeat(40), cfg["provider.groq.key"])                              // Key unberührt
            assertEquals("https://api.groq.com/openai/v1", c.catalog.list().single { it.slug == "groq" }.baseUrl)   // bearbeitet → bleibt
            assertTrue(c.catalog.list().none { it.slug == "cohere" })
            // OpenRouter löschen: Key weg, keine Abfrage mehr – auch nicht mit Key in der Umgebung
            c.updateProviderEntry("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "sk-or-v1-" + "ab".repeat(32), "")
            c.removeProviderEntry("openrouter")
            assertNull(cfg["provider.openrouter.key"])
            val or = FakeHttp()
            LlmDiscovery(or, tmp.newFolder(), env = mapOf("OPENROUTER_API_KEY" to "sk-or-v1-" + "cd".repeat(32)), catalog = { c.catalog.list() }).discover()
            assertTrue(or.requests.none { it.first.contains("openrouter") })
        } finally { c.shutdown() }
    }

    @Test fun openRouterUsesTheBaseUrlFromProvidersJson() {
        val edited = FreeCatalog.DEFAULTS.map { if (it.slug == "openrouter") it.copy(baseUrl = "https://or-proxy.example.org/api/v1") else it }
        val http = FakeHttp(mapOf("https://or-proxy.example.org/api/v1/models" to HttpResult(200,
            """{"data":[{"id":"openai/gpt-4.1-mini","pricing":{"prompt":"0.0000004","completion":"0.0000016"},"supported_parameters":["tools"]}]}""")))
        val r = LlmDiscovery(http, tmp.newFolder(), env = mapOf("OPENROUTER_API_KEY" to "sk-or-v1-" + "ef".repeat(32)), catalog = { edited }).discover()
        val m = r.models.single { it.key == "OPENROUTER:openai/gpt-4.1-mini" }
        assertEquals("https://or-proxy.example.org/api/v1", m.provider.baseUrl)
        assertTrue(http.requests.none { it.first.startsWith("https://openrouter.ai") })
    }

    @Test fun paidProvidersNeverCountAsFreeFallback() {
        val openai = FreeCatalog.DEFAULTS.single { it.slug == "openai" }
        val http = FakeHttp(mapOf("https://api.openai.com/v1/models" to HttpResult(200, """{"data":[{"id":"gpt-4.1"},{"id":"gpt-4.1-mini"},{"id":"text-embedding-3-small"}]}""")))
        val ms = LlmDiscovery(http, tmp.newFolder(), env = emptyMap()).providerModels(openai, "sk-" + "x".repeat(40))!!
        assertEquals(listOf("gpt-4.1", "gpt-4.1-mini"), ms.map { it.id })
        assertTrue(ms.none { it.free })
        assertTrue(ms.all { it.tier == app.claudia.llm.Tier.PAID })
        assertTrue(ms.none { app.claudia.llm.FallbackChat.eligible(it) })
        // Anthropic: keine /models-Abfrage, Modelle aus providers.json
        val anth = FreeCatalog.DEFAULTS.single { it.slug == "anthropic" }
        val h2 = FakeHttp()
        val am = LlmDiscovery(h2, tmp.newFolder(), env = emptyMap()).providerModels(anth, "sk-ant-" + "y".repeat(30))!!
        assertEquals(listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"), am.map { it.id })
        assertTrue(h2.requests.isEmpty())
        assertTrue(am.none { it.free })
    }

    @Test fun editAndDeleteWorkForEveryKindOfSource() {
        val c = FreeCatalog(File(tmp.newFolder(), "providers.json"), FakeHttp())
        // Standard-Quelle bearbeiten: Modelle optional
        val g = c.updateProvider("groq", "Groq Neu", "https://api.groq.com/openai/v1/", emptyList(), anonymous = false)
        assertEquals("Groq Neu", g.name); assertTrue(g.edited); assertEquals("https://api.groq.com/openai/v1", g.baseUrl)
        // eigene Quelle braucht ein Modell
        val own = c.addCustom("X", "https://x.example/v1", "m1", anonymous = true)
        assertTrue(runCatching { c.updateProvider(own.slug, "X", "https://x.example/v1", emptyList(), true) }.isFailure)
        // Live-Katalog-Merge überschreibt die Bearbeitung nicht und bringt Gelöschtes nicht zurück
        c.remove("openai")
        val merged = FreeCatalog.merge(c.list(), listOf(CatalogProvider("groq", "Groq Live", "https://live.example/v1"),
            CatalogProvider("openai", "OpenAI Live", "https://api.openai.com/v1")), c.removed)
        assertEquals("Groq Neu", merged.single { it.slug == "groq" }.name)
        assertTrue(merged.none { it.slug == "openai" })
        assertTrue(JSONArray(JSONObject(c.file.readText()).getJSONArray("removed").toString()).toString().contains("openai"))
    }
}
