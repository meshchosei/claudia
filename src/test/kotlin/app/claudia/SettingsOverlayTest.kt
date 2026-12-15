package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.AUTO_ALLOW_SWITCH
import app.claudia.ui.CHAT_BANNER
import app.claudia.ui.CONFIG_EDITOR
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.EDITOR_CANCEL
import app.claudia.ui.FREELLMAPI_SWITCH
import app.claudia.ui.HEALTH_CHECK_NOW
import app.claudia.ui.Palette
import app.claudia.ui.SECTION_PREFIX
import app.claudia.ui.SETTINGS_BUTTON
import app.claudia.ui.SETTINGS_DONE
import app.claudia.ui.SETTINGS_LAYER
import app.claudia.ui.SETTINGS_NAV_PREFIX
import app.claudia.ui.SIDE_PANE_WIDTH
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Zweispaltiges Einstellungs-Overlay über dem Gespräch: Öffnen (Knopf, Strg+,), Kategorien, Schließen (Fertig, Esc). */
class SettingsOverlayTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private fun claudia(): Claudia {
        val home = tmp.newFolder("home")
        return Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder("ws")); it.startServer() }
    }

    private val selected = { v: Boolean -> SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, v) }

    @OptIn(ExperimentalTestApi::class)
    @Test fun opensOverChatAndSwitchesAllFiveCategories() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        kotlinx.coroutines.runBlocking { c.discoverModels() }
        var theme = "LIGHT"; var palette = Palette.BAUHAUS
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, theme, { theme = it }, { null }, palette = palette, onPalette = { palette = it }) } }
        waitForIdle()
        onNodeWithContentDescription(SETTINGS_LAYER).assertDoesNotExist()
        onNodeWithContentDescription(SETTINGS_BUTTON).assertIsDisplayed().performClick(); waitForIdle()
        // groß über dem Gespräch, links neben der Seitenleiste
        val layer = onNodeWithContentDescription(SETTINGS_LAYER).assertIsDisplayed().getBoundsInRoot()
        assertTrue("breit: $layer", layer.right - layer.left > 1360.dp - SIDE_PANE_WIDTH - 80.dp && layer.right <= 1360.dp - SIDE_PANE_WIDTH)
        val banner = onNodeWithContentDescription(CHAT_BANNER).getBoundsInRoot()
        assertTrue("Gespräch verdeckt", banner.left >= layer.left && banner.right <= layer.right)
        // Standard: 1. Modelle & Katalog
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Modelle & Katalog").assert(selected(true))
        onNodeWithContentDescription(SECTION_PREFIX + "MODELL-ERKENNUNG").assertExists()
        onNodeWithContentDescription(FREELLMAPI_SWITCH).assertExists(); onNodeWithContentDescription(HEALTH_CHECK_NOW).assertExists()
        onNodeWithContentDescription("✎ Katalog-Quellen bearbeiten").assertExists(); onNodeWithContentDescription("✎ CLI-Backends bearbeiten (lokale Programme)").assertExists()
        // 2. MCP & Vernetzung
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "MCP & Vernetzung").performClick(); waitForIdle()
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "MCP & Vernetzung").assert(selected(true))
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Modelle & Katalog").assert(selected(false))
        onNodeWithContentDescription(SECTION_PREFIX + "MCP-SERVER (EINGEHEND)").assertExists()
        onNodeWithContentDescription(SECTION_PREFIX + "MCP-SERVER (EXTERN)").assertExists()
        onNodeWithText(c.server.url).assertExists()
        onNodeWithText("+ MCP-Server (URL & Token)").performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription(FREELLMAPI_SWITCH).assertDoesNotExist()
        // 3. Klone (ohne Gedächtnis) – das Gedächtnis liegt unter Profile & Sitzungen
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Klone").performClick(); waitForIdle()
        onNodeWithContentDescription(SECTION_PREFIX + "CLAUDiA-KLONE").assertExists()
        onNodeWithContentDescription(SECTION_PREFIX + "GEDÄCHTNIS").assertDoesNotExist()
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Profile & Sitzungen").performClick(); waitForIdle()
        onNodeWithContentDescription(SECTION_PREFIX + "GEDÄCHTNIS").assertExists()
        onNodeWithContentDescription("✎ Global: 0/40 Fakten").performScrollTo().assertIsDisplayed()
        // 4. Sicherheit
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Sicherheit").performClick(); waitForIdle()
        onNodeWithContentDescription(AUTO_ALLOW_SWITCH).assert(selected(true))
        onNodeWithText("IMMER MIT DIALOG").assertExists()
        onNodeWithContentDescription(SECTION_PREFIX + "ARBEITSORDNER").assertDoesNotExist()   // Arbeitsordner nur im Cockpit
        onNodeWithText("sudo, su, pkexec, doas – jeder Aufruf", substring = true).assertExists()
        // Kategorien-Liste; Darstellung & Sprache gibt es nur im Fuß, nicht im Overlay
        assertEquals(listOf("Modelle & Katalog", "Befehle & Zeitplan", "MCP & Vernetzung", "Nachrichtenkanäle", "Oberfläche & Darstellung", "Klone", "Sicherheit",
            "Profile & Sitzungen", "Backup & Restore", "System-Check"), SettingsPage.values().map { it.title })
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Darstellung & Sprache").assertDoesNotExist()
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Sicherheit & Arbeitsordner").assertDoesNotExist()
        onNodeWithText("DESIGN").assertDoesNotExist()
        // Design weiter im Fuß, während das Overlay offen ist
        onNodeWithContentDescription("Design: Dunkel").performClick(); waitForIdle()
        assertEquals("DARK", theme)
        // Fertig schließt; Kategorie bleibt gemerkt
        onNodeWithContentDescription(SETTINGS_DONE).performClick(); waitForIdle()
        onNodeWithContentDescription(SETTINGS_LAYER).assertDoesNotExist()
        assertNull(c.settings.value)
        onNodeWithContentDescription(SETTINGS_BUTTON).performClick(); waitForIdle()
        assertEquals(SettingsPage.SECURITY, c.settings.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun escapeClosesAndEditorOpensAboveSettings() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openSettings(SettingsPage.AGENT_ROLES); waitForIdle()
        // Editor aus den Einstellungen: liegt darüber, nach Abbrechen sind die Einstellungen wieder da
        onNodeWithContentDescription("✎ Projekt: 0/40 Fakten").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CONFIG_EDITOR).assertIsDisplayed()
        onNodeWithContentDescription(EDITOR_CANCEL).performClick(); waitForIdle()
        onNodeWithContentDescription(CONFIG_EDITOR).assertDoesNotExist()
        onNodeWithContentDescription(SETTINGS_LAYER).assertIsDisplayed()
        // Esc schließt das Overlay
        onNodeWithContentDescription(SETTINGS_LAYER).requestFocus()
        onNodeWithContentDescription(SETTINGS_LAYER).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithContentDescription(SETTINGS_LAYER).assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun ctrlCommaOpensSettings() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val input = onNode(androidx.compose.ui.test.hasSetTextAction())
        input.requestFocus()
        input.performKeyInput { pressKey(Key.Comma) }                           // ohne Strg: nur ein Komma
        waitForIdle(); assertNull(c.settings.value)
        input.performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.Comma); keyUp(Key.CtrlLeft) }
        waitForIdle()
        assertEquals(SettingsPage.MODELS, c.settings.value)
        onNodeWithContentDescription(SETTINGS_LAYER).assertIsDisplayed()
        // schließen und erneut: die zuletzt gewählte Kategorie
        c.openSettings(SettingsPage.SECURITY); c.closeSettings(); waitForIdle()
        input.requestFocus()
        input.performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.Comma); keyUp(Key.CtrlLeft) }
        waitForIdle()
        assertEquals(SettingsPage.SECURITY, c.settings.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun navigationScrollsInLowWindowWithoutStealingContentScroll() = runDesktopComposeUiTest(width = 1360, height = 520) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openSettings(SettingsPage.AGENT_ROLES); waitForIdle()
        val last = SETTINGS_NAV_PREFIX + "System-Check"
        onNodeWithContentDescription(last).assertIsNotDisplayed()
        // Inhalt scrollt selbst (nicht das Menü)
        onNodeWithContentDescription("✎ Projekt: 0/40 Fakten").performScrollTo().assertIsDisplayed()
        // unterster Menüpunkt ist erreichbar und anklickbar
        onNodeWithContentDescription(last).performScrollTo().assertIsDisplayed().performClick(); waitForIdle()
        assertEquals(SettingsPage.SYSTEM_DOCTOR, c.settings.value)
    }

    /** Menüpunkte zeigen ihren Text selbst – beim Überfahren erscheint keine Blase, die ihn wiederholt. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun navigationItemsHaveNoRedundantTooltip() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openSettings(SettingsPage.MODELS); waitForIdle()
        val item = onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Klone")
        item.performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(1500); waitForIdle()
        onNodeWithText("Klone – ", substring = true, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("Klone, LAN, Team-Secret, Setup", useUnmergedTree = true).assertExists()
    }
}
