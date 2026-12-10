package app.claudia

import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.Palette
import app.claudia.ui.TIP_OFFSET
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v0.9.33: Tooltips verdecken kleine Bedienelemente (Palettenbalken) nicht mehr. */
class Release0933Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia() = Claudia(Config(tmp.newFolder()), JdkHttp(), object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
    }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
        autoFollowUp = false, instancesDir = tmp.newFolder(), gui = true).also { apps += it }

    @Test fun versionIs0933() {
        assertEquals("0.9.33", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.33\""))
        assertEquals("# CLAUDiA v0.9.33", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.33"))
        val page = File("docs/index.html").readText()
        assertTrue(page.contains("\"softwareVersion\": \"0.9.33\""))
        assertTrue(page.contains("claudia_0.9.33_amd64.deb"))
    }

    /** Die Blase liegt weiter unter dem Zeiger, als ein Palettenbalken hoch ist (8 dp + 2 x 3 dp Rand). */
    @Test fun tooltipOffsetClearsSmallBars() = assertTrue(TIP_OFFSET > 14.dp)

    /** Mit eingeblendetem Hover-Tooltip lässt sich die Palette direkt am Balken umschalten. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun paletteSwitchesWhileTooltipIsVisible() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        var picked: Palette? = null
        val target = Palette.values().first { it != Palette.BAUHAUS }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }, palette = Palette.BAUHAUS, onPalette = { picked = it }) } }
        waitForIdle()
        val bar = onNodeWithContentDescription("Palette ${target.label}")
        bar.performClick(); waitForIdle()
        assertEquals("ohne Tooltip", target, picked)
        picked = null
        bar.performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        bar.performMouseInput { moveTo(center); press(); release() }
        waitForIdle()
        assertEquals(target, picked)
    }
}
