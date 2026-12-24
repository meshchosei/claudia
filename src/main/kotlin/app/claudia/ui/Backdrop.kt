package app.claudia.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.claudia.core.BackdropPosition
import app.claudia.core.Config
import app.claudia.i18n.tr
import java.io.File
import java.lang.ref.SoftReference
import kotlin.math.roundToInt

/** Mitgeliefertes Hintergrundbild; eine gleichnamige Datei im Konfigurationsordner ersetzt es, solange nichts gewählt ist. */
const val BACKDROP_FILE = "background.png"
const val BACKDROP_SLIDER = "Hintergrund-Deckkraft"
const val BACKDROP_SCALE = "Hintergrund-Bildgröße"
/** Wählbare Bildformate (Dateiendungen). */
val BACKDROP_TYPES = listOf("png", "webp", "jpg", "jpeg")
/** Größere Bilder würden je Fenster mehrere Hundert MB Speicher belegen. */
const val BACKDROP_MAX_MEGAPIXELS = 40

val LocalBackdrop = staticCompositionLocalOf<ImageBitmap?> { null }
/** Deckkraft in Prozent; erst beim Zeichnen gelesen, damit der Regler ohne Neuaufbau wirkt. */
val LocalBackdropOpacity = staticCompositionLocalOf<State<Int>> { mutableStateOf(70) }
val LocalBackdropPosition = staticCompositionLocalOf<State<BackdropPosition>> { mutableStateOf(BackdropPosition.DEFAULT) }
/** Bildgröße in Prozent, bezogen auf [BACKDROP_REFERENCE]. */
val LocalBackdropScale = staticCompositionLocalOf<State<Int>> { mutableStateOf(100) }
/** Fenstergröße, bei der das Bild mit 100 % seine Originalgröße hat; in anderen Fenstern wächst und schrumpft es mit. */
val BACKDROP_REFERENCE = IntSize(1920, 1080)
/** Bereich, an dem das Bild andockt ([backdropFrame]); null = ganzes Fenster. */
val LocalBackdropFrame = staticCompositionLocalOf<MutableState<IntRect?>> { mutableStateOf(null) }

private object BackdropResource

/** Zuletzt gelesenes Bild samt Pfad, Änderungszeit und Größe: mehrere Fenster teilen es sich. */
@Volatile private var lastRead: Pair<String, SoftReference<ImageBitmap>>? = null

/** Bilddatei lesen; Fehler nennen Ursache und nächsten Schritt (schon übersetzt). */
fun readBackdrop(file: File): Result<ImageBitmap> = runCatching {
    require(file.isFile) { tr("Bild nicht gefunden: {0}.", file.name) }
    val key = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
    lastRead?.takeIf { it.first == key }?.second?.get()?.let { return@runCatching it }
    val unreadable = tr("Bild nicht lesbar: {0}. Bitte ein PNG, WebP oder JPG wählen.", file.name)
    require(file.extension.lowercase() in BACKDROP_TYPES) { unreadable }
    val image = runCatching { org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()) }.getOrElse { throw IllegalArgumentException(unreadable) }
    require(image.width.toLong() * image.height <= BACKDROP_MAX_MEGAPIXELS * 1_000_000L) {
        tr("Bild zu groß: {0}. Bitte höchstens {1} Megapixel wählen.", file.name, BACKDROP_MAX_MEGAPIXELS)
    }
    image.toComposeImageBitmap().also { lastRead = key to SoftReference(it) }
}

private fun bundledBackdrop(): ImageBitmap? = runCatching {
    BackdropResource::class.java.getResourceAsStream("/$BACKDROP_FILE")?.use { org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap() }
}.getOrNull()

/** Bild zur Einstellung [source] (siehe [Config.backgroundImage]); nicht lesbar → das mitgelieferte, null = aus. */
fun loadBackdrop(configDir: File, source: String? = null): ImageBitmap? = when (source) {
    Config.BACKGROUND_OFF -> null
    Config.BACKGROUND_STANDARD -> bundledBackdrop()
    else -> readBackdrop(source?.let(::File) ?: File(configDir, BACKDROP_FILE)).getOrNull() ?: bundledBackdrop()
}

/** Compose-Ausrichtung zur gewählten Position. */
val BackdropPosition.alignment: Alignment
    get() = when (this) {
        BackdropPosition.TOP_LEFT -> Alignment.TopStart
        BackdropPosition.TOP_CENTER -> Alignment.TopCenter
        BackdropPosition.TOP_RIGHT -> Alignment.TopEnd
        BackdropPosition.CENTER_LEFT -> Alignment.CenterStart
        BackdropPosition.CENTER -> Alignment.Center
        BackdropPosition.CENTER_RIGHT -> Alignment.CenterEnd
        BackdropPosition.BOTTOM_LEFT -> Alignment.BottomStart
        BackdropPosition.BOTTOM_CENTER -> Alignment.BottomCenter
        BackdropPosition.BOTTOM_RIGHT -> Alignment.BottomEnd
    }

/** Dargestellte Größe von [image] in einem Fenster der Größe [window] bei [percent] % – das Seitenverhältnis bleibt erhalten. */
fun backdropSize(image: IntSize, window: IntSize, percent: Int): IntSize {
    val f = minOf(window.width.toFloat() / BACKDROP_REFERENCE.width, window.height.toFloat() / BACKDROP_REFERENCE.height) * percent / 100f
    return IntSize((image.width * f).roundToInt().coerceAtLeast(1), (image.height * f).roundToInt().coerceAtLeast(1))
}

/** Linke obere Ecke des Bilds mit der dargestellten Größe [image] in [frame]; größere Bilder ragen auf der abgewandten Seite hinaus. */
fun backdropOffset(position: BackdropPosition, image: IntSize, frame: IntRect): IntOffset =
    frame.topLeft + position.alignment.align(image, frame.size, LayoutDirection.Ltr)

/** Dieses Element samt [margin] ringsum ist der Andock-Bereich des Hintergrundbilds (Chat-Fenster ohne Kopf- und Seitenleiste). */
fun Modifier.backdropFrame(margin: Dp): Modifier = composed {
    val frame = LocalBackdropFrame.current
    val m = with(LocalDensity.current) { margin.roundToPx() }
    Modifier.onGloballyPositioned { c ->
        val p = c.positionInRoot()
        val x = p.x.roundToInt(); val y = p.y.roundToInt()
        frame.value = IntRect(x - m, y - m, x + c.size.width + m, y + c.size.height + m)
    }
}

/**
 * Zeichnet das Hintergrundbild hinter den Inhalt: Größe passend zum Fenster ([backdropSize]), am Andock-Bereich
 * ausgerichtet, auf Bereich und eigene Fläche beschnitten. So setzen Kacheln und Eingabebereich dasselbe Bild nahtlos fort.
 * Gehört hinter `background(…)`, damit die Grundfarbe darunter liegt.
 */
fun Modifier.backdrop(): Modifier = composed {
    val image = LocalBackdrop.current ?: return@composed Modifier
    val opacity = LocalBackdropOpacity.current
    val position = LocalBackdropPosition.current
    val scale = LocalBackdropScale.current
    val docked by LocalBackdropFrame.current
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    var root by remember { mutableStateOf(IntSize.Zero) }
    Modifier.onGloballyPositioned { c ->
        val p = c.positionInRoot()
        origin = IntOffset(p.x.roundToInt(), p.y.roundToInt()); root = c.findRootCoordinates().size
    }.drawBehind {
        if (root.height <= 0) return@drawBehind
        val frame = docked ?: IntRect(IntOffset.Zero, root)
        val shown = backdropSize(IntSize(image.width, image.height), root, scale.value)
        val at = backdropOffset(position.value, shown, frame) - origin
        val left = (frame.left - origin.x).toFloat().coerceAtLeast(0f); val top = (frame.top - origin.y).toFloat().coerceAtLeast(0f)
        val right = (frame.right - origin.x).toFloat().coerceAtMost(size.width); val bottom = (frame.bottom - origin.y).toFloat().coerceAtMost(size.height)
        if (right > left && bottom > top) clipRect(left, top, right, bottom) {
            drawImage(image, dstOffset = at, dstSize = shown, alpha = opacity.value / 100f, filterQuality = FilterQuality.Medium)
        }
    }
}

// ------------------------------------------------------------------ Lesbarkeit

/** Kontrast zweier deckender Farben nach WCAG (1–21). */
fun contrast(a: Color, b: Color): Float {
    val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f
    return maxOf(x, y) / minOf(x, y)
}

/** Mindestkontrast von Text über dem Hintergrundbild. */
const val BACKDROP_MIN_CONTRAST = 4.5f

private fun over(base: Color, top: Color, alpha: Float) =
    Color(base.red + (top.red - base.red) * alpha, base.green + (top.green - base.green) * alpha, base.blue + (top.blue - base.blue) * alpha)

/** Höchste Bild-Deckkraft (0–1), bei der jede [texts]-Farbe auch über rein schwarzen und weißen Bildpunkten lesbar bleibt. */
fun readableOpacity(surface: Color, texts: List<Color>): Float = (100 downTo 0).firstOrNull { p ->
    listOf(Color.Black, Color.White).all { pixel -> texts.all { contrast(it, over(surface, pixel, p / 100f)) >= BACKDROP_MIN_CONTRAST } }
}?.let { it / 100f } ?: 0f

/** Deckkraft der Textfläche: dämpft ein Bild mit [opacity] genau bis [readable]; 0 = nicht nötig. */
fun plateAlpha(opacity: Float, readable: Float): Float = if (opacity <= readable) 0f else 1f - readable / opacity

/**
 * Ruhige Fläche hinter Text, der direkt auf dem Hintergrundbild steht – nur so deckend, wie es der Kontrast verlangt.
 * [below] = Überstand nach unten: schließt die Lücke zur nächsten Nachricht, sonst schiene das Bild dort als Streifen durch.
 */
fun Modifier.textPlate(below: Dp = 0.dp): Modifier = composed {
    if (LocalBackdrop.current == null) return@composed Modifier
    val surface = MaterialTheme.colorScheme.surface
    val b = LocalBauhaus.current
    val opacity = LocalBackdropOpacity.current
    val readable = remember(surface, b.ink, b.muted) { readableOpacity(surface, listOf(b.ink, b.muted)) }
    Modifier.drawBehind {
        val a = plateAlpha(opacity.value / 100f, readable)
        if (a > 0f) drawRect(surface, size = Size(size.width, size.height + below.roundToPx()), alpha = a)
    }
}
