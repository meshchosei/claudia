package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.channel.CloneChannelAdmin
import app.claudia.core.CloneDisplayName
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import app.claudia.peer.CloneAdmin
import app.claudia.peer.CloneList
import app.claudia.peer.Peer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

const val ADMIN_LAYER = "Klon-Admin"
const val ADMIN_CLOSE = "Admin schließen"
const val ADMIN_TAB = "Admin-Tab: "
const val ADMIN_CONFIRM = "Aktion bestätigen"
const val ADMIN_CANCEL = "Aktion abbrechen"
const val ADMIN_BAR = "Balken: "
const val ADMIN_PORTS = "Lauschende Ports"
const val SERVICE_ACTION = "Dienst-Aktion: "
const val SERVICES_ALL = "Alle Dienste"
const val LOGS_LOAD = "Logs laden"
const val LOGS_UNIT = "Log-Dienst"
const val LOGS_TEXT = "Log-Text"
const val REMOTE_PATH = "Remote-Datei"
const val REMOTE_OPEN = "Remote-Datei öffnen"
const val CONTROL_WORKSPACE = "Klon-Arbeitsordner"
const val CONTROL_SET_WS = "Arbeitsordner wechseln"
const val CONTROL_RESTART = "Klon neu starten"
const val CONTROL_REVOKE = "Sofort widerrufen & beenden"
const val TERMINAL_TOGGLE = "Experten-Terminal"
const val TERMINAL_INPUT = "Terminal-Befehl"
const val TERMINAL_RUN = "Terminal ausführen"
const val DIAG_REFRESH = "Klon-Diagnose aktualisieren"
const val DIAG_PAUSE = "Kanäle pausieren oder fortsetzen"
const val DIAG_LLM = "Klon-LLM-Status"
const val DIAG_CHANNEL = "Klon-Kanal: "
const val DIAG_AUTO_REPLY = "Klon-KI-Antwort umschalten: "
const val DIAG_TEST = "Klon-Testnachricht: "
const val DIAG_NAME_APPLY = "Rufname übernehmen"
const val DIAG_MESSAGE = "Klon-Diagnose-Meldung"

/** Die fünf Bereiche des Admin-Overlays. */
enum class AdminTab(val label: String) { SYSTEM("System & Ressourcen"), SERVICES("Dienste & Prozesse"), LOGS("Logs & Remote-Dateien"), CONTROL("Klon-Steuerung"), CHANNELS("Kanäle & Diagnose") }

/** Rückfrage vor einer folgenreichen Aktion (Dienst stoppen, Neustart, Widerruf). */
private data class Pending(val title: String, val text: String, val label: String, val danger: Boolean, val run: () -> Unit)

/**
 * Großes Bauhaus-Admin-Overlay für einen Klon (über dem Gespräch, wie der Editor-Layer): Kopf mit Name/Status, vier Tabs –
 * System & Ressourcen (live), Dienste & Prozesse, Logs & Remote-Dateien (Editor-Layer), Klon-Steuerung (+ Experten-Terminal).
 */
@Composable
fun CloneAdminLayer(app: Claudia, target: Claudia.AdminTarget, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val peers by app.peers.peers.collectAsState()
    val remotes by app.remotes.list.collectAsState()
    val secure by app.secureClones.list.collectAsState()
    val entry = CloneList.of(peers, remotes, secure).firstOrNull { it.url == target.url }
    val peer = peers.firstOrNull { it.url == target.url }
    var tab by remember(target) { mutableStateOf(AdminTab.SYSTEM) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var checking by remember { mutableStateOf(false) }
    var note by remember(target) { mutableStateOf<String?>(null) }
    val confirm: (Pending) -> Unit = { pending = it }

    pending?.let { p ->
        BauhausDialog(onDismissRequest = { pending = null }, shape = Square, color = if (p.danger) b.red else b.accent, title = { Text(p.title) }, text = { Text(p.text) },
            confirmButton = {
                CalmButton(p.label, if (p.danger) b.red else b.blue, Modifier.semantics { contentDescription = ADMIN_CONFIRM }, strong = true) { pending = null; p.run() }
            },
            dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = ADMIN_CANCEL }) { pending = null } })
    }

    Column(modifier.fillMaxSize().border(2.dp, b.line, Square).background(b.paper)
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
        .semantics { contentDescription = ADMIN_LAYER }
        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape && pending == null) { app.closeAdmin(); true } else false }) {
        // Kopf
        // Ruhiger Kopf: 4-dp-Farbbalken in Rot (Administration), Titel in Textfarbe
        val bar = MaterialTheme.colorScheme.surface
        val fg = MaterialTheme.colorScheme.onSurface
        Row(Modifier.fillMaxWidth().background(bar).height(IntrinsicSize.Min).semantics { contentDescription = CARD_BAR + "ADMIN" }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(b.red))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("ADMIN · ${target.name}", style = BarTitleStyle.copy(fontSize = 13.sp), color = fg, maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).border(1.dp, fg).background(if (peer != null) b.green else b.muted)); Spacer(Modifier.width(6.dp))
                    Text((entry?.badge()?.let { "$it · " } ?: "") + (if (peer != null) tr("verbunden") + (peer.hostname?.let { " · $it" } ?: "") else tr("nicht verbunden")) +
                        " · " + target.url, fontSize = 11.sp, color = fg.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (peer == null) BarButton(tr(if (checking) "Prüfe …" else "Prüfen"), bar, Modifier.semantics { contentDescription = "Admin prüfen" }, enabled = !checking && entry != null) {
                checking = true
                scope.launch { note = entry?.let { app.checkClone(it) }?.fold({ null }, { "✕ " + (it.message ?: tr("nicht erreichbar")) }); checking = false }
            }
            Spacer(Modifier.width(6.dp))
            BarButton(tr("Schließen"), bar, Modifier.padding(end = 10.dp).semantics { contentDescription = ADMIN_CLOSE }) { app.closeAdmin() }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(b.line))
        // Tabs
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AdminTab.entries.forEachIndexed { i, t ->
                val sel = tab == t
                Box(Modifier.semantics { contentDescription = ADMIN_TAB + t.label; selected = sel }.border(1.5.dp, if (sel) b.accent else b.muted)
                    .background(if (sel) b.accent else Color.Transparent).clickable { tab = t }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text("${i + 1}  " + tr(t.label), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (sel) onColor(b.accent) else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        note?.let { Text(it, fontSize = 12.sp, color = b.red, modifier = Modifier.padding(horizontal = 14.dp)) }
        val scroll = rememberScrollState()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 14.dp, vertical = 6.dp)) {
                if (peer == null && tab != AdminTab.CONTROL)
                    Text(tr("Der Klon ist nicht verbunden. Oben „Prüfen“ – bei Server-Klonen vorher den SSH-Tunnel öffnen (Tab 4)."), fontSize = 12.sp, color = b.muted)
                else when (tab) {
                    AdminTab.SYSTEM -> SystemTab(app, peer!!)
                    AdminTab.SERVICES -> ServicesTab(app, peer!!, confirm)
                    AdminTab.LOGS -> LogsTab(app, peer!!)
                    AdminTab.CONTROL -> ControlTab(app, target, peer, confirm)
                    AdminTab.CHANNELS -> ChannelsTab(app, peer!!)
                }
            }
            androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bauhausScrollbarStyle())
        }
    }
}

/** Block im Admin-Overlay: dieselbe Bauhaus-Karte mit voller farbiger Titelleiste wie Cockpit und Einstellungen. */
@Composable
private fun AdminBlock(title: String, color: Color, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    BauhausCard(title, color, Modifier.padding(top = 12.dp), content = content)

@Composable
private fun KeyValue(k: String, v: String) {
    val b = LocalBauhaus.current
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(k, fontSize = 12.sp, color = b.muted, modifier = Modifier.width(150.dp))
        Text(v, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

/** Belegungsbalken (0..1) mit Beschriftung; ab 85 % rot, ab 65 % gelb. */
@Composable
private fun UsageBar(label: String, fraction: Double, detail: String) {
    val b = LocalBauhaus.current
    val f = fraction.coerceIn(0.0, 1.0)
    val color = when { f >= 0.85 -> b.red; f >= 0.65 -> b.yellow; else -> b.green }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)
        .semantics { contentDescription = ADMIN_BAR + label + " " + (f * 100).toInt() + "%" }) {
        Text(label, fontSize = 12.sp, color = b.muted, modifier = Modifier.width(150.dp))
        Box(Modifier.width(320.dp).height(14.dp).border(1.dp, b.line)) { Box(Modifier.fillMaxHeight().fillMaxWidth(f.toFloat()).background(color)) }
        Text("  ${(f * 100).toInt()} % · $detail", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

private fun gb(v: Long) = "%.1f GB".format(v / 1_073_741_824.0)

/** Tab 1: System & Ressourcen – alle 5 s neu (Echtzeit, nicht an die Bildfrequenz gekoppelt). */
@Composable
private fun SystemTab(app: Claudia, p: Peer) {
    val b = LocalBauhaus.current
    var s by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    var err by remember(p.id) { mutableStateOf<String?>(null) }
    var live by remember { mutableStateOf(true) }
    LaunchedEffect(p.id, live) {
        do {
            runCatching { app.cloneCall(p.id, CloneAdmin.STATUS) }.onSuccess { s = it; err = null }.onFailure { err = it.message }
            if (!live) break
            withContext(Dispatchers.IO) { delay(5000) }
        } while (true)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (live) "● " + tr("Live (alle 5 s)") else tr("Angehalten"), fontSize = 11.sp, color = if (live) b.green else b.muted,
            modifier = Modifier.semantics { contentDescription = "Live-Schalter"; selected = live }.clickable { live = !live })
    }
    err?.let { Text("✕ $it", fontSize = 12.sp, color = b.red) }
    val st = s ?: run { if (err == null) Text(tr("Lade …"), fontSize = 12.sp, color = b.muted); return }
    AdminBlock(tr("SYSTEM"), b.blue) {
        KeyValue(tr("Hostname"), st.optString("hostname"))
        KeyValue(tr("OS / Kernel"), "${st.optString("os")} · ${st.optString("kernel")} · ${st.optString("arch")}")
        KeyValue(tr("Uptime"), st.optString("uptime", "–"))
    }
    AdminBlock(tr("RESSOURCEN"), b.yellow) {
        val load = st.optJSONArray("cpu_load")?.let { a -> (0 until a.length()).map { a.getDouble(it) } } ?: emptyList()
        val cpus = st.optInt("cpus", 1).coerceAtLeast(1)
        UsageBar(tr("CPU-Last"), (load.firstOrNull() ?: 0.0) / cpus, load.joinToString(" ") { "%.2f".format(it) } + " · " + tr("{0} Kerne", cpus))
        if (st.has("cpu_percent")) UsageBar(tr("CPU (Prozesse/Container)"), st.optDouble("cpu_percent") / 100.0,
            "%.0f %%".format(st.optDouble("cpu_percent")) + " · " + st.optString("cpu_source"))
        val mt = st.optLong("mem_total_bytes"); val mf = st.optLong("mem_free_bytes")
        if (mt > 0) UsageBar(tr("RAM"), (mt - mf).toDouble() / mt, tr("{0} von {1} belegt", gb(mt - mf), gb(mt)))
        val dt = st.optLong("disk_total_bytes"); val df = st.optLong("disk_free_bytes")
        if (dt > 0) UsageBar(tr("Festplatte"), (dt - df).toDouble() / dt, tr("{0} von {1} belegt ({2})", gb(dt - df), gb(dt), st.optString("disk_path")))
    }
    AdminBlock(tr("LAUSCHENDE PORTS (ss -tlnp)"), b.red) {
        val ports = st.optJSONArray("ports") ?: JSONArray()
        if (ports.length() == 0) Text(tr("keine Angaben (ss nicht verfügbar?)"), fontSize = 12.sp, color = b.muted)
        Column(Modifier.semantics { contentDescription = ADMIN_PORTS }) {
            (0 until ports.length()).map { ports.getJSONObject(it) }.forEach { o ->
                Text("%-6s %-22s %s".format(o.optInt("port"), o.optString("local"), o.optString("process", "")), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

/**
 * Tab 5: Kanäle & Diagnose – echter Live-Zustand des Klons (`get_clone_status`): LLM/API-Key, Kanäle mit Ziel, KI-Antwort und
 * Verbindung, Zähler und Protokoll; dazu Pausieren/Fortsetzen, KI-Antwort An/Aus und Testnachricht (`update_clone_config`).
 */
@Composable
private fun ChannelsTab(app: Claudia, p: Peer) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var data by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    var msg by remember(p.id) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var reload by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(p.id, reload) {
        runCatching { app.cloneCall(p.id, CloneChannelAdmin.GET_STATUS) }
            .onSuccess { data = it }.onFailure { msg = ("✕ " + (it.message ?: "")) to false }
    }
    /** Änderung oder Test auf dem Klon auslösen und danach neu laden. */
    fun send(args: JSONObject, done: (JSONObject) -> Pair<String, Boolean>) {
        if (busy) return
        busy = true
        scope.launch {
            msg = runCatching { app.cloneCall(p.id, CloneChannelAdmin.UPDATE_CONFIG, args, timeoutMs = 90_000) }
                .fold({ r -> done(r) }, { ("✕ " + (it.message ?: "")) to false })
            busy = false
            reload++
        }
    }
    val d = data
    val paused = d?.optBoolean("channelsPaused") == true
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RowButton(tr("Aktualisieren"), DIAG_REFRESH) { reload++ }
        if (d != null) RowButton(tr(if (paused) "Kanäle fortsetzen" else "Kanäle pausieren"), DIAG_PAUSE, color = if (paused) b.green else b.yellow, enabled = !busy) {
            send(JSONObject().put("changes", JSONObject().put(CloneChannelAdmin.PAUSED_KEY, !paused))) {
                tr(if (paused) "✓ Kanäle laufen wieder" else "✓ Kanäle pausiert") to true
            }
        }
    }
    msg?.let { (t, ok) -> Text(t, fontSize = 12.sp, color = if (ok) b.green else b.red, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = DIAG_MESSAGE }) }
    if (d == null) { if (msg == null) Text(tr("Lade …"), fontSize = 12.sp, color = b.muted); return }

    val llm = d.optJSONObject("llm") ?: JSONObject()
    val ready = llm.optBoolean("ready")
    AdminBlock(tr("LLM / API-KEY"), if (ready) b.green else b.red) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = DIAG_LLM + (if (ready) "bereit" else "nicht bereit") }) {
            Box(Modifier.size(12.dp).border(1.dp, b.line).background(if (ready) b.green else b.red)); Spacer(Modifier.width(8.dp))
            Text(if (ready) tr("bereit") else tr("nicht bereit") + (llm.optString("problem").takeIf { it.isNotBlank() }?.let { " – " + tr(it) } ?: ""),
                fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (ready) b.green else b.red)
        }
        KeyValue(tr("Modell"), llm.optString("model").ifBlank { "–" })
        KeyValue(tr("Arbeitsprofil"), llm.optString("profile").ifBlank { "–" })
        val providers = llm.optJSONArray("providers")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        KeyValue(tr("API-Keys"), providers.joinToString(" · ").ifBlank { tr("keine") })
    }
    AdminBlock(tr("KLON"), b.blue) {
        KeyValue(tr("Version"), d.optString("version"))
        if (d.has("displayName")) KeyValue(tr("Rufname"), d.optString("displayName"))
        KeyValue(tr("Ablaufzeit"), if (d.isNull("expiresAt")) tr("unbegrenzt") else d.optString("expiresAt") + " · " + tr("noch {0}", d.optString("remaining")))
        // ältere Klone kennen den Rufnamen noch nicht
        if (d.has("displayName")) {
            val secure by app.secureClones.list.collectAsState()
            val current = d.optString("displayName")
            val cloneName = secure.firstOrNull { it.url == p.url }?.name ?: d.optString("cloneName").takeIf { !d.isNull("cloneName") && it.isNotBlank() } ?: p.id
            var choice by remember(p.id, current) { mutableStateOf(CloneDisplayName.choiceOf(current, cloneName)) }
            var custom by remember(p.id, current) { mutableStateOf(if (choice == CloneDisplayName.Choice.CUSTOM) current else "") }
            val wanted = CloneDisplayName.resolve(instanceName(choice, custom), cloneName)
            Spacer(Modifier.height(8.dp))
            InstanceNamePicker(choice, custom, cloneName, { choice = it }, { custom = it })
            Spacer(Modifier.height(4.dp))
            RowButton(tr("Übernehmen"), DIAG_NAME_APPLY, enabled = !busy && wanted != current && instanceNameProblem(choice, custom) == null) {
                send(JSONObject().put("changes", JSONObject().put(CloneDisplayName.KEY, wanted))) { r ->
                    app.cloneRenamed(p.url, wanted)
                    tr("✓ Rufname: {0}", r.optString("displayName", wanted)) to true
                }
            }
        }
    }
    val channels = d.optJSONObject("channels") ?: JSONObject()
    val types = channels.keys().asSequence().toList()
    AdminBlock(tr("NACHRICHTENKANÄLE"), b.yellow) {
        val active = types.filter { channels.getJSONObject(it).optBoolean("enabled") }
        if (active.isEmpty()) Text(tr("Keine Kanäle eingeschaltet."), fontSize = 12.sp, color = b.muted)
        active.forEach { name ->
            val c = channels.getJSONObject(name)
            val state = c.optString("state")
            val color = when (state) { "connected" -> b.green; "error" -> b.red; "connecting", "paused" -> b.yellow; else -> b.muted }
            val detail = c.optString("connection").removePrefix("Fehler: ")
            val stateText = when (state) {
                "connected" -> tr("Verbunden"); "connecting" -> tr("Verbinde …"); "paused" -> tr("Pausiert"); "disconnected" -> tr("Getrennt")
                "stopped" -> tr("Nicht gestartet"); "error" -> tr("Fehler") + ": " + detail; else -> tr("Aus")
            }
            val target = listOf("topic" to "Thema", "roomId" to "Raum", "username" to "Benutzer", "target" to "Ziel").firstNotNullOfOrNull { (k, l) ->
                c.optString(k).takeIf { it.isNotBlank() }?.let { tr(l) + ": " + it }
            }
            val auto = c.optBoolean("autoReplyWithAi")
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics { contentDescription = DIAG_CHANNEL + name + " " + state }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).border(1.dp, b.line).background(color)); Spacer(Modifier.width(8.dp))
                    Text(listOfNotNull(name, target, tr(if (auto) "KI-Antwort AN" else "KI-Antwort AUS"), stateText).joinToString(" · "),
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                }
                Text(tr("empfangen {0} · gesendet {1} · Fehler {2}", c.optInt("received"), c.optInt("sent"), c.optInt("failed")) +
                    " · " + tr(if (c.optBoolean("tokenSaverMode")) "Token-Sparmodus AN" else "Token-Sparmodus AUS"), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(start = 20.dp))
                Row(Modifier.padding(start = 20.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowButton(tr(if (auto) "KI-Antwort ausschalten" else "KI-Antwort einschalten"), DIAG_AUTO_REPLY + name, enabled = !busy) {
                        send(JSONObject().put("changes", JSONObject().put("$name.autoReplyWithAi", !auto))) {
                            tr(if (auto) "✓ {0}: KI-Antwort aus" else "✓ {0}: KI-Antwort an", name) to true
                        }
                    }
                    RowButton(tr("Testnachricht"), DIAG_TEST + name, enabled = !busy && state == "connected") {
                        send(JSONObject().put("test_channel", name)) { r ->
                            val t = r.optJSONObject("test")
                            if (t?.optBoolean("ok") == true) tr("✓ Testnachricht über {0} gesendet", name) to true
                            else tr("✕ Testnachricht über {0} fehlgeschlagen: {1}", name, t?.optString("error").orEmpty()) to false
                        }
                    }
                }
                val log = c.optJSONArray("log")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                Column(Modifier.padding(start = 20.dp, top = 6.dp).fillMaxWidth().border(1.dp, b.muted).padding(6.dp)) {
                    if (log.isEmpty()) Text(tr("Noch keine Ereignisse."), fontSize = 11.sp, color = b.muted)
                    log.forEach { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                }
            }
        }
        val off = types.filterNot { it in active }
        if (off.isNotEmpty()) Text(tr("Aus: {0}", off.joinToString(", ")), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Tab 2: Dienste & Prozesse. */
@Composable
private fun ServicesTab(app: Claudia, p: Peer, confirm: (Pending) -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var data by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    var all by remember { mutableStateOf(false) }
    var msg by remember(p.id) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(p.id, all, reload) {
        runCatching { app.cloneCall(p.id, CloneAdmin.SERVICES, JSONObject().put("action", "list").put("all", all)) }
            .onSuccess { data = it }.onFailure { msg = ("✕ " + it.message) to false }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RowButton(tr("Aktualisieren"), "Dienste aktualisieren") { reload++ }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = SERVICES_ALL; selected = all }.clickable { all = !all }) {
            Box(Modifier.size(14.dp).border(1.5.dp, b.muted).background(if (all) b.green else Color.Transparent)); Spacer(Modifier.width(6.dp))
            Text(tr("alle Dienste zeigen"), fontSize = 12.sp)
        }
    }
    msg?.let { (t, ok) -> Text(t, fontSize = 12.sp, color = if (ok) b.green else b.red, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = "Dienst-Meldung" }) }
    val d = data ?: run { Text(tr("Lade …"), fontSize = 12.sp, color = b.muted); return }
    AdminBlock(tr("SYSTEMD-DIENSTE"), b.green) {
        val services = d.optJSONArray("services") ?: JSONArray()
        if (services.length() == 0) Text(tr("Keine Dienste gefunden (systemd nicht verfügbar?)"), fontSize = 12.sp, color = b.muted)
        (0 until services.length()).map { services.getJSONObject(it) }.forEach { sv ->
            val unit = sv.optString("unit"); val active = sv.optString("active") == "active"
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Box(Modifier.size(10.dp).background(if (active) b.green else if (sv.optString("active") == "failed") b.red else b.muted)); Spacer(Modifier.width(8.dp))
                Text(unit, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.width(260.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${sv.optString("active")} (${sv.optString("sub")})", fontSize = 11.sp, color = if (active) b.green else b.muted, modifier = Modifier.width(140.dp))
                Text(sv.optString("description"), fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                listOf("start" to tr("Start"), "stop" to tr("Stopp"), "restart" to tr("Neustart")).forEach { (action, label) ->
                    Spacer(Modifier.width(6.dp))
                    RowButton(label, SERVICE_ACTION + action + ":" + unit, color = if (action == "stop") b.red else null) {
                        confirm(Pending(tr("Dienst {0}", label), tr("Dienst ‚{0}‘ auf {1} wirklich {2}?", unit, p.hostname ?: p.id, when (action) {
                            "start" -> tr("starten"); "stop" -> tr("stoppen"); else -> tr("neu starten") }), label, action == "stop") {
                            scope.launch {
                                msg = runCatching { app.cloneCall(p.id, CloneAdmin.SERVICES, JSONObject().put("action", action).put("unit", unit)) }.fold({ r ->
                                    (if (r.optBoolean("ok")) "✓ $unit: ${r.optString("active")}" else "✕ $unit: ${r.optString("output").ifBlank { "Exit ${r.optInt("exitCode")}" }}" +
                                        (r.optString("hint").takeIf { it.isNotBlank() }?.let { " – $it" } ?: "")) to r.optBoolean("ok")
                                }, { ("✕ " + it.message) to false })
                                reload++
                            }
                        })
                    }
                }
            }
        }
    }
    AdminBlock(tr("TOP-PROZESSE"), b.blue) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            listOf(tr("nach CPU") to "processes_cpu", tr("nach RAM") to "processes_mem").forEach { (label, key) ->
                Column {
                    Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("%7s %-10s %5s %5s %8s  %s".format("PID", tr("Nutzer"), "CPU%", "MEM%", "RSS", tr("Befehl")), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted)
                    val list = d.optJSONArray(key) ?: JSONArray()
                    (0 until list.length()).map { list.getJSONObject(it) }.forEach { pr ->
                        Text("%7d %-10s %5.1f %5.1f %8s  %s".format(pr.optLong("pid"), pr.optString("user").take(10), pr.optDouble("cpu"), pr.optDouble("mem"),
                            "${pr.optLong("rss_kb") / 1024} MB", pr.optString("command")), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

/** Tab 3: Logs (journalctl / Datei) und Remote-Dateien im Editor-Layer. */
@Composable
private fun LogsTab(app: Claudia, p: Peer) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var unit by remember(p.id) { mutableStateOf("") }
    var lines by remember { mutableStateOf(200) }
    var prio by remember { mutableStateOf("") }
    var grep by remember { mutableStateOf("") }
    var logFile by remember { mutableStateOf("") }
    var text by remember(p.id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var path by remember(p.id) { mutableStateOf("") }
    var fileMsg by remember(p.id) { mutableStateOf<String?>(null) }
    AdminBlock(tr("LOGS (journalctl)"), b.red) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactField(unit, { unit = it.trim() }, singleLine = true, shape = Square, colors = fieldColors(), label = { Text(tr("Dienst (leer = alle)"), fontSize = 11.sp) },
                placeholder = { Text("nginx", fontSize = 12.sp) }, modifier = Modifier.width(220.dp).semantics { contentDescription = LOGS_UNIT })
            CompactField(grep, { grep = it }, singleLine = true, shape = Square, colors = fieldColors(), label = { Text(tr("Filter"), fontSize = 11.sp) },
                modifier = Modifier.width(180.dp).semantics { contentDescription = "Log-Filter" })
            CompactField(logFile, { logFile = it.trim() }, singleLine = true, shape = Square, colors = fieldColors(), label = { Text(tr("oder Log-Datei"), fontSize = 11.sp) },
                placeholder = { Text("/var/log/syslog", fontSize = 12.sp) }, modifier = Modifier.width(240.dp).semantics { contentDescription = "Log-Datei" })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            listOf(100, 500, 2000).forEach { n -> TabChip("$n", lines == n, "Log-Zeilen: $n") { lines = n } }
            Spacer(Modifier.width(10.dp))
            listOf("" to tr("alle"), "err" to tr("Fehler"), "warning" to tr("Warnungen")).forEach { (k, l) -> TabChip(l, prio == k, "Log-Priorität: ${k.ifEmpty { "alle" }}") { prio = k } }
            Spacer(Modifier.width(10.dp))
            Button(onClick = {
                busy = true
                scope.launch {
                    text = runCatching {
                        app.cloneCall(p.id, CloneAdmin.LOGS, JSONObject().put("lines", lines).put("unit", unit).put("priority", prio).put("grep", grep).put("file", logFile))
                    }.fold({ r -> tr("{0} · {1} Zeilen", r.optString("source"), r.optInt("count")) + "\n" + r.optString("text") }, { "✕ " + it.message })
                    busy = false
                }
            }, enabled = !busy, shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
                modifier = Modifier.semantics { contentDescription = LOGS_LOAD }) { Text(tr(if (busy) "Lade …" else "Logs laden"), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        text?.let { t ->
            val h = rememberScrollState()
            Box(Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(max = 360.dp).border(1.dp, b.line).background(MaterialTheme.colorScheme.surface)) {
                val v = rememberScrollState(Int.MAX_VALUE)
                Text(t, fontSize = 11.sp, fontFamily = FontFamily.Monospace, softWrap = false,
                    modifier = Modifier.verticalScroll(v).horizontalScroll(h).padding(8.dp).semantics { contentDescription = LOGS_TEXT })
            }
        }
    }
    AdminBlock(tr("REMOTE-DATEIEN"), b.yellow) {
        Text(tr("Text-/Konfigurationsdatei vom Server im großen Editor öffnen und zurückspeichern (atomar; abgelehnt, falls sie inzwischen geändert wurde)."), fontSize = 11.sp, color = b.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            CompactField(path, { path = it; fileMsg = null }, singleLine = true, shape = Square, colors = fieldColors(), label = { Text(tr("Pfad auf dem Server"), fontSize = 11.sp) },
                placeholder = { Text("/etc/nginx/nginx.conf", fontSize = 12.sp) }, textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                modifier = Modifier.width(420.dp).semantics { contentDescription = REMOTE_PATH })
            Button(onClick = {
                busy = true
                scope.launch { fileMsg = runCatching { app.openRemoteFile(p.id, path.trim()); null }.getOrElse { "✕ " + it.message }; busy = false }
            }, enabled = !busy && path.isNotBlank(), shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
                modifier = Modifier.semantics { contentDescription = REMOTE_OPEN }) { Text(tr("Im Editor öffnen"), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            listOf("/etc/hosts", "/etc/ssh/sshd_config", "/etc/nginx/nginx.conf", "/etc/fstab", "~/.config/claudia/config.properties").forEach { q ->
                TabChip(q, path == q, "Schnellwahl: $q") { path = q; fileMsg = null }
            }
        }
        fileMsg?.let { Text(it, fontSize = 12.sp, color = b.red, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = "Datei-Meldung" }) }
    }
}

@Composable
private fun TabChip(text: String, selected: Boolean, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Box(Modifier.semantics { contentDescription = desc; this.selected = selected }.border(1.5.dp, if (selected) b.accent else b.muted)
        .background(if (selected) b.accent else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = if (selected) onColor(b.accent) else MaterialTheme.colorScheme.onSurface)
    }
}

/** Tab 4: Klon-Steuerung – Port, Arbeitsordner, Restzeit, Befehle zum Kopieren, Neustart, Widerruf, Experten-Terminal. */
@Composable
private fun ControlTab(app: Claudia, target: Claudia.AdminTarget, p: Peer?, confirm: (Pending) -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val secure by app.secureClones.list.collectAsState()
    val sc = secure.firstOrNull { it.url == target.url }
    var status by remember(p?.id) { mutableStateOf<JSONObject?>(null) }
    var ws by remember(p?.id) { mutableStateOf("") }
    var msg by remember(p?.id) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var alsoDelete by remember { mutableStateOf(true) }
    var termOpen by remember { mutableStateOf(false) }
    var cmd by remember { mutableStateOf("") }
    var out by remember(p?.id) { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(p?.id) {
        if (p != null) runCatching { app.cloneCall(p.id, CloneAdmin.STATUS) }.onSuccess { status = it; if (ws.isEmpty()) ws = it.optString("workspace") }
    }
    if (p != null) ModelSection(app, p)
    AdminBlock(tr("KLON"), b.blue) {
        KeyValue(tr("Adresse"), target.url)
        status?.let { s ->
            KeyValue(tr("Port (Server)"), s.optInt("port").toString())
            KeyValue(tr("Arbeitsordner"), s.optString("workspace"))
            KeyValue(tr("Restlaufzeit"), s.optString("remaining", "–") + (s.optString("expires_at").takeIf { it.isNotBlank() }?.let { " (bis $it)" } ?: ""))
            KeyValue(tr("Version / Modell"), s.optString("version") + " · " + s.optString("model", "–"))
        }
    }
    sc?.let { c -> AdminBlock(tr("ZUGANG & PAKET"), b.green) { SecureCloneDetails(c) } }
    if (p == null) return
    AdminBlock(tr("ARBEITSORDNER"), b.yellow) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactField(ws, { ws = it }, singleLine = true, shape = Square, colors = fieldColors(), textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                modifier = Modifier.width(420.dp).semantics { contentDescription = CONTROL_WORKSPACE })
            RowButton(tr("Wechseln"), CONTROL_SET_WS, enabled = ws.isNotBlank()) {
                scope.launch {
                    msg = runCatching { app.cloneCall(p.id, CloneAdmin.CONTROL, JSONObject().put("action", "set_workspace").put("path", ws.trim())) }
                        .fold({ tr("✓ Arbeitsordner: {0}", it.optString("workspace")) to true }, { ("✕ " + it.message) to false })
                }
            }
        }
    }
    AdminBlock(tr("STEUERUNG"), b.red) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RowButton(tr("Klon neu starten"), CONTROL_RESTART) {
                confirm(Pending(tr("Klon neu starten"), tr("Klon ‚{0}‘ jetzt neu starten? Er ist danach einige Sekunden nicht erreichbar.", target.name), tr("Neu starten"), false) {
                    scope.launch {
                        msg = runCatching { app.cloneCall(p.id, CloneAdmin.CONTROL, JSONObject().put("action", "restart")) }
                            .fold({ tr("✓ Neustart ausgelöst – „Prüfen“ in einigen Sekunden.") to true }, { ("✕ " + it.message) to false })
                        app.peers.drop(target.url)
                    }
                })
            }
            RowButton(tr(CONTROL_REVOKE), CONTROL_REVOKE, color = b.red) {
                confirm(Pending(tr(CONTROL_REVOKE), tr("Klon ‚{0}‘ sofort beenden?", target.name) + if (alsoDelete && sc != null) " " + tr("Schlüssel und Eintrag werden hier gelöscht – der Klon ist danach nicht mehr erreichbar.") else "",
                    tr("Beenden"), true) {
                    scope.launch {
                        val r = runCatching { app.cloneShutdown(p.id) }
                        msg = r.fold({ tr("✓ Klon beendet.") to true }, { ("✕ " + it.message) to false })
                        if (r.isSuccess && alsoDelete) {
                            CloneList.of(app.peers.peers.value, app.remotes.list.value, app.secureClones.list.value).firstOrNull { it.url == target.url }?.let { app.deleteClone(it) }
                            app.closeAdmin()
                        }
                    }
                })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp).semantics { contentDescription = "Widerruf löscht Eintrag"; selected = alsoDelete }
            .clickable { alsoDelete = !alsoDelete }) {
            Box(Modifier.size(14.dp).border(1.5.dp, b.muted).background(if (alsoDelete) b.red else Color.Transparent)); Spacer(Modifier.width(6.dp))
            Text(tr("Beim Widerruf Schlüssel und Eintrag hier ebenfalls löschen"), fontSize = 12.sp)
        }
        msg?.let { (t, ok) -> Text(t, fontSize = 12.sp, color = if (ok) b.green else b.red, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = "Steuer-Meldung" }) }
        // Experten-Terminal
        Spacer(Modifier.height(10.dp))
        Text((if (termOpen) "▴ " else "▸ ") + tr("Experten-Terminal (Einzelbefehle)"), fontSize = 12.sp, color = b.blue, fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { contentDescription = TERMINAL_TOGGLE }.clickable { termOpen = !termOpen }.padding(vertical = 6.dp))
        if (termOpen) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactField(cmd, { cmd = it }, singleLine = true, shape = Square, colors = fieldColors(), placeholder = { Text("df -h", fontSize = 12.sp) },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp), modifier = Modifier.weight(1f).semantics { contentDescription = TERMINAL_INPUT })
                Button(onClick = {
                    val c = cmd.trim(); if (c.isEmpty()) return@Button
                    busy = true
                    scope.launch {
                        val line = runCatching { app.cloneExec(p.id, c) }.fold({ r ->
                            "$ $c\n" + r.optString("stdout").trimEnd() + (r.optString("stderr").takeIf { it.isNotBlank() }?.let { "\n" + it.trimEnd() } ?: "") +
                                "\n[" + tr("Exit-Code {0}", r.optInt("exitCode")) + (if (r.optBoolean("timed_out")) " · " + tr("Zeitlimit") else "") + "]"
                        }, { "$ $c\n✕ ${it.message}" })
                        out = (out + line).takeLast(20); cmd = ""; busy = false
                    }
                }, enabled = !busy && cmd.isNotBlank(), shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
                    modifier = Modifier.semantics { contentDescription = TERMINAL_RUN }) { Text(tr("Ausführen"), fontSize = 12.sp) }
            }
            if (out.isNotEmpty()) Box(Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(max = 300.dp).border(1.dp, b.line).background(Color(0xFF141414))) {
                Text(out.joinToString("\n\n"), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFE8E4D8),
                    modifier = Modifier.verticalScroll(rememberScrollState(Int.MAX_VALUE)).padding(8.dp).semantics { contentDescription = "Terminal-Ausgabe" })
            }
        }
    }
}

const val HANDOVER_DIALOG = "Mutter-Übergabe"
const val HANDOVER_TRANSFER = "Mutter-Rolle übertragen"
const val HANDOVER_NONE = "Ohne Mutter beenden"
const val HANDOVER_CANCEL = "Beenden abbrechen"
const val HANDOVER_PICK = "Übergabe an: "

/**
 * Beim Schließen der Mutter mit laufenden Schwestern: Rolle an eine Schwester übertragen (sie übernimmt sofort) oder
 * ohne Mutter beenden (die nächste gestartete Instanz wird Mutter). [onExit] beendet die App.
 */
@Composable
fun HandoverDialog(app: Claudia, onExit: () -> Unit, onCancel: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val sisters = remember { app.handoverCandidates() }
    var pick by remember { mutableStateOf(sisters.firstOrNull()?.id) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    BauhausDialog(onDismissRequest = { if (!busy) onCancel() }, shape = HANDOVER_SHAPE, color = b.red, maxWidth = 600.dp,
        modifier = Modifier.width(600.dp).semantics { contentDescription = HANDOVER_DIALOG },
        title = { Text(tr(HANDOVER_TITLE)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr(HANDOVER_TEXT), fontSize = 13.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(2.dp))
                // Wählbare Schwestern als kantige Bauhaus-Auswahlzeilen: gewählt = Akzent-Rahmen, gefülltes Quadrat
                sisters.forEach { p ->
                    val sel = pick == p.id
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                        .border(if (sel) 2.dp else 1.dp, if (sel) b.accent else b.line, HANDOVER_SHAPE)
                        .background(if (sel) b.accent.copy(alpha = 0.10f) else Color.Transparent, HANDOVER_SHAPE)
                        .semantics { contentDescription = HANDOVER_PICK + p.id; selected = sel }
                        .clickable(enabled = !busy) { pick = p.id }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Box(Modifier.size(14.dp).border(1.5.dp, if (sel) b.accent else b.muted).background(if (sel) b.accent else Color.Transparent))
                        Spacer(Modifier.width(10.dp))
                        Text(handoverLabel(p), fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                err?.let { Text(it, fontSize = 12.sp, color = b.red) }
            }
        },
        // Drei gleich hohe, einzeilige Knöpfe in einer Reihe: Abbrechen (links) · Ohne Übergabe beenden · Übertragen & beenden (primär)
        confirmButton = {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics { contentDescription = HANDOVER_BUTTONS },
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                NeutralButton(tr("Abbrechen"), Modifier.height(HANDOVER_BUTTON_HEIGHT).semantics { contentDescription = HANDOVER_CANCEL }, enabled = !busy) { onCancel() }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = { app.releaseMother(); onExit() }, enabled = !busy, shape = HANDOVER_SHAPE, border = androidx.compose.foundation.BorderStroke(1.5.dp, b.ink),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = b.ink), modifier = Modifier.height(HANDOVER_BUTTON_HEIGHT).semantics { contentDescription = HANDOVER_NONE }) {
                    Text(tr("Ohne Übergabe beenden"), maxLines = 1, fontWeight = FontWeight.Bold)
                }
                CalmButton(tr("Übertragen & beenden"), b.red, Modifier.height(HANDOVER_BUTTON_HEIGHT).semantics { contentDescription = HANDOVER_TRANSFER },
                    strong = true, enabled = !busy && pick != null) {
                    val id = pick ?: return@CalmButton
                    busy = true
                    scope.launch { runCatching { app.transferMother(id) }.onSuccess { onExit() }.onFailure { err = "✕ " + it.message; busy = false } }
                }
            }
        })
}

/** Auswahlzeile einer Schwester: `cf1d161 · lokal · 127.0.0.1:47923`. */
internal fun handoverLabel(p: Peer): String = "${p.label ?: p.id} · ${p.kindLabel()} · ${p.host}:${p.port}"

const val HANDOVER_TITLE = "MUTTER-ROLLE ÜBERTRAGEN"
const val HANDOVER_TEXT = "Diese Instanz ist die aktive Mutter. Wähle eine laufende Schwester zur Übernahme oder beende ohne Übergabe (die nächste gestartete Instanz wird dann Mutter)."
const val HANDOVER_BUTTONS = "Übergabe-Knöpfe"
val HANDOVER_BUTTON_HEIGHT = 40.dp
/** Kantige Bauhaus-Ecken (4 dp) für Dialog, Auswahlzeilen und Knöpfe. */
val HANDOVER_SHAPE = androidx.compose.foundation.shape.RoundedCornerShape(4.dp)


const val KEY_FIELD = "Klon-Anbieter-Key"
const val KEY_URL = "Klon-Endpunkt-URL"
const val KEY_MODEL = "Klon-Endpunkt-Modell"
const val KEY_SEND = "Key an Klon senden"
const val KEY_DELETE = "Key auf Klon löschen"
const val KEY_MESSAGE = "Key-Meldung"
const val KEYS_FROM_MOTHER = "Keys & Modell von Mutter übernehmen"
const val KEYS_WITH_MODEL = "auch Modell der Mutter setzen"

/**
 * Anbieter & Keys auf dem Klon als eine ruhige, aufklappbare Liste (Status direkt vom Klon): Klick auf eine Zeile klappt
 * darunter ein kompaktes 40-dp-Key-Feld mit „Speichern“ (bei gesetztem Key zusätzlich „Löschen“) auf; „Eigener Endpunkt“
 * fragt dazu URL und Modell ab. Darunter nur „Klon-Modelle neu laden“. Keys kommen nie vom Klon zurück.
 */
@Composable
private fun ProviderKeyForm(app: Claudia, p: Peer, onChanged: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var openId by remember(p.id) { mutableStateOf<String?>(null) }
    var key by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember(p.id) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var status by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    var statusErr by remember(p.id) { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(p.id, reload) {
        runCatching { app.cloneCall(p.id, CloneAdmin.PROVIDER_STATUS) }.onSuccess { status = it; statusErr = null }.onFailure { statusErr = it.message }
    }
    fun changed() { reload++; onChanged() }
    Text(tr("ANBIETER & KEYS AUF DEM KLON"), fontSize = 10.sp, fontWeight = FontWeight.Black, color = b.muted, letterSpacing = 1.sp, modifier = Modifier.padding(top = 16.dp))
    statusErr?.let { Text("✕ $it", fontSize = 12.sp, color = b.red) }
    // Status vom Klon; die festen Anbieter (Hugging Face, OpenRouter, Groq, Mistral, Eigener Endpunkt) stehen immer in der Liste
    val reported = status?.optJSONArray("providers")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
    val byId = reported.associateBy { it.optString("id") }
    val rows = CloneAdmin.KEY_PROVIDERS.map { (slug, label) -> byId[slug] ?: JSONObject().put("id", slug).put("name", label).put("set", false).put("models", 0) } +
        reported.filter { it.optString("id") !in CloneAdmin.KEY_PROVIDERS.keys }
    Column(Modifier.padding(top = 6.dp).fillMaxWidth().border(1.dp, b.line, CALM_SHAPE).semantics { contentDescription = KEY_STATUS }) {
        rows.forEachIndexed { idx, r ->
            val id = r.optString("id"); val set = r.optBoolean("set"); val editable = id in CloneAdmin.KEY_PROVIDERS.keys
            val expanded = openId == id
            if (idx > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.6f)))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(FIELD_HEIGHT)
                .background(if (expanded) calmFill() else Color.Transparent)
                .semantics(mergeDescendants = true) { contentDescription = KEY_STATUS_ROW + id }
                .let { m -> if (editable) m.clickable { openId = if (expanded) null else id; key = ""; url = ""; model = ""; msg = null } else m }
                .padding(horizontal = 12.dp)) {
                Box(Modifier.size(9.dp).background(if (set) b.green else b.line)); Spacer(Modifier.width(10.dp))
                Text(tr(r.optString("name")), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(170.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (set) "✓ " + tr("gesetzt") + (r.optString("source").takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") else "—",
                    fontSize = 12.sp, color = if (set) b.green else b.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tr("{0} Modelle", r.optInt("models")), fontSize = 11.sp, color = b.muted)
                if (editable) Text(if (expanded) "  ▴" else "  ▾", fontSize = 12.sp, color = b.muted)
            }
            if (expanded) {
                val custom = id == "custom"
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().background(calmFill()).padding(start = 31.dp, end = 12.dp, top = 2.dp, bottom = 10.dp).semantics { contentDescription = KEY_EDITOR + id }) {
                    CompactField(key, { key = it.trim() }, Modifier.width(280.dp).semantics { contentDescription = KEY_FIELD }, singleLine = true,
                        placeholder = { Text(if (id == "hugging-face") "hf_…" else "API-Key") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    if (custom) {
                        CompactField(url, { url = it.trim() }, Modifier.width(220.dp).semantics { contentDescription = KEY_URL }, singleLine = true, placeholder = { Text("https://…/v1") })
                        CompactField(model, { model = it.trim() }, Modifier.width(150.dp).semantics { contentDescription = KEY_MODEL }, singleLine = true, placeholder = { Text(tr("Modell")) })
                    }
                    PrimaryButton(tr("Speichern"), Modifier.semantics { contentDescription = KEY_SEND },
                        enabled = !busy && key.length >= 8 && (!custom || (url.isNotBlank() && model.isNotBlank()))) {
                        busy = true
                        scope.launch {
                            val args = JSONObject().put("providerId", id).put("key", key).apply { if (custom) put("url", url).put("model", model) }
                            msg = runCatching { app.cloneCall(p.id, CloneAdmin.SET_PROVIDER_KEY, args) }
                                .fold({ tr("✓ Key gesetzt – {0} Modelle auf dem Klon", it.optInt("models")) to true }, { ("✕ " + it.message) to false })
                            if (msg?.second == true) { key = ""; openId = null }
                            changed(); busy = false
                        }
                    }
                    if (set) DangerButton(tr("Löschen"), Modifier.semantics { contentDescription = KEY_DELETE + ": " + id }, enabled = !busy) {
                        busy = true
                        scope.launch {
                            msg = runCatching { app.cloneCall(p.id, CloneAdmin.DELETE_PROVIDER_KEY, JSONObject().put("providerId", id)) }
                                .fold({ (if (it.optBoolean("removed")) tr("✓ Key gelöscht") else tr("Kein Key gespeichert")) to true }, { ("✕ " + it.message) to false })
                            openId = null; changed(); busy = false
                        }
                    }
                }
            }
        }
    }
    status?.let { Text((if (it.optBoolean("online_sources")) tr("Freie Online-Quellen: an") else tr("Freie Online-Quellen: aus (nur lokal und eigene Keys)")) +
        " · " + tr("{0} Modelle", it.optInt("models")), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp)) }
    CalmButton(tr("Klon-Modelle neu laden"), null, Modifier.padding(top = 8.dp).semantics { contentDescription = REFRESH_CLONE_MODELS }, enabled = !busy) {
        busy = true
        scope.launch {
            msg = runCatching { app.cloneCall(p.id, CloneAdmin.REFRESH_MODELS, timeoutMs = 120_000) }
                .fold({ tr("✓ {0} Modelle auf dem Klon geladen", it.optInt("count")) to true }, { ("✕ " + it.message) to false })
            changed(); busy = false
        }
    }
    // 1 Klick: alle Keys der Mutter (Groq, OpenRouter, Hugging Face, Mistral, eigene Endpunkte) + optional ihr Modell
    var withModel by remember { mutableStateOf(true) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
        Tip(tr("Überträgt alle auf der Mutter hinterlegten Anbieter-Keys per clone_set_provider_key und lädt die Klon-Modelle neu")) {
            PrimaryButton(tr(KEYS_FROM_MOTHER), Modifier.semantics { contentDescription = KEYS_FROM_MOTHER }, enabled = !busy) {
                busy = true
                scope.launch {
                    msg = runCatching { app.pushKeysToClone(p.id, withModel) }.fold({ r ->
                        val sent = r.getJSONArray("sent"); val failed = r.getJSONArray("failed")
                        val active = r.optJSONArray("providers")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                        val parts = if (r.has("refused")) listOf("✕ " + r.getString("refused")) else listOfNotNull(
                            if (sent.length() == 0) tr("Auf der Mutter sind keine Anbieter-Keys hinterlegt") else tr("✓ Keys übertragen: {0}", (0 until sent.length()).joinToString { sent.getString(it) }),
                            r.optInt("models", -1).takeIf { it >= 0 }?.let { tr("{0} Modelle auf dem Klon", it) },
                            active.takeIf { it.isNotEmpty() }?.let { tr("aktive Anbieter: {0}", it.joinToString()) },
                            r.optString("model").takeIf { it.isNotBlank() }?.let { tr("aktives Modell: {0}", it) },
                            r.optString("model_error").takeIf { it.isNotBlank() }?.let { "✕ $it" },
                            failed.takeIf { it.length() > 0 }?.let { f -> "✕ " + (0 until f.length()).joinToString("; ") { f.getString(it) } })
                        parts.joinToString(" · ") to (!r.has("refused") && failed.length() == 0 && !r.has("model_error") && sent.length() > 0)
                    }, { ("✕ " + it.message) to false })
                    changed(); busy = false
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = KEYS_WITH_MODEL; selected = withModel }
            .clickable { withModel = !withModel }) {
            Box(Modifier.padding(end = 6.dp).size(14.dp).border(1.5.dp, b.muted).background(if (withModel) b.blue else Color.Transparent))
            Text(tr("auch Modell der Mutter setzen ({0})", app.model.value?.id ?: "–"), fontSize = 12.sp)
        }
    }
    msg?.let { (t, ok) -> Text(t, fontSize = 12.sp, color = if (ok) b.green else b.red, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = KEY_MESSAGE }) }
}
const val KEY_EDITOR = "Key-Feld: "
const val KEY_STATUS = "Anbieter-Status des Klons"
const val KEY_STATUS_ROW = "Anbieter-Status: "
const val REFRESH_CLONE_MODELS = "Klon-Modelle neu laden"

const val MODEL_ACTIVE = "Aktives Klon-Modell"
const val CLONE_MODEL_CHECK = "Antwort-Check des Klon-Modells"
/** Hinweis unter der Textanzeige: gewählt wird das Modell in der Hauptauswahl oben. */
const val SWITCH_VIA_MAIN = "Das Modell wird über die Hauptauswahl oben ausgewählt."

/**
 * Lässt sich [m] auf dem Klon nutzen? Nur was der Klon selbst meldet (gleicher Schlüssel oder gleiche ID beim gleichnamigen
 * Anbieter) – und nie lokale Server oder CLI-Programme dieser CLAUDiA. Alles andere steht im Modell-Menü oben ausgegraut.
 */
fun cloneUsable(m: LlmModel, reported: List<JSONObject>): Boolean {
    if (m.local || m.cli) return false
    return reported.any { it.optString("key") == m.key || (it.optString("provider").equals(m.provider.label, true) && it.optString("id") == m.id) }
}

/**
 * Aktives LLM des Klons als ruhige Textanzeige: Modell, Anbieter, Fähigkeiten (Vision, Tools, Kontext …) und der automatische
 * Antwort-Check („✓ antwortet“ bzw. die kurze Fehlermeldung). Gewählt wird das Modell über die Hauptauswahl oben – dort
 * steuert die Auswahl, solange dieses Overlay offen ist, das LLM des Klons.
 */
@Composable
private fun ModelSection(app: Claudia, p: Peer) {
    val b = LocalBauhaus.current
    val cl by app.cloneLlm.collectAsState()
    val c = cl?.takeIf { it.peerId == p.id }
    AdminBlock(tr("AKTIVES LLM"), b.blue) {
        if (c == null || !c.loaded) Text(tr("Lade …"), fontSize = 12.sp, color = b.muted)
        else {
            val active = c.active
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp).semantics { contentDescription = MODEL_ACTIVE }) {
                Box(Modifier.size(10.dp).background(if (active != null) b.green else b.muted)); Spacer(Modifier.width(10.dp))
                Text(active?.optString("id") ?: tr("kein Modell aktiv"), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (active != null) {
                val local = active.optBoolean("local"); val cli = active.optBoolean("cli")
                KeyValue(tr("Anbieter"), active.optString("provider") + (if (local) " · " + tr("lokal") else if (cli) " · " + tr("CLI") else ""))
                val caps = active.optJSONArray("badges")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().toMutableList()
                if (!local && !cli && "Tools" !in caps) caps += tr("ohne Werkzeuge")
                KeyValue(tr("Fähigkeiten"), caps.joinToString(" · ").ifBlank { "–" })
                val ck = c.check
                val (checkText, checkColor) = when {
                    ck == null -> tr("Prüfe …") to b.muted
                    ck.optBoolean("ok") -> tr("✓ antwortet") + " · " + "%.1f s".format(ck.optLong("ms") / 1000.0) to b.green
                    else -> "✕ " + ck.optString("error").ifBlank { tr("keine Antwort") } to b.red
                }
                Text(checkText, fontSize = 12.sp, color = checkColor, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = CLONE_MODEL_CHECK })
            }
            c.error?.let { Text(it, fontSize = 12.sp, color = b.red, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = "Modell-Fehler" }) }
            Text(tr(SWITCH_VIA_MAIN), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
            Text(tr("{0} Modelle auf dem Klon", c.models.size), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 2.dp))
        }
        ProviderKeyForm(app, p) { app.reloadCloneLlm() }
    }
}
