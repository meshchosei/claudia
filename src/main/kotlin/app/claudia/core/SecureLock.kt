package app.claudia.core

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Sicherung eines abgesicherten Headless-Klons (Werte aus dem generierten `EmbeddedSecurity`):
 * - [secret]: eincompilierter MCP-Schlüssel – ist er gesetzt, gilt ausschließlich er (kein eigenes Zufalls-Token,
 *   kein Team-Token), keine LAN-Discovery, Bindung nur an 127.0.0.1 (außer `--bind-all`).
 * - [expiresAt]: Ablauf in Epoch-Millisekunden (0 = unbegrenzt); danach wird jede Anfrage mit 403 (expired) abgelehnt.
 * - [stealth]: Terminal zeigt nur die Versionsnummer.
 */
data class SecureLock(val secret: String?, val expiresAt: Long = 0, val stealth: Boolean = false) {
    /** Abgesicherter Klon (eincompilierter Schlüssel)? */
    val active: Boolean get() = secret != null
    /** Stille Ausgabe: abgesicherter Klon oder ausdrücklich `cloneStealth`. */
    val quiet: Boolean get() = active || stealth

    fun expired(now: Long = System.currentTimeMillis()): Boolean = expiresAt > 0 && now > expiresAt

    enum class Verdict(val status: Int) { OK(200), UNAUTHORIZED(401), EXPIRED(403) }

    /** Anfrage eines aktiven Klons prüfen: abgelaufen → 403, falscher/fehlender Schlüssel → 401. */
    fun check(authorization: String?, now: Long = System.currentTimeMillis()): Verdict = when {
        expired(now) -> Verdict.EXPIRED
        secret != null && matches(authorization, secret) -> Verdict.OK
        else -> Verdict.UNAUTHORIZED
    }

    companion object {
        /** Normale CLAUDiA ohne eincompilierten Schlüssel. */
        val NONE = SecureLock(null)
        /** Mindestlänge des Schlüssels (wie im Gradle-Build geprüft). */
        const val MIN_SECRET = 32

        /** `Authorization: Bearer <schlüssel>` in konstanter Zeit vergleichen. */
        fun matches(authorization: String?, secret: String): Boolean {
            if (secret.length < MIN_SECRET) return false
            val given = authorization?.trim()?.takeIf { it.startsWith("Bearer ", true) }?.substring(7)?.trim() ?: return false
            return MessageDigest.isEqual(given.toByteArray(), secret.toByteArray())
        }

        /** Kryptografisch zufälliger 256-Bit-Schlüssel als 64 Hex-Zeichen. */
        fun newSecret(random: SecureRandom = SecureRandom()): String =
            ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
