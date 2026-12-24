package app.claudia.ui

import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Kennung der farbigen Titelleiste einer [BauhausCard] (Tests: `CARD_BAR + Titel`). */
const val CARD_BAR = "Titelleiste: "

/** Schrift aller Bauhaus-Titelleisten: fett, gesperrt, 12 sp. */
val BarTitleStyle = TextStyle(fontWeight = FontWeight.Black, fontSize = 12.sp, letterSpacing = 1.2.sp)

/** Breite des vertikalen Bauhaus-Farbbalkens links im Kartenkopf (meshchōsei-Stil). */
val CARD_STRIPE = 4.dp

/**
 * Ruhiger Kartenkopf im meshchōsei-Stil: neutrale Kartenfläche, links ein vertikaler 4-dp-Farbbalken in [color]
 * (Bauhaus-Blau, -Gelb, -Rot …), daneben der Titel fett in Textfarbe, rechts optionale Aktionen ([trailing]).
 * Gemeinsam für Karten (Cockpit, Gespräch), Einstellungs-Abschnitte, Admin-Blöcke und Dialoge.
 */
@Composable
fun BauhausBar(color: Color, modifier: Modifier = Modifier, barKey: String? = null, onClick: (() -> Unit)? = null,
               trailing: (@Composable RowScope.() -> Unit)? = null, title: @Composable RowScope.() -> Unit) {
    val fg = MaterialTheme.colorScheme.onSurface
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }
        .let { m -> if (barKey != null) m.semantics { contentDescription = CARD_BAR + barKey } else m }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(color).semantics { contentDescription = CARD_STRIPE_ID })
        Row(Modifier.weight(1f).heightIn(min = 30.dp).padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalContentColor provides fg, LocalTextStyle provides LocalTextStyle.current.merge(BarTitleStyle).copy(color = fg)) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { title() }
                trailing?.let { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { it() } }
            }
        }
    }
}

/** Kennung des Farbbalkens (Tests). */
const val CARD_STRIPE_ID = "Kartenbalken"

/**
 * Die eine Bauhaus-Karte: 2-dp-Rahmen, volle farbige [BauhausBar] oben, Inhalt darunter auf der Kartenfläche.
 * [content] = null zeichnet nur die Leiste (eingeklappte Karte).
 */
@Composable
fun BauhausCard(title: String, color: Color, modifier: Modifier = Modifier, barKey: String? = title, onTitleClick: (() -> Unit)? = null,
                trailing: (@Composable RowScope.() -> Unit)? = null, contentPadding: Dp = 12.dp,
                /** Titel farbig hervorheben (z. B. in der Balkenfarbe); null = Textfarbe. */
                titleColor: Color? = null,
                content: (@Composable ColumnScope.() -> Unit)?) {
    val b = LocalBauhaus.current
    // Feiner Rahmen, ruhige Fläche; Kopf und Inhalt durch eine dünne Linie getrennt
    Column(modifier.fillMaxWidth().border(1.dp, b.line, Square).background(MaterialTheme.colorScheme.surface)) {
        BauhausBar(color, barKey = barKey, onClick = onTitleClick, trailing = trailing) {
            Text(title, style = LocalTextStyle.current.let { s -> if (titleColor != null) s.copy(color = titleColor) else s })
        }
        content?.let {
            Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.6f)))
            Column(Modifier.fillMaxWidth().padding(contentPadding), content = it)
        }
    }
}

/** Ruhiger Kontur-Knopf in Kopfzeilen: Rahmen und Schrift in der Kontrastfarbe von [bar] (neutrale Fläche → Textfarbe). */
@Composable
fun BarButton(text: String, @Suppress("UNUSED_PARAMETER") bar: Color, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    NeutralButton(text, modifier, enabled, onClick)

/**
 * Einheitliche Knopf-Rollen in allen Dialogen und Overlays:
 * [NeutralButton] = Schließen / Abbrechen / Fertig (ruhig, neutral grau, nie farbig gefüllt),
 * [DangerButton] = Löschen / Entfernen (Rot), [PrimaryButton] = Speichern / Starten / Verbinden (Blau).
 */
@Composable
fun NeutralButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    CalmButton(text, null, modifier, strong = false, enabled = enabled, onClick = onClick)

@Composable
fun DangerButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    CalmButton(text, LocalBauhaus.current.red, modifier, strong = true, enabled = enabled, onClick = onClick)

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    CalmButton(text, LocalBauhaus.current.blue, modifier, strong = true, enabled = enabled, onClick = onClick)

/**
 * Dialog im Karten-Stil: dieselbe farbige Titelleiste wie [BauhausCard], darunter Text und rechtsbündig die Knöpfe.
 * Parameter wie Material-`AlertDialog` (Austausch ohne Umbau); [color] = Farbe der Leiste (Standard: Akzent).
 */
@Composable
fun BauhausDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier,
                  dismissButton: (@Composable () -> Unit)? = null, title: (@Composable () -> Unit)? = null,
                  text: (@Composable () -> Unit)? = null, color: Color? = null, shape: androidx.compose.ui.graphics.Shape = Square,
                  maxWidth: Dp = 640.dp) {
    val b = LocalBauhaus.current
    val bar = color ?: b.accent
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier.widthIn(min = 320.dp, max = maxWidth).clip(shape).border(1.dp, b.line, shape).background(MaterialTheme.colorScheme.surface)) {
            BauhausBar(bar) { title?.invoke() ?: Text("") }
            Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.6f)))
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 14.dp)) {
                text?.let { Box(Modifier.weight(1f, fill = false)) { CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyMedium, LocalContentColor provides MaterialTheme.colorScheme.onSurface) { it() } } }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

/** Eckiger Umschalter: Quadrat gefüllt = an, leer = aus; [mark] färbt es (z. B. Gelb = pausiert). */
@Composable
fun SquareSwitch(text: String, on: Boolean, desc: String, state: String, enabled: Boolean = true, mark: Color = LocalBauhaus.current.blue, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    // gleiche Trefferfläche wie die Knöpfe daneben, damit alle auf einer Linie stehen
    Row(Modifier.minimumInteractiveComponentSize().height(38.dp).border(1.dp, if (on) b.blue else b.line, androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
        .semantics { contentDescription = desc; stateDescription = state; selected = on; role = Role.Switch }
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).border(1.dp, if (on) mark else b.muted).background(if (on) mark else Color.Transparent))
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Kantige Ecken (4 dp) aller Knöpfe (meshchōsei-Stil). */
val CALM_SHAPE = androidx.compose.foundation.shape.RoundedCornerShape(4.dp)
/** Ecken von [CalmButton] und [CompactField]; neue Dialoge setzen hier [Square] (2 dp laut Design-Vorlage). */
val LocalControlShape = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.graphics.Shape> { CALM_SHAPE }

/** Knopf-Füllung: eine Nuance abgesetzt von der Kartenfläche (hell: etwas dunkleres Creme, dunkel: etwas heller). */
@Composable
fun calmFill(): Color = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface, 0.06f)

/**
 * Der eine ruhige Bauhaus-Knopf der App: Füllung [calmFill], hauchfeine 1-dp-Kontur, 4-dp-Ecken. [color] färbt Schrift und
 * Kontur (null = neutral in Textfarbe); [strong] = Hauptaktion (fette Schrift, Kontur in voller Farbe).
 */
@Composable
fun CalmButton(text: String, color: Color? = null, modifier: Modifier = Modifier, strong: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = color ?: MaterialTheme.colorScheme.onSurface
    val line = if (color != null && strong) c else LocalBauhaus.current.line
    OutlinedButton(onClick = onClick, enabled = enabled, shape = LocalControlShape.current, border = BorderStroke(1.dp, line.copy(alpha = if (enabled) 1f else 0.4f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = c, containerColor = calmFill(), disabledContentColor = c.copy(alpha = 0.4f),
            disabledContainerColor = calmFill().copy(alpha = 0.5f)),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), modifier = modifier.heightIn(min = 38.dp)) {
        Text(text, fontWeight = if (strong) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

/** Kantenlänge aller Icon-Buttons der rechten Seitenleiste. */
val SIDE_ICON_SIZE = 24.dp

/**
 * Kompakter Icon-Button der rechten Seitenleiste: rahmenlos und flach wie [SmallIcon], beim Überfahren nur die dezente
 * Standard-Hervorhebung. [alert] = Handlungsbedarf (farbiges Symbol), [opened] = Ziel ist schon offen (ausgegraut, nicht
 * klickbar). Die Bedeutung steht im Tooltip, [desc] ist die Kennung (Tests, Screenreader).
 */
@Composable
fun SideIconButton(icon: ImageVector, tip: String, desc: String, modifier: Modifier = Modifier, alert: Color? = null, opened: Boolean = false, onClick: () -> Unit) {
    val tint = alert ?: MaterialTheme.colorScheme.onSurface
    Tip(tip) {
        Box(modifier.size(SIDE_ICON_SIZE).semantics { contentDescription = desc }.clickable(enabled = !opened, onClick = onClick),
            contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = tint.copy(alpha = if (opened) 0.3f else 1f))
        }
    }
}
