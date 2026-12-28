package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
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
import app.claudia.OUTDATED_CLONE
import app.claudia.Schedule
import app.claudia.i18n.tr
import app.claudia.mcp.McpServer
import app.claudia.outdated
import app.claudia.peer.CloneEntry
import app.claudia.peer.CloneList
import app.claudia.peer.CloneState
import app.claudia.peer.CloneTask
import app.claudia.peer.CloneTasks
import app.claudia.peer.LocalClones
import app.claudia.peer.Peer
import app.claudia.peer.PeerKind
import app.claudia.peer.RemoteInstance
import app.claudia.peer.Role
import app.claudia.peer.STATUS_READY
import app.claudia.peer.SecureClone
import app.claudia.peer.Team
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Karte der Klone: Übersicht, Aufträge, LAN und Remote-Klone.

/** Schwester-Instanzen (lokal, LAN, Remote), LAN-Modus mit Team-Secret, gefundene LAN-Instanzen und „Remote-Klon hinzufügen“. */
const val CLONE_ROW = "Klon: "
const val CLONE_DELETE = "Klon löschen: "
const val CLONE_CHECK = "Prüfen: "
const val CLONE_CHECK_RESULT = "Prüf-Ergebnis: "
const val CLONE_EDIT = "Bearbeiten: "
const val CLONE_ADMIN = "Admin: "
const val CLONE_DELETE_QUESTION = "Lösch-Frage"
const val CLONE_DELETE_CONFIRM = "Löschen bestätigen"
const val CLONE_DELETE_CANCEL = "Löschen abbrechen"
const val CLONE_TASKS = "Klon-Aufträge: "
const val CLONE_TASK_DELETE = "Auftrag löschen: "
const val CLONE_TASK_CONFIRM = "Auftrag löschen bestätigen"
const val CLONE_TASK_CANCEL = "Auftrag löschen abbrechen"
const val CLONE_TASK_EDIT = "Auftrag ändern: "
const val CLONE_TASK_INTERVAL = "Intervall des Auftrags"
const val CLONE_TASK_START = "Start-Uhrzeit des Auftrags"
const val CLONE_TASK_SAVE = "Takt speichern"
const val CLONE_TASK_EDIT_CANCEL = "Takt ändern abbrechen"
const val ADD_REMOTE_TOGGLE = "+ Remote-Klon hinzufügen"
const val REMOTE_TEST = "Remote testen"
const val REMOTE_ADD = "Remote hinzufügen"
const val LAN_SCAN = "LAN-Klone suchen"
const val CLONE_STATE = "Klon-Status: "
const val CLONE_START = "Klon starten: "
const val CLONE_PAUSE = "Kanäle pausieren/fortsetzen: "
const val CLONE_STOP = "Klon stoppen: "
const val CLONE_CHANNELS = "Klon-Kanäle: "
const val CLONE_OP = "Klon-Meldung: "
const val CLONE_LOG_TOGGLE = "Klon-Log: "
const val CLONE_LOG = "Klon-Log-Text: "
const val CLONE_EDIT_BUILD = "Klon öffnen, ändern und neu exportieren"
const val BUILD_CLONE_TOGGLE = "+ Abgesicherten Headless-Klon bauen"

/**
 * Die eine Klon-Karte: oben alle Klone (LAN, Remote, abgesichert) in einer Liste mit Kennzeichnung, ✎ und ✕ (löscht
 * überall), aufklappbar Details (Kopier-Befehle, Token) und Admin (Status, Befehl senden, Klon beenden); darunter LAN
 * und die Aktionen „+ Remote-Klon hinzufügen“ und „+ Abgesicherten Headless-Klon bauen“.
 */
@Composable
internal fun InstancesCard(app: Claudia) {
    val b = LocalBauhaus.current
    val peers by app.peers.peers.collectAsState()
    val found by app.lan.found.collectAsState()
    val remotes by app.remotes.list.collectAsState()
    val secure by app.secureClones.list.collectAsState()
    val role by app.role.collectAsState()
    val scope = rememberCoroutineScope()
    var lanOn by remember { mutableStateOf(if (app.server.running) app.server.boundLan else app.config.lanMode) }
    var secret by remember { mutableStateOf("") }
    var hasSecret by remember { mutableStateOf(app.team() != null) }
    var copied by remember { mutableStateOf(false) }
    var addOpen by remember { mutableStateOf(false) }
    var buildOpen by remember { mutableStateOf(false) }
    var editBuild by remember { mutableStateOf<SecureClone?>(null) }
    var editRemote by remember { mutableStateOf<RemoteInstance?>(null) }
    editRemote?.let { r -> EditRemoteDialog(app, r) { editRemote = null } }
    val entries = CloneList.of(peers, remotes, secure)
    val (monitor, checkClones) = rememberCloneMonitor(app)
    Card(cloneCardTitle(entries.size), b.green, key = "CLAUDiA-KLONE", trailing = {
        CloneCheckButton { checkClones(); scope.launch { runCatching { app.peers.refresh() } } }
    }) {
        val mother = role == Role.MOTHER
        // ---- 1. Diese Instanz (Mutter)
        CloneSubBlock(tr("DIESE INSTANZ (MUTTER)"), b.green, CLONE_BLOCK_SELF) {
            MotherLine(app, 12.sp)
            SisterNotice(app)
        }
        // ---- 2. Lokales Netzwerk: LAN-Modus, Team-Secret, gefundene Instanzen koppeln, Subnetz-Suche
        CloneSubBlock(tr("LOKALES NETZWERK"), b.yellow, CLONE_BLOCK_LAN) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = tr("Im LAN erreichbar"); selected = lanOn }
                .clickable { lanOn = !lanOn; app.setLanMode(lanOn) }) {
                Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (lanOn) b.green else Color.Transparent))
                Text(if (lanOn) tr("Im LAN erreichbar") else tr("Nur lokal (127.0.0.1)"), fontSize = 12.sp)
            }
            if (lanOn) app.lanUrl()?.let { Text(tr("LAN-Adresse: {0}", it), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted) }
            Text(if (copied) tr("Token kopiert.") else tr("Eigenen Token kopieren"), fontSize = 11.sp, color = if (copied) b.green else b.blue,
                modifier = Modifier.clickable { copied = copy(app.config.mcpToken) })
            if (hasSecret) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Team-Secret gesetzt") + " ✓", fontSize = 11.sp, color = b.green, modifier = Modifier.weight(1f))
                Text(tr("Entfernen"), fontSize = 11.sp, color = b.red, modifier = Modifier.clickable { app.setTeamSecret(null); hasSecret = false })
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CompactField(secret, { secret = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.weight(1f).semantics { contentDescription = tr("Team-Secret") },
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(tr("Team-Secret"), fontSize = 12.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                PrimaryButton(tr("Speichern"), enabled = secret.length >= Team.MIN_LEN) { app.setTeamSecret(secret); secret = ""; hasSecret = true }
            }
            // Im LAN gefunden, aber (noch) nicht gekoppelt: ohne Token (--no-auth) direkt „Verbinden“, sonst Token einmalig eingeben
            val paired = remotes.map { it.host to it.port }.toSet()
            val unpaired = found.filter { f -> peers.none { it.id == f.id } && (f.address to f.announce.port) !in paired }
            if (unpaired.isNotEmpty()) Text(tr("Im LAN gefunden"), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            unpaired.forEach { f -> LanPairRow(app, f.id, f.announce.host, f.address, f.announce.port, f.announce.model, f.announce.noAuth, f.sameTeam,
                ready = f.announce.status == STATUS_READY, enabled = mother) }
            LanScanSection(app, mother)
        }
        // ---- 3. Verbundene & gebaute Klone
        CloneSubBlock(tr("VERBUNDENE & GEBAUTE KLONE"), b.blue, CLONE_BLOCK_CLONES) {
            if (entries.isEmpty()) Text(tr("Noch kein Klon. Ein weiterer CLAUDiA-Klon nimmt automatisch den nächsten freien Port ({0}) und meldet sich hier per claudia_hello.",
                "${McpServer.DEFAULT_PORT}–${McpServer.DEFAULT_PORT + McpServer.RANGE_SIZE - 1}"), fontSize = 11.sp, color = b.muted)
            entries.forEach { e -> CloneEntryRow(app, e, mother, e.secure?.let { monitor[it.name] }, onEditBuild = { editBuild = it; buildOpen = true }) { editRemote = it } }
            Spacer(Modifier.height(4.dp))
            Text(tr("CLAUDiA kann freien Schwestern mit delegate_task Teilaufträge geben."), fontSize = 10.sp, color = b.muted)
            Spacer(Modifier.height(8.dp))
            Text((if (addOpen) "▲ " else "") + tr(ADD_REMOTE_TOGGLE), fontSize = 12.sp, color = if (mother) b.blue else b.muted,
                modifier = Modifier.semantics { contentDescription = ADD_REMOTE_TOGGLE }.clickable(enabled = mother) { addOpen = !addOpen })
            if (addOpen && mother) RemoteForm(app) { addOpen = false }
            Spacer(Modifier.height(4.dp))
            Text((if (buildOpen) "▲ " else "") + tr(BUILD_CLONE_TOGGLE), fontSize = 12.sp, color = if (mother) b.blue else b.muted,
                modifier = Modifier.semantics { contentDescription = BUILD_CLONE_TOGGLE }.clickable(enabled = mother) { editBuild = null; buildOpen = !buildOpen })
            if (buildOpen && mother) key(editBuild?.name) { SecureCloneBuildForm(app, editBuild) }
        }
    }
}

const val CLONE_BLOCK_SELF = "Block: Diese Instanz"
const val CLONE_BLOCK_LAN = "Block: Lokales Netzwerk"
const val CLONE_BLOCK_CLONES = "Block: Verbundene Klone"
const val LAN_CONNECT = "LAN verbinden: "
const val LAN_PAIR_TOKEN = "Token dieser Instanz "

/** Ruhiger Unter-Container der Klon-Karte: feiner Rahmen, schmaler Farbbalken links, kleine Überschrift. */
@Composable
private fun CloneSubBlock(title: String, color: Color, desc: String, content: @Composable ColumnScope.() -> Unit) {
    val b = LocalBauhaus.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).border(1.dp, b.line, CALM_SHAPE).background(calmFill().copy(alpha = 0.45f), CALM_SHAPE)
        .semantics { contentDescription = desc }) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(color))
            Text(title, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, color = b.muted, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.5f)))
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), content = content)
    }
}

/**
 * Wiederkehrende Aufträge eines verbundenen Klons (`clone_task_list`): Name und Intervall, je Auftrag ein × zum Entfernen
 * (`clone_task_remove`, nach Rückfrage). Nur die Mutter sieht und ändert sie.
 */
@Composable
private fun CloneTaskList(app: Claudia, p: Peer, cloneName: String, admin: Boolean) {
    if (!admin) return
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var tasks by remember(p.id) { mutableStateOf<List<JSONObject>?>(null) }
    var err by remember(p.id) { mutableStateOf<String?>(null) }
    var reload by remember(p.id) { mutableStateOf(0) }
    var askRemove by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    var editTask by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    editTask?.let { t -> CloneTaskDialog(app, p, t, onDone = { editTask = null; reload++ }, onCancel = { editTask = null }) }
    LaunchedEffect(p.id, reload) {
        runCatching { app.cloneCall(p.id, CloneTasks.LIST) }
            .onSuccess { r -> val a = r.optJSONArray("tasks") ?: JSONArray(); tasks = (0 until a.length()).map { a.getJSONObject(it) }; err = null }
            .onFailure { err = it.message }
    }
    askRemove?.let { t ->
        BauhausDialog(onDismissRequest = { askRemove = null }, shape = Square, color = b.red, title = { Text(tr("Auftrag löschen")) },
            text = { Text(tr("Wiederkehrenden Auftrag ‚{0}‘ auf Klon ‚{1}‘ löschen?", t.optString("name"), cloneName)) },
            confirmButton = {
                DangerButton(tr("Löschen"), Modifier.semantics { contentDescription = CLONE_TASK_CONFIRM }) {
                    askRemove = null
                    scope.launch {
                        runCatching { app.cloneCall(p.id, CloneTasks.REMOVE, JSONObject().put("id", t.optString("id"))) }.onFailure { err = it.message }
                        reload++
                    }
                }
            },
            dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = CLONE_TASK_CANCEL }) { askRemove = null } })
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).semantics { contentDescription = CLONE_TASKS + cloneName }) {
        Text(tr("Wiederkehrende Aufträge"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = b.muted)
        err?.let { Text("✕ $it", fontSize = 11.sp, color = b.red) }
        val list = tasks
        if (list == null && err == null) Text(tr("Lade …"), fontSize = 11.sp, color = b.muted)
        if (list != null && list.isEmpty()) Text(tr("Keine wiederkehrenden Aufträge"), fontSize = 11.sp, color = b.muted)
        list?.forEach { t ->
            val name = t.optString("name")
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val at = t.optString("start_at").takeIf { it.isNotBlank() && it != "null" }
                Text(CloneTask.everyText(t.optInt("interval_minutes")) + (at?.let { " · " + tr("ab {0}", it) } ?: ""),
                    fontSize = 11.sp, color = b.muted, fontFamily = FontFamily.Monospace)
                Text("  ✎", fontSize = 14.sp, color = b.muted,
                    modifier = Modifier.semantics { contentDescription = CLONE_TASK_EDIT + name }.clickable { editTask = t }.padding(horizontal = 6.dp))
                Text("  ×", fontSize = 16.sp, fontWeight = FontWeight.Black, color = b.red,
                    modifier = Modifier.semantics { contentDescription = CLONE_TASK_DELETE + name }.clickable { askRemove = t }.padding(horizontal = 6.dp))
            }
        }
    }
}

/** Takt eines wiederkehrenden Klon-Auftrags ändern: Intervall und optionale Start-Uhrzeit (`clone_task_update`). */
@Composable
private fun CloneTaskDialog(app: Claudia, p: Peer, t: JSONObject, onDone: () -> Unit, onCancel: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var interval by remember(t) { mutableStateOf(t.optInt("interval_minutes").toString()) }
    var startAt by remember(t) { mutableStateOf(t.optString("start_at").takeIf { it != "null" }.orEmpty()) }
    var error by remember(t) { mutableStateOf<String?>(null) }
    BauhausDialog(onDismissRequest = onCancel, shape = Square, color = b.blue, title = { Text(t.optString("name")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Intervall in Minuten"), fontSize = 12.sp, color = b.muted)
                CompactField(interval, { interval = it.take(5) }, Modifier.width(120.dp).semantics { contentDescription = CLONE_TASK_INTERVAL }, singleLine = true)
                Text(tr("Start-Uhrzeit (HH:MM, Ortszeit des Klons; leer = ohne)"), fontSize = 12.sp, color = b.muted)
                CompactField(startAt, { startAt = it.take(5) }, Modifier.width(120.dp).semantics { contentDescription = CLONE_TASK_START }, singleLine = true,
                    placeholder = { Text("HH:MM", fontSize = 13.sp) })
                error?.let { Text("✕ $it", fontSize = 12.sp, color = b.red) }
            }
        },
        confirmButton = {
            RowButton(tr("Speichern"), CLONE_TASK_SAVE, b.blue) {
                val iv = interval.trim().toIntOrNull()?.takeIf { it in CloneTask.MIN_INTERVAL..CloneTask.MAX_INTERVAL }
                val at = startAt.trim()
                if (iv == null) error = tr("Intervall: {0}–{1} Minuten", CloneTask.MIN_INTERVAL, CloneTask.MAX_INTERVAL)
                else if (at.isNotEmpty() && !Schedule.validTime(at)) error = tr("Start-Uhrzeit im Format HH:MM")
                else scope.launch {
                    runCatching { app.cloneCall(p.id, CloneTasks.UPDATE, JSONObject().put("id", t.optString("id")).put("interval_minutes", iv).put("start_at", at)) }
                        .onSuccess { onDone() }
                        .onFailure { error = if (outdated(it)) tr(OUTDATED_CLONE) else it.message }
                }
            }
        },
        dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = CLONE_TASK_EDIT_CANCEL }) { onCancel() } })
}

/**
 * Eine Zeile der Klon-Liste: Name, Kennzeichnung, Status; darunter die Buttons „Prüfen“, „Bearbeiten“, „Admin“ und –
 * abgesetzt ganz rechts in Warnfarbe – „Löschen“ (erst nach Bestätigung).
 */
@Composable
private fun CloneEntryRow(app: Claudia, e: CloneEntry, admin: Boolean, status: CloneMonitorRow?, onEditBuild: (SecureClone) -> Unit = {}, onEdit: (RemoteInstance) -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var checking by remember(e.name) { mutableStateOf(false) }
    var checked by remember(e.name) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var confirmDelete by remember(e.name) { mutableStateOf(false) }
    val p = e.peer
    if (confirmDelete) BauhausDialog(onDismissRequest = { confirmDelete = false }, shape = Square, color = b.red,
        title = { Text(tr(if (e.secure != null) "Klon löschen" else "Klon entfernen")) },
        text = { Text(if (e.secure != null) tr("Klon ‚{0}‘ wirklich löschen? (Schlüssel und Eintrag werden entfernt)", e.name)
            else tr("Klon ‚{0}‘ aus der Liste entfernen? (Der Klon selbst läuft weiter.)", e.name), modifier = Modifier.semantics { contentDescription = CLONE_DELETE_QUESTION }) },
        confirmButton = {
            DangerButton(tr(if (e.secure != null) "Löschen" else "Entfernen"), Modifier.semantics { contentDescription = CLONE_DELETE_CONFIRM }) { confirmDelete = false; app.deleteClone(e) }
        },
        dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = CLONE_DELETE_CANCEL }) { confirmDelete = false } })
    Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().border(1.dp, (if (p != null) b.green else b.muted).copy(alpha = 0.5f)).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = CLONE_ROW + e.name }) {
            val state = e.secure?.let { sc -> LocalClones.state(sc, p != null) }
            val dot = when (state) { CloneState.RUNNING -> b.green; CloneState.PAUSED -> b.yellow; CloneState.STOPPED -> b.red; null -> if (p == null) b.muted else b.green }
            Box(Modifier.size(10.dp).background(dot).semantics { contentDescription = CLONE_STATE + e.name + ": " + (state?.label ?: "") })
            Spacer(Modifier.width(8.dp))
            Text(e.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            // gebauter Klon: rahmenloses Stift-Symbol öffnet Kanäle, Modelle, Ablauf und Wipe-PIN zum Ändern und Neu-Exportieren
            e.secure?.takeIf { it.spec != null && admin }?.let { sc ->
                Spacer(Modifier.width(4.dp))
                IconButtonQuiet("✎", tr(CLONE_EDIT_BUILD), CLONE_EDIT_BUILD + ": " + e.name) { onEditBuild(sc) }
            }
            // lokaler Klon: Start, Pause/Fortsetzen und Stopp als rahmenlose Symbole
            e.secure?.takeIf { it.local && admin }?.let { sc ->
                val ops by app.cloneOps.collectAsState()
                val busy = ops[sc.name]?.startsWith("✕") == false
                Spacer(Modifier.width(2.dp))
                IconButtonQuiet("▶", tr("Klon starten"), CLONE_START + e.name, enabled = state == CloneState.STOPPED && !busy) { app.startLocalClone(sc.name) }
                if (sc.spec != null) {
                    val paused = sc.spec.paused
                    IconButtonQuiet(if (paused) "⏵" else "⏸", tr(if (paused) "Kanäle fortsetzen" else "Kanäle pausieren"), CLONE_PAUSE + e.name, enabled = !busy) { app.toggleCloneChannels(sc.name) }
                }
                IconButtonQuiet("■", tr("Klon stoppen"), CLONE_STOP + e.name, enabled = state != CloneState.STOPPED && !busy) { app.stopLocalClone(sc.name) }
            }
            Text("  " + (state?.let { tr(it.label) + " · " } ?: "") + e.badge(), fontSize = 11.sp, color = if (e.kind == PeerKind.SECURE) b.red else b.muted, maxLines = 1)
            Text("  " + if (p == null) tr("nicht erreichbar") else tr("verbunden") + (if (!p.ready) " · " + tr("beschäftigt") else "") + (p.model?.let { " · $it" } ?: ""), fontSize = 11.sp,
                color = if (p != null) b.green else b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        e.secure?.let { sc ->
            val summary = LocalClones.channelSummary(sc)
            if (summary.isNotEmpty()) Text(summary.joinToString("  ·  ") { tr(it.substringBefore(" · ")) + " · " + tr(it.substringAfter(" · ")) } + if (sc.spec?.paused == true) "  (" + tr("pausiert") + ")" else "",
                fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 18.dp).semantics { contentDescription = CLONE_CHANNELS + e.name })
            val ops by app.cloneOps.collectAsState()
            ops[sc.name]?.let { Text(it, fontSize = 11.sp, color = if (it.startsWith("✕")) b.red else b.muted, modifier = Modifier.padding(start = 18.dp).semantics { contentDescription = CLONE_OP + e.name }) }
            if (sc.local) {
                var logOpen by remember(e.name) { mutableStateOf(false) }
                var lines by remember(e.name) { mutableStateOf(emptyList<String>()) }
                LaunchedEffect(logOpen, ops[sc.name], p != null) { if (logOpen) lines = withContext(Dispatchers.IO) { app.localClones.logTail(sc) } }
                Text((if (logOpen) "▾ " else "▸ ") + tr("Klon-Log"), fontSize = 11.sp, color = b.blue, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 18.dp, top = 2.dp).semantics { contentDescription = CLONE_LOG_TOGGLE + e.name }.clickable { logOpen = !logOpen })
                if (logOpen) Text(lines.joinToString("\n").ifBlank { tr("Noch kein Log – Klon starten.") }, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = b.muted,
                    modifier = Modifier.padding(start = 18.dp).semantics { contentDescription = CLONE_LOG + e.name })
            }
        }
        p?.workspace?.let { Text((if (p.kind != PeerKind.LOCAL) "${p.hostname ?: p.host}: " else "") + it, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
            color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 18.dp)) }
        CloneMonitorLine(status, 18.dp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RowButton(tr(if (checking) "Prüfe …" else "Prüfen"), CLONE_CHECK + e.name, enabled = !checking) {
                checking = true
                scope.launch {
                    checked = app.checkClone(e).fold({ tr("✓ verbunden") + (it.model?.let { m -> " · $m" } ?: "") to true }, { "✕ " + (it.message ?: tr("nicht erreichbar")) to false })
                    checking = false
                }
            }
            // Admin-Rechte nur für die Mutter
            e.remote?.let { r -> RowButton(tr("Bearbeiten"), CLONE_EDIT + e.name, enabled = admin) { onEdit(r) } }
            RowButton(tr("Admin"), CLONE_ADMIN + e.name, color = b.blue, enabled = admin) { app.openAdmin(e) }
            Spacer(Modifier.weight(1f))
            if (e.deletable) {
                Spacer(Modifier.width(24.dp))
                RowButton(tr(if (e.secure != null) "Löschen" else "Entfernen"), CLONE_DELETE + e.name, color = b.red, enabled = admin) { confirmDelete = true }
            }
        }
        checked?.let { (t, ok) -> Text(t, fontSize = 11.sp, color = if (ok) b.green else b.red, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = CLONE_CHECK_RESULT + e.name }) }
        // wiederkehrende Aufträge dieses verbundenen Klons – direkt auf dem Klon, hier nur anzeigen und löschen
        if (p != null) CloneTaskList(app, p, e.name, admin)
        // gebauter abgesicherter Klon: Paketpfad und kopierbare Befehle direkt unter der Zeile (aufklappbar)
        e.secure?.let { sc ->
            var cmdsOpen by remember(e.name) { mutableStateOf(true) }
            Text((if (cmdsOpen) "▾ " else "▸ ") + tr("Paket & Befehle"), fontSize = 12.sp, color = b.blue, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 6.dp).semantics { contentDescription = CLONE_COMMANDS_TOGGLE + e.name }.clickable { cmdsOpen = !cmdsOpen }.padding(vertical = 2.dp))
            if (cmdsOpen) Column(Modifier.padding(top = 2.dp, start = 4.dp).fillMaxWidth()) { SecureCloneDetails(sc, tokenAllowed = admin) }
        }
    }
}

/**
 * Gefundene LAN-Instanz koppeln. Klon ohne Token (`--no-auth`) → nur „Verbinden“ (kein Token-Feld); sonst ist das Token
 * optional: leer versucht CLAUDiA ohne Token zu verbinden, sonst mit dem eingetragenen. Erfolg → dauerhaft in der Klon-Liste.
 */
@Composable
private fun LanPairRow(app: Claudia, id: String, name: String, address: String, port: Int, model: String?, noAuth: Boolean, sameTeam: Boolean,
                       ready: Boolean = true, enabled: Boolean = true) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // Ankündigung ohne no_auth (z. B. älterer Build)? Kurz ohne Token anfragen – nimmt der Klon an, gilt er als schlüssellos
    var probedOpen by remember(address, port) { mutableStateOf(false) }
    if (!noAuth && !sameTeam) LaunchedEffect(address, port) { probedOpen = app.probeLan(address, port)?.open == true }
    val keyless = noAuth || probedOpen
    fun connect(t: String) {
        val r = runCatching { RemoteInstance.of(address, port, t, name) }
        r.onFailure { msg = tr("Fehler: {0}", it.message) to false }
        r.onSuccess { ri -> busy = true; scope.launch {
            app.testRemote(ri).onSuccess { app.addRemote(ri); token = ""; msg = tr("✓ verbunden – jetzt in „Verbundene & gebaute Klone“") to true }
                .onFailure { msg = (if (t.isEmpty()) tr("Dieser Klon verlangt einen Token") else tr("Fehler: {0}", it.message)) to false }
            busy = false
        } }
    }
    Column(Modifier.padding(top = 4.dp).semantics { contentDescription = LAN_ROW + "$address:$port" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (ready) b.green else b.yellow))
            Spacer(Modifier.width(6.dp))
            Text("$name · $address:$port", fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (keyless) Text("  " + tr("ohne Token"), fontSize = 10.sp, color = b.green, fontWeight = FontWeight.Bold)
        }
        Text((model ?: tr("kein Modell")) + if (sameTeam) " · " + tr("Team ✓") else "", fontSize = 10.sp, color = b.muted)
        if (!sameTeam) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
            if (keyless) {
                PrimaryButton(tr("Verbinden"), Modifier.semantics { contentDescription = LAN_CONNECT + id }, enabled = enabled && !busy) { connect("") }
            } else {
                CompactField(token, { token = it.trim() }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.weight(1f).semantics { contentDescription = LAN_PAIR_TOKEN + id },
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(tr("Token dieser Instanz (optional bei --no-auth)"), fontSize = 11.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                CalmButton(tr("Koppeln"), b.blue, Modifier.semantics { contentDescription = LAN_CONNECT + id }, enabled = enabled && !busy && (token.isEmpty() || token.length >= 16)) { connect(token) }
            }
        }
        msg?.let { (m, ok) -> Text(m, fontSize = 10.sp, color = if (ok) b.green else b.red) }
    }
}
const val LAN_ROW = "LAN-Instanz "

/** „LAN-Klone suchen“ im eigenen Subnetz (47920..47935); Treffer koppeln wie gefundene Instanzen. */
@Composable
private fun LanScanSection(app: Claudia, enabled: Boolean) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val remotes by app.remotes.list.collectAsState()
    var scanning by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var found by remember { mutableStateOf<List<app.claudia.peer.LanScan.Found>?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        CalmButton(tr("LAN-Klone suchen"), null, Modifier.semantics { contentDescription = LAN_SCAN }, enabled = enabled && scanning == null) {
            scanning = 0 to 1; found = null
            scope.launch { found = app.scanLan { d, t -> scanning = d to t }; scanning = null }
        }
        scanning?.let { (d, t) -> Text(tr("Suche im Subnetz … {0}/{1}", d, t), fontSize = 11.sp, color = b.muted) }
    }
    found?.let { list ->
        val fresh = list.filter { f -> remotes.none { it.host == f.host && it.port == f.port } }
        if (fresh.isEmpty()) Text(tr("Keine CLAUDiA im Subnetz gefunden (Ports 47920–47935)."), fontSize = 11.sp, color = b.muted)
        fresh.forEach { f -> LanPairRow(app, "${f.host}:${f.port}", f.name?.takeIf { it != "claudia" } ?: "LAN ${f.host}", f.host, f.port, null, f.open, false, enabled = enabled) }
    }
}

/** „Remote-Klon (IP : Port) hinzufügen“: Adresse/Domain, Port, Bearer-Token; Testen + Hinzufügen. */
@Composable
private fun RemoteForm(app: Claudia, onDone: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(McpServer.DEFAULT_PORT.toString()) }
    var token by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun build() = runCatching { RemoteInstance.of(host, port.trim().toIntOrNull() ?: -1, token) }
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun field(v: String, set: (String) -> Unit, hint: String, secret: Boolean = false, mod: Modifier = Modifier.fillMaxWidth()) =
            CompactField(v, set, singleLine = true, shape = Square, colors = fieldColors(), modifier = mod.semantics { contentDescription = hint },
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(hint, fontSize = 12.sp) },
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            field(host, { host = it }, tr("IP-Adresse oder Domain"), mod = Modifier.weight(1f))
            field(port, { port = it.filter(Char::isDigit).take(5) }, tr("Port"), mod = Modifier.width(72.dp))
        }
        field(token, { token = it }, tr("Bearer-Token (leer = LAN-Klon ohne Token)"), secret = true)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalmButton(tr("Testen"), null, Modifier.semantics { contentDescription = REMOTE_TEST }, enabled = !busy && host.isNotBlank()) {
                build().onFailure { msg = tr("Fehler: {0}", it.message) to false }.onSuccess { r ->
                    busy = true
                    scope.launch {
                        app.testRemote(r).onSuccess { p -> msg = tr("OK: {0} · {1} · {2}", p.id, p.model ?: tr("kein Modell"), if (p.ready) tr("frei") else tr("beschäftigt")) to true }
                            .onFailure { msg = tr("Fehler: {0}", it.message) to false }
                        busy = false
                    }
                }
            }
            CalmButton(tr("Hinzufügen"), b.blue, Modifier.semantics { contentDescription = REMOTE_ADD }, strong = true, enabled = !busy && host.isNotBlank()) {
                build().onFailure { msg = tr("Fehler: {0}", it.message) to false }.onSuccess { app.addRemote(it); onDone() }
            }
        }
        msg?.let { (m, ok) -> Text(m, fontSize = 11.sp, color = if (ok) b.green else b.red) }
        if (!host.trim().startsWith("https://")) Text(tr("Unverschlüsselt (HTTP): übers Internet nur per VPN/SSH-Tunnel oder als https://-Adresse hinter einem TLS-Proxy."),
            fontSize = 10.sp, color = b.muted)
    }
}
