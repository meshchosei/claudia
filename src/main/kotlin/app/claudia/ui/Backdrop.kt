package app.claudia.ui

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import java.io.File
import kotlin.math.roundToInt

/** Hintergrundbild: eigene Datei im Konfigurationsordner, sonst die mitgelieferte Ressource. */
const val BACKDROP_FILE = "background.png"
const val BACKDROP_SLIDER = "Hintergrund-Deckkraft"

val LocalBackdrop = staticCompositionLocalOf<ImageBitmap?> { null }
/** Deckkraft in Prozent; erst beim Zeichnen gelesen, damit der Regler ohne Neuaufbau wirkt. */
val LocalBackdropOpacity = staticCompositionLocalOf<State<Int>> { mutableStateOf(70) }

private object BackdropResource

/** `background.png` aus [configDir], sonst aus den Ressourcen; null = keins oder nicht lesbar → einfarbig wie bisher. */
fun loadBackdrop(configDir: File): ImageBitmap? {
    fun decode(bytes: ByteArray?) = bytes?.let { runCatching { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() }.getOrNull() }
    return decode(runCatching { File(configDir, BACKDROP_FILE).takeIf { it.isFile }?.readBytes() }.getOrNull())
        ?: decode(BackdropResource::class.java.getResourceAsStream("/$BACKDROP_FILE")?.use { it.readBytes() })
}

/**
 * Zeichnet das Hintergrundbild hinter den Inhalt: unten links am **Fenster** angeheftet, 1 Bildpunkt = 1 Bildschirmpunkt
 * (keine Skalierung), auf die eigene Fläche beschnitten. So setzen Kacheln und Eingabebereich dasselbe Bild nahtlos fort.
 * Gehört hinter `background(…)`, damit die Grundfarbe darunter liegt.
 */
fun Modifier.backdrop(): Modifier = composed {
    val image = LocalBackdrop.current ?: return@composed Modifier
    val opacity = LocalBackdropOpacity.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    var rootHeight by remember { mutableStateOf(0) }
    Modifier.onGloballyPositioned { origin = it.positionInRoot(); rootHeight = it.findRootCoordinates().size.height }
        .drawBehind {
            if (rootHeight > 0) clipRect {
                val x = -origin.x.roundToInt()
                val y = rootHeight - image.height - origin.y.roundToInt()
                drawImage(image, topLeft = Offset(x.toFloat(), y.toFloat()), alpha = opacity.value / 100f)
            }
        }
}
