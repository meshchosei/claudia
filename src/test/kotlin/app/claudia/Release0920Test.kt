package app.claudia

import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.CatalogProvider
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.cleanEndpointText
import app.claudia.ui.endpointErrorText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * v0.9.20: (1) kopierte URLs und Keys werden beim Speichern und Testen von Steuerzeichen und Zeilenumbrüchen befreit
 * (vorher: `Illegal character in path`), (2) die Fehlermeldung des Endpunkt-Formulars zeigt nur die Meldung dieses
 * Versuchs, höchstens 3 Zeilen lang.
 */
class Release0920Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    @Test fun versionIs0920() {
        assertEquals("0.9.31", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.31\""))
        assertEquals("# CLAUDiA v0.9.31", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.31"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.31\""))
    }

    // ------------------------------------------------------------------ (1) Bereinigung

    @Test fun controlCharactersAndLineBreaksAreRemovedEverywhere() {
        assertEquals("https://integrate.api.nvidia.com/v1", cleanEndpointText("https://integrate.api.nvidia.com/v1\r\n"))
        assertEquals("https://integrate.api.nvidia.com/v1", cleanEndpointText("  \thttps://integrate.api.nvidia.com/\nv1 \n"))
        assertEquals("https://llm.example.org/v1", cleanEndpointText("https://llm.exa\r\nmple.org/v1"))
        assertEquals("sk-abcdef", cleanEndpointText("sk-abc\n\tdef\u0007\u0000"))
        assertEquals("sk-abc", cleanEndpointText("​sk-abc﻿"))
        assertEquals("", cleanEndpointText(" \r\n\t "))
    }

    @Test fun freeCatalogStoresCleanedUrl() {
        val cat = FreeCatalog(tmp.newFile("catalog.json"), FakeHttp())
        val p = cat.addCustom("Mein Server", "https://llm.example.org/v1/chat/completions\r\n", listOf("modell-a"), anonymous = true)
        assertEquals("https://llm.example.org/v1", p.baseUrl)
    }

    @Test fun addCustomEndpointWithDirtyUrlAndKeyIsSavedCleanly() {
        val http = FakeHttp(mapOf("https://llm.example.org/v1/models" to HttpResult(200, """{"data":[{"id":"modell-a"},{"id":"modell-b"}]}""")))
        val c = claudia(http)
        // Name leer → der Host wird aus der URL gelesen: genau dort scheiterte es mit „Illegal character in path“
        c.addCustomEndpoint("", "https://llm.example.org/\r\nv1\n", "sk-\r\nabc \u0007", "*")
        val p = c.catalog.providers.value.single { it.source == CatalogProvider.SOURCE_USER }
        assertEquals("https://llm.example.org/v1", p.baseUrl)
        assertEquals(listOf("modell-a", "modell-b"), p.models.map { it.id })
        assertEquals("sk-abc", c.config["provider.${p.slug}.key"])
        assertTrue("Modelle abgerufen mit bereinigtem Key", http.requests.any {
            it.first == "https://llm.example.org/v1/models" && it.third["Authorization"] == "Bearer sk-abc" })
    }

    @Test fun editingEndpointCleansUrlAndKeepsSlug() {
        val http = FakeHttp()
        val c = claudia(http)
        c.addCustomEndpoint("Mein Server", "https://llm.example.org/v1", "", "modell-a")
        val before = c.catalog.providers.value.single { it.source == CatalogProvider.SOURCE_USER }
        c.updateProviderEntry(before.slug, "Mein Server", "https://neu.example.org/v1\n\t", "sk-neu\r\n", "modell-c")
        val after = c.catalog.providers.value.single { it.slug == before.slug }
        assertEquals("https://neu.example.org/v1", after.baseUrl)
        assertEquals("sk-neu", c.config["provider.${before.slug}.key"])
    }

    @Test fun discoveryUsesCleanedUrl() {
        val http = FakeHttp(mapOf("https://llm.example.org/v1/models" to HttpResult(200, """{"data":[{"id":"modell-a"}]}""")))
        val (ids, err) = LlmDiscovery(http, tmp.newFolder(), env = emptyMap()).listModelIds("https://llm.example.org/v1\n", "sk\r\n")
        assertEquals(listOf("modell-a"), ids); assertEquals(null, err)
    }

    // ------------------------------------------------------------------ (2) isolierte Fehlermeldung

    @Test fun errorTextShowsOnlyThisAttemptInAtMostThreeLines() {
        val msg = "Zeile 1\n\n  Zeile 2  \nZeile 3\nZeile 4 – Chat-Antwort aus dem Puffer\nZeile 5"
        assertEquals("Zeile 1\nZeile 2\nZeile 3", endpointErrorText(IllegalArgumentException(msg)))
        assertTrue(endpointErrorText(IllegalArgumentException("x".repeat(500))).length <= 200)
        assertFalse(endpointErrorText(RuntimeException()).isBlank())
        assertFalse(endpointErrorText(null).isBlank())
    }

    @Test fun failedSaveReportsOnlyThisAttemptsShortMessage() {
        val c = claudia(FakeHttp())
        // ein früherer Chat-/Berichtstext im Verlauf darf im Formular-Fehler nie auftauchen
        c.addCustomEndpoint("Alt", "https://llm.example.org/v1", "", "modell-a")
        val err = runCatching { c.addCustomEndpoint("", "https://nirgendwo.example.org/v1\r\n", "", "") }.exceptionOrNull()
        assertNotNull(err)
        val shown = endpointErrorText(err)
        assertTrue("höchstens 3 Zeilen: $shown", shown.lines().size <= 3)
        assertFalse("keine Zeilenumbruch-Reste: $shown", shown.contains("\r"))
        assertFalse("kein Chat-/Berichtstext: $shown", shown.contains("Abschlussbericht") || shown.contains("Chat-Antwort"))
    }

    private fun claudia(http: FakeHttp, cfg: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        lateinit var c: Claudia
        c = Claudia(cfg, http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap(), catalog = { c.catalog.list() }) })
        return c.also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }
}
