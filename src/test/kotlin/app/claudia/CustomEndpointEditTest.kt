package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.CatalogProvider
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.CUSTOM_DELETE
import app.claudia.ui.CUSTOM_DELETE_CONFIRM
import app.claudia.ui.CUSTOM_EDIT
import app.claudia.ui.CUSTOM_SAVE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Eigene LLM-Endpunkte: in Einstellungen → Modelle & Katalog bearbeiten (Name, URL, Key, Modelle) und dauerhaft löschen. */
class CustomEndpointEditTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val http = FakeHttp(mapOf(
        "https://llm.example.org/v1/models" to HttpResult(200, """{"data":[{"id":"modell-a"},{"id":"modell-b"}]}"""),
        "https://neu.example.org/v1/models" to HttpResult(200, """{"data":[{"id":"modell-c"}]}""")))

    private fun claudia(cfg: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        lateinit var c: Claudia
        c = Claudia(cfg, http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap(), catalog = { c.catalog.list() }) })
        return c.also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    private fun waitFor(c: Claudia, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue("Bedingung nicht erreicht: ${c.models.value.map { it.key }}", cond())
    }

    @Test fun editKeepsSlugAndKeyThenDeleteRemovesEverything() {
        val cfg = Config(tmp.newFolder())
        val c = claudia(cfg)
        c.addCustomEndpoint("Mein Server", "https://llm.example.org/v1", "ck-" + "a".repeat(30), "modell-a, modell-b")
        val slug = c.catalog.providers.value.single { it.source == CatalogProvider.SOURCE_USER }.slug
        assertEquals(listOf("modell-a", "modell-b"), c.catalog.providers.value.single { it.slug == slug }.models.map { it.id })
        waitFor(c) { c.models.value.any { it.key == "$slug:modell-b" } }
        c.selectModel(c.models.value.first { it.key == "$slug:modell-a" })

        // Bearbeiten: neuer Name, neue URL, andere Modelle; leeres Key-Feld = Key bleibt
        c.updateCustomEndpoint(slug, "Server Neu", "https://neu.example.org/v1/", "", "modell-c")
        val p = c.catalog.providers.value.single { it.slug == slug }
        assertEquals("Server Neu", p.name); assertEquals("https://neu.example.org/v1", p.baseUrl)
        assertEquals(listOf("modell-c"), p.models.map { it.id })
        assertFalse(p.anonymous)
        assertEquals("ck-" + "a".repeat(30), cfg["provider.$slug.key"])
        waitFor(c) { c.models.value.any { it.key == "$slug:modell-c" } && c.models.value.none { it.key == "$slug:modell-a" } }
        // dauerhaft: neu geladener Katalog kennt die Änderung
        assertEquals("https://neu.example.org/v1", FreeCatalog(c.catalog.file, http).list().single { it.slug == slug }.baseUrl)
        // ungültige URL → klare Meldung, nichts geändert
        val err = runCatching { c.updateCustomEndpoint(slug, "x", "ftp://kaputt", "", "m") }.exceptionOrNull()
        assertTrue(err?.message.orEmpty(), err?.message.orEmpty().contains("https://"))
        assertEquals("https://neu.example.org/v1", c.catalog.providers.value.single { it.slug == slug }.baseUrl)
        // neuer Key ersetzt, „Key entfernen“ löscht ihn (Endpunkt wird anonym)
        c.updateCustomEndpoint(slug, "Server Neu", "https://neu.example.org/v1", "ck-" + "b".repeat(30), "modell-c")
        assertEquals("ck-" + "b".repeat(30), cfg["provider.$slug.key"])
        c.updateCustomEndpoint(slug, "Server Neu", "https://neu.example.org/v1", "", "modell-c", removeKey = true)
        assertNull(cfg["provider.$slug.key"]); assertTrue(c.catalog.providers.value.single { it.slug == slug }.anonymous)

        // Löschen: aus Katalog (auch nach Neuladen), Key weg, Modelle sofort aus dem Dropdown
        c.updateCustomEndpoint(slug, "Server Neu", "https://neu.example.org/v1", "ck-" + "c".repeat(30), "modell-c")
        c.removeCustomEndpoint(slug)
        assertTrue(c.catalog.providers.value.none { it.slug == slug })
        assertTrue(FreeCatalog(c.catalog.file, http).list().none { it.slug == slug })
        assertNull(cfg["provider.$slug.key"])
        assertTrue(c.models.value.none { it.provider.name.equals(slug, true) })
        assertFalse(c.model.value?.provider?.name.equals(slug, true))
        // auch Standard-Anbieter lassen sich löschen – und bleiben gelöscht (Neuladen, Live-Katalog-Merge), bis man sie wiederherstellt
        c.removeProviderEntry("groq")
        assertTrue(c.catalog.providers.value.none { it.slug == "groq" })
        assertTrue(FreeCatalog(c.catalog.file, http).list().none { it.slug == "groq" })
        assertEquals(1, c.restoreDefaultProviders())
        assertTrue(c.catalog.providers.value.any { it.slug == "groq" })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun settingsOfferEditAndDeleteButtonsForOwnEndpoints() = runDesktopComposeUiTest(width = 1360, height = 1000) {
        val c = claudia()
        c.addCustomEndpoint("Mein Server", "https://llm.example.org/v1", "", "modell-a")
        val slug = c.catalog.providers.value.single { it.source == CatalogProvider.SOURCE_USER }.slug
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openSettings(Claudia.SettingsPage.MODELS); waitForIdle()
        // jede Online-Quelle hat Bearbeiten/Löschen – auch Standard-Anbieter wie Groq
        onNodeWithContentDescription(CUSTOM_EDIT + "groq").assertExists()
        onNodeWithContentDescription(CUSTOM_DELETE + "groq").assertExists()
        onNodeWithContentDescription(CUSTOM_EDIT + slug).performScrollTo().performClick(); waitForIdle()
        // Formular vorbelegt → URL und Modelle ändern, speichern
        onNodeWithContentDescription("https://…/v1").performTextClearance()
        onNodeWithContentDescription("https://…/v1").performTextInput("https://neu.example.org/v1")
        onNodeWithContentDescription("Modell-IDs (mehrere mit Komma)").performTextClearance()
        onNodeWithContentDescription("Modell-IDs (mehrere mit Komma)").performTextInput("modell-c, modell-d")
        onNodeWithContentDescription(CUSTOM_SAVE + slug).performScrollTo().performClick(); waitForIdle()
        val p = c.catalog.providers.value.single { it.slug == slug }
        assertEquals("Mein Server", p.name); assertEquals("https://neu.example.org/v1", p.baseUrl)
        assertEquals(listOf("modell-c", "modell-d"), p.models.map { it.id })
        onNodeWithContentDescription(CUSTOM_SAVE + slug).assertDoesNotExist()            // Formular wieder zu
        // Löschen mit Rückfrage
        onNodeWithContentDescription(CUSTOM_DELETE + slug).performScrollTo().performClick(); waitForIdle()
        assertTrue(c.catalog.providers.value.any { it.slug == slug })                         // noch nicht gelöscht
        onNodeWithContentDescription(CUSTOM_DELETE_CONFIRM + slug).performClick(); waitForIdle()
        assertTrue(c.catalog.providers.value.none { it.slug == slug })
        onNodeWithContentDescription(CUSTOM_EDIT + slug).assertDoesNotExist()
        assertFalse(File(c.catalog.file.path).readText().contains(slug))
    }
}
