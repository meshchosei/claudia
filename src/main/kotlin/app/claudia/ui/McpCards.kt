package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.i18n.tr
import app.claudia.mcp.McpRegistry
import app.claudia.mcp.McpServer
import app.claudia.peer.RemoteInstance
import kotlinx.coroutines.launch

// Karten für externe MCP-Server und den eigenen MCP-Server.

/** Kennungen der Zeilen-Buttons externer MCP-Server (für Tests). */
const val MCP_EDIT = "MCP bearbeiten "
const val MCP_DELETE = "MCP löschen "
const val MCP_DELETE_CONFIRM = "MCP-Löschen bestätigen"
/** Aktiv-Schalter eines externen Servers (+ Name) bzw. des eigenen Servers. */
const val MCP_TOGGLE = "MCP aktiv "
const val MCP_SERVER_TOGGLE = "Eigener MCP-Server aktiv"

@Composable
internal fun McpServersCard(app: Claudia) {
    val b = LocalBauhaus.current
    val servers by app.mcp.servers.collectAsState()
    val scope = rememberCoroutineScope()
    var tokenFor by remember { mutableStateOf<String?>(null) }
    /** Dialog „MCP-Server“: null = zu, "" = neuer Server, sonst Name des bearbeiteten Servers. */
    var editFor by remember { mutableStateOf<String?>(null) }
    var deleteFor by remember { mutableStateOf<String?>(null) }
    val needsToken = servers.count { it.status == McpRegistry.Status.NEEDS_TOKEN }
    Card("MCP-SERVER (EXTERN)", b.yellow, trailing = {
        Text("↻", modifier = Modifier.clickable { scope.launch { app.refreshMcp() } }.padding(horizontal = 6.dp))
    }, alert = needsToken > 0, alertKey = needsToken) {
        if (servers.isEmpty()) Text(tr("Keine bekannten MCP-Server."), fontSize = 12.sp, color = b.muted)
        servers.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(when (s.status) { McpRegistry.Status.CONNECTED -> b.green; McpRegistry.Status.NEEDS_TOKEN -> b.yellow; else -> b.muted }))
                Spacer(Modifier.width(6.dp))
                Text(s.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("  " + when (s.status) { McpRegistry.Status.CONNECTED -> tr("verbunden · {0} Werkzeuge", s.tools.size); McpRegistry.Status.NEEDS_TOKEN -> tr("Token nötig"); McpRegistry.Status.DISABLED -> tr("Aus"); McpRegistry.Status.CHECKING -> tr("prüfe …"); else -> tr("nicht erreichbar") },
                    fontSize = 12.sp, color = b.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(s.url, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted)
            // Jeder Eintrag gleich: Bearbeiten und – nach Bestätigung – dauerhaft Löschen
            Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val active = s.status != McpRegistry.Status.DISABLED
                Row(Modifier.semantics { contentDescription = MCP_TOGGLE + s.name; selected = active }
                    .clickable { app.setExternalMcpEnabled(s.name, !active) }.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (active) b.green else Color.Transparent))
                    Text(tr("Aktiv"), fontSize = 12.sp)
                }
                RowButton(tr("Bearbeiten"), MCP_EDIT + s.name) { editFor = s.name }
                RowButton(tr("Löschen"), MCP_DELETE + s.name, color = b.red) { deleteFor = s.name }
            }
            if (s.status == McpRegistry.Status.NEEDS_TOKEN) Row {
                if (s.name == "meshchosei") TextButton(onClick = { if (app.mcp.importMeshchoseiToken()) scope.launch { app.mcp.refresh() } }) { Text(tr("Token aus meshchōsei übernehmen"), fontSize = 12.sp) }
                TextButton(onClick = { tokenFor = s.name }) { Text(tr("Token eingeben"), fontSize = 12.sp) }
            }
            Spacer(Modifier.height(4.dp))
        }
        OutlinedButton(onClick = { editFor = "" }, shape = Square, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
            Text(tr("+ MCP-Server (URL & Token)"), fontSize = 12.sp, maxLines = 1)
        }
    }
    deleteFor?.let { name ->
        BauhausDialog(onDismissRequest = { deleteFor = null }, shape = Square, color = b.red, title = { Text(tr("MCP-Server löschen")) },
            text = { Text(tr("MCP-Server ‚{0}‘ wirklich löschen? (Adresse und Token werden entfernt)", name)) },
            confirmButton = { DangerButton(tr("Löschen"), Modifier.semantics { contentDescription = MCP_DELETE_CONFIRM }) {
                deleteFor = null; scope.launch { app.mcp.removeServer(name) } } },
            dismissButton = { NeutralButton(tr("Abbrechen")) { deleteFor = null } })
    }
    tokenFor?.let { name ->
        var t by remember { mutableStateOf("") }
        BauhausDialog(onDismissRequest = { tokenFor = null }, shape = Square, title = { Text(tr("Token für „{0}“", name)) },
            text = { CompactField(t, { t = it }, singleLine = true, shape = Square, colors = fieldColors(), visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()) },
            confirmButton = { PrimaryButton(tr("Speichern"), enabled = t.isNotBlank()) { app.mcp.setToken(name, t); tokenFor = null; scope.launch { app.mcp.refresh() } } },
            dismissButton = { NeutralButton(tr("Abbrechen")) { tokenFor = null } })
    }
    editFor?.let { McpServerDialog(app, it) { editFor = null } }
}

/**
 * Externen MCP-Server eintragen oder ändern (Name, URL, Bearer-Token), mit „Testen“ vor dem Speichern. Beim Bearbeiten
 * bleibt ein leeres Token-Feld = bisheriges Token behalten.
 */
@Composable
private fun McpServerDialog(app: Claudia, existing: String, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val editing = existing.isNotEmpty()
    val current = app.mcp.servers.value.firstOrNull { it.name == existing }
    var name by remember { mutableStateOf(existing) }
    var url by remember { mutableStateOf(current?.url ?: "http://") }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<McpRegistry.Server?>(null) }
    val effectiveToken = token.ifBlank { if (editing) app.config.serverToken(existing) ?: "" else "" }
    val problem = app.mcp.validate(name.trim(), url.trim())
    BauhausDialog(onDismissRequest = { if (!busy) onClose() }, shape = Square,
        title = { Text(if (editing) tr("MCP-Server „{0}“ ändern", existing) else tr("MCP-Server hinzufügen")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(420.dp)) {
                CompactField(name, { name = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '-' || c == '_' }.take(32); result = null }, enabled = !editing,
                    label = { Text(tr("Name")) }, placeholder = { Text("meshchosei-android") }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth())
                CompactField(url, { url = it.trim(); result = null }, label = { Text(tr("URL")) }, placeholder = { Text("http://192.168.178.163:47913/mcp") },
                    singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth())
                CompactField(token, { token = it.trim(); result = null }, label = { Text(tr("Bearer-Token")) },
                    placeholder = { Text(if (editing && app.config.serverToken(existing) != null) tr("leer = bisheriges behalten") else tr("optional")) },
                    singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                if (name.isNotEmpty() && url.length > 7) problem?.let { Text(it, fontSize = 12.sp, color = b.red) }
                result?.let { r ->
                    Text(when (r.status) {
                        McpRegistry.Status.CONNECTED -> "✓ " + tr("verbunden · {0} Werkzeuge", r.tools.size) + (r.note?.let { " ($it)" } ?: "")
                        McpRegistry.Status.NEEDS_TOKEN -> "✕ " + tr("Token fehlt oder falsch")
                        else -> "✕ " + tr("nicht erreichbar") + (r.note?.let { " – $it" } ?: "")
                    }, fontSize = 12.sp, color = if (r.status == McpRegistry.Status.CONNECTED) b.green else b.red)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CalmButton(if (busy) tr("Teste…") else tr("Testen"), enabled = !busy && problem == null) {
                    busy = true; scope.launch { result = app.mcp.probe(name.trim(), url.trim(), effectiveToken); busy = false } }
                PrimaryButton(tr("Speichern"), enabled = !busy && problem == null) {
                    busy = true; scope.launch { app.mcp.addServer(name.trim(), url.trim(), effectiveToken); busy = false; onClose() } }
            }
        },
        dismissButton = { NeutralButton(tr("Abbrechen"), enabled = !busy) { onClose() } })
}

const val REMOTE_HOST = "IP / Host"
const val REMOTE_PORT = "Port"
const val REMOTE_SAVE = "Klon-Adresse speichern"

/** IP/Host und Port eines eingetragenen Remote-/Tunnel-Klons ändern (Token und Name bleiben). */
@Composable
internal fun EditRemoteDialog(app: Claudia, r: RemoteInstance, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    var host by remember { mutableStateOf(r.host) }
    var port by remember { mutableStateOf(r.port.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    BauhausDialog(onDismissRequest = onClose, shape = Square, title = { Text(tr("Klon „{0}“ bearbeiten", r.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(380.dp)) {
                CompactField(host, { host = it.trim(); error = null }, label = { Text(tr(REMOTE_HOST)) }, placeholder = { Text("127.0.0.1") },
                    singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth().semantics { contentDescription = REMOTE_HOST })
                CompactField(port, { v -> port = v.filter { it.isDigit() }.take(5); error = null }, label = { Text(tr(REMOTE_PORT)) },
                    placeholder = { Text("47921") }, singleLine = true, shape = Square, colors = fieldColors(),
                    modifier = Modifier.width(140.dp).semantics { contentDescription = REMOTE_PORT })
                Text(tr("Token und Name bleiben. Für lokale Tests ohne SSH-Tunnel z. B. 127.0.0.1 und den Port des Klons."), fontSize = 11.sp, color = b.muted)
                error?.let { Text(it, fontSize = 12.sp, color = b.red) }
            }
        },
        confirmButton = {
            PrimaryButton(tr("Speichern"), Modifier.semantics { contentDescription = REMOTE_SAVE }) {
                runCatching { app.editRemote(r, host, port.toIntOrNull() ?: 0) }
                    .onSuccess { onClose() }.onFailure { error = tr(it.message ?: "Fehler") }
            }
        },
        dismissButton = { NeutralButton(tr("Abbrechen")) { onClose() } })
}

/**
 * Eingehender MCP-Server dieser CLAUDiA – neutral für jedes MCP-fähige Programm (Claude Code, Codex, Cursor, eigene Skripte,
 * andere CLAUDiA-Klone): URL und Bearer-Token zum Kopieren, dazu eine allgemeine `mcpServers`-Konfiguration.
 */
@Composable
internal fun IncomingMcpCard(app: Claudia) {
    val b = LocalBauhaus.current
    var copied by remember { mutableStateOf<String?>(null) }
    val serverOn by app.mcpServerOn.collectAsState()
    val running = serverOn && app.server.running
    val token = app.config.mcpToken
    Card(INCOMING_MCP_CARD, b.red, alert = serverOn && !running) {
        if (!app.lock.active) CheckRow(tr("Eigener MCP-Server aktiv"), MCP_SERVER_TOGGLE, "", serverOn) { app.setMcpServerEnabled(!serverOn) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (running) b.green else if (serverOn) b.red else b.muted))
            Spacer(Modifier.width(6.dp))
            Text(if (running) app.server.url else if (serverOn) tr("MCP-Server aus (Port {0} belegt?)", app.server.port) else tr("Aus"), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                modifier = Modifier.weight(1f))
            if (running) SmallIcon(Icons.Filled.ContentCopy, tr("URL kopieren"), b.muted) { copy(app.server.url); copied = "URL" }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Bearer-Token: {0}", "••••" + token.takeLast(4)), fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f))
            SmallIcon(Icons.Filled.ContentCopy, tr("Token kopieren"), b.muted) { copy(token); copied = "Token" }
        }
        Text(tr("Jedes MCP-fähige Programm kann sich verbinden – z. B. Claude Code, Codex, Cursor, eigene Skripte oder andere CLAUDiA-Klone (HTTP, Header Authorization: Bearer <Token>)."),
            fontSize = 11.sp, color = b.muted)
        Text(tr("Werkzeuge: {0}", "get_claudia_status, get_claudia_history, post_claudia_review, claudia_hello, delegate_task"), fontSize = 11.sp, color = b.muted)
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { copy(McpServer.mcpJson(app.server.url, token)); copied = tr("Konfiguration") }, shape = Square, enabled = running,
            modifier = Modifier.fillMaxWidth()) { Text(tr("JSON-Konfiguration kopieren"), fontSize = 12.sp, maxLines = 1) }
        copied?.let { Text(tr("{0} in die Zwischenablage kopiert.", it), fontSize = 11.sp, color = b.green) }
    }
}

/** Titel der Karte des eingehenden MCP-Servers. */
const val INCOMING_MCP_CARD = "MCP-SERVER (EINGEHEND)"
