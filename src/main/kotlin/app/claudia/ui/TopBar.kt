package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.ShortcutAction
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import app.claudia.llm.ProviderPicker
import app.claudia.llm.RouterSlot
import kotlinx.coroutines.launch

// Kopfleiste mit Anbieter- und Modell-Auswahl.

// ------------------------------------------------------------------ Kopfzeile: Logo, Modell-Leiste, Design

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun TopBar(app: Claudia, pickFolder: FolderPicker) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val model by app.model.collectAsState()
    val models by app.models.collectAsState()
    val discovering by app.discovering.collectAsState()
    val down by app.down.collectAsState()
    val excluded by app.excluded.collectAsState()
    val open by app.modelMenu.collectAsState()
    val routerOn by app.routerEnabled.collectAsState()
    val slots by app.routerAssignments.collectAsState()
    val routed by app.routedModel.collectAsState()
    // Kopfzeile: bei aktivem Lokal-Router das Router-Ziel statt des (alten) Einzelmodells des Tabs
    val shown = if (routerOn) routed ?: app.routerTarget(slots, models) ?: model else model
    val favorites by app.favorites.collectAsState()
    // Zweistufige Auswahl: links der Anbieter, rechts nur dessen Modelle
    val providerErrors by app.providerErrors.collectAsState()
    val catalogProviders by app.catalog.providers.collectAsState()
    var providerOpen by remember { mutableStateOf(false) }
    val providerLabels = remember(catalogProviders) { catalogProviders.associate { it.slug to it.name } + ("OPENROUTER" to "OpenRouter") }
    val providerEntries = remember(models, excluded, down, providerErrors, providerLabels) {
        ProviderPicker.providers(models, excluded, down, providerErrors, providerLabels) }
    // Anzeige von A bis Z, davor „ALLE“; die Vorauswahl beim Anbieterwechsel folgt weiter der Fähigkeiten-Reihenfolge
    val sortedEntries = ProviderPicker.alphabetical(providerEntries) { tr(it.label) }
    // Wahl im Anbieter-Feld: Standard „ALLE“; ein verschwundener Anbieter fällt darauf zurück
    var providerScope by remember { mutableStateOf(ALL_PROVIDERS) }
    val currentEntry = providerEntries.firstOrNull { it.name == providerScope }
    val inMenu = currentEntry?.name ?: ALL_PROVIDERS
    // Klon-Modus: solange das Admin-Overlay zu einem verbundenen Klon offen ist, wählt diese Auswahl das LLM des Klons
    val admin by app.admin.collectAsState()
    val clone by app.cloneLlm.collectAsState()
    val cloneMode = clone?.takeIf { admin != null }
    val cloneKey = cloneMode?.active?.optString("key")
    val onlyUsablePref by app.cloneOnlyUsable.collectAsState()
    val onlyUsable = cloneMode != null && onlyUsablePref
    // Modell, auf dem das Menü beim Öffnen steht (aktiv: des Klons im Klon-Modus, sonst das des Tabs)
    val focusKey = if (cloneMode != null) cloneKey else model?.key
    val cloneText = cloneMode?.let { c ->
        val head = tr("Klon {0}", admin?.name.orEmpty()) + "  →  "
        c.active?.let { head + it.optString("id") + "  ·  " + tr(it.optString("provider")) } ?: head + tr(if (c.loaded) "kein Modell aktiv" else "Lade …")
    }
    // Modell-Zeile, an der gerade die Lesezeichen-Schalter (★ · 1 · 2 · 3) offen sind
    var editKey by remember { mutableStateOf<String?>(null) }
    // v0.9.36: Modell, dessen Token-Teil (Reset, Warnlimit) gerade aufgeklappt ist
    var tokenKey by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    // Tastatur-Navigation im Menü: markierte Zeile (Gruppe + Modell); die Auswertung setzt der Menü-Inhalt
    var marked by remember { mutableStateOf<String?>(null) }
    val menuKeys = remember { ModelMenuKeys() }
    LaunchedEffect(open) { if (!open) { query = ""; editKey = null; marked = null; tokenKey = null } }
    // Ruhige Kopfleiste (neutral wie meshchōsei): Theme-Fläche, Farbe nur im Signet und in der feinen Akzentlinie darunter
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).semantics { contentDescription = TOP_BAR }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // Signet: geometrischer C-Ring mit Akzentpunkt
        Row(verticalAlignment = Alignment.CenterVertically) {
            SignetMark(24.dp)
            Spacer(Modifier.width(10.dp))
            Text("CLAUDiA", fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.5.sp)
            Text("  v${app_version()}", fontSize = 11.sp, color = b.muted)
        }
        Spacer(Modifier.width(24.dp))
        // Anbieter-Dropdown (links): nur aktive/konfigurierte Anbieter mit Statuspunkt; im Klon-Modus entfällt es (der Klon hat seine eigene Liste)
        if (cloneMode == null) {
            Box(Modifier.widthIn(min = PROVIDER_FIELD_MIN, max = PROVIDER_FIELD_MAX).semantics { contentDescription = PROVIDER_FIELD }) {
                Tip(currentEntry?.error ?: tr(PROVIDER_FIELD_TIP)) {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).border(2.dp, b.line, Square).clickable { providerOpen = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        currentEntry?.let { ProviderDot(it.ready); Spacer(Modifier.width(10.dp)) }
                        Text(currentEntry?.label?.let { tr(it) } ?: tr("ALLE"), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        Text("▾", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                // Lange Liste in kleinen Fenstern: rollt in eigener Höhe und zeigt dann die gemeinsame Bildlaufleiste
                val providerScroll = rememberScrollState()
                val providerRoom = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
                DropdownMenu(providerOpen, { providerOpen = false }, modifier = Modifier.widthIn(min = 260.dp, max = 420.dp)) {
                    Box {
                    Column(Modifier.heightIn(max = (providerRoom - PROVIDER_MENU_CHROME).coerceAtLeast(PROVIDER_MENU_MIN_HEIGHT)).verticalScroll(providerScroll)
                        .padding(end = SCROLLBAR_WIDTH)) {
                    if (providerEntries.isEmpty()) DropdownMenuItem(text = { Text(tr("Keine Anbieter aktiv"), fontSize = 13.sp) }, onClick = { providerOpen = false })
                    else DropdownMenuItem(modifier = Modifier.semantics { contentDescription = PROVIDER_ITEM + ALL_PROVIDERS_DESC; selected = currentEntry == null },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(Modifier.width(20.dp))
                                Text(tr("ALLE"), fontSize = 13.sp, fontWeight = if (currentEntry == null) FontWeight.Bold else FontWeight.Normal)
                                Spacer(Modifier.width(10.dp))
                                Text(providerEntries.sumOf { it.count }.toString(), fontSize = 11.sp, color = b.muted)
                            }
                        }, onClick = { providerOpen = false; providerScope = ALL_PROVIDERS })
                    sortedEntries.forEach { e ->
                        DropdownMenuItem(modifier = Modifier.semantics { contentDescription = PROVIDER_ITEM + e.name },
                            text = {
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        ProviderDot(e.ready)
                                        Spacer(Modifier.width(10.dp))
                                        Text(tr(e.label), fontSize = 13.sp, fontWeight = if (e.name == inMenu) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f, false))
                                        Spacer(Modifier.width(10.dp))
                                        Text(e.count.toString(), fontSize = 11.sp, color = b.muted)
                                    }
                                    e.error?.let { Text(it, fontSize = 11.sp, color = b.red) }
                                }
                            }, onClick = { providerOpen = false; providerScope = e.name; app.pickProvider(e.name) })
                    }
                    }
                    // Die Bildlaufleiste kann keine intrinsische Messung → abschirmen
                    NoIntrinsics(Modifier.matchParentSize()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                            VisibleVerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(providerScroll),
                                providerScroll.maxValue in 1 until Int.MAX_VALUE, PROVIDER_MENU_SCROLLBAR)
                        }
                    }
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
        }
        // Modell-Leiste: kompakt (340–500 dp) auf eigener Fläche – innen hell bzw. dunkel lesbar wie bisher
        Box(Modifier.widthIn(min = MODEL_FIELD_MIN, max = MODEL_FIELD_MAX).semantics { contentDescription = MODEL_FIELD }) {
            Tip(tr(MODEL_FIELD_TIP)) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).border(2.dp, b.line, Square).clickable { app.setModelMenu(true) }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(when { cloneMode != null -> if (cloneKey != null) b.green else b.muted; shown == null -> b.muted
                    shown.local -> b.green; shown.free -> b.yellow; else -> b.blue }))
                Spacer(Modifier.width(10.dp))
                Text(cloneText ?: shown?.let { (if (routerOn) tr("Lokal-Router") + " → " else "") + "${it.id}  ·  ${tr(it.provider.label)}${when { it.local -> ""; it.anonymous -> tr(" · anonym"); it.free -> tr(" · kostenlos"); else -> "" }}" +
                    it.badges.takeIf { b -> b.isNotEmpty() }?.joinToString(" · ", prefix = "  ·  ").orEmpty() }
                    ?: if (discovering) tr("Suche Modelle …") else tr("Kein Modell gefunden – Ollama/LM Studio starten oder einen Key eintragen"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("▾", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            }
            // Das Menü ist ein eigenes Popup und wertet seine Tasten deshalb selbst aus: Alt+M, Alt+W (Klon-Modus), Navigation
            val canFilter = cloneMode != null && models.any { !cloneUsable(it, cloneMode.models) }
            DropdownMenu(open, { app.setModelMenu(false); query = ""; editKey = null }, modifier = Modifier.widthIn(min = MODEL_MENU_MIN_WIDTH, max = MODEL_MENU_MAX_WIDTH)
                .onPreviewKeyEvent { e ->
                    altKey(e, Key.M, 'm') { app.setModelMenu(false) } || (canFilter && altKey(e, Key.W, 'w') { app.toggleCloneOnlyUsable() }) || menuKeys.handle(e)
                }) {
              // Eigene Scroll-Spalte mit begrenzter Höhe und sichtbarer Leiste (36+ Modelle per Mausrad oder Leiste);
              // beim Öffnen steht das aktive Modell im Blick (wie im Klon-Menü: Zeilennummer in der Liste ermitteln)
              // Im Klon-Modus ohne Stufen-Gruppe (die gehört zum Tab); Favoriten bleiben
              // „Nur wählbare“ (Klon-Modus): was der Klon nicht nutzen kann, fällt ganz aus der Liste
              val blocked = cloneMode?.let { c -> models.filterNot { cloneUsable(it, c.models) }.mapTo(HashSet()) { it.key } }.orEmpty()
              // Normalmodus: Modelle des im Anbieter-Feld gewählten Anbieters (oder aller); angepinnte (providers.json) stehen wie Favoriten ganz oben
              val scoped = if (cloneMode != null || inMenu == ALL_PROVIDERS) models else models.filter { it.provider.name == inMenu }
              val pinnedKeys = if (cloneMode != null) emptySet() else scoped.groupBy { it.provider.name }.flatMap { (name, own) ->
                  catalogProviders.firstOrNull { it.slug.equals(name, true) }?.pinned.orEmpty().mapNotNull { id -> own.firstOrNull { it.id == id }?.key }
              }.toSet()
              val listed = filterModels(scoped, query).let { l -> if (onlyUsable) l.filterNot { it.key in blocked } else l }
              val groups = ModelGroups(listed, down, excluded, first = focusKey, slots = if (cloneMode != null) emptyMap() else slots, favorites = favorites + pinnedKeys)
              val lazyMenuState = androidx.compose.foundation.lazy.rememberLazyListState()
              LaunchedEffect(onlyUsable, cloneMode?.loaded, inMenu) {
                  // je Gruppe eine Überschrift davor – dieselbe Zählung wie die Zeilen unten
                  val flat = groups.flatMap { (_, l) -> listOf<String?>(null) + l.map { it.key } }
                  val at = focusKey?.let { flat.indexOf(it) } ?: -1
                  if (at > 0) lazyMenuState.scrollToItem(at - 1)
              }
              val pick = { m: LlmModel ->
                  editKey = null
                  if (cloneMode == null) { app.setRouterEnabled(false); app.selectModel(m) } else app.setCloneModel(m)
                  app.setModelMenu(false); query = ""
              }
              val rows = menuRows(groups, blocked)
              // ohne eigene Markierung gilt bei getipptem Suchtext der erste Treffer
              fun current(): MenuRow? = rows.firstOrNull { it.id == marked } ?: if (query.isNotBlank()) rows.firstOrNull() else null
              menuKeys.handle = handle@{ e ->
                  if (e.type != KeyEventType.KeyDown || e.isAltPressed || e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed) return@handle false
                  // Token-Teil offen: Tasten gehören dem Limit-Feld (Esc klappt ihn zu)
                  if (tokenKey != null) return@handle if (e.key == Key.Escape) { tokenKey = null; true } else false
                  if (e.key == Key.Escape) { app.setModelMenu(false); return@handle true }
                  if (e.key == Key.Enter || e.key == Key.NumPadEnter) return@handle current()?.let { pick(it.model); true } ?: false
                  // Ausgangspunkt: Markierung, sonst das aktive Modell
                  val start = current()?.id ?: rows.firstOrNull { it.model.key == focusKey }?.id
                  val from = rows.indexOfFirst { it.id == start }
                  fun step(by: Int) = if (from < 0) (if (by > 0) 0 else rows.lastIndex) else (from + by).coerceIn(0, rows.lastIndex)
                  val to = when (e.key) {
                      Key.DirectionUp -> step(-1)
                      Key.DirectionDown -> step(1)
                      Key.PageUp -> step(-pageStep(lazyMenuState, rows))
                      Key.PageDown -> step(pageStep(lazyMenuState, rows))
                      Key.MoveHome -> 0
                      Key.MoveEnd -> rows.lastIndex
                      else -> return@handle false
                  }
                  rows.getOrNull(to)?.let { marked = it.id }
                  true
              }
              val mark = current()
              LaunchedEffect(mark?.id) { mark?.let { androidx.compose.runtime.withFrameNanos {}; lazyMenuState.reveal(it.index) } }
              // In niedrigen Fenstern schrumpft die Liste: sonst rollt das ganze Menü zum Suchfeld und der Listenanfang verschwindet
              val window = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
              val listHeight = (window - MODEL_MENU_CHROME).coerceIn(MODEL_MENU_MIN_HEIGHT, MODEL_MENU_MAX_HEIGHT)
              ModelMenuViewport(lazyMenuState, MODEL_MENU, MODEL_MENU_SCROLLBAR, height = listHeight) {
                groups.forEachIndexed { gi, (title, list) ->
                    item(key = "g-$gi-$title") {
                        GroupHeader(tr(title), groupAccent(gi, b), trailing = if (title == ROUTER_GROUP && slots.isNotEmpty()) ({
                            // Kompakter Ein-/Ausschalter rechts in der Überschrift (sichtbar, sobald eine Stufe 1/2/3 vergeben ist)
                            Row(Modifier.fillMaxHeight().semantics { contentDescription = ROUTER_ACTIVATE }
                                .clickable { if (routerOn) app.setRouterEnabled(false) else { app.activateRouter(); app.setModelMenu(false); query = "" } }
                                .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (routerOn) tr("aktiv") else tr("aus"), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    color = if (routerOn) b.green else MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.size(10.dp).background(if (routerOn) b.green else Color.Black).border(1.dp, b.line))
                            }
                        }) else null)
                    }
                    items(list.size, key = { idx -> "$title-${list[idx].key}" }) { idx ->
                        val m = list[idx]
                        // Klon-Modus: nur was der Klon meldet ist wählbar, der Rest steht ausgegraut und nicht klickbar da
                        val usable = m.key !in blocked
                        ModelMenuRow(m, selected = if (cloneMode != null) m.key == cloneKey else m.key == model?.key && !routerOn, isDown = m.key in down, editing = editKey == m.key,
                            favorite = m.key in favorites, mySlots = RouterSlot.entries.filter { slots[it] == m.key },
                            enabled = usable, marked = mark?.id == menuRowId(title, m),
                            onPick = { pick(m) },
                            onEdit = { editKey = if (editKey == m.key) null else m.key },
                            onFavorite = { app.toggleFavorite(m.key) }, onSlot = { s -> app.toggleRouterSlot(s, m.key) },
                            tokens = if (cloneMode == null) ({ ModelTokenBadge(app, m, tokenKey == m.key) { tokenKey = if (tokenKey == m.key) null else m.key } }) else null)
                        if (cloneMode == null && tokenKey == m.key) ModelTokenEditor(app, m)
                    }
                }
                if (models.isEmpty()) item(key = "empty") { DropdownMenuItem(text = { Text(tr("Keine Modelle erkannt")) }, onClick = { app.setModelMenu(false) }) }
                else if (groups.isEmpty()) item(key = "none") { Text(when {
                    onlyUsable && cloneMode?.loaded == false -> tr("Lade …")
                    onlyUsable && query.isBlank() -> tr("Kein wählbares Modell")
                    cloneMode == null && query.isBlank() && providerErrors[inMenu] != null -> providerErrors.getValue(inMenu!!)
                    else -> tr("Kein Modell passt zu „{0}“", query)
                },fontSize = 12.sp, color = b.muted, modifier = Modifier.padding(12.dp)) }
              }
              // unten: kompaktes Suchfeld, daneben im Klon-Modus der Filter-Schalter (Alt+W)
              Row(verticalAlignment = Alignment.CenterVertically) {
                  ModelSearchField(query, { if (it != query) marked = null; query = it }, MODEL_SEARCH, Modifier.weight(1f))
                  if (blocked.isNotEmpty()) FilterToggle(tr(CLONE_ONLY_USABLE_TIP), onlyUsable, CLONE_ONLY_USABLE) { app.toggleCloneOnlyUsable() }
              }
            }
        }
        // ↻ gehört zur LLM-Auswahl: direkt rechts daneben
        Spacer(Modifier.width(6.dp))
        IconButtonQuiet("↻", withKeys(tr("Modelle neu laden"), ShortcutOverview.RELOAD_MODELS), REFRESH_MODELS, enabled = !discovering) {
            scope.launch { app.discoverModels() }
        }
        Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
        // Rechts vier rahmenlose Menüpunkte: ⚙ Einstellungen · Wecker Zeitplan · ? Handbuch · Über – Kürzel jeweils im Tooltip
        val schedules by app.schedules.list.collectAsState()
        val active = schedules.count { it.enabled }
        val keys by app.shortcuts.state.collectAsState()
        fun hint(label: String, a: ShortcutAction): String = withKeys(label, keys.bindings[a])
        val settingsOpen by app.settings.collectAsState()
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.semantics { contentDescription = TOP_MENU }) {
            IconButtonQuiet(Icons.Filled.Settings, hint(tr("Einstellungen"), ShortcutAction.SETTINGS), SETTINGS_BUTTON) {
                if (settingsOpen != null) app.closeSettings() else { app.closeHelp(); app.openSettings() }
            }
            IconButtonQuiet(Icons.Filled.Alarm, hint(tr("Zeitplan"), ShortcutAction.SCHEDULE) + (if (active > 0) " · " + tr("{0} aktiv", active) else ""),
                SCHEDULE_BUTTON) { app.closeHelp(); app.openSettings(Claudia.SettingsPage.COMMANDS) }
            // „?“ öffnet wie F1 direkt das Handbuch
            IconButtonQuiet("?", hint(tr("Handbuch"), ShortcutAction.HELP), HELP_BUTTON) { app.openHelp(handbook = true) }
            TextButtonQuiet(tr("Über"), hint(tr("Über"), ShortcutAction.ABOUT), ABOUT_BUTTON) { app.openAbout() }
        }
        val about by app.about.collectAsState()
        if (about) AboutDialog(app) { app.closeAbout() }
    }
}

const val SCHEDULE_BUTTON = "Zeitplan öffnen"

/** Kennungen der Kopfleiste (Tests, Barrierefreiheit). */
const val TOP_BAR = "Kopfleiste"
const val MODEL_FIELD = "Modell-Auswahl"
const val PROVIDER_FIELD = "Anbieter-Auswahl"
const val PROVIDER_ITEM = "Anbieter-Eintrag "
/** Wert der Anbieter-Auswahl für „alle gemeinsam“ (kein gültiger Anbietername). */
const val ALL_PROVIDERS = "*"
const val ALL_PROVIDERS_DESC = "ALLE"
const val PROVIDER_MENU_SCROLLBAR = "Bildlaufleiste Anbieter"
/** Höhe rund um die Anbieter-Liste: Randabstände und Innenränder des Menüs. */
private val PROVIDER_MENU_CHROME = 128.dp
private val PROVIDER_MENU_MIN_HEIGHT = 96.dp
const val PROVIDER_FIELD_TIP = "Anbieter wählen – das Modell-Menü zeigt dann nur dessen Modelle"
val PROVIDER_FIELD_MIN = 150.dp
val PROVIDER_FIELD_MAX = 220.dp

/** Statuspunkt eines Anbieters: grün = einsatzbereit, rot = Abruf fehlgeschlagen, grau = alle Modelle nicht erreichbar. */
@Composable
private fun ProviderDot(ready: ProviderPicker.Ready?) {
    val b = LocalBauhaus.current
    Box(Modifier.size(10.dp).background(when (ready) {
        ProviderPicker.Ready.READY -> b.green
        ProviderPicker.Ready.ERROR -> b.red
        else -> b.muted
    }))
}
const val MODEL_ITEM = "Modell-Eintrag "
const val TOP_BAR_ACCENT = "Kopfleisten-Akzentlinie"
val TOP_BAR_LINE = 2.dp
const val REFRESH_MODELS = "Modelle neu suchen"
val MODEL_FIELD_MIN = 340.dp
val MODEL_FIELD_MAX = 500.dp
val MODEL_MENU_MIN_WIDTH = 520.dp
val MODEL_MENU_MAX_WIDTH = 760.dp

private fun app_version() = app.claudia.AppVersion.NAME
