package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.onNodeWithText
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
        // klein und dezent rechts in der Kopfzeile, direkt neben „Key“ – keine großen Knöpfe unter der Zeile
        val keyB = onNodeWithContentDescription("Key: groq").performScrollTo().fetchSemanticsNode().boundsInRoot
        val editB = onNodeWithContentDescription(CUSTOM_EDIT + "groq").fetchSemanticsNode().boundsInRoot
        val delB = onNodeWithContentDescription(CUSTOM_DELETE + "groq").fetchSemanticsNode().boundsInRoot
        assertTrue("$keyB / $editB", kotlin.math.abs(editB.center.y - keyB.center.y) < 3f && editB.left > keyB.right && delB.left >= editB.right)
        assertTrue("dezent: $editB", editB.height < 30f)
        // Schlüssel-Icon zwischen Name und Modellanzahl (innerhalb der Namenszeile), rechts nur Stift und Mülleimer
        val headB = onNodeWithContentDescription(app.claudia.ui.PROVIDER_EXPAND + "groq").fetchSemanticsNode().boundsInRoot
        val nameB = onNodeWithText("Groq", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$headB / $keyB", keyB.left >= headB.left && keyB.right <= headB.right && keyB.left >= nameB.right)
        assertTrue(onAllNodes(androidx.compose.ui.test.hasText(" · 0 Modelle", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        onAllNodes(androidx.compose.ui.test.hasText("Key ✓")).assertCountEquals(0)
        onAllNodes(androidx.compose.ui.test.hasText("Key")).assertCountEquals(0)
        // anonyme Quelle ohne Key (LLM7): kein Schlüssel-Icon
        onNodeWithContentDescription(app.claudia.ui.KEY_ICON + "llm7-io").assertDoesNotExist()
        // Klick auf den Schlüssel öffnet das Key-Feld
        onNodeWithContentDescription(app.claudia.ui.KEY_ICON + "groq").performClick(); waitForIdle()
        onNodeWithText("API-Key", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(app.claudia.ui.KEY_ICON + "groq").performClick(); waitForIdle()
        onNodeWithContentDescription(CUSTOM_EDIT + slug).performScrollTo().performClick(); waitForIdle()
        // Formular vorbelegt → URL und Modelle ändern, speichern
        onNodeWithContentDescription("https://…/v1").performTextClearance()
        onNodeWithContentDescription("https://…/v1").performTextInput("https://neu.example.org/v1")
        onNodeWithContentDescription(app.claudia.ui.CUSTOM_MODELS_HINT).performTextClearance()
        onNodeWithContentDescription(app.claudia.ui.CUSTOM_MODELS_HINT).performTextInput("modell-c, modell-d")
        onNodeWithContentDescription(CUSTOM_SAVE + slug).performScrollTo().performClick()
        waitUntil(10_000) { c.catalog.providers.value.single { it.slug == slug }.baseUrl == "https://neu.example.org/v1" }; waitForIdle()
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

    /** Leeres Modellfeld oder `*` beim eigenen Endpunkt → GET <url>/models mit Bearer-Key, alle Modelle übernommen. */
    @Test fun emptyOrStarModelFieldFetchesAllModelsWithBearerKey() {
        val c = claudia()
        val key = "ck-" + "s".repeat(30)
        c.addCustomEndpoint("Mein Server", "https://llm.example.org/v1/", key, "")
        val slug = c.catalog.providers.value.single { it.source == CatalogProvider.SOURCE_USER }.slug
        assertEquals(listOf("modell-a", "modell-b"), c.catalog.providers.value.single { it.slug == slug }.models.map { it.id })
        assertTrue(http.requests.any { it.first == "https://llm.example.org/v1/models" && it.third["Authorization"] == "Bearer $key" })
        // Bearbeiten mit „*“ und neuer URL: gespeicherter Key wird genutzt
        c.updateProviderEntry(slug, "Mein Server", "https://neu.example.org/v1", "", "*")
        assertEquals(listOf("modell-c"), c.catalog.providers.value.single { it.slug == slug }.models.map { it.id })
        assertTrue(http.requests.any { it.first == "https://neu.example.org/v1/models" && it.third["Authorization"] == "Bearer $key" })
        // nicht erreichbar → klare Meldung, nichts angelegt
        val err = runCatching { c.addCustomEndpoint("Tot", "https://tot.example.org/v1", "", "*") }.exceptionOrNull()
        assertTrue(err?.message.orEmpty(), err?.message.orEmpty().contains("/models") || err?.message.orEmpty().contains("Modell-ID"))
        assertTrue(c.catalog.providers.value.none { it.name == "Tot" })
    }

    /** „Modell-ID hinzufügen“ bei einem beliebigen Anbieter (hier Groq): erscheint auch, wenn /models sie nicht nennt. */
    @Test fun pinnedModelIdsWorkForAnyProvider() {
        val groqHttp = FakeHttp(mapOf("https://api.groq.com/openai/v1/models" to HttpResult(200, """{"data":[{"id":"llama-3.1-8b-instant"}]}""")))
        val cfg = Config(tmp.newFolder()); val home = tmp.newFolder()
        lateinit var c: Claudia
        c = Claudia(cfg, groqHttp, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(groqHttp, home, env = emptyMap(), catalog = { c.catalog.list() }) })
        apps += c
        cfg["provider.groq.key"] = "gsk_" + "p".repeat(40)
        assertNull(c.pinModels("groq", "moonshotai/kimi-k2-instruct, qwen/qwen3-32b"))
        assertEquals(listOf("moonshotai/kimi-k2-instruct", "qwen/qwen3-32b"), c.catalog.list().single { it.slug == "groq" }.pinned)
        runBlocking { c.discoverModels() }
        val groq = c.models.value.filter { it.provider.name == "groq" }.map { it.id }
        assertEquals(listOf("llama-3.1-8b-instant", "moonshotai/kimi-k2-instruct", "qwen/qwen3-32b"), groq.sorted())
        assertTrue(c.models.value.single { it.id == "qwen/qwen3-32b" }.preferred)
        // Pins überstehen das Nachladen von GitHub und markieren die Quelle nicht als bearbeitet
        assertFalse(c.catalog.list().single { it.slug == "groq" }.edited)
        c.unpinModel("groq", "qwen/qwen3-32b")
        assertEquals(listOf("moonshotai/kimi-k2-instruct"), c.catalog.list().single { it.slug == "groq" }.pinned)
    }

    /** Anbieter strikt A → Z nach Anzeigename – unabhängig von an/aus, Key oder anonym. */
    @Test fun providersAreSortedAzRegardlessOfStateOrKey() {
        val list = listOf(CatalogProvider("z", "zeta AI", "https://z/v1", anonymous = true), CatalogProvider("a", "Acme", "https://a/v1", enabled = false),
            CatalogProvider("m", "mistral", "https://m/v1"), CatalogProvider("b", "Beta", "https://b/v1", anonymous = true))
        assertEquals(listOf("Acme", "Beta", "mistral", "zeta AI"), app.claudia.ui.sortProvidersAz(list).map { it.name })
        assertEquals(app.claudia.ui.sortProvidersAz(list), app.claudia.ui.sortProvidersAz(list.map { it.copy(enabled = !it.enabled, anonymous = !it.anonymous) }).map { p -> list.single { it.slug == p.slug } })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun listStaysAzWhenTogglingAndCancelOrEscDiscardsEdits() = runDesktopComposeUiTest(width = 1360, height = 1400) {
        val c = claudia()
        c.updateProviderEntry("groq", "Groq", "https://api.groq.com/openai/v1", "gsk_" + "z".repeat(40), "")   // Key ✓ – darf die Position nicht ändern
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openSettings(Claudia.SettingsPage.MODELS); waitForIdle()
        fun order(): List<String> = onAllNodes(androidx.compose.ui.test.hasContentDescription(app.claudia.ui.PROVIDER_EXPAND, substring = true)).fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }.mapNotNull { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.firstOrNull()?.removePrefix(app.claudia.ui.PROVIDER_EXPAND) }
        val online = c.catalog.list().filter { it.openAi && it.baseUrl.isNotBlank() }
        val expected = app.claudia.ui.sortProvidersAz(online).map { it.slug }
        assertEquals(expected, order().filter { s -> online.any { it.slug == s } })
        // an/aus schalten: keine Position ändert sich
        onNodeWithContentDescription("Anbieter Groq").performScrollTo().performClick(); waitForIdle()
        assertFalse(c.catalog.list().single { it.slug == "groq" }.enabled)
        assertEquals(expected, order().filter { s -> online.any { it.slug == s } })
        onNodeWithContentDescription("Anbieter Groq").performScrollTo().performClick(); waitForIdle()
        assertEquals(expected, order().filter { s -> online.any { it.slug == s } })
        // Abbrechen verwirft die Eingaben und schließt
        onNodeWithContentDescription(CUSTOM_EDIT + "groq").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription("https://…/v1").performTextClearance()
        onNodeWithContentDescription("https://…/v1").performTextInput("https://verworfen.example/v1")
        onNodeWithContentDescription(app.claudia.ui.CUSTOM_CANCEL + "groq").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CUSTOM_SAVE + "groq").assertDoesNotExist()
        assertEquals("https://api.groq.com/openai/v1", c.catalog.list().single { it.slug == "groq" }.baseUrl)
        // erneut öffnen: wieder die gespeicherten Werte – dann Esc verwirft ebenso
        onNodeWithContentDescription(CUSTOM_EDIT + "groq").performScrollTo().performClick(); waitForIdle()
        onNodeWithText("https://api.groq.com/openai/v1").assertExists()
        onNodeWithContentDescription("https://…/v1").performTextClearance()
        onNodeWithContentDescription("https://…/v1").performTextInput("https://auch-weg.example/v1")
        onNodeWithContentDescription("https://…/v1").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }; waitForIdle()
        onNodeWithContentDescription(CUSTOM_SAVE + "groq").assertDoesNotExist()
        assertEquals("https://api.groq.com/openai/v1", c.catalog.list().single { it.slug == "groq" }.baseUrl)
    }
}
