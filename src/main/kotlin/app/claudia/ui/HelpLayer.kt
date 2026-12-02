package app.claudia.ui

import androidx.compose.ui.input.pointer.pointerHoverIcon
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.Help
import app.claudia.i18n.tr

/** Kennungen (Tests, Barrierefreiheit). */
const val HELP_BUTTON = "Hilfe öffnen"
const val HELP_LAYER = "Hilfe"
const val HELP_CLOSE = "Hilfe schließen"
const val HELP_NAV = "Hilfe: "
const val HELP_SEARCH = "Hilfe durchsuchen"
const val HELP_ENTRY = "Hilfe-Eintrag "
const val HELP_HANDBOOK = "Handbuch"
const val SLASH_SUGGEST = "Befehl vorschlagen "
/** Kapitel-Überschrift „## 6. Titel“ (auch „## 5a. …“) und Eintrag im Inhaltsverzeichnis „6. Titel“. */
val HANDBOOK_CHAPTER_RE = Regex("""^## (\d+[a-z]?)\. (.+)$""")
val HANDBOOK_FENCE_RE = Regex("""^```[A-Za-z0-9_+-]*$""")
val HANDBOOK_TOC_RE = Regex("""^(\d+[a-z]?)\. (.+)$""")
const val HANDBOOK_TOC = "Inhalt: Kapitel "
const val HANDBOOK_CHAPTER = "Kapitel "

/**
 * Hilfe-Overlay über dem Gespräch („?“ oben rechts, F1, Esc schließt): links die Abschnitte (eigene /befehle,
 * Tastenkürzel, Werkzeuge, MCP-Werkzeuge, Kommandozeile, Dateien & Orte, Handbuch), rechts der Inhalt; oben eine Suche
 * über alles einschließlich des eingebetteten HANDBUCH.md.
 */
@Composable
fun HelpLayer(app: Claudia, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val sections = remember { Help.sections(app) }
    val handbook = remember { Help.handbook() }
    var query by remember { mutableStateOf("") }
    val titles = sections.map { it.title } + tr(HELP_HANDBOOK)
    // `?` und F1 öffnen direkt das Handbuch (letzter Abschnitt)
    val toHandbook by app.helpHandbook.collectAsState()
    var tab by remember(toHandbook) { mutableStateOf(if (toHandbook) titles.lastIndex else 0) }
    Column(modifier.fillMaxSize().border(2.dp, b.line, Square).background(b.paper)
        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { app.closeHelp(); true } else false }
        .focusRequester(focus).focusable()
        .semantics { contentDescription = HELP_LAYER }) {
        val bar = MaterialTheme.colorScheme.surface
        Row(Modifier.fillMaxWidth().background(bar).height(IntrinsicSize.Min).semantics { contentDescription = CARD_BAR + "HILFE" }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(b.blue))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(tr("HILFE"), style = BarTitleStyle.copy(fontSize = 13.sp), color = b.ink)
                Text(tr("Alle Befehle, Werkzeuge, Tastenkürzel und das Handbuch"), fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // Suchfeld auf eigener heller/dunkler Fläche – auf der Farbleiste gut lesbar
            CompactField(query, { query = it }, singleLine = true, shape = Square, colors = fieldColors(),
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(tr("Suchen …"), fontSize = 12.sp) },
                modifier = Modifier.width(260.dp).padding(vertical = 6.dp).background(MaterialTheme.colorScheme.surface).semantics { contentDescription = HELP_SEARCH })
            BarButton(tr("Fertig"), bar, Modifier.padding(horizontal = 10.dp).semantics { contentDescription = HELP_CLOSE }) { app.closeHelp() }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(b.line))
        Row(Modifier.weight(1f).fillMaxWidth()) {
            NavColumn {
                titles.forEachIndexed { i, t ->
                    val (icon, tint, sub) = helpNavItem(i, titles.size, b)
                    NavItem(icon, tint, t, tr(sub), i == tab && query.isBlank(), HELP_NAV + t) { tab = i; query = "" }
                }
            }
            Box(Modifier.width(2.dp).fillMaxHeight().background(b.line))
            val scroll = rememberScrollState()
            LaunchedEffect(tab, query) { scroll.scrollTo(0) }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                SelectionContainer {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 20.dp, end = 24.dp, top = 14.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val q = query.trim()
                        when {
                            q.isNotEmpty() -> SearchResults(sections, handbook, q)
                            tab < sections.size -> SectionContent(sections[tab])
                            else -> Handbook(handbook, scroll)
                        }
                    }
                }
                androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bauhausScrollbarStyle())
            }
        }
    }
}

/** Icon, Bauhaus-Farbe und Untertitel der Hilfe-Abschnitte (Reihenfolge wie [Help.sections], zuletzt das Handbuch). */
fun helpNavItem(i: Int, count: Int, b: Bauhaus): Triple<androidx.compose.ui.graphics.vector.ImageVector, Color, String> {
    val I = androidx.compose.material.icons.Icons.Filled
    return if (i == count - 1) Triple(I.MenuBook, b.blue, "Komplette Anleitung") else when (i) {
        0 -> Triple(I.Terminal, b.red, "Eigene Makros & /help")
        1 -> Triple(I.Keyboard, b.yellow, "F1, F2, Strg+N, Esc …")
        2 -> Triple(I.Build, b.blue, "Was die Schwester kann")
        3 -> Triple(I.Hub, b.yellow, "Für andere Programme")
        4 -> Triple(I.Code, b.green, "Optionen & Headless")
        else -> Triple(I.Folder, b.red, "Einstellungen & Daten")
    }
}

@Composable
private fun SectionContent(s: Help.Section) {
    val b = LocalBauhaus.current
    Text(s.title.uppercase(), fontWeight = FontWeight.Black, fontSize = 12.sp, letterSpacing = 1.sp, color = b.muted)
    if (s.entries.isEmpty() && s.block == null) Text(tr("(nichts vorhanden)"), fontSize = 12.sp, color = b.muted)
    s.entries.forEach { EntryRow(it) }
    s.block?.let { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp) }
}

@Composable
private fun EntryRow(e: Help.Entry) {
    val b = LocalBauhaus.current
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = HELP_ENTRY + e.key }) {
        Text(e.key, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.width(260.dp),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(e.text, fontSize = 12.sp, color = b.ink, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SearchResults(sections: List<Help.Section>, handbook: String?, q: String) {
    val b = LocalBauhaus.current
    var hits = 0
    sections.forEach { s ->
        val found = s.entries.filter { it.key.contains(q, true) || it.text.contains(q, true) }
        val blockLines = s.block?.lines()?.filter { it.contains(q, true) }.orEmpty()
        if (found.isNotEmpty() || blockLines.isNotEmpty()) {
            Text(s.title.uppercase(), fontWeight = FontWeight.Black, fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
            found.forEach { EntryRow(it) }
            blockLines.forEach { Text(it.trim(), fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
            hits += found.size + blockLines.size
        }
    }
    val paras = handbook?.split(Regex("\n\\s*\n"))?.filter { it.contains(q, true) }.orEmpty()
    if (paras.isNotEmpty()) {
        Text(tr(HELP_HANDBOOK).uppercase(), fontWeight = FontWeight.Black, fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
        paras.take(30).forEach { Text(it.trim(), fontSize = 12.sp) }
        hits += paras.size
    }
    if (hits == 0) Text(tr("Keine Treffer für „{0}“", q), fontSize = 12.sp, color = b.muted)
}

/** HANDBUCH.md gesetzt: Überschriften, Absätze mit **fett** und `Code`, Tabellen als Spalten, Code-Blöcke in Festbreite. */
@Composable
internal fun Handbook(text: String?, scroll: androidx.compose.foundation.ScrollState? = null) {
    val b = LocalBauhaus.current
    if (text == null) { Text(tr("Handbuch nicht im Paket – siehe HANDBUCH.md in den Quellen."), fontSize = 12.sp, color = b.muted); return }
    val scope = rememberCoroutineScope()
    // Position jedes Kapitels („## 7. …“) im Scroll-Inhalt – Ziel der anklickbaren Einträge im Inhaltsverzeichnis.
    // Schlüssel ist die Kapitelnummer als Text (robust auch für „5a“), zusätzlich der Titel als Rückfallebene.
    val chapterY = remember { mutableMapOf<String, Int>() }
    var code = false
    var inToc = false
    text.lines().forEach { l ->
        // nur eine reine Zaun-Zeile („```“ bzw. „```bash“) öffnet/schließt Code – nicht Inline-Code am Zeilenanfang
        val fence = HANDBOOK_FENCE_RE.matches(l.trim())
        val chapter = if (code || fence) null else HANDBOOK_CHAPTER_RE.find(l)?.groupValues
        val tocEntry = if (inToc && !code && !fence) HANDBOOK_TOC_RE.find(l.trim())?.groupValues else null
        when {
            fence -> code = !code
            code -> Text(l, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp, color = b.ink,
                modifier = Modifier.fillMaxWidth().background(b.line.copy(alpha = 0.25f)).padding(horizontal = 8.dp))
            l.startsWith("## ") && l.removePrefix("## ").trim() == "Inhalt" -> { inToc = true
                Text(l.removePrefix("## "), fontSize = 16.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 12.dp)) }
            tocEntry != null -> {
                val (n, title) = tocEntry[1] to tocEntry[2].trim()
                // ganze Zeile klickbar (Hand-Zeiger), Ziel über Nummer, sonst über den Titel
                Text("$n. $title", fontSize = 12.sp, lineHeight = 17.sp, color = b.blue,
                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                        .semantics { contentDescription = HANDBOOK_TOC + n }.clickable {
                            (chapterY[n] ?: chapterY["t:$title"])?.let { y -> scope.launch { scroll?.animateScrollTo(y) } }
                        })
            }
            chapter != null -> { inToc = false
                val (n, title) = chapter[1] to chapter[2].trim()
                Text(l.removePrefix("## "), fontSize = 16.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 12.dp)
                    .semantics { contentDescription = HANDBOOK_CHAPTER + n }
                    .onGloballyPositioned { val y = it.positionInParent().y.toInt(); chapterY[n] = y; chapterY["t:$title"] = y }) }
            l.startsWith("# ") -> Text(l.removePrefix("# "), fontSize = 20.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 8.dp))
            l.startsWith("## ") -> Text(l.removePrefix("## "), fontSize = 16.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 12.dp))
            l.startsWith("### ") -> Text(l.removePrefix("### "), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            l.trim() == "---" -> Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(1.dp).background(b.line))
            Regex("""^\|[\s:|-]+\|$""").matches(l.trim()) -> {}                                // Tabellen-Trennzeile
            l.trimStart().startsWith("|") -> {
                val cells = l.trim().removePrefix("|").removeSuffix("|").split(Regex("""(?<!\\)\|""")).map { it.trim().replace("\\|", "|") }
                Row(Modifier.fillMaxWidth().border(0.5.dp, b.line).padding(horizontal = 6.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    cells.forEachIndexed { i, c -> Text(inline(c), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(if (i == 0 && cells.size > 1) 0.8f else 1.2f)) }
                }
            }
            l.isBlank() -> {}
            else -> Text(inline(l), fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

/** Inline-Markdown: **fett** und `Code` (Festbreite); die Markierungszeichen verschwinden. */
private fun inline(s: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    var i = 0
    val re = Regex("""\*\*(.+?)\*\*|`([^`]+)`""")
    re.findAll(s).forEach { m ->
        append(s.substring(i, m.range.first))
        if (m.groupValues[1].isNotEmpty()) withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)) { append(m.groupValues[1]) }
        else withStyle(androidx.compose.ui.text.SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x22888888))) { append(m.groupValues[2]) }
        i = m.range.last + 1
    }
    append(s.substring(i))
}

/** Über dem Eingabefeld: passende /befehle, sobald die Eingabe mit „/“ beginnt (Klick übernimmt den Namen). */
@Composable
fun SlashSuggestions(app: Claudia, input: String, onPick: (String) -> Unit) {
    val b = LocalBauhaus.current
    val m = Regex("""^/([A-Za-z0-9_-]*)$""").find(input.trimEnd().takeIf { !it.contains(' ') } ?: return) ?: return
    val prefix = m.groupValues[1].lowercase()
    val cmds = remember(input) { app.slash.list().filter { it.name.startsWith(prefix) } }.map { "/${it.name}" to it.summary } +
        listOf("/help" to tr("alle /befehle auflisten")).filter { "help".startsWith(prefix) }
    if (cmds.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        cmds.take(8).forEach { (c, s) ->
            Text(c, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = b.blue,
                modifier = Modifier.border(1.dp, b.blue, Square).clickable { onPick("$c ") }.padding(horizontal = 6.dp, vertical = 2.dp)
                    .semantics { contentDescription = SLASH_SUGGEST + c })
        }
        cmds.singleOrNull()?.second?.takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
