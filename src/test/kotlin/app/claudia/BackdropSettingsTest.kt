package app.claudia

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import app.claudia.agent.HistoryEvent
import app.claudia.core.BackdropPosition
import app.claudia.core.Config
import app.claudia.core.SetupBackup
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Eigenes Hintergrundbild, 3×3-Ausrichtung, Zurücksetzen und Lesbarkeit in Hell und Dunkel. */
@OptIn(ExperimentalTestApi::class)
class BackdropSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldPicker = FilePickers.openImage
    private val oldLang = I18n.lang
    @Before fun setUp() { I18n.lang = Lang.DE }
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; FilePickers.openImage = oldPicker; I18n.lang = oldLang }

    private val bundled = 1344 to 756

    private fun claudia(dir: File) = Claudia(Config(dir), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
        discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }

    private fun image(file: File, w: Int, h: Int, color: java.awt.Color = java.awt.Color.RED): File {
        val jpg = file.extension.startsWith("jp")
        val img = java.awt.image.BufferedImage(w, h, if (jpg) java.awt.image.BufferedImage.TYPE_INT_RGB else java.awt.image.BufferedImage.TYPE_INT_ARGB)
        img.createGraphics().apply { this.color = color; fillRect(0, 0, w, h); dispose() }
        assertTrue(javax.imageio.ImageIO.write(img, if (jpg) "jpg" else "png", file))
        return file
    }
    private fun webp(file: File): File = file.apply {
        val bitmap = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(12, 7); erase(0xFFFF0000.toInt()) }
        writeBytes(org.jetbrains.skia.Image.makeFromBitmap(bitmap).encodeToData(org.jetbrains.skia.EncodedImageFormat.WEBP)!!.bytes)
    }
    private fun size(dir: File, source: String?) = loadBackdrop(dir, source)?.let { it.width to it.height }

    // ---------------------------------------------------------------- Ausrichtung

    @Test fun ninePositionsMapToAlignmentsAndOffsets() {
        val expected = mapOf(
            BackdropPosition.TOP_LEFT to (Alignment.TopStart to IntOffset(10, 20)),
            BackdropPosition.TOP_CENTER to (Alignment.TopCenter to IntOffset(460, 20)),
            BackdropPosition.TOP_RIGHT to (Alignment.TopEnd to IntOffset(910, 20)),
            BackdropPosition.CENTER_LEFT to (Alignment.CenterStart to IntOffset(10, 295)),
            BackdropPosition.CENTER to (Alignment.Center to IntOffset(460, 295)),
            BackdropPosition.CENTER_RIGHT to (Alignment.CenterEnd to IntOffset(910, 295)),
            BackdropPosition.BOTTOM_LEFT to (Alignment.BottomStart to IntOffset(10, 570)),
            BackdropPosition.BOTTOM_CENTER to (Alignment.BottomCenter to IntOffset(460, 570)),
            BackdropPosition.BOTTOM_RIGHT to (Alignment.BottomEnd to IntOffset(910, 570)))
        assertEquals(BackdropPosition.entries.toSet(), expected.keys)
        val frame = IntRect(IntOffset(10, 20), IntSize(1000, 600))
        expected.forEach { (p, e) ->
            assertEquals(p.name, e.first, p.alignment)
            assertEquals(p.name, e.second, backdropOffset(p, IntSize(100, 50), frame))
        }
        // größer als der Bereich: die gewählte Ecke bleibt angedockt
        assertEquals(IntOffset(10 - 500, 20 - 400), backdropOffset(BackdropPosition.BOTTOM_RIGHT, IntSize(1500, 1000), frame))
        assertEquals(IntOffset(10, 20), backdropOffset(BackdropPosition.TOP_LEFT, IntSize(1500, 1000), frame))
    }

    @Test fun positionIsSavedAndDefaultsToBottomLeft() {
        val dir = tmp.newFolder()
        assertEquals(BackdropPosition.BOTTOM_LEFT, Config(dir).backgroundPosition)
        val c = claudia(dir)
        BackdropPosition.entries.forEach { p -> c.setBackgroundPosition(p); assertEquals(p, Config(dir).backgroundPosition) }
        Config(dir)["background_position"] = "UNSINN"
        assertEquals(BackdropPosition.BOTTOM_LEFT, Config(dir).backgroundPosition)
    }

    @Test fun imageDocksToEveryPositionOfTheChatArea() {
        val dir = tmp.newFolder()
        Config(dir).backgroundImage = image(File(tmp.newFolder(), "eigen.png"), 120, 90).absolutePath
        runDesktopComposeUiTest(width = 1400, height = 900) {
            val c = claudia(dir)
            c.setBackgroundOpacity(100)
            setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, {}) } }
            waitForIdle()
            val pane = onNodeWithContentDescription(CHAT_PANE).fetchSemanticsNode().boundsInRoot
            // gemessen wird im freien Rand rund um das Gespräch, bei „Mitte“ im Gespräch
            fun red(x: Float, y: Float) = onRoot().captureToImage().toPixelMap()[x.toInt(), y.toInt()].let { it.red - it.green > 0.4f }
            val l = pane.left - 6; val r = pane.right + 6; val t = pane.top - 6; val b = pane.bottom + 6
            val spots = mapOf(BackdropPosition.TOP_LEFT to (l to t), BackdropPosition.TOP_CENTER to (pane.center.x to t), BackdropPosition.TOP_RIGHT to (r to t),
                BackdropPosition.CENTER_LEFT to (l to pane.center.y), BackdropPosition.CENTER_RIGHT to (r to pane.center.y),
                BackdropPosition.BOTTOM_LEFT to (l to b), BackdropPosition.BOTTOM_CENTER to (pane.center.x to b), BackdropPosition.BOTTOM_RIGHT to (r to b))
            BackdropPosition.entries.forEach { p ->
                c.setBackgroundPosition(p); waitForIdle()
                spots.forEach { (at, xy) -> assertEquals("$p gemessen bei $at", p == at, red(xy.first, xy.second)) }
            }
        }
    }

    // ---------------------------------------------------------------- Größe und „Nur im Hauptfenster“

    @Test fun sizeFollowsTheWindowProportionally() {
        val img = IntSize(1344, 756)
        assertEquals("Referenz: Originalgröße", img, backdropSize(img, IntSize(1920, 1080), 100))
        assertEquals(IntSize(672, 378), backdropSize(img, IntSize(960, 540), 100))
        assertEquals(IntSize(2688, 1512), backdropSize(img, IntSize(3840, 2160), 100))
        assertEquals(IntSize(336, 189), backdropSize(img, IntSize(1920, 1080), 25))
        assertEquals(IntSize(2016, 1134), backdropSize(img, IntSize(1920, 1080), 150))
        // schmale oder flache Fenster: die knappere Seite zählt, das Seitenverhältnis bleibt
        assertEquals(IntSize(672, 378), backdropSize(img, IntSize(960, 1080), 100))
        assertEquals(IntSize(672, 378), backdropSize(img, IntSize(1920, 540), 100))
    }

    @Test fun scaleAndMainOnlyAreSavedWithDefaults() {
        val dir = tmp.newFolder()
        assertEquals(100, Config(dir).backgroundScale); assertFalse(Config(dir).backgroundMainOnly)
        val c = claudia(dir)
        c.setBackgroundScale(999); assertEquals(150, Config(dir).backgroundScale)
        c.setBackgroundScale(1); assertEquals(25, Config(dir).backgroundScale)
        c.setBackgroundMainOnly(true); assertTrue(Config(dir).backgroundMainOnly)
        Config(dir)["background_scale"] = "groß"; assertEquals(100, Config(dir).backgroundScale)
    }

    /** Beim Ändern der Fenstergröße wächst das gezeichnete Bild mit und bleibt an seiner Ecke. */
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun renderedImageGrowsWithTheWindowAndStaysDocked() {
        val dir = tmp.newFolder()
        Config(dir).apply { backgroundImage = image(File(tmp.newFolder(), "eigen.png"), 400, 400).absolutePath; backgroundOpacity = 100; backgroundPosition = BackdropPosition.BOTTOM_LEFT }
        runDesktopComposeUiTest(width = 1920, height = 1080) {
            val c = claudia(dir)
            setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, {}) } }
            fun side(): Int { waitForIdle(); val px = onRoot().captureToImage().toPixelMap(); return (0 until px.width).takeWhile { x -> px[x, px.height - 3].let { it.red - it.green > 0.4f } }.size }
            assertEquals(400f, side().toFloat(), 2f)
            c.setBackgroundScale(50); assertEquals(200f, side().toFloat(), 2f)
            c.setBackgroundScale(150); assertEquals(600f, side().toFloat(), 2f)
            c.setBackgroundScale(100)
            scene.size = IntSize(1440, 810); assertEquals(300f, side().toFloat(), 2f)
        }
    }

    @Test fun mainWindowOnlyHidesTheImageInDetachedTabs() {
        listOf(true, false).forEach { dark ->
            val dir = tmp.newFolder()
            Config(dir).apply { backgroundImage = image(File(tmp.newFolder(), "voll.png"), 3000, 2400).absolutePath; backgroundOpacity = 100 }
            runDesktopComposeUiTest(width = 1100, height = 900) {
                val c = claudia(dir); val tab = c.activeTab.value; c.newTab()
                var detached by mutableStateOf(true)
                setContent { ClaudiaTheme(dark) { if (detached) DetachedTabContent(c, tab) { null } else ClaudiaApp(c, if (dark) "DARK" else "LIGHT", {}, {}) } }
                fun red(): Int { waitForIdle(); val px = onRoot().captureToImage().toPixelMap(); return (0 until 900 step 9).sumOf { y -> (0 until 1100 step 11).count { x -> px[x, y].let { it.red - it.green > 0.4f && it.red - it.blue > 0.4f } } } }
                assertTrue("Einzel-Fenster zeigt das Bild: ${red()}", red() > 1000)
                c.setBackgroundMainOnly(true); assertTrue("nur Grundfarbe: ${red()}", red() < 50)
                detached = false; assertTrue("Hauptfenster behält das Bild: ${red()}", red() > 1000)
            }
        }
    }

    @Test fun settingsOfferSizeAndMainOnly() {
        val dir = tmp.newFolder()
        runDesktopComposeUiTest(width = 1400, height = 900) {
            val c = claudia(dir)
            setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
            c.openSettings(Claudia.SettingsPage.INTERFACE); waitForIdle()
            onNodeWithContentDescription(BACKDROP_SCALE).performSemanticsAction(SemanticsActions.SetProgress) { it(62f) }; waitForIdle()
            assertEquals("5-%-Schritte", 0, c.backgroundScale.value % 5); assertEquals(60f, c.backgroundScale.value.toFloat(), 5f)
            assertEquals(c.backgroundScale.value, Config(dir).backgroundScale)
            onNodeWithContentDescription(BACKDROP_MAIN_ONLY).performClick(); waitForIdle()
            onNodeWithContentDescription(BACKDROP_MAIN_ONLY).assertIsSelected(); assertTrue(Config(dir).backgroundMainOnly)
            System.getProperty("claudia.shots")?.let { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "settings-size.png")) }
            c.setBackgroundImage(Config.BACKGROUND_OFF); waitForIdle()
            onNodeWithContentDescription(BACKDROP_MAIN_ONLY).assertIsNotEnabled()
        }
    }

    // ---------------------------------------------------------------- Bildauswahl

    @Test fun customPathIsLoadedInAllFormats() {
        val dir = tmp.newFolder(); val pics = tmp.newFolder()
        assertEquals(40 to 30, size(dir, image(File(pics, "a.png"), 40, 30).path))
        assertEquals(50 to 20, size(dir, image(File(pics, "b.jpg"), 50, 20).path))
        assertEquals(12 to 7, size(dir, webp(File(pics, "c.webp")).path))
        // ausgetauschte Datei am selben Pfad wird neu gelesen
        assertEquals(41 to 31, size(dir, image(File(pics, "a.png"), 41, 31).apply { setLastModified(1_000_000) }.path))
    }

    @Test fun missingOrBrokenImageFallsBackToBundled() {
        val dir = tmp.newFolder(); val pics = tmp.newFolder()
        assertEquals(bundled, size(dir, File(pics, "weg.png").path))
        assertEquals(bundled, size(dir, File(pics, "kaputt.png").apply { writeText("kein Bild") }.path))
        assertEquals("Bild nicht gefunden: weg.png.", readBackdrop(File(pics, "weg.png")).exceptionOrNull()?.message)
        assertTrue(readBackdrop(File(pics, "kaputt.png")).exceptionOrNull()!!.message!!.startsWith("Bild nicht lesbar: kaputt.png"))
    }

    @Test fun standardIgnoresOwnFileInConfigFolderAndOffShowsNothing() {
        val dir = tmp.newFolder()
        image(File(dir, BACKDROP_FILE), 8, 8)
        assertEquals(8 to 8, size(dir, null))
        assertEquals(bundled, size(dir, Config.BACKGROUND_STANDARD))
        assertNull(loadBackdrop(dir, Config.BACKGROUND_OFF))
    }

    @Test fun settingsChooseResetAndSwitchOff() {
        val dir = tmp.newFolder()
        val own = image(File(tmp.newFolder(), "eigen.png"), 60, 60)
        val broken = File(tmp.newFolder(), "kaputt.png").apply { writeText("kein Bild") }
        runDesktopComposeUiTest(width = 1400, height = 900) {
            val c = claudia(dir)
            setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
            c.openSettings(Claudia.SettingsPage.INTERFACE); waitForIdle()
            fun choice(n: String) = onNodeWithContentDescription(BACKDROP_CHOICE + n)
            fun cell(p: BackdropPosition) = onNodeWithContentDescription(BACKDROP_POSITION + p.label)
            choice(BACKDROP_STANDARD).assertIsSelected()
            cell(BackdropPosition.BOTTOM_LEFT).assertIsSelected()

            FilePickers.openImage = { _, done -> done(own) }
            choice(BACKDROP_PICK).performClick(); waitForIdle()
            assertEquals(own.absolutePath, Config(dir).backgroundImage)
            choice(BACKDROP_PICK).assertIsSelected()
            cell(BackdropPosition.TOP_RIGHT).performClick(); waitForIdle()
            assertEquals(BackdropPosition.TOP_RIGHT, Config(dir).backgroundPosition)
            cell(BackdropPosition.TOP_RIGHT).assertIsSelected()

            // Abbruch und unlesbare Datei lassen die Wahl stehen
            FilePickers.openImage = { _, _ -> }
            choice(BACKDROP_PICK).performClick(); waitForIdle()
            FilePickers.openImage = { _, done -> done(broken) }
            choice(BACKDROP_PICK).performClick(); waitForIdle()
            assertEquals(own.absolutePath, Config(dir).backgroundImage)
            onNodeWithContentDescription(BACKDROP_STATUS).assertTextContains("Bild nicht lesbar", substring = true)

            System.getProperty("claudia.shots")?.let { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "settings.png")) }
            choice(BACKDROP_OFF).performClick(); waitForIdle()
            assertEquals(Config.BACKGROUND_OFF, Config(dir).backgroundImage)
            cell(BackdropPosition.CENTER).assertIsNotEnabled()

            choice(BACKDROP_STANDARD).performClick(); waitForIdle()
            assertEquals(Config.BACKGROUND_STANDARD, Config(dir).backgroundImage)
            assertEquals(bundled, size(dir, c.backgroundImage.value))
            choice(BACKDROP_STANDARD).assertIsSelected()
            assertEquals("Ausrichtung bleibt", BackdropPosition.TOP_RIGHT, c.backgroundPosition.value)
        }
    }

    @Test fun imagePathStaysOnThisComputer() {
        val from = Config(tmp.newFolder()).apply { backgroundImage = "/home/user/bild.png"; backgroundPosition = BackdropPosition.CENTER }
        val zip = File(tmp.newFolder(), "setup.zip")
        SetupBackup.export(from, zip, SetupBackup.KeyMode.OMIT)
        val to = Config(tmp.newFolder())
        SetupBackup.import(to, zip)
        assertNull(to.backgroundImage)
        assertEquals(BackdropPosition.CENTER, to.backgroundPosition)
    }

    // ---------------------------------------------------------------- Lesbarkeit

    @Test fun textStaysReadableOnAnyImageInBothModes() {
        listOf(BauhausLight, BauhausDark).forEach { b ->
            val readable = readableOpacity(b.panel, listOf(b.ink, b.muted))
            for (percent in 10..100 step 5) {
                val o = percent / 100f
                val left = o * (1 - plateAlpha(o, readable))
                listOf(Color.Black, Color.White).forEach { px ->
                    val bg = Color(b.panel.red + (px.red - b.panel.red) * left, b.panel.green + (px.green - b.panel.green) * left, b.panel.blue + (px.blue - b.panel.blue) * left)
                    listOf(b.ink, b.muted).forEach { assertTrue("$percent %: ${contrast(it, bg)}", contrast(it, bg) >= 4.49f) }
                }
            }
        }
        assertEquals(0f, plateAlpha(0.1f, 0.2f), 0f)
    }

    /** Mitgeliefertes Bild ist in beiden Modi unter Nachrichten sichtbar; „Aus“ entfernt es. */
    @Test fun bundledImageRendersInBothModes() {
        listOf(true, false).forEach { dark ->
            val dir = tmp.newFolder()
            runDesktopComposeUiTest(width = 1400, height = 900) {
                val c = claudia(dir)
                repeat(4) { c.activeTab.value.history.add(HistoryEvent.Kind.PROMPT, "Frage"); c.activeTab.value.history.add(HistoryEvent.Kind.ANSWER, "Antwort") }
                setContent { ClaudiaTheme(dark) { ClaudiaApp(c, if (dark) "DARK" else "LIGHT", {}, {}) } }
                waitForIdle()
                val shot = onRoot().captureToImage()
                System.getProperty("claudia.shots")?.let { javax.imageio.ImageIO.write(shot.toAwtImage(), "png", File(it, "standard-$dark.png")) }
                c.setBackgroundImage(Config.BACKGROUND_OFF); waitForIdle()
                val off = onRoot().captureToImage().toPixelMap(); val on = shot.toPixelMap()
                // Spinnenkörper unten links: mit Bild anders als ohne
                assertTrue((60..140 step 10).any { x -> on[x, 780] != off[x, 780] })
            }
        }
    }

    /** Ungünstigster Fall gerendert: vollflächig weiß (dunkel) bzw. schwarz (hell) bei 100 %. */
    @Test fun messagePlateDampsWorstCaseImage() {
        listOf(true to java.awt.Color.WHITE, false to java.awt.Color.BLACK).forEach { (dark, color) ->
            val dir = tmp.newFolder()
            Config(dir).apply { backgroundImage = image(File(tmp.newFolder(), "voll.png"), 2200, 1400, color).absolutePath; backgroundOpacity = 100 }
            runDesktopComposeUiTest(width = 1400, height = 900) {
                val c = claudia(dir)
                c.activeTab.value.history.add(HistoryEvent.Kind.PROMPT, "Frage")
                c.activeTab.value.history.add(HistoryEvent.Kind.ANSWER, "Antwort")
                setContent { ClaudiaTheme(dark) { ClaudiaApp(c, if (dark) "DARK" else "LIGHT", {}, {}) } }
                waitForIdle()
                val shot = onRoot().captureToImage()
                System.getProperty("claudia.shots")?.let { javax.imageio.ImageIO.write(shot.toAwtImage(), "png", File(it, "worst-$dark.png")) }
                val list = onNodeWithContentDescription(CHAT_LIST).fetchSemanticsNode().boundsInRoot
                val px = shot.toPixelMap()
                val b = if (dark) BauhausDark else BauhausLight
                // freie Stelle rechts in der ersten Nachricht (unter der einzeiligen Systemmeldung)
                val plate = px[(list.right - 200).toInt(), (list.top + 70).toInt()]
                assertTrue("dunkel=$dark: ${contrast(b.muted, plate)}", contrast(b.muted, plate) >= 4.4f)
                // auch die Lücken zwischen den Nachrichten sind gedämpft (keine Streifen)
                (0..100).forEach { y -> px[(list.right - 200).toInt(), (list.top + 40 + y).toInt()].let { assertTrue("dunkel=$dark, Zeile $y", contrast(b.muted, it) >= 4.4f) } }
                val free = px[(list.right - 200).toInt(), (list.top + 400).toInt()]
                assertFalse("Bild außerhalb der Texte unverändert", contrast(b.muted, free) >= 4.4f)
            }
        }
    }
}
