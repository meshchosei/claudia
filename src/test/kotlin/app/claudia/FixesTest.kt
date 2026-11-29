package app.claudia

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.BauhausDark
import app.claudia.ui.BauhausLight
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.onColor
import app.claudia.workspace.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Regressionstests: Kontrast im Dunkelmodus, Standard-Arbeitsordner, OpenRouter-Key aus ANTHROPIC_AUTH_TOKEN. */
class FixesTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private fun contrast(a: Color, b: Color): Double {
        val (l1, l2) = listOf(a.luminance() + 0.05, b.luminance() + 0.05).sortedDescending()
        return l1.toDouble() / l2
    }

    @Test fun defaultTextColorIsReadableInDark() = checkTheme(true)
    @Test fun defaultTextColorIsReadableInLight() = checkTheme(false)

    private fun checkTheme(dark: Boolean) {
        run {
            var content = Color.Unspecified; var bg = Color.Unspecified; var surface = Color.Unspecified
            rule.setContent { ClaudiaTheme(dark) { content = LocalContentColor.current; bg = MaterialTheme.colorScheme.background; surface = MaterialTheme.colorScheme.surface } }
            rule.waitForIdle()
            // vorher: LocalContentColor = Schwarz → schwarze Schrift auf dunklem Grund
            assertEquals(if (dark) BauhausDark.ink else BauhausLight.ink, content)
            assertTrue("dark=$dark Hintergrund", contrast(content, bg) >= 7.0)
            assertTrue("dark=$dark Fläche", contrast(content, surface) >= 7.0)
        }
    }

    @Test fun headerTextAlwaysMeetsWcagAA() {
        for (b in listOf(BauhausLight, BauhausDark))
            for (bg in listOf(b.blue, b.red, b.yellow, b.green, Color(0xFF5E5A52), Color(0xFF141414)))
                assertTrue("${bg.value.toString(16)}: ${contrast(onColor(bg), bg)}", contrast(onColor(bg), bg) >= 4.5)
        assertEquals(Color(0xFF141414), onColor(BauhausDark.blue))   // helles Blau im Dunkelmodus → schwarze Schrift
        assertEquals(Color.White, onColor(BauhausLight.blue))
    }

    @Test fun menuStartUsesHomeInsteadOfRoot() {
        val home = tmp.newFolder("home"); val proj = tmp.newFolder("proj"); val last = tmp.newFolder("zuletzt")
        assertEquals(home, Workspace.initial(File("/"), null, home))
        assertEquals(home, Workspace.initial(home, null, home))
        assertEquals(last, Workspace.initial(File("/"), last.path, home))
        assertEquals(last, Workspace.initial(home, last.path, home))
        assertEquals(home, Workspace.initial(File("/"), File(tmp.root, "weg").path, home))   // gespeicherter Ordner gelöscht
        assertEquals(proj, Workspace.initial(proj, last.path, home))                         // im Projekt gestartet
    }

    @Test fun openRouterKeyFromAnthropicAuthTokenAlias() {
        val k = "sk-or-v1-" + "ab12".repeat(16)                       // erfundener Schlüssel, Format wie OpenRouter
        val home = tmp.newFolder("h")
        // wie in der echten ~/.bashrc: Alias für Claude Code über OpenRouter, Präfix versehentlich doppelt
        File(home, ".bashrc").writeText("alias ll='ls -l'\nalias claude-or=\"ANTHROPIC_BASE_URL=https://openrouter.ai/api ANTHROPIC_AUTH_TOKEN=sk-or-v1-$k=\\\"\\\" claude\"\n")
        assertEquals(k, LlmDiscovery(FakeHttp(), home, env = emptyMap()).openRouterKey())
        assertEquals(k, LlmDiscovery.openRouterToken("export ANTHROPIC_AUTH_TOKEN=$k"))
        assertNull(LlmDiscovery.openRouterToken("# alias x=\"ANTHROPIC_AUTH_TOKEN=$k\""))       // auskommentiert
        assertNull(LlmDiscovery.openRouterToken("ANTHROPIC_AUTH_TOKEN=sk-ant-api03-xyz"))       // kein OpenRouter-Key
        // aus der Umgebung
        assertEquals(k, LlmDiscovery(FakeHttp(), tmp.newFolder("leer"), env = mapOf("ANTHROPIC_AUTH_TOKEN" to k)).openRouterKey())
        // OPENROUTER_API_KEY hat Vorrang
        val other = "sk-or-v1-" + "cd34".repeat(16)
        File(home, ".bashrc").appendText("export OPENROUTER_API_KEY=$other\n")
        assertEquals(other, LlmDiscovery(FakeHttp(), home, env = emptyMap()).openRouterKey())
    }
}
