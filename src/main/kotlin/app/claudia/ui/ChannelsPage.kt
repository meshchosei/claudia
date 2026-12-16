package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.AgentRole
import app.claudia.Claudia
import app.claudia.channel.ChannelKeys
import app.claudia.channel.ChannelStatus
import app.claudia.channel.ChannelType
import app.claudia.channel.GitMonitorConfig
import app.claudia.channel.MatrixConfig
import app.claudia.channel.normalizeMatrixRoomId
import app.claudia.i18n.tr
import app.claudia.peer.channelTypes
import app.claudia.tools.LocalTime
import kotlinx.coroutines.launch

/** Kennungen (Tests, Barrierefreiheit). */
const val MATRIX_ENABLED = "Matrix aktivieren"
const val MATRIX_URL = "Homeserver-URL"
const val MATRIX_TOKEN = "Access Token"
const val MATRIX_ROOM = "Raum-ID"
const val MATRIX_SENDERS = "Erlaubte Absender"
const val MATRIX_AUTO_REPLY = "KI-Auto-Antwort"
const val MATRIX_CHANNEL_MODEL = "Matrix-Modell und -Profil"
const val MATRIX_TAKE_MODEL = "Aktuelles Modell übernehmen"
const val MATRIX_RESET_MODEL = "Matrix-Modell zurücksetzen"
const val MATRIX_TEST = "Matrix-Test"
const val MATRIX_STATUS = "Matrix-Status"
/** Zustände des Test-Knopfs (Barrierefreiheit: stateDescription). */
const val MATRIX_TEST_NEUTRAL = "nicht geprüft"
const val MATRIX_TEST_BUSY = "wird geprüft"
const val MATRIX_TEST_OK = "Verbindung in Ordnung"
const val MATRIX_TEST_FAILED = "Verbindung fehlgeschlagen"
const val MATRIX_RESULT = "Matrix-Testergebnis"
const val MATRIX_ROOM_HINT = "Raum-ID wie !xYz987AbCdEfGhIjKlMnOpQrStUvWxYz0123456789A oder !abc123:matrix.org – auch ein vollständiger matrix.to-Einladungslink kann eingefügt werden."
/** Kopf einer Kanal-Karte, + Kanalname. */
const val CHANNEL_CARD = "Kanal-Karte: "
/** Schalter „Token-Sparmodus“ in der offenen Kanal-Karte. */
const val CHANNEL_SAVER = "Token-Sparmodus"

/** Kennung eines Eingabefelds bzw. Schalters in der Karte eines Kanals. */
fun channelField(type: ChannelType, label: String) = if (type == ChannelType.MATRIX) label else "${type.label} · $label"

/** Einstellungen → Nachrichtenkanäle: je Kanal eine Karte, höchstens eine aufgeklappt; alles speichert sich selbst. */
@Composable
internal fun ChannelsPage(app: Claudia) {
    val b = LocalBauhaus.current
    val open by app.channelFocus.collectAsState()
    Text(tr("Über Nachrichtenkanäle erreichst du CLAUDiA auch ohne Fenster, z. B. vom Telefon aus."), fontSize = 12.sp, color = b.muted)
    ActiveChannelsLine(app)
    ChannelType.entries.forEach { type ->
        key(type) { ChannelSection(app, type, type == open) }
    }
}

@Composable
internal fun CheckRow(label: String, desc: String, hint: String, on: Boolean, toggle: () -> Unit) {
    val b = LocalBauhaus.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
        .semantics { contentDescription = desc; selected = on }.clickable(onClick = toggle).padding(vertical = 4.dp)) {
        Box(Modifier.padding(end = 8.dp).size(14.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("  $hint", fontSize = 12.sp, color = b.muted, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun Field(label: String, desc: String, value: String, hint: String, onLeave: () -> Unit, secret: Boolean = false, multiline: Boolean = false, set: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    CompactField(value, set, singleLine = !multiline, shape = Square, colors = fieldColors(),
        label = { Text(label, fontSize = 12.sp) }, placeholder = { Text(hint, fontSize = 12.sp) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().semantics { contentDescription = desc }
            .onFocusChanged { if (focused && !it.hasFocus) onLeave(); focused = it.hasFocus })
}

/** Ergebnis von „Test“: Konto bei Erfolg, sonst die kurze Fehlermeldung. */
internal data class TestResult(val ok: Boolean, val text: String)

/** Der einzige Prüf-Knopf der Karte: neutral, danach grün (Erfolg) oder rot (Fehler). */
@Composable
internal fun TestButton(desc: String, result: TestResult?, busy: Boolean, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    val fill = result?.let { if (it.ok) b.green else b.red }
    val state = when { busy -> MATRIX_TEST_BUSY; result == null -> MATRIX_TEST_NEUTRAL; result.ok -> MATRIX_TEST_OK; else -> MATRIX_TEST_FAILED }
    val modifier = Modifier.semantics { contentDescription = desc; stateDescription = state }
    if (fill == null) NeutralButton(tr("Test"), modifier, enabled = !busy, onClick = onClick)
    else Button(onClick, modifier.heightIn(min = 38.dp), shape = CALM_SHAPE, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = onColor(fill))) {
        Text(tr("Test"), fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

private class Input(val key: String, val label: String, val hint: String, val secret: Boolean = false,
                    val note: String? = null, val multiline: Boolean = false, val normalize: (String) -> String = { it.trim() })
private class Switch(val key: String, val label: String, val hint: String = "", val note: String? = null)
private class Layout(val inputs: List<Input>, val senders: Input?, val replyHint: String, val footnote: String, val switches: List<Switch> = emptyList())

private fun layoutOf(type: ChannelType): Layout = when (type) {
    ChannelType.MATRIX -> Layout(
        listOf(Input("homeserver_url", MATRIX_URL, "https://matrix-client.matrix.org"),
            Input("access_token", MATRIX_TOKEN, "syt_… / mct_…", secret = true),
            Input("default_room_id", MATRIX_ROOM, "!abc123:matrix.org oder matrix.to-Link", note = MATRIX_ROOM_HINT, normalize = ::normalizeMatrixRoomId)),
        Input(ChannelKeys.SENDERS, MATRIX_SENDERS, "@ich:matrix.org, … (leer = alle im Raum)"),
        "Nachrichten beantworten und Antwort in den Raum senden",
        "Aufträge aus Matrix laufen im eigenen Tab „Matrix“: Schreiben und Befehle nur nach Freigabe am Rechner (headless: abgelehnt). Lesende Werkzeuge laufen ohne Rückfrage. Nur unverschlüsselte Räume; für CLAUDiA ein eigenes Matrix-Konto verwenden.")
    ChannelType.TELEGRAM -> Layout(
        listOf(Input("token", "Bot-Token", "123456789:AA… (von @BotFather)", secret = true)),
        Input(ChannelKeys.SENDERS, "Erlaubte Chat- oder User-IDs", "123456789, -100…"),
        "Nachrichten beantworten und Antwort in den Chat senden",
        "Bots sind öffentlich auffindbar, deshalb gelten nur die eingetragenen IDs. Die eigene ID steht im Hinweis „Nachricht ignoriert“, sobald du dem Bot schreibst. Telegram-Chats mit Bots sind nicht Ende-zu-Ende-verschlüsselt.")
    ChannelType.NTFY -> Layout(
        listOf(Input("server_url", "Server-URL", "https://ntfy.sh"),
            Input("topic", "Thema", "langes-zufaelliges-thema", note = "Wer das Thema kennt, kann mitlesen und CLAUDiA Aufträge geben – lang und zufällig wählen oder mit Zugang schützen."),
            Input("token", "Access Token", "tk_… (optional)", secret = true),
            Input("username", "Benutzer", "optional, statt Token"),
            Input("password", "Passwort", "optional", secret = true, normalize = { it })),
        null,
        "Nachrichten beantworten und Antwort ins Thema senden",
        "Eigene Antworten tragen das Schlagwort „claudia“ und werden beim Empfang übergangen.")
    ChannelType.EMAIL -> Layout(
        listOf(Input("imap_host", "IMAP-Server", "imap.example.org"), Input("imap_port", "IMAP-Port", "993"),
            Input("smtp_host", "SMTP-Server", "smtp.example.org"), Input("smtp_port", "SMTP-Port", "465 oder 587"),
            Input("user", "Benutzername / E-Mail", "claudia@example.org"),
            Input("password", "Passwort", "möglichst ein App-Passwort", secret = true, normalize = { it }),
            Input("address", "Absenderadresse", "leer = Benutzername"),
            Input("folder", "Ordner", "INBOX"),
            Input("subject_filter", "Betreff-Filter", "optional, z. B. [CLAUDiA]"),
            Input("poll_seconds", "Abruf-Intervall (Sekunden)", "60")),
        Input(ChannelKeys.SENDERS, MATRIX_SENDERS, "ich@example.org, …"),
        "Mails beantworten und Antwort per E-Mail senden",
        "Verarbeitet (und als gelesen markiert) wird nur neue Post erlaubter Absender. Absenderadressen lassen sich fälschen – ein geheimer Betreff-Filter schützt zusätzlich.",
        listOf(Switch("imap_tls", "IMAP mit TLS", "Port 143: STARTTLS"), Switch("smtp_tls", "SMTP mit TLS", "Ports 25/587: STARTTLS"),
            Switch("allow_invalid_tls_cert", "Abweichendes TLS-Zertifikat erlauben",
                note = "Nur für eigene / Shared-Hosting-Mailserver verwenden. Der Rechnername wird dann nicht geprüft, die Zertifizierungsstelle weiterhin.")))
    ChannelType.MESHCORE -> Layout(
        listOf(Input("server", "MCP-Server", "meshchosei oder http://…/mcp", note = "Name aus „MCP & Vernetzung“ oder die Adresse des Endpunkts."),
            Input("token", "MCP-Token", "nur bei Adresse statt Name", secret = true),
            Input("target", "Kanal- oder Node-Filter", "Kanal-Index, Kanalname oder Node (leer = alles)"),
            Input("send_tool", "Sende-Werkzeug", "leer = selbst erkennen")),
        Input(ChannelKeys.SENDERS, "Erlaubte Nodes", "Name oder Schlüsselpräfix, …"),
        "Nachrichten beantworten (höchstens 120 Zeichen)",
        "Antworten werden auf 120 Zeichen gekürzt. Namen im Funknetz lassen sich fälschen. meshchōsei kann vor dem Senden eine Bestätigung verlangen.")
    ChannelType.GIT -> Layout(
        listOf(Input("repos", "Überwachte Repositories", "github:owner/repo, https://codeberg.org/owner/repo …", multiline = true,
                note = "Je Zeile oder durch Komma getrennt: github:, codeberg: oder gitlab: mit owner/repo oder die volle Adresse, auch eigene Server mit Gitea, Forgejo oder GitLab.",
                normalize = { it }),       // eine beim Verlassen gekürzte Leerzeile verschöbe den Test-Knopf unter dem Mauszeiger
            Input("own_users", "Eigene Benutzernamen ignorieren", "optional, durch Komma getrennt"),
            Input("token", "API-Token", "optional; je Server: github.com=…, codeberg.org=…", secret = true,
                note = "Öffentliche Repositories gehen ohne Token. GitHub erlaubt ohne Token nur 60 Abrufe je Stunde (bis zu zwei je Repository und Durchgang). Ein Token nur mit Leserecht genügt."),
            Input("poll_seconds", "Abruf-Intervall (Sekunden)", "300")),
        null,
        "Antwort-Entwurf nur im Tab „Git-Monitor“ – veröffentlicht wird nie etwas",
        "Der Git-Monitor liest nur mit. Beim ersten Abruf merkt er sich den Stand, gemeldet wird, was danach neu ist.",
        listOf(Switch("events_issues", "Issues"), Switch("events_comments", "Kommentare"), Switch("events_pulls", "Pull/Merge Requests")))
}

private fun defaultOf(type: ChannelType, key: String): String? = when (key) {
    ChannelKeys.ENABLED, ChannelKeys.AUTO_REPLY -> "false"
    ChannelKeys.TOKEN_SAVER -> ChannelKeys.tokenSaverDefault(type).toString()
    "imap_tls", "smtp_tls", "events_issues", "events_comments", "events_pulls" -> "true"
    "allow_invalid_tls_cert" -> "false"
    else -> null
}

@Composable
private fun ChannelSection(app: Claudia, type: ChannelType, expanded: Boolean) {
    val b = LocalBauhaus.current
    SectionBlock(type.label.uppercase(), b.green) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = CHANNEL_CARD + type.label; selected = expanded }
                .clickable { app.focusChannel(if (expanded) null else type) }) {
            Box(Modifier.weight(1f)) { StatusRow(app, type) }
            Text(if (expanded) "▾" else "▸", fontSize = 13.sp, fontWeight = FontWeight.Black)
        }
        if (expanded) ChannelForm(app, type)
    }
}

@Composable
private fun StatusRow(app: Claudia, type: ChannelType) {
    val b = LocalBauhaus.current
    val channels by app.channels.channels.collectAsState()
    val blocked by app.channels.blocked.collectAsState()
    val channel = channels[type]
    val status = key(channel) { channel?.status?.collectAsState()?.value }
    val state = status?.state ?: ChannelStatus.State.DISCONNECTED
    val (color, text) = channelStatusLook(status)
    Column(Modifier.padding(bottom = 6.dp).semantics { contentDescription = "${type.label}-Status" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color))
            Spacer(Modifier.width(8.dp))
            Text(text, fontSize = 13.sp, fontWeight = FontWeight.Black)
            if (status != null) Text("  " + tr("seit {0}", LocalTime.hm(status.since)), fontSize = 11.sp, color = b.muted)
        }
        status?.error?.let { Text(it, fontSize = 12.sp, color = if (state == ChannelStatus.State.ERROR) b.red else MaterialTheme.colorScheme.onSurface) }
        if (type in blocked)
            Text(tr("Eine andere CLAUDiA-Instanz empfängt bereits – hier bleibt der Kanal aus."), fontSize = 12.sp, color = b.muted)
    }
}

@Composable
private fun ChannelForm(app: Claudia, type: ChannelType) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val layout = remember { layoutOf(type) }
    val loaded = remember { app.channelConfig(type).values() }
    val form = remember { mutableStateMapOf<String, String>().apply { putAll(loaded) } }
    var stored by remember { mutableStateOf(loaded) }          // Formularstand, wie er gespeichert ist
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<TestResult?>(null) }
    var revision by remember { mutableStateOf(0) }             // Stand der Verbindungsfelder, zu dem ein Ergebnis gehört
    fun value(key: String) = form[key].orEmpty()
    fun on(key: String) = value(key) == "true"
    fun senders() = MatrixConfig.parseSenders(value(ChannelKeys.SENDERS))

    /** Speichern und anwenden, nur Geändertes. Nicht je Tastendruck: sonst ginge der Token an halb getippte Adressen. */
    fun commit() {
        (layout.inputs + listOfNotNull(layout.senders)).forEach { form[it.key] = it.normalize(value(it.key)) }
        val changed = form.toMap().filter { (k, v) -> stored[k] != v }
        if (changed.isEmpty()) return
        app.saveChannelValues(type, changed.mapValues { (k, v) -> if (v == defaultOf(type, k)) "" else v })
        stored = form.toMap()
    }
    fun connectionEdited() { revision++; result = null; busy = false }
    fun toggle(key: String) { form[key] = (!on(key)).toString(); commit() }
    // Karte bzw. Seite verlassen („Fertig“, Zahnrad, andere Kategorie)
    DisposableEffect(Unit) { onDispose { commit() } }
    fun test() {
        commit()
        val config = app.channelConfig(type)
        val tested = revision
        busy = true; result = null
        scope.launch {
            val answer = config.create(app.scope, app.config).testConnection()
                .fold({ TestResult(true, it) }, { TestResult(false, it.message ?: it.javaClass.simpleName) })
            if (tested == revision) { result = answer; busy = false }
        }
    }

    CheckRow(tr("{0} aktivieren", type.label), "${type.label} aktivieren", tr("Empfang beim Start von CLAUDiA"), on(ChannelKeys.ENABLED)) { toggle(ChannelKeys.ENABLED) }
    Spacer(Modifier.height(6.dp))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        layout.inputs.forEach { f ->
            Field(tr(f.label), channelField(type, f.label), value(f.key), tr(f.hint), ::commit, secret = f.secret, multiline = f.multiline) { form[f.key] = it; connectionEdited() }
            f.note?.let { Text(tr(it), fontSize = 11.sp, color = b.muted, modifier = Modifier.widthIn(max = 520.dp)) }
        }
        layout.switches.forEach { s ->
            CheckRow(tr(s.label), channelField(type, s.label), if (s.hint.isEmpty()) "" else tr(s.hint), on(s.key)) { connectionEdited(); toggle(s.key) }
            s.note?.let { Text(tr(it), fontSize = 11.sp, color = b.muted, modifier = Modifier.widthIn(max = 520.dp)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TestButton("${type.label}-Test", result, busy, ::test)
            result?.takeIf { it.ok }?.let {
                SelectionContainer { Text("✓ " + it.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = b.green,
                    modifier = Modifier.semantics { contentDescription = "${type.label}-Testergebnis" }) }
            }
        }
        result?.takeIf { !it.ok }?.let {
            SelectionContainer { Text(it.text, fontSize = 12.sp, color = b.red,
                modifier = Modifier.semantics { contentDescription = "${type.label}-Testergebnis" }) }
        }
        layout.senders?.let { f ->
            Field(tr(f.label), channelField(type, f.label), value(f.key), tr(f.hint), ::commit) { form[f.key] = it }
        }
    }
    Spacer(Modifier.height(6.dp))
    CheckRow(tr(MATRIX_AUTO_REPLY), MATRIX_AUTO_REPLY, tr(layout.replyHint), on(ChannelKeys.AUTO_REPLY)) { toggle(ChannelKeys.AUTO_REPLY) }
    CheckRow(tr(CHANNEL_SAVER), CHANNEL_SAVER, tr("Reiner Chat ohne Werkzeuge (kein Werkzeug-Schema, spart Tokens)"), on(ChannelKeys.TOKEN_SAVER)) {
        toggle(ChannelKeys.TOKEN_SAVER)
    }
    if (type == ChannelType.GIT) ForwardRow(app, value(GitMonitorConfig.FORWARD_TO)) { form[GitMonitorConfig.FORWARD_TO] = it; commit() }
    val everyone = senders().contains("*")
    val warning = when {
        type == ChannelType.MATRIX -> "Achtung: Ohne erlaubte Absender kann jedes Mitglied des Raums CLAUDiA Aufträge geben."
            .takeIf { on(ChannelKeys.AUTO_REPLY) && senders().isEmpty() }
        type == ChannelType.GIT -> "Achtung: Fremde Texte erreichen so eine KI mit Werkzeugen. Den Token-Sparmodus hier besser anlassen."
            .takeIf { on(ChannelKeys.AUTO_REPLY) && !on(ChannelKeys.TOKEN_SAVER) }
        layout.senders == null -> null
        senders().isEmpty() -> "Ohne Eintrag nimmt der Kanal keine Nachrichten an („*“ = alle)."
        everyone && on(ChannelKeys.AUTO_REPLY) -> "Achtung: Mit „*“ kann jeder CLAUDiA Aufträge geben."
        else -> null
    }
    warning?.let { Text(tr(it), fontSize = 12.sp, color = b.red) }
    ChannelModelRow(app, type)
    Text(tr(layout.footnote), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 4.dp))
}

/** Kennung der Weiterleitungs-Auswahl, + Kanalname bzw. „Keine“. */
const val GIT_FORWARD = "Weiterleiten an: "
const val GIT_FORWARD_NONE = "Keine"

/** Ziel der Weiterleitung: eingeschaltete Kanäle; ein gewähltes, inzwischen ausgeschaltetes Ziel bleibt sichtbar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ForwardRow(app: Claudia, selection: String, choose: (String) -> Unit) {
    val b = LocalBauhaus.current
    val active = ChannelType.entries.filter { !it.receiveOnly && app.channelConfig(it).enabled }
    val chosen = ChannelType.entries.firstOrNull { it.name.equals(selection, ignoreCase = true) }
    Text(tr("Neue Meldungen weiterleiten an"), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        (listOf<ChannelType?>(null) + ChannelType.entries.filter { it in active || it == chosen }).forEach { t ->
            val on = t == chosen
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier
                .semantics { contentDescription = GIT_FORWARD + (t?.label ?: GIT_FORWARD_NONE); selected = on }
                .clickable { choose(t?.name?.lowercase().orEmpty()) }.padding(vertical = 4.dp)) {
                Box(Modifier.padding(end = 6.dp).size(14.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
                Text(t?.label ?: tr("Keine"), fontSize = 13.sp)
            }
        }
    }
    when {
        chosen != null && chosen !in active -> Text(tr("{0} ist ausgeschaltet – es wird nichts weitergeleitet.", chosen.label), fontSize = 11.sp, color = b.red)
        active.isEmpty() -> Text(tr("Zur Wahl stehen die eingeschalteten Nachrichtenkanäle."), fontSize = 11.sp, color = b.muted)
    }
}

/**
 * Modell und Arbeitsprofil des Kanal-Tabs in einer Zeile. Gewählt wird nicht hier: Der Knopf übernimmt, was gerade
 * gilt (Modell der Kopfzeile, Profil des angezeigten Tabs), und speichert nur diese beiden Werte.
 */
@Composable
private fun ChannelModelRow(app: Claudia, type: ChannelType) {
    val b = LocalBauhaus.current
    val models by app.models.collectAsState()
    // die Wahl in der Kopfzeile kann das Kanal-Modell ändern, während die Seite offen ist
    val tabModel by app.model.collectAsState()
    val routerOn by app.routerEnabled.collectAsState()
    val routed by app.routedModel.collectAsState()
    var revision by remember { mutableStateOf(0) }
    val config = remember(revision, tabModel, models) { app.channelConfig(type) }
    val current = if (routerOn) routed ?: app.routerTarget() ?: tabModel else tabModel
    fun store(model: String, profile: AgentRole?) {
        app.saveChannelValues(type, mapOf(ChannelKeys.MODEL to model, ChannelKeys.PROFILE to (profile?.name ?: "")))
        revision++
    }

    val shown = models.firstOrNull { it.key == config.model }
    val name = when {
        config.model.isEmpty() -> tr("Standard (aktives Modell)")
        shown != null -> shown.id + "  ·  " + tr(shown.provider.label)
        else -> config.model.substringAfter(':') + " – " + tr("derzeit nicht verfügbar, solange gilt das Standard-Modell.")
    }
    Row(Modifier.padding(top = 10.dp).widthIn(max = 640.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(listOfNotNull(name, config.profile?.let { tr(it.label) }).joinToString("  ·  "), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            color = if (config.model.isNotEmpty() && shown == null) b.red else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).semantics { contentDescription = "${type.label}-Modell und -Profil" })
        NeutralButton(tr(MATRIX_TAKE_MODEL), Modifier.semantics { contentDescription = MATRIX_TAKE_MODEL }, enabled = current != null) {
            current?.let { store(it.key, app.roleOf(app.activeTab.value)) }
        }
        if (config.model.isNotEmpty() || config.profile != null)
            IconButtonQuiet("×", tr("Auf Standard zurücksetzen"), "${type.label}-Modell zurücksetzen") { store("", null) }
    }
    Text(tr("Oben ein Modell auswählen und hier übernehmen."), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 2.dp))
}

/** Kennung der Statuszeile oben auf der Seite. */
const val CHANNELS_ACTIVE = "Aktive Kanäle"

/** Zeilen der Statuszeile: aktive Kanäle dieser Instanz und – je Klon mit eigenen Kanälen – deren Kanäle (nur Info). */
internal fun activeChannelLines(app: Claudia): List<String> {
    val own = ChannelType.entries.filter { app.channelConfig(it).enabled }.map { it.label }
    val lines = mutableListOf(tr("Diese Instanz") + ": " + if (own.isEmpty()) tr("kein Kanal aktiv") else own.joinToString(", ") + " " + tr("aktiv"))
    app.secureClones.list.value.filter { it.channelTypes().isNotEmpty() }.forEach { c ->
        val names = c.channelTypes().sorted().joinToString(", ") { it.label }
        lines += tr("Klon „{0}“", c.name) + ": " + names + " " + tr(if (c.spec?.paused == true) "pausiert" else "aktiv")
    }
    return lines
}

@Composable
private fun ActiveChannelsLine(app: Claudia) {
    val b = LocalBauhaus.current
    val secure by app.secureClones.list.collectAsState()
    val open by app.channelFocus.collectAsState()
    val lines = remember(secure, open) { activeChannelLines(app) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).semantics { contentDescription = CHANNELS_ACTIVE }) {
        lines.forEachIndexed { i, l -> Text(l, fontSize = 11.sp, fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal, color = if (i == 0) MaterialTheme.colorScheme.onSurface else b.muted) }
    }
}
