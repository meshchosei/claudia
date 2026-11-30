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
import app.claudia.llm.Provider
import app.claudia.mcp.McpRegistry
import app.claudia.mcp.McpServer
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

fun copy(text: String) = runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }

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
                Text(model?.let { "${it.id}  ·  ${it.provider.label}${if (it.free && !it.local) " · kostenlos" else ""}" }
                    ?: if (discovering) "Suche Modelle …" else "Kein Modell gefunden – Ollama/LM Studio starten oder OPENROUTER_API_KEY setzen",
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), fontSize = 14.sp)
                Text("▾", fontSize = 14.sp)
            }
            DropdownMenu(open, { open = false }, modifier = Modifier.heightIn(max = 520.dp)) {
                ModelGroups(models).forEach { (title, list) ->
                    Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = b.muted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    list.forEach { m ->
                        DropdownMenuItem(text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(m.id, fontSize = 13.sp, fontWeight = if (m.key == model?.key) FontWeight.Bold else FontWeight.Normal)
                                if (!m.tools) Text("  ohne Werkzeuge", fontSize = 11.sp, color = b.red)
                                if (m.coder) Text("  Coder", fontSize = 11.sp, color = b.blue)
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

/** Gruppen der Modell-Leiste: lokal → OpenRouter kostenlos → OpenRouter Standard. */
fun ModelGroups(models: List<LlmModel>): List<Pair<String, List<LlmModel>>> = listOf(
    "LOKAL" to models.filter { it.local },
    "OPENROUTER · KOSTENLOS" to models.filter { it.provider == Provider.OPENROUTER && it.free },
    "OPENROUTER · STANDARD (kostenpflichtig)" to models.filter { it.provider == Provider.OPENROUTER && !it.free },
).filter { it.second.isNotEmpty() }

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
    val shown = events.filter { it.kind != HistoryEvent.Kind.REVIEW && it.seq >= chatFrom }
    val started = shown.any { it.kind == HistoryEvent.Kind.PROMPT }
    LaunchedEffect(shown.size) { if (shown.isNotEmpty()) list.animateScrollToItem(shown.size - 1) }
    fun send() { if (input.isNotBlank() && !busy) { app.send(input); input = "" } }

    Column(modifier.border(2.dp, b.line, Square).background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().background(b.accent).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("GESPRÄCH", color = onColor(b.accent), fontWeight = FontWeight.Black, fontSize = 12.sp, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f))
            Text("Neu", color = onColor(b.accent), fontSize = 12.sp, modifier = Modifier.clickable(enabled = !busy) { app.newChat() }.padding(horizontal = 6.dp))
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
                        Text(e.text, color = if (e.kind == HistoryEvent.Kind.ERROR) b.red else b.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else Box(Modifier.weight(1f).fillMaxWidth()) {
            // Gewicht an der Box, nicht am SelectionContainer: der reicht es nicht weiter – die Liste nahm sonst die volle
            // Höhe und schob die Eingabezeile aus dem Fenster (nach der ersten Nachricht kein Eingabefeld mehr)
            SelectionContainer {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shown) { e -> EventCard(e) }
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

@Composable
private fun EventCard(e: HistoryEvent) {
    val b = LocalBauhaus.current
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
            Text(label + "  " + SimpleDateFormat("HH:mm:ss").format(Date(e.timeMs)), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = b.muted, letterSpacing = 0.8.sp)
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

/** Fußbereich der rechten Spalte, kompakt und mittig: Design-Umschalter, vier Paletten-Balken, Copyleft. */
@Composable
private fun SideFooter(theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit) {
    val b = LocalBauhaus.current
    val dark = b.paper.luminance() < 0.5f
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.border(1.dp, b.line, Square)) {
            THEME_OPTIONS.forEach { (k, l, icon) ->
                val sel = theme == k
                val fg = if (sel) onColor(b.accent) else MaterialTheme.colorScheme.onSurface
                Row(Modifier.background(if (sel) b.accent else Color.Transparent).clickable { onTheme(k) }
                    .semantics { selected = sel }.padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(3.dp))
                    // lineHeight = Schriftgröße: Text sitzt mittig neben dem Icon (Standard-Zeilenhöhe schob ihn nach unten)
                    Text(l, fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = fg)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Palette.values().forEach { p ->
                val sel = p == palette
                val shown = p.applyTo(if (dark) BauhausDark else BauhausLight, dark)
                // Je Palette drei Farbstreifen; gewählte etwas höher und umrandet
                Row(Modifier.semantics { contentDescription = "Palette ${p.label}"; selected = sel }
                    .clickable { onPalette(p) }.padding(vertical = 2.dp)
                    .size(width = 36.dp, height = if (sel) 11.dp else 7.dp)
                    .then(if (sel) Modifier.border(1.5.dp, MaterialTheme.colorScheme.onBackground) else Modifier)) {
                    listOf(shown.red, shown.blue, shown.yellow).forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(c)) }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(COPYLEFT, fontSize = 10.sp, color = b.muted)
    }
}

@Composable
fun Card(title: String, color: Color, trailing: (@Composable () -> Unit)? = null, key: String = title, content: @Composable ColumnScope.() -> Unit) {
    val b = LocalBauhaus.current
    // Auf-/Zuklappen je Karte ([key] bleibt stabil, auch wenn sich der Titel z. B. durch eine Anzahl ändert)
    var open by remember(key) { mutableStateOf(true) }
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
    Card("HINWEISE VON CLAUDE CODE (${reviews.size})", b.red, key = "HINWEISE VON CLAUDE CODE") {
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
    Card("MCP-SERVER (EXTERN)", b.yellow, trailing = {
        Text("↻", color = onColor(b.yellow), modifier = Modifier.clickable { scope.launch { app.mcp.refresh() } }.padding(horizontal = 6.dp))
    }) {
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
    Card("CLAUDE CODE ↔ CLAUDiA", Color(0xFF141414)) {
        val running = app.server.running
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (running) b.green else b.red))
            Spacer(Modifier.width(6.dp))
            Text(if (running) app.server.url else "MCP-Server aus (Port ${app.server.port} belegt?)", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        Text("Werkzeuge: get_claudia_status, get_claudia_history, post_claudia_review", fontSize = 11.sp, color = b.muted)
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

@Composable
private fun ModelNotesCard(app: Claudia) {
    val b = LocalBauhaus.current
    val notes by app.llmNotes.collectAsState()
    val models by app.models.collectAsState()
    if (notes.isEmpty()) return
    var key by remember { mutableStateOf("") }
    Card("MODELL-ERKENNUNG", Color(0xFF5E5A52)) {
        notes.forEach { Text("· $it", fontSize = 12.sp) }
        if (!app.hasOpenRouterKey) {
            Spacer(Modifier.height(8.dp))
            Text(if (models.isEmpty()) "Kein Modell gefunden. Ollama oder LM Studio starten – oder einen OpenRouter-Key eintragen (kostenlose Modelle):"
                else "Optional: OpenRouter-Key für kostenlose Cloud-Modelle:", fontSize = 12.sp, color = b.muted)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(key, { key = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(), placeholder = { Text("sk-or-v1-…", fontSize = 12.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                OutlinedButton(onClick = { app.setOpenRouterKey(key); key = "" }, enabled = key.trim().startsWith("sk-"), shape = Square,
                    modifier = Modifier.fillMaxWidth()) { Text("Übernehmen", fontSize = 12.sp) }
            }
            Text("Gespeichert in ~/.config/claudia/config.properties (nur für dich lesbar).", fontSize = 10.sp, color = b.muted)
        }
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
