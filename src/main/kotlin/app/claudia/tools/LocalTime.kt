package app.claudia.tools

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Zeitangaben für Agent und Nutzer immer in Ortszeit (MEZ/MESZ …), damit nichts mit UTC verwechselt wird. */
object LocalTime {
    private val HM = DateTimeFormatter.ofPattern("HH:mm")
    fun iso(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zone).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toOffsetDateTime().toString()
    /** z. B. „20:47 MEZ“. */
    fun hm(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(ms).atZone(zone).format(HM) + " " + zoneName(zone, ms)
    /** Kurzname wie „MEZ“/„MESZ“ (deutsch), sonst Offset. */
    fun zoneName(zone: ZoneId, ms: Long = System.currentTimeMillis()): String {
        val dst = zone.rules.isDaylightSavings(Instant.ofEpochMilli(ms))
        return java.util.TimeZone.getTimeZone(zone).getDisplayName(dst, java.util.TimeZone.SHORT, Locale.GERMAN)
    }
}
