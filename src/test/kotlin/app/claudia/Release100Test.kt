package app.claudia

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FOLDER_BUTTON
import app.claudia.ui.LAYOUT_PREFIX
import app.claudia.ui.SIDE_CARDS
import app.claudia.ui.SIDE_RAIL
import app.claudia.ui.SIDE_TOGGLE
import app.claudia.ui.STAGE
import app.claudia.ui.TOP_BAR_ACCENT
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v1.0.0: Layout-Symbole an der Seitenleiste, Lizenz GPL-3.0. */
@OptIn(ExperimentalTestApi::class)
class Release100Test {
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
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private val layouts = PaneLayout.entries.map { LAYOUT_PREFIX + it.label }

    @Test fun versionIs100() {
        assertEquals("1.0.0", AppVersion.NAME)
        assertEquals("# CLAUDiA v1.0.0", File("README.md").readLines().first())
    }

    @Test fun layoutIconsSitBesideTheToggleWhenOpen() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        fun bounds(id: String): Rect = onNodeWithContentDescription(id).fetchSemanticsNode().boundsInRoot
        val toggle = bounds(SIDE_TOGGLE)
        val icons = layouts.map(::bounds)
        icons.forEach { assertEquals("gleiche Zeile", toggle.center.y, it.center.y, 1f) }
        (icons + toggle).zipWithNext().forEach { (a, b) -> assertTrue("nebeneinander", b.left >= a.right) }
        assertTrue("direkt neben dem Schalter", toggle.left - icons.last().right <= 16f)
        // nicht mehr in der Kopfleiste, sondern über den Karten der Seitenleiste
        icons.forEach { assertTrue(it.top >= bounds(TOP_BAR_ACCENT).bottom && it.bottom <= bounds(SIDE_CARDS).top + 1f) }
        assertTrue(icons.first().left >= bounds(SIDE_CARDS).left)
    }

    @Test fun layoutIconsStackUnderFolderWhenCollapsed() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        c.stage.toggleSide()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        fun bounds(id: String): Rect = onNodeWithContentDescription(id).fetchSemanticsNode().boundsInRoot
        val rail = bounds(SIDE_RAIL)
        val stacked = (listOf(SIDE_TOGGLE, FOLDER_BUTTON) + layouts).map(::bounds)
        stacked.zipWithNext().forEach { (a, b) -> assertTrue("untereinander", b.top >= a.bottom) }
        stacked.forEach { assertTrue(it.left >= rail.left && it.right <= rail.right) }
        layouts.forEach { assertEquals(1, onAllNodesWithContentDescription(it).fetchSemanticsNodes().size) }
        // die Symbole schalten auch hier um
        onNodeWithContentDescription(LAYOUT_PREFIX + "2×2").performClick(); waitForIdle()
        onNodeWithContentDescription(STAGE + "2×2").assertExists()
        onNodeWithContentDescription(LAYOUT_PREFIX + "2×2").assertIsSelected()
    }

    @Test fun licenseIsGpl3Everywhere() {
        val license = File("LICENSE").readText()
        assertTrue(license.contains("Copyleft 🄯 2026 AHGH") && license.contains("SPDX-License-Identifier: GPL-3.0-only"))
        assertTrue(license.contains("GNU GENERAL PUBLIC LICENSE") && license.contains("Version 3, 29 June 2007"))
        listOf("build.gradle.kts", "README.md", "HANDBUCH.md", "docs/index.html", "src/main/kotlin/app/claudia/StarterPack.kt",
            "src/main/kotlin/app/claudia/i18n/I18n.kt", "src/main/kotlin/app/claudia/ui/App.kt").forEach {
            assertTrue("$it nennt GPL-3.0 nicht", File(it).readText().contains("GPL-3.0"))
        }
        assertTrue("MIT in den Paket-Metadaten", !File("build.gradle.kts").readText().contains("License: MIT"))
    }
}
