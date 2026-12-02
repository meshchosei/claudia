package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.DISCLAIMER_VERSION_KEY
import app.claudia.core.HttpResult
import app.claudia.core.UpdateCheck
import app.claudia.core.UpdateCheck.Status
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.ABOUT_BUTTON
import app.claudia.ui.ABOUT_CHECK
import app.claudia.ui.ABOUT_DIALOG
import app.claudia.ui.ABOUT_DISCLAIMER
import app.claudia.ui.ABOUT_REPO
import app.claudia.ui.ABOUT_STATUS
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.DISCLAIMER_ACCEPT
import app.claudia.ui.DISCLAIMER_CARD
import app.claudia.ui.DISCLAIMER_CLOSE
import app.claudia.ui.DISCLAIMER_POINTS
import app.claudia.ui.REPO_URL
import app.claudia.ui.StartDisclaimer
import app.claudia.ui.UPDATE_OPEN
import app.claudia.ui.updateStatusText
import kotlinx.coroutines.runBlocking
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
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage

/** Erste öffentliche Version v0.5: Versionsnummer überall, einmaliger Erststart-Splash, „Über“ mit Update-Prüfung. */
class ReleaseV05Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private fun release(tag: String, draft: Boolean = false, pre: Boolean = false) = JSONObject().put("tag_name", tag)
        .put("html_url", "https://github.com/meshchosei/claudia/releases/tag/$tag").put("draft", draft).put("prerelease", pre).toString()

    @Test fun versionIs05Everywhere() {
        assertEquals("0.5", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.5\""))
        assertEquals(Banner.TEXT + "\nCLAUDiA 0.5\n", Banner.version())
        assertTrue(Banner.help().contains("CLAUDiA 0.5 –"))
        assertEquals("CLAUDiA 0.5\n", Banner.quiet())                                         // abgesicherte Klone
        assertTrue(app.claudia.tools.FetchUrlTool.USER_AGENT.endsWith("/0.5"))
        assertEquals("# CLAUDiA v0.5", File("README.md").readLines().first())
        assertTrue(File("README.md").readText().contains("claudia_0.5_amd64.deb"))
        assertFalse("keine alte Version mehr", Regex("""claudia_0\.2_amd64|CLAUDiA v0\.2|`CLAUDiA 0\.2`""").containsMatchIn(File("README.md").readText() + File("HANDBUCH.md").readText()))
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.5"))
        assertTrue(File("LICENSE").readText().startsWith("MIT License"))
    }

    @Test fun firstStartSplashOnlyUntilAccepted() {
        val c = Config(tmp.newFolder())
        assertTrue("frisch: Splash", needsSplash(c))
        // wer nur den älteren Start-Hinweis (v0.2) bestätigt hat, sieht den neuen Splash einmal
        c["disclaimer_accepted"] = "0.2"
        assertTrue(c.disclaimerAccepted); assertTrue(needsSplash(c))
        c.disclaimerAccepted = true
        assertFalse(needsSplash(c))
        assertEquals("0.5", Config(c.dir).disclaimerAcceptedVersion)
        assertEquals("0.5", Config(c.dir)[DISCLAIMER_VERSION_KEY])
        assertFalse("dauerhaft, auch nach Neustart", needsSplash(Config(c.dir)))
        // auch ein späterer Versionswechsel zeigt ihn nicht erneut
        c[DISCLAIMER_VERSION_KEY] = "0.4"; assertFalse(needsSplash(c))
    }

    @Test fun updateStatusAndVersionComparison() {
        val url = UpdateCheck.DEFAULT_URL
        assertEquals("https://api.github.com/repos/meshchosei/claudia/releases/latest", url)
        // Versionsvergleich
        assertTrue(UpdateCheck.newer("0.6", "0.5")); assertTrue(UpdateCheck.newer("v0.10", "0.5")); assertTrue(UpdateCheck.newer("1.0", "0.5"))
        assertTrue(UpdateCheck.newer("0.5.1", "0.5")); assertTrue(UpdateCheck.newer("0.5", "0.5-rc1"))
        assertFalse(UpdateCheck.newer("0.5", "0.5")); assertFalse(UpdateCheck.newer("0.4.9", "0.5")); assertFalse(UpdateCheck.newer("0.5-rc2", "0.5"))
        assertFalse(UpdateCheck.newer("latest", "0.5"))
        fun st(r: HttpResult?) = UpdateCheck.status(FakeHttp(if (r == null) emptyMap() else mapOf(url to r)), url, "0.5")
        assertEquals(Status.UpToDate("0.5", "0.5"), st(HttpResult(200, release("v0.5"))))
        assertEquals(Status.UpToDate("0.5", "0.4"), st(HttpResult(200, release("v0.4"))))
        val a = st(HttpResult(200, release("v0.6"))) as Status.Available
        assertEquals("0.6", a.release.version); assertEquals("https://github.com/meshchosei/claudia/releases/tag/v0.6", a.release.url)
        assertEquals(Status.UpToDate("0.5", "0.5"), st(HttpResult(200, release("v0.5"))))
        assertTrue("Vorabversion zählt nicht", st(HttpResult(200, release("v0.7", pre = true))) is Status.Unreachable)
        assertTrue(st(null) is Status.Unreachable)                                         // offline
        assertTrue((st(HttpResult(403, "{}")) as Status.Unreachable).reason.contains("Abfragelimit"))
        assertTrue((st(HttpResult(404, "{}")) as Status.Unreachable).reason.contains("404"))
        assertTrue(st(HttpResult(200, "kein json")) is Status.Unreachable)
        assertEquals(Status.Disabled, UpdateCheck.status(FakeHttp(), null, "0.5"))
        // wirft nie, auch wenn die HTTP-Schicht eine Ausnahme liefert
        val throwing = object : app.claudia.core.Http {
            override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = throw java.io.IOException("kaputt")
            override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = null
        }
        assertTrue(UpdateCheck.status(throwing, url, "0.5") is Status.Unreachable)
        // Meldungen
        assertEquals("CLAUDiA v0.5 ist aktuell", updateStatusText(Status.UpToDate("0.5", "0.5")))
        assertTrue(updateStatusText(a).contains("v0.6"))
        // leise Prüfung beim Start nutzt dieselbe Logik
        assertNull(UpdateCheck.check(FakeHttp(mapOf(url to HttpResult(200, release("v0.5")))), url, "0.5"))
        assertEquals("0.6", UpdateCheck.check(FakeHttp(mapOf(url to HttpResult(200, release("v0.6")))), url, "0.5")!!.version)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun splashShowsSignetVersionPointsAndAccepts() = runDesktopComposeUiTest(width = 900, height = 760) {
        var accepted = false; var quit = false
        setContent { ClaudiaTheme(false) { StartDisclaimer(onAccept = { accepted = true }, onQuit = { quit = true }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.Signet.CONTENT_DESCRIPTION).assertExists()
        onNodeWithText("CLAUDiA").assertExists(); onNodeWithText("v0.5").assertExists()
        DISCLAIMER_POINTS.forEach { onNodeWithText(it).assertExists() }
        listOf("Shell-Befehle", "Backups", "Klon-Pakete", "Nutzungsbedingungen").forEach { k -> assertTrue(k, DISCLAIMER_POINTS.any { k in it }) }
        onNodeWithText("Starten").performClick(); waitForIdle()
        assertTrue(accepted); assertFalse(quit)
        assertEquals("Starten", DISCLAIMER_ACCEPT)
        // Englisch
        app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.EN
        try { DISCLAIMER_POINTS.forEach { assertTrue(it, app.claudia.i18n.tr(it) != it) }; assertEquals("Start", app.claudia.i18n.tr(DISCLAIMER_ACCEPT)) }
        finally { app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.DE }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aboutDialogChecksUpdatesAndShowsDisclaimer() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val routes = mutableMapOf(UpdateCheck.DEFAULT_URL to HttpResult(200, release("v0.5")))
        val http = object : app.claudia.core.Http {
            override fun get(url: String, headers: Map<String, String>, timeoutMs: Long) = routes[url]
            override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = null
        }
        val c = Claudia(Config(tmp.newFolder()), http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(ABOUT_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(ABOUT_DIALOG).assertExists()
        onNodeWithText("v0.5 · Linux").assertExists()
        onNodeWithText("Lizenz: MIT (Open Source)").assertExists()
        onNodeWithContentDescription(ABOUT_REPO).assertTextContains(REPO_URL)
        // aktuell
        onNodeWithContentDescription(ABOUT_CHECK).performClick()
        waitUntil(5000) { runCatching { onNodeWithText("CLAUDiA v0.5 ist aktuell").assertExists() }.isSuccess }
        // offline
        routes.clear()
        onNodeWithContentDescription(ABOUT_CHECK).performClick()
        waitUntil(5000) { runCatching { onNodeWithContentDescription(ABOUT_STATUS).assertTextContains("offline", substring = true) }.isSuccess }
        // neuere Version → Hinweis mit Direktlink (auch über dem Gespräch)
        routes[UpdateCheck.DEFAULT_URL] = HttpResult(200, release("v0.6"))
        onNodeWithContentDescription(ABOUT_CHECK).performClick()
        waitUntil(5000) { runCatching { onNodeWithText("Neue Version v0.6 verfügbar (installiert: v0.5)").assertExists() }.isSuccess }
        onNodeWithText("https://github.com/meshchosei/claudia/releases/tag/v0.6 ↗").assertExists()
        assertEquals("0.6", c.update.value?.version)
        // Disclaimer erneut anzeigen und schließen
        onNodeWithContentDescription(ABOUT_DISCLAIMER).performClick(); waitForIdle()
        onNodeWithContentDescription(DISCLAIMER_CARD).assertExists()
        onNodeWithText("Starten").assertDoesNotExist()
        onNodeWithContentDescription(DISCLAIMER_CLOSE).performClick(); waitForIdle()
        onNodeWithContentDescription(ABOUT_DIALOG).assertExists()
        assertEquals("Link im Dialog und Hinweis über dem Gespräch", 2,
            onAllNodes(androidx.compose.ui.test.hasContentDescription(UPDATE_OPEN)).fetchSemanticsNodes().size)
    }
    /** Layout des Start-Hinweises: farbige Kopfzeile mit Balken, zentriertes Branding, Kontur-Knöpfe Beenden (links) · Verstanden & starten (rechts). */
    @OptIn(ExperimentalTestApi::class)
    @Test fun splashLayoutCenteredBrandingAndCalmButtons() = runDesktopComposeUiTest(width = 900, height = 760) {
        setContent { ClaudiaTheme(false) { StartDisclaimer(onAccept = {}, onQuit = {}) } }
        waitForIdle()
        fun box(d: String) = onNodeWithContentDescription(d, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val card = box(DISCLAIMER_CARD)
        val mid = (card.left + card.right) / 2
        // Kopfzeile: Titel in Bauhaus-Rot, links 4-dp-Balken
        onNodeWithContentDescription(app.claudia.ui.CARD_BAR + app.claudia.ui.DISCLAIMER_TITLE).assertExists()
        onNodeWithText("HINWEIS & EIGENVERANTWORTUNG").assertExists()
        // Banner auf dunklem Band über die volle Dialogbreite, darunter ein feiner Trennstrich
        val band = box(app.claudia.ui.DISCLAIMER_BAND); val rule = box(app.claudia.ui.DISCLAIMER_RULE)
        assertTrue("volle Breite: $band / $card", band.left - card.left < 3f && card.right - band.right < 3f)
        assertTrue("Strich direkt darunter", kotlin.math.abs(rule.top - band.bottom) < 2f && rule.height < 3f && rule.width > band.width - 3f)
        val bandPx = onNodeWithContentDescription(app.claudia.ui.DISCLAIMER_BAND, useUnmergedTree = true).captureToImage().toPixelMap()
        assertEquals(app.claudia.ui.BANNER_BAND.value, bandPx[4, 4].copy(alpha = 1f).value)
        // Signet, „CLAUDiA“ und kleiner „v0.5“ nebeneinander in einer Reihe, die Reihe mittig
        val signet = box(app.claudia.ui.Signet.CONTENT_DESCRIPTION)
        val name = onNodeWithText("CLAUDiA").fetchSemanticsNode().boundsInRoot
        val ver = onNodeWithText("v0.5").fetchSemanticsNode().boundsInRoot
        assertTrue("nebeneinander: $signet / $name / $ver", signet.right <= name.left && name.right <= ver.left)
        assertTrue("eine Reihe", kotlin.math.abs(signet.center.y - name.center.y) < 8f && ver.height < name.height)
        listOf(box(app.claudia.ui.DISCLAIMER_BRAND_ROW), box(app.claudia.ui.DISCLAIMER_BANNER), box(app.claudia.ui.DISCLAIMER_STRIPES),
            onNodeWithText("Persönliche KI-Coding- & System-Schwester für Linux").fetchSemanticsNode().boundsInRoot).forEach { r ->
            assertTrue("mittig: $r / $mid", kotlin.math.abs((r.left + r.right) / 2 - mid) < 3f)
        }
        val stripes = box(app.claudia.ui.DISCLAIMER_STRIPES)
        assertTrue("Reihenfolge Band → Signet-Reihe → Striche", band.bottom <= signet.top && signet.bottom <= stripes.top)
        // drei Striche Rot · Gelb · Blau
        val px = onNodeWithContentDescription(app.claudia.ui.DISCLAIMER_STRIPES, useUnmergedTree = true).captureToImage().toPixelMap()
        val third = px.width / 3
        assertEquals(listOf(app.claudia.ui.BauhausLight.red, app.claudia.ui.BauhausLight.yellow, app.claudia.ui.BauhausLight.blue).map { it.value },
            listOf(third / 2, third + third / 2, 2 * third + third / 2).map { px[it, px.height / 2].copy(alpha = 1f).value })
        // Knöpfe: Beenden links, Starten rechts, gleich hoch
        val quit = box(app.claudia.ui.DISCLAIMER_QUIT); val ok = box(app.claudia.ui.DISCLAIMER_ACCEPT_ID)
        assertTrue(quit.right < ok.left); assertTrue(kotlin.math.abs(quit.height - ok.height) < 1f)
        assertTrue("rechtsbündig", card.right - ok.right < 40f)
        app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.EN
        try { assertEquals("NOTICE & OWN RESPONSIBILITY", app.claudia.i18n.tr("HINWEIS & EIGENVERANTWORTUNG")) } finally { app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.DE }
    }
}
