package app.claudia.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** Bauhaus-Grundfarben – kräftig, wenige, mit klarer Bedeutung. */
data class Bauhaus(val red: Color, val blue: Color, val yellow: Color, val ink: Color, val paper: Color, val panel: Color, val line: Color, val muted: Color, val green: Color,
                   /** Akzentfarbe der Bedien-Elemente (Senden, Freigeben, Auswahl, Fokus) – wählbar, siehe [Accent]. */
                   val accent: Color = blue, val graphite: Color = ink)

/** Hellmodus in warmem Cremeweiß statt grellem Reinweiß (Hintergrund, Karten, Rahmen). */
val BauhausLight = Bauhaus(red = Color(0xFFD7262E), blue = Color(0xFF1E4FA3), yellow = Color(0xFFF2B705), ink = Color(0xFF141414),
    paper = Color(0xFFF5F1E8), panel = Color(0xFFFAF7F0), line = Color(0xFFD8D2C5), muted = Color(0xFF5E5A52), green = Color(0xFF2E7D32),
    graphite = Color(0xFF3A3A3A))
val BauhausDark = Bauhaus(red = Color(0xFFFF4B4B), blue = Color(0xFF6E9BFF), yellow = Color(0xFFFFC928), ink = Color(0xFFF2EFE8),
    paper = Color(0xFF111111), panel = Color(0xFF1C1C1C), line = Color(0xFF3A3A3A), muted = Color(0xFFC9C3B8), green = Color(0xFF66BB6A),
    graphite = Color(0xFFC9C3B8))

/** Wählbare Akzentfarben (Fußbereich der rechten Spalte), gespeichert als `accent` in der Konfiguration. */
enum class Accent(val label: String) {
    RED("Bauhaus-Rot"), BLUE("Bauhaus-Blau"), YELLOW("Bauhaus-Gelb"), GRAPHITE("Bauhaus-Graphit");

    fun color(b: Bauhaus): Color = when (this) { RED -> b.red; BLUE -> b.blue; YELLOW -> b.yellow; GRAPHITE -> b.graphite }

    companion object {
        fun of(name: String?): Accent = values().firstOrNull { it.name == name } ?: BLUE
    }
}

val LocalBauhaus = staticCompositionLocalOf { BauhausLight }
/** Kanten nur leicht gebrochen – Bauhaus ist geometrisch. */
val Square = RoundedCornerShape(2.dp)

@Composable
fun ClaudiaTheme(dark: Boolean, accent: Accent = Accent.BLUE, content: @Composable () -> Unit) {
    val base = if (dark) BauhausDark else BauhausLight
    val b = base.copy(accent = accent.color(base))
    val scheme = if (dark) darkColorScheme(primary = b.accent, secondary = b.yellow, error = b.red, background = b.paper, surface = b.panel,
        onBackground = b.ink, onSurface = b.ink, outline = b.line, onSurfaceVariant = b.muted, surfaceVariant = Color(0xFF262626))
    else lightColorScheme(primary = b.accent, secondary = b.yellow, error = b.red, background = b.paper, surface = b.panel,
        onBackground = b.ink, onSurface = b.ink, outline = b.line, onSurfaceVariant = b.muted, surfaceVariant = Color(0xFFECE7DC))
    CompositionLocalProvider(LocalBauhaus provides b) {
        MaterialTheme(colorScheme = scheme) {
            // Ohne Surface wäre LocalContentColor = Schwarz: jedes Text() ohne eigene Farbe wäre im Dunkelmodus schwarz
            // auf Dunkelgrau. Deshalb Standard-Schriftfarbe = onBackground (hell im Dunkel-, dunkel im Hellmodus).
            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides scheme.onBackground, content = content)
        }
    }
}

/**
 * Schrift auf farbiger Fläche mit dem höheren Kontrast: Schwarz oder Weiß. Schwelle = Leuchtdichte gleichen Kontrasts
 * (≈ 0,18, WCAG) – z. B. Weiß auf dunklem Bauhaus-Blau, Schwarz auf dem hellen Blau des Dunkelmodus und auf Gelb.
 */
fun onColor(bg: Color): Color = if (bg.luminance() > 0.179f) Color(0xFF141414) else Color.White

/** „System“: GNOME/GTK-Farbschema abfragen (prefer-dark); sonst hell. */
fun systemPrefersDark(): Boolean = runCatching {
    val p = ProcessBuilder("gsettings", "get", "org.gnome.desktop.interface", "color-scheme").redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText(); p.waitFor()
    out.contains("dark", true)
}.getOrDefault(false)

/** Eingabefelder: Text, Cursor und Platzhalter ausdrücklich in Theme-Farben (gut sichtbar in Hell und Dunkel). */
@Composable
fun fieldColors(): androidx.compose.material3.TextFieldColors {
    val c = MaterialTheme.colorScheme
    val b = LocalBauhaus.current
    return androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedTextColor = c.onSurface, unfocusedTextColor = c.onSurface, disabledTextColor = c.onSurfaceVariant,
        cursorColor = c.onSurface, focusedBorderColor = b.accent, unfocusedBorderColor = if (b.paper.luminance() > 0.5f) b.muted else b.line,
        focusedPlaceholderColor = c.onSurfaceVariant, unfocusedPlaceholderColor = c.onSurfaceVariant,
        focusedContainerColor = c.surface, unfocusedContainerColor = c.surface,
    )
}
