package app.claudia

import app.claudia.channel.ChannelType
import app.claudia.core.CloneHandover
import app.claudia.core.Config
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties

/** Secure-Clone-Export: CLONE_CONFIG enthält Kanal-Werte, aktives Modell und Anbieter-Key; start.sh übernimmt sie wie install-service.sh. */
class CloneConfigLlmTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun exportCarriesChannelModelKeyAndProfile() {
        val cfg = Config(tmp.newFolder())
        cfg["provider.openrouter.key"] = "sk-or-test-1234567890"
        cfg["provider.groq.key"] = "gsk-nicht-gewaehlt"
        cfg["last_model"] = "OPENROUTER:gratis/modell"
        cfg["agent_role"] = "CODER"
        val h = CloneHandover(setOf(ChannelType.NTFY),
            overrides = mapOf(ChannelType.NTFY to mapOf("server_url" to "https://ntfy.example.org", "topic" to "schwester-1")))
        val p = Properties().apply { h.writeSeed(cfg).inputStream().use { load(it) } }
        assertEquals("true", p.getProperty("channel.ntfy.enabled"))
        assertEquals("true", p.getProperty("channel.ntfy.auto_reply"))
        assertEquals("schwester-1", p.getProperty("channel.ntfy.topic"))
        assertEquals("OPENROUTER:gratis/modell", p.getProperty("last_model"))
        assertEquals("sk-or-test-1234567890", p.getProperty("provider.openrouter.key"))
        assertEquals("CODER", p.getProperty("agent_role"))
        assertNull(p.getProperty("provider.groq.key"))
        assertTrue(CloneHandover.missingKeys(h.settings(cfg), cfg).isEmpty())
        cfg["provider.openrouter.key"] = null
        assertEquals(listOf("OPENROUTER"), CloneHandover.missingKeys(h.settings(cfg), cfg))
    }

    @Test fun exportKeepsExpiryAndSkipsNever() {
        val cfg = Config(tmp.newFolder())
        cfg["provider.openrouter.key"] = "sk-or-test-1234567890"; cfg["last_model"] = "OPENROUTER:gratis/modell"
        val ntfy = mapOf(ChannelType.NTFY to mapOf("server_url" to "https://ntfy.example.org", "topic" to "t-1"))
        val a = CloneHandover(setOf(ChannelType.NTFY), expiresAt = "72", overrides = ntfy).settings(cfg)
        assertEquals("72h", a["clone.expires.at"]); assertEquals("sk-or-test-1234567890", a["provider.openrouter.key"]); assertEquals("true", a["channel.ntfy.enabled"])
        assertNull(CloneHandover(setOf(ChannelType.NTFY), expiresAt = "never", overrides = ntfy).settings(cfg)["clone.expires.at"])
        assertNull(CloneHandover(setOf(ChannelType.NTFY), expiresAt = "72", overrides = ntfy).problem(cfg, 0, System.currentTimeMillis()))
    }

    @Test fun startShReplacesChannelAndModelLinesLikeInstallService() {
        val home = tmp.newFolder(); val pkg = tmp.newFolder()
        File(home, ".config/claudia").mkdirs()
        File(home, ".config/claudia/config.properties").writeText("channel.ntfy.topic=alt\nlast_model=ALT:x\nprovider.old.key=k\nandere=bleibt\n")
        File(pkg, "config.properties").writeText("channel.ntfy.topic=neu\nlast_model=NEU:y\n")
        val script = File("packaging/clone/start.sh.in").readText().replace("@PKG@", "claudia-clone-t").replace("@PORT@", "47920")
            .lines().joinToString("\n") { if (it.startsWith("exec ")) "exit 0" else it }
        File(pkg, "start.sh").writeText(script)
        val r = ProcessBuilder("sh", File(pkg, "start.sh").path).apply { environment()["HOME"] = home.path }.redirectErrorStream(true).start()
        r.inputStream.readBytes(); assertEquals(0, r.waitFor())
        val text = File(home, ".config/claudia/config.properties").readText()
        assertFalse(text, text.contains("alt") || text.contains("provider.old"))
        assertTrue(text, text.contains("channel.ntfy.topic=neu") && text.contains("last_model=NEU:y") && text.contains("andere=bleibt"))
        assertFalse(File(pkg, "config.properties").exists())
    }
}
