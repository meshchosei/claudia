package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Kleine Bedienelemente: Icon-, Text- und Zeilenknöpfe.

/** Kleines klickbares Icon (ohne Rahmen) mit Tooltip und Beschreibung für Tests/Screenreader. */
@Composable
fun SmallIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, enabled: Boolean = true, size: androidx.compose.ui.unit.Dp = 16.dp,
              alpha: Float = 1f, selected: Boolean? = null, id: String = label, above: Boolean = false, delayMillis: Int = 600,
              onClick: () -> Unit) = Tip(label, above, delayMillis) {
    Box(Modifier.semantics { contentDescription = id; if (selected != null) this.selected = selected }
        .clickable(enabled = enabled, onClick = onClick).padding(4.dp)) {
        Icon(icon, contentDescription = null, tint = tint.copy(alpha = if (enabled) alpha else 0.3f), modifier = Modifier.size(size))
    }
}

/** Ruhige Hover-Fläche der Icon-Knöpfe (etwas kräftiger als [calmFill]). */
@Composable
fun hoverFill(): Color = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface, 0.10f)
val ICON_BUTTON_SIZE = 38.dp
const val ICON_HOVERED = "hervorgehoben"

/** Quadratischer Icon-Knopf der Kopfleiste (38 dp, ohne Rahmen, Hover-Highlight) – nur Zeichen, Bedeutung im Tooltip. */
@Composable
internal fun IconButtonQuiet(glyph: String,tooltip: String, desc: String, enabled: Boolean = true, onClick: () -> Unit) =
    HoverButton(tooltip, desc, Modifier.size(ICON_BUTTON_SIZE), enabled, onClick) { a ->
        Text(glyph, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = a))
    }

/** Einfarbiges Material-Icon als randloser Kopfleisten-Knopf (z. B. Wecker für den Zeitplan). */
@Composable
internal fun IconButtonQuiet(icon: androidx.compose.ui.graphics.vector.ImageVector, tooltip: String, desc: String, onClick: () -> Unit) =
    HoverButton(tooltip, desc, Modifier.size(ICON_BUTTON_SIZE), true, onClick) { a ->
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = a), modifier = Modifier.size(20.dp))
    }

/** Text-Knopf der Kopfleiste ohne Rahmen (z. B. „Über“): Klickfläche wie ein Material-Knopf (≥ 58 × 40 dp), Hover-Highlight. */
@Composable
internal fun TextButtonQuiet(text: String, tooltip: String, desc: String, onClick: () -> Unit) =
    HoverButton(tooltip, desc, Modifier.heightIn(min = TEXT_BUTTON_MIN_HEIGHT).widthIn(min = TEXT_BUTTON_MIN_WIDTH), true, onClick, showTip = tooltip != text) { a ->
        Text(text, fontSize = 13.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurface.copy(alpha = a), modifier = Modifier.padding(horizontal = 12.dp))
    }

/** Gemeinsame Grundlage: keine Kontur, keine Grundfläche, nur beim Überfahren ein ruhiges Highlight. */
@Composable
private fun HoverButton(tooltip: String, desc: String, size: Modifier, enabled: Boolean, onClick: () -> Unit, showTip: Boolean = true,
                        content: @Composable (alpha: Float) -> Unit) {
    Tip(tooltip, show = showTip) {
        val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        Box(size.clip(CALM_SHAPE)
            .background(if (hovered && enabled) hoverFill() else Color.Transparent, CALM_SHAPE)
            .hoverable(hover, enabled)
            .clickable(interactionSource = hover, indication = null, enabled = enabled, onClick = onClick)
            .semantics { contentDescription = desc; role = androidx.compose.ui.semantics.Role.Button; if (!enabled) disabled(); if (hovered && enabled) stateDescription = ICON_HOVERED },
            contentAlignment = Alignment.Center) { content(if (enabled) 1f else 0.4f) }
    }
}
val TEXT_BUTTON_MIN_HEIGHT = 40.dp
val TEXT_BUTTON_MIN_WIDTH = 58.dp

/** Kleines Kennzeichen (Tools, Coding, Reasoning, Vision, Kontext) im Modell-Dropdown. */
@Composable
internal fun Badge(text: String) {
    val b = LocalBauhaus.current
    val c = if (text.startsWith("★")) b.red else when (text) { "Tools" -> b.green; "Coding" -> b.blue; "Reasoning" -> b.red; "Vision" -> b.yellow; else -> b.muted }
    Spacer(Modifier.width(6.dp))
    Text(text, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1, softWrap = false,
        modifier = Modifier.border(1.dp, c, Square).padding(horizontal = 4.dp, vertical = 1.dp))
}

/** Senden/Stopp als quadratisches Symbol in schmalen Kacheln – gleiche Kontur wie [CalmButton]. */
@Composable
internal fun IconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, tooltip: String, desc: String, color: Color,
                       enabled: Boolean = true, onClick: () -> Unit) {
    val c = color.copy(alpha = if (enabled) 1f else 0.4f)
    Tip(tooltip) {
        Box(Modifier.size(FIELD_HEIGHT).background(calmFill(), CALM_SHAPE).border(1.dp, c, CALM_SHAPE)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(18.dp), tint = c) }
    }
}

/** Schlichte Bauhaus-Glyphen der Anbieter-Kopfzeile. */
enum class Glyph { PENCIL, TRASH, KEY }

/**
 * Kleines Canvas-Icon als ruhige Aktion (Stift, Mülleimer): geometrische Striche in der Themenfarbe, Klickfläche 22 dp,
 * kurzer Tooltip; beim Überfahren bzw. aktiv leicht hinterlegt.
 */
@Composable
internal fun GlyphAction(glyph: Glyph, tooltip: String, desc: String, color: Color, active: Boolean = false, boxSize: androidx.compose.ui.unit.Dp = 22.dp,
                         onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    Tip(tooltip) {
        Box(Modifier.size(boxSize).background(if (hover || active) color.copy(alpha = 0.14f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .semantics { contentDescription = desc; selected = active; role = androidx.compose.ui.semantics.Role.Button },
            contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.size(13.dp)) {
                val w = size.minDimension
                val stroke = w * 0.13f
                when (glyph) {
                    Glyph.PENCIL -> {
                        // Schaft diagonal, Spitze als kleines Dreieck, Kappe als Querstrich
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.32f, w * 0.68f), androidx.compose.ui.geometry.Offset(w * 0.86f, w * 0.14f), strokeWidth = w * 0.24f)
                        val tip = androidx.compose.ui.graphics.Path().apply {
                            moveTo(w * 0.06f, w * 0.94f); lineTo(w * 0.17f, w * 0.60f); lineTo(w * 0.40f, w * 0.83f); close()
                        }
                        drawPath(tip, color)
                        drawLine(color.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(w * 0.62f, w * 0.20f), androidx.compose.ui.geometry.Offset(w * 0.80f, w * 0.38f), strokeWidth = stroke * 0.6f)
                    }
                    Glyph.KEY -> {
                        // Reide als Ring links, Schaft nach rechts, zwei Bart-Zähne nach unten
                        drawCircle(color, radius = w * 0.2f, center = androidx.compose.ui.geometry.Offset(w * 0.26f, w * 0.5f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.46f, w * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.96f, w * 0.5f), strokeWidth = stroke)
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.9f, w * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.9f, w * 0.72f), strokeWidth = stroke)
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.74f, w * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.74f, w * 0.66f), strokeWidth = stroke)
                    }
                    Glyph.TRASH -> {
                        // Deckel, Griff, Korpus mit zwei Rillen
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.08f, w * 0.22f), androidx.compose.ui.geometry.Offset(w * 0.92f, w * 0.22f), strokeWidth = stroke)
                        drawRect(color, androidx.compose.ui.geometry.Offset(w * 0.38f, w * 0.06f), androidx.compose.ui.geometry.Size(w * 0.24f, w * 0.12f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.8f))
                        drawRect(color, androidx.compose.ui.geometry.Offset(w * 0.2f, w * 0.32f), androidx.compose.ui.geometry.Size(w * 0.6f, w * 0.62f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.44f), androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.82f), strokeWidth = stroke * 0.7f)
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.58f, w * 0.44f), androidx.compose.ui.geometry.Offset(w * 0.58f, w * 0.82f), strokeWidth = stroke * 0.7f)
                    }
                }
            }
        }
    }
}

/** Link in einer Karte, der eine Konfigurationsdatei im großen Editor-Layer öffnet. */
@Composable
fun EditLink(label: String, onClick: () -> Unit) {
    Text(label, fontSize = 12.sp, color = LocalBauhaus.current.blue, modifier = Modifier.semantics { contentDescription = label }.clickable(onClick = onClick).padding(vertical = 2.dp))
}

/** Gut treffbarer Bauhaus-Text-Button für Klon-Zeilen. */
@Composable
internal fun RowButton(text: String, desc: String, color: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    OutlinedButton(onClick = onClick, enabled = enabled, shape = CALM_SHAPE, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, (color ?: b.line).copy(alpha = if (enabled) 1f else 0.4f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color ?: MaterialTheme.colorScheme.onSurface, containerColor = calmFill()),
        modifier = Modifier.heightIn(min = 34.dp).semantics { contentDescription = desc }) { Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}
