package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import app.claudia.llm.RouterSlot

// Bausteine des Modell-Menüs: Zeilen, Gruppen, Suche, Filter.

/**
 * Listenteil eines Modell-Menüs (Kopfzeile und Klon-Admin): feste Größe, nur sichtbare Zeilen werden gemessen, eigene
 * Bildlaufleiste. Ein Dropdown misst seinen Inhalt intrinsisch – bei hunderten Zeilen sprengt das die Constraints von
 * Compose; deshalb liegt die Liste hinter [NoIntrinsics].
 */
@Composable
fun ModelMenuViewport(state: androidx.compose.foundation.lazy.LazyListState, desc: String, scrollbarDesc: String, modifier: Modifier = Modifier,
                      width: androidx.compose.ui.unit.Dp = MODEL_MENU_MAX_WIDTH, height: androidx.compose.ui.unit.Dp = MODEL_MENU_MAX_HEIGHT,
                      content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    NoIntrinsics(Modifier.width(width).height(height).then(modifier)) {
        androidx.compose.foundation.lazy.LazyColumn(state = state, modifier = Modifier.width(width).heightIn(max = height).padding(end = 10.dp)
            .semantics { contentDescription = desc }, content = content)
        Box(Modifier.fillMaxSize()) {
            // Die Scrollbar kann keine intrinsische Messung (unendliche Höhe) → abschirmen
            NoIntrinsics(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
                androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(state),
                    Modifier.fillMaxHeight().padding(vertical = 4.dp).semantics { contentDescription = scrollbarDesc }, style = bauhausScrollbarStyle())
            }
        }
    }
}

/** Deckkraft nicht wählbarer Einträge (Klon-Modus). */
const val MODEL_DISABLED_ALPHA = 0.35f
const val CLONE_ONLY_USABLE = "Filter: Nur wählbare"

const val CLONE_ONLY_USABLE_TIP = "Nur wählbare Modelle anzeigen (Alt+W)"

/** Alt+Buchstabe (ohne weitere Modifikatoren); auch das zugehörige Zeichen-Ereignis wird verbraucht, damit nichts ins Suchfeld gerät. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun altKey(e: androidx.compose.ui.input.key.KeyEvent, key: Key, char: Char, action: () -> Unit): Boolean {
    if (!e.isAltPressed || e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed) return false
    if (e.key != key && e.utf16CodePoint != char.code) return false
    if (e.type == KeyEventType.KeyDown && e.key == key) action()
    return true
}

const val MODEL_FIELD_TIP = "Modell-Auswahl (Alt+M)"
/** Kennung der per Tastatur markierten Zeile (Tests/Screenreader); Suffix = Modell-Schlüssel. */
const val MODEL_MARKED = "Markiert "

/** Tasten des offenen Modell-Menüs; die Auswertung setzt der Menü-Inhalt, der die Zeilen kennt. */
internal class ModelMenuKeys { var handle: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { false } }

/** Wählbare Zeile des Menüs; [index] = Position in der Liste einschließlich der Überschriften. */
internal class MenuRow(val id: String, val model: LlmModel, val index: Int)

internal fun menuRowId(group: String, m: LlmModel) = "$group-${m.key}"

internal fun menuRows(groups: List<Pair<String, List<LlmModel>>>, blocked: Set<String>): List<MenuRow> {
    var index = 0
    return groups.flatMap { (title, list) ->
        index++                                                              // Überschrift
        list.mapNotNull { m -> val at = index++; if (m.key in blocked) null else MenuRow(menuRowId(title, m), m, at) }
    }
}

/** Seitensprung: ganz sichtbare wählbare Zeilen, eine bleibt als Anschluss stehen. */
internal fun pageStep(state: androidx.compose.foundation.lazy.LazyListState, rows: List<MenuRow>): Int {
    val info = state.layoutInfo
    val selectable = rows.mapTo(HashSet()) { it.index }
    val visible = info.visibleItemsInfo.count { it.index in selectable && it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }
    return (visible - 1).coerceAtLeast(1)
}

/** Nur so weit scrollen, dass die Zeile [index] ganz sichtbar ist; nach oben mit dem Eintrag davor (ggf. die Überschrift). */
internal suspend fun androidx.compose.foundation.lazy.LazyListState.reveal(index: Int) {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
    if (item != null && item.offset >= info.viewportStartOffset && item.offset + item.size <= info.viewportEndOffset) return
    val above = if (item != null) item.offset < info.viewportStartOffset else index < firstVisibleItemIndex
    if (above) scrollToItem((index - 1).coerceAtLeast(0))
    else {
        scrollToItem(index)
        // an die Unterkante schieben; am Listenende steht die Zeile schon dort (scrollToItem wird begrenzt)
        val now = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
        scrollBy((now.offset + now.size - layoutInfo.viewportEndOffset).toFloat())
    }
}

/** Farbe des Filter-Symbols: eingeschaltet Vordergrundfarbe, ausgeschaltet ausgegraut. */
fun filterTint(b: Bauhaus, on: Boolean): Color = if (on) b.ink else b.muted.copy(alpha = FILTER_OFF_ALPHA)
const val FILTER_OFF_ALPHA = 0.5f

/** Rahmenloser Augen-Schalter (so groß wie die Werkzeug-Knöpfe) ohne Farbfläche; der Zustand steckt nur in [filterTint]. */
@Composable
internal fun FilterToggle(tooltip: String, on: Boolean, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Box(Modifier.padding(end = 8.dp)) {
        Tip(tooltip) {
            Box(Modifier.size(ICON_BUTTON_SIZE)
                .semantics { contentDescription = desc; selected = on; role = androidx.compose.ui.semantics.Role.Button }.clickable(onClick = onClick),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Visibility, contentDescription = null, tint = filterTint(b, on), modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Kurzer Tooltip-Text je Router-Stufe an den Badges `[1]`/`[2]`/`[3]`. */
fun slotTip(s: RouterSlot): String = when (s) { RouterSlot.GENERAL -> "1 = Alltag"; RouterSlot.CODING -> "2 = Coding"; RouterSlot.ESCALATION -> "3 = Eskalation" }

/**
 * Ein Eintrag der Modell-Liste. Kurzer Klick wählt das Modell ([onPick]); langes Drücken ([MODEL_LONG_PRESS_MS]) oder
 * Rechtsklick öffnet direkt an der Zeile die Lesezeichen-Schalter ★ · [1] · [2] · [3] ([onEdit]). Unmarkierte Modelle
 * sehen im Normalzustand aus wie bisher; vergebene Stufen und Sterne bleiben dezent sichtbar.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ModelMenuRow(m: LlmModel, selected: Boolean, isDown: Boolean, editing: Boolean, favorite: Boolean, mySlots: List<RouterSlot>,
                         enabled: Boolean = true, marked: Boolean = false, onPick: () -> Unit, onEdit: () -> Unit, onFavorite: () -> Unit, onSlot: (RouterSlot) -> Unit,
                         /** v0.9.36: Token-Zähler am Ende der Zeile (null = keiner, z. B. im Klon-Modus). */
                         tokens: (@Composable () -> Unit)? = null) {
    val b = LocalBauhaus.current
    val base = androidx.compose.ui.platform.LocalViewConfiguration.current
    val slow = remember(base) { object : androidx.compose.ui.platform.ViewConfiguration by base { override val longPressTimeoutMillis = MODEL_LONG_PRESS_MS } }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides slow) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(when { marked -> b.ink.copy(alpha = 0.10f); editing -> b.blue.copy(alpha = 0.06f); else -> Color.Transparent })
            .then(if (marked) Modifier.semantics { contentDescription = MODEL_MARKED + m.key } else Modifier)
            .onClick(matcher = androidx.compose.foundation.PointerMatcher.mouse(androidx.compose.ui.input.pointer.PointerButton.Secondary), onClick = onEdit)
            // nicht wählbar: kein Klick und keine Hervorhebung; die Lesezeichen bleiben per langem Druck erreichbar
            .then(if (enabled) Modifier.combinedClickable(onClick = onPick, onLongClick = onEdit)
                  else Modifier.combinedClickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = {}, onLongClick = onEdit))
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp).alpha(if (enabled) 1f else MODEL_DISABLED_ALPHA)
                .semantics { contentDescription = MODEL_ITEM + m.key; if (!enabled) disabled() }) {
                Text(if (isDown) "★ ${m.id}" else m.id, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isDown) b.muted else Color.Unspecified, softWrap = true, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp))
                ModelInfoRow(m)
            }
            if (editing) {
                Row(Modifier.padding(start = 6.dp).semantics { contentDescription = MODEL_BOOKMARKS + m.key },
                    horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tip(if (favorite) tr("Favorit entfernen") else tr("Als Favorit markieren")) {
                        Text(if (favorite) "★" else "☆", fontSize = 16.sp, color = if (favorite) b.yellow else b.muted,
                            modifier = Modifier.semantics { contentDescription = MODEL_FAVORITE + m.key; this.selected = favorite }
                                .clickable(onClick = onFavorite).padding(horizontal = 4.dp, vertical = 2.dp))
                    }
                    RouterSlot.entries.forEach { s -> SlotBadge(s, s in mySlots, Modifier.semantics { contentDescription = MODEL_SLOT + "${s.ordinal + 1} " + m.key }) { onSlot(s) } }
                }
            } else if (favorite || mySlots.isNotEmpty()) {
                // vergebene Lesezeichen dezent auch im Normalzustand
                Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (favorite) Text("★", fontSize = 12.sp, color = b.yellow.copy(alpha = 0.8f))
                    mySlots.forEach { s -> SlotBadge(s, true, Modifier.alpha(0.7f), small = true, onClick = null) }
                }
            }
            tokens?.invoke()
        }
    }
}

/** Kleines quadratisches Bauhaus-Badge `1`/`2`/`3` einer Router-Stufe; gefüllt = diesem Modell zugewiesen. */
@Composable
private fun SlotBadge(s: RouterSlot, on: Boolean, modifier: Modifier = Modifier, small: Boolean = false, onClick: (() -> Unit)?) {
    val b = LocalBauhaus.current
    val accent = when (s) { RouterSlot.GENERAL -> b.blue; RouterSlot.CODING -> b.red; RouterSlot.ESCALATION -> b.yellow }
    val size = if (small) 16.dp else 20.dp
    val box: @Composable () -> Unit = {
        Box(modifier.size(size).background(if (on) accent else Color.Transparent).border(1.dp, if (on) accent else b.muted, Square)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
            Text("${s.ordinal + 1}", fontSize = if (small) 10.sp else 11.sp, fontWeight = FontWeight.Bold,
                color = if (on) (if (s == RouterSlot.ESCALATION) Color.Black else Color.White) else b.muted)
        }
    }
    if (onClick != null) Tip(tr(slotTip(s))) { box() } else box()
}

/** Zweite Zeile eines Modell-Eintrags: Anbieter · Zugang, „ohne Werkzeuge“ und alle Kennzeichen – umbrechend statt abgeschnitten. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModelInfoRow(m: LlmModel) {
    val b = LocalBauhaus.current
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(modelInfoLine(m), fontSize = 11.sp, color = b.muted, modifier = Modifier.align(Alignment.CenterVertically))
        if (!m.tools) Text(tr("  ohne Werkzeuge"), fontSize = 11.sp, color = b.red, modifier = Modifier.align(Alignment.CenterVertically))
        m.badges.forEach { badge -> Badge(badge) }
    }
}

/** Modell passt zur Suche (ID oder Anbieter, auch übersetzt; mehrere Wörter = alle müssen passen). */
fun modelMatches(id: String, provider: String, query: String): Boolean {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val hay = (id + " " + provider + " " + tr(provider)).lowercase()
    return words.all { it in hay }
}

/** Modelle nach Suchtext filtern (für das Menü oben). */
fun filterModels(models: List<LlmModel>, query: String): List<LlmModel> = models.filter { modelMatches(it.id, it.provider.label, query) }

/**
 * Kompaktes 40-dp-Suchfeld am unteren Rand eines Modell-Menüs: „Modell oder Anbieter suchen …“ und × zum Leeren.
 * Fokussiert sich beim Öffnen, damit man gleich tippen kann.
 */
@Composable
fun ModelSearchField(query: String, onChange: (String) -> Unit, desc: String, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } }
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).height(MODEL_SEARCH_HEIGHT).border(1.dp, b.line, CALM_SHAPE)
        .semantics { contentDescription = MODEL_SEARCH_BOX + desc }, verticalAlignment = Alignment.CenterVertically) {
        Text("⌕", fontSize = 14.sp, color = b.muted, modifier = Modifier.padding(start = 8.dp, end = 4.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            androidx.compose.foundation.text.BasicTextField(query, onChange, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = desc })
            if (query.isEmpty()) Text(tr(MODEL_SEARCH_HINT), fontSize = 13.sp, color = b.muted)
        }
        if (query.isNotEmpty()) Text("×", fontSize = 16.sp, color = b.muted, modifier = Modifier.clickable { onChange("") }
            .semantics { contentDescription = MODEL_SEARCH_CLEAR + desc }.padding(horizontal = 10.dp))
    }
}
val MODEL_SEARCH_HEIGHT = 40.dp
const val MODEL_SEARCH_HINT = "Modell oder Anbieter suchen …"
const val MODEL_SEARCH_BOX = "Suchleiste: "
const val MODEL_SEARCH_CLEAR = "Suche leeren: "
const val MODEL_SEARCH = "Modelle suchen"
/** Anbieter · Zugang (lokal / CLI / anonym / mit Key / kostenpflichtig). */
fun modelInfoLine(m: LlmModel): String = listOf(tr(m.provider.label), when {
    m.local -> tr("lokal"); m.cli -> tr("CLI"); m.anonymous -> tr("anonym"); !m.free -> tr("kostenpflichtig"); else -> tr("mit Key")
}).joinToString(" · ")

/**
 * Gruppen der Modell-Leiste nach Fähigkeit & Verfügbarkeit: lokal → kostenlos mit Key (Tools & Coding) → anonym ohne
 * Anmeldung → weitere kostenlose → kostenpflichtig. Innerhalb nach [LlmModel.sortByCapability].
 */
fun ModelGroups(models: List<LlmModel>, down: Set<String> = emptySet(), excluded: Set<String> = emptySet(), first: String? = null,
                slots: Map<RouterSlot, String> = emptyMap(), favorites: Set<String> = emptySet()): List<Pair<String, List<LlmModel>>> {
    // Ausgeschlossene Modelle (Einstellungen → Anbieter) erscheinen gar nicht – auch nicht unter „nicht erreichbar“
    val models = app.claudia.llm.ExcludedModels.filter(models, excluded)
    // Lesezeichen ganz oben: belegte Router-Stufen 1 → 2 → 3, danach Favoriten ★ – jeweils nur einmal, nicht noch einmal weiter unten
    val reachable = models.filter { it.key !in down }
    val routed = RouterSlot.entries.mapNotNull { s -> slots[s]?.let { k -> reachable.firstOrNull { it.key == k } } }.distinctBy { it.key }
    val starred = LlmModel.sortByCapability(reachable.filter { it.key in favorites && routed.none { r -> r.key == it.key } })
    val pinned = (routed + starred).map { it.key }.toSet()
    val top = listOf(ROUTER_GROUP to routed, FAVORITES_GROUP to starred).filter { it.second.isNotEmpty() }
    return top + modelTierGroups(models.filter { it.key !in pinned }, down, first)
}

private fun modelTierGroups(models: List<LlmModel>, down: Set<String>, first: String?): List<Pair<String, List<LlmModel>>> {
    val sorted = LlmModel.sortByCapability(models.filter { it.key !in down })
    // CLI-Programme: je Programm eine eigene Gruppe unter seinem Namen aus cli_backends.txt (z. B. „CLAUDE CLI (ABO)“)
    return app.claudia.llm.Tier.values().flatMap { t ->
        val ms = sorted.filter { it.tier == t }.let { l ->
            // Kostenpflichtig (oft 400+ OpenRouter-Modelle): aktives/zuletzt genutztes, angepinnte und Top-Modelle zuerst, dann A–Z
            if (t != app.claudia.llm.Tier.PAID) l else l.sortedWith(compareByDescending<LlmModel> { it.key == first }.thenByDescending { it.preferred }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.id })
        }
        if (t == app.claudia.llm.Tier.CLI) ms.groupBy { it.provider.label }.map { (label, list) -> label.uppercase() to list } else listOf(t.title to ms)
    }.filter { it.second.isNotEmpty() } +
        // ≥ 3 Fehlversuche: ausgelistet ganz unten (bei Wiedererreichbarkeit automatisch zurück)
        listOf(UNREACHABLE_GROUP to LlmModel.sortByCapability(models.filter { it.key in down })).filter { it.second.isNotEmpty() }
}

/**
 * Farbe des Bauhaus-Balkens der [index]-ten Modellgruppe – unabhängig vom Gruppennamen zyklisch aus den Farben der aktiven
 * Palette (Primär/Rot → Sekundär/Blau → Tertiär/Gelb → …), sodass benachbarte Blöcke immer verschieden gefärbt sind.
 */
fun groupAccent(index: Int, b: Bauhaus): androidx.compose.ui.graphics.Color = listOf(b.red, b.blue, b.yellow)[Math.floorMod(index, 3)]

/** Gruppen-Überschrift im Modell-Dropdown: dezent hinterlegter Farbstreifen über die volle Breite + kräftiger Balken links. */
@Composable
fun GroupHeader(title: String, color: androidx.compose.ui.graphics.Color, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp).height(IntrinsicSize.Min).background(color.copy(alpha = 0.16f))
        .semantics { contentDescription = "$MODEL_GROUP_HEADER $title" }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(color))
        Spacer(Modifier.width(10.dp))
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, color = LocalBauhaus.current.ink,
            modifier = Modifier.padding(vertical = 6.dp).weight(1f))
        trailing?.invoke()
    }
}

/** Kennung der Gruppen-Überschriften im Modell-Dropdown (Tests). */
const val MODEL_GROUP_HEADER = "Modellgruppe"

/** Titel der Gruppe ausgelisteter Modelle. */
const val UNREACHABLE_GROUP = "NICHT ERREICHBAR (★)"

/** Titel der Lesezeichen-Gruppen ganz oben im Modell-Dropdown. */
const val ROUTER_GROUP = "LOKAL-ROUTER · STUFEN"
const val FAVORITES_GROUP = "FAVORITEN ★"
/** Kennungen der Lesezeichen-Schalter an einer Modell-Zeile (Tests/Screenreader); Suffix = Modell-Schlüssel. */
const val MODEL_BOOKMARKS = "Lesezeichen "
const val MODEL_FAVORITE = "Favorit umschalten "
const val MODEL_SLOT = "Router-Stufe "
const val ROUTER_ACTIVATE = "Lokal-Router aktivieren"
/** Haltedauer bis zum Öffnen der Lesezeichen-Schalter an einer Modell-Zeile. */
const val MODEL_LONG_PRESS_MS = 800L

/** Herkunft eines Keys lesbar (Umgebung/Shell/Konfiguration). */
fun sourceLabel(src: String): String = when {
    src.startsWith("Umgebung ") -> tr("Umgebung {0}", src.removePrefix("Umgebung "))
    src.startsWith("Shell ") -> tr("Shell {0}", src.removePrefix("Shell "))
    else -> tr(src)
}

/** Modell-Dropdown: höchstens so hoch, Inhalt scrollt mit eigener Leiste. */
val MODEL_MENU_MAX_HEIGHT = 420.dp
val MODEL_MENU_MIN_HEIGHT = 120.dp
/** Höhe rund um die Modellliste: Ränder des Menüs und Suchfeld. */
val MODEL_MENU_CHROME = 168.dp
const val MODEL_MENU = "Modellliste"
const val MODEL_MENU_SCROLLBAR = "Bildlaufleiste Modellliste"
