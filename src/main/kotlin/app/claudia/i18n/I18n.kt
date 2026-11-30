package app.claudia.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Oberflächensprachen. */
enum class Lang(val code: String, val label: String) {
    DE("de", "Deutsch"), EN("en", "English");

    companion object {
        fun of(code: String?): Lang? = values().firstOrNull { it.code.equals(code?.trim(), true) }
        /** Gespeicherte Wahl, sonst Systemsprache (Deutsch bei `de`, sonst Englisch). */
        fun resolve(saved: String?, system: Locale = Locale.getDefault()): Lang = of(saved) ?: if (system.language == "de") DE else EN
    }
}

/**
 * Übersetzung: deutsche Texte sind die Schlüssel, [EN] enthält die englische Fassung. Platzhalter `{0}`, `{1}` …
 * [lang] ist ein Compose-Zustand – ein Wechsel zeichnet die Oberfläche sofort neu.
 */
object I18n {
    var lang: Lang by mutableStateOf(Lang.DE)

    fun tr(de: String, vararg args: Any?): String {
        val s = if (lang == Lang.EN) EN[de] ?: de else de
        return if (args.isEmpty()) s else args.foldIndexed(s) { i, acc, a -> acc.replace("{$i}", a.toString()) }
    }

    private const val CliNotice = app.claudia.llm.CliBackends.NOTICE

    val EN: Map<String, String> = mapOf(
        // Kopfzeile & Modelle
        "Suche Modelle …" to "Searching models …",
        "Ollama (lokal)" to "Ollama (local)",
        "LM Studio (lokal)" to "LM Studio (local)",
        "Kein Modell gefunden – Ollama/LM Studio starten oder einen Key eintragen" to "No model found – start Ollama/LM Studio or enter a key",
        " · anonym" to " · anonymous",
        " · kostenlos" to " · free",
        "  ohne Werkzeuge" to "  no tools",
        "Keine Modelle erkannt" to "No models detected",
        "Suche …" to "Searching …",
        "↻ Modelle" to "↻ Models",
        "LOKAL" to "LOCAL",
        "CLAUDE CLI (ABO)" to "CLAUDE CLI (SUBSCRIPTION)",
        "Claude CLI (Abo)" to "Claude CLI (subscription)",
        "Claude CLI (Abo): {0}" to "Claude CLI (subscription): {0}",
        CliNotice to "{0} active: tool calls are executed directly by the CLI program {1} – with its own tools, " +
            "configured MCP servers and permissions. CLAUDiA's tools and approval dialogs do not apply.",
        "CLI-PROGRAMME" to "CLI PROGRAMS",
        "✎ Katalog-Quellen bearbeiten" to "✎ Edit catalog sources",
        "✎ CLI-Backends bearbeiten (lokale Programme)" to "✎ Edit CLI backends (local programs)",
        "✎ Global: {0}/{1} Fakten" to "✎ Global: {0}/{1} facts",
        "✎ Projekt: {0}/{1} Fakten" to "✎ Project: {0}/{1} facts",
        "Archiv: {0} Sitzungen (search_history)" to "Archive: {0} sessions (search_history)",
        "GEDÄCHTNIS" to "MEMORY",
        "KATALOG-QUELLEN" to "CATALOG SOURCES",
        "CLI-BACKENDS" to "CLI BACKENDS",
        "GEDÄCHTNIS · GLOBAL" to "MEMORY · GLOBAL",
        "GEDÄCHTNIS · PROJEKT" to "MEMORY · PROJECT",
        "Ein Fakt je Zeile „- …“, höchstens {0} Stichpunkte à {1} Zeichen. Gilt für alle Projekte." to "One fact per line “- …”, at most {0} bullet points of {1} characters. Applies to all projects.",
        "Ein Fakt je Zeile „- …“, höchstens {0} Stichpunkte à {1} Zeichen. Gilt nur für diesen Arbeitsordner." to "One fact per line “- …”, at most {0} bullet points of {1} characters. Applies to this workspace only.",
        "Gedächtnis gespeichert: {0}" to "Memory saved: {0}",
        "Rückgängig" to "Undo",
        "Wiederholen" to "Redo",
        "Kopieren" to "Copy",
        "Einfügen" to "Paste",
        "Kopieren (Auswahl oder alles)" to "Copy (selection or everything)",
        "Ganzer Text kopiert." to "Whole text copied.",
        "Auswahl kopiert." to "Selection copied.",
        "Zwischenablage nicht verfügbar." to "Clipboard not available.",
        "Zwischenablage ist leer." to "Clipboard is empty.",
        "Strg+Z rückgängig · Strg+Y wiederholen · Strg+S speichern · Esc abbrechen" to "Ctrl+Z undo · Ctrl+Y redo · Ctrl+S save · Esc cancel",
        "CLI-Backends gespeichert: {0} aktiv" to "CLI backends saved: {0} active",
        "▲ CLI-Backends" to "▲ CLI backends",
        "▼ CLI-Backends (lokale Programme bearbeiten)" to "▼ CLI backends (edit local programs)",
        "Eine Zeile je Programm: Name | Modelle | Befehl mit {model}, {prompt}, {dir}. # schaltet ab. Nur vorhandene Programme erscheinen." to
            "One line per program: Name | models | command with {model}, {prompt}, {dir}. # disables. Only installed programs appear.",
        "Speichern & neu erkennen" to "Save & re-detect",
        "KOSTENLOS MIT KEY · TOOLS & CODING" to "FREE WITH KEY · TOOLS & CODING",
        "ANONYM · OHNE ANMELDUNG" to "ANONYMOUS · NO SIGN-UP",
        "WEITERE KOSTENLOSE" to "MORE FREE MODELS",
        "OPENROUTER · STANDARD (kostenpflichtig)" to "OPENROUTER · STANDARD (paid)",
        // Gespräch
        "GESPRÄCH" to "CONVERSATION",
        "Persönlicher KI-Coding- & System-Agent – frag etwas zum Arbeitsordner (Strg+Enter sendet)." to
            "Personal AI coding & system agent – ask something about the workspace (Ctrl+Enter sends).",
        "Aufgabe für CLAUDiA … (Strg+Enter sendet)" to "Task for CLAUDiA … (Ctrl+Enter sends)",
        "Senden" to "Send",
        "Stopp" to "Stop",
        "Alles kopieren" to "Copy all",
        "Verlauf löschen" to "Clear history",
        "Nachricht kopieren" to "Copy message",
        "Kopiert" to "Copied",
        "DU" to "YOU",
        "WERKZEUG · {0}" to "TOOL · {0}",
        "ERGEBNIS · {0}" to "RESULT · {0}",
        "DATEI GEÄNDERT" to "FILE CHANGED",
        "FEHLER" to "ERROR",
        "EXTERNER HINWEIS" to "EXTERNAL NOTE",
        "Externer Hinweis: " to "External note: ",
        // Fußbereich
        "Design: {0}" to "Theme: {0}",
        "System" to "System",
        "Hell" to "Light",
        "Dunkel" to "Dark",
        "Palette {0}" to "Palette {0}",
        "Sprache: {0}" to "Language: {0}",
        "Einklappen: " to "Collapse: ",
        "Ausklappen: " to "Expand: ",
        // Karten
        "EXTERNE HINWEISE" to "EXTERNAL NOTES",
        "An CLAUDiA geben" to "Hand to CLAUDiA",
        "Erledigt" to "Done",
        "Externer Hinweis{0}:\n{1}\n\nBitte prüfen und ggf. umsetzen." to "External note{0}:\n{1}\n\nPlease review and apply if appropriate.",
        " zu {0}" to " on {0}",
        "ARBEITSORDNER & GIT" to "WORKSPACE & GIT",
        "Ordner wechseln …" to "Change folder …",
        "Kein Git-Repository gefunden." to "No Git repository found.",
        "{0} geänderte Datei(en)" to "{0} changed file(s)",
        "sauber" to "clean",
        "MCP-SERVER (EXTERN)" to "MCP SERVERS (EXTERNAL)",
        "Keine bekannten MCP-Server." to "No known MCP servers.",
        "verbunden · {0} Werkzeuge" to "connected · {0} tools",
        "Token nötig" to "token required",
        "nicht erreichbar" to "unreachable",
        "Token aus meshchōsei übernehmen" to "Import token from meshchōsei",
        "Token eingeben" to "Enter token",
        "Token für „{0}“" to "Token for “{0}”",
        "Speichern" to "Save",
        "Abbrechen" to "Cancel",
        "CLAUDE CODE ↔ CLAUDiA" to "CLAUDE CODE ↔ CLAUDiA",
        "MCP-SERVER (EINGEHEND)" to "MCP SERVER (INCOMING)",
        "URL kopieren" to "Copy URL",
        "Token kopieren" to "Copy token",
        "Bearer-Token: {0}" to "Bearer token: {0}",
        "Jedes MCP-fähige Programm kann sich verbinden – z. B. Claude Code, Codex, Cursor, eigene Skripte oder andere CLAUDiA-Klone (HTTP, Header Authorization: Bearer <Token>)." to
            "Any MCP-capable program can connect – e.g. Claude Code, Codex, Cursor, your own scripts or other CLAUDiA clones (HTTP, header Authorization: Bearer <token>).",
        "Konfiguration" to "Configuration",
        "JSON-Konfiguration kopieren" to "Copy JSON configuration",
        "{0} in die Zwischenablage kopiert." to "{0} copied to the clipboard.",
        "▲ Katalog-Quellen" to "▲ Catalog sources",
        "▼ Katalog-Quellen (URLs bearbeiten)" to "▼ Catalog sources (edit URLs)",
        "Eine Quelle je Zeile: status <url> oder readme <url> (https:// oder file:///). # schaltet eine Quelle ab." to
            "One source per line: status <url> or readme <url> (https:// or file:///). # disables a source.",
        "Quellen speichern & neu laden" to "Save sources & reload",
        "Katalog-Quellen gespeichert: {0} aktiv" to "Catalog sources saved: {0} active",
        "Katalog-Quellen nicht erreichbar – CLAUDiA nutzt Cache, eigene Endpunkte, Ollama und lokale CLIs." to
            "Catalog sources unreachable – CLAUDiA uses the cache, custom endpoints, Ollama and local CLIs.",
        "MCP-Server aus (Port {0} belegt?)" to "MCP server off (port {0} in use?)",
        "Werkzeuge: {0}" to "Tools: {0}",
        "claude mcp add kopieren" to "Copy claude mcp add",
        ".mcp.json kopieren" to "Copy .mcp.json",
        "Befehl" to "Command",
        "{0} in die Zwischenablage kopiert (enthält das Token)." to "{0} copied to the clipboard (contains the token).",
        "MODELL-ERKENNUNG" to "MODEL DISCOVERY",
        "Kein Modell gefunden. Ollama oder LM Studio starten – oder unten einen kostenlosen Key eintragen." to
            "No model found. Start Ollama or LM Studio – or enter a free key below.",
        "ANBIETER" to "PROVIDERS",
        "Anbieter {0}" to "Provider {0}",
        "anonym" to "anonymous",
        "Key aus: {0}" to "Key from: {0}",
        "Variable: {0}" to "Variable: {0}",
        "Key holen: {0}" to "Get key: {0}",
        "Löschen" to "Delete",
        "▲ Eigener Endpunkt" to "▲ Custom endpoint",
        "▼ Eigener Endpunkt (URL + Key + Modell)" to "▼ Custom endpoint (URL + key + model)",
        "Katalog: awesome-freellm-apis" to "Catalog: awesome-freellm-apis",
        " · Stand {0}" to " · as of {0}",
        " · eingebaut" to " · built-in",
        ". Bearbeitbar in {0}; Keys in config.properties (nur für dich lesbar)." to ". Editable in {0}; keys in config.properties (readable only by you).",
        "Name (optional)" to "Name (optional)",
        "Key (leer = ohne)" to "Key (empty = none)",
        "Modell-ID" to "Model ID",
        "Hinzufügen" to "Add",
        // Instanzen & Netz
        "CLAUDiA-KLONE" to "CLAUDIA CLONES",
        "Diese: {0} · Port {1}" to "This one: {0} · port {1}",
        "Noch kein Klon. Ein weiterer CLAUDiA-Klon nimmt automatisch den nächsten freien Port ({0}) und meldet sich hier per claudia_hello." to
            "No clone yet. Another CLAUDiA clone automatically takes the next free port ({0}) and appears here via claudia_hello.",
        "Port {0} · {1}" to "port {0} · {1}",
        "frei" to "ready",
        "beschäftigt" to "busy",
        "kein Modell" to "no model",
        "lokal" to "local",
        "LAN" to "LAN",
        "Remote" to "remote",
        "CLAUDiA kann freien Schwestern mit delegate_task Teilaufträge geben." to "CLAUDiA can hand subtasks to free sisters with delegate_task.",
        "Im LAN erreichbar" to "Reachable in the LAN",
        "Nur lokal (127.0.0.1)" to "Local only (127.0.0.1)",
        "LAN-Adresse: {0}" to "LAN address: {0}",
        "Eigenen Token kopieren" to "Copy own token",
        "Token kopiert." to "Token copied.",
        "Team-Secret" to "Team secret",
        "Team-Secret (gleich auf allen Rechnern, mind. 8 Zeichen)" to "Team secret (same on all machines, min. 8 characters)",
        "Team-Secret gesetzt" to "Team secret set",
        "Entfernen" to "Remove",
        "Im LAN gefunden" to "Found in the LAN",
        "Team ✓" to "team ✓",
        "Token dieser Instanz" to "Token of this instance",
        "Koppeln" to "Pair",
        "Remote-Klon (IP : Port) hinzufügen" to "Add remote clone (IP : port)",
        "IP-Adresse oder Domain" to "IP address or domain",
        "Port" to "Port",
        "Bearer-Token" to "Bearer token",
        "Testen" to "Test",
        "OK: {0} · {1} · {2}" to "OK: {0} · {1} · {2}",
        "Fehler: {0}" to "Error: {0}",
        "Unverschlüsselt (HTTP): übers Internet nur per VPN/SSH-Tunnel oder als https://-Adresse hinter einem TLS-Proxy." to
            "Unencrypted (HTTP): over the internet only via VPN/SSH tunnel or as an https:// address behind a TLS proxy.",
        // Freigabe-Dialog
        "⚠ Kritische Aktion bestätigen" to "⚠ Confirm critical action",
        "Aktion bestätigen" to "Confirm action",
        "Werkzeug: {0}" to "Tool: {0}",
        "Für diese Aufgabe erlauben" to "Allow for this task",
        "Erlauben" to "Allow",
        "Ablehnen" to "Deny",
        "Befehle: {0}" to "Commands: {0}",
        "MCP: {0}" to "MCP: {0}",
        "Dateien in: {0}" to "Files in: {0}",
        "Befehl ausführen" to "Run command",
        "Sensible Datei lesen: {0}" to "Read sensitive file: {0}",
        "Der Pfad sieht nach Schlüssel, Token oder Zugangsdaten aus." to "The path looks like a key, token or credentials.",
        "Außerhalb des Arbeitsordners lesen: {0}" to "Read outside the workspace: {0}",
        "MCP-Werkzeug aufrufen: {0} → {1}" to "Call MCP tool: {0} → {1}",
        "Python-Auswertung ohne Sandbox ausführen (bubblewrap fehlt – „sudo apt install bubblewrap“)" to
            "Run Python analysis without sandbox (bubblewrap missing – “sudo apt install bubblewrap”)",
        "Neue Datei anlegen: {0}" to "Create new file: {0}",
        "Datei überschreiben: {0}" to "Overwrite file: {0}",
        "Datei ändern: {0}" to "Edit file: {0}",
        // Start-Hinweis
        "Willkommen bei CLAUDiA {0}" to "Welcome to CLAUDiA {0}",
        "Verstanden – CLAUDiA starten" to "Understood – start CLAUDiA",
        "Beenden" to "Quit",
        "Nutzung auf eigene Verantwortung. CLAUDiA ist ein experimenteller KI-Agent: KI-Ausgaben können falsch sein – bitte kritisch prüfen. " +
            "System- und Shell-Befehle sowie Dateiänderungen nur nach eigener Prüfung freigeben. Keine Gewährleistung." to
            "Use at your own risk. CLAUDiA is an experimental AI agent: AI output can be wrong – please review it critically. " +
            "Only approve system and shell commands and file changes after checking them yourself. No warranty.",
        "Arbeitsordner wählen" to "Choose workspace",
        // Systemhinweise im Gespräch
        "Arbeitsordner: {0}" to "Workspace: {0}",
        "Neues Gespräch" to "New conversation",
        "Abgebrochen." to "Cancelled.",
        "Kein Modell verfügbar – Ollama/LM Studio starten oder einen Key eintragen." to "No model available – start Ollama/LM Studio or enter a key.",
        "Kein LLM gefunden – Ollama oder LM Studio starten oder einen kostenlosen Key eintragen (rechte Leiste: MODELL-ERKENNUNG)." to
            "No LLM found – start Ollama or LM Studio or enter a free key (right sidebar: MODEL DISCOVERY).",
        "Modell bereit: {0} ({1} erkannt)" to "Model ready: {0} ({1} detected)",
        "Free-LLM-Katalog aktualisiert: {0} nutzbare Anbieter" to "Free LLM catalog updated: {0} usable providers",
        "MCP-Server nicht gestartet (Ports {0} belegt?): {1}" to "MCP server not started (ports {0} in use?): {1}",
        "MCP-Server auf Port {0} (Port {1} belegt – weiterer CLAUDiA-Klon läuft)" to "MCP server on port {0} (port {1} in use – another CLAUDiA clone is running)",
        "MCP-Server „{0}“ braucht ein Token (rechte Leiste: MCP-SERVER)." to "MCP server “{0}” needs a token (right sidebar: MCP SERVERS).",
        "Eigener Endpunkt „{0}“ ({1}, Modell {2}) hinzugefügt" to "Custom endpoint “{0}” ({1}, model {2}) added",
        "Klon {0} verbunden ({1})" to "Clone {0} connected ({1})",
        "Klon {0} nicht mehr erreichbar" to "Clone {0} no longer reachable",
        "Teilauftrag {0} von Klon {1} übernommen" to "Took over subtask {0} from clone {1}",
        "Für diese Aufgabe erlaubt: {0}" to "Allowed for this task: {0}",
        "geändert: {0}" to "changed: {0}",
        "Hintergrundjob #{0} {1}: {2} – {3}" to "Background job #{0} {1}: {2} – {3}",
        "fertig" to "finished",
        "fehlgeschlagen" to "failed",
        "abgebrochen" to "cancelled",
        "HTTP 429 (Rate-Limit) bei {0} – versuche {1}" to "HTTP 429 (rate limit) on {0} – trying {1}",
        "Fehler bei {0} – versuche {1}" to "Error on {0} – trying {1}",
        "Weiter mit {0} (statt {1})." to "Continuing with {0} (instead of {1}).",
        "Alle kostenlosen Modelle im Rate-Limit – warte {0} s und versuche {1} erneut." to "All free models rate-limited – waiting {0} s and retrying {1}.",
        "{0} unterstützt keine Werkzeuge – Anfrage ohne Werkzeuge wiederholt." to "{0} does not support tools – request repeated without tools.",
        "LAN-Modus an: erreichbar unter {0} (Bearer-Token nötig)" to "LAN mode on: reachable at {0} (bearer token required)",
        "LAN-Modus aus: MCP-Server nur noch lokal (127.0.0.1)" to "LAN mode off: MCP server local only (127.0.0.1)",
        "CLAUDiA im LAN gefunden: {0} ({1}){2}" to "CLAUDiA found in the LAN: {0} ({1}){2}",
        " – gleiches Team, automatisch gekoppelt" to " – same team, paired automatically",
        "Remote-Klon {0} hinzugefügt" to "Remote clone {0} added",
        "Remote-Klon {0} entfernt" to "Remote clone {0} removed",
        // Modell-Erkennung (Hinweise)
        "Ollama: {0} Modell(e)" to "Ollama: {0} model(s)",
        "Ollama nicht erreichbar" to "Ollama unreachable",
        "LM Studio: {0} Modell(e)" to "LM Studio: {0} model(s)",
        "LM Studio nicht erreichbar" to "LM Studio unreachable",
        "OpenRouter: {0} kostenlose + {1} Standard-Modelle" to "OpenRouter: {0} free + {1} standard models",
        "OpenRouter nicht erreichbar" to "OpenRouter unreachable",
        "{0} ({1}): nicht erreichbar" to "{0} ({1}): unreachable",
        "{0} ({1}): {2} Modell(e)" to "{0} ({1}): {2} model(s)",
        "Ohne Key: {0} weitere kostenlose Anbieter – Key unter ANBIETER eintragen oder als Umgebungsvariable setzen" to
            "Without key: {0} more free providers – enter a key under PROVIDERS or set an environment variable",
        "Umgebung {0}" to "environment {0}",
        "Konfiguration" to "configuration",
        "Shell {0}" to "shell {0}",
        "gefunden" to "found",
        // Externe MCP-Server per URL & Token
        "Name: nur Kleinbuchstaben, Ziffern, - und _ (höchstens 32 Zeichen)" to "Name: lowercase letters, digits, - and _ only (max. 32 characters)",
        "Ungültige URL" to "Invalid URL",
        "URL muss mit http:// oder https:// beginnen" to "URL must start with http:// or https://",
        "URL ohne Host" to "URL without host",
        "Zugangsdaten gehören ins Token-Feld, nicht in die URL" to "Credentials belong in the token field, not in the URL",
        "MCP-Server einbinden: {0} → {1}" to "Add MCP server: {0} → {1}",
        "Token: {0}" to "Token: {0}",
        "keins" to "none",
        "Ersetzt bisherige Adresse: {0}" to "Replaces previous address: {0}",
        "Wird in ~/.config/claudia/config.properties gespeichert." to "Saved in ~/.config/claudia/config.properties.",
        "Bearbeiten" to "Edit",
        "Standardadresse wiederherstellen" to "Restore default address",
        "+ MCP-Server (URL & Token)" to "+ MCP server (URL & token)",
        "MCP-Server „{0}“ ändern" to "Edit MCP server “{0}”",
        "MCP-Server hinzufügen" to "Add MCP server",
        "Name" to "Name",
        "URL" to "URL",
        "leer = bisheriges behalten" to "empty = keep current",
        "optional" to "optional",
        "Token fehlt oder falsch" to "Token missing or wrong",
        "Teste…" to "Testing…",
    )
}

/** Kurzform für die Oberfläche. */
fun tr(de: String, vararg args: Any?): String = I18n.tr(de, *args)
