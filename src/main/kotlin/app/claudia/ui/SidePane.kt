package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.key
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.agent.MemoryStore
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date

// Rechte Seitenleiste und ihre allgemeinen Karten.

// ------------------------------------------------------------------ Seitenleiste

@Composable
internal fun SidePane(app: Claudia, pickFolder: FolderPicker, theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit,
                     modifier: Modifier) {
    val scroll = rememberScrollState()
    Column(modifier) {
        // Kopfzeile der Seitenleiste: Layout-Symbole 1 · 2 · 3 · 2×2 direkt neben dem Einklapp-Schalter (MultiPaneStage.kt)
        Row(Modifier.fillMaxWidth().padding(end = SIDE_SCROLLBAR_GAP, bottom = 6.dp), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            StageControls(app)
            Spacer(Modifier.width(10.dp))
            SideToggle(app)
        }
        // Reine Status- und Schnellzugriffsleiste: Einstellungen öffnet das Zahnrad oben in der Kopfleiste
        // Nur der Kartenbereich scrollt (mit schmaler Bauhaus-Leiste rechts); der Fuß darunter bleibt fest unten mittig
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(end = SIDE_SCROLLBAR_GAP).verticalScroll(scroll).semantics { contentDescription = SIDE_CARDS },
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Live-Cockpit: nur Status – alle Formulare liegen im Einstellungs-Overlay
                ReviewsCard(app)
                WorkspaceCard(app, pickFolder)
                ChannelsStatusCard(app)
                McpStatusCard(app)
                ClonesStatusCard(app)
            }
            androidx.compose.foundation.VerticalScrollbar(
                androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().semantics { contentDescription = SIDE_SCROLLBAR },
                style = bauhausScrollbarStyle())
        }
        SideFooter(theme, onTheme, palette, onPalette, I18n.lang) { app.setLanguage(it) }
    }
}

/** Die eine Bildlaufleiste der App: [SCROLLBAR_WIDTH], eckig, grauer Griff ohne Spur – beim Überfahren heller. */
@Composable
fun bauhausScrollbarStyle(): androidx.compose.foundation.ScrollbarStyle {
    return androidx.compose.foundation.ScrollbarStyle(minimalHeight = 24.dp, thickness = SCROLLBAR_WIDTH, shape = Square, hoverDurationMillis = 250,
        unhoverColor = SCROLLBAR_THUMB, hoverColor = SCROLLBAR_THUMB_HOVER)
}

/** Hülle, die bei Intrinsic-Messungen 0 meldet statt den Inhalt zu fragen (für Elemente ohne Intrinsics, z. B. Scrollbars). */
@Composable
fun NoIntrinsics(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    androidx.compose.ui.layout.Layout(content, modifier, object : androidx.compose.ui.layout.MeasurePolicy {
        override fun androidx.compose.ui.layout.MeasureScope.measure(measurables: List<androidx.compose.ui.layout.Measurable>,
                                                                     constraints: androidx.compose.ui.unit.Constraints): androidx.compose.ui.layout.MeasureResult {
            val ps = measurables.map { it.measure(constraints) }
            return layout(ps.maxOfOrNull { it.width } ?: 0, ps.maxOfOrNull { it.height } ?: 0) { ps.forEach { it.place(0, 0) } }
        }
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, height: Int) = 0
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, height: Int) = 0
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, width: Int) = 0
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, width: Int) = 0
    })

/** Kennungen des scrollbaren Kartenbereichs und seiner Leiste (Tests, Screenreader). */
const val SIDE_CARDS = "Karten der rechten Leiste"
const val SIDE_SCROLLBAR = "Bildlaufleiste rechte Leiste"
/** Platz zwischen Karten und Bildlaufleiste. */
val SIDE_SCROLLBAR_GAP = 8.dp

/** Breite der rechten Spalte. */
val SIDE_PANE_WIDTH = 248.dp
const val COPYLEFT = "🄯 2026 AHGH"
const val COPYLEFT_LINE = "Copyleft $COPYLEFT"
const val ABOUT_COPYLEFT = "Copyleft"

const val TRI_LINE = "Bauhaus-Linie"

val THEME_OPTIONS = listOf(
    Triple("SYSTEM", "System", androidx.compose.material.icons.Icons.Filled.Contrast),
    Triple("LIGHT", "Hell", androidx.compose.material.icons.Icons.Filled.LightMode),
    Triple("DARK", "Dunkel", androidx.compose.material.icons.Icons.Filled.DarkMode),
)

/** Abstand zwischen Design-Icons und Flaggen. */
val LANG_GAP = 18.dp

/** Flagge ohne Rahmen: Deutschland (Schwarz-Rot-Gold) bzw. Vereinigtes Königreich (vereinfacht). */
@Composable
fun Flag(l: Lang, modifier: Modifier) = androidx.compose.foundation.Canvas(modifier) {
    val w = size.width; val h = size.height
    when (l) {
        Lang.DE -> listOf(Color(0xFF000000), Color(0xFFDD0000), Color(0xFFFFCE00)).forEachIndexed { i, c ->
            drawRect(c, topLeft = androidx.compose.ui.geometry.Offset(0f, h * i / 3f), size = androidx.compose.ui.geometry.Size(w, h / 3f + 0.5f))
        }
        Lang.EN -> {
            val blue = Color(0xFF012169); val red = Color(0xFFC8102E)
            drawRect(blue)
            val o = androidx.compose.ui.geometry.Offset.Zero
            val br = androidx.compose.ui.geometry.Offset(w, h)
            val tr2 = androidx.compose.ui.geometry.Offset(w, 0f); val bl = androidx.compose.ui.geometry.Offset(0f, h)
            drawLine(Color.White, o, br, strokeWidth = h * 0.2f); drawLine(Color.White, tr2, bl, strokeWidth = h * 0.2f)
            drawLine(red, o, br, strokeWidth = h * 0.07f); drawLine(red, tr2, bl, strokeWidth = h * 0.07f)
            drawRect(Color.White, topLeft = androidx.compose.ui.geometry.Offset(w * 0.4f, 0f), size = androidx.compose.ui.geometry.Size(w * 0.2f, h))
            drawRect(Color.White, topLeft = androidx.compose.ui.geometry.Offset(0f, h * 0.35f), size = androidx.compose.ui.geometry.Size(w, h * 0.3f))
            drawRect(red, topLeft = androidx.compose.ui.geometry.Offset(w * 0.44f, 0f), size = androidx.compose.ui.geometry.Size(w * 0.12f, h))
            drawRect(red, topLeft = androidx.compose.ui.geometry.Offset(0f, h * 0.41f), size = androidx.compose.ui.geometry.Size(w, h * 0.18f))
        }
    }
}

/** Deckkraft im Fußbereich: aktive Wahl voll, inaktive abgeblasst. */
const val ACTIVE_ALPHA = 1f
const val INACTIVE_ALPHA = 0.35f

/** Fußbereich der rechten Spalte, minimalistisch und mittig: drei Design-Icons, vier Paletten-Balken, Copyleft – ohne Text, ohne Rahmen. */
@Composable
private fun SideFooter(theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit, lang: Lang = I18n.lang, onLang: (Lang) -> Unit = { I18n.lang = it }) {
    val b = LocalBauhaus.current
    val dark = b.paper.luminance() < 0.5f
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Ruhig: Design-Icons und Flaggen ohne Rahmen – die aktive Wahl voll deckend, die übrigen abgeblasst
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            THEME_OPTIONS.forEach { (k, l, icon) ->
                val sel = theme == k
                SmallIcon(icon, tr("Design: {0}", tr(l)), MaterialTheme.colorScheme.onBackground, size = 14.dp,
                    alpha = if (sel) ACTIVE_ALPHA else INACTIVE_ALPHA, selected = sel, above = true) { onTheme(k) }
            }
            // Sprache: zwei kleine Flaggen rechts daneben, etwas abgesetzt
            Spacer(Modifier.width(LANG_GAP))
            Lang.values().forEach { l ->
                val sel = l == lang
                Tip(l.label, above = true) {
                    Box(Modifier.semantics { contentDescription = "Sprache: ${l.label}"; selected = sel }.clickable { onLang(l) }.padding(4.dp)) {
                        Flag(l, Modifier.size(width = 18.dp, height = 12.dp).alpha(if (sel) ACTIVE_ALPHA else INACTIVE_ALPHA))
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Palette.values().forEach { p ->
                val sel = p == palette
                val shown = p.applyTo(if (dark) BauhausDark else BauhausLight, dark)
                // Je Palette drei Farbstreifen; aktive voll deckend, inaktive abgeblasst, ohne Rahmen
                Tip(tr("Palette {0}", p.label), above = true) {
                    Row(Modifier.semantics { contentDescription = "Palette ${p.label}"; selected = sel }
                        .clickable { onPalette(p) }.padding(vertical = 3.dp).size(width = 36.dp, height = 8.dp)
                        .alpha(if (sel) ACTIVE_ALPHA else INACTIVE_ALPHA)) {
                        listOf(shown.red, shown.blue, shown.yellow).forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(c)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(COPYLEFT, fontSize = 10.sp, color = b.muted)
    }
}

/**
 * Karte der rechten Spalte – startet eingeklappt. [alert] = wichtige Meldung/Aktion: Karte klappt automatisch auf
 * (erneut bei jeder Änderung von [alertKey], z. B. neuer Hinweis).
 */
@Composable
fun Card(title: String, color: Color, trailing: (@Composable () -> Unit)? = null, key: String = title, alert: Boolean = false, alertKey: Any? = null,
         initiallyOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    // Im Einstellungs-Overlay: großer, immer offener Abschnitt statt Karte
    if (LocalCardSection.current) { SectionBlock(title, color, trailing, key, content); return }
    // Auf-/Zuklappen je Karte ([key] bleibt stabil, auch wenn sich der Titel z. B. durch eine Anzahl ändert)
    var open by remember(key) { mutableStateOf(alert || initiallyOpen) }
    LaunchedEffect(alert, alertKey) { if (alert) open = true }
    BauhausCard(tr(key) + title.removePrefix(key), color, barKey = key, onTitleClick = { open = !open }, trailing = {
        trailing?.invoke()
        Text(if (open) "▲" else "▼", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            modifier = Modifier.semantics { contentDescription = (if (open) tr("Einklappen: ") else tr("Ausklappen: ")) + tr(key) }
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { open = !open }
                .padding(start = 6.dp))
    }, content = if (open) content else null)   // Inhalt ist nie als Fläche klickbar – Aktionen nur über die Symbole in den Zeilen
}

/** true = [Card] zeichnet sich als großer Abschnitt (Einstellungs-Overlay). */
val LocalCardSection = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Abschnitt im Einstellungs-Overlay: dieselbe volle farbige Titelleiste wie im Cockpit ([BauhausCard]), Inhalt immer sichtbar. */
@Composable
fun SectionBlock(title: String, color: Color, trailing: (@Composable () -> Unit)? = null, key: String = title, content: @Composable ColumnScope.() -> Unit) {
    BauhausCard(tr(key) + title.removePrefix(key), color, Modifier.semantics { contentDescription = "$SECTION_PREFIX${tr(key)}" }, barKey = key,
        trailing = trailing?.let { t -> { t() } }, contentPadding = 16.dp, content = content)
}

/** Präfix der Barrierefreiheits-Kennung eines Abschnitts im Einstellungs-Overlay. */
const val SECTION_PREFIX = "Abschnitt: "

@Composable
private fun ReviewsCard(app: Claudia) {
    val b = LocalBauhaus.current
    val reviews by app.reviews.collectAsState()
    if (reviews.isEmpty()) return
    Card("EXTERNE HINWEISE (${reviews.size})", b.red, key = "EXTERNE HINWEISE", alert = true, alertKey = reviews.size) {
        reviews.asReversed().forEach { r ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 4.dp).size(8.dp).background(when (r.severity) { "critical" -> b.red; "warning" -> b.yellow; else -> b.blue }))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(SimpleDateFormat("HH:mm").format(Date(r.timeMs)), r.severity.uppercase(), r.file?.let { f -> f + (r.line?.let { ":$it" } ?: "") }).joinToString(" · "),
                        fontSize = 10.sp, color = b.muted, fontWeight = FontWeight.Bold)
                    SelectionContainer { Text(r.text, fontSize = 13.sp) }
                    Row {
                        TextButton(onClick = { app.send(tr("Externer Hinweis{0}:\n{1}\n\nBitte prüfen und ggf. umsetzen.", r.file?.let { tr(" zu {0}", it) } ?: "", r.text)) }) { Text(tr("An CLAUDiA geben"), fontSize = 12.sp) }
                        TextButton(onClick = { app.dismissReview(r) }) { Text(tr("Erledigt"), fontSize = 12.sp) }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
internal fun WorkspaceCard(app: Claudia, pickFolder: FolderPicker) {
    val ws by app.workspace.collectAsState()
    // nur der gewählte Arbeitsordner – keine Auflistung von Git-Repositories der Festplatte
    Card(WORKSPACE_CARD, LocalBauhaus.current.blue, initiallyOpen = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ws.path, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f).semantics { contentDescription = WORKSPACE_PATH })
            Spacer(Modifier.width(6.dp))
            SideIconButton(Icons.Filled.FolderOpen, withKeys(tr("Ordner wechseln …"), ShortcutOverview.OPEN_FOLDER), WORKSPACE_CHANGE) { changeWorkspace(app, pickFolder) }
        }
    }
}
const val WORKSPACE_CARD = "ARBEITSORDNER"
const val WORKSPACE_PATH = "Gewählter Arbeitsordner"
const val WORKSPACE_CHANGE = "Arbeitsordner wechseln"

/** Gedächtnis: Anzahl gemerkter Fakten (global/Projekt) und Archiv; Dateien öffnen sich im Editor-Layer. */
@Composable
internal fun MemoryCard(app: Claudia) {
    val b = LocalBauhaus.current
    val ws by app.workspace.collectAsState()
    val events by app.events.collectAsState()
    val editing by app.editing.collectAsState()
    // nach Gedächtnis-Änderungen (Werkzeug, Editor, Ordnerwechsel) neu zählen
    val g = remember(events.size, editing, ws) { app.memory.facts(MemoryStore.Scope.GLOBAL).size }
    val p = remember(events.size, editing, ws) { app.memory.facts(MemoryStore.Scope.PROJECT).size }
    val sessions = remember(events.size, editing) { app.archive.sessions().size }
    Card("GEDÄCHTNIS", b.blue) {
        EditLink(tr("✎ Global: {0}/{1} Fakten", g, MemoryStore.MAX_FACTS)) { app.openConfig(Claudia.ConfigKind.MEMORY_GLOBAL) }
        EditLink(tr("✎ Projekt: {0}/{1} Fakten", p, MemoryStore.MAX_FACTS)) { app.openConfig(Claudia.ConfigKind.MEMORY_PROJECT) }
        Text(tr("Archiv: {0} Sitzungen (search_history)", sessions), fontSize = 11.sp, color = b.muted)
    }
}
