package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Banner
import app.claudia.Claudia
import app.claudia.agent.HistoryEvent
import app.claudia.llm.LlmModel
import app.claudia.llm.FreeCatalog
import app.claudia.llm.Provider
import app.claudia.mcp.McpRegistry
import app.claudia.mcp.McpServer
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

/** Zwischenablage (Tests ersetzen [sink]); true = übernommen. */
object Clip {
    var sink: (String) -> Boolean = { text -> runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }.isSuccess }
}
fun copy(text: String): Boolean = Clip.sink(text)

/** Kurzes Feedback (z. B. „Kopiert“ / Häkchen): [fire] schaltet [on] für [ms] Millisekunden ein. */
class Flash(private val ms: Long = 1500) {
    var on by mutableStateOf(false); private set
    private var n by mutableStateOf(0)
    fun fire() { n++ }
    @Composable fun Effect() { LaunchedEffect(n) { if (n > 0) { on = true; kotlinx.coroutines.delay(ms); on = false } } }
}

@Composable
fun rememberFlash(): Flash = remember { Flash() }.also { it.Effect() }

/** Kleiner Tooltip über einem Icon. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Tip(text: String, content: @Composable () -> Unit) = androidx.compose.foundation.TooltipArea(tooltip = {
    Surface(shape = Square, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
        Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
    }
}, delayMillis = 400, content = content)

/** Kleines klickbares Icon (ohne Rahmen) mit Tooltip und Beschreibung für Tests/Screenreader. */
@Composable
fun SmallIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, enabled: Boolean = true, size: androidx.compose.ui.unit.Dp = 16.dp,
              alpha: Float = 1f, selected: Boolean? = null, onClick: () -> Unit) = Tip(label) {
    Box(Modifier.semantics { contentDescription = label; if (selected != null) this.selected = selected }
        .clickable(enabled = enabled, onClick = onClick).padding(4.dp)) {
        Icon(icon, contentDescription = null, tint = tint.copy(alpha = if (enabled) alpha else 0.3f), modifier = Modifier.size(size))
    }
}

/**
 * Rechtsklick-Menü in Textauswahlen: „Kopieren“ füllt die Zwischenablage zusätzlich direkt (AWT) und meldet [onCopied];
 * [extra] ergänzt eigene Einträge (z. B. „Ganzes Gespräch kopieren“, das auch nicht sichtbare Nachrichten erfasst).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CopyContextMenu(onCopied: () -> Unit, extra: List<androidx.compose.foundation.ContextMenuItem> = emptyList(), content: @Composable () -> Unit) {
    val base = androidx.compose.foundation.text.LocalTextContextMenu.current
    val notify by rememberUpdatedState(onCopied)
    val menu = remember(base) {
        object : androidx.compose.foundation.text.TextContextMenu {
            @Composable
            override fun Area(textManager: androidx.compose.foundation.text.TextContextMenu.TextManager, state: androidx.compose.foundation.ContextMenuState, content: @Composable () -> Unit) {
                val tm = object : androidx.compose.foundation.text.TextContextMenu.TextManager by textManager {
                    override val copy: (() -> Unit)? get() = textManager.copy?.let { c -> {
                        val t = textManager.selectedText.text
                        c()
                        if (t.isNotEmpty()) copy(t)
                        notify()
                    } }
                }
                base.Area(tm, state, content)
            }
        }
    }
    CompositionLocalProvider(androidx.compose.foundation.text.LocalTextContextMenu provides menu) {
        androidx.compose.foundation.ContextMenuDataProvider(items = { extra }) { content() }
    }
}

@Composable
fun ClaudiaApp(app: Claudia, theme: String, onTheme: (String) -> Unit, pickFolder: () -> File?,
               palette: Palette = Palette.BAUHAUS, onPalette: (Palette) -> Unit = {}) {
    val b = LocalBauhaus.current
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(app)
        Box(Modifier.fillMaxWidth().height(3.dp).background(b.line))
        Row(Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ChatPane(app, Modifier.weight(1f).fillMaxHeight())
            // Rechte Spalte feste, schmale Breite (früher ≈ 1/3 breiter) – das Gespräch bekommt den Platz
            SidePane(app, pickFolder, theme, onTheme, palette, onPalette, Modifier.width(SIDE_PANE_WIDTH).fillMaxHeight())
        }
    }
    ConfirmDialog(app)
}

// ------------------------------------------------------------------ Kopfzeile: Logo, Modell-Leiste, Design

@Composable
private fun TopBar(app: Claudia) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val model by app.model.collectAsState()
    val models by app.models.collectAsState()
    val discovering by app.discovering.collectAsState()
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        // Logo: Quadrat · Kreis · Dreieck in den drei Grundfarben
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).background(b.red))
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(18.dp).background(b.blue, androidx.compose.foundation.shape.CircleShape))
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(18.dp).background(b.yellow))
            Spacer(Modifier.width(10.dp))
            Text("CLAUDiA", fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.5.sp)
            Text("  v${app_version()}", fontSize = 11.sp, color = b.muted)
        }
        Spacer(Modifier.width(24.dp))
        // Modell-Leiste: ein Umschalter für alle erkannten Modelle
        Box(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().border(2.dp, b.line, Square).clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(when { model == null -> b.muted; model!!.local -> b.green; model!!.free -> b.yellow; else -> b.blue }))
                Spacer(Modifier.width(10.dp))
                Text(model?.let { "${it.id}  ·  ${it.provider.label}${when { it.local -> ""; it.anonymous -> " · anonym"; it.free -> " · kostenlos"; else -> "" }}" +
                    it.badges.takeIf { b -> b.isNotEmpty() }?.joinToString(" · ", prefix = "  ·  ").orEmpty() }
                    ?: if (discovering) "Suche Modelle …" else "Kein Modell gefunden – Ollama/LM Studio starten oder einen Key eintragen",
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), fontSize = 14.sp)
                Text("▾", fontSize = 14.sp)
            }
            DropdownMenu(open, { open = false }, modifier = Modifier.heightIn(max = 560.dp).widthIn(min = 620.dp)) {
                ModelGroups(models).forEach { (title, list) ->
                    Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = b.muted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    list.forEach { m ->
                        DropdownMenuItem(text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(m.id, fontSize = 13.sp, fontWeight = if (m.key == model?.key) FontWeight.Bold else FontWeight.Normal, maxLines = 1, softWrap = false)
                                if (!m.local) Text("  ${m.provider.label}", fontSize = 11.sp, color = b.muted, maxLines = 1, softWrap = false)
                                if (!m.tools) Text("  ohne Werkzeuge", fontSize = 11.sp, color = b.red, maxLines = 1, softWrap = false)
                                m.badges.forEach { badge -> Badge(badge) }
                            }
                        }, onClick = { app.selectModel(m); open = false })
                    }
                }
                if (models.isEmpty()) DropdownMenuItem(text = { Text("Keine Modelle erkannt") }, onClick = { open = false })
            }
        }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { scope.launch { app.discoverModels() } }, enabled = !discovering) { Text(if (discovering) "Suche …" else "↻ Modelle") }
    }
}

private fun app_version() = app.claudia.AppVersion.NAME

/** Kennung und Unterzeile des Banners im leeren Gespräch. */
const val CHAT_BANNER = "CLAUDiA-Banner"
const val CHAT_SUBLINE = "Persönlicher KI-Coding- & System-Agent – frag etwas zum Arbeitsordner (Strg+Enter sendet)."

/**
 * Gruppen der Modell-Leiste nach Fähigkeit & Verfügbarkeit: lokal → kostenlos mit Key (Tools & Coding) → anonym ohne
 * Anmeldung → weitere kostenlose → kostenpflichtig. Innerhalb nach [LlmModel.sortByCapability].
 */
fun ModelGroups(models: List<LlmModel>): List<Pair<String, List<LlmModel>>> {
    val sorted = LlmModel.sortByCapability(models)
    return app.claudia.llm.Tier.values().map { t -> t.title to sorted.filter { it.tier == t } }.filter { it.second.isNotEmpty() }
}

/** Kleines Kennzeichen (Tools, Coding, Reasoning, Vision, Kontext) im Modell-Dropdown. */
@Composable
private fun Badge(text: String) {
    val b = LocalBauhaus.current
    val c = when (text) { "Tools" -> b.green; "Coding" -> b.blue; "Reasoning" -> b.red; "Vision" -> b.yellow; else -> b.muted }
    Spacer(Modifier.width(6.dp))
    Text(text, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1, softWrap = false,
        modifier = Modifier.border(1.dp, c, Square).padding(horizontal = 4.dp, vertical = 1.dp))
}

// ------------------------------------------------------------------ Chat

const val INPUT_HINT = "Aufgabe für CLAUDiA … (Strg+Enter sendet)"

@Composable
private fun ChatPane(app: Claudia, modifier: Modifier) {
    val b = LocalBauhaus.current
    val events by app.history.events.collectAsState()
    val busy by app.busy.collectAsState()
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val chatFrom by app.chatFrom.collectAsState()
    // Nur das aktuelle Gespräch (ab Start bzw. letztem „Neu“); der vollständige Verlauf bleibt für MCP erhalten
    // Hinweise von Claude Code erscheinen hier als ruhige Zeile (Details in der rechten Leiste)
    val shown = events.filter { it.seq >= chatFrom }
    val started = shown.any { it.kind == HistoryEvent.Kind.PROMPT }
    LaunchedEffect(shown.size) { if (shown.isNotEmpty()) list.animateScrollToItem(shown.size - 1) }
    fun send() { if (input.isNotBlank() && !busy) { app.send(input); input = "" } }
    // Feedback: „Kopiert“ in der Titelzeile (alle Kopierwege), Häkchen am Alles-kopieren-Icon
    val copied = rememberFlash()
    val allCopied = rememberFlash()
    fun copyAll() { if (copy(transcript(shown))) { copied.fire(); allCopied.fire() } }

    Column(modifier.border(2.dp, b.line, Square).background(MaterialTheme.colorScheme.surface)) {
        val fg = onColor(b.accent)
        Row(Modifier.fillMaxWidth().background(b.accent).padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("GESPRÄCH", color = fg, fontWeight = FontWeight.Black, fontSize = 12.sp, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f))
            if (copied.on) Text("✓ $COPIED", color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 6.dp))
            SmallIcon(if (allCopied.on) Icons.Filled.Check else Icons.Filled.ContentCopy,
                COPY_ALL, fg, enabled = shown.isNotEmpty()) { copyAll() }
            SmallIcon(Icons.Filled.DeleteSweep, CLEAR_CHAT, fg, enabled = !busy) { app.newChat() }
        }
        if (!started) {
            // Leeres Gespräch: CLAUDiA-Banner mittig, darunter kurze Unterzeile und Systemmeldungen (z. B. Arbeitsordner)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Banner.TEXT.trimEnd('\n'), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 15.sp,
                        softWrap = false, maxLines = 8, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { contentDescription = CHAT_BANNER })
                    Spacer(Modifier.height(14.dp))
                    Text(CHAT_SUBLINE, color = b.muted, fontSize = 13.sp)
                    shown.takeLast(3).forEach { e ->
                        Spacer(Modifier.height(4.dp))
                        Text(calmLine(e), color = if (e.kind == HistoryEvent.Kind.ERROR) b.red else b.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else Box(Modifier.weight(1f).fillMaxWidth()) {
            // Gewicht an der Box, nicht am SelectionContainer: der reicht es nicht weiter – die Liste nahm sonst die volle
            // Höhe und schob die Eingabezeile aus dem Fenster (nach der ersten Nachricht kein Eingabefeld mehr)
            // Rechtsklick: „Kopieren“ (Auswahl) mit Feedback, dazu „Ganzes Gespräch kopieren“ – erfasst auch weggescrollte Nachrichten,
            // die eine Auswahl in der LazyColumn nicht mehr enthält
            CopyContextMenu(onCopied = { copied.fire() }, extra = listOf(androidx.compose.foundation.ContextMenuItem(COPY_ALL) { copyAll() })) {
                SelectionContainer {
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(shown, key = { it.seq }) { e -> EventCard(e) { copied.fire() } }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(b.line))
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.Bottom) {
            // Hinweistext selbst gezeichnet: der M3-Platzhalter wurde in diesem Layout nicht platziert (Größe 0, unsichtbar)
            Box(Modifier.weight(1f)) {
                OutlinedTextField(input, { input = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 180.dp)
                    .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Enter && it.isCtrlPressed) { send(); true } else false },
                    shape = Square, colors = fieldColors())
                if (input.isEmpty()) Text(INPUT_HINT, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp))
            }
            Spacer(Modifier.width(10.dp))
            if (busy) Button(onClick = { app.stop() }, shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.red, contentColor = onColor(b.red)), modifier = Modifier.height(56.dp)) { Text("Stopp") }
            else Button(onClick = { send() }, shape = Square, enabled = input.isNotBlank(), colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)), modifier = Modifier.height(56.dp)) { Text("Senden") }
        }
    }
}

const val COPY_ALL = "Alles kopieren"
const val CLEAR_CHAT = "Verlauf löschen"
const val COPY_ONE = "Nachricht kopieren"
const val COPIED = "Kopiert"

/** Bezeichnung einer Nachricht (Kopf der Karte und Kopiertext). */
fun eventLabel(e: HistoryEvent): String = when (e.kind) {
    HistoryEvent.Kind.PROMPT -> "DU"
    HistoryEvent.Kind.ANSWER -> "CLAUDiA"
    HistoryEvent.Kind.TOOL_CALL -> "WERKZEUG · ${e.tool}"
    HistoryEvent.Kind.TOOL_RESULT -> "ERGEBNIS · ${e.tool}"
    HistoryEvent.Kind.FILE_CHANGE -> "DATEI GEÄNDERT"
    HistoryEvent.Kind.ERROR -> "FEHLER"
    HistoryEvent.Kind.REVIEW -> "HINWEIS VON CLAUDE CODE"
    else -> "SYSTEM"
}

/** Ruhige Systemzeile: erste Zeile, Hinweise mit Herkunft. */
fun calmLine(e: HistoryEvent): String = (if (e.kind == HistoryEvent.Kind.REVIEW) "Hinweis von Claude Code: " else "") + e.text.lineSequence().first()

/** Ganzes Gespräch als Text (für „Alles kopieren“). */
fun transcript(events: List<HistoryEvent>): String = events.joinToString("\n\n") { e ->
    "${eventLabel(e)}  ${SimpleDateFormat("HH:mm:ss").format(Date(e.timeMs))}\n${e.text}"
}

@Composable
private fun EventCard(e: HistoryEvent, onCopied: () -> Unit) {
    val b = LocalBauhaus.current
    // Systemmeldungen und Hinweise als ruhige, einzeilige Zeile statt als Karte
    if (e.kind == HistoryEvent.Kind.SYSTEM || e.kind == HistoryEvent.Kind.REVIEW) {
        Text("· " + SimpleDateFormat("HH:mm").format(Date(e.timeMs)) + "  " + calmLine(e),
            fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp))
        return
    }
    val mine = rememberFlash()
    val (edge, label) = when (e.kind) {
        HistoryEvent.Kind.PROMPT -> b.accent to "DU"
        HistoryEvent.Kind.ANSWER -> b.ink to "CLAUDiA"
        HistoryEvent.Kind.TOOL_CALL -> b.yellow to "WERKZEUG · ${e.tool}"
        HistoryEvent.Kind.TOOL_RESULT -> b.yellow to "ERGEBNIS · ${e.tool}"
        HistoryEvent.Kind.FILE_CHANGE -> b.green to "DATEI GEÄNDERT"
        HistoryEvent.Kind.ERROR -> b.red to "FEHLER"
        else -> b.muted to "SYSTEM"
    }
    val mono = e.kind == HistoryEvent.Kind.TOOL_CALL || e.kind == HistoryEvent.Kind.TOOL_RESULT
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(edge))
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 2.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label + "  " + SimpleDateFormat("HH:mm:ss").format(Date(e.timeMs)), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = b.muted, letterSpacing = 0.8.sp)
                Spacer(Modifier.weight(1f))
                if (mine.on) Text(COPIED, fontSize = 10.sp, color = b.green, fontWeight = FontWeight.Bold)
                // Kopieren-Icon je Nachricht: wechselt 1,5 s auf ein Häkchen
                androidx.compose.foundation.text.selection.DisableSelection {
                    SmallIcon(if (mine.on) Icons.Filled.Check else Icons.Filled.ContentCopy,
                        "$COPY_ONE ${e.seq}", if (mine.on) b.green else b.muted, size = 13.dp) { if (copy(e.text)) { mine.fire(); onCopied() } }
                }
            }
            val text = if (mono && !expanded && e.text.length > 600) e.text.take(600) + " …" else e.text
            Text(text, fontSize = if (mono) 12.sp else 14.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                modifier = if (mono && e.text.length > 600) Modifier.clickable { expanded = !expanded } else Modifier)
        }
    }
}

// ------------------------------------------------------------------ Seitenleiste

@Composable
private fun SidePane(app: Claudia, pickFolder: () -> File?, theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit,
                     modifier: Modifier) {
    Column(modifier) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ReviewsCard(app)
            WorkspaceCard(app, pickFolder)
            McpServersCard(app)
            BridgeCard(app)
            ModelNotesCard(app)
            InstancesCard(app)
        }
        SideFooter(theme, onTheme, palette, onPalette)
    }
}

/** Breite der rechten Spalte. */
val SIDE_PANE_WIDTH = 248.dp
const val COPYLEFT = "🄯 2026 AHGH"

/** Design-Umschalter: Kontrast-Kreis = System, Sonne = Hell, Mond = Dunkel. */
val THEME_OPTIONS = listOf(
    Triple("SYSTEM", "System", androidx.compose.material.icons.Icons.Filled.Contrast),
    Triple("LIGHT", "Hell", androidx.compose.material.icons.Icons.Filled.LightMode),
    Triple("DARK", "Dunkel", androidx.compose.material.icons.Icons.Filled.DarkMode),
)

/** Deckkraft im Fußbereich: aktive Wahl voll, inaktive abgeblasst. */
const val ACTIVE_ALPHA = 1f
const val INACTIVE_ALPHA = 0.35f

/** Fußbereich der rechten Spalte, minimalistisch und mittig: drei Design-Icons, vier Paletten-Balken, Copyleft – ohne Text, ohne Rahmen. */
@Composable
private fun SideFooter(theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit) {
    val b = LocalBauhaus.current
    val dark = b.paper.luminance() < 0.5f
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            THEME_OPTIONS.forEach { (k, l, icon) ->
                val sel = theme == k
                SmallIcon(icon, "Design: $l", MaterialTheme.colorScheme.onBackground, size = 14.dp,
                    alpha = if (sel) ACTIVE_ALPHA else INACTIVE_ALPHA, selected = sel) { onTheme(k) }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Palette.values().forEach { p ->
                val sel = p == palette
                val shown = p.applyTo(if (dark) BauhausDark else BauhausLight, dark)
                // Je Palette drei Farbstreifen; aktive voll deckend, inaktive abgeblasst, ohne Rahmen
                Tip("Palette ${p.label}") {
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
         content: @Composable ColumnScope.() -> Unit) {
    val b = LocalBauhaus.current
    // Auf-/Zuklappen je Karte ([key] bleibt stabil, auch wenn sich der Titel z. B. durch eine Anzahl ändert)
    var open by remember(key) { mutableStateOf(alert) }
    LaunchedEffect(alert, alertKey) { if (alert) open = true }
    Column(Modifier.fillMaxWidth().border(2.dp, b.line, Square).background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().background(color).clickable { open = !open }.padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.Black, fontSize = 12.sp, letterSpacing = 1.2.sp, color = onColor(color), modifier = Modifier.weight(1f))
            trailing?.invoke()
            Text(if (open) "▲" else "▼", fontSize = 11.sp, color = onColor(color),
                modifier = Modifier.semantics { contentDescription = (if (open) "Einklappen: " else "Ausklappen: ") + key }
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { open = !open }
                    .padding(start = 6.dp))
        }
        if (open) Column(Modifier.padding(12.dp), content = content)
    }
}

@Composable
private fun ReviewsCard(app: Claudia) {
    val b = LocalBauhaus.current
    val reviews by app.reviews.collectAsState()
    if (reviews.isEmpty()) return
    Card("HINWEISE VON CLAUDE CODE (${reviews.size})", b.red, key = "HINWEISE VON CLAUDE CODE", alert = true, alertKey = reviews.size) {
        reviews.asReversed().forEach { r ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 4.dp).size(8.dp).background(when (r.severity) { "critical" -> b.red; "warning" -> b.yellow; else -> b.blue }))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(SimpleDateFormat("HH:mm").format(Date(r.timeMs)), r.severity.uppercase(), r.file?.let { f -> f + (r.line?.let { ":$it" } ?: "") }).joinToString(" · "),
                        fontSize = 10.sp, color = b.muted, fontWeight = FontWeight.Bold)
                    SelectionContainer { Text(r.text, fontSize = 13.sp) }
                    Row {
                        TextButton(onClick = { app.send("Hinweis von Claude Code${r.file?.let { " zu $it" } ?: ""}:\n${r.text}\n\nBitte prüfen und ggf. umsetzen.") }) { Text("An CLAUDiA geben", fontSize = 12.sp) }
                        TextButton(onClick = { app.dismissReview(r) }) { Text("Erledigt", fontSize = 12.sp) }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun WorkspaceCard(app: Claudia, pickFolder: () -> File?) {
    val b = LocalBauhaus.current
    val ws by app.workspace.collectAsState()
    val git by app.git.collectAsState()
    val scope = rememberCoroutineScope()
    Card("ARBEITSORDNER & GIT", b.blue, trailing = {
        Text("↻", color = onColor(b.blue), modifier = Modifier.clickable { scope.launch { app.refreshWorkspace() } }.padding(horizontal = 6.dp))
    }) {
        Text(ws.path, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        TextButton(onClick = { pickFolder()?.let { app.setWorkspace(it) } }, contentPadding = PaddingValues(0.dp)) { Text("Ordner wechseln …", fontSize = 12.sp) }
        if (git.isEmpty()) Text("Kein Git-Repository gefunden.", fontSize = 12.sp, color = b.muted)
        git.forEach { g ->
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (g.dirty) b.yellow else b.green))
                Spacer(Modifier.width(6.dp))
                Text(g.root.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("  ⎇ ${g.branch}" + (g.ahead?.takeIf { it > 0 }?.let { " ↑$it" } ?: "") + (g.behind?.takeIf { it > 0 }?.let { " ↓$it" } ?: ""), fontSize = 12.sp, color = b.muted)
            }
            Text(if (g.dirty) "${g.changed.size} geänderte Datei(en)" else "sauber", fontSize = 11.sp, color = b.muted)
            g.commits.take(3).forEach { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun McpServersCard(app: Claudia) {
    val b = LocalBauhaus.current
    val servers by app.mcp.servers.collectAsState()
    val scope = rememberCoroutineScope()
    var tokenFor by remember { mutableStateOf<String?>(null) }
    val needsToken = servers.count { it.status == McpRegistry.Status.NEEDS_TOKEN }
    Card("MCP-SERVER (EXTERN)", b.yellow, trailing = {
        Text("↻", color = onColor(b.yellow), modifier = Modifier.clickable { scope.launch { app.refreshMcp() } }.padding(horizontal = 6.dp))
    }, alert = needsToken > 0, alertKey = needsToken) {
        if (servers.isEmpty()) Text("Keine bekannten MCP-Server.", fontSize = 12.sp, color = b.muted)
        servers.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(when (s.status) { McpRegistry.Status.CONNECTED -> b.green; McpRegistry.Status.NEEDS_TOKEN -> b.yellow; else -> b.muted }))
                Spacer(Modifier.width(6.dp))
                Text(s.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("  " + when (s.status) { McpRegistry.Status.CONNECTED -> "verbunden · ${s.tools.size} Werkzeuge"; McpRegistry.Status.NEEDS_TOKEN -> "Token nötig"; else -> "nicht erreichbar" },
                    fontSize = 12.sp, color = b.muted)
            }
            Text(s.url, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted)
            if (s.status == McpRegistry.Status.NEEDS_TOKEN) Row {
                if (s.name == "meshchosei") TextButton(onClick = { if (app.mcp.importMeshchoseiToken()) scope.launch { app.mcp.refresh() } }) { Text("Token aus meshchōsei übernehmen", fontSize = 12.sp) }
                TextButton(onClick = { tokenFor = s.name }) { Text("Token eingeben", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
    tokenFor?.let { name ->
        var t by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { tokenFor = null }, shape = Square, title = { Text("Token für „$name“") },
            text = { OutlinedTextField(t, { t = it }, singleLine = true, shape = Square, colors = fieldColors(), visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()) },
            confirmButton = { TextButton(onClick = { app.mcp.setToken(name, t); tokenFor = null; scope.launch { app.mcp.refresh() } }, enabled = t.isNotBlank()) { Text("Speichern") } },
            dismissButton = { TextButton(onClick = { tokenFor = null }) { Text("Abbrechen") } })
    }
}

@Composable
private fun BridgeCard(app: Claudia) {
    val b = LocalBauhaus.current
    var copied by remember { mutableStateOf<String?>(null) }
    val running = app.server.running
    Card("CLAUDE CODE ↔ CLAUDiA", Color(0xFF141414), alert = !running) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (running) b.green else b.red))
            Spacer(Modifier.width(6.dp))
            Text(if (running) app.server.url else "MCP-Server aus (Port ${app.server.port} belegt?)", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        Text("Werkzeuge: get_claudia_status, get_claudia_history, post_claudia_review, claudia_hello, delegate_task", fontSize = 11.sp, color = b.muted)
        Spacer(Modifier.height(6.dp))
        // Schmale Spalte: Knöpfe untereinander, volle Breite
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { copy(McpServer.claudeCodeCommand(app.server.url, app.config.mcpToken)); copied = "Befehl" }, shape = Square, enabled = running,
                modifier = Modifier.fillMaxWidth()) { Text("claude mcp add kopieren", fontSize = 12.sp, maxLines = 1) }
            OutlinedButton(onClick = { copy(McpServer.mcpJson(app.server.url, app.config.mcpToken)); copied = ".mcp.json" }, shape = Square, enabled = running,
                modifier = Modifier.fillMaxWidth()) { Text(".mcp.json kopieren", fontSize = 12.sp, maxLines = 1) }
        }
        copied?.let { Text("$it in die Zwischenablage kopiert (enthält das Token).", fontSize = 11.sp, color = b.green) }
    }
}

/** Modell-Erkennung: Hinweise, Anbieter des Free-LLM-Katalogs (Key-Feld, an/aus) und eigener Endpunkt. */
@Composable
private fun ModelNotesCard(app: Claudia) {
    val b = LocalBauhaus.current
    val notes by app.llmNotes.collectAsState()
    val models by app.models.collectAsState()
    val discovering by app.discovering.collectAsState()
    val providers by app.catalog.providers.collectAsState()
    val sources by app.keySources.collectAsState()
    if (notes.isEmpty()) return
    var keyFor by remember { mutableStateOf<String?>(null) }
    var key by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf(false) }
    // Gar kein LLM gefunden → Karte klappt auf (Key eintragen bzw. Hinweise lesen)
    Card("MODELL-ERKENNUNG", Color(0xFF5E5A52), alert = models.isEmpty() && !discovering) {
        notes.forEach { Text("· $it", fontSize = 12.sp) }
        if (models.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Kein Modell gefunden. Ollama oder LM Studio starten – oder unten einen kostenlosen Key eintragen.", fontSize = 12.sp, color = b.muted)
        }
        Spacer(Modifier.height(8.dp))
        Text("ANBIETER", fontSize = 10.sp, fontWeight = FontWeight.Black, color = b.muted, letterSpacing = 1.sp)
        providers.filter { it.openAi && it.baseUrl.isNotBlank() && '{' !in it.baseUrl }.sortedWith(compareByDescending<app.claudia.llm.CatalogProvider> { it.slug in sources }
            .thenByDescending { it.anonymous }.thenBy { it.name.lowercase() }).forEach { p ->
            val src = sources[p.slug]
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                // An/aus: gefülltes Quadrat = aktiv
                Box(Modifier.semantics { contentDescription = "Anbieter ${p.name}"; selected = p.enabled }.clickable { app.setProviderEnabled(p.slug, !p.enabled) }
                    .padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (p.enabled) (if (src != null || p.anonymous) b.green else b.muted) else Color.Transparent))
                Text(p.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    .alpha(if (p.enabled) 1f else INACTIVE_ALPHA))
                Text(when { src != null -> "Key ✓"; p.anonymous -> "anonym"; else -> "Key" }, fontSize = 11.sp,
                    color = if (src != null) b.green else b.blue,
                    modifier = Modifier.semantics { contentDescription = "Key: ${p.slug}" }.clickable { keyFor = if (keyFor == p.slug) null else p.slug; key = "" }.padding(start = 6.dp))
            }
            if (keyFor == p.slug) Column(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(src?.let { "Key aus: $it" } ?: ("Variable: " + (FreeCatalog.KEY_ENV[p.slug] ?: p.keyEnv.take(1)).joinToString(" / ")), fontSize = 10.sp, color = b.muted)
                p.apiKeyUrl?.let { u -> Text("Key holen: $u", fontSize = 10.sp, color = b.blue, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { copy(u) }) }
                OutlinedTextField(key, { key = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text("API-Key", fontSize = 12.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.setProviderKey(p.slug, key); key = ""; keyFor = null }, enabled = key.isNotBlank(), shape = Square,
                        contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Speichern", fontSize = 12.sp) }
                    if (src == "Konfiguration") TextButton(onClick = { app.setProviderKey(p.slug, ""); keyFor = null }) { Text("Löschen", fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(if (custom) "▲ Eigener Endpunkt" else "▼ Eigener Endpunkt (URL + Key + Modell)", fontSize = 12.sp, color = b.blue,
            modifier = Modifier.clickable { custom = !custom })
        if (custom) CustomEndpointForm(app) { custom = false }
        Spacer(Modifier.height(6.dp))
        Text("Katalog: awesome-freellm-apis" + (app.catalog.updatedAt?.let { " · Stand $it" } ?: " · eingebaut") +
            ". Bearbeitbar in ${app.catalog.file.path.replace(System.getProperty("user.home"), "~")}; Keys in config.properties (nur für dich lesbar).",
            fontSize = 10.sp, color = b.muted)
    }
}

/** Formular „Eigener Endpunkt“: OpenAI-kompatible URL, optional Key, Modell. */
@Composable
private fun CustomEndpointForm(app: Claudia, onDone: () -> Unit) {
    val b = LocalBauhaus.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun field(v: String, set: (String) -> Unit, hint: String, secret: Boolean = false) =
            OutlinedTextField(v, set, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(hint, fontSize = 12.sp) },
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        field(name, { name = it }, "Name (optional)")
        field(url, { url = it }, "https://…/v1")
        field(key, { key = it }, "Key (leer = ohne)", secret = true)
        field(model, { model = it }, "Modell-ID")
        error?.let { Text(it, fontSize = 11.sp, color = b.red) }
        OutlinedButton(onClick = {
            runCatching { app.addCustomEndpoint(name, url, key, model) }.onSuccess { onDone() }.onFailure { error = it.message }
        }, enabled = url.isNotBlank() && model.isNotBlank(), shape = Square, modifier = Modifier.fillMaxWidth()) { Text("Hinzufügen", fontSize = 12.sp) }
    }
}

/** Schwester-Instanzen (per `claudia_hello` erkannt) und diese Instanz. */
@Composable
private fun InstancesCard(app: Claudia) {
    val b = LocalBauhaus.current
    val peers by app.peers.peers.collectAsState()
    val scope = rememberCoroutineScope()
    Card("CLAUDiA-INSTANZEN (${peers.size + 1})", b.green, key = "CLAUDiA-INSTANZEN", trailing = {
        Text("↻", color = onColor(b.green), modifier = Modifier.clickable { scope.launch { runCatching { app.peers.refresh() } } }.padding(horizontal = 6.dp))
    }) {
        Text("Diese: ${app.instances.selfId} · Port ${app.server.actualPort}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        if (peers.isEmpty()) Text("Keine Schwester-Instanz. Eine weitere CLAUDiA nimmt automatisch den nächsten freien Port " +
            "(${McpServer.DEFAULT_PORT}–${McpServer.DEFAULT_PORT + McpServer.RANGE_SIZE - 1}) und meldet sich hier per claudia_hello.", fontSize = 11.sp, color = b.muted)
        peers.forEach { p ->
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (p.ready) b.green else b.yellow))
                Spacer(Modifier.width(6.dp))
                Text(p.id, fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                Text("  Port ${p.port} · ${if (p.ready) "frei" else "beschäftigt"}", fontSize = 12.sp, color = b.muted)
            }
            Text(p.model ?: "kein Modell", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            p.workspace?.let { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.height(4.dp))
        Text("CLAUDiA kann freien Schwestern mit delegate_task Teilaufträge geben.", fontSize = 10.sp, color = b.muted)
    }
}

// ------------------------------------------------------------------ Freigabe-Dialog

@Composable
private fun ConfirmDialog(app: Claudia) {
    val b = LocalBauhaus.current
    val p by app.pending.collectAsState()
    val (req, _) = p ?: return
    AlertDialog(onDismissRequest = {}, shape = Square,
        title = { Text(if (req.critical) "⚠ Kritische Aktion bestätigen" else "Aktion bestätigen", color = if (req.critical) b.red else MaterialTheme.colorScheme.onSurface) },
        text = {
            Column {
                Text(req.summary, fontWeight = FontWeight.Bold)
                Text("Werkzeug: ${req.tool}", fontSize = 12.sp, color = b.muted)
                if (req.detail.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(req.detail.take(6000), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp))
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (req.grantable) OutlinedButton(onClick = { app.answer(true, forTask = true) }, shape = Square) {
                    Column {
                        Text("Für diese Aufgabe erlauben")
                        Text(req.grantLabel(), fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Button(onClick = { app.answer(true) }, shape = Square, colors = ButtonDefaults.buttonColors(containerColor = if (req.critical) b.red else b.accent, contentColor = onColor(if (req.critical) b.red else b.accent))) { Text("Erlauben") }
            }
        },
        dismissButton = { OutlinedButton(onClick = { app.answer(false) }, shape = Square) { Text("Ablehnen") } })
}

// ------------------------------------------------------------------ Start-Hinweis (erster Start je Version)

const val DISCLAIMER_ACCEPT = "Verstanden – CLAUDiA starten"

/** Start-Hinweis mit dem CLAUDiA-Banner. Erscheint, bis er für diese Version bestätigt wurde. */
@Composable
fun StartDisclaimer(onAccept: () -> Unit, onQuit: () -> Unit) {
    val b = LocalBauhaus.current
    AlertDialog(onDismissRequest = {}, shape = Square,
        title = { Text("Willkommen bei CLAUDiA ${app.claudia.AppVersion.NAME}", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                // Banner ungebrochen und einfarbig in Monospace; zu breit → waagerecht scrollen statt umbrechen
                Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp)
                    .horizontalScroll(rememberScrollState())) {
                    Text(app.claudia.Banner.TEXT.trimEnd('\n'), fontFamily = FontFamily.Monospace, fontSize = 8.5.sp, lineHeight = 10.5.sp,
                        softWrap = false, maxLines = 8, color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.height(12.dp))
                Text(app.claudia.Banner.DISCLAIMER, fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(onClick = onAccept, shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent))) {
                Text(DISCLAIMER_ACCEPT)
            }
        },
        dismissButton = { OutlinedButton(onClick = onQuit, shape = Square) { Text("Beenden") } })
}
