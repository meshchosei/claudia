package app.claudia

import app.claudia.ui.BauhausDark
import app.claudia.ui.BauhausLight
import app.claudia.ui.FILTER_OFF_ALPHA
import app.claudia.ui.filterTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v0.9.26: Filter-Schalter als schlichtes Augen-Symbol ohne Farbfläche; an = Vordergrundfarbe, aus = ausgegraut. */
class Release0926Test {
    @Test fun versionIs0926() {
        assertEquals("0.9.26", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.26\""))
        assertEquals("# CLAUDiA v0.9.26", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.26"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.26\""))
    }

    @Test fun activeUsesForegroundAndInactiveIsDimmed() {
        listOf(BauhausLight, BauhausDark).forEach { b ->
            assertEquals(b.ink, filterTint(b, true))
            assertEquals(b.muted.copy(alpha = FILTER_OFF_ALPHA), filterTint(b, false))
        }
    }
}
