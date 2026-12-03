package app.claudia

import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.CatalogSources
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.mcp.McpServer
import app.claudia.tools.ConfirmRequest
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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

/** `--headless`-Klon und editierbare Katalog-Quellen. */
class HeadlessAndCatalogSourcesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    // ------------------------------------------------------------------ --headless

    @Test fun parsesHeadlessOptions() {
        assertNull(Headless.parse(arrayOf("--version")))
        assertEquals(Headless.Options(McpServer.DEFAULT_PORT, null, lan = true), Headless.parse(arrayOf("--headless")))
        assertEquals(Headless.Options(48000, "mini-server", lan = true, fixedPort = true), Headless.parse(arrayOf("--headless", "--port", "48000", "--name", "Mini Server")))
        assertEquals(Headless.Options(0, "nas-01", lan = false, fixedPort = true), Headless.parse(arrayOf("--headless", "--port=0", "--name=NAS_01", "--local")))
        listOf(arrayOf("--headless", "--port"), arrayOf("--headless", "--port", "99999"), arrayOf("--headless", "--name", "x"), arrayOf("--headless", "--gui"))
            .forEach { a -> try { Headless.parse(a); fail(a.joinToString(" ")) } catch (_: IllegalArgumentException) {} }
        assertTrue(Banner.help().contains("--headless") && Banner.help().contains("--name"))
    }

    @Test fun headlessCloneRunsWithoutWindowWithServerNameAndDenyGate() = runBlocking {
        val o = Headless.Options(port = 0, name = "mini-server", lan = false)
        val app = Headless.start(o) {
            Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), object : ChatBackend {
                override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
            }, mcpPort = it.port, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
                instancesDir = tmp.newFolder("instances"), instanceId = it.name, forceLan = it.lan)
        }.also { apps += it }
        assertTrue(app.server.running)
        assertEquals("mini-server", app.instances.selfId)
        assertTrue(File(tmp.root, "instances/mini-server.json").isFile)    // für andere Klone auffindbar
        assertTrue(app.tools["delegate_task"] != null)
        // keine Freigaben ohne Mensch
        assertFalse(app.gate.confirm(ConfirmRequest("write_file", "Datei schreiben: x")))
        assertTrue(app.history.events.value.any { it.text.contains("Headless") && it.text.contains("abgelehnt") })
        val info = Headless.info(app, o)
        assertTrue(info, info.contains("Headless-Klon „mini-server“") && info.contains(app.server.url) && info.contains("mcp_token"))
        assertFalse("Token nie im Klartext", info.contains(app.config.mcpToken))
    }

    @Test fun forceLanBindsAllInterfacesWithoutChangingTheSavedSetting() {
        val cfg = Config(tmp.newFolder("cfg"))
        val app = Claudia(cfg, FakeHttp(), mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) },
            scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), forceLan = true).also { apps += it }
        assertTrue(app.startServer())
        assertTrue(app.server.boundLan)
        assertFalse(cfg.lanMode)
    }

    // ------------------------------------------------------------------ catalog_sources.txt

    private val status = """{"catalog_updated_at":"2026-11-01","providers":[{"provider":"Groq","slug":"groq","base_url":"https://api.groq.com/openai/v1","verified_protocols":["OpenAI-compatible"]}]}"""
    private val ownStatus = """{"providers":[{"provider":"Mein Anbieter","slug":"mein-anbieter","base_url":"https://llm.example.org/v1","verified_protocols":["OpenAI-compatible"]}]}"""

    @Test fun defaultSourcesFileIsCreatedAndParsed() {
        val s = CatalogSources(File(tmp.newFolder(), "catalog_sources.txt"))
        assertTrue(s.text().contains(CatalogSources.STATUS_URL))
        assertTrue(s.file.isFile)
        assertEquals(listOf(CatalogSources.Type.STATUS, CatalogSources.Type.README, CatalogSources.Type.DATA_JSON), s.enabled().map { it.type })
        assertEquals("status.json", s.enabled().first().label)
    }

    @Test fun sourcesCanBeEditedDisabledAndValidated() {
        val s = CatalogSources(File(tmp.newFolder(), "catalog_sources.txt"))
        assertEquals(listOf("Zeile 2: erwartet „status <url>“, „readme <url>“ oder „data-json <url>“"), s.save("# Kommentar\nunsinn\n"))
        assertEquals(1, s.save("status http://example.org/x.json\n").size)  // kein https
        assertTrue(s.save("# status ${CatalogSources.STATUS_URL}\nstatus https://llm.example.org/status.json\nreadme file:///tmp/r.md\n").isEmpty())
        assertEquals(listOf("https://llm.example.org/status.json", "file:///tmp/r.md"), s.enabled().map { it.url })
        assertEquals(3, s.all().size)                                     // abgeschaltete bleiben sichtbar
        assertFalse(s.all().first().enabled)
    }

    @Test fun refreshUsesConfiguredSourcesMergesThemAndFallsBackToCache() {
        val dir = tmp.newFolder()
        val local = File(dir, "eigene.json").apply { writeText(ownStatus) }
        val http = FakeHttp(mapOf("https://mirror.example.org/status.json" to HttpResult(200, status)))
        val c = FreeCatalog(File(dir, "providers.json"), http)
        assertTrue(c.sources.save("# Original abgeschaltet\n# status ${CatalogSources.STATUS_URL}\nstatus https://mirror.example.org/status.json\nstatus ${local.toURI()}\n").isEmpty())
        assertTrue(c.refresh())
        // abgeschaltete Katalog-Quelle nie abgefragt (nur die eigene providers.json wird automatisch nachgeladen)
        assertTrue(http.requests.none { it.first.contains("githubusercontent") && !it.first.endsWith("/providers.json") })
        val slugs = c.list().map { it.slug }
        assertTrue(slugs.toString(), "groq" in slugs && "mein-anbieter" in slugs)
        assertEquals("status.json + eigene.json", c.source)
        assertEquals("2026-11-01", c.updatedAt)
        // lokale Datei-Quelle geht auch offline …
        FreeCatalog(File(dir, "providers.json"), FakeHttp()).also { it.refresh(); assertEquals("eigene.json", it.source) }
        // … alle Quellen weg/offline: refresh scheitert, Cache bleibt nutzbar
        local.delete()
        val offline = FreeCatalog(File(dir, "providers.json"), FakeHttp())
        assertFalse(offline.refresh())
        assertTrue(offline.list().any { it.slug == "mein-anbieter" })
        // auch ganz ohne aktive Quelle
        offline.sources.save("# alles aus\n")
        assertFalse(offline.refresh())
        assertTrue(offline.list().isNotEmpty())
    }

    @Test fun claudiaSavesSourcesAndReportsErrors() {
        val home = tmp.newFolder("home")      // vorab: Erkennung läuft nach dem Speichern im Hintergrund weiter
        val app = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) },
            scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder()).also { apps += it }
        assertTrue(app.catalogSourcesText().contains("readme"))
        assertEquals(1, app.saveCatalogSources("kaputt").size)
        assertTrue(app.saveCatalogSources("readme ${CatalogSources.README_URL}\n").isEmpty())
        assertEquals(File(app.config.dir, "catalog_sources.txt"), app.catalog.sources.file)
        assertEquals(1, app.catalog.sources.enabled().size)
    }
}
