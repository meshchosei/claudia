package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.ABOUT_BUTTON
import app.claudia.ui.ABOUT_THIRD_PARTY
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.LICENSES_DIALOG
import app.claudia.ui.ABOUT_PRIVACY
import app.claudia.ui.PRIVACY_DIALOG
import app.claudia.ui.DISCLAIMER_PRIVACY
import app.claudia.ui.privacyText
import app.claudia.ui.StartDisclaimer
import app.claudia.ui.bundledLicense
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Lizenz-Dokumentation für die Veröffentlichung: LICENSE (GPL-3.0), THIRD-PARTY-LICENSES.md, in App und allen Paketen. */
class LicensesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun licenseFilesAreCompleteAndShipped() {
        val gpl = File("LICENSE").readText()
        assertTrue(gpl.startsWith("Copyright: Copyleft 🄯 2026 AHGH\n\n"))
        listOf("GNU GENERAL PUBLIC LICENSE", "Version 3, 29 June 2007", "13. Use with the GNU Affero General Public License.",
            "15. Disclaimer of Warranty.", "END OF TERMS AND CONDITIONS").forEach { assertTrue("fehlt: $it", gpl.contains(it)) }
        val tp = File("THIRD-PARTY-LICENSES.md").readText()
        listOf("Kotlin Standard Library", "Compose Multiplatform", "Skiko", "kotlinx.coroutines", "kotlinx-datetime", "atomicfu", "AndroidX",
            "Material Design Icons", "org.json", "Apache License 2.0", "BSD-3-Clause", "Public Domain", "OpenJDK", "GPLv2+CE", "Classpath Exception",
            "runtime/legal/", "21.0.13", "1.6.11", "0.8.4", "1.8.1", "1.9.24").forEach { assertTrue("fehlt: $it", tp.contains(it)) }
        assertTrue("Serialization ehrlich als nicht verwendet markiert", tp.contains("Kotlinx Serialization wird **nicht** verwendet"))
        // jede ausgelieferte Bibliothek ist aufgeführt
        val shipped = listOf("kotlin-stdlib", "compose", "skiko", "kotlinx-coroutines", "kotlinx-datetime", "atomicfu", "annotations", "json")
        shipped.forEach { assertTrue(it, tp.contains(it, ignoreCase = true)) }
        // in der App eingebettet (Über-Dialog) und in allen Paketen
        assertNotNull(bundledLicense("THIRD-PARTY-LICENSES.md")); assertNotNull(bundledLicense("LICENSE"))
        val g = File("build.gradle.kts").readText()
        assertTrue(g.contains("""file("THIRD-PARTY-LICENSES.md")""") && g.contains("usr/share/doc/\$pkgName/\$n") && g.contains("usr/share/doc/claudia-headless/\$n"))
        assertTrue(Regex("""include\("LICENSE", "THIRD-PARTY-LICENSES.md"""").findAll(g).count() >= 2)
        assertTrue(File("build-release.sh").readText().contains("LICENSE THIRD-PARTY-LICENSES.md"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aboutDialogLinksThirdPartyLicenses() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) })
        try {
            setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
            waitForIdle()
            onNodeWithContentDescription(ABOUT_BUTTON).performClick(); waitForIdle()
            onNodeWithText("Lizenz: GPL-3.0 (Open Source)").assertExists()
            onNodeWithText("Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE", useUnmergedTree = true).assertExists()
            // zwei ruhige Zeilen im Sekundärgrau, untereinander, kein Link-Blau
            val mit = onNodeWithText("Lizenz: GPL-3.0 (Open Source)", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val tp = onNodeWithText("Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("$mit / $tp", tp.top >= mit.bottom - 1 && kotlin.math.abs(tp.left - mit.left) < 1f)
            val src = File("src/main/kotlin/app/claudia/ui/App.kt").readText()
            val block = src.substringAfter("ABOUT_LICENSE_BLOCK }").substringBefore("REPO_URL, fontSize")
            org.junit.Assert.assertFalse("kein Link-Blau", block.contains("b.blue")); org.junit.Assert.assertTrue(block.contains("color = b.muted"))
            onNodeWithContentDescription(ABOUT_THIRD_PARTY).performClick(); waitForIdle()
            onNodeWithContentDescription(LICENSES_DIALOG).assertExists()
            onNodeWithText("Drittanbieter-Lizenzen / Third-party licenses", useUnmergedTree = true).assertExists()
            checkDocScrollbar(LICENSES_DIALOG, "Drittanbieter-Lizenzen / Third-party licenses")
            assertFalse(onAllNodes(androidx.compose.ui.test.hasText("Skiko", substring = true)).fetchSemanticsNodes().isEmpty())
        } finally { c.shutdown() }
    }

    /** Datenschutzerklärung DE/EN: ehrlich gegenüber dem Code, verlinkt, eingebettet und in allen Paketen. */
    @Test fun privacyPolicyMatchesTheCodeAndIsShipped() {
        val de = File("DATENSCHUTZ.md").readText(); val en = File("PRIVACY.md").readText()
        listOf(de, en).forEach { t ->
            // genau die Adressen, die der Code verwendet
            listOf(app.claudia.core.UpdateCheck.DEFAULT_URL.removePrefix("https://"), "raw.githubusercontent.com", "open-free-llm-api/awesome-freellm-apis",
                "mnfst/awesome-free-llm-apis", "~/.config/claudia/", "~/.local/share/claudia/history/", ".claudia/", "/var/lib/claudia-headless/",
                "Ollama", "LM Studio", "llama.cpp", "update_url=off", "429", "47930", "meshchosei", "--no-auth")
                .forEach { assertTrue("fehlt: $it", t.contains(it)) }
            assertTrue(t.contains(app.claudia.llm.CatalogSources.STATUS_URL.substringAfter("githubusercontent.com/").substringBefore("/main")))
            assertTrue(t.contains(app.claudia.llm.CatalogSources.MNFST_DATA_URL.substringAfter("githubusercontent.com/").substringBefore("/main")))
            assertTrue(t.contains("UDP"))
        }
        assertTrue(de.contains("keine Telemetrie") && en.contains("no telemetry"))
        // Serverstandorte der KI-Modelle, lokale Ausnahme und Kanal-Nachrichten
        listOf("**USA**", "**China**", "**Europa**", "Matrix", "KI-Auto-Antwort", "Lemonade", "Einwilligung").forEach { assertTrue("fehlt: $it", de.contains(it)) }
        listOf("**USA**", "**China**", "**Europe**", "Matrix", "AI auto-reply", "Lemonade", "consent").forEach { assertTrue("missing: $it", en.contains(it)) }
        assertTrue(de.contains("Online-Modell vor") && en.contains("preselects an online model"))           // ehrlich: Vorauswahl ohne lokales Modell
        assertEquals("update_url=off schaltet die Prüfung ab", null, app.claudia.core.UpdateCheck.url(Config(tmp.newFolder()).also { it["update_url"] = "off" }))
        assertTrue(app.claudia.core.UpdateCheck.DEFAULT_URL == "https://api.github.com/repos/meshchosei/claudia/releases/latest")
        val readme = File("README.md").readText()
        assertTrue(readme.contains("[`DATENSCHUTZ.md`](DATENSCHUTZ.md)") && readme.contains("[`PRIVACY.md`](PRIVACY.md)"))
        // eingebettet und in allen Paketen
        assertTrue(privacyText()!!.startsWith("# Datenschutz"))
        app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.EN
        try { assertTrue(privacyText()!!.startsWith("# Privacy")) } finally { app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.DE }
        val g = File("build.gradle.kts").readText()
        assertTrue(Regex("""include\("LICENSE", "THIRD-PARTY-LICENSES.md", "DATENSCHUTZ.md", "PRIVACY.md"\)""").findAll(g).count() >= 2)
        assertTrue(g.contains("""file("DATENSCHUTZ.md")""") && g.contains("""file("PRIVACY.md")"""))
        assertTrue(File("build-release.sh").readText().contains("DATENSCHUTZ.md PRIVACY.md"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aboutAndDisclaimerOpenPrivacyInfo() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) })
        try {
            var disclaimer by androidx.compose.runtime.mutableStateOf(false)
            setContent { ClaudiaTheme(false) { if (disclaimer) StartDisclaimer({}, {}) else ClaudiaApp(c, "LIGHT", {}, { null }) } }
            waitForIdle()
            onNodeWithContentDescription(ABOUT_BUTTON).performClick(); waitForIdle()
            // Lizenz (2 Zeilen) + Datenschutz, alle ruhig untereinander
            val mit = onNodeWithText("Lizenz: GPL-3.0 (Open Source)", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val tp = onNodeWithText("Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val pv = onNodeWithText("Datenschutz: keine Telemetrie · Cloud-Modelle senden Daten", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(mit.bottom <= tp.top + 1 && tp.bottom <= pv.top + 1)
            onNodeWithContentDescription(ABOUT_PRIVACY).performClick(); waitForIdle()
            onNodeWithContentDescription(PRIVACY_DIALOG).assertExists()
            onNodeWithText("Was lokal gespeichert wird", useUnmergedTree = true).assertExists()
            checkDocScrollbar(PRIVACY_DIALOG, "KI-Modelle: Serverstandorte und Datenverarbeitung")
            onNodeWithText("Schließen", useUnmergedTree = true).performClick(); waitForIdle()
            onNodeWithContentDescription(PRIVACY_DIALOG).assertDoesNotExist()
            // Disclaimer beim Erststart verlinkt ebenfalls
            disclaimer = true; waitForIdle()
            onNodeWithContentDescription(DISCLAIMER_PRIVACY).performClick(); waitForIdle()
            onNodeWithContentDescription(PRIVACY_DIALOG).assertExists()
        } finally { c.shutdown() }
    }

    /** Schlanke Bildlaufleiste wie in Chat, Einstellungen und Handbuch rechts neben dem Text; Ziehen nach unten scrollt den Inhalt. */
    @OptIn(ExperimentalTestApi::class)
    private fun androidx.compose.ui.test.ComposeUiTest.checkDocScrollbar(dialog: String, anchorText: String) {
        val bar = onNodeWithContentDescription(dialog + app.claudia.ui.DOC_SCROLLBAR, useUnmergedTree = true).assertExists()
        val r = bar.fetchSemanticsNode().boundsInRoot
        val anchor = onNodeWithText(anchorText, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val box = onNodeWithContentDescription(dialog).fetchSemanticsNode().boundsInRoot
        assertTrue("schlank wie die übrigen Leisten (4 dp), hoch: $r", kotlin.math.abs(r.width - 4f) < 0.5f && r.height >= 200f)
        // identischer Stil im Quelltext: dieselbe bauhausScrollbarStyle(), kein Sonderstil, keine eigene Schiene
        val src = File("src/main/kotlin/app/claudia/ui/App.kt").readText()
        val dlg = src.substringAfter("private fun DocInfoDialog(").substringBefore("confirmButton")
        assertTrue(dlg.contains("style = bauhausScrollbarStyle()")); assertFalse(src.contains("docScrollbarStyle")); assertFalse(dlg.contains("b.line.copy"))
        assertTrue("rechts neben dem Text: $r / $anchor", r.left >= anchor.right - 1f && r.right <= box.right && box.right - r.right < 60f)
        // Griff deutlich sichtbar: Pixel in der Balkenmitte oben unterscheidet sich vom Dialoghintergrund links daneben
        val px = onNodeWithContentDescription(dialog).captureToImage().toPixelMap()
        val gx = ((r.left + r.right) / 2 - box.left).toInt(); val gy = (r.top - box.top + 6).toInt()
        assertTrue("Griff sichtbar", px[gx, gy] != px[(r.left - box.left - 14).toInt(), gy])
        // Ziehen am Balken scrollt
        val top0 = anchor.top
        bar.performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width / 2f, 8f)); press(); moveBy(androidx.compose.ui.geometry.Offset(0f, 150f)); release() }
        waitForIdle()
        val top1 = onNodeWithText(anchorText, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue("Ziehen scrollt: $top0 → $top1", top1 < top0 - 50f)
    }
}
