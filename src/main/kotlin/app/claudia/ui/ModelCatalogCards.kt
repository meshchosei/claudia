package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.i18n.tr
import app.claudia.llm.CatalogProvider
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmModel
import app.claudia.llm.ModelHealth
import app.claudia.llm.Provider
import app.claudia.llm.ProviderData
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Karten für Modell-Erkennung, Online-Quellen und eigene Endpunkte.

/** Modell-Erkennung: Hinweise, Anbieter des Free-LLM-Katalogs (Key-Feld, an/aus) und eigener Endpunkt. */
@Composable
internal fun ModelNotesCard(app: Claudia) {
    val b = LocalBauhaus.current
    val notes by app.llmNotes.collectAsState()
    val models by app.models.collectAsState()
    val discovering by app.discovering.collectAsState()
    val providers by app.catalog.providers.collectAsState()
    val sources by app.keySources.collectAsState()
    var keyFor by remember { mutableStateOf<String?>(null) }
    var key by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val down by app.down.collectAsState()
    val excluded by app.excluded.collectAsState()
    var expanded by remember { mutableStateOf(setOf<String>()) }
    // Gar kein LLM gefunden → Karte klappt auf (Key eintragen bzw. Hinweise lesen)
    Card("MODELL-ERKENNUNG", b.blue, alert = models.isEmpty() && !discovering) {
        notes.forEach { Text("· $it", fontSize = 12.sp) }
        if (models.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(tr("Kein Modell gefunden. Ollama oder LM Studio starten – oder unten einen kostenlosen Key eintragen."), fontSize = 12.sp, color = b.muted)
        }
        Spacer(Modifier.height(8.dp))
        HealthRow(app)
        Spacer(Modifier.height(8.dp))
        FreeLlmApiRow(app)
        Spacer(Modifier.height(8.dp))
        OnlineSourcesRow(app)
        EditLink(tr("⚙ Einrichten – Starter-Setup …")) { app.showStarter() }
        Spacer(Modifier.height(8.dp))
        Text(tr("ANBIETER"), fontSize = 10.sp, fontWeight = FontWeight.Black, color = b.muted, letterSpacing = 1.sp)
        // strikt A → Z nach Anzeigename – an/aus oder Key ändern nie die Position (lokale Quellen stehen fest darunter)
        val shown = sortProvidersAz(providers.filter { it.openAi && it.baseUrl.isNotBlank() && '{' !in it.baseUrl })
        val byProvider = providerModels(models, shown.map { it.slug })
        fun toggle(id: String) { expanded = if (id in expanded) expanded - id else expanded + id }
        shown.forEach { p ->
            val src = sources[p.slug]
            val own = byProvider.catalog[p.slug.lowercase()].orEmpty()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                // An/aus: gefülltes Quadrat = aktiv
                Box(Modifier.semantics { contentDescription = tr("Anbieter {0}", p.name); selected = p.enabled }.clickable { app.setProviderEnabled(p.slug, !p.enabled) }
                    .padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (p.enabled) (if (src != null || p.anonymous) b.green else b.muted) else Color.Transparent))
                // Schlüssel-Icon direkt hinter dem Namen: grün = Key hinterlegt, blass = keiner (anonyme Quellen ohne Key: kein Icon)
                val keySlot: (@Composable () -> Unit)? = if (p.anonymous && src == null) null else { {
                    GlyphAction(Glyph.KEY, if (src != null) tr("API-Key hinterlegt ({0}) – klicken zum Ändern", sourceLabel(src)) else tr("Kein API-Key – klicken zum Eintragen"),
                        KEY_ICON + p.slug, if (src != null) b.green else b.muted.copy(alpha = 0.55f), active = keyFor == p.slug, boxSize = 18.dp) {
                        keyFor = if (keyFor == p.slug) null else p.slug; key = ""
                    }
                } }
                ProviderHeader(p.name, p.slug, own, excluded, p.slug in expanded, Modifier.weight(1f).alpha(if (p.enabled) 1f else INACTIVE_ALPHA), keySlot) { toggle(p.slug) }
                // ruhige Icons statt Wörter: Stift = Bearbeiten, Mülleimer = Löschen (je mit Tooltip) – für jede Online-Quelle gleich
                Spacer(Modifier.width(6.dp))
                GlyphAction(Glyph.PENCIL, tr("Bearbeiten"), CUSTOM_EDIT + p.slug, if (editing == p.slug) b.ink else b.blue, active = editing == p.slug) {
                    editing = if (editing == p.slug) null else p.slug; deleting = null
                }
                Spacer(Modifier.width(2.dp))
                GlyphAction(Glyph.TRASH, tr("Löschen"), CUSTOM_DELETE + p.slug, b.red, active = deleting == p.slug) {
                    deleting = if (deleting == p.slug) null else p.slug
                }
            }
            // Rückfrage beim Löschen – eine ruhige Zeile direkt darunter
            if (deleting == p.slug) Row(Modifier.padding(start = 16.dp, top = 1.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("„{0}“ endgültig löschen?", p.name), fontSize = 11.sp, color = b.red)
                Text(tr("Ja, löschen"), fontSize = 11.sp, color = b.red, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = CUSTOM_DELETE_CONFIRM + p.slug }
                        .clickable { app.removeProviderEntry(p.slug); deleting = null; if (editing == p.slug) editing = null })
                Text("·", fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(horizontal = 4.dp))
                Text(tr("Abbrechen"), fontSize = 11.sp, color = b.muted, modifier = Modifier.clickable { deleting = null })
            }
            if (keyFor == p.slug) Column(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(src?.let { tr("Key aus: {0}", sourceLabel(it)) } ?: tr("Variable: {0}", (FreeCatalog.KEY_ENV[p.slug] ?: p.keyEnv.take(1)).joinToString(" / ")), fontSize = 10.sp, color = b.muted)
                p.apiKeyUrl?.let { u -> Text(tr("Key holen: {0}", u), fontSize = 10.sp, color = b.blue, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { copy(u) }) }
                CompactField(key, { key = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(if (p.slug == FreeCatalog.HF_SLUG) "hf_…" else "API-Key", fontSize = 12.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton(tr("Speichern"), enabled = key.isNotBlank()) { app.setProviderKey(p.slug, key); key = ""; keyFor = null }
                    if (src == "Konfiguration") DangerButton(tr("Löschen")) { app.setProviderKey(p.slug, ""); keyFor = null }
                }
            }
            if (editing == p.slug) Box(Modifier.padding(start = 16.dp)) { CustomEndpointForm(app, edit = p) { editing = null } }
            if (p.slug in expanded) {
                ModelPinRow(app, p)
                ProviderModelList(app, own, down, excluded)
            }
        }
        // Weitere Quellen ohne Katalog-Eintrag: lokale Server (Ollama, LM Studio), FreeLLMAPI-Gateway, CLI-Backends …
        byProvider.other.forEach { (prov, own) ->
            val id = "#" + prov.name
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(b.green))
                ProviderHeader(tr(prov.label), prov.name, own, excluded, id in expanded, Modifier.weight(1f)) { toggle(id) }
            }
            if (id in expanded) ProviderModelList(app, own, down, excluded)
        }
        Spacer(Modifier.height(6.dp))
        Text(if (custom) tr("▲ Eigener Endpunkt") else tr("▼ Eigener Endpunkt (URL + Key + Modell)"), fontSize = 12.sp, color = b.blue,
            modifier = Modifier.clickable { custom = !custom })
        if (custom) CustomEndpointForm(app) { custom = false }
        Spacer(Modifier.height(4.dp))
        ProviderSourcesActions(app)
        EditLink(tr("✎ Katalog-Quellen bearbeiten")) { app.openConfig(Claudia.ConfigKind.CATALOG_SOURCES) }
        EditLink(tr("✎ CLI-Backends bearbeiten (lokale Programme)")) { app.openConfig(Claudia.ConfigKind.CLI_BACKENDS) }
        CliLiveProgressRow(app)
        Spacer(Modifier.height(6.dp))
        Text(tr("Katalog: awesome-freellm-apis") + (app.catalog.updatedAt?.let { tr(" · Stand {0}", it) } ?: tr(" · eingebaut")) +
            tr(". Bearbeitbar in {0}; Keys in config.properties (nur für dich lesbar).", app.catalog.file.path.replace(System.getProperty("user.home"), "~")),
            fontSize = 10.sp, color = b.muted)
    }
}

/** CLI-Backend-Einstellung: Live-Fortschritt (`cli_live_progress`) für `claude -p` an/aus. */
@Composable
private fun CliLiveProgressRow(app: Claudia) {
    val b = LocalBauhaus.current
    var on by remember { mutableStateOf(app.cliLiveProgress) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().semantics { contentDescription = CLI_LIVE_PROGRESS_SWITCH; selected = on }
        .clickable { on = !on; app.setCliLiveProgress(on) }.padding(vertical = 3.dp)) {
        Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
        Text(tr("Live-Fortschritt für claude-CLI (stream-json)"), fontSize = 12.sp)
    }
    Text(tr("An: Werkzeugschritte wie „CLI · Read App.kt“ erscheinen live in der Statusanzeige. Aus: ruhige Anzeige ohne Zwischenschritte."),
        fontSize = 10.sp, color = b.muted, modifier = Modifier.padding(start = 16.dp))
}
const val CLI_LIVE_PROGRESS_SWITCH = "Live-Fortschritt CLI"

/**
 * Einheitlich bei jedem Anbieter (aufgeklappt): „Modell-ID hinzufügen … [Hinzufügen]“ – eine oder mehrere IDs (Komma)
 * dauerhaft anpinnen; angepinnte IDs als Chips mit × zum Entfernen.
 */
@Composable
private fun ModelPinRow(app: Claudia, p: CatalogProvider) {
    val b = LocalBauhaus.current
    var id by remember(p.slug) { mutableStateOf("") }
    var msg by remember(p.slug) { mutableStateOf<String?>(null) }
    fun add() { msg = app.pinModels(p.slug, id); if (msg == null || msg == tr(app.PINNED_WITHOUT_KEY)) id = "" }
    Row(Modifier.padding(start = 16.dp, top = 2.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CompactField(id, { id = it; msg = null }, singleLine = true, shape = Square, colors = fieldColors(),
            textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
            placeholder = { Text(tr("Modell-ID hinzufügen …"), fontSize = 11.sp) },
            modifier = Modifier.weight(1f).semantics { contentDescription = MODEL_PIN_FIELD + p.slug }
                .onPreviewKeyEvent { e -> if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.Enter && id.isNotBlank()) { add(); true } else false })
        Text(tr("Hinzufügen"), fontSize = 11.sp, color = if (id.isNotBlank()) b.blue else b.muted,
            modifier = Modifier.semantics { contentDescription = MODEL_PIN_ADD + p.slug }.clickable(enabled = id.isNotBlank()) { add() }.padding(horizontal = 6.dp))
    }
    msg?.let { Text(it, fontSize = 10.sp, color = if (it == tr(app.PINNED_WITHOUT_KEY)) b.muted else b.red, modifier = Modifier.padding(start = 16.dp)) }
    if (p.pinned.isNotEmpty()) Row(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 2.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        p.pinned.forEach { pid ->
            Row(Modifier.border(1.dp, b.line, Square).padding(horizontal = 5.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(pid, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text(" ×", fontSize = 11.sp, color = b.muted, modifier = Modifier.semantics { contentDescription = MODEL_PIN_REMOVE + p.slug + ":" + pid }
                    .clickable { app.unpinModel(p.slug, pid) })
            }
        }
    }
}
const val MODEL_PIN_FIELD = "Modell-ID hinzufügen: "
const val MODEL_PIN_ADD = "Modell-ID hinzufügen bestätigen: "
const val MODEL_PIN_REMOVE = "Modell-ID entfernen: "

/** Online-Anbieter strikt A → Z nach Anzeigename (ohne Groß-/Kleinschreibung), unabhängig von an/aus, Key oder anonym. */
fun sortProvidersAz(list: List<CatalogProvider>): List<CatalogProvider> =
    list.sortedWith(compareBy<CatalogProvider, String>(String.CASE_INSENSITIVE_ORDER) { it.name.trim() }.thenBy { it.slug })

/** Modelle je Anbieter: [catalog] = Katalog-Slug (klein) → Modelle; [other] = Quellen ohne Katalog-Eintrag (lokal, Gateway, CLI). */
internal class ProviderModels(val catalog: Map<String, List<LlmModel>>, val other: List<Pair<Provider, List<LlmModel>>>)

/** Erkannte Modelle den Anbietern zuordnen (Modell-Anbieter `name` = Katalog-Slug, OpenRouter `OPENROUTER` = `openrouter`). */
internal fun providerModels(models: List<LlmModel>, slugs: List<String>): ProviderModels {
    val known = slugs.map { it.lowercase() }.toSet()
    val (cat, rest) = models.partition { it.provider.name.lowercase() in known }
    return ProviderModels(cat.groupBy { it.provider.name.lowercase() },
        rest.groupBy { it.provider.name }.map { (_, list) -> list.first().provider to list })
}

/** „14 Modelle · 2 ausgeschlossen“. */
internal fun modelCountText(total: Int, excluded: Int): String =
    (if (total == 1) tr("1 Modell") else tr("{0} Modelle", total)) + (if (excluded > 0) tr(" · {0} ausgeschlossen", excluded) else "")

/** Anbietername mit Pfeil ▸/▾ und Modellanzahl – Klick klappt die Modell-Liste auf. */
@Composable
private fun ProviderHeader(name: String, id: String, own: List<LlmModel>, excluded: Set<String>, open: Boolean, modifier: Modifier,
                           keySlot: (@Composable () -> Unit)? = null, onToggle: () -> Unit) {
    val b = LocalBauhaus.current
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = PROVIDER_EXPAND + id; selected = open }.clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (open) "▾ " else "▸ ", fontSize = 11.sp, color = b.muted)
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        // „OpenAI [Schlüssel] · 3 Modelle“
        if (keySlot != null) { Spacer(Modifier.width(4.dp)); keySlot() }
        Text((if (keySlot != null) " · " else "  ") + modelCountText(own.size, own.count { it.key in excluded }), fontSize = 10.sp, color = b.muted, maxLines = 1, softWrap = false)
    }
}

/** Aufgeklappte Modell-Liste eines Anbieters: ID, Fähigkeiten (Tools, Vision, Kontext), Zustand (Anonym / ★) und Aktiv ↔ Ausgeschlossen. */
@Composable
private fun ProviderModelList(app: Claudia, own: List<LlmModel>, down: Set<String>, excluded: Set<String>) {
    val b = LocalBauhaus.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 2.dp, bottom = 6.dp).border(1.dp, b.line, Square).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (own.isEmpty()) Text(tr("Keine Modelle erkannt (Key fehlt, Anbieter aus oder nicht erreichbar)"), fontSize = 11.sp, color = b.muted)
        // alphabetisch A–Z; Klick auf ein aktives Modell übernimmt es sofort als aktives LLM oben
        val current by app.model.collectAsState()
        sortModelsAz(own).forEach { m ->
            val off = m.key in excluded
            val isCurrent = m.key == current?.key
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
                .background(if (isCurrent) b.accent.copy(alpha = 0.12f) else Color.Transparent)
                .semantics(mergeDescendants = true) { contentDescription = MODEL_ROW + m.key; selected = isCurrent }) {
                // Klick auf den Namen übernimmt das Modell (eigene Klickfläche – nicht verschachtelt mit dem Schalter rechts)
                Text(m.id, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    textDecoration = if (off) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                    color = if (off) b.muted else Color.Unspecified, modifier = Modifier.weight(1f).semantics { contentDescription = MODEL_PICK_ROW + m.key }
                        .clickable(enabled = !off) { app.selectModel(m) })
                modelStatusBadges(m, m.key in down).forEach { Badge(it) }
                Spacer(Modifier.width(6.dp))
                val c = if (off) b.red else b.green
                Text(if (off) tr("Ausgeschlossen") else tr("Aktiv"), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = if (off) onColor(b.red) else c, maxLines = 1, softWrap = false,
                    modifier = Modifier.semantics { contentDescription = MODEL_EXCLUDE + m.key; selected = !off; role = androidx.compose.ui.semantics.Role.Switch }
                        .border(1.dp, c, Square).background(if (off) b.red else Color.Transparent)
                        .clickable { app.setModelExcluded(m, !off) }.padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
    }
}

/** Modelle einer Anbieter-Untergruppe alphabetisch (A–Z, ohne Groß-/Kleinschreibung). */
fun sortModelsAz(models: List<LlmModel>): List<LlmModel> = models.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.id })

/** Kompakte Kennzeichen einer Modellzeile: Tools, Vision, Kontext, Anonym bzw. ★ Nicht erreichbar. */
internal fun modelStatusBadges(m: LlmModel, down: Boolean): List<String> = listOfNotNull(
    "Tools".takeIf { m.tools }, "Vision".takeIf { m.vision }, m.contextLength?.let { LlmModel.contextLabel(it) },
    if (down) tr("★ Nicht erreichbar") else tr("Anonym").takeIf { m.anonymous })

/** Kennungen für Tests. */
const val PROVIDER_EXPAND = "Modelle von "
const val MODEL_ROW = "Modell "
const val MODEL_PICK_ROW = "Modell übernehmen "
const val MODEL_EXCLUDE = "Ausschließen "

/** Erreichbarkeits-Check: Intervall (Aus / 7 / 14 / 30 Tage), „Jetzt prüfen“ mit Fortschritt, Stand. */
@Composable
private fun HealthRow(app: Claudia) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val progress by app.healthProgress.collectAsState()
    val down by app.down.collectAsState()
    var interval by remember { mutableStateOf(app.config.healthIntervalDays) }
    Text(tr("ERREICHBARKEIT"), fontSize = 10.sp, fontWeight = FontWeight.Black, color = b.muted, letterSpacing = 1.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        ModelHealth.INTERVALS.forEach { d ->
            val label = if (d == 0) tr("Aus") else tr("{0} T", d)
            val sel = d == interval
            Text(label, fontSize = 11.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) onColor(b.accent) else b.ink,
                modifier = Modifier.semantics { contentDescription = tr("Prüf-Intervall: {0}", label); selected = sel }.border(1.dp, if (sel) b.accent else b.line)
                    .background(if (sel) b.accent else Color.Transparent).clickable { interval = d; app.setHealthInterval(d) }.padding(horizontal = 7.dp, vertical = 2.dp))
        }
    }
    val p = progress
    if (p != null) {
        androidx.compose.material3.LinearProgressIndicator(progress = { if (p.second == 0) 0f else p.first.toFloat() / p.second }, color = b.accent,
            trackColor = b.line, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp).semantics { contentDescription = HEALTH_PROGRESS })
        Text(tr("Prüfe {0}/{1} …", p.first, p.second), fontSize = 11.sp, color = b.muted)
    } else Text(tr("Jetzt prüfen"), fontSize = 12.sp, color = b.blue,
        modifier = Modifier.semantics { contentDescription = HEALTH_CHECK_NOW }.clickable { scope.launch { runCatching { app.checkHealthNow() } } }.padding(vertical = 2.dp))
    val last = app.health.lastRun
    Text((if (last > 0) tr("Zuletzt: {0}", java.text.SimpleDateFormat("dd.MM.yyyy HH:mm").format(java.util.Date(last))) else tr("Noch nie geprüft")) +
        (if (down.isNotEmpty()) tr(" · {0} nicht erreichbar (★)", down.size) else ""), fontSize = 10.sp, color = if (down.isNotEmpty()) b.red else b.muted)
}

/** Kennung des Schalters „Im Nutzerverzeichnis automatisch erlauben“. */
const val AUTO_ALLOW_SWITCH = "Automatisch erlauben"

/** Kennungen für Tests. */
const val HEALTH_CHECK_NOW = "Erreichbarkeit jetzt prüfen"
const val HEALTH_PROGRESS = "Erreichbarkeits-Fortschritt"

/** Schalter „Freie Online-Quellen nutzen“ – aus = nackter Start (nur lokale LLMs und Anbieter mit eigenem Key). */
@Composable
private fun OnlineSourcesRow(app: Claudia) {
    val b = LocalBauhaus.current
    var on by remember { mutableStateOf(app.config.onlineSources) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().semantics { contentDescription = ONLINE_SOURCES_SWITCH; selected = on }
        .clickable { on = !on; app.setOnlineSources(on) }) {
        Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
        Text(tr("Freie Online-Quellen nutzen (anonyme Anbieter & Live-Katalog)"), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
    if (!on) Text(tr("Aus: nur lokale LLMs (Ollama, LM Studio, llama.cpp, CLI) und Anbieter mit eigenem Key."), fontSize = 10.sp, color = b.muted,
        modifier = Modifier.padding(start = 16.dp, top = 2.dp))
}
const val ONLINE_SOURCES_SWITCH = "Freie Online-Quellen"

/** Schalter „Lokales FreeLLMAPI erkennen“ mit editierbarer Gateway-URL und kompaktem, optionalem Token-Feld. */
@Composable
private fun FreeLlmApiRow(app: Claudia) {
    val b = LocalBauhaus.current
    var on by remember { mutableStateOf(app.config.freeLlmApi) }
    var hasKey by remember { mutableStateOf(app.config.freeLlmApiKey != null) }
    var keyOpen by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(app.config.freeLlmApiUrl) }
    var urlErr by remember { mutableStateOf<String?>(null) }
    var urlSaved by remember { mutableStateOf(app.config.freeLlmApiUrl) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.semantics { contentDescription = FREELLMAPI_SWITCH; selected = on }.clickable { on = !on; app.setFreeLlmApi(on) }
            .padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
        Text(tr("Lokales FreeLLMAPI erkennen"), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).clickable { on = !on; app.setFreeLlmApi(on) })
        if (on) Text(if (hasKey) "Token ✓" else "Token", fontSize = 11.sp, color = if (hasKey) b.green else b.blue,
            modifier = Modifier.semantics { contentDescription = FREELLMAPI_TOKEN }.clickable { keyOpen = !keyOpen; key = "" }.padding(start = 6.dp))
    }
    if (on) Row(Modifier.padding(start = 16.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CompactField(url, { url = it; urlErr = null }, singleLine = true, shape = Square, colors = fieldColors(),
            textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
            placeholder = { Text(Provider.FREELLMAPI_DEFAULT_URL, fontSize = 11.sp) },
            modifier = Modifier.weight(1f).semantics { contentDescription = FREELLMAPI_URL })
        if (url.trim() != urlSaved) TextButton(onClick = {
            urlErr = app.setFreeLlmApiUrl(url)
            if (urlErr == null) { urlSaved = app.config.freeLlmApiUrl; url = urlSaved }
        }, contentPadding = PaddingValues(horizontal = 6.dp), modifier = Modifier.semantics { contentDescription = FREELLMAPI_URL_SAVE }) { Text(tr("Übernehmen"), fontSize = 11.sp) }
    }
    if (on) urlErr?.let { Text(tr(it), fontSize = 11.sp, color = b.red, modifier = Modifier.padding(start = 16.dp)) }
    if (on && keyOpen) Column(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("Optional – nur nötig, wenn das Gateway ein Token verlangt (freellmapi-…)."), fontSize = 10.sp, color = b.muted)
        CompactField(key, { key = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text("freellmapi-…", fontSize = 12.sp) },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PrimaryButton(tr("Speichern"), enabled = key.isNotBlank()) { app.setFreeLlmApiKey(key); hasKey = true; key = ""; keyOpen = false }
            if (hasKey) DangerButton(tr("Löschen")) { app.setFreeLlmApiKey(""); hasKey = false; keyOpen = false }
        }
    }
}

/** Kennungen für Tests. */
const val FREELLMAPI_SWITCH = "FreeLLMAPI-Schalter"
const val FREELLMAPI_TOKEN = "FreeLLMAPI-Token"
const val FREELLMAPI_URL = "FreeLLMAPI-URL"
const val FREELLMAPI_URL_SAVE = "FreeLLMAPI-URL übernehmen"

/** Formular „Eigener Endpunkt“: OpenAI-kompatible URL, optional Key, Modell. */
@Composable
private fun CustomEndpointForm(app: Claudia, edit: CatalogProvider? = null, onDone: () -> Unit) {
    val b = LocalBauhaus.current
    // Bearbeiten: Felder mit den gespeicherten Werten vorbelegt; der Key wird nie angezeigt (leer = unverändert)
    var name by remember(edit) { mutableStateOf(edit?.name.orEmpty()) }
    var url by remember(edit) { mutableStateOf(edit?.baseUrl.orEmpty()) }
    var key by remember(edit) { mutableStateOf("") }
    var model by remember(edit) { mutableStateOf(edit?.models?.joinToString(", ") { it.id }.orEmpty()) }
    var removeKey by remember(edit) { mutableStateOf(false) }
    val hadKey = edit != null && (app.config["provider.${edit.slug}.key"] != null || (edit.slug == "openrouter" && app.config["openrouter_api_key"] != null))
    // eigene Endpunkte: leer oder * = alle Modelle über /models abrufen; sonst optional (leer = automatisch erkennen)
    val own = edit == null || edit.source == CatalogProvider.SOURCE_USER
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Esc = Abbrechen: ungespeicherte Eingaben verwerfen (der Zustand lebt nur in diesem Formular) und schließen
    Column(Modifier.padding(top = 4.dp).onPreviewKeyEvent { e ->
        if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.Escape && !busy) { onDone(); true } else false
    }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun field(v: String, set: (String) -> Unit, hint: String, secret: Boolean = false) =
            CompactField(v, set, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(hint, fontSize = 12.sp) },
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        field(name, { name = it }, tr("Name (optional)"))
        field(url, { url = it }, "https://…/v1")
        field(key, { key = it; if (it.isNotBlank()) removeKey = false }, if (hadKey) tr("Key (leer = unverändert)") else tr("Key (leer = ohne)"), secret = true)
        if (hadKey) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = CUSTOM_REMOVE_KEY; selected = removeKey }
            .clickable { removeKey = !removeKey; if (removeKey) key = "" }) {
            Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (removeKey) b.red else Color.Transparent))
            Text(tr("Gespeicherten Key entfernen"), fontSize = 11.sp)
        }
        field(model, { model = it }, if (own) tr(CUSTOM_MODELS_HINT) else tr("Modell-IDs (optional, mehrere mit Komma)"))
        // nur die Meldung dieses Versuchs (höchstens 3 Zeilen) – nie Chat-Antworten oder Berichte aus anderen Puffern
        error?.let { Text(tr(it), fontSize = 11.sp, color = b.red, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.semantics { contentDescription = CUSTOM_ERROR }) }
        fun submit() {
            busy = true; error = null
            // ggf. Netz (/models) – nicht im UI-Thread
            scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { if (edit == null) app.addCustomEndpoint(name, url, key, model) else app.updateProviderEntry(edit.slug, name, url, key, model, removeKey) }
                }
                busy = false
                r.onSuccess { onDone() }.onFailure { error = endpointErrorText(it) }
            }
        }
        // Speichern und Abbrechen gleichberechtigt nebeneinander
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton(if (busy) tr("Lade …") else if (edit == null) tr("Hinzufügen") else tr("Speichern"),
                Modifier.weight(1f).semantics { contentDescription = if (edit == null) CUSTOM_ADD else CUSTOM_SAVE + edit.slug }, enabled = url.isNotBlank() && !busy) { submit() }
            NeutralButton(tr("Abbrechen"), Modifier.weight(1f).semantics { contentDescription = CUSTOM_CANCEL + (edit?.slug ?: "") }, enabled = !busy) { onDone() }
        }
    }
}

/**
 * „Quellen von GitHub nachladen“ (aktuelle providers.json; lokale Keys, Anpassungen, eigene und gelöschte Quellen bleiben)
 * und – wenn Standard-Quellen gelöscht wurden – „Gelöschte Standard-Quellen wiederherstellen“.
 */
@Composable
private fun ProviderSourcesActions(app: Claudia) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val providers by app.catalog.providers.collectAsState()
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        NeutralButton(if (busy) tr("Lade …") else tr("Quellen von GitHub nachladen"), Modifier.semantics { contentDescription = PROVIDERS_RELOAD }, enabled = !busy) {
            busy = true; msg = null
            scope.launch {
                val r = app.reloadProvidersFromGitHub()
                msg = if (r.ok) tr("{0} neu, {1} aktualisiert, {2} eigene/bearbeitete behalten", r.added, r.updated, r.kept) else tr(r.error ?: "Fehler")
                busy = false
            }
        }
        if (app.catalog.removed.any { s -> ProviderData.PACKAGED.provider(s) != null && providers.none { it.slug == s } })
            NeutralButton(tr("Gelöschte Standard-Quellen wiederherstellen"), Modifier.semantics { contentDescription = PROVIDERS_RESTORE }) {
                msg = tr("{0} Standard-Quelle(n) wiederhergestellt", app.restoreDefaultProviders())
            }
    }
    msg?.let { Text(it, fontSize = 10.sp, color = b.muted, modifier = Modifier.semantics { contentDescription = PROVIDERS_RELOAD_RESULT }) }
}
const val PROVIDERS_RELOAD = "Quellen von GitHub nachladen"
const val PROVIDERS_RESTORE = "Gelöschte Standard-Quellen wiederherstellen"
const val PROVIDERS_RELOAD_RESULT = "Ergebnis Nachladen"

/**
 * Fehlertext für das Endpunkt-Formular (v0.9.20): nur die Meldung dieses Versuchs, auf höchstens 3 Zeilen gekürzt
 * (je Zeile max. 200 Zeichen). Ohne Meldung ein fester Text.
 */
internal fun endpointErrorText(t: Throwable?): String {
    val lines = (t?.message ?: "").lines().map { it.trim() }.filter { it.isNotEmpty() }.take(3).map { it.take(200) }
    return if (lines.isEmpty()) tr("Speichern fehlgeschlagen") else lines.joinToString("\n")
}

/** Kennungen für Tests: eigene Endpunkte anlegen, bearbeiten, löschen. */
const val CUSTOM_ERROR = "Fehler Endpunkt-Formular"
const val CUSTOM_ADD = "Eigenen Endpunkt hinzufügen"
const val CUSTOM_CANCEL = "Bearbeiten abbrechen: "
/** Schlüssel-Icon einer Anbieter-Kopfzeile (öffnet das Key-Feld). */
const val KEY_ICON = "Key: "
/** Hinweis im Modellfeld eigener Endpunkte. */
const val CUSTOM_MODELS_HINT = "Modell-IDs (Komma) – leer oder * = alle über /models abrufen"
const val CUSTOM_EDIT = "Endpunkt bearbeiten: "
const val CUSTOM_SAVE = "Endpunkt speichern: "
const val CUSTOM_DELETE = "Endpunkt löschen: "
const val CUSTOM_DELETE_CONFIRM = "Endpunkt-Löschen bestätigen: "
const val CUSTOM_REMOVE_KEY = "Gespeicherten Key entfernen"
