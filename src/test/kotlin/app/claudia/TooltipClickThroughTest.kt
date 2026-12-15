package app.claudia

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import app.claudia.ui.TIP_TIMEOUT_MS
import app.claudia.ui.Tip
import org.junit.Assert.assertEquals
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

    /** Die Blase verschwindet sofort bei Maus-Exit, Klick, Scrollen und Fokusverlust und spätestens nach dem Timeout. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun bubbleDisappearsReliably() = runDesktopComposeUiTest(width = 400, height = 300) {
        var focused by mutableStateOf(true)
        var clicks = 0
        var short by mutableStateOf(false)
        setContent {
            val window = object : WindowInfo { override val isWindowFocused get() = focused }
            CompositionLocalProvider(LocalWindowInfo provides window) {
                ClaudiaTheme(false) {
                    Box(Modifier.padding(80.dp)) {
                        Tip("Hinweis", timeoutMillis = if (short) 300L else TIP_TIMEOUT_MS) { Box(Modifier.size(40.dp).semantics { contentDescription = "Ziel" }.clickable { clicks++ }) }
                    }
                }
            }
        }
        val target = onNodeWithContentDescription("Ziel")
        fun bubbles() = onAllNodesWithText("Hinweis", useUnmergedTree = true).fetchSemanticsNodes().size
        fun hover() {
            target.performMouseInput { moveTo(Offset(-40f, -40f)); moveTo(center) }
            mainClock.advanceTimeBy(1000); waitForIdle()
            assertEquals("Blase erscheint", 1, bubbles())
        }
        fun gone(why: String) { mainClock.advanceTimeBy(50); waitForIdle(); assertEquals(why, 0, bubbles()) }

        hover(); target.performMouseInput { exit() }; gone("Maus-Exit")
        hover(); target.performMouseInput { press(); release() }; gone("Klick")
        assertEquals("Klick erreicht das Element", 1, clicks)
        target.performMouseInput { moveBy(Offset(2f, 2f)) }; mainClock.advanceTimeBy(1000); waitForIdle()
        assertEquals("nach dem Klick bleibt sie weg", 0, bubbles())
        hover(); target.performMouseInput { scroll(1f) }; gone("Scrollen")
        hover(); focused = false; gone("Fokusverlust")
        focused = true; waitForIdle()
        // Standzeit läuft in echter Zeit ab
        short = true; waitForIdle()
        hover(); waitUntil(5_000) { bubbles() == 0 }
    }
}
