package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import app.claudia.llm.ProviderPicker
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.AgentRole
import app.claudia.ChatSession
import app.claudia.TabPrefs
import java.io.File
import app.claudia.Claudia
import app.claudia.MAX_TABS
import app.claudia.TabInfo
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import app.claudia.llm.TokenCount
import app.claudia.llm.TokenLevel
import app.claudia.llm.Tokens

/*
 * v0.9.36: Token-Tracking und benannte Tabs – Zähler-Badges (Tab, Kachel, LLM-Auswahl), kompakte Popover mit Name, Reset und
 * Warnlimit, Hover-Tooltip bei Platzmangel, Warnbalken über der Eingabe und die Liste geschlossener benannter Tabs.
 * Logik: [app.claudia.llm.TokenTracker], [app.claudia.NamedTabStore], [Claudia.recordTokens].
 */

/** Kennungen (Barrierefreiheit/Tests). */
const val TAB_TOKENS = "Token-Zähler Tab: "
const val TAB_TOKEN_HIDDEN = "Token-Zähler ausgeblendet: "
const val TAB_POPOVER = "Tab-Popover: "
const val TAB_EDIT = "Tab-Name bearbeiten: "
const val TAB_PREFS = "Tab-Einstellungen öffnen: "
const val TAB_NAME_ERROR = "Tab-Name vergeben"
const val TOKEN_LIMIT_FIELD = "Token-Warnlimit: "
const val TOKEN_LIMIT_APPLY = "Token-Warnlimit setzen: "
const val TOKEN_RESET = "Token-Zähler zurücksetzen: "
const val TOKEN_OVER = "Token-Warnlimit erreicht: "
const val TOKEN_STATS = "Token-Stand: "
const val MODEL_TOKENS = "Token-Zähler Modell: "
const val MODEL_TOKEN_EDITOR = "Token-Limit Modell: "
const val TOKEN_BANNER = "Token-Warnhinweis"
const val NAMED_TABS_BUTTON = "Geschlossene benannte Tabs wiederherstellen"
const val NAMED_TABS_MENU = "Geschlossene benannte Tabs"
const val NAMED_TAB_RESTORE = "Wiederherstellen: "
const val NAMED_TAB_DELETE = "Endgültig löschen: "

/** Farbe eines Zählers je Stand: rot = Limit erreicht, gelb = ab 80 %, sonst ruhig. */
@Composable
fun tokenColor(level: TokenLevel): Color {
    val b = LocalBauhaus.current
    return when (level) { TokenLevel.OVER -> b.red; TokenLevel.NEAR -> b.yellow; else -> b.muted }
}

/** Tooltip-Text eines Tabs: voller Name, exakte Tokens (Eingabe / Ausgabe / Gesamt) und das Limit. */
fun tabTokenTip(title: String, c: TokenCount, limit: Long?): String = buildString {
    append(title).append('\n')
    append(tokenBreakdown(c))
    append('\n').append(limit?.let { tr("Warnlimit: {0} Tokens", Tokens.exact(it)) } ?: tr("Kein Warnlimit"))
    if (Tokens.level(c.total, limit) == TokenLevel.OVER) append('\n').append(tr("⚠ Warnlimit erreicht"))
    if (c.estimatedCalls > 0) append('\n').append(tr("{0} von {1} Antworten geschätzt (Anbieter ohne Token-Angabe)", c.estimatedCalls, c.calls))
}

/** „Tokens: … Neu-Input / … Cache-Read / … Output / … gesamt“ (Tab- und Modell-Tooltip, v1.5.0). */
fun tokenBreakdown(c: TokenCount): String =
    tr("Tokens: {0} Neu-Input / {1} Cache-Read / {2} Output / {3} gesamt", Tokens.exact(c.newInput), Tokens.exact(c.cacheRead), Tokens.exact(c.output), Tokens.exact(c.total))

/**
 * Hover-Tooltip eines Tabs – dieselbe Blase in der Tab-Leiste und in der Kachel-Titelleiste; [show] = false, solange
 * Popover, Menü oder Umbenennen offen sind.
 */
@Composable
fun TabTokenTooltip(s: ChatSession, title: String, show: Boolean, delayMillis: Int = 600, content: @Composable () -> Unit) {
    val tokens by s.tokens.collectAsState()
    val limit by s.tokenLimit.collectAsState()
    Tip(tabTokenTip(title, tokens, limit), delayMillis = delayMillis, show = show, content = content)
}

/** Text eines Zähler-Badges: `12,4k` (im Tab) bzw. `48,2k Tok` (LLM-Auswahl). */
fun tokenBadgeText(total: Long, suffix: Boolean): String = Tokens.compact(total) + if (suffix) " Tok" else ""

/**
 * Titel und Token-Badge nebeneinander: passt beides nicht in die verfügbare Breite, wird der Badge ausgeblendet (der Titel
 * behält den Platz) – [onFit] meldet, ob er sichtbar ist (dann übernimmt der Hover-Tooltip die Angabe).
 */
@Composable
fun TitleWithBadge(modifier: Modifier = Modifier, onFit: (Boolean) -> Unit, title: @Composable () -> Unit, badge: @Composable () -> Unit) {
    Layout(content = { title(); badge() }, modifier = modifier) { ms, c ->
        val badgeP = ms[1].measure(Constraints())
        val titleFull = ms[0].maxIntrinsicWidth(c.maxHeight)
        val fits = c.maxWidth == Constraints.Infinity || titleFull + badgeP.width <= c.maxWidth
        val titleP = ms[0].measure(c.copy(minWidth = 0, maxWidth = if (fits && c.maxWidth != Constraints.Infinity) c.maxWidth - badgeP.width else c.maxWidth))
        onFit(fits)
        val w = (if (fits) titleP.width + badgeP.width else titleP.width).coerceIn(c.minWidth, c.maxWidth)
        val h = maxOf(titleP.height, if (fits) badgeP.height else 0).coerceIn(c.minHeight, c.maxHeight)
        layout(w, h) {
            titleP.place(0, (h - titleP.height) / 2)
            if (fits) badgeP.place(titleP.width, (h - badgeP.height) / 2)
        }
    }
}

/** Kompakter Zähler ` · 12,4k` hinter dem Tab-Namen; rot ab Limit, gelb ab 80 %. Klick öffnet das Tab-Popover. */
@Composable
fun TabTokenBadge(s: ChatSession, label: String, onClick: () -> Unit) {
    val tokens by s.tokens.collectAsState()
    val limit by s.tokenLimit.collectAsState()
    val level = Tokens.level(tokens.total, limit)
    val over = level == TokenLevel.OVER
    Text(" · " + tokenBadgeText(tokens.total, suffix = false), fontSize = 11.sp, maxLines = 1, softWrap = false,
        fontWeight = if (over) FontWeight.Bold else FontWeight.Normal, color = if (over) Color.White else tokenColor(level),
        modifier = Modifier.semantics { contentDescription = TAB_TOKENS + label }.then(if (over) Modifier.background(LocalBauhaus.current.red) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 2.dp))
}

/** Kleine scharfkantige Schaltfläche für die Popover. */
@Composable
fun TinyButton(text: String, desc: String, color: Color? = null, enabled: Boolean = true, /** nur die Kontur abweichend färben */ outline: Color? = null,
               onClick: () -> Unit) {
    val b = LocalBauhaus.current
    val c = color ?: MaterialTheme.colorScheme.onSurface
    Box(Modifier.border(1.dp, outline ?: if (color != null) c else b.line, Square).semantics { contentDescription = desc }
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

/** Einzeiliges Eingabefeld (Bauhaus-Rahmen); Enter = [onEnter]. [wrap]: lange Werte und Hinweise umbrechen statt abschneiden. */
@Composable
fun TinyField(value: String, onChange: (String) -> Unit, desc: String, width: Dp, hint: String = "", wrap: Boolean = false, onEnter: () -> Unit = {}) {
    val b = LocalBauhaus.current
    Box(Modifier.width(width).border(1.dp, b.line, Square).background(MaterialTheme.colorScheme.surface).padding(horizontal = 6.dp, vertical = 4.dp)) {
        if (value.isEmpty() && hint.isNotEmpty()) Text(hint, fontSize = 12.sp, color = b.muted, maxLines = if (wrap) Int.MAX_VALUE else 1)
        BasicTextField(value, onChange, singleLine = !wrap,
            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = desc }.onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { onEnter(); true } else false
            })
    }
}

/**
 * Token-Teil der Popover (Tab und Modell): Eingabe / Ausgabe / Gesamt, Warnlimit-Feld (`50k`, `1,5M`, `12000`; leer = keins),
 * „Reset“ und – bei erreichtem Limit – ein deutlicher roter Hinweis. [key] unterscheidet die Kennungen (Tab-Name bzw. Modell).
 * [compact] (Tab, v0.9.38): nur Reset und Warnlimit – der Verbrauch steht schon im Tab und im Hover-Tooltip.
 */
@Composable
fun TokenSection(key: String, count: TokenCount, limit: Long?, onLimit: (Long?) -> Unit, onReset: () -> Unit, compact: Boolean = false) {
    val b = LocalBauhaus.current
    var text by remember(limit) { mutableStateOf(limit?.let { Tokens.exact(it, english = true).replace(",", "") } ?: "") }
    var error by remember { mutableStateOf(false) }
    val level = Tokens.level(count.total, limit)
    fun apply() { Tokens.parseLimit(text).onSuccess { error = false; onLimit(it) }.onFailure { error = true } }
    Column(Modifier.semantics { contentDescription = TOKEN_STATS + key }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!compact) {
        Text(tr("TOKENS"), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
        @Composable fun line(label: String, v: Long, strong: Boolean = false) = Row {
            Text(label, fontSize = 12.sp, color = b.muted, modifier = Modifier.width(72.dp))
            Text(Tokens.exact(v), fontSize = 12.sp, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal,
                color = if (strong && level == TokenLevel.OVER) b.red else MaterialTheme.colorScheme.onSurface)
        }
        line(tr("Neu-Input"), count.newInput); line(tr("Cache-Read"), count.cacheRead); line(tr("Output"), count.output)
        line(tr("Gesamt"), count.total, strong = true)
        Text(tr("{0} Antworten", count.calls) + if (count.estimatedCalls > 0) " · " + tr("{0} geschätzt", count.estimatedCalls) else "",
            fontSize = 11.sp, color = b.muted)
        Spacer(Modifier.height(2.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("Warnlimit"), fontSize = 12.sp, modifier = Modifier.width(72.dp))
            TinyField(text, { text = it; error = false }, TOKEN_LIMIT_FIELD + key, 96.dp, hint = tr("z. B. 50k"), onEnter = ::apply)
            TinyButton(tr("Setzen"), TOKEN_LIMIT_APPLY + key, onClick = ::apply)
        }
        if (error) Text(tr("Ungültiges Limit – z. B. 50000, 50k oder 1,5M; leer = kein Limit"), fontSize = 11.sp, color = b.red)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TinyButton(tr("Reset"), TOKEN_RESET + key, color = b.red, enabled = count.calls > 0 || count.total > 0, onClick = onReset)
            if (limit != null && !compact) Text(Tokens.compact(count.total) + " / " + Tokens.compact(limit), fontSize = 11.sp, color = tokenColor(level))
        }
        if (level == TokenLevel.OVER) Box(Modifier.fillMaxWidth().background(b.red).semantics { contentDescription = TOKEN_OVER + key }.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(tr("⚠ Warnlimit erreicht ({0} von {1})", Tokens.compact(count.total), Tokens.compact(limit ?: 0)), fontSize = 11.sp,
                fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

/** Kleiner Tab-Dialog (Klick auf den angezeigten Tab bzw. seinen Zähler): nur Token-Reset und Warnlimit dieses Tabs. */
@Composable
fun TabPopover(app: Claudia, s: ChatSession, open: Boolean, onClose: () -> Unit) {
    val title by s.title.collectAsState()
    val tokens by s.tokens.collectAsState()
    val limit by s.tokenLimit.collectAsState()
    DropdownMenu(open, onClose, modifier = Modifier.widthIn(min = 240.dp, max = 300.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { contentDescription = TAB_POPOVER + title },
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TokenSection(title, tokens, limit, onLimit = { app.setTabTokenLimit(s.id, it) }, onReset = { app.resetTabTokens(s.id) }, compact = true)
        }
    }
}

/**
 * Tab-Name direkt in der Leiste bzw. im Kachel-Kopf bearbeiten: Enter übernimmt, Esc verwirft, Klick daneben übernimmt.
 * Ein vergebener Name lässt das Feld offen und zeigt den Grund darunter.
 */
@Composable
fun TabNameEditor(app: Claudia, s: ChatSession, width: Dp, onDone: () -> Unit) {
    val b = LocalBauhaus.current
    val start = remember { s.title.value }
    var text by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    var error by remember { mutableStateOf<String?>(null) }
    var finished by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun done() { if (!finished) { finished = true; onDone() } }
    fun apply(): Boolean {
        val t = text.text.trim()
        // unveränderter automatischer Titel „Chat“ macht den Tab nicht zum benannten Tab
        if (t == start && (s.named.value || start == "Chat")) return true
        error = app.renameTab(s.id, t)
        return error == null
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box {
        BasicTextField(text, { text = it; error = null }, singleLine = true,
            textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.width(width).border(1.dp, if (error != null) b.red else b.ink, Square)
                .background(MaterialTheme.colorScheme.surface).padding(horizontal = 4.dp, vertical = 3.dp)
                .focusRequester(focus).semantics { contentDescription = TAB_RENAME }
                .onFocusChanged { if (focused && !it.isFocused && !finished) { apply(); done() }; focused = it.isFocused }
                .onPreviewKeyEvent { e ->
                    when {
                        e.type != KeyEventType.KeyDown -> false
                        e.key == Key.Enter || e.key == Key.NumPadEnter -> { if (apply()) done(); true }
                        e.key == Key.Escape -> { done(); true }
                        else -> false
                    }
                })
        error?.let { msg ->
            Popup(offset = IntOffset(0, with(LocalDensity.current) { 30.dp.roundToPx() })) {
                Text(msg, fontSize = 11.sp, color = Color.White, modifier = Modifier.widthIn(max = 280.dp).background(b.red)
                    .semantics { contentDescription = TAB_NAME_ERROR }.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
}

// ------------------------------------------------------------------ v0.9.38: Tab-Preferences (⚙ an jedem Tab)

const val PREFS_DIALOG = "Tab-Einstellungen: "
const val PREFS_SAVE = "Preferences speichern"
const val PREFS_CANCEL = "Preferences abbrechen"
const val PREFS_CLEAR = "Preferences: alles global"
const val PREFS_MODEL = "Pref-Modell: "
const val PREFS_PROVIDER = "Pref-Anbieter: "
const val PREFS_MODEL_SEARCH = "Pref-Modell suchen"
const val PREFS_MODEL_STATUS = "Pref-Modell-Stand"
const val PREFS_OWN = "eigen"
const val PREFS_WORKSPACE = "Pref-Arbeitsordner"
const val PREFS_PICK_FOLDER = "Pref-Ordner wählen"
const val PREFS_WORKSPACE_RESET = "Pref-Ordner zurücksetzen"
const val PREFS_ROLE = "Pref-Profil: "
const val PREFS_SAVER = "Pref-Sparmodus: "
const val PREFS_PROMPT = "Pref-Systemprompt"
const val PREFS_ERROR = "Pref-Fehler"
const val PREFS_GLOBAL = "global"
const val PREFS_SCROLLBAR = "Bildlaufleiste Tab-Einstellungen"
const val PREFS_MODEL_SCROLLBAR = "Bildlaufleiste Pref-Modelle"

/** Einstellungs-Fenster eines Tabs: Überschreibungen der globalen Einstellungen nur für diesen Tab. */
@Composable
fun TabPrefsDialog(app: Claudia, pickFolder: FolderPicker, /** Einzel-Fenster (Tab-ID), null = Hauptfenster. */ window: String? = null) {
    val id by app.prefsFor.collectAsState()
    val detached by app.detached.collectAsState()
    val s = id?.takeIf { if (window == null) it !in detached else it == window }?.let { app.tabById(it) } ?: return
    key(s.id) { TabPrefsContent(app, s, pickFolder) }
}

@Composable
private fun TabPrefsContent(app: Claudia, s: ChatSession, pickFolder: FolderPicker) {
    val b = LocalBauhaus.current
    val models by app.models.collectAsState()
    val globalRole by app.agentRole.collectAsState()
    val globalTools by app.toolsEnabled.collectAsState()
    // was ohne eigene Festlegung gilt (in Kanal-Tabs auch der Sparmodus des Kanals)
    val inherited = remember(globalTools) { app.inheritedSaver(s) }
    val start = remember { s.prefs.value }
    var model by remember { mutableStateOf(start.model) }
    var workspace by remember { mutableStateOf(start.workspace.orEmpty()) }
    var role by remember { mutableStateOf(start.role) }
    var tools by remember { mutableStateOf(start.tools) }
    var prompt by remember { mutableStateOf(start.systemPrompt) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var providerFilter by remember { mutableStateOf<String?>(null) }
    // das Auswahlfenster kann diesen Dialog überdauern
    var closed by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { closed = true } }
    // Tastatur-Anker: Enter übernimmt sofort (danach steht der Fokus wieder im Eingabefeld)
    val anchor = remember { FocusRequester() }
    val active by s.model.collectAsState()
    val current by s.workspace.collectAsState()
    // der Ordner, der ohne eigene Festlegung gilt
    val globalDir = remember(current) { app.inheritedWorkspace(s) }
    val routerOn by s.routerOn.collectAsState()
    // Modell ohne eigene Festlegung bzw. mit der aktuellen Auswahl – es ist in der Liste immer markiert
    val globalKey = app.globalModelKey(s)
    val chosenKey = model ?: globalKey
    fun save() {
        error = app.setTabPrefs(s.id, TabPrefs(model, workspace.trim().ifEmpty { null }, role, tools, prompt))
        if (error == null) app.closeTabPrefs()
    }
    @Composable fun head(text: String) = Text(tr(text), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
    BauhausDialog(onDismissRequest = { app.closeTabPrefs() }, color = b.blue, maxWidth = 560.dp,
        modifier = Modifier.semantics { contentDescription = PREFS_DIALOG + s.title.value }
            // onKeyEvent (nicht Preview): Knöpfe und das mehrzeilige Feld behalten ihr Enter
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { save(); true } else false
            },
        title = { Text(tr("TAB-EINSTELLUNGEN") + " · " + paneTabLabel(s.title.value, app.sessions.value.indexOf(s).coerceAtLeast(0)), fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            val content = rememberScrollState()
            Box {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(content).padding(end = SCROLLBAR_WIDTH + 6.dp)) {
                Box(Modifier.size(1.dp).focusRequester(anchor).focusable())
                // erst hier: der Dialog-Inhalt ist eine eigene Komposition, der Anker existiert vorher noch nicht
                LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; runCatching { anchor.requestFocus() } }
                Text(tr("Gilt nur für diesen Tab. „Global“ übernimmt die allgemeine Einstellung."), fontSize = 12.sp, color = b.muted)
                head("ANBIETER & MODELL")
                PrefChoice(listOf(false to tr("Globaler Standard"), true to tr("Nur für diesen Tab")), model != null,
                    { PREFS_MODEL + if (it) PREFS_OWN else PREFS_GLOBAL }) { own -> model = if (own) model ?: globalKey else null }
                Column(Modifier.padding(vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = PREFS_MODEL_STATUS }) {
                    val shown = models.firstOrNull { it.key == chosenKey }
                    Text(shown?.let { it.id + "  ·  " + tr(it.provider.label) } ?: chosenKey?.substringAfter(':') ?: tr("kein Modell"),
                        fontSize = 14.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (model == null) tr("Globaler Standard – für diesen Tab ist nichts festgelegt.")
                         else if (model == start.model) tr("Für diesen Tab überschrieben.")
                         else tr("Wird mit „Speichern“ für diesen Tab festgelegt."), fontSize = 11.sp, color = b.muted)
                    if (model != null && models.isNotEmpty() && shown == null)
                        Text(tr("Derzeit nicht verfügbar – aktiv ist {0}.", active?.id ?: tr("kein Modell")), fontSize = 11.sp, color = b.red)
                    if (model == null && routerOn) Text(tr("Lokal-Router ist an: er wählt das Modell je Schritt."), fontSize = 11.sp, color = b.muted)
                }
                val providers = remember(models) { ProviderPicker.alphabetical(
                    models.distinctBy { it.provider.name }.map { it.provider.name to it.provider.label }) { tr(it.second) } }
                if (providers.size > 1) Box(Modifier.padding(bottom = 6.dp)) {
                    PrefChoice(listOf<Pair<String?, String>>(null to tr("Alle")) + providers.map { it.first to tr(it.second) }, providerFilter,
                        { PREFS_PROVIDER + (it ?: PREFS_GLOBAL) }) { providerFilter = it }
                }
                TinyField(query, { query = it }, PREFS_MODEL_SEARCH, 320.dp, hint = tr("Modell suchen …"), onEnter = ::save)
                val listed = filterModels(models, query).filter { providerFilter == null || it.provider.name == providerFilter }
                val rows = rememberLazyListState(listed.indexOfFirst { it.key == chosenKey }.coerceAtLeast(0))
                NoIntrinsics(Modifier.fillMaxWidth().height(108.dp).border(1.dp, b.line, Square)) {
                    LazyColumn(Modifier.fillMaxWidth().height(108.dp).padding(end = SCROLLBAR_WIDTH), state = rows) {
                        items(listed.size) { i ->
                            val m = listed[i]
                            PrefModelRow(m.id, tr(m.provider.label), chosenKey == m.key, PREFS_MODEL + m.key) { model = m.key }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(108.dp), contentAlignment = Alignment.CenterEnd) {
                        VisibleVerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(rows),
                            rows.canScrollForward || rows.canScrollBackward, PREFS_MODEL_SCROLLBAR)
                    }
                }
                head("ARBEITSORDNER")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        TinyField(workspace, { workspace = it; error = null }, PREFS_WORKSPACE, 520.dp,
                            hint = tr("Global: {0}", globalDir.path), wrap = true, onEnter = ::save)
                    }
                    if (workspace.isNotEmpty()) Tip(tr("Auf Global zurücksetzen")) {
                        Text("×", fontSize = 16.sp, color = b.muted, modifier = Modifier.semantics { contentDescription = PREFS_WORKSPACE_RESET }
                            .clickable { workspace = ""; error = null }.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    TinyButton(tr("Wählen …"), PREFS_PICK_FOLDER) {
                        pickFolder {
                            if (closed) tr("Die Tab-Einstellungen sind geschlossen. Bitte abbrechen und neu wählen.") else { workspace = it.path; error = null; null }
                        }
                    }
                }
                head("ARBEITSPROFIL")
                PrefChoice(listOf<Pair<AgentRole?, String>>(null to tr("Global")) + AgentRole.entries.map { it to tr(it.label) }, role,
                    { PREFS_ROLE + (it?.name ?: PREFS_GLOBAL) }) { role = it }
                head(TOKEN_SAVER_LABEL.uppercase())
                Text(tr("Lässt das Werkzeug-Schema weg: ~6.000–8.000 Input-Tokens weniger bei reinen Chat-Fragen."), fontSize = 11.sp, color = b.muted,
                    modifier = Modifier.padding(bottom = 4.dp))
                // gespeichert wird „Werkzeuge an/aus“: Sparmodus An = tools false
                PrefChoice(listOf<Pair<Boolean?, String>>(null to tr("Global") + " (" + tr(if (inherited) "An" else "Aus") + ")", false to tr("An"), true to tr("Aus")),
                    tools, { PREFS_SAVER + when (it) { null -> PREFS_GLOBAL; false -> "an"; true -> "aus" } }) { tools = it }
                if ((role ?: globalRole) == AgentRole.CAREFUL_REVIEWER)
                    Text(tr("„Vorsichtiger Prüfer“ arbeitet immer ohne Werkzeuge."), fontSize = 11.sp, color = b.muted)
                head("EIGENES SYSTEM-PROMPT (ZUSATZ)")
                Box(Modifier.fillMaxWidth().heightIn(min = 72.dp).border(1.dp, b.line, Square).padding(6.dp)) {
                    BasicTextField(prompt, { prompt = it }, textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = PREFS_PROMPT })
                }
                error?.let { Text(it, fontSize = 11.sp, color = b.red, modifier = Modifier.padding(top = 6.dp).semantics { contentDescription = PREFS_ERROR }) }
            }
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                VisibleVerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(content),
                    content.maxValue > 0 && content.maxValue != Int.MAX_VALUE, PREFS_SCROLLBAR)
            }
            }
        },
        dismissButton = {
            NeutralButton(tr("Alles global"), Modifier.semantics { contentDescription = PREFS_CLEAR }) {
                model = null; workspace = ""; role = null; tools = null; prompt = ""; error = null
            }
            NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = PREFS_CANCEL }) { app.closeTabPrefs() }
        },
        confirmButton = { PrimaryButton(tr("Speichern"), Modifier.semantics { contentDescription = PREFS_SAVE }) { save() } })
}

@Composable
internal fun PrefModelRow(name: String, provider: String, on: Boolean, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Row(Modifier.fillMaxWidth().background(if (on) b.blue.copy(alpha = 0.18f) else Color.Transparent)
        .semantics { contentDescription = desc; selected = on }.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(name, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(provider, fontSize = 11.sp, color = b.muted, maxLines = 1)
    }
}

/** Eckige Auswahlleiste (eine von mehreren Optionen). */
@Composable
fun <T> PrefChoice(options: List<Pair<T, String>>, selected: T, desc: (T) -> String, onPick: (T) -> Unit) {
    val b = LocalBauhaus.current
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(Modifier.border(1.dp, if (on) b.ink else b.line, Square).background(if (on) b.ink else Color.Transparent)
                .semantics { contentDescription = desc(value); this.selected = on }.clickable { onPick(value) }
                .padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** Zähler `48,2k Tok` hinter einem Modell in der LLM-Auswahl; Klick öffnet darunter Reset und Warnlimit ([ModelTokenEditor]). */
@Composable
fun ModelTokenBadge(app: Claudia, m: LlmModel, open: Boolean, onClick: () -> Unit) {
    val stats by app.tokenTracker.stats.collectAsState()
    val t = stats[m.key]
    val total = t?.count?.total ?: 0
    val level = t?.level ?: TokenLevel.NONE
    val b = LocalBauhaus.current
    val over = level == TokenLevel.OVER
    val tip = tr("Token-Verbrauch: Reset und Warnlimit") + (t?.count?.takeIf { it.total > 0 }?.let { "\n" + tokenBreakdown(it) } ?: "")
    Tip(tip, show = !open) {
        Text(tokenBadgeText(total, suffix = true), fontSize = 11.sp, maxLines = 1, softWrap = false,
            fontWeight = if (over || open) FontWeight.Bold else FontWeight.Normal,
            color = when { over -> Color.White; total == 0L && t?.limit == null -> b.muted.copy(alpha = 0.6f); else -> tokenColor(level).takeIf { level != TokenLevel.OK && level != TokenLevel.NONE } ?: MaterialTheme.colorScheme.onSurface },
            modifier = Modifier.padding(start = 6.dp).semantics { contentDescription = MODEL_TOKENS + m.key }
                .then(if (over) Modifier.background(b.red) else Modifier).border(1.dp, if (open) b.ink else Color.Transparent, Square)
                .clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 2.dp))
    }
}

/** Aufgeklappter Token-Teil unter einem Modell der LLM-Auswahl (Reset + Warnlimit, dauerhaft in `token_stats.json`). */
@Composable
fun ModelTokenEditor(app: Claudia, m: LlmModel) {
    val stats by app.tokenTracker.stats.collectAsState()
    val t = stats[m.key]
    val b = LocalBauhaus.current
    Column(Modifier.fillMaxWidth().background(b.blue.copy(alpha = 0.05f)).border(1.dp, b.line, Square).padding(horizontal = 14.dp, vertical = 8.dp)
        .semantics { contentDescription = MODEL_TOKEN_EDITOR + m.key }) {
        Text(m.id + "  ·  " + tr(m.provider.label), fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        TokenSection(m.key, t?.count ?: TokenCount.ZERO, t?.limit, onLimit = { app.setModelTokenLimit(m.key, it) }, onReset = { app.resetModelTokens(m.key) })
    }
}

/**
 * Deutlicher Warnbalken über der Eingabe, solange der Tab oder sein aktuelles Modell das Warnlimit erreicht hat – mit
 * „Reset“ direkt daneben.
 */
@Composable
fun TokenLimitBanner(app: Claudia, s: ChatSession) {
    val b = LocalBauhaus.current
    val tokens by s.tokens.collectAsState()
    val limit by s.tokenLimit.collectAsState()
    val model by s.model.collectAsState()
    val stats by app.tokenTracker.stats.collectAsState()
    val mt = model?.let { stats[it.key] }
    val tabOver = Tokens.level(tokens.total, limit) == TokenLevel.OVER
    val modelOver = mt?.level == TokenLevel.OVER
    if (!tabOver && !modelOver) return
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).background(b.red).semantics { contentDescription = TOKEN_BANNER }.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(b.yellow))
        Spacer(Modifier.width(8.dp))
        Text(listOfNotNull(
            tr("Tab: {0} von {1} Tokens", Tokens.compact(tokens.total), Tokens.compact(limit ?: 0)).takeIf { tabOver },
            tr("{0}: {1} von {2} Tokens", model?.id.orEmpty(), Tokens.compact(mt?.count?.total ?: 0), Tokens.compact(mt?.limit ?: 0)).takeIf { modelOver },
        ).joinToString("  ·  ", prefix = tr("⚠ TOKEN-WARNLIMIT ERREICHT") + "  ·  "), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White,
            modifier = Modifier.weight(1f))
        if (tabOver) TinyButton(tr("Reset Tab"), TOKEN_RESET + "Banner Tab", color = Color.White) { app.resetTabTokens(s.id) }
        if (modelOver && model != null) { Spacer(Modifier.width(6.dp)); TinyButton(tr("Reset Modell"), TOKEN_RESET + "Banner Modell", color = Color.White) { app.resetModelTokens(model!!.key) } }
    }
}

/**
 * Symbol neben „+“: Liste der geschlossenen benannten Tabs – Klick öffnet den Tab wieder (samt Verlauf, Profil, Token-Stand),
 * × löscht ihn endgültig (zweiter Klick bestätigt).
 */
@Composable
fun ClosedNamedTabsButton(app: Claudia) {
    val b = LocalBauhaus.current
    val closed by app.namedTabs.closed.collectAsState()
    val tabs by app.sessions.collectAsState()
    var open by remember { mutableStateOf(false) }
    Box {
        SmallIcon(Icons.Filled.Restore, tr("Geschlossene benannte Tabs wiederherstellen") + if (closed.isNotEmpty()) " (${closed.size})" else "",
            if (closed.isNotEmpty()) b.ink else b.muted, alpha = if (closed.isNotEmpty()) 1f else 0.5f, id = NAMED_TABS_BUTTON) { open = true }
        if (closed.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).size(6.dp).background(b.blue))
        DropdownMenu(open, { open = false }, modifier = Modifier.widthIn(min = 260.dp, max = 380.dp)) {
            Column(Modifier.semantics { contentDescription = NAMED_TABS_MENU }) {
                GroupHeader(tr("GESCHLOSSENE BENANNTE TABS"), b.blue)
                if (closed.isEmpty()) Text(tr("Noch keine – einem Tab per Klick einen eigenen Namen geben; er bleibt dann nach dem Schließen hier."),
                    fontSize = 12.sp, color = b.muted, modifier = Modifier.padding(12.dp))
                val full = tabs.size >= MAX_TABS
                if (full && closed.isNotEmpty()) Text(tr("Maximal {0} Chat-Tabs offen", MAX_TABS), fontSize = 11.sp, color = b.red, modifier = Modifier.padding(horizontal = 12.dp))
                closed.forEach { e ->
                    var armed by remember(e.name) { mutableStateOf(false) }
                    LaunchedEffect(armed) { if (armed) { kotlinx.coroutines.delay(3000); armed = false } }
                    Row(Modifier.fillMaxWidth().clickable(enabled = !full) { open = false; app.restoreNamedTab(e.name); app.requestInputFocus() }
                        .semantics { contentDescription = NAMED_TAB_RESTORE + e.name }.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tokenBadgeText(e.totalTokens, suffix = true) + "  ·  " + tr("geschlossen {0}", closedAt(e.closedAt)), fontSize = 11.sp, color = b.muted)
                        }
                        Tip(if (armed) tr("Nochmal klicken: endgültig löschen") else tr("Endgültig löschen")) {
                            Text("×", fontSize = 16.sp, color = if (armed) b.red else b.muted, fontWeight = if (armed) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.semantics { contentDescription = NAMED_TAB_DELETE + e.name }
                                    .clickable { if (armed) app.deleteNamedTab(e.name) else armed = true }.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun closedAt(ms: Long): String = if (ms <= 0) "–" else
    java.time.format.DateTimeFormatter.ofPattern("dd.MM. HH:mm").format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()))

// ------------------------------------------------------------------ v0.9.37: Schließen-Dialog & Fenster-/Tab-Verwaltung

/** Kennungen (Barrierefreiheit/Tests). */
const val CLOSE_DIALOG = "Schließen-Dialog: "
const val CLOSE_KEEP = "Fenster so lassen"
const val CLOSE_BACKGROUND = "LLM weiterlaufen lassen & Fenster zu"
const val CLOSE_STOP = "Beenden & Fenster schließen"
const val CLOSE_DELETE = "Beenden & Tab endgültig löschen"
const val TAB_MANAGER = "FENSTER & TABS VERWALTEN"
const val TAB_ENTRY = "Tab-Eintrag: "
const val TAB_ENTRY_OPEN = "Öffnen: "
const val TAB_ENTRY_RENAME = "Umbenennen: "
const val TAB_ENTRY_NAME_FIELD = "Neuer Name: "
const val TAB_ENTRY_NAME_APPLY = "Namen übernehmen: "
const val TAB_ENTRY_NAME_ERROR = "Umbenennen fehlgeschlagen: "
const val TAB_ENTRY_DELETE = "Löschen: "
const val TAB_DELETE_CONFIRM = "Endgültig löschen bestätigen"
const val TAB_DELETE_CANCEL = "Löschen abbrechen"

/**
 * Schutzabfrage beim Schließen eines Tabs (× oder Strg+W, siehe [Claudia.requestCloseTab]). Arbeitet er: so lassen ·
 * im Hintergrund fertig laufen lassen · beenden & schließen · beenden & endgültig löschen. Warten nur Aufträge in der
 * Warteschlange: so lassen · schließen · endgültig löschen.
 */
@Composable
fun CloseBusyTabDialog(app: Claudia, /** Einzel-Fenster (Tab-ID), null = Hauptfenster. */ window: String? = null) {
    val id by app.closeAsk.collectAsState()
    val tabs by app.sessions.collectAsState()
    val detached by app.detached.collectAsState()
    val s = id?.takeIf { if (window == null) it !in detached else it == window }?.let { i -> tabs.firstOrNull { it.id == i } } ?: return
    val b = LocalBauhaus.current
    val title by s.title.collectAsState()
    val named by s.named.collectAsState()
    val model by s.model.collectAsState()
    val pending by s.pending.collectAsState()
    val busy by s.busy.collectAsState()
    val queue by s.queue.collectAsState()
    val working = busy || pending != null
    fun choose(c: Claudia.CloseChoice) { app.resolveCloseTab(s.id, c) }
    BauhausDialog(onDismissRequest = { choose(Claudia.CloseChoice.KEEP) }, confirmButton = {}, color = b.red, maxWidth = 560.dp,
        modifier = Modifier.semantics { contentDescription = CLOSE_DIALOG + title },
        title = { Text(tr(if (working) "TAB ARBEITET NOCH" else "WARTESCHLANGE NICHT LEER"), fontWeight = FontWeight.Black, letterSpacing = 1.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (working) tr("In „{0}“ läuft gerade ein Auftrag{1}. Was soll passieren?", title, model?.let { " (" + it.id + ")" } ?: "")
                    else tr("Wartende Aufträge in „{0}“: {1}. Was soll passieren?", title, queue.size), fontSize = 13.sp)
                if (working && queue.isNotEmpty()) Text(tr("Wartende Aufträge in der Warteschlange: {0}", queue.size), fontSize = 12.sp, color = b.red)
                if (pending != null) Text(tr("Der Auftrag wartet auf eine Freigabe."), fontSize = 12.sp, color = b.red)
                CloseOption("1", tr(CLOSE_KEEP) + " " + tr("(Abbrechen)"),
                    if (working) tr("Dialog schließen – Tab und laufendes LLM bleiben unverändert.") else tr("Dialog schließen – Tab und Warteschlange bleiben unverändert."),
                    b.line, CLOSE_KEEP) { choose(Claudia.CloseChoice.KEEP) }
                if (working) CloseOption("2", tr(CLOSE_BACKGROUND),
                    if (named) tr("Tab verschwindet aus der Leiste, der Auftrag läuft im Hintergrund fertig; das Ergebnis landet im benannten Tab (wiederherstellbar).")
                    else tr("Tab verschwindet aus der Leiste, der Auftrag läuft im Hintergrund fertig; das Ergebnis landet im Sitzungsarchiv."),
                    b.blue, CLOSE_BACKGROUND) { choose(Claudia.CloseChoice.BACKGROUND) }
                CloseOption(if (working) "3" else "2", tr(if (working) CLOSE_STOP else "Tab schließen"),
                    when {
                        !working && named -> tr("Die wartenden Aufträge bleiben im benannten Tab erhalten (wiederherstellbar).")
                        !working -> tr("Die wartenden Aufträge werden verworfen; das Gespräch landet im Sitzungsarchiv.")
                        named -> tr("Bricht den Auftrag sofort ab; der bisherige Stand bleibt zum Wiederherstellen erhalten.")
                        queue.isNotEmpty() -> tr("Bricht den Auftrag sofort ab und verwirft die Warteschlange; das Gespräch landet im Sitzungsarchiv.")
                        else -> tr("Bricht den Auftrag sofort ab; das bisherige Gespräch landet im Sitzungsarchiv.")
                    },
                    b.yellow, CLOSE_STOP) { choose(Claudia.CloseChoice.STOP_CLOSE) }
                CloseOption(if (working) "4" else "3", tr(if (working) CLOSE_DELETE else "Tab endgültig löschen"),
                    if (working) tr("Bricht den Auftrag sofort ab und entfernt den Tab vollständig – auch aus named_tabs.json.")
                    else tr("Entfernt den Tab samt Warteschlange vollständig – auch aus named_tabs.json."),
                    b.red, CLOSE_DELETE) { choose(Claudia.CloseChoice.STOP_DELETE) }
            }
        })
}

/** Eine Wahl im Schließen-Dialog: Farbbalken, Nummer, Titel und Erklärung – die ganze Zeile ist klickbar. */
@Composable
private fun CloseOption(no: String, title: String, detail: String, color: Color, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).border(1.dp, b.line, Square)
        .semantics { contentDescription = desc }.clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(color))
        Text(no, fontSize = 16.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 10.dp))
        Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 6.dp, end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(detail, fontSize = 11.sp, color = b.muted)
        }
    }
}

/**
 * Einstellungen → Profile & Sitzungen: alle offenen, im Hintergrund laufenden und geschlossenen benannten Tabs mit Status,
 * Arbeitsordner, Modell, Token-Stand und Anzahl der Nachrichten – Klick auf den Eintrag öffnet den Tab, dahinter zwei
 * Symbole: Umbenennen und Endgültig löschen (offene/arbeitende Tabs mit Sicherheitsabfrage, geschlossene mit zweitem Klick).
 */
@Composable
fun TabManagerPanel(app: Claudia) {
    val b = LocalBauhaus.current
    val tabs by app.sessions.collectAsState()
    val background by app.backgroundTabs.collectAsState()
    val closed by app.namedTabs.closed.collectAsState()
    val active by app.activeTab.collectAsState()
    var confirm by remember { mutableStateOf<TabInfo?>(null) }
    val full = tabs.size >= MAX_TABS
    SectionBlock(TAB_MANAGER, b.blue) {
        Text(tr("Alle offenen Tabs, im Hintergrund weiterlaufende Aufträge und geschlossene benannte Tabs – so geht kein Tab verloren."),
            fontSize = 12.sp, color = b.muted)
        Text(tr("{0} offen · {1} im Hintergrund · {2} geschlossen", tabs.size, background.size, closed.size), fontSize = 11.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        tabs.forEach { s -> key("o" + s.id) { LiveTabRow(app, s, background = false, shown = s === active, full = full) { confirm = it } } }
        background.forEach { s -> key("b" + s.id) { LiveTabRow(app, s, background = true, shown = false, full = full) { confirm = it } } }
        closed.forEach { e -> key("c" + e.name.lowercase()) { TabManagerRow(app, TabInfo.of(e), shown = false, full = full) { confirm = it } } }
        if (full && (closed.isNotEmpty() || background.isNotEmpty()))
            Text(tr("Maximal {0} Chat-Tabs offen", MAX_TABS), fontSize = 11.sp, color = b.red, modifier = Modifier.padding(top = 4.dp))
    }
    confirm?.let { e ->
        BauhausDialog(onDismissRequest = { confirm = null }, color = b.red,
            title = { Text(tr("TAB ENDGÜLTIG LÖSCHEN"), fontWeight = FontWeight.Black, letterSpacing = 1.sp) },
            text = {
                Text(if (e.busy) tr("„{0}“ arbeitet gerade. Der Auftrag wird abgebrochen und der Tab vollständig entfernt – auch aus named_tabs.json.", e.name)
                     else tr("„{0}“ ist offen. Der Tab wird geschlossen und vollständig entfernt – der Verlauf bleibt nicht erhalten.", e.name), fontSize = 13.sp)
            },
            dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = TAB_DELETE_CANCEL }) { confirm = null } },
            confirmButton = { DangerButton(tr("Endgültig löschen"), Modifier.semantics { contentDescription = TAB_DELETE_CONFIRM }) { app.deleteTabEntry(e); confirm = null } })
    }
}

/** Offener bzw. Hintergrund-Tab: sammelt seine Werte, damit die Zeile Name, Status, Modell, Tokens und Verlauf live zeigt. */
@Composable
private fun LiveTabRow(app: Claudia, s: ChatSession, background: Boolean, shown: Boolean, full: Boolean, onDelete: (TabInfo) -> Unit) {
    s.title.collectAsState().value; s.named.collectAsState().value; s.busy.collectAsState().value; s.pending.collectAsState().value
    s.workspace.collectAsState().value; s.model.collectAsState().value; s.tokens.collectAsState().value; s.tokenLimit.collectAsState().value
    s.history.events.collectAsState().value; s.chatFrom.collectAsState().value
    TabManagerRow(app, TabInfo.of(s, background), shown, full, onDelete)
}

@Composable
private fun TabManagerRow(app: Claudia, e: TabInfo, shown: Boolean, full: Boolean, onDelete: (TabInfo) -> Unit) {
    val b = LocalBauhaus.current
    var renaming by remember(e.id, e.name) { mutableStateOf(false) }
    var name by remember(e.id, e.name, renaming) { mutableStateOf(e.name) }
    var error by remember(e.id, e.name, renaming) { mutableStateOf<String?>(null) }
    var armed by remember(e.name) { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { kotlinx.coroutines.delay(3000); armed = false } }
    val color = when {
        e.waiting -> b.yellow
        e.state == TabInfo.State.WORKING -> b.blue
        e.state == TabInfo.State.BACKGROUND -> b.yellow
        e.state == TabInfo.State.OPEN -> b.green
        else -> b.muted
    }
    fun rename() { error = app.renameTabEntry(e, name); if (error == null) renaming = false }
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).border(1.dp, if (shown) b.ink else b.line, Square)
        .semantics { contentDescription = TAB_ENTRY + e.name + ": " + e.state.name }) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(color))
            // Klick auf den Eintrag öffnet den Tab, holt ihn zurück oder stellt ihn wieder her
            val reopening = e.state == TabInfo.State.CLOSED || e.state == TabInfo.State.BACKGROUND
            Column(Modifier.weight(1f).semantics { contentDescription = TAB_ENTRY_OPEN + e.name }
                .clickable(enabled = !(reopening && full)) { if (app.openTabEntry(e)) { app.closeSettings(); app.requestInputFocus() } }
                .padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    Text((if (e.waiting) tr("wartet auf Freigabe") else tr(e.state.label)).uppercase() + if (shown) " · " + tr("angezeigt").uppercase() else "",
                        fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp, color = if (color == b.muted) b.muted else MaterialTheme.colorScheme.onSurface)
                    if (e.named) { Spacer(Modifier.width(6.dp)); Box(Modifier.size(6.dp).background(b.blue)); Spacer(Modifier.width(3.dp)); Text(tr("benannt"), fontSize = 10.sp, color = b.muted) }
                }
                Text(listOfNotNull(
                    e.workspace.takeIf { it.isNotBlank() }?.let { java.io.File(it).name.ifEmpty { it } },
                    e.model?.substringAfter(':') ?: tr("kein Modell"),
                    tokenBadgeText(e.tokens.total, suffix = true) + (e.tokenLimit?.let { " / " + Tokens.compact(it) } ?: ""),
                    tr("{0} Nachrichten", e.messages),
                    e.closedAt.takeIf { it > 0 }?.let { tr("geschlossen {0}", closedAt(it)) },
                ).joinToString("  ·  "), fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(end = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                EntryIcon(tr("Umbenennen"), TAB_ENTRY_RENAME + e.name, trash = false, color = MaterialTheme.colorScheme.onSurface) { renaming = !renaming }
                EntryIcon(if (armed) tr("Nochmal klicken: endgültig löschen") else tr("Endgültig löschen"), TAB_ENTRY_DELETE + e.name,
                    trash = true, color = if (armed) b.red else MaterialTheme.colorScheme.onSurface) {
                    when {
                        e.state != TabInfo.State.CLOSED -> onDelete(e)
                        armed -> app.deleteTabEntry(e)
                        else -> armed = true
                    }
                }
            }
        }
        if (armed) Text(tr("Nochmal klicken: endgültig löschen"), fontSize = 11.sp, color = b.red, modifier = Modifier.padding(start = 16.dp, bottom = 4.dp))
        if (renaming) Column(Modifier.padding(start = 16.dp, end = 10.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TinyField(name, { name = it; error = null }, TAB_ENTRY_NAME_FIELD + e.name, 220.dp, hint = tr("Eigener Name"), onEnter = ::rename)
                TinyButton(tr("Übernehmen"), TAB_ENTRY_NAME_APPLY + e.name, onClick = ::rename)
            }
            error?.let { Text(it, fontSize = 11.sp, color = b.red, modifier = Modifier.semantics { contentDescription = TAB_ENTRY_NAME_ERROR + e.name }) }
            if (e.state != TabInfo.State.CLOSED && !e.named) Text(tr("Mit eigenem Namen bleibt der Tab samt Verlauf nach dem Schließen erhalten."), fontSize = 11.sp, color = b.muted)
        }
    }
}

/** Schlichtes Strich-Symbol (1,5 px, ohne Füllung) einer Listenzeile (Tab-Verwaltung, Prompt-Vorlagen): Stift bzw. Papierkorb. */
@Composable
internal fun EntryIcon(label: String, desc: String, trash: Boolean, color: Color, onClick: () -> Unit) = Tip(label) {
    Box(Modifier.semantics { contentDescription = desc }.clickable(onClick = onClick).padding(6.dp)) {
        Canvas(Modifier.size(16.dp)) {
            val u = size.width / 16f
            val line = Stroke(1.5.dp.toPx())
            fun path(vararg p: Pair<Float, Float>, close: Boolean = false) = drawPath(Path().apply {
                moveTo(p[0].first * u, p[0].second * u)
                p.drop(1).forEach { lineTo(it.first * u, it.second * u) }
                if (close) close()
            }, color, style = line)
            if (trash) {
                path(2f to 4f, 14f to 4f)
                path(6f to 4f, 6f to 1.5f, 10f to 1.5f, 10f to 4f)
                path(3.5f to 4f, 4.5f to 14.5f, 11.5f to 14.5f, 12.5f to 4f)
                drawLine(color, Offset(6.5f * u, 6.5f * u), Offset(6.8f * u, 12f * u), 1.dp.toPx())
                drawLine(color, Offset(9.5f * u, 6.5f * u), Offset(9.2f * u, 12f * u), 1.dp.toPx())
            } else {
                path(2f to 14f, 3f to 10.5f, 11f to 2.5f, 13.5f to 5f, 5.5f to 13f, close = true)
                path(9.5f to 4f, 12f to 6.5f)
            }
        }
    }
}
