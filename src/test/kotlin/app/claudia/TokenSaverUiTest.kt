package app.claudia

import androidx.compose.ui.test.*
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.i18n.tr
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Sparmodus-Schalter in den Modell-Einstellungen und in den Tab-Preferences. */
@OptIn(ExperimentalTestApi::class)
class TokenSaverUiTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(config: Config): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
        }
        return Claudia(config, http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    @Test fun globalSwitchSitsWithModelSettingsOnly() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val cfg = Config(tmp.newFolder())
        val c = claudia(cfg)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TOKEN_SAVER_GLOBAL).assertDoesNotExist()     // nichts Neues in Haupt- oder Seitenleiste
        c.openSettings(Claudia.SettingsPage.MODELS); waitForIdle()
        onNodeWithContentDescription(TOKEN_SAVER_GLOBAL).assertIsNotSelected().performClick(); waitForIdle()
        onNodeWithContentDescription(TOKEN_SAVER_GLOBAL).assertIsSelected()
        assertFalse(c.toolsOn(c.activeTab.value))
        assertEquals("false", Config(cfg.dir)[TOOLS_KEY])
        onNodeWithContentDescription(TOKEN_SAVER_GLOBAL).performClick(); waitForIdle()
        assertTrue(c.toolsOn(c.activeTab.value))
        c.openSettings(Claudia.SettingsPage.AGENT_ROLES); waitForIdle()
        onNodeWithContentDescription(TOKEN_SAVER_GLOBAL).assertDoesNotExist()
    }

    @Test fun tabSwitchOverridesGlobalInBothDirections() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia(Config(tmp.newFolder()))
        val s = c.activeTab.value
        c.renameTab(s.id, "Chatter")
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        fun choose(value: String) {
            c.openTabPrefs(s.id); waitForIdle()
            onNodeWithContentDescription(PREFS_SAVER + value).performScrollTo().performClick()
            onNodeWithContentDescription(PREFS_SAVE).performClick(); waitForIdle()
        }
        choose("an")
        assertEquals(false, s.prefs.value.tools)
        assertFalse(c.toolsOn(s))
        c.setToolsEnabled(false)
        choose("aus")
        assertEquals(true, s.prefs.value.tools)
        assertTrue(c.toolsOn(s))
        choose(PREFS_GLOBAL)
        assertNull(s.prefs.value.tools)
        assertFalse(c.toolsOn(s))
    }

    @Test fun labelsAreTranslated() {
        val before = app.claudia.i18n.I18n.lang
        try {
            app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.EN
            assertEquals("Token saver mode (no tools)", tr(TOKEN_SAVER_LABEL))
            assertEquals("TOKEN SAVER MODE (NO TOOLS)", tr(TOKEN_SAVER_LABEL.uppercase()))
        } finally { app.claudia.i18n.I18n.lang = before }
    }
}
