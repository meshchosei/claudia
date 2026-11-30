package app.claudia

import app.claudia.core.HttpResult
import app.claudia.llm.CatalogProvider
import app.claudia.llm.ChatClient
import app.claudia.llm.FallbackChat
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.Tier
import app.claudia.ui.ModelGroups
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** Free-LLM-Katalog (awesome-freellm-apis), anonyme Endpunkte, Fähigkeits-Sortierung und anbieterübergreifender 429-Fallback. */
class FreeLlmTest {
    @get:Rule val tmp = TemporaryFolder()

    // ------------------------------------------------------------------ Testdaten im Format des echten Katalogs (Stand 2026-11-29, gekürzt)

    private val statusJson = """{"catalog_updated_at":"2026-11-29","summary":{"total_providers":7},"providers":[
        {"provider":"NVIDIA NIM","slug":"nvidia-nim","status":"Operational","max_context":1048576,"verified_protocols":["OpenAI Chat Completions"],"base_url":"https://integrate.api.nvidia.com/v1","api_key_url":"https://build.nvidia.com/settings/api-keys"},
        {"provider":"Cloudflare Workers AI","slug":"cloudflare-workers-ai","status":"Operational","verified_protocols":["Cloudflare Workers AI native run","OpenAI Chat Completions"],"base_url":"https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/run"},
        {"provider":"Google Gemini","slug":"google-gemini","status":"Operational","verified_protocols":["Google Gemini native generateContent","OpenAI Chat Completions"],"base_url":"https://generativelanguage.googleapis.com/v1beta"},
        {"provider":"Groq","slug":"groq","status":"Operational","max_context":131072,"verified_protocols":["OpenAI Chat Completions"],"base_url":"https://api.groq.com/openai/v1"},
        {"provider":"OVHcloud AI Endpoints","slug":"ovhcloud-ai-endpoints","status":"Operational","max_context":262000,"verified_protocols":["OpenAI SDK-compatible (Chat Completions)"],"base_url":"https://oai.endpoints.kepler.ai.cloud.ovh.net/v1"},
        {"provider":"Aion Labs","slug":"aion-labs","status":"Operational","verified_protocols":["Aion REST API (not OpenAI-compatible)"],"base_url":"https://api.aionlabs.ai/v1"},
        {"provider":"Grok (xAI)","slug":"grok-(xai)","status":"Operational","verified_protocols":["OpenAI SDK-compatible (Chat Completions)"],"base_url":"https://api.x.ai/v1"},
        {"provider":"Perch AI","slug":"perch-ai","status":"Operational","verified_protocols":["No public API — web, desktop and CLI chat workbench only"],"base_url":""}]}"""

    private val readme = """
        ## Quick Reference — Base URLs & API Keys

        | Provider | Base URL | Get API Key | Credit Card? |
        |---|---|---|---|
        | Groq | `https://api.groq.com/openai/v1` | <a href="https://console.groq.com/keys" target="_blank">Get Key →</a> | No |
        | OVHcloud AI Endpoints | `https://oai.endpoints.kepler.ai.cloud.ovh.net/v1` | <a href="https://www.ovhcloud.com/">Get Key →</a> | No |
        | Perch AI | - | - | No |

        ## Best Free Models by Provider

        <!-- BEGIN_BEST_MODELS -->
        | Provider | Best Free Model | Model ID | Max Context | Rate Limit |
        |---|---|---|---|---|
        | Groq | <a href="https://freellm.net/models/groq/x/">GPT-OSS 120B</a> | `openai/gpt-oss-120b` | 131K | 30 RPM, 1,000 RPD |
        |  | Llama 3.3 70B | `llama-3.3-70b-versatile` | 131K | 30 RPM |
        | OVHcloud AI Endpoints | <a href="https://freellm.net/models/ovh/q/">Qwen3.8-27B</a> | `qwen3.8-27b` | 262K | 2 RPM (anonymous) |
        |  | Qwen3.6-27B | `qwen3.6-27b` | 262K | 2 RPM (anonymous) |
        | NVIDIA NIM | z-ai/glm-5.3-flash | `z-ai/glm-5.3-flash` | 1M | Up to 40 RPM |
        <!-- END_BEST_MODELS -->
    """.trimIndent()

    private val ovhModels = """{"object":"list","data":[
        {"id":"whisper-large-v3","object":"model","context_length":0},
        {"id":"Qwen3.6-27B","object":"model","context_length":262144},
        {"id":"Qwen3.8-27B","object":"model","context_length":262144},
        {"id":"bge-m3","object":"model","context_length":8192},
        {"id":"Qwen3Guard-Gen-8B","object":"model","context_length":32768},
        {"id":"Meta-Llama-3_3-70B-Instruct","object":"model","context_length":131072}]}"""

    /** LLM7 meldet Fähigkeiten und Stufe; `tier: pro` braucht einen Token. */
    private val llm7Models = """{"data":[
        {"id":"gpt-oss:20b","model_type":"chat","tier":"turbo","context_window":{"tokens":128000},"capabilities":{"tools":true,"vision":false,"reasoning":false}},
        {"id":"codestral-latest","model_type":"chat","tier":"turbo","context_window":{"tokens":32000},"capabilities":{"tools":true,"vision":false,"reasoning":false}},
        {"id":"claude-opus-5","model_type":"chat","tier":"pro","capabilities":{"tools":true}},
        {"id":"mistral-Nemo-Instruct-2407","model_type":"chat","tier":"turbo","capabilities":{"tools":false}},
        {"id":"flux-2-pro","model_type":"image","tier":"pro","modalities":{"input":["text"],"output":["image"]}}]}"""

    private val groqModels = """{"object":"list","data":[{"id":"openai/gpt-oss-120b","context_window":131072},{"id":"llama-3.3-70b-versatile","context_window":131072},{"id":"whisper-large-v3"}]}"""

    private val OVH = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1"
    private val LLM7 = "https://api.llm7.io/v1"
    private val GROQ = "https://api.groq.com/openai/v1"
    private val ok = HttpResult(200, """{"choices":[{"message":{"content":"Hallo aus der Cloud"}}]}""")
    private val limited = HttpResult(429, """{"error":{"message":"Too many requests. Please retry in 1 seconds.","type":"rate_limit_error"}}""")

    // ------------------------------------------------------------------ Parsen

    @Test fun parsesStatusJson() {
        val ps = FreeCatalog.parseStatus(statusJson).associateBy { it.slug }
        assertEquals(8, ps.size)
        assertTrue(ps.getValue("groq").usable)
        assertEquals(131072, ps.getValue("groq").maxContext)
        assertTrue("GROQ_API_KEY" in ps.getValue("groq").keyEnv)
        assertTrue(ps.getValue("nvidia-nim").keyEnv.containsAll(listOf("NVIDIA_API_KEY", "NVIDIA_NIM_API_KEY")))
        assertEquals("https://build.nvidia.com/settings/api-keys", ps.getValue("nvidia-nim").apiKeyUrl)
        // Gemini: OpenAI-kompatible URL statt nativer API
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai", ps.getValue("google-gemini").baseUrl)
        // nicht nutzbar: Platzhalter in der URL, nicht OpenAI-kompatibel, keine öffentliche API
        assertFalse(ps.getValue("cloudflare-workers-ai").usable)
        assertFalse(ps.getValue("aion-labs").usable); assertFalse(ps.getValue("aion-labs").openAi)
        assertFalse(ps.getValue("perch-ai").usable)
        // Slugs vereinheitlicht, bekannte anonyme Endpunkte markiert
        assertTrue(ps.containsKey("grok-xai")); assertTrue("XAI_API_KEY" in ps.getValue("grok-xai").keyEnv)
        assertTrue(ps.getValue("ovhcloud-ai-endpoints").anonymous)
        assertFalse(ps.getValue("groq").anonymous)
    }

    @Test fun parsesReadmeModelsAndFallbackProviders() {
        val m = FreeCatalog.parseReadmeModels(readme)
        assertEquals(listOf("Groq", "OVHcloud AI Endpoints", "NVIDIA NIM"), m.keys.toList())
        assertEquals(listOf("openai/gpt-oss-120b", "llama-3.3-70b-versatile"), m.getValue("Groq").map { it.id })   // leere Anbieterzelle = Zeile davor
        val q = m.getValue("OVHcloud AI Endpoints").first()
        assertEquals("qwen3.8-27b", q.id); assertEquals(262_000, q.context); assertTrue(q.anonymous); assertEquals("2 RPM (anonymous)", q.rateLimit)
        assertFalse(m.getValue("Groq").first().anonymous)
        assertEquals(1_000_000, m.getValue("NVIDIA NIM").single().context)
        val ps = FreeCatalog.parseReadmeProviders(readme)
        assertEquals(listOf("groq", "ovhcloud-ai-endpoints", "perch-ai"), ps.map { it.slug })
        assertEquals(GROQ, ps[0].baseUrl); assertTrue(ps[0].usable); assertFalse(ps[2].usable)
        assertEquals(131_000, FreeCatalog.parseContext("131K")); assertNull(FreeCatalog.parseContext("-"))
    }

    // ------------------------------------------------------------------ Katalog laden, Cache, Bearbeiten

    @Test fun catalogRefreshCachesAndKeepsUserEdits() {
        val f = File(tmp.newFolder(), "providers.json")
        val http = FakeHttp(mapOf(FreeCatalog.STATUS_URL to HttpResult(200, statusJson), FreeCatalog.README_URL to HttpResult(200, readme)))
        val c = FreeCatalog(f, http)
        // ohne Cache und ohne Netz: eingebaute Anbieter (u. a. anonyme)
        assertTrue(c.list().any { it.slug == "llm7-io" && it.anonymous })
        assertTrue(c.refresh())
        assertEquals("2026-11-29", c.updatedAt)
        assertEquals("status.json + README.md", c.source)
        val ovh = c.list().first { it.slug == "ovhcloud-ai-endpoints" }
        assertTrue(ovh.anonymous); assertEquals(listOf("qwen3.8-27b", "qwen3.6-27b"), ovh.models.map { it.id })
        assertTrue("eingebaute Anbieter bleiben (z. B. Cerebras)", c.list().any { it.slug == "cerebras" })
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        assertTrue(f.readText().contains("\"_hinweis\""))
        assertFalse("keine Keys in providers.json", f.readText().contains("sk-"))

        // Nutzer: Groq aus, eigener Endpunkt, NVIDIA von Hand bearbeitet (edited)
        c.setEnabled("groq", false)
        c.addCustom("Mein Server", "https://llm.example.org/v1/chat/completions", "my-model", anonymous = true)
        val o = JSONObject(f.readText())
        val arr = o.getJSONArray("providers")
        for (i in 0 until arr.length()) arr.getJSONObject(i).takeIf { it.getString("slug") == "nvidia-nim" }?.put("base_url", "https://nim.intern/v1")?.put("edited", true)
        f.writeText(o.toString(2))

        val c2 = FreeCatalog(f, http)                       // neuer Start: aus dem Cache
        assertFalse(c2.list().first { it.slug == "groq" }.enabled)
        c2.refresh()
        val after = c2.list().associateBy { it.slug }
        assertFalse("deaktiviert bleibt deaktiviert", after.getValue("groq").enabled)
        assertEquals("bearbeitet bleibt", "https://nim.intern/v1", after.getValue("nvidia-nim").baseUrl)
        val custom = after.getValue("custom-mein-server")
        assertEquals("https://llm.example.org/v1", custom.baseUrl); assertEquals(CatalogProvider.SOURCE_USER, custom.source); assertTrue(custom.usable)

        // Netz weg: nichts ändert sich
        assertFalse(FreeCatalog(f, FakeHttp()).refresh())
        assertEquals(after.keys, FreeCatalog(f, FakeHttp()).list().map { it.slug }.toSet())
        // status.json fehlt → README-Fallback
        val r = FreeCatalog(File(tmp.newFolder(), "p.json"), FakeHttp(mapOf(FreeCatalog.README_URL to HttpResult(200, readme))))
        assertTrue(r.refresh()); assertEquals("README.md", r.source)
        assertTrue(r.list().first { it.slug == "groq" }.models.isNotEmpty())
        // unsichere Endpunkte werden abgelehnt
        assertTrue(runCatching { c2.addCustom("x", "http://fremd.example/v1", "m", true) }.isFailure)
    }

    // ------------------------------------------------------------------ Anonym, ohne Key, ohne Ollama

    private fun anonHttp(extra: Map<String, HttpResult> = emptyMap()) = FakeHttp(mapOf(
        "$OVH/models" to HttpResult(200, ovhModels), "$LLM7/models" to HttpResult(200, llm7Models)) + extra)

    @Test fun anonymousEndpointsWorkWithoutAnyKey() {
        val http = anonHttp()
        val r = LlmDiscovery(http, tmp.newFolder(), env = emptyMap()).discover()
        val anon = r.models.filter { it.tier == Tier.ANONYMOUS }
        // Nicht-Chat-Modelle und LLM7-Pro-Modelle ausgefiltert
        assertEquals(setOf("Qwen3.8-27B", "Qwen3.6-27B", "Meta-Llama-3_3-70B-Instruct", "gpt-oss:20b", "codestral-latest", "mistral-Nemo-Instruct-2407"), anon.map { it.id }.toSet())
        assertTrue(anon.all { it.anonymous && it.free })
        assertTrue(r.models.none { it.id.contains("whisper") || it.id.contains("bge") || it.id.contains("Guard") || it.id == "claude-opus-5" })
        // Fähigkeiten aus der Liste bzw. erraten
        val nemo = anon.first { it.id == "mistral-Nemo-Instruct-2407" }; assertFalse(nemo.tools)
        assertEquals(128000, anon.first { it.id == "gpt-oss:20b" }.contextLength)
        assertEquals(262144, anon.first { it.id == "Qwen3.8-27B" }.contextLength)
        assertTrue(anon.first { it.id == "Qwen3.8-27B" }.preferred)              // Katalog-Empfehlung (Groß-/Kleinschreibung egal)
        // Vorauswahl ohne lokale Modelle und ohne Key: anonyme Katalog-Empfehlung mit Tools
        assertEquals("Qwen3.8-27B", LlmDiscovery.pickDefault(r.models, null)!!.id)
        // kein Authorization-Header an anonyme Endpunkte
        assertTrue(http.requests.filter { it.first.startsWith(OVH) || it.first.startsWith(LLM7) }.none { it.third.containsKey("Authorization") })
        assertTrue(r.notes.any { it == "OVHcloud AI Endpoints (anonym): 3 Modell(e)" })
        val keyed = FreeCatalog.DEFAULTS.count { !it.anonymous }
        assertTrue(r.notes.toString(), r.notes.any { it.startsWith("Ohne Key: $keyed weitere kostenlose Anbieter") })
    }

    @Test fun claudiaStartsAndAnswersOutOfTheBoxWithoutKeyOrOllama() = runBlocking {
        val http = anonHttp(mapOf("$OVH/chat/completions" to ok))
        val c = Claudia(app.claudia.core.Config(tmp.newFolder("cfg")), http, mcpPort = 0,
            discovery = { LlmDiscovery(http, tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder())
        try {
            c.discoverModels()
            assertEquals("Qwen3.8-27B", c.model.value!!.id)
            assertTrue(c.model.value!!.anonymous)
            assertEquals("Hallo aus der Cloud", c.agent.run("Hallo?", c.model.value!!))
            val chat = http.requests.last { it.first == "$OVH/chat/completions" }
            assertFalse(chat.third.containsKey("Authorization"))
            assertEquals("Qwen3.8-27B", JSONObject(chat.second!!).getString("model"))
            assertTrue(c.history.events.value.none { it.text.startsWith("Kein LLM gefunden") })
        } finally { c.shutdown() }
    }

    // ------------------------------------------------------------------ Anbieter mit Key

    @Test fun keyedProvidersFromEnvConfigOrShellRc() {
        val home = tmp.newFolder().also { File(it, ".bashrc").writeText("# alt\nexport MISTRAL_API_KEY='mi-123'\n") }
        val http = anonHttp(mapOf("$GROQ/models" to HttpResult(200, groqModels), "https://api.mistral.ai/v1/models" to HttpResult(200, """{"data":[{"id":"codestral-latest"}]}""")))
        val d = LlmDiscovery(http, home, env = mapOf("GROQ_API_KEY" to "gsk_env"))
        val r = d.discover { slug -> if (slug == "cerebras") "csk-cfg" else null }
        assertEquals("gsk_env", r.keys["groq"]); assertEquals("mi-123", r.keys["mistral-ai"]); assertEquals("csk-cfg", r.keys["cerebras"])
        assertEquals("Umgebung GROQ_API_KEY", r.keySources["groq"])
        assertEquals("Shell MISTRAL_API_KEY", r.keySources["mistral-ai"])
        assertEquals("Konfiguration", r.keySources["cerebras"])
        // jeder Key nur an seinen eigenen Anbieter
        assertEquals("Bearer gsk_env", http.requests.first { it.first == "$GROQ/models" }.third["Authorization"])
        assertTrue(http.requests.filterNot { it.first.startsWith(GROQ) }.none { it.third["Authorization"]?.contains("gsk_env") == true })
        val groq = r.models.filter { it.provider.name == "groq" }
        assertEquals(listOf("openai/gpt-oss-120b", "llama-3.3-70b-versatile"), groq.map { it.id })   // ohne whisper
        assertTrue(groq.all { it.tier == Tier.KEY_TOOLS && !it.anonymous })
        // Vorauswahl: kostenlos mit Key + Coder vor anonym
        assertEquals("codestral-latest", LlmDiscovery.pickDefault(r.models, null)!!.id)
        assertEquals("mistral-ai", LlmDiscovery.pickDefault(r.models, null)!!.provider.name)
        assertEquals("mi-123", LlmDiscovery.keyFromShellRc("export MISTRAL_API_KEY=mi-123", "MISTRAL_API_KEY"))
    }

    // ------------------------------------------------------------------ Sortierung & Kennzeichnung

    private fun p(n: String) = Provider(n, n, "https://$n.example/v1")

    @Test fun sortsByCapabilityAndAvailability() {
        val local = LlmModel(Provider.OLLAMA, "llama3.2:3b")
        val localCoder = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
        val keyChat = LlmModel(p("groq"), "llama-3.3-70b", contextLength = 131072)
        val keyCoder = LlmModel(p("mistral-ai"), "codestral-latest", contextLength = 262144)
        val keyNoTools = LlmModel(p("cohere"), "command-r7b", tools = false)
        val anon = LlmModel(p("ovh"), "Qwen3.8-27B", anonymous = true, contextLength = 262144, preferred = true, reasoning = true)
        val anonNoTools = LlmModel(p("llm7"), "mistral-nemo", anonymous = true, tools = false)
        val paid = LlmModel(Provider.OPENROUTER, "openai/gpt-4o-mini", free = false)
        val all = listOf(paid, anonNoTools, keyNoTools, anon, keyChat, local, keyCoder, localCoder)
        val sorted = LlmModel.sortByCapability(all)
        assertEquals(listOf(local, localCoder, keyCoder, keyChat, anon, anonNoTools, keyNoTools, paid), sorted)
        assertEquals(listOf(Tier.LOCAL, Tier.KEY_TOOLS, Tier.ANONYMOUS, Tier.FREE_OTHER, Tier.PAID).map { it.title }, ModelGroups(all).map { it.first })
        assertEquals(listOf("LOKAL", "CLI-PROGRAMME", "LOKALES GATEWAY · FREELLMAPI", "KOSTENLOS MIT KEY · TOOLS & CODING", "ANONYM · OHNE ANMELDUNG", "WEITERE KOSTENLOSE"), Tier.values().take(6).map { it.title })
        assertEquals(listOf("Tools", "Coding", "256K"), keyCoder.badges)
        assertEquals(listOf("Tools", "Reasoning", "256K"), anon.badges)
        assertEquals(listOf("Tools", "Vision", "1M"), LlmModel(p("g"), "gemini-3.8-flash", contextLength = 1_048_576, vision = true).badges)
        assertEquals("128K", LlmModel.contextLabel(131072)); assertEquals("1M", LlmModel.contextLabel(1_000_000)); assertEquals("262K", LlmModel.contextLabel(262_000)); assertEquals("32K", LlmModel.contextLabel(32_000))
        assertTrue(local.badges.isEmpty())
    }

    // ------------------------------------------------------------------ 429 anbieterübergreifend

    private val llama = LlmModel(Provider.OPENROUTER, "meta-llama/llama-3.3-70b-instruct:free", free = true)
    private val gemma = LlmModel(Provider.OPENROUTER, "google/gemma-3-27b-it:free", free = true)
    private val groqOss = LlmModel(Provider("groq", "Groq", GROQ), "openai/gpt-oss-120b")
    private val ovhQwen = LlmModel(Provider("ovhcloud-ai-endpoints", "OVHcloud AI Endpoints", OVH), "Qwen3.8-27B", anonymous = true, preferred = true)
    private val ovhNoTools = LlmModel(Provider("ovhcloud-ai-endpoints", "OVHcloud AI Endpoints", OVH), "Olala-v1.0-mini", anonymous = true, tools = false)
    private val msgs = listOf(JSONObject().put("role", "user").put("content", "hi"))
    private val tools = JSONArray().put(JSONObject().put("type", "function"))

    @Test fun alternativesSpreadAcrossProvidersToolCapableFirst() {
        val all = listOf(llama, gemma, groqOss, ovhQwen, ovhNoTools, LlmModel(Provider.OLLAMA, "lokal"), LlmModel(Provider.OPENROUTER, "x/paid", free = false))
        // OpenRouter limitiert → erst andere Anbieter (Groq mit Key, dann OVH anonym), OpenRouter zuletzt; ohne Tools ganz hinten
        assertEquals(listOf(groqOss, ovhQwen, gemma, ovhNoTools), FallbackChat.alternatives(all, setOf(llama.key), failed = llama))
        // anonymes Modell limitiert → weicht ebenfalls aus
        assertEquals(listOf(groqOss, llama), FallbackChat.alternatives(listOf(ovhQwen, groqOss, llama), setOf(ovhQwen.key), failed = ovhQwen))
        assertTrue(FallbackChat.eligible(ovhQwen)); assertTrue(FallbackChat.eligible(groqOss)); assertFalse(FallbackChat.eligible(LlmModel(Provider.OLLAMA, "x")))
    }

    @Test fun real429FromOpenRouterGoesToGroqThenAnonymousOvh() = runBlocking {
        val http = FakeHttp(mapOf("https://openrouter.ai/api/v1/chat/completions" to limited, "$GROQ/chat/completions" to limited, "$OVH/chat/completions" to ok))
        val keys = mapOf("OPENROUTER" to "sk-or-v1-or", "groq" to "gsk_groq")
        val notes = mutableListOf<String>()
        val f = FallbackChat(ChatClient(http, { p -> keys[p.name] }), { listOf(llama, groqOss, ovhQwen) }, { notes += it })
        assertEquals("Hallo aus der Cloud", f.complete(llama, msgs, tools).content)
        val calls = http.requests.map { it.first.substringBefore("/chat/completions") to it.third["Authorization"] }
        assertEquals(listOf("https://openrouter.ai/api/v1" to "Bearer sk-or-v1-or", GROQ to "Bearer gsk_groq", OVH to null), calls)
        assertEquals(ovhQwen, f.replacementFor(llama))
        assertEquals(listOf("HTTP 429 (Rate-Limit) bei ${llama.id} – versuche ${groqOss.id}", "HTTP 429 (Rate-Limit) bei ${groqOss.id} – versuche ${ovhQwen.id}",
            "Weiter mit ${ovhQwen.id} (statt ${llama.id})."), notes)
    }

    /** Alle limitiert, Anbieter nennt kurze Wartezeit → einmal warten und erneut versuchen (z. B. anonyme Kontingente). */
    @Test fun allLimitedWaitsForShortRetryHintOnce() = runBlocking {
        var llm7Calls = 0
        val slept = mutableListOf<Long>()
        val inner = object : app.claudia.llm.ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): app.claudia.llm.ChatReply = when (model) {
                groqOss -> { llm7Calls++; if (llm7Calls == 1) throw app.claudia.llm.LlmException("LLM7.io: HTTP 429 Your free token allowance has been reached. Please retry in 2 seconds.", 429)
                    else app.claudia.llm.ChatReply("nach Wartezeit", emptyList()) }
                else -> throw app.claudia.llm.LlmException("HTTP 429 Too Many Requests", 429)
            }
        }
        val notes = mutableListOf<String>()
        val f = FallbackChat(inner, { listOf(ovhQwen, groqOss) }, { notes += it }, sleep = { slept += it })
        assertEquals("nach Wartezeit", f.complete(ovhQwen, msgs, tools).content)
        assertEquals(listOf(2000L), slept)
        assertTrue(notes.any { it == "Alle kostenlosen Modelle im Rate-Limit – warte 2 s und versuche ${groqOss.id} erneut." })
        assertEquals(groqOss, f.replacementFor(ovhQwen))
        assertEquals(45L, FallbackChat.retryAfterSeconds(app.claudia.llm.LlmException("Please retry in 45 seconds.", 429)))
        assertEquals(1L, FallbackChat.retryAfterSeconds(app.claudia.llm.LlmException("""{"retry_after":1}""", 429)))
        assertNull(FallbackChat.retryAfterSeconds(app.claudia.llm.LlmException("Rate limit exceeded", 429)))
        // zu lange Wartezeit → kein Warten, klarer Fehler
        val long = FallbackChat(object : app.claudia.llm.ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): app.claudia.llm.ChatReply =
                throw app.claudia.llm.LlmException("HTTP 429 retry in 3600 seconds", 429)
        }, { listOf(ovhQwen, groqOss) }, sleep = { slept += it })
        assertTrue(runCatching { long.complete(ovhQwen, msgs, tools) }.exceptionOrNull() is app.claudia.llm.LlmException)
        assertEquals(1, slept.size)
    }
}
