package app.claudia

import app.claudia.core.CloneExpiryParser
import app.claudia.core.CloneExpiryParser.Result
import app.claudia.core.CloneHandover
import app.claudia.core.SelfWipeService
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Ablaufzeit der Selbstbereinigung über den gemeinsamen [CloneExpiryParser]: reine Zahl = Stunden, Einheiten m/h/d/w,
 * Datum/ISO, never/leer/0 = unbegrenzt – in App, Klon-Paket und build-secure-clone.sh.
 */
class ExpiryParserTest {
    private val now = 1_800_000_000_000L
    private val h = 3_600_000L

    @Test fun plainNumberMeansHours() {
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt("72", now))
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt(" 72 ", now))
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt("72 ", now))
        assertEquals(Result.Relative(72 * h), CloneExpiryParser.parse("72"))
    }

    @Test fun unitsMinutesHoursDaysWeeks() {
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt("72h", now))
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt("72H", now))
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt("72 Stunden", now))
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt("3d", now))
        assertEquals(now + 72 * h, CloneExpiryParser.expiresAt("3 Tage", now))
        assertEquals(now + 7 * 24 * h, CloneExpiryParser.expiresAt("1w", now))
        assertEquals(now + 30 * 60_000L, CloneExpiryParser.expiresAt("30m", now))
        assertEquals(now + h / 2, CloneExpiryParser.expiresAt("0,5h", now))
    }

    @Test fun dateTimeAndIso8601() {
        val local = LocalDateTime.of(2030, 1, 31, 18, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(local, CloneExpiryParser.expiresAt("2030-01-31 18:30", now))
        assertEquals(local, CloneExpiryParser.expiresAt("2030-01-31T18:30", now))
        assertEquals(1_893_456_000_000L, CloneExpiryParser.expiresAt("2030-01-01T00:00:00Z", now))
        assertEquals(1_893_456_000_000L, CloneExpiryParser.expiresAt("2030-01-01t00:00:00z", now))
        assertEquals(1_893_456_000_000L - h, CloneExpiryParser.expiresAt("2030-01-01T00:00:00+01:00", now))
        assertNull("Vergangenheit ist für den Bau ungültig", CloneExpiryParser.futureExpiresAt("2020-01-01 00:00", now))
        assertEquals(1_893_456_000_000L, CloneExpiryParser.futureExpiresAt("2030-01-01T00:00:00Z", now))
    }

    @Test fun neverEmptyAndZeroAreUnlimited() {
        listOf("", "  ", "never", "NEVER", "0", "nie", "unbegrenzt").forEach {
            assertTrue(it, CloneExpiryParser.unlimited(it)); assertEquals(it, 0L, CloneExpiryParser.expiresAt(it, now))
            assertTrue(it, SelfWipeService.unlimited(it)); assertNull(it, SelfWipeService.expiryOf(it, now))
        }
        assertFalse(CloneExpiryParser.unlimited("72"))
    }

    @Test fun garbageIsRejected() {
        listOf("gestern", "-5", "0h", "abc3d", "99999999h", "72x", "2030-13-45 99:00").forEach {
            assertEquals(it, Result.Invalid, CloneExpiryParser.parse(it)); assertNull(it, CloneExpiryParser.expiresAt(it, now))
        }
    }

    @Test fun selfWipeServiceUsesTheSameParser() {
        listOf("72", "72h", "3d", "1w", "30m", "2030-01-31 18:30", "2030-01-01T00:00:00Z").forEach {
            assertEquals(it, CloneExpiryParser.expiresAt(it, now), SelfWipeService.expiryOf(it, now))
        }
    }

    @Test fun packageGetsACanonicalValue() {
        assertEquals("72h", CloneHandover.canonicalExpiry("72"))
        assertEquals("72h", CloneHandover.canonicalExpiry("3d"))
        assertEquals("168h", CloneHandover.canonicalExpiry("1w"))
        assertEquals("30m", CloneHandover.canonicalExpiry("30m"))
        assertEquals("2030-01-01T00:00:00Z", CloneHandover.canonicalExpiry("2030-01-01T00:00:00Z"))
        assertNull(CloneHandover.canonicalExpiry("never")); assertNull(CloneHandover.canonicalExpiry(""))
    }

    @Test fun handoverAcceptsAllFormats() {
        val cfg = app.claudia.core.Config(java.nio.file.Files.createTempDirectory("claudia-expiry-").toFile())
        val t = System.currentTimeMillis()
        listOf("72", "72h", "3d", "1w", "30m", "2099-01-31 18:30", "2099-01-31T18:30:00Z", "never", "").forEach {
            assertNull(it, CloneHandover(expiresAt = it).problem(cfg, 0, t))
        }
        assertNotNull(CloneHandover(expiresAt = "gestern").problem(cfg, 0, t))
        assertNotNull(CloneHandover(expiresAt = "2020-01-01 00:00").problem(cfg, 0, t))
        cfg.dir.deleteRecursively()
    }

    @Test fun scriptFollowsTheSameRules() {
        val bash = listOf("/bin/bash", "/usr/bin/bash").firstOrNull { File(it).canExecute() }
        assumeTrue(bash != null)
        fun plan(e: String): Pair<Int, String> {
            val p = ProcessBuilder(bash!!, "build-secure-clone.sh", "--name", "abc", "--expires", e, "--dry-run").redirectErrorStream(true)
                .apply { environment()["CLONE_SECRET"] = "x".repeat(40) }.start()
            return p.waitFor() to p.inputStream.bufferedReader().readText()
        }
        fun at(e: String): Long = plan(e).let { (code, out) -> assertEquals(out, 0, code); Regex("expiresAt=(\\d+)").find(out)!!.groupValues[1].toLong() }
        val t = System.currentTimeMillis()
        fun near(e: String, ms: Long) = assertTrue(e, at(e) - t in ms - 60_000..ms + 60_000)
        near("72", 72 * h); near("72h", 72 * h); near("72H", 72 * h); near("3d", 72 * h); near("1w", 168 * h); near("30m", 30 * 60_000L)
        assertEquals(0L, at("never")); assertEquals(0L, at("0")); assertEquals(0L, at(""))
        val local = LocalDateTime.of(2030, 1, 31, 18, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(local, at("2030-01-31 18:30")); assertEquals(local, at("2030-01-31T18:30"))
        assertEquals(1_893_456_000_000L, at("2030-01-01T00:00:00Z"))
        listOf("gestern", "72x", "0h", "2020-01-01 00:00").forEach { assertEquals(it, 2, plan(it).first) }
    }
}
