package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.i18n.tr

/** Kennungen des Editor-Layers (Tests, Barrierefreiheit). */
const val CONFIG_EDITOR = "Konfig-Editor"
const val CONFIG_EDITOR_TEXT = "Konfig-Editor Text"
const val EDITOR_UNDO = "Rückgängig"
const val EDITOR_REDO = "Wiederholen"
const val EDITOR_COPY = "Kopieren"
const val EDITOR_PASTE = "Einfügen"
const val EDITOR_CANCEL = "Abbrechen"
const val EDITOR_SAVE = "Speichern"
const val EDITOR_CHECK = "Prüfen"
const val EDITOR_CHECK_RESULT = "Prüfergebnis"
const val EDITOR_APPLY = "Vorschlag übernehmen"

/**
 * Großer Bauhaus-Editor-Layer über dem Gespräch für Konfigurationsdateien (Katalog-Quellen, CLI-Backends, Gedächtnis):
 * ruhiger Papier-/Dunkel-Hintergrund, Monospace mit Zeilennummern, Bildlaufleisten; Kopfzeile mit Rückgängig, Wiederholen,
 * Kopieren, Einfügen, Abbrechen, Speichern. Tasten: Strg+Z / Strg+Y (bzw. Strg+Umschalt+Z), Strg+S, Esc.
 */
@Composable
fun ConfigEditorLayer(app: Claudia, doc: Claudia.ConfigDoc, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val hist = remember(doc) { EditorHistory(doc.text) }
    var value by remember(doc) { mutableStateOf(TextFieldValue(doc.text)) }
    var tick by remember(doc) { mutableStateOf(0) }          // Neuzeichnen nach Verlaufs-Änderungen (Knöpfe an/aus)
    var errors by remember(doc) { mutableStateOf<List<String>>(emptyList()) }
    var status by remember(doc) { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    var check by remember(doc) { mutableStateOf<app.claudia.ConfigChecker.Result?>(null) }
    var checking by remember(doc) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(doc) { runCatching { focus.requestFocus() } }

    fun apply(text: String, cursor: Int) { value = TextFieldValue(text, TextRange(cursor.coerceIn(0, text.length))); tick++ }
    fun undo() { if (hist.undo()) apply(hist.text, value.selection.start) }
    fun redo() { if (hist.redo()) apply(hist.text, value.selection.start) }
    fun copySel() {
        val sel = value.selection
        val t = if (sel.collapsed) value.text else value.text.substring(sel.min, sel.max)
        status = if (copy(t)) (if (sel.collapsed) tr("Ganzer Text kopiert.") else tr("Auswahl kopiert.")) else tr("Zwischenablage nicht verfügbar.")
    }
    fun paste() {
        val clip = Clip.source() ?: run { status = tr("Zwischenablage ist leer."); return }
        val sel = value.selection
        val t = value.text.replaceRange(sel.min, sel.max, clip)
        hist.checkpoint(); hist.edit(t); hist.checkpoint()
        apply(t, sel.min + clip.length)
        status = null
    }
    fun runCheck() {
        if (checking) return
        checking = true; check = null
        val text = value.text
        scope.launch { try { check = app.checkConfig(text) } finally { checking = false } }
    }
    fun applySuggestion(s: String) { hist.checkpoint(); hist.edit(s); hist.checkpoint(); apply(s, 0); status = tr("Vorschlag übernommen – mit Rückgängig zurück."); check = check?.copy(suggestion = null) }
    fun save() {
        if (doc.remote != null) { val t = value.text; status = tr("Speichere auf dem Server …"); scope.launch { errors = app.saveRemoteFile(t); status = null } }
        else { errors = app.saveConfig(value.text); if (errors.isNotEmpty()) status = null }
    }

    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 21.sp, color = b.ink)
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    // Knopf-Zustände hängen am Verlauf – über tick neu berechnen
    val canUndo = tick.let { hist.canUndo }; val canRedo = tick.let { hist.canRedo }; val dirty = tick.let { hist.dirty }

    Column(modifier.fillMaxSize().border(2.dp, b.line, Square).background(b.paper)
        // Klicks auf freie Flächen nicht an das verdeckte Gespräch durchreichen
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { runCatching { focus.requestFocus() } }
        .semantics { contentDescription = CONFIG_EDITOR }
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val ctrl = e.isCtrlPressed || e.isMetaPressed
            when {
                ctrl && e.key == Key.Z && !e.isShiftPressed -> { undo(); true }
                ctrl && (e.key == Key.Y || (e.key == Key.Z && e.isShiftPressed)) -> { redo(); true }
                ctrl && e.key == Key.S -> { save(); true }
                e.key == Key.Escape -> { app.closeConfig(); true }
                else -> false
            }
        }) {
        // Kopfzeile: Bauhaus-Akzent links, Titel + Pfad, sechs Knöpfe
        Row(Modifier.fillMaxWidth().background(MaterialTheme3.surface()).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(b.accent))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(tr(doc.title) + if (dirty) "  •" else "", fontWeight = FontWeight.Black, fontSize = 13.sp, letterSpacing = 1.2.sp, maxLines = 1)
                Text(doc.remote?.let { "${it.peerId}:${it.path}" } ?: doc.file.path.replace(System.getProperty("user.home"), "~"), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = b.muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SmallIcon(Icons.Filled.Undo, tr(EDITOR_UNDO) + " (Strg+Z)", b.ink, enabled = canUndo, size = 20.dp, id = EDITOR_UNDO) { undo() }
            SmallIcon(Icons.Filled.Redo, tr(EDITOR_REDO) + " (Strg+Y)", b.ink, enabled = canRedo, size = 20.dp, id = EDITOR_REDO) { redo() }
            Spacer(Modifier.width(6.dp))
            SmallIcon(Icons.Filled.ContentCopy, tr("Kopieren (Auswahl oder alles)"), b.ink, size = 20.dp, id = EDITOR_COPY) { copySel() }
            SmallIcon(Icons.Filled.ContentPaste, tr(EDITOR_PASTE), b.ink, size = 20.dp, id = EDITOR_PASTE) { paste() }
            Spacer(Modifier.width(10.dp))
            if (doc.remote == null) OutlinedButton(onClick = { runCheck() }, enabled = !checking, shape = Square, contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.semantics { contentDescription = EDITOR_CHECK }) { Text(if (checking) tr("Prüfe …") else tr(EDITOR_CHECK), fontSize = 12.sp) }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = { app.closeConfig() }, shape = Square, contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.semantics { contentDescription = EDITOR_CANCEL }) { Text(tr(EDITOR_CANCEL), fontSize = 12.sp) }
            Spacer(Modifier.width(6.dp))
            Button(onClick = { save() }, shape = Square, contentPadding = PaddingValues(horizontal = 14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
                modifier = Modifier.padding(end = 10.dp).semantics { contentDescription = EDITOR_SAVE }) { Text(tr(EDITOR_SAVE), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(b.line))
        Text(doc.hint, fontSize = 12.sp, color = b.muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        errors.forEach { Text(it, fontSize = 12.sp, color = b.red, modifier = Modifier.padding(horizontal = 14.dp)) }
        status?.let { Text(it, fontSize = 12.sp, color = b.green, modifier = Modifier.padding(horizontal = 14.dp)) }
        // Textbereich: Zeilennummern + Text (ohne Umbruch, damit die Nummern stimmen), beide Richtungen scrollbar
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
            Row(Modifier.fillMaxSize().verticalScroll(vScroll).padding(end = 12.dp, bottom = 12.dp)) {
                val lines = value.text.count { it == '\n' } + 1
                Text((1..lines).joinToString("\n"), style = mono.copy(color = b.muted, textAlign = TextAlign.End),
                    modifier = Modifier.width(52.dp).padding(end = 10.dp))
                Box(Modifier.width(1.dp).fillMaxHeight().background(b.line))
                Box(Modifier.weight(1f).horizontalScroll(hScroll).padding(start = 12.dp)) {
                    BasicTextField(value, { v -> if (v.text != value.text) { hist.edit(v.text); tick++ }; value = v }, textStyle = mono,
                        cursorBrush = SolidColor(b.accent),
                        modifier = Modifier.focusRequester(focus).defaultMinSize(minWidth = 600.dp).semantics { contentDescription = CONFIG_EDITOR_TEXT })
                }
            }
            androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(vScroll),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bauhausScrollbarStyle())
            androidx.compose.foundation.HorizontalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(hScroll),
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 64.dp, end = 12.dp), style = bauhausScrollbarStyle())
        }
        if (checking || check != null) CheckPanel(check, checking) { applySuggestion(it) }
        Text(tr("Strg+Z rückgängig · Strg+Y wiederholen · Strg+S speichern · Esc abbrechen"), fontSize = 11.sp, color = b.muted,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

/** Prüfergebnis unter dem Textfeld: lokale Befunde (farbig), Einschätzung des Modells, ggf. „Vorschlag übernehmen“. */
@Composable
private fun CheckPanel(r: app.claudia.ConfigChecker.Result?, checking: Boolean, onApply: (String) -> Unit) {
    val b = LocalBauhaus.current
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).border(1.dp, b.line).background(MaterialTheme3.surface())
        .semantics { contentDescription = EDITOR_CHECK_RESULT }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("PRÜFERGEBNIS"), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, color = b.muted, modifier = Modifier.weight(1f))
            r?.suggestion?.let { s ->
                Button(onClick = { onApply(s) }, shape = Square, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.height(28.dp)
                    .semantics { contentDescription = EDITOR_APPLY },
                    colors = ButtonDefaults.buttonColors(containerColor = b.green, contentColor = onColor(b.green))) { Text(tr(EDITOR_APPLY), fontSize = 11.sp) }
            }
        }
        Column(Modifier.verticalScroll(scroll).padding(start = 14.dp, end = 14.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (checking && r == null) Text(tr("Prüfe lokal und frage das gewählte Modell …"), fontSize = 12.sp, color = b.muted)
            r?.findings?.forEach { f ->
                val (mark, color) = when (f.level) {
                    app.claudia.ConfigChecker.Level.OK -> "✓" to b.green
                    app.claudia.ConfigChecker.Level.INFO -> "·" to b.muted
                    app.claudia.ConfigChecker.Level.WARN -> "!" to b.yellow
                    app.claudia.ConfigChecker.Level.ERROR -> "✗" to b.red
                }
                Row {
                    Text(mark, fontSize = 12.sp, fontWeight = FontWeight.Black, color = color, modifier = Modifier.width(16.dp))
                    Text((f.line?.let { tr("Zeile {0}: ", it) } ?: "") + f.message, fontSize = 12.sp)
                }
            }
            r?.llmError?.let { Text(it, fontSize = 12.sp, color = b.muted) }
            r?.llmAnswer?.let { a ->
                Spacer(Modifier.height(4.dp))
                Text(tr("Einschätzung von {0}:", r.llmModel ?: "?"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = b.muted)
                Text(a, fontSize = 12.sp)
            }
        }
    }
}

/** Kleine Hilfe für die Kartenfarbe der Kopfzeile. */
private object MaterialTheme3 {
    @Composable fun surface() = androidx.compose.material3.MaterialTheme.colorScheme.surface
}
