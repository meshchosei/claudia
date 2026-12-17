package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.TEMPLATE_DELETE
import app.claudia.ui.TEMPLATE_EDIT
import app.claudia.ui.TEMPLATE_EDIT_CANCEL
import app.claudia.ui.TEMPLATE_EDIT_CONTENT
import app.claudia.ui.TEMPLATE_EDIT_SAVE
import app.claudia.ui.TEMPLATE_EDIT_TITLE
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Prompt-Vorlagen bearbeiten: Stift vor dem Papierkorb, Ersetzen an derselben Position, Abbrechen. */
@OptIn(ExperimentalTestApi::class)
class TemplateEditTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(): Claudia {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
        }
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    @Test fun saveReplacesInPlaceAndPersists() {
        val f = File(tmp.newFolder(), "prompt_templates.json")
        val s = PromptTemplateStore(f)
        val ids = s.list.value.map { it.id }
        ids.forEachIndexed { i, id ->                                        // erste, mittlere und letzte Position
            s.save(s.list.value[i].copy(title = "Neu $i", content = "Text $i"))
            assertEquals(ids, s.list.value.map { it.id })
            assertEquals("Neu $i", s.list.value.first { it.id == id }.title)
        }
        assertEquals(s.list.value, PromptTemplateStore(f).list.value)
        s.save(PromptTemplate("neu", "Ganz neu", "x"))                       // Neues weiterhin ans Ende
        assertEquals(ids + "neu", s.list.value.map { it.id })
    }

    @Test fun editInSettings() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        val before = c.templates.list.value
        val mid = before[1]
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.AGENT_ROLES); waitForIdle()

        // Stift sitzt direkt vor dem Papierkorb
        val pen = onNodeWithContentDescription(TEMPLATE_EDIT + mid.title).performScrollTo().getBoundsInRoot()
        val bin = onNodeWithContentDescription(TEMPLATE_DELETE + mid.title).getBoundsInRoot()
        assertTrue("$pen / $bin", bin.left - pen.right in (-1).dp..4.dp)
        assertEquals(bin.top, pen.top)

        // Abbrechen verwirft die Änderung
        onNodeWithContentDescription(TEMPLATE_EDIT + mid.title).performClick(); waitForIdle()
        onNodeWithContentDescription(TEMPLATE_EDIT_CONTENT + mid.title).assertTextContains(mid.content)
        onNodeWithContentDescription(TEMPLATE_EDIT_TITLE + mid.title).assertTextContains(mid.title).performTextReplacement("Verworfen")
        onNodeWithContentDescription(TEMPLATE_EDIT_CANCEL + mid.title).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(TEMPLATE_EDIT_TITLE + mid.title).assertDoesNotExist()
        assertEquals(before, c.templates.list.value)

        // Erneut öffnen: wieder der gespeicherte Stand; ohne Titel lässt sich nicht speichern
        onNodeWithContentDescription(TEMPLATE_EDIT + mid.title).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(TEMPLATE_EDIT_TITLE + mid.title).assertTextContains(mid.title).performTextReplacement(" ")
        waitForIdle()
        onNodeWithContentDescription(TEMPLATE_EDIT_SAVE + mid.title).performScrollTo().assertIsNotEnabled()
        onNodeWithContentDescription(TEMPLATE_EDIT_TITLE + mid.title).performTextReplacement("Recherche kurz")
        onNodeWithContentDescription(TEMPLATE_EDIT_CONTENT + mid.title).performTextReplacement("Zeile 1\nZeile 2")
        waitForIdle()
        onNodeWithContentDescription(TEMPLATE_EDIT_SAVE + mid.title).performScrollTo().performClick(); waitForIdle()

        val want = listOf(before[0], mid.copy(title = "Recherche kurz", content = "Zeile 1\nZeile 2"), before[2])
        assertEquals(want, c.templates.list.value)                           // gleiche Stelle, kein Duplikat, Profil bleibt
        assertEquals(want, PromptTemplateStore(c.templates.file).list.value)
        onNodeWithContentDescription(TEMPLATE_EDIT_TITLE + "Recherche kurz").assertDoesNotExist()
        onNodeWithContentDescription(TEMPLATE_EDIT + "Recherche kurz").performScrollTo().assertIsDisplayed()
    }
}
