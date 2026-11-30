package app.claudia

import app.claudia.core.HttpResult
import app.claudia.llm.CatalogSources
import app.claudia.llm.CliBackends
import app.claudia.llm.CliChat
import app.claudia.llm.FreeCatalog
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

/** `--` vor {prompt} hinter `--add-dir` sowie Katalog-Formate von mnfst/awesome-free-llm-apis (data.json, Abschnitt-README). */
class MnfstCatalogAndPromptGuardTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun res(name: String) = javaClass.getResource("/mnfst/$name")!!.readText()

    // ------------------------------------------------------------------ 1. „--“ vor {prompt}

    @Test fun promptIsGuardedAfterVariadicOptions() {
        // alte Vorlage (ohne „--“): CLAUDiA ergänzt es
        val old = CliBackends.tokenize("claude -p --model {model} --output-format text --permission-mode acceptEdits --add-dir {dir} {prompt}")
        assertEquals(listOf("--add-dir", "{dir}", "--", "{prompt}"), CliBackends.guardPrompt(old).takeLast(4))
        // neue Vorlage hat es schon – nicht doppelt
        val now = CliBackends.parse(CliBackends.DEFAULT_TEXT).first().command
        assertEquals(listOf("{dir}", "--", "{prompt}"), now.takeLast(3))
        assertEquals(now, CliBackends.guardPrompt(now))
        // {prompt} als Wert einer Option (gemini -p {prompt}) oder ohne Mehrwert-Option bleibt unverändert
        val gemini = CliBackends.tokenize("gemini -p {prompt} -m {model}")
        assertEquals(gemini, CliBackends.guardPrompt(gemini))
        val codex = CliBackends.tokenize("codex exec -m {model} {prompt}")
        assertEquals(codex, CliBackends.guardPrompt(codex))
        assertEquals(listOf("x", "--add-dir=/a", "--", "{prompt}"), CliBackends.guardPrompt(listOf("x", "--add-dir=/a", "{prompt}")))
    }

    @Test fun oldClaudeLineNoLongerSwallowsThePrompt() = runBlocking {
        val bin = tmp.newFolder("bin")
        File(bin, "claude").apply {
            writeText("#!/bin/sh\nlog=\"\$(dirname \"\$0\")/claude.log\"\n: > \"\$log\"\nfor a in \"\$@\"; do printf 'ARG:%s\\n' \"\$a\" >> \"\$log\"; done\necho ok\n")
            setExecutable(true)
        }
        val oldLine = "Claude CLI (Abo) | claude-sonnet=sonnet | claude -p --model {model} --output-format text --permission-mode acceptEdits --add-dir {dir} {prompt}"
        val m = CliBackends.detect(oldLine, mapOf("PATH" to bin.path), tmp.newFolder()).first.single()
        val ws = tmp.newFolder("ws")
        CliChat({ ws }).complete(m, listOf(JSONObject().put("role", "user").put("content", "-h zeig Hilfe")), JSONArray())
        val args = File(bin, "claude.log").readLines().map { it.removePrefix("ARG:") }
        assertEquals(listOf("--add-dir", ws.path, "--", "-h zeig Hilfe"), args.takeLast(4))   // Prompt (auch mit „-“ am Anfang) bleibt Prompt
        // Prüfen im Editor weist auf die alte Zeile hin
        val f = ConfigChecker(FakeHttp(), env = mapOf("PATH" to bin.path), home = tmp.newFolder()).local(Claudia.ConfigKind.CLI_BACKENDS, oldLine)
        assertTrue(f.any { it.level == ConfigChecker.Level.WARN && it.message.contains("„--“ davor setzen") })
        assertTrue(ConfigChecker(FakeHttp(), env = mapOf("PATH" to bin.path), home = tmp.newFolder())
            .local(Claudia.ConfigKind.CLI_BACKENDS, CliBackends.DEFAULT_TEXT).none { it.message.contains("„--“ davor setzen") })
    }

    // ------------------------------------------------------------------ 2. mnfst/awesome-free-llm-apis

    @Test fun parsesMnfstDataJson() {
        val ps = FreeCatalog.parseDataJson(res("data-auszug.json")).associateBy { it.slug }
        assertEquals(setOf("aion-labs", "cohere", "google-gemini", "cloudflare-workers-ai", "kilo-code", "llm7-io"), ps.keys)
        val kilo = ps.getValue("kilo-code")
        assertEquals("https://api.kilo.ai/api/gateway", kilo.baseUrl)
        assertTrue("Kilo Code ohne Key", kilo.anonymous && kilo.usable)
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b:free", kilo.models.first().id)
        assertEquals(1_000_000, kilo.models.first().context)
        assertTrue(ps.getValue("llm7-io").anonymous)
        assertFalse(ps.getValue("aion-labs").anonymous)
        assertEquals("https://www.aionlabs.ai/app/api-keys/", ps.getValue("aion-labs").apiKeyUrl)
        // native URLs werden auf die OpenAI-kompatiblen umgestellt; Platzhalter-URLs sind nicht nutzbar
        assertEquals("https://api.cohere.ai/compatibility/v1", ps.getValue("cohere").baseUrl)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai", ps.getValue("google-gemini").baseUrl)
        assertFalse(ps.getValue("cloudflare-workers-ai").usable)
    }

    @Test fun parsesMnfstReadmeSections() {
        val md = res("README-auszug.md")
        val ps = FreeCatalog.parseReadmeSections(md).associateBy { it.slug }
        assertEquals(setOf("aion-labs", "cohere", "kilo-code", "llm7-io"), ps.keys)
        val kilo = ps.getValue("kilo-code")
        assertEquals("https://api.kilo.ai/api/gateway", kilo.baseUrl)
        assertTrue(kilo.anonymous)
        assertTrue(kilo.models.map { it.id }.containsAll(listOf("kilo-auto/free", "openrouter/free", "stealth/glyph-cluster")))
        assertEquals("200 req/hr", kilo.models.first().rateLimit)
        // „OpenAI-compatible base URL“ hat Vorrang vor „Native API base URL“; Anzeigenamen ohne Backticks sind keine Modell-IDs
        assertEquals("https://api.cohere.ai/compatibility/v1", ps.getValue("cohere").baseUrl)
        assertTrue(ps.getValue("cohere").models.isEmpty())
        assertEquals(listOf("gpt-oss:20b"), ps.getValue("llm7-io").models.map { it.id })
        assertEquals(listOf("aion-labs/aion-2.0", "aion-labs/aion-rp-llama-3.1-8b", "aion-labs/aion-3.0", "aion-labs/aion-3.0-mini"), ps.getValue("aion-labs").models.map { it.id })
        assertEquals(128_000, ps.getValue("aion-labs").maxContext)
        // das alte Tabellenformat liefert hier nichts – beide zusammen schon
        assertTrue(FreeCatalog.parseReadmeProviders(md).isEmpty())
    }

    @Test fun catalogSourcesAcceptDataJsonAndRefreshUsesBothFormats() {
        val s = CatalogSources(File(tmp.newFolder(), "catalog_sources.txt"))
        assertTrue(s.text().contains("data-json ${CatalogSources.MNFST_DATA_URL}"))
        assertTrue(s.text().contains("# readme ${CatalogSources.MNFST_README_URL}"))
        assertEquals(CatalogSources.Type.DATA_JSON, s.enabled().last().type)
        assertEquals("data.json", s.enabled().last().label)
        val http = FakeHttp(mapOf("https://mirror.example/data.json" to HttpResult(200, res("data-auszug.json")),
            "https://mirror.example/README.md" to HttpResult(200, res("README-auszug.md"))))
        val c = FreeCatalog(File(tmp.newFolder(), "providers.json"), http)
        assertTrue(c.sources.save("data-json https://mirror.example/data.json\n").isEmpty())
        assertTrue(c.refresh())
        assertTrue(c.list().single { it.slug == "kilo-code" }.let { it.anonymous && it.usable })
        assertEquals("data.json", c.source)
        val r = FreeCatalog(File(tmp.newFolder(), "providers.json"), http)
        assertTrue(r.sources.save("readme https://mirror.example/README.md\n").isEmpty())
        assertTrue(r.refresh())
        assertTrue(r.list().any { it.slug == "kilo-code" && it.models.any { m -> m.id == "kilo-auto/free" } })
        // „Prüfen“ im Editor zählt die Anbieter beider Formate
        val f = ConfigChecker(http).local(Claudia.ConfigKind.CATALOG_SOURCES, "data-json https://mirror.example/data.json\nreadme https://mirror.example/README.md\n")
        assertTrue(f.toString(), f.count { it.level == ConfigChecker.Level.OK } == 2 && f.any { it.message.contains("6 Anbieter") } && f.any { it.message.contains("4 Anbieter") })
        assertNull(f.firstOrNull { it.level == ConfigChecker.Level.ERROR })
    }
}
