package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.DpRect
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FOLDER_BUTTON
import app.claudia.ui.NEWLINE_TIP
import app.claudia.ui.SIDE_TOGGLE
import app.claudia.ui.TAB_NEW
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Tooltip-Blasen liegen nie auf ihrem Element – auch nicht am Fensterrand (Senden-Button). */
class TooltipClickThroughTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia() = Claudia(Config(tmp.newFolder()), JdkHttp(), object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
    }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
        autoFollowUp = false, instancesDir = tmp.newFolder(), gui = true).also { apps += it }

    private fun overlaps(a: DpRect, b: DpRect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    @OptIn(ExperimentalTestApi::class)
    @Test fun bubblesNeverCoverTheirButton() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val cases = listOf(
            "Senden" to (onNode(hasText("Senden") and hasClickAction()) to hasText(NEWLINE_TIP, substring = true)),
            "Seitenleiste" to (onNodeWithContentDescription(SIDE_TOGGLE) to hasText("Seitenleiste einklappen", substring = true)),
            "Neuer Tab" to (onNodeWithContentDescription(TAB_NEW) to hasText(TAB_NEW, substring = true)),
        )
        for ((name, case) in cases) {
            val (button, tip) = case
            button.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1000); waitForIdle()
            val a = button.getBoundsInRoot()
            val t = onNode(tip, useUnmergedTree = true).getBoundsInRoot()
            assertFalse("$name: Blase $t liegt auf dem Element $a", overlaps(a, t))
            assertTrue("$name: Blase $t ragt aus dem Fenster", t.left.value >= 0 && t.top.value >= 0 && t.right.value <= 1360 && t.bottom.value <= 860)
            button.performMouseInput { exit() }
            waitForIdle()
        }
        // eingeklappte Leiste: die Blase des Aufklapp-Symbols verdeckt das Ordner-Symbol darunter nicht
        val toggle = onNodeWithContentDescription(SIDE_TOGGLE)
        toggle.performClick(); waitForIdle()
        toggle.performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(1000); waitForIdle()
        val tip = onNode(hasText("Seitenleiste ausklappen", substring = true), useUnmergedTree = true).getBoundsInRoot()
        assertFalse("Blase $tip verdeckt das Ordner-Symbol", overlaps(tip, onNodeWithContentDescription(FOLDER_BUTTON).getBoundsInRoot()))
    }
}
