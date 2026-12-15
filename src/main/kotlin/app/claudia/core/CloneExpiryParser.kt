package app.claudia.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Einziger Parser für die Ablaufzeit der Selbstbereinigung (Klon-Dialog, Klon-Bau, `SelfWipeService`); `build-secure-clone.sh`
 * folgt denselben Regeln für `--expires`.
 *
 * - leer, `never`, `0` (auch `none`, `nie`, `unbegrenzt`) → unbegrenzt (`0L`)
 * - reine positive Zahl (`72`) → Stunden
 * - Zahl mit Einheit: `30m`, `72h`, `3d`, `1w` (auch `72 Stunden`, `3 Tage`, `1 Woche`, `90min`, Dezimalkomma `0,5h`)
 * - Datum/Uhrzeit `2030-01-31 18:30` (lokale Zeit) oder ISO-8601 (`2030-01-31T18:30`, `2030-01-31T18:30:00Z`, mit Offset)
 */
object CloneExpiryParser {
    sealed interface Result {
        /** Kein Ablauf. */
        data object Unlimited : Result
        /** Ablauf als Dauer ab einem Startpunkt ([ms]) – zählt im Klon ab dem ersten Start. */
        data class Relative(val ms: Long) : Result
        /** Fester Zeitpunkt in Epoch-Millisekunden. */
        data class At(val epochMs: Long) : Result
        data object Invalid : Result
    }

    /** Obergrenze für Dauern: zehn Jahre. */
    const val MAX_MS = 87_600L * 3_600_000L
    const val MINUTE = 60_000L
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
    const val WEEK = 7 * DAY

    /** Anzeige der gültigen Formate (Fehlermeldung, Hilfetext). */
    const val FORMATS = "72, 72h, 3d, 1w, 30m, 2030-01-31 18:30, never"

    private val UNLIMITED = setOf("", "never", "none", "nie", "unbegrenzt", "unlimited", "0")
    private val RELATIVE = Regex("""^\+?(\d{1,7}(?:[.,]\d+)?)\s*([\p{L}]*)\.?$""")
    private val UNITS: Map<String, Long> = buildMap {
        listOf("", "h", "std", "stunde", "stunden", "hour", "hours", "hr", "hrs").forEach { put(it, HOUR) }
        listOf("m", "min", "mins", "minute", "minuten", "minutes").forEach { put(it, MINUTE) }
        listOf("d", "t", "tag", "tage", "tagen", "day", "days").forEach { put(it, DAY) }
        listOf("w", "wo", "woche", "wochen", "week", "weeks").forEach { put(it, WEEK) }
    }
    private val DATE_TIME = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd[ ]['T']HH:mm[:ss]")

    /** Geschützte Leerzeichen u. Ä. aus kopierten Texten wie normale behandeln. */
    private fun clean(raw: String): String = raw.map { if (it.isWhitespace() || it == ' ' || it == ' ' || it == ' ') ' ' else it }
        .joinToString("").trim().replace(Regex(" +"), " ")

    fun parse(raw: String?): Result {
        val r = clean(raw.orEmpty())
        if (r.lowercase() in UNLIMITED) return Result.Unlimited
        relativeMs(r)?.let { return Result.Relative(it) }
        instant(r)?.let { return Result.At(it) }
        return Result.Invalid
    }

    fun unlimited(raw: String?): Boolean = parse(raw) == Result.Unlimited

    /** Ablaufzeitpunkt in Epoch-Millisekunden: `0L` = unbegrenzt, null = ungültig. Liegt nicht zwingend in der Zukunft. */
    fun expiresAt(raw: String?, now: Long): Long? = when (val p = parse(raw)) {
        Result.Unlimited -> 0L
        is Result.Relative -> now + p.ms
        is Result.At -> p.epochMs
        Result.Invalid -> null
    }

    /** Wie [expiresAt], aber nur gültig, wenn unbegrenzt oder in der Zukunft (`> now`). */
    fun futureExpiresAt(raw: String?, now: Long): Long? = expiresAt(raw, now)?.takeIf { it == 0L || it > now }

    /** Dauer in Millisekunden zu `72`, `72h`, `3d`, `1w`, `30m`; null = keine (gültige) Dauer. */
    fun relativeMs(raw: String?): Long? {
        val m = RELATIVE.matchEntire(clean(raw.orEmpty())) ?: return null
        val unit = UNITS[m.groupValues[2].lowercase()] ?: return null
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val ms = n * unit
        return ms.takeIf { n > 0 && it >= 1 && it <= MAX_MS }?.toLong()
    }

    /** Datum/Uhrzeit oder ISO-8601 in Epoch-Millisekunden; ohne Zone gilt die lokale Zeit. */
    fun instant(raw: String?): Long? {
        val r = clean(raw.orEmpty()).takeIf { it.length >= 10 && it[0].isDigit() } ?: return null
        val upper = r.replaceFirst(Regex("(?<=\\d)t(?=\\d)"), "T").replace(Regex("z$"), "Z")
        return sequenceOf<() -> Instant>(
            { Instant.parse(upper) },
            { OffsetDateTime.parse(upper).toInstant() },
            { LocalDateTime.parse(upper).atZone(ZoneId.systemDefault()).toInstant() },
            { LocalDateTime.parse(upper, DATE_TIME).atZone(ZoneId.systemDefault()).toInstant() },
        ).firstNotNullOfOrNull { runCatching { it().toEpochMilli() }.getOrNull() }
    }

    /** Kurzbeschreibung für den Dialog: „72 Stunden ab dem ersten Start“, Zeitpunkt, „unbegrenzt“; null = ungültig. */
    fun describe(raw: String?, zone: ZoneId = ZoneId.systemDefault()): String? = when (val p = parse(raw)) {
        Result.Unlimited -> "unbegrenzt"
        is Result.Relative -> duration(p.ms)
        is Result.At -> Instant.ofEpochMilli(p.epochMs).atZone(zone).toLocalDateTime().withSecond(0).withNano(0).toString().replace('T', ' ')
        Result.Invalid -> null
    }

    private fun duration(ms: Long): String = when {
        ms % WEEK == 0L -> "${ms / WEEK} w"
        ms % DAY == 0L -> "${ms / DAY} d"
        ms % HOUR == 0L -> "${ms / HOUR} h"
        else -> "${ms / MINUTE} min"
    }
}
