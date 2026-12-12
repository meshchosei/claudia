package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.core.UpdateCheck
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.CONFIRM_ALLOW
import app.claudia.ui.CONFIRM_BUTTONS
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.UPDATE_DISMISS
import app.claudia.ui.UPDATE_HINT
import app.claudia.ui.UPDATE_OPEN
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Leise Update-Prüfung, breite .deb-Abhängigkeiten und der Freigabe-Dialog mit langen Befehlen. */
class UpdateAndPackagingTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private fun release(tag: String, draft: Boolean = false, pre: Boolean = false) = JSONObject().put("tag_name", tag).put("name", "CLAUDiA $tag")
        .put("html_url", "https://github.com/meshchosei/claudia/releases/tag/$tag").put("draft", draft).put("prerelease", pre).toString()

    @Test fun versionComparison() {
        assertTrue(UpdateCheck.newer("0.3", "0.2")); assertTrue(UpdateCheck.newer("v0.2.1", "0.2")); assertTrue(UpdateCheck.newer("0.10", "0.9"))
        assertTrue(UpdateCheck.newer("1.0", "0.99.9")); assertTrue(UpdateCheck.newer("0.3", "0.3-rc1"))
        assertFalse(UpdateCheck.newer("0.2", "0.2")); assertFalse(UpdateCheck.newer("0.2.0", "0.2")); assertFalse(UpdateCheck.newer("0.1", "0.2"))
        assertFalse(UpdateCheck.newer("0.3-rc1", "0.3")); assertFalse(UpdateCheck.newer("nightly", "0.2")); assertFalse(UpdateCheck.newer("0.3", "kaputt"))
    }

    @Test fun parseAndCheckStayQuietOnEverythingButANewerRelease() {
        assertEquals("0.3", UpdateCheck.parse(release("v0.3"))!!.version)
        assertNull(UpdateCheck.parse(release("v0.9", draft = true))); assertNull(UpdateCheck.parse(release("v0.9", pre = true)))
        assertNull(UpdateCheck.parse("""{"tag_name":"v1","html_url":"http://unsicher"}""")); assertNull(UpdateCheck.parse("<html>"))
        val url = UpdateCheck.DEFAULT_URL
        assertEquals("https://api.github.com/repos/meshchosei/claudia/releases/latest", url)
        fun check(r: HttpResult?) = UpdateCheck.check(FakeHttp(if (r == null) emptyMap() else mapOf(url to r)), url, "0.2")
        assertEquals("https://github.com/meshchosei/claudia/releases/tag/v0.3", check(HttpResult(200, release("v0.3")))!!.url)
        assertNull(check(HttpResult(200, release("v0.2"))))                      // gleiche Version
        assertNull(check(HttpResult(200, release("v0.1"))))
        assertNull(check(null))                                                  // offline
        assertNull(check(HttpResult(403, """{"message":"API rate limit exceeded"}""")))
        assertNull(check(HttpResult(404, "Not Found")))
        assertNull(check(HttpResult(200, "kein json")))
        // Netzwerkfehler (Exception) bleibt still; Timeout 4 s und GitHub-Header
        val seen = mutableListOf<Pair<Long, Map<String, String>>>()
        val throwing = object : Http {
            override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? { seen += timeoutMs to headers; throw java.io.IOException("Netz weg") }
            override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = null
        }
        assertNull(UpdateCheck.check(throwing, url, "0.2"))
        assertEquals(4000L, seen.single().first); assertEquals("application/vnd.github+json", seen.single().second["Accept"])
        // URL konfigurierbar, nur https, „off“ schaltet ab
        val cfg = Config(tmp.newFolder())
        assertEquals(url, UpdateCheck.url(cfg))
        cfg["update_url"] = "https://example.org/api/latest"; assertEquals("https://example.org/api/latest", UpdateCheck.url(cfg))
        cfg["update_url"] = "off"; assertNull(UpdateCheck.url(cfg))
        cfg["update_url"] = "http://example.org/x"; assertNull(UpdateCheck.url(cfg))
    }

    private fun claudia(http: Http): Claudia {
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun quietHintOnlyForNewerVersion() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val same = claudia(FakeHttp(mapOf(UpdateCheck.DEFAULT_URL to HttpResult(200, release("v0.2")))))
        runBlocking { same.checkForUpdate("0.2")!!.join() }
        assertNull(same.update.value)
        val offline = claudia(FakeHttp())
        runBlocking { offline.checkForUpdate("0.2")!!.join() }
        assertNull(offline.update.value)
        val c = claudia(FakeHttp(mapOf(UpdateCheck.DEFAULT_URL to HttpResult(200, release("v0.3")))))
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(UPDATE_HINT).assertDoesNotExist()
        runBlocking { c.checkForUpdate("0.2")!!.join() }
        waitForIdle()
        onNodeWithContentDescription(UPDATE_HINT).assertIsDisplayed()
        onNodeWithText("Neue Version 0.3 verfügbar", substring = true).assertIsDisplayed()
        onNodeWithContentDescription(UPDATE_OPEN).assertIsDisplayed()
        onNodeWithContentDescription(UPDATE_DISMISS).performClick(); waitForIdle()
        onNodeWithContentDescription(UPDATE_HINT).assertDoesNotExist()
    }

    @Test fun debDependsAreBroadlyCompatible() {
        val gradle = File("build.gradle.kts").readText()
        val depends = Regex("""val debDepends = "([^"]+)"""").find(gradle)!!.groupValues[1].split(",").map { it.trim() }
        assertEquals(listOf("libc6 (>= 2.31)", "libx11-6", "libxext6", "libxrender1", "libxtst6", "libxi6", "libfreetype6", "libfontconfig1", "libgl1", "xdg-utils"), depends)
        // keine System-Java-Pakete, keine t64-/Debian-only-Namen
        depends.forEach { d -> assertFalse(d, Regex("""(?i)openjdk|jre|java|t64|libjpeg62-turbo""").containsMatchIn(d)) }
        assertTrue(gradle.contains("(Depends|Recommends|Pre-Depends|License)"))                // jpackages Liste wird ersetzt
        // fertiges Paket (falls gebaut): genau diese Depends-Zeile
        val deb = File("build/compose/binaries/main/deb/claudia_${AppVersion.NAME}_amd64.deb")
        val dpkg = listOf("/usr/bin/dpkg-deb", "/bin/dpkg-deb").any { File(it).canExecute() }
        assumeTrue(deb.isFile && dpkg)
        val out = ProcessBuilder("dpkg-deb", "-f", deb.path, "Depends").redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
        assertEquals(depends.joinToString(", "), out)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun longCommandNeverPushesAllowOutOfTheDialog() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia(FakeHttp())
        c.setAutoAllowHome(false)                                                // Freigabe „für diese Aufgabe“ möglich
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val long = "python3 tools/" + "sehr_langer_dateiname_".repeat(20) + ".py && cd build && " + "x".repeat(300)
        c.scope.launch { c.agent.execute("run_shell", JSONObject().put("command", long)) }
        runBlocking { repeat(100) { if (c.pending.value == null) delay(20) } }
        assertNotNull(c.pending.value); assertTrue(c.pending.value!!.first.grantable)
        waitForIdle()
        val row = onNodeWithContentDescription(CONFIRM_BUTTONS).getBoundsInRoot()
        val allow = onNodeWithContentDescription(CONFIRM_ALLOW).assertIsDisplayed().getBoundsInRoot()
        val grant = onNodeWithText("Für diese Aufgabe erlauben").getBoundsInRoot()
        assertTrue("Erlauben im Dialog: $allow in $row", allow.right <= row.right + 1.dp && allow.left >= grant.right && allow.right - allow.left > 40.dp)
        assertTrue("Dialog im Fenster", row.right <= 1360.dp)
        onNodeWithContentDescription(CONFIRM_ALLOW).performClick()
        runBlocking { repeat(100) { if (c.pending.value != null) delay(20) } }
        assertNull(c.pending.value)
    }
}
