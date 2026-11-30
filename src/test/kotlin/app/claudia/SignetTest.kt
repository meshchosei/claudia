package app.claudia

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import app.claudia.ui.BauhausDark
import app.claudia.ui.BauhausLight
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.Signet
import app.claudia.ui.SignetMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/** Signet (C-Ring + Akzentpunkt) in der Kopfzeile und als App-/Fenster-Icon. */
class SignetTest {
    private fun px(img: BufferedImage, fx: Double, fy: Double) = Color(img.getRGB((fx * img.width).toInt(), (fy * img.height).toInt()), true)
    private fun near(a: Color, b: Color, tol: Int = 24) = abs(a.red - b.red) <= tol && abs(a.green - b.green) <= tol && abs(a.blue - b.blue) <= tol && abs(a.alpha - b.alpha) <= tol

    @Test fun iconIsDarkRoundedWithRingAndAccentDot() {
        val img = Signet.icon(256)
        // abgerundet: Ecken transparent, Fläche dunkel #1E1F22 (kein weißer Untergrund)
        assertEquals(0, px(img, 0.005, 0.005).alpha)
        assertTrue(near(px(img, 0.5, 0.5), Signet.ICON_BG, 2))
        assertTrue(near(px(img, 0.25, 0.08), Signet.ICON_BG, 2))
        // Ring links (Mittellinie), oben und unten hell
        val side = 1 - 2 * Signet.ICON_INSET; val r = Signet.RING_RADIUS * side
        listOf(0.5 - r to 0.5, 0.5 to 0.5 - r, 0.5 to 0.5 + r).forEach { (x, y) -> assertTrue("Ring bei $x,$y", near(px(img, x, y), Signet.ICON_RING, 4)) }
        // Akzentpunkt in der rechten Öffnung, zwischen Punkt und Ring-Enden dunkler Abstand
        assertTrue(near(px(img, 0.5 + r, 0.5), Signet.ICON_DOT, 4))
        assertTrue(near(px(img, 0.5 + r, 0.5 - Signet.DOT * side * 0.9), Signet.ICON_BG, 2))
        // feiner Rahmen heller als der Untergrund
        assertTrue(px(img, 0.5, 0.002).red > Signet.ICON_BG.red)
    }

    /** Das Icon im Paket (`.desktop`, Menü) ist genau das Signet; mit CLAUDIA_WRITE_ICON=1 neu erzeugen. */
    @Test fun packagedIconMatchesSignet() {
        val f = File("packaging/claudia.png")
        val img = Signet.icon(256)
        if (System.getenv("CLAUDIA_WRITE_ICON") == "1") ImageIO.write(img, "png", f)
        val packaged = ImageIO.read(f)
        assertEquals(256, packaged.width); assertTrue("Alpha-Kanal", packaged.colorModel.hasAlpha())
        var diff = 0
        for (y in 0 until 256 step 2) for (x in 0 until 256 step 2) if (!near(Color(packaged.getRGB(x, y), true), Color(img.getRGB(x, y), true), 8)) diff++
        assertTrue("packaging/claudia.png weicht vom Signet ab ($diff Pixel) – mit CLAUDIA_WRITE_ICON=1 ./gradlew test neu erzeugen", diff < 40)
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun topBarMarkUsesInkAndAccent() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 200, height = 100) {
        for ((dark, b) in listOf(false to BauhausLight, true to BauhausDark)) {
            setContent { ClaudiaTheme(dark) { SignetMark(24.dp) } }
            waitForIdle()
            val node = onNodeWithContentDescription(Signet.CONTENT_DESCRIPTION).assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
            val img = node.captureToImage().toAwtImage()
            val ink = Color(b.ink.red.times(255).toInt(), b.ink.green.times(255).toInt(), b.ink.blue.times(255).toInt())
            val accent = Color(b.accent.red.times(255).toInt(), b.accent.green.times(255).toInt(), b.accent.blue.times(255).toInt())
            val r = Signet.RING_RADIUS.toDouble()
            assertTrue("Ring links in Vordergrundfarbe (dark=$dark)", near(px(img, 0.5 - r, 0.5), ink, 40))
            assertTrue("Punkt in Akzentfarbe (dark=$dark)", near(px(img, 0.5 + r, 0.5), accent, 40))
        }
    }
}
