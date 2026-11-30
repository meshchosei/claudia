package app.claudia.core

import java.io.File
import java.security.SecureRandom
import java.util.Properties

/**
 * Einstellungen in `~/.config/claudia/config.properties` – bewusst wenige: Design, zuletzt gewähltes Modell,
 * Arbeitsordner, MCP-Token, optional OpenRouter-Key. Die Datei bekommt Rechte 0600.
 */
class Config(val dir: File = File(System.getProperty("user.home"), ".config/claudia")) {
    private val file = File(dir, "config.properties")
    private val p = Properties().apply { runCatching { file.inputStream().use { load(it) } } }

    operator fun get(key: String): String? = p.getProperty(key)?.takeIf { it.isNotEmpty() }
    operator fun set(key: String, value: String?) {
        if (value == null) p.remove(key) else p.setProperty(key, value)
        runCatching {
            dir.mkdirs()
            file.outputStream().use { p.store(it, "CLAUDiA") }
            file.setReadable(false, false); file.setReadable(true, true); file.setWritable(false, false); file.setWritable(true, true)
        }
    }

    var theme: String get() = this["theme"] ?: "SYSTEM"; set(v) { this["theme"] = v }
    var lastModel: String? get() = this["last_model"]; set(v) { this["last_model"] = v }
    var workspace: String? get() = this["workspace"]; set(v) { this["workspace"] = v }
    /** Start-Hinweis bestätigt – einmalig und dauerhaft (Wert = Version beim Bestätigen, nur zur Info). */
    var disclaimerAccepted: Boolean
        get() = this["disclaimer_accepted"] != null
        set(v) { this["disclaimer_accepted"] = if (v) app.claudia.AppVersion.NAME else null }
    /** Farbpalette (BAUHAUS, TACTICAL, NORDIC, STEALTH). */
    var palette: String get() = this["palette"] ?: "BAUHAUS"; set(v) { this["palette"] = v }
    /** Oberflächensprache (`de`/`en`); null = noch nie gewählt → Systemsprache. */
    var language: String? get() = this["language"]; set(v) { this["language"] = v }
    /** MCP-Server im LAN erreichbar (0.0.0.0) statt nur 127.0.0.1. */
    var lanMode: Boolean get() = this["mcp_bind"] == "lan"; set(v) { this["mcp_bind"] = if (v) "lan" else "local" }
    /** Gemeinsames LAN-Team-Secret (gleich auf allen Rechnern → automatische Kopplung). */
    var teamSecret: String? get() = this["team_secret"]; set(v) { this["team_secret"] = v?.takeIf { it.isNotBlank() } }

    /** Bearer-Token des eigenen MCP-Servers (beim ersten Zugriff zufällig erzeugt). */
    val mcpToken: String get() = this["mcp_token"]?.takeIf { it.length >= 32 } ?: newToken().also { this["mcp_token"] = it }

    /** Externe MCP-Server: `mcp.<name>.url` / `mcp.<name>.token`. */
    fun externalServers(): List<Pair<String, Pair<String, String?>>> =
        p.stringPropertyNames().filter { it.startsWith("mcp.") && it.endsWith(".url") }.sorted()
            .map { k -> val n = k.removePrefix("mcp.").removeSuffix(".url"); n to (p.getProperty(k) to this["mcp.$n.token"]) }
    fun setServerToken(name: String, token: String?) { this["mcp.$name.token"] = token }
    fun setServerUrl(name: String, url: String) { this["mcp.$name.url"] = url }

    companion object {
        fun newToken(): String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
