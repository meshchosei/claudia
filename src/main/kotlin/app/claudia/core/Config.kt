package app.claudia.core

import java.io.File
import java.security.SecureRandom
import java.util.Properties

/**
 * Einstellungen in `~/.config/claudia/config.properties` – bewusst wenige: Design, zuletzt gewähltes Modell,
 * Arbeitsordner, MCP-Token, optional OpenRouter-Key. Die Datei bekommt Rechte 0600.
 */
/** Schlüssel des Erststart-Merkers in `config.properties`. */
const val DISCLAIMER_VERSION_KEY = "disclaimer_accepted_version"

class Config(val dir: File = defaultDir()) {
    private val file = File(dir, "config.properties")
    private val p = Properties().apply { runCatching { file.inputStream().use { load(it) } } }

    operator fun get(key: String): String? = p.getProperty(key)?.takeIf { it.isNotEmpty() }
    operator fun set(key: String, value: String?) = update(mapOf(key to value))

    /** Stimmt die Datei mit dem Speicherstand überein? Nach einem Schreibfehler nicht mehr – dann gilt der Speicherstand. */
    private var synced = true
    private var sealed = false

    /** Ab jetzt nichts mehr schreiben (Selbstbereinigung): sonst entstünde die gelöschte Datei aus dem Speicher neu. */
    @Synchronized fun seal() { sealed = true }

    /**
     * Mehrere Werte in einem Schreibvorgang setzen (null = löschen). Vorher wird die Datei neu gelesen: eine zweite Instanz
     * mit demselben Verzeichnis kann inzwischen geschrieben haben und darf nicht mit altem Stand überschrieben werden.
     */
    @Synchronized fun update(changes: Map<String, String?>) {
        if (sealed) return
        if (synced) runCatching { Properties().apply { file.inputStream().use { load(it) } } }
            .onSuccess { disk -> p.putAll(disk); p.keys.retainAll(disk.keys) }
        changes.forEach { (key, value) -> if (value == null) p.remove(key) else p.setProperty(key, value) }
        synced = runCatching { save() }.isSuccess
    }

    /**
     * Speichern ohne Zeitfenster mit lesbaren Keys: temporäre Datei zuerst auf 0600 (nur Eigentümer), dann schreiben und atomar
     * umbenennen. Ohne POSIX-Rechte (Windows) wie bisher über setReadable/setWritable.
     */
    @Synchronized private fun save() {
        dir.mkdirs()
        val tmp = File(dir, "config.properties.tmp")
        tmp.delete()
        val perms = java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
        runCatching { java.nio.file.Files.createFile(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(perms)) }
            .onFailure { tmp.createNewFile() }
        tmp.setReadable(false, false); tmp.setReadable(true, true); tmp.setWritable(false, false); tmp.setWritable(true, true)
        tmp.outputStream().use { p.store(it, "CLAUDiA") }
        runCatching { java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE) }
            .onFailure { java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
    }

    /** Alle gespeicherten Einträge (für Setup-Export). */
    fun all(): Map<String, String> = p.stringPropertyNames().associateWith { p.getProperty(it) }.filterValues { it.isNotEmpty() }

    var theme: String get() = this["theme"] ?: "SYSTEM"; set(v) { this["theme"] = v }
    var lastModel: String? get() = this["last_model"]; set(v) { this["last_model"] = v }
    var workspace: String? get() = this["workspace"]; set(v) { this["workspace"] = v }
    /** Start-Hinweis irgendwann bestätigt (auch in einer älteren Version) – Wert = Version beim Bestätigen, nur zur Info. */
    var disclaimerAccepted: Boolean
        get() = this["disclaimer_accepted"] != null || this[DISCLAIMER_VERSION_KEY] != null
        set(v) { this["disclaimer_accepted"] = if (v) app.claudia.AppVersion.NAME else null; this[DISCLAIMER_VERSION_KEY] = if (v) app.claudia.AppVersion.NAME else null }
    /**
     * Erststart-Splash bestätigt (`disclaimer_accepted_version`). Fehlt der Eintrag, erscheint beim Start einmalig
     * das Hinweis-Fenster – auch für Nutzer, die den älteren Start-Hinweis schon kannten.
     */
    val splashAccepted: Boolean get() = this[DISCLAIMER_VERSION_KEY] != null
    val disclaimerAcceptedVersion: String? get() = this[DISCLAIMER_VERSION_KEY]
    /** Farbpalette (BAUHAUS, TACTICAL, NORDIC, STEALTH). */
    var palette: String get() = this["palette"] ?: "BAUHAUS"; set(v) { this["palette"] = v }
    /** Deckkraft des Hintergrundbilds `background.png` in Prozent (10–100, Standard 70). */
    var backgroundOpacity: Int
        get() = (this["background_opacity"]?.toIntOrNull() ?: 70).coerceIn(10, 100)
        set(v) { this["background_opacity"] = v.coerceIn(10, 100).toString() }
    /**
     * Hintergrundbild: Pfad eines eigenen Bilds, [BACKGROUND_STANDARD] (mitgeliefert) oder [BACKGROUND_OFF]; null = nie
     * gewählt → `background.png` im Konfigurationsordner, sonst das mitgelieferte.
     */
    var backgroundImage: String? get() = this[BACKGROUND_KEY]; set(v) { this[BACKGROUND_KEY] = v }
    /** Ausrichtung des Hintergrundbilds (Standard unten links). */
    var backgroundPosition: BackdropPosition
        get() = BackdropPosition.of(this["background_position"])
        set(v) { this["background_position"] = v.name }
    /** Größe des Hintergrundbilds in Prozent (25–150, Standard 100), bezogen auf ein Fenster von 1920 × 1080. */
    var backgroundScale: Int
        get() = (this["background_scale"]?.toIntOrNull() ?: 100).coerceIn(25, 150)
        set(v) { this["background_scale"] = v.coerceIn(25, 150).toString() }
    /** Hintergrundbild nur im Hauptfenster zeigen, nicht in den Einzel-Fenstern (Standard aus). */
    var backgroundMainOnly: Boolean get() = this["background_main_only"] == "true"; set(v) { this["background_main_only"] = v.toString() }
    /** Dateibaum im Code-Inspektor eingeklappt (Standard aufgeklappt). */
    var codeTreeCollapsed: Boolean get() = this["code_tree_collapsed"] == "true"; set(v) { this["code_tree_collapsed"] = v.toString() }
    /** Selbst gezogene Breite des Dateibaums in dp; null = Standard. */
    var codeTreeWidth: Float?
        get() = this["code_tree_width"]?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0 }
        set(v) { this["code_tree_width"] = v?.toString() }
    /** Anteil des Gesprächs neben dem angedockten Code-Inspektor (0,2–0,7); null = Standard 1/3. */
    var codeChatShare: Float?
        get() = this["code_chat_share"]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0.2f, 0.7f)
        set(v) { this["code_chat_share"] = v?.coerceIn(0.2f, 0.7f)?.toString() }
    /** Oberflächensprache (`de`/`en`); null = noch nie gewählt → Systemsprache. */
    var language: String? get() = this["language"]; set(v) { this["language"] = v }
    /** MCP-Server im LAN erreichbar (0.0.0.0) statt nur 127.0.0.1. */
    var lanMode: Boolean get() = this["mcp_bind"] == "lan"; set(v) { this["mcp_bind"] = if (v) "lan" else "local" }
    /** Eigener (eingehender) MCP-Server eingeschaltet (`mcp.server.enabled`, Standard an). */
    var mcpServerEnabled: Boolean get() = this["mcp.server.enabled"] != "false"; set(v) { this["mcp.server.enabled"] = v.toString() }
    /** Gemeinsames LAN-Team-Secret (gleich auf allen Rechnern → automatische Kopplung). */
    var teamSecret: String? get() = this["team_secret"]; set(v) { this["team_secret"] = v?.takeIf { it.isNotBlank() } }

    /** freellmapi-Gateway (Standard 127.0.0.1:3001) bei der Modellsuche abfragen. */
    var freeLlmApi: Boolean get() = this["freellmapi"] == "on"; set(v) { this["freellmapi"] = if (v) "on" else null }
    /** Hat das freellmapi-Gateway schon einmal geantwortet? Dann meldet auch der Start-Scan, wenn es ausfällt. */
    var freeLlmApiSeen: Boolean get() = this["freellmapi_seen"] == "on"; set(v) { this["freellmapi_seen"] = if (v) "on" else null }
    /** Optionales Token des freellmapi-Gateways (`freellmapi-…`); Datei hat Rechte 0600. */
    var freeLlmApiKey: String? get() = this["freellmapi_key"]; set(v) { this["freellmapi_key"] = v?.trim()?.takeIf { it.isNotEmpty() } }
    /** Adresse des freellmapi-Gateways (Standard `http://127.0.0.1:3001/v1`; z. B. auch `http://192.168.178.x:3001/v1`). */
    var freeLlmApiUrl: String
        get() = this["freellmapi_url"] ?: app.claudia.llm.Provider.FREELLMAPI_DEFAULT_URL
        set(v) { this["freellmapi_url"] = v.takeIf { it != app.claudia.llm.Provider.FREELLMAPI_DEFAULT_URL } }

    /** Selbst angepinnte OpenRouter-Modell-IDs (kommagetrennt in `openrouter_pinned`), z. B. `openai/gpt-4.1-mini`. */
    var openRouterPinned: List<String>
        get() = this["openrouter_pinned"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        set(v) { this["openrouter_pinned"] = v.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",").ifEmpty { null } }

    /** Intervall des Modell-Erreichbarkeits-Checks in Tagen (0 = Aus, 7, 14, 30 = Standard). */
    var healthIntervalDays: Int
        get() = this["health_interval_days"]?.toIntOrNull()?.takeIf { it in app.claudia.llm.ModelHealth.INTERVALS } ?: app.claudia.llm.ModelHealth.DEFAULT_INTERVAL
        set(v) { this["health_interval_days"] = v.toString() }

    /** „Im Nutzerverzeichnis automatisch erlauben“ (Standard an): Schreiben/Befehle im Arbeitsordner und unter ~ ohne Dialog. */
    /**
     * Freie Online-Quellen (anonyme Anbieter wie LLM7, OVHcloud, Kilo Code und der Live-Katalog) nutzen? `off` = nackter
     * Start: nur lokale LLMs und Anbieter mit eigenem Key. Ein frischer Erststart setzt `off`; „Freie Quellen & Starter-Setup
     * laden“ oder der Schalter in Einstellungen → Modelle & Katalog setzt `on`. Fehlt der Eintrag (ältere Installationen),
     * bleibt das bisherige Verhalten (an).
     */
    var onlineSources: Boolean
        get() = this["online_sources"] != "off"
        set(v) { this["online_sources"] = if (v) "on" else "off" }
    /** Wurde `online_sources` je festgelegt? (Erststart setzt ihn einmalig auf `off`.) */
    val onlineSourcesDecided: Boolean get() = this["online_sources"] != null

    /** Höchstzahl der Werkzeug-Schritte je Auftrag (Einstellungen → Sicherheit), Standard 80. */
    var maxToolSteps: Int
        get() = this["max_tool_steps"]?.toIntOrNull()?.coerceIn(5, 500) ?: app.claudia.agent.AgentLoop.DEFAULT_MAX_STEPS
        set(v) { this["max_tool_steps"] = v.coerceIn(5, 500).toString() }
    var autoAllowHome: Boolean get() = this["auto_allow_home"] != "off"; set(v) { this["auto_allow_home"] = if (v) null else "off" }

    /** Bearer-Token des eigenen MCP-Servers (beim ersten Zugriff zufällig erzeugt). */
    val mcpToken: String get() = this["mcp_token"]?.takeIf { it.length >= 32 } ?: newToken().also { this["mcp_token"] = it }

    /**
     * Externe MCP-Server (Name → URL, Token): `mcp.server.<name>.url` / `mcp.server.<name>.token`. Ältere Einträge
     * `mcp.<name>.url` / `mcp.<name>.token` werden weiter gelesen; das neue Schema hat Vorrang. Ein Eintrag mit dem Namen
     * Alle Einträge sind gleichwertig und löschbar (meshchosei ist nur eine einmalige Erststart-Vorlage).
     */
    fun externalServers(): List<Pair<String, Pair<String, String?>>> {
        val names = p.stringPropertyNames().filter { it.startsWith("mcp.") && it.endsWith(".url") }
            .map { it.removePrefix("mcp.").removeSuffix(".url").removePrefix("server.") }
            .filter { isValidServerName(it) }.toSortedSet()
        return names.mapNotNull { n -> serverUrl(n)?.let { n to (it to serverToken(n)) } }
    }
    fun serverUrl(name: String): String? = this["mcp.server.$name.url"] ?: this["mcp.$name.url"]
    fun serverToken(name: String): String? = this["mcp.server.$name.token"] ?: this["mcp.$name.token"]

    /** Token setzen (null/leer = entfernen); alte `mcp.<name>.token`-Einträge werden dabei aufgeräumt. */
    fun setServerToken(name: String, token: String?) {
        require(isValidServerName(name)) { "Ungültiger Servername „$name“" }
        if (this["mcp.$name.token"] != null) this["mcp.$name.token"] = null
        this["mcp.server.$name.token"] = token?.trim()?.takeIf { it.isNotEmpty() }
    }
    fun setServerUrl(name: String, url: String) {
        require(isValidServerName(name)) { "Ungültiger Servername „$name“" }
        if (this["mcp.$name.url"] != null) this["mcp.$name.url"] = null
        this["mcp.server.$name.url"] = url.trim()
    }
    /** Externer Server aktiv? Pausierte Einträge (`mcp.server.<name>.enabled=false`) behalten URL und Token. */
    fun serverEnabled(name: String): Boolean = this["mcp.server.$name.enabled"] != "false"
    fun setServerEnabled(name: String, on: Boolean) {
        require(isValidServerName(name)) { "Ungültiger Servername „$name“" }
        this["mcp.server.$name.enabled"] = if (on) null else "false"
    }
    /** Server samt Token dauerhaft speichern (neues Schema). */
    fun setServer(name: String, url: String, token: String?) { setServerUrl(name, url); setServerToken(name, token) }
    /** Eintrag entfernen (beide Schemata) – dauerhaft, auch für die frühere Vorlage meshchosei. */
    fun removeServer(name: String) {
        listOf("mcp.server.$name.url", "mcp.server.$name.token", "mcp.$name.url", "mcp.$name.token", "mcp.server.$name.enabled").forEach { if (this[it] != null) this[it] = null }
    }

    companion object {
        const val BACKGROUND_KEY = "background_image"
        const val BACKGROUND_STANDARD = "standard"
        const val BACKGROUND_OFF = "off"
        /** Eigener Konfigurationsordner (`--config-dir`, Systemeigenschaft [DIR_PROPERTY]) bzw. `~/.config/claudia`. */
        const val DIR_PROPERTY = "claudia.config.dir"
        fun defaultDir(): File = System.getProperty(DIR_PROPERTY)?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File(System.getProperty("user.home"), ".config/claudia")
        /** Servername für Konfiguration und Werkzeuge: Kleinbuchstaben, Ziffern, `-` und `_`, 1–32 Zeichen. */
        fun isValidServerName(n: String): Boolean = Regex("^[a-z0-9][a-z0-9_-]{0,31}$").matches(n)

        /** MCP-URL prüfen: http(s) mit Host; null = gültig, sonst Fehlertext. */
        fun checkServerUrl(url: String): String? {
            val u = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return "Ungültige URL"
            if (u.scheme?.lowercase() !in setOf("http", "https")) return "URL muss mit http:// oder https:// beginnen"
            if (u.host.isNullOrBlank()) return "URL ohne Host"
            if (!u.userInfo.isNullOrEmpty()) return "Zugangsdaten gehören ins Token-Feld, nicht in die URL"
            return null
        }

        fun newToken(): String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
