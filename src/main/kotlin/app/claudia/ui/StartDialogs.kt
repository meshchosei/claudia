package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.ChatSession
import app.claudia.Claudia
import app.claudia.i18n.tr

// Freigabe-, Starter- und Start-Hinweis-Dialoge.

// ------------------------------------------------------------------ Freigabe-Dialog

const val CONFIRM_BUTTONS = "Freigabe-Knöpfe"
const val CONFIRM_ALLOW = "Erlauben"

@Composable
internal fun ConfirmDialog(app: Claudia, tab: ChatSession) {
    val b = LocalBauhaus.current
    val p by tab.pending.collectAsState()
    val (req, _) = p ?: return
    BauhausDialog(onDismissRequest = {}, shape = Square, color = if (req.critical) b.red else b.accent, maxWidth = 720.dp,
        title = { Text(if (req.critical) tr("⚠ Kritische Aktion bestätigen") else tr("Aktion bestätigen")) },
        text = {
            Column {
                Text(tr(req.summary), fontWeight = FontWeight.Bold)
                Text(tr("Werkzeug: {0}", req.tool), fontSize = 12.sp, color = b.muted)
                if (req.detail.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(req.detail.take(6000), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp))
                    }
                }
            }
        },
        // Alle Knöpfe in EINER Zeile über die volle Breite: die Karte „Für diese Aufgabe erlauben“ nimmt mit weight(1f) nur
        // den Restplatz – lange Befehle kürzen sich dort, statt „Erlauben“ aus dem Dialog zu schieben
        confirmButton = {
            Row(Modifier.fillMaxWidth().semantics { contentDescription = CONFIRM_BUTTONS }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CalmButton(tr("Ablehnen")) { app.answer(false, session = tab) }
                if (req.grantable) OutlinedButton(onClick = { app.answer(true, forTask = true, session = tab) }, shape = CALM_SHAPE, border = androidx.compose.foundation.BorderStroke(1.dp, b.line), modifier = Modifier.weight(1f)) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(tr("Für diese Aufgabe erlauben"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(req.grantLabel(), fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                else Spacer(Modifier.weight(1f))
                CalmButton(tr("Erlauben"), if (req.critical) b.red else b.blue, Modifier.semantics { contentDescription = CONFIRM_ALLOW }, strong = true) { app.answer(true) }
            }
        })
}

// ------------------------------------------------------------------ Start-Hinweis (erster Start je Version)

const val STARTER_DIALOG = "Starter-Setup"
const val STARTER_APPLY = "Freie Quellen & Starter-Setup laden"
const val STARTER_SELF = "Selbst einrichten"

/** Einmaliger Einrichtungs-Dialog nach dem ersten Start ohne Online-Keys („Nicht nackt starten“). */
@Composable
fun StarterDialog(app: Claudia) {
    val b = LocalBauhaus.current
    BauhausDialog(onDismissRequest = {}, color = b.green, maxWidth = 620.dp, modifier = Modifier.width(600.dp).semantics { contentDescription = STARTER_DIALOG },
        title = { Text(tr("EINRICHTEN – NICHT NACKT STARTEN")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("Frisch installiert kennt CLAUDiA zunächst nur lokale LLMs (Ollama, LM Studio) – noch kein Online-Anbieter hat einen Key."), fontSize = 13.sp)
                Text(tr("Mit einem Klick aktivierst du eine kuratierte Grundkonfiguration:"), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                listOf("freie Katalog-Quellen und anonyme Anbieter (ohne Key sofort nutzbar)", "bekannte Platzhalter-, Test- und Nicht-Chat-Modelle automatisch ausgeschlossen",
                    "lokale Ollama-, LM-Studio- und CLI-Erkennung aktiv", "nützliche /befehle: /review, /status, /git-summary, /explain, /tests, /fix").forEach { p ->
                    Row { Box(Modifier.padding(top = 6.dp).size(6.dp).background(b.green)); Spacer(Modifier.width(10.dp)); Text(tr(p), fontSize = 13.sp) }
                }
                Text(tr("Keys trägst du später unter Einstellungen → Modelle & Katalog ein. Dieselbe Konfiguration gibt es als claudia-starter-config.zip zum Importieren."),
                    fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { CalmButton(tr(STARTER_APPLY), b.green, Modifier.semantics { contentDescription = STARTER_APPLY }, strong = true) { app.applyStarter() } },
        dismissButton = { CalmButton(tr(STARTER_SELF), null, Modifier.semantics { contentDescription = STARTER_SELF }) { app.declineStarter() } })
}

const val DISCLAIMER_ACCEPT = "Starten"
const val DISCLAIMER_CARD = "Start-Hinweis"
const val DISCLAIMER_CLOSE = "Hinweis schließen"

/** Was CLAUDiA tun kann – und worauf du achtest (Erststart-Splash, „Über“ → „Disclaimer erneut anzeigen“). */
val DISCLAIMER_POINTS = listOf(
    "CLAUDiA kann auf deinen Wunsch Shell-Befehle ausführen, Dateien anlegen und ändern und sich mit lokalen oder entfernten Klonen sowie mit KI-APIs von Drittanbietern verbinden.",
    "Lege vorher Backups wichtiger Daten an.",
    "Prüfe kritische Befehle und Änderungen sorgfältig, bevor du sie freigibst.",
    "Gib gebaute Klon-Pakete und ihre Schlüssel nie an Dritte weiter.",
    "Beachte die Nutzungsbedingungen der eingebundenen KI-Anbieter.",
)

/**
 * Inhalt des Start-Hinweises: Signet, „CLAUDiA v…“, Banner, Disclaimer und die Punkte zur Eigenverantwortung (DE/EN).
 * [onAccept] = „Verstanden & starten“ (Erststart); sonst nur „Schließen“ ([onClose]).
 */
@Composable
fun DisclaimerContent(onAccept: (() -> Unit)?, onQuit: (() -> Unit)?, onClose: (() -> Unit)? = null) {
    val b = LocalBauhaus.current
    BauhausCard(tr(DISCLAIMER_TITLE), b.red, Modifier.widthIn(max = 760.dp).semantics { contentDescription = DISCLAIMER_CARD }, barKey = DISCLAIMER_TITLE,
        contentPadding = 0.dp, titleColor = b.red) {
        // ASCII-Banner über die volle Dialogbreite auf einer einheitlichen dunklen Fläche, darunter ein feiner Trennstrich
        Box(Modifier.fillMaxWidth().semantics { contentDescription = DISCLAIMER_BAND }.background(BANNER_BAND).padding(vertical = 12.dp)
            .horizontalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Text(app.claudia.Banner.TEXT.trimEnd('\n'), fontFamily = FontFamily.Monospace, fontSize = 8.5.sp, lineHeight = 10.5.sp,
                softWrap = false, maxLines = 8, color = BANNER_INK, modifier = Modifier.padding(horizontal = 16.dp).semantics { contentDescription = DISCLAIMER_BANNER })
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line).semantics { contentDescription = DISCLAIMER_RULE })
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            // Signet, „CLAUDiA“ und – etwas kleiner – die Version nebeneinander, mittig
            Column(Modifier.fillMaxWidth().semantics { contentDescription = DISCLAIMER_BRAND }, horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = false) { contentDescription = DISCLAIMER_BRAND_ROW }) {
                    SignetMark(34.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("CLAUDiA", fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = 1.5.sp)
                    Spacer(Modifier.width(8.dp))
                    Text("v${app.claudia.AppVersion.NAME}", fontSize = 13.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(tr("Persönliche KI-Coding- & System-Schwester für Linux"), fontSize = 12.sp, color = b.muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.semantics { contentDescription = DISCLAIMER_STRIPES }) {
                    listOf(b.red, b.yellow, b.blue).forEach { c -> Box(Modifier.size(width = 22.dp, height = 4.dp).background(c)) }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(tr(app.claudia.Banner.DISCLAIMER), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            DISCLAIMER_POINTS.forEach { p ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Box(Modifier.padding(top = 6.dp).size(6.dp).background(b.red)); Spacer(Modifier.width(10.dp))
                    Text(tr(p), fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            var showPrivacy by remember { mutableStateOf(false) }
            if (showPrivacy) PrivacyDialog { showPrivacy = false }
            QuietInfoLine(tr("Datenschutz: keine Telemetrie · Cloud-Modelle senden Daten"), DISCLAIMER_PRIVACY) { showPrivacy = true }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                onQuit?.let { DisclaimerButton(tr("Beenden"), b.red, DISCLAIMER_QUIT, strong = false, onClick = it) }
                Spacer(Modifier.weight(1f))
                onClose?.let { NeutralButton(tr("Schließen"), Modifier.semantics { contentDescription = DISCLAIMER_CLOSE }, onClick = it) }
                onAccept?.let { PrimaryButton(tr(DISCLAIMER_ACCEPT), Modifier.semantics { contentDescription = DISCLAIMER_ACCEPT_ID }, onClick = it) }
            }
        }
    }
}

/** Dunkles Band hinter dem ASCII-Banner (in beiden Designs gleich) und seine helle Schrift. */
val BANNER_BAND = Color(0xFF1E1E1C)
val BANNER_INK = Color(0xFFECE8DE)
const val DISCLAIMER_BAND = "Banner-Band"
const val DISCLAIMER_RULE = "Banner-Trennstrich"
const val DISCLAIMER_BRAND_ROW = "Signet-Reihe"

const val DISCLAIMER_TITLE = "HINWEIS & EIGENVERANTWORTUNG"
const val DISCLAIMER_BRAND = "Start-Hinweis Branding"
const val DISCLAIMER_BANNER = "Start-Hinweis Banner"
const val DISCLAIMER_STRIPES = "Bauhaus-Striche"
const val DISCLAIMER_QUIT = "Hinweis: Beenden"
const val DISCLAIMER_ACCEPT_ID = "Hinweis: Starten"

/** Knopf des Start-Hinweises – der einheitliche [CalmButton]. */
@Composable
private fun DisclaimerButton(text: String, color: Color, desc: String, strong: Boolean, onClick: () -> Unit) =
    CalmButton(text, if (strong) color else null, Modifier.semantics { contentDescription = desc }, strong = strong, onClick = onClick)

/**
 * Einmaliger Erststart-Splash (eigenes ruhiges Fenster vor dem Hauptfenster, siehe Main.kt): erst „Verstanden & starten“
 * schließt den Start ab und merkt sich das (`disclaimer_accepted_version`).
 */
@Composable
fun StartDisclaimer(onAccept: () -> Unit, onQuit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(24.dp),
        contentAlignment = Alignment.Center) {
        DisclaimerContent(onAccept = onAccept, onQuit = onQuit)
    }
}

/** „Über“ → „Disclaimer erneut anzeigen“: derselbe Hinweis, nur zum Lesen. */
@Composable
fun DisclaimerDialog(onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.heightIn(max = 760.dp).verticalScroll(rememberScrollState())) { DisclaimerContent(onAccept = null, onQuit = null, onClose = onClose) }
    }
}
