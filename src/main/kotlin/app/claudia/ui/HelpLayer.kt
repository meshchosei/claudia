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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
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
    val found = handbook?.let { handbookHits(handbookBlocks(it), q) }.orEmpty()
    if (found.isNotEmpty()) {
        Text(tr(HELP_HANDBOOK).uppercase(), fontWeight = FontWeight.Black, fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
        found.take(30).forEach { HandbookBlock(it) }
        hits += found.size
    }
    if (hits == 0) Text(tr("Keine Treffer für „{0}“", q), fontSize = 12.sp, color = b.muted)
}

/** Ein Block des Handbuchs: was im Markdown durch Leerzeilen, Listenzeichen o. Ä. getrennt ist. */
internal sealed interface HbBlock {
    data class Heading(val level: Int, val text: String) : HbBlock
    data class Paragraph(val text: String, val indented: Boolean = false) : HbBlock
    /** Listenpunkt; [marker] ist „•“ oder „1.“, [depth] die Einrückungstiefe. */
    data class Item(val marker: String, val text: String, val depth: Int) : HbBlock
    data class Quote(val text: String) : HbBlock
    data class Code(val lines: List<String>) : HbBlock
    /** Erste Zeile = Kopfzeile. */
    data class Table(val rows: List<List<String>>) : HbBlock
    data object Rule : HbBlock
}

private val HB_HEADING_RE = Regex("""^(#{1,3}) (.+)$""")
private val HB_ITEM_RE = Regex("""^(\s*)([-*]|\d+\.)\s+(.*)$""")
private val HB_IMAGE_RE = Regex("""^!\[[^\]]*]\([^)]*\)$""")
private val HB_TABLE_RULE_RE = Regex("""^\|[\s:|-]+\|$""")

/** Markdown in Blöcke zerlegen; im Quelltext umbrochene Zeilen gehören zum selben Absatz bzw. Listenpunkt. */
internal fun handbookBlocks(text: String): List<HbBlock> {
    val blocks = mutableListOf<HbBlock>()
    var open = false            // der letzte Block nimmt noch Folgezeilen auf
    var code: MutableList<String>? = null
    var table: MutableList<List<String>>? = null
    text.lines().forEach { l ->
        val t = l.trim()
        // nur eine reine Zaun-Zeile („```“ bzw. „```bash“) öffnet/schließt Code – nicht Inline-Code am Zeilenanfang
        val fence = HANDBOOK_FENCE_RE.matches(t)
        code?.let { c ->
            if (fence) { blocks += HbBlock.Code(c); code = null } else c += l
            return@forEach
        }
        if (!t.startsWith("|")) table?.let { blocks += HbBlock.Table(it); table = null }
        val heading = HB_HEADING_RE.find(l)?.groupValues
        val item = HB_ITEM_RE.find(l)?.groupValues
        val last = blocks.lastOrNull()
        when {
            fence -> { code = mutableListOf(); open = false }
            // reine Bildzeilen (Screenshots für GitHub) liegen nicht im Paket und entfallen in der App
            t.isEmpty() || HB_IMAGE_RE.matches(t) -> open = false
            heading != null -> { blocks += HbBlock.Heading(heading[1].length, heading[2].trim()); open = false }
            t == "---" -> { blocks += HbBlock.Rule; open = false }
            t.startsWith("|") -> {
                open = false
                if (!HB_TABLE_RULE_RE.matches(t)) {
                    val cells = t.removePrefix("|").removeSuffix("|").split(Regex("""(?<!\\)\|""")).map { it.trim().replace("\\|", "|") }
                    (table ?: mutableListOf<List<String>>().also { table = it }).add(cells)
                }
            }
            t.startsWith(">") -> {
                val q = t.removePrefix(">").trim()
                if (open && last is HbBlock.Quote) blocks[blocks.lastIndex] = HbBlock.Quote(last.text + " " + q) else blocks += HbBlock.Quote(q)
                open = true
            }
            // wie in CommonMark: eine umbrochene Zeile „2. …“ unterbricht keinen Absatz
            item != null && !(open && last is HbBlock.Paragraph && item[2].first().isDigit() && item[2] != "1.") -> {
                blocks += HbBlock.Item(if (item[2].first().isDigit()) item[2] else "•", item[3].trim(), (item[1].length + 1) / 3)
                open = true
            }
            open && last is HbBlock.Paragraph -> blocks[blocks.lastIndex] = last.copy(text = last.text + " " + t)
            open && last is HbBlock.Item -> blocks[blocks.lastIndex] = last.copy(text = last.text + " " + t)
            else -> { blocks += HbBlock.Paragraph(t, indented = l.startsWith("  ")); open = true }
        }
    }
    table?.let { blocks += HbBlock.Table(it) }
    code?.let { blocks += HbBlock.Code(it) }
    return blocks
}

/** Suchtreffer: passende Blöcke; bei Tabellen nur die Kopfzeile und die passenden Zeilen. */
internal fun handbookHits(blocks: List<HbBlock>, q: String): List<HbBlock> = blocks.mapNotNull { block ->
    fun hit(s: String) = s.contains(q, true)
    when (block) {
        is HbBlock.Heading -> block.takeIf { hit(block.text) }
        is HbBlock.Paragraph -> block.takeIf { hit(block.text) }
        is HbBlock.Item -> block.takeIf { hit(block.text) }
        is HbBlock.Quote -> block.takeIf { hit(block.text) }
        is HbBlock.Code -> block.takeIf { block.lines.any(::hit) }
        is HbBlock.Table -> {
            val rows = block.rows.drop(1).filter { r -> r.any(::hit) }
            if (rows.isEmpty() && block.rows.first().none(::hit)) null else HbBlock.Table(block.rows.take(1) + rows)
        }
        HbBlock.Rule -> null
    }
}

/** Zeilenlänge für Fließtext: angenehm lesbar auch im breiten Fenster. */
private val HB_TEXT_WIDTH = 720.dp

/** Ein Block mit seinem Abstand zum Vorgänger (zusätzlich zum Zeilenabstand der umgebenden Spalte). */
@Composable
private fun HandbookBlock(block: HbBlock, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    when (block) {
        is HbBlock.Heading -> {
            val size = when (block.level) { 1 -> 20.sp; 2 -> 16.sp; else -> 13.sp }
            val top = when (block.level) { 1 -> 8.dp; 2 -> 20.dp; else -> 12.dp }
            Text(inline(block.text), fontSize = size, fontWeight = if (block.level < 3) FontWeight.Black else FontWeight.Bold,
                modifier = Modifier.padding(top = top, bottom = 2.dp).then(modifier))
        }
        is HbBlock.Paragraph -> Text(inline(block.text), fontSize = 12.sp, lineHeight = 18.sp,
            modifier = Modifier.widthIn(max = HB_TEXT_WIDTH).padding(start = if (block.indented) 24.dp else 0.dp, top = 6.dp))
        is HbBlock.Item -> Row(Modifier.widthIn(max = HB_TEXT_WIDTH).padding(start = 4.dp + 20.dp * block.depth, top = 1.dp)) {
            Text(block.marker, fontSize = 12.sp, lineHeight = 18.sp, color = b.muted, modifier = Modifier.width(20.dp))
            Text(inline(block.text), fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f, fill = false))
        }
        is HbBlock.Quote -> Row(Modifier.widthIn(max = HB_TEXT_WIDTH).padding(vertical = 6.dp).height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(b.blue))
            Text(inline(block.text), fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 10.dp))
        }
        is HbBlock.Code -> Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(b.line.copy(alpha = 0.25f)).padding(horizontal = 10.dp, vertical = 8.dp)) {
            block.lines.forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp, color = b.ink) }
        }
        is HbBlock.Table -> Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            block.rows.forEachIndexed { row, cells ->
                Row(Modifier.fillMaxWidth().border(0.5.dp, b.line).background(if (row == 0) b.line.copy(alpha = 0.2f) else Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    cells.forEachIndexed { i, c -> Text(inline(c), fontSize = 12.sp, lineHeight = 17.sp, fontWeight = if (row == 0) FontWeight.Bold else null,
                        modifier = Modifier.weight(if (i == 0 && cells.size > 1) 0.8f else 1.2f)) }
                }
            }
        }
        HbBlock.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(b.line))
    }
}

/** HANDBUCH.md gesetzt: Überschriften, Absätze, Listen, Tabellen und Code-Blöcke mit sichtbarem Abstand. */
@Composable
internal fun Handbook(text: String?, scroll: androidx.compose.foundation.ScrollState? = null) {
    val b = LocalBauhaus.current
    if (text == null) { Text(tr("Handbuch nicht im Paket – siehe HANDBUCH.md in den Quellen."), fontSize = 12.sp, color = b.muted); return }
    val scope = rememberCoroutineScope()
    // Position jedes Kapitels („## 7. …“) im Scroll-Inhalt – Ziel der anklickbaren Einträge im Inhaltsverzeichnis.
    // Schlüssel ist die Kapitelnummer als Text (robust auch für „5a“), zusätzlich der Titel als Rückfallebene.
    val chapterY = remember { mutableMapOf<String, Int>() }
    val blocks = remember(text) { handbookBlocks(text) }
    var inToc = false
    blocks.forEach { block ->
        val chapter = (block as? HbBlock.Heading)?.takeIf { it.level == 2 }?.let { HANDBOOK_CHAPTER_RE.find("## " + it.text)?.groupValues }
        if (block is HbBlock.Heading) inToc = block.level == 2 && block.text == "Inhalt"
        when {
            inToc && block is HbBlock.Item -> {
                val n = block.marker.removeSuffix(".")
                val title = block.text
                // ganze Zeile klickbar (Hand-Zeiger), Ziel über Nummer, sonst über den Titel
                Text("$n. $title", fontSize = 12.sp, lineHeight = 18.sp, color = b.blue,
                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                        .semantics { contentDescription = HANDBOOK_TOC + n }.clickable {
                            (chapterY[n] ?: chapterY["t:$title"])?.let { y -> scope.launch { scroll?.animateScrollTo(y) } }
                        })
            }
            chapter != null -> {
                val (n, title) = chapter[1] to chapter[2].trim()
                HandbookBlock(block, Modifier.semantics { contentDescription = HANDBOOK_CHAPTER + n }
                    .onGloballyPositioned { val y = it.positionInParent().y.toInt(); chapterY[n] = y; chapterY["t:$title"] = y })
            }
            else -> HandbookBlock(block)
        }
    }
}

/** Inline-Markdown: **fett**, *kursiv*, `Code` (Festbreite) und [Links](…) als ihr Text; die Markierungszeichen verschwinden. */
private fun inline(s: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString { appendInline(s) }

private val HB_INLINE_RE = Regex("""(`+)(.+?)\1|\*\*(.+?)\*\*|(?<![\w*])\*(?![\s*])(.+?)(?<![\s*])\*(?![\w*])|\[([^\]]+)]\([^)]*\)""")

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendInline(s: String) {
    var i = 0
    HB_INLINE_RE.findAll(s).forEach { m ->
        append(s.substring(i, m.range.first))
        val (_, code, bold, italic, link) = m.destructured
        when {
            code.isNotEmpty() -> withStyle(androidx.compose.ui.text.SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x22888888))) { append(code.trim()) }
            bold.isNotEmpty() -> withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(bold) }
            italic.isNotEmpty() -> withStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { appendInline(italic) }
            else -> appendInline(link)
        }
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
        cmds.take(8).forEach { (c, _) ->
            Text(c, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = b.blue,
                modifier = Modifier.border(1.dp, b.blue, Square).clickable { onPick("$c ") }.padding(horizontal = 6.dp, vertical = 2.dp)
                    .semantics { contentDescription = SLASH_SUGGEST + c })
        }
        cmds.singleOrNull()?.second?.takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
