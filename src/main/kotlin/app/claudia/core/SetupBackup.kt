package app.claudia.core

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Setup exportieren/importieren (.zip) – für den Umzug auf einen anderen Rechner oder eine TV-Box mit CLAUDiA-Klon.
 *
 * Inhalt: `config.properties` (Einstellungen samt externer MCP-Server), `catalog_sources.txt`, `cli_backends.txt`,
 * `memory.md` (globales Gedächtnis), `excluded_models.txt`, eigene `/befehle` (`commands/…`) und `setup.json`.
 *
 * Geheimnisse (Anbieter-Keys, FreeLLMAPI-Token, Team-Secret, Tokens externer MCP-Server) wahlweise
 * - [KeyMode.OMIT]: nicht im Archiv (Standard, z. B. zum Weitergeben),
 * - [KeyMode.ENCRYPTED]: in `secrets.enc`, AES-256-GCM mit einem Schlüssel aus dem Passwort (PBKDF2, 210 000 Runden).
 *
 * Rechnerbezogenes bleibt immer daheim: das eigene MCP-Token (`mcp_token`, jede Instanz hat ein eigenes) und der
 * Arbeitsordner (`workspace`).
 */
object SetupBackup {
    enum class KeyMode { OMIT, ENCRYPTED }

    const val MANIFEST = "setup.json"
    const val CONFIG = "config.properties"
    const val SECRETS = "secrets.enc"
    /** Dateien aus dem Konfig-Ordner, die mitwandern. */
    val FILES = listOf("catalog_sources.txt", "cli_backends.txt", "memory.md", "excluded_models.txt")
    private val ALLOWED = setOf(MANIFEST, CONFIG, SECRETS) + FILES
    /** Eigene /befehle: `commands/<name>.md|txt` (nur einfache Namen – kein Pfad, kein Zip-Slip). */
    private val COMMAND = Regex("""^commands/[a-z0-9][a-z0-9_-]{0,39}\.(md|txt)$""")
    private fun allowed(name: String) = name in ALLOWED || COMMAND.matches(name)

    /** Nie exportiert und beim Import nie überschrieben. */
    val LOCAL_ONLY = setOf("mcp_token", "workspace")

    private val SECRET = Regex("""^(provider\..+\.key|openrouter_api_key|freellmapi_key|team_secret|mcp\.(server\.)?[a-z0-9_-]+\.token)$""")
    fun isSecret(key: String): Boolean = SECRET.matches(key)

    data class Summary(val settings: Int, val secrets: Int, val files: List<String>, val keyMode: KeyMode)

    /** Archiv schreiben. [password] ist bei [KeyMode.ENCRYPTED] Pflicht (mindestens 8 Zeichen). */
    fun export(config: Config, target: File, mode: KeyMode, password: CharArray? = null): Summary {
        if (mode == KeyMode.ENCRYPTED) require(password != null && password.size >= 8) { "Passwort mit mindestens 8 Zeichen nötig" }
        val all = config.all()
        val plain = Properties(); val secret = Properties()
        all.forEach { (k, v) -> when { k in LOCAL_ONLY -> {}; isSecret(k) -> secret[k] = v; else -> plain[k] = v } }
        val files = FILES.filter { File(config.dir, it).isFile } +
            (File(config.dir, "commands").listFiles()?.filter { it.isFile && COMMAND.matches("commands/" + it.name) }?.sortedBy { it.name }?.map { "commands/" + it.name } ?: emptyList())
        target.absoluteFile.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put(MANIFEST, JSONObject().put("app", "CLAUDiA").put("version", app.claudia.AppVersion.NAME).put("created", java.time.OffsetDateTime.now().toString())
                .put("keys", mode.name).put("files", files).toString(2).toByteArray())
            put(CONFIG, store(plain))
            if (mode == KeyMode.ENCRYPTED) put(SECRETS, encrypt(store(secret), password!!))
            files.forEach { put(it, File(config.dir, it).readBytes()) }
        }
        return Summary(plain.size, if (mode == KeyMode.ENCRYPTED) secret.size else 0, files, mode)
    }

    /** Liest nur das Manifest: Ist ein Passwort nötig? */
    fun needsPassword(zip: File): Boolean = read(zip).containsKey(SECRETS)

    /**
     * Archiv einspielen: Einstellungen werden übernommen (gleiche Schlüssel überschrieben, lokale wie `mcp_token`
     * und `workspace` bleiben), Dateien ersetzt. Bei verschlüsselten Keys entschlüsselt [password] sie; ohne Passwort
     * werden die Keys übersprungen. Falsches Passwort → Fehler, nichts wird geändert.
     */
    fun import(config: Config, zip: File, password: CharArray? = null): Summary {
        val entries = read(zip)
        val manifest = entries[MANIFEST]?.let { JSONObject(String(it)) } ?: error("Kein CLAUDiA-Setup (setup.json fehlt)")
        require(manifest.optString("app") == "CLAUDiA") { "Kein CLAUDiA-Setup" }
        val plain = load(entries[CONFIG] ?: ByteArray(0))
        val secret = entries[SECRETS]?.takeIf { password != null && password.isNotEmpty() }?.let {
            load(runCatching { decrypt(it, password!!) }.getOrElse { throw IllegalArgumentException("Falsches Passwort oder beschädigte Keys") })
        } ?: Properties()
        // erst alles prüfen, dann schreiben
        plain.stringPropertyNames().filter { isSecret(it) }.forEach { plain.remove(it) }      // Keys nur aus secrets.enc
        val files = (FILES + entries.keys.filter { COMMAND.matches(it) }.sorted()).filter { entries.containsKey(it) }
        (plain.stringPropertyNames() + secret.stringPropertyNames()).filter { it !in LOCAL_ONLY }.forEach { k ->
            config[k] = (secret.getProperty(k) ?: plain.getProperty(k))
        }
        config.dir.mkdirs()
        files.forEach { File(config.dir, it).apply { parentFile.mkdirs() }.writeBytes(entries.getValue(it)) }
        File(config.dir, "memory.md").takeIf { it.isFile }?.let { it.setReadable(false, false); it.setReadable(true, true) }
        return Summary(plain.size, secret.size, files,
            if (entries.containsKey(SECRETS)) KeyMode.ENCRYPTED else KeyMode.OMIT)
    }

    /** Nur bekannte Einträge (kein Zip-Slip, keine fremden Dateien), je höchstens 5 MB. */
    private fun read(zip: File): Map<String, ByteArray> {
        val out = mutableMapOf<String, ByteArray>()
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory || !allowed(e.name)) continue
                val buf = ByteArrayOutputStream(); val chunk = ByteArray(8192); var n: Int
                while (z.read(chunk).also { n = it } > 0) { buf.write(chunk, 0, n); require(buf.size() <= 5 * 1024 * 1024) { "${e.name} zu groß" } }
                out[e.name] = buf.toByteArray()
            }
        }
        require(out.containsKey(MANIFEST)) { "Kein CLAUDiA-Setup (setup.json fehlt)" }
        return out
    }

    private fun store(p: Properties): ByteArray = ByteArrayOutputStream().also { p.store(it, "CLAUDiA Setup") }.toByteArray()
    private fun load(b: ByteArray): Properties = Properties().apply { load(ByteArrayInputStream(b)) }

    // ---- AES-256-GCM, Schlüssel per PBKDF2-HMAC-SHA256 aus dem Passwort; Format: "CLS1" + Salt(16) + IV(12) + Chiffrat
    private const val ROUNDS = 210_000
    private val MAGIC = "CLS1".toByteArray()

    private fun key(password: CharArray, salt: ByteArray) =
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password, salt, ROUNDS, 256)).encoded, "AES")

    fun encrypt(data: ByteArray, password: CharArray): ByteArray {
        val rnd = SecureRandom(); val salt = ByteArray(16).also(rnd::nextBytes); val iv = ByteArray(12).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)); updateAAD(MAGIC) }
        return MAGIC + salt + iv + c.doFinal(data)
    }

    fun decrypt(blob: ByteArray, password: CharArray): ByteArray {
        require(blob.size > 4 + 16 + 12 && blob.copyOfRange(0, 4).contentEquals(MAGIC)) { "Unbekanntes Format" }
        val salt = blob.copyOfRange(4, 20); val iv = blob.copyOfRange(20, 32)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)); updateAAD(MAGIC) }
        return c.doFinal(blob, 32, blob.size - 32)
    }
}
