package app.claudia

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.claudia.core.Config
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.DISCLAIMER_ACCEPT
import app.claudia.ui.StartDisclaimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class BannerTest {
    @get:Rule val tmp = TemporaryFolder()

    /** SHA-256 des vorgegebenen Banners (8 Zeilen, 750 Byte UTF-8) – schützt vor versehentlichen Änderungen. */
    private val sha = "b096391bf1ae11ef884aa79038d95cf6d0f0e7b6b666cf3645c6b4b851fcb9e3"
    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    @Test fun bannerIsExact() {
        assertEquals(sha, sha256(Banner.TEXT))
        assertEquals(750, Banner.TEXT.toByteArray(Charsets.UTF_8).size)
        val lines = Banner.TEXT.removeSuffix("\n").split("\n")
        assertEquals(8, lines.size)
        assertEquals("   ({[cCC©🄯c]}) |lL1|  L/a^∆^a\\       |uU|   |Uu|  |dDÐÞ)    (¡i!)        L/a^∆^a\\", lines.first())
        assertEquals("   ({[©🄯©🄯©c]}) |lL1⌊L_L=-|     @@AaL\\ (uUµ_µUu)   |dDÐÞ)    |i!¡| L/aA@@@@@    @@@@@AaL\\", lines.last())
    }

    @Test fun readmeShowsTheSameBanner() {
        val readme = File("README.md").readText()
        val block = readme.substringAfter("```text\n").substringBefore("```")
        assertEquals(Banner.TEXT, block)
    }

    @Test fun helpAndVersionStartWithBanner() {
        val help = Banner.help()
        assertTrue(help.startsWith(Banner.TEXT))
        listOf("--help", "--version", "--selftest", "47920", Banner.DISCLAIMER).forEach { assertTrue(it, help.contains(it)) }
        assertEquals(Banner.TEXT + "\nCLAUDiA ${AppVersion.NAME}\n", Banner.version())
        assertTrue(Banner.startText().startsWith(Banner.TEXT) && Banner.startText().contains(Banner.DISCLAIMER))
    }

    @Test fun disclaimerAcceptedOnceAndForever() {
        val c = Config(tmp.newFolder("cfg"))
        assertFalse(c.disclaimerAccepted)
        c.disclaimerAccepted = true
        assertTrue(Config(c.dir).disclaimerAccepted)            // dauerhaft gespeichert
        c["disclaimer_accepted"] = "0.0"
        assertTrue(c.disclaimerAccepted)                        // auch nach Versionswechsel nicht erneut
    }

    @Test fun disclaimerTextCoversResponsibility() {
        listOf("eigene Verantwortung", "kritisch prüfen", "Shell-Befehle", "freigeben", "Keine Gewährleistung")
            .forEach { assertTrue(it, Banner.DISCLAIMER.contains(it)) }
    }

    @Test fun startDisclaimerShowsBannerAndAccepts() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        var accepted = false
        setContent { ClaudiaTheme(true) { StartDisclaimer(onAccept = { accepted = true }, onQuit = {}) } }
        onNodeWithText(Banner.TEXT.trimEnd('\n')).assertExists()
        onNodeWithText(Banner.DISCLAIMER).assertExists()
        onNodeWithText(DISCLAIMER_ACCEPT).performClick()
        waitForIdle()
        assertTrue(accepted)
    }
}
