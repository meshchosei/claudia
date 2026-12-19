package app.claudia

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.RouterSlot
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FAVORITES_GROUP
import app.claudia.ui.MODEL_BOOKMARKS
import app.claudia.ui.MODEL_FAVORITE
import app.claudia.ui.MODEL_LONG_PRESS_MS
import app.claudia.ui.MODEL_SLOT
import app.claudia.ui.ModelGroups
import app.claudia.ui.ROUTER_ACTIVATE
import app.claudia.ui.ROUTER_GROUP
import app.claudia.ui.slotTip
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
import java.io.File

/** v0.9.9: Lesezeichen direkt in der Modell-Liste – Favoriten-Sterne, Router-Stufen [1]/[2]/[3] per langem Drücken, Top-Sortierung. */
class Release099Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private fun claudia(dir: File = tmp.newFolder()) = Claudia(Config(dir), FakeHttp(),
        object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList()) },
        mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val local = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
    private val a = LlmModel(groq, "alpha-70b")
    private val bModel = LlmModel(groq, "beta-8b")
    private val c = LlmModel(groq, "gamma-32b")
    private val d = LlmModel(groq, "delta-3b")

    private fun setModels(app: Claudia, ms: List<LlmModel>) {
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(app) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = ms
    }

    @Test fun favoritesArePersistedCommaSeparated() {
        val dir = tmp.newFolder("cfg")
        val app = claudia(dir)
        app.toggleFavorite(a.key); app.toggleFavorite(c.key)
        assertEquals(setOf(a.key, c.key), app.favorites.value)
        assertEquals(setOf(a.key, c.key), Config(dir)["favorite_models"]!!.split(',').toSet())
        app.toggleFavorite(a.key)                                                  // zweiter Klick nimmt den Stern wieder ab
        assertEquals(setOf(c.key), app.favorites.value)
        assertEquals(c.key, Config(dir)["favorite_models"])
        app.shutdown(); apps.remove(app)
        val again = claudia(dir)
        assertEquals(setOf(c.key), again.favorites.value)                          // nach Neustart noch da
        again.toggleFavorite(c.key); again.shutdown(); apps.remove(again)
        assertNull(Config(dir)["favorite_models"])
        assertTrue(claudia(dir).favorites.value.isEmpty())
    }

    @Test fun toggleRouterSlotAssignsMovesAndClears() {
        val dir = tmp.newFolder("cfg")
        val app = claudia(dir)
        app.toggleRouterSlot(RouterSlot.GENERAL, a.key)
        app.toggleRouterSlot(RouterSlot.CODING, bModel.key)
        app.toggleRouterSlot(RouterSlot.ESCALATION, c.key)
        assertEquals(mapOf(RouterSlot.GENERAL to a.key, RouterSlot.CODING to bModel.key, RouterSlot.ESCALATION to c.key), app.routerAssignments.value)
        assertEquals(a.key, Config(dir)[RouterSlot.GENERAL.configKey])
        // Stufe 2 an ein anderes Modell geben → wandert, statt doppelt belegt zu sein
        app.toggleRouterSlot(RouterSlot.CODING, d.key)
        assertEquals(d.key, app.routerSlot(RouterSlot.CODING))
        // gleiche Stufe am selben Modell erneut → aufgehoben
        app.toggleRouterSlot(RouterSlot.CODING, d.key)
        assertNull(app.routerSlot(RouterSlot.CODING))
        assertFalse(RouterSlot.CODING in app.routerAssignments.value)
        // Router aktivieren beginnt mit dem Alltags-Modell; alle Stufen weg → Router aus
        setModels(app, listOf(a, bModel, c, d))
        app.activateRouter()
        assertTrue(app.routerEnabled.value); assertEquals(a.key, app.model.value?.key)
        app.toggleRouterSlot(RouterSlot.GENERAL, a.key); app.toggleRouterSlot(RouterSlot.ESCALATION, c.key)
        assertTrue(app.routerAssignments.value.isEmpty()); assertFalse(app.routerEnabled.value)
        assertEquals(listOf("1 = Alltag", "2 = Coding", "3 = Eskalation"), RouterSlot.entries.map(::slotTip))
    }

    @Test fun slotsThenFavoritesOnTopOfModelGroups() {
        val all = listOf(local, a, bModel, c, d)
        // ohne Lesezeichen: unverändert, keine Zusatzgruppen
        assertFalse(ModelGroups(all).any { it.first == ROUTER_GROUP || it.first == FAVORITES_GROUP })
        val slots = mapOf(RouterSlot.ESCALATION to a.key, RouterSlot.GENERAL to c.key, RouterSlot.CODING to local.key)
        val groups = ModelGroups(all, slots = slots, favorites = setOf(d.key, a.key))
        assertEquals(ROUTER_GROUP, groups[0].first)
        assertEquals(listOf(c, local, a), groups[0].second)                          // Reihenfolge 1 → 2 → 3
        assertEquals(FAVORITES_GROUP, groups[1].first)
        assertEquals(listOf(d), groups[1].second)                                    // a steht schon bei den Stufen
        val rest = groups.drop(2).flatMap { it.second }
        assertEquals(listOf(bModel), rest)                                           // nichts doppelt
        // Lesezeichen an nicht erreichbaren Modellen springen nicht nach oben
        val down = ModelGroups(all, down = setOf(d.key), favorites = setOf(d.key))
        assertFalse(down.any { it.first == FAVORITES_GROUP })
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun shortClickSelectsLongPressAndRightClickOpenBookmarks() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val app = claudia()
        setModels(app, listOf(local, a, bModel, c))
        app.selectModel(c)                    // zweistufig: das Menü zeigt nur den Anbieter des gewählten Modells (Groq)
        setContent { ClaudiaTheme(false) { ClaudiaApp(app, "LIGHT", {}, { null }) } }
        waitForIdle()
        fun openMenu() { onNodeWithText("gamma-32b  ·", substring = true).performClick(); waitForIdle() }
        openMenu()
        // Normalzustand: keine Schalter, kein Router-Umschalter
        onNodeWithContentDescription(MODEL_BOOKMARKS + a.key).assertDoesNotExist()
        onNodeWithContentDescription(ROUTER_ACTIVATE).assertDoesNotExist()
        // langes Drücken (≥ 800 ms) → Schalter an genau dieser Zeile, Modell bleibt unverändert
        assertEquals(800L, MODEL_LONG_PRESS_MS)
        onNodeWithText("alpha-70b").performTouchInput { longClick(durationMillis = MODEL_LONG_PRESS_MS + 100) }
        waitForIdle()
        onNodeWithContentDescription(MODEL_BOOKMARKS + a.key).assertExists()
        assertEquals(c.key, app.model.value?.key)
        onNodeWithContentDescription(MODEL_FAVORITE + a.key).assertIsNotSelected().performClick(); waitForIdle()
        assertEquals(setOf(a.key), app.favorites.value)
        onNodeWithContentDescription(MODEL_SLOT + "2 " + a.key).performClick(); waitForIdle()
        assertEquals(a.key, app.routerSlot(RouterSlot.CODING))
        // ab jetzt oben: kompakter Umschalter mit Vorschau „2“
        onNodeWithContentDescription(ROUTER_ACTIVATE).assertExists()
        onNodeWithContentDescription(MODEL_FAVORITE + a.key).assertIsSelected()
        // Rechtsklick auf ein anderes Modell öffnet dort die Schalter, ohne es auszuwählen
        onNodeWithText("beta-8b").performMouseInput { rightClick() }
        waitForIdle()
        onNodeWithContentDescription(MODEL_BOOKMARKS + bModel.key).assertExists()
        onNodeWithContentDescription(MODEL_BOOKMARKS + a.key).assertDoesNotExist()
        assertEquals(c.key, app.model.value?.key)
        onNodeWithContentDescription(MODEL_SLOT + "1 " + bModel.key).performClick(); waitForIdle()
        assertEquals(bModel.key, app.routerSlot(RouterSlot.GENERAL))
        // kurzer Klick wählt aus, schaltet den Router ab und schließt das Menü
        onNodeWithText("beta-8b").performClick(); waitForIdle()
        assertEquals(bModel.key, app.model.value?.key); assertFalse(app.routerEnabled.value)
        onNodeWithContentDescription(ROUTER_ACTIVATE).assertDoesNotExist()
        // Router mit einem Klick scharf schalten → beginnt mit Stufe 1
        onNodeWithText("beta-8b  ·", substring = true).performClick(); waitForIdle()
        onNodeWithContentDescription(ROUTER_ACTIVATE).performClick(); waitForIdle()
        assertTrue(app.routerEnabled.value); assertEquals(bModel.key, app.model.value?.key)
    }
}
