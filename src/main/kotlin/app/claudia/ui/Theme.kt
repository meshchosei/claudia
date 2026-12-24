package app.claudia.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn

/** Bauhaus-Grundfarben – kräftig, wenige, mit klarer Bedeutung. */
data class Bauhaus(val red: Color, val blue: Color, val yellow: Color, val ink: Color, val paper: Color, val panel: Color, val line: Color, val muted: Color, val green: Color,
                   /** Akzentfarbe der Bedien-Elemente (Senden, Freigeben, Auswahl, Fokus) – aus der [Palette]. */
                   val accent: Color = blue)

/**
 * Hellmodus in warmem Bauhaus-Creme / Pergament – nirgends Reinweiß: Hintergrund Creme, Karten Pergament, dunkelgraue
 * Schrift, feine warmgraue Rahmen. Kopfleiste, Navigation und Eingabefelder nutzen [LIGHT_VARIANT].
 */
val BauhausLight = Bauhaus(red = Color(0xFFD7262E), blue = Color(0xFF1E4FA3), yellow = Color(0xFFF2B705), ink = Color(0xFF1E1E1C),
    paper = Color(0xFFF4F1EA), panel = Color(0xFFECE8DE), line = Color(0xFFCFC9BA), muted = Color(0xFF5E5A52), green = Color(0xFF2E7D32))
/** Hellmodus: Kopfleiste, Seitenleisten und Eingabefelder (`surfaceVariant`). */
val LIGHT_VARIANT = Color(0xFFE4DFD3)
private val DARK_VARIANT = Color(0xFF262626)
val BauhausDark = Bauhaus(red = Color(0xFFFF4B4B), blue = Color(0xFF6E9BFF), yellow = Color(0xFFFFC928), ink = Color(0xFFF2EFE8),
    paper = Color(0xFF111111), panel = Color(0xFF1C1C1C), line = Color(0xFF3A3A3A), muted = Color(0xFFC9C3B8), green = Color(0xFF66BB6A))

/**
 * Farbpaletten wie in meshchōsei: je drei zusammenpassende Farben, die Rot, Blau und Gelb der Oberfläche ersetzen
 * (Rot = Primär, Blau = Sekundär/Akzent, Gelb = Tertiär). BAUHAUS nutzt die abgestimmten Grundfarben des Modus.
 * Gespeichert als `palette` in der Konfiguration.
 */
enum class Palette(val label: String, val primary: Color, val secondary: Color, val tertiary: Color) {
    BAUHAUS("Bauhaus", Color(0xFFD7262E), Color(0xFF1E4FA3), Color(0xFFF2B705)),
    TACTICAL("Tactical", Color(0xFFFF9800), Color(0xFF43A047), Color(0xFFFFD54F)),
    NORDIC("Nordic", Color(0xFF00ACC1), Color(0xFF3949AB), Color(0xFF26A69A)),
    STEALTH("Stealth", Color(0xFFAB47BC), Color(0xFF00BCD4), Color(0xFFFF7043));

    /** Die drei Farbstreifen für die Auswahl (Rot-, Blau-, Gelb-Rolle). */
    val stripes: List<Color> get() = listOf(primary, secondary, tertiary)

    /** Palette auf die Grundfarben anwenden; im Dunkelmodus zu dunkle Töne aufhellen (Schrift/Links auf Dunkel). */
    fun applyTo(base: Bauhaus, dark: Boolean): Bauhaus {
        if (this == BAUHAUS) return base.copy(accent = base.blue)
        fun fit(c: Color) = if (dark && c.luminance() < 0.2f) androidx.compose.ui.graphics.lerp(c, Color.White, 0.3f) else c
        val blue = fit(secondary)
        return base.copy(red = fit(primary), blue = blue, yellow = fit(tertiary), accent = blue)
    }

    companion object {
        fun of(name: String?): Palette = values().firstOrNull { it.name == name } ?: BAUHAUS
    }
}

val LocalBauhaus = staticCompositionLocalOf { BauhausLight }
/** Kanten nur leicht gebrochen – Bauhaus ist geometrisch. */
val Square = RoundedCornerShape(2.dp)

@Composable
fun ClaudiaTheme(dark: Boolean, palette: Palette = Palette.BAUHAUS, /** Auswahlfenster der App, in jedem Fenster dasselbe */ files: FilePickerState = androidx.compose.runtime.remember { FilePickerState() },
                 content: @Composable () -> Unit) {
    val b = palette.applyTo(if (dark) BauhausDark else BauhausLight, dark)
    val variant = if (dark) DARK_VARIANT else LIGHT_VARIANT
    // Auch die Material-Containerfarben (Menüs, Popups, Dialoge, Tooltips) festlegen – deren Standard wäre (fast) Weiß
    val scheme = if (dark) darkColorScheme(primary = b.accent, secondary = b.yellow, error = b.red, background = b.paper, surface = b.panel,
        onBackground = b.ink, onSurface = b.ink, outline = b.line, outlineVariant = b.line, onSurfaceVariant = b.muted, surfaceVariant = variant,
        surfaceContainerLowest = b.panel, surfaceContainerLow = b.panel, surfaceContainer = b.panel, surfaceContainerHigh = variant, surfaceContainerHighest = variant,
        surfaceBright = variant, surfaceDim = b.paper)
    else lightColorScheme(primary = b.accent, secondary = b.yellow, error = b.red, background = b.paper, surface = b.panel,
        onBackground = b.ink, onSurface = b.ink, outline = b.line, outlineVariant = b.line, onSurfaceVariant = b.muted, surfaceVariant = variant,
        surfaceContainerLowest = b.panel, surfaceContainerLow = b.panel, surfaceContainer = b.panel, surfaceContainerHigh = variant, surfaceContainerHighest = variant,
        surfaceBright = b.paper, surfaceDim = variant, inverseOnSurface = b.paper)
    CompositionLocalProvider(LocalBauhaus provides b) {
        MaterialTheme(colorScheme = scheme) {
            // Ohne Surface wäre LocalContentColor = Schwarz: jedes Text() ohne eigene Farbe wäre im Dunkelmodus schwarz
            // auf Dunkelgrau. Deshalb Standard-Schriftfarbe = onBackground (hell im Dunkel-, dunkel im Hellmodus).
            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides scheme.onBackground, LocalFilePicker provides files) {
                content()
            }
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
        focusedContainerColor = c.surfaceVariant, unfocusedContainerColor = c.surfaceVariant, disabledContainerColor = c.surfaceVariant,
    )
}

/** Einheitliche Höhe aller Eingabefelder (einzeilig). */
val FIELD_HEIGHT = 40.dp
/** Maße und Farben aller Bildlaufleisten. */
val SCROLLBAR_WIDTH = 6.dp
val SCROLLBAR_THUMB = Color(0xFF4A4A4A)
val SCROLLBAR_THUMB_HOVER = Color(0xFF6E6E6E)

/**
 * Kompaktes Eingabefeld für die ganze App (38–40 dp statt der 56 dp von Material): gleiche Parameter wie
 * `OutlinedTextField`, ruhige 1-dp-Kontur, 4-dp-Ecken, Fläche `surfaceVariant`. Mehrzeilig ([singleLine] = false) startet
 * es einzeilig und wächst mit dem Text.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CompactField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                 textStyle: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current,
                 label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null,
                 visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
                 singleLine: Boolean = false, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
                 @Suppress("UNUSED_PARAMETER") shape: androidx.compose.ui.graphics.Shape = Square,
                 colors: androidx.compose.material3.TextFieldColors = fieldColors(),
                 /** Eigener Scrollzustand für mehrzeilige Felder mit Maximalhöhe: Kontur bleibt stehen, nur der Text rollt. */
                 scroll: androidx.compose.foundation.ScrollState? = null) {
    val c = MaterialTheme.colorScheme
    val interaction = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val style = textStyle.merge(androidx.compose.ui.text.TextStyle(color = if (enabled) c.onSurface else c.onSurfaceVariant,
        fontSize = if (textStyle.fontSize == androidx.compose.ui.unit.TextUnit.Unspecified) 13.sp else textStyle.fontSize))
    val cursor = androidx.compose.ui.graphics.SolidColor(c.onSurface)
    val corners = LocalControlShape.current
    val decoration: @Composable (@Composable () -> Unit) -> Unit = { inner ->
        val content: @Composable () -> Unit = if (scroll == null) inner else { {
            androidx.compose.foundation.layout.Box(Modifier.verticalScroll(scroll).padding(end = SCROLLBAR_WIDTH)) { inner() }
        } }
        androidx.compose.material3.OutlinedTextFieldDefaults.DecorationBox(value = value, innerTextField = content, enabled = enabled, singleLine = singleLine,
            visualTransformation = visualTransformation, interactionSource = interaction,
            label = label?.let { l -> { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides androidx.compose.ui.text.TextStyle(fontSize = 11.sp)) { l() } } },
            placeholder = placeholder?.let { p -> { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides androidx.compose.ui.text.TextStyle(fontSize = style.fontSize)) { p() } } },
            colors = colors, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            container = {
                androidx.compose.material3.OutlinedTextFieldDefaults.ContainerBox(enabled, false, interaction, colors,
                    corners, focusedBorderThickness = 1.dp, unfocusedBorderThickness = 1.dp)
            })
    }
    val field = modifier.heightIn(min = FIELD_HEIGHT)
    if (scroll == null) {
        androidx.compose.foundation.text.BasicTextField(value, onValueChange, field, enabled = enabled, textStyle = style,
            singleLine = singleLine, maxLines = maxLines, visualTransformation = visualTransformation, interactionSource = interaction,
            cursorBrush = cursor, decorationBox = decoration)
        return
    }
    // Mit eigenem Scrollzustand muss das Feld dem Cursor selbst folgen – dafür braucht es Auswahl und Textlayout.
    var state by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(
        androidx.compose.ui.text.input.TextFieldValue(value, androidx.compose.ui.text.TextRange(value.length))) }
    // von außen gesetzter Text (Senden leert, Vorlage, Bearbeiten): Cursor ans Ende
    val shown = if (state.text == value) state else androidx.compose.ui.text.input.TextFieldValue(value, androidx.compose.ui.text.TextRange(value.length))
    androidx.compose.runtime.SideEffect { if (shown !== state) state = shown }
    var layout by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    // nur bei Cursor-/Textänderung, nicht beim Rollen mit Maus oder Leiste
    androidx.compose.runtime.LaunchedEffect(shown.selection, layout, scroll.viewportSize) {
        val l = layout ?: return@LaunchedEffect
        val view = scroll.viewportSize
        if (view <= 0) return@LaunchedEffect
        val r = l.getCursorRect(shown.selection.end.coerceIn(0, l.layoutInput.text.length))
        if (r.top < scroll.value) scroll.scrollTo(r.top.toInt())
        else if (r.bottom > scroll.value + view) scroll.scrollTo(kotlin.math.ceil(r.bottom).toInt() - view)
    }
    androidx.compose.foundation.text.BasicTextField(shown, { state = it; if (it.text != value) onValueChange(it.text) }, field, enabled = enabled,
        textStyle = style, singleLine = singleLine, maxLines = maxLines, visualTransformation = visualTransformation, interactionSource = interaction,
        cursorBrush = cursor, onTextLayout = { layout = it }, decorationBox = decoration)
}
