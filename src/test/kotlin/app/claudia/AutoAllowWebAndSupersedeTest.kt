package app.claudia

import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.peer.DelegatedTask
import app.claudia.tools.AutoAllow
import app.claudia.tools.CommandSafety
import app.claudia.tools.FetchUrlTool
import app.claudia.tools.Forbidden
import app.claudia.tools.ProcessRunner
import app.claudia.tools.RunShellTool
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

/** Freigaben bei „Im Nutzerverzeichnis automatisch erlauben“ (fetch_url, System-Info) und Ablösung hängender Teilaufträge auf dem Klon. */
class AutoAllowWebAndSupersedeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() = apps.forEach { it.shutdown() }

    private val publicDns: (String) -> List<InetAddress> = { h -> if (h == "docs.example.org") listOf(InetAddress.getByName("93.184.216.34")) else listOf(InetAddress.getByName(h)) }

    @Test fun fetchUrlWithoutDialogWhenAutoAllowOn() {
        var auto = true
        val tool = FetchUrlTool(FakeHttp(), publicDns) { auto }
        val args = JSONObject().put("url", "https://docs.example.org/guide")
        assertNull("Automatik an: kein Dialog", tool.confirmation(args))
        auto = false
        assertNotNull("Automatik aus: Dialog wie bisher", tool.confirmation(args))
        // lokale/private Adressen bleiben gesperrt – auch mit Automatik
        auto = true
        listOf("http://127.0.0.1:8080/", "http://192.168.1.1/", "http://10.0.0.5/admin").forEach { u ->
            assertTrue(u, runCatching { tool.confirmation(JSONObject().put("url", u)) }.exceptionOrNull() is Forbidden)
        }
    }

    @Test fun systemInfoCommandsWithoutDialogAndRedRulesUnchanged() {
        val home = tmp.newFolder("home"); val ws = java.io.File(home, "proj").apply { mkdirs() }
        val shell = RunShellTool(ProcessRunner { ws }, { true }, { ws }, home)
        fun dialog(c: String) = shell.confirmation(JSONObject().put("command", c))
        listOf("free -h", "df -h", "uname -a", "uptime", "ps aux", "ss -tuln", "ps aux | grep java").forEach { assertNull("ohne Dialog: $it", dialog(it)) }
        // auch bei ausgeschalteter Automatik rein lesend
        listOf("free -h", "df -h", "uname -a", "uptime", "ps aux", "ss -tuln").forEach { assertEquals(it, CommandSafety.Level.READ, CommandSafety.classify(it)) }
        assertEquals("ss -K beendet Verbindungen", CommandSafety.Level.WRITE, CommandSafety.classify("ss -K dst 1.2.3.4"))
        // rote Regeln bleiben streng
        listOf("sudo apt update" to true, "echo x > /etc/hosts" to true, "cat /etc/shadow > /tmp/x" to true).forEach { (c, critical) ->
            val r = dialog(c); assertNotNull("Dialog: $c", r); assertEquals("kritisch: $c", critical, r!!.critical)
        }
        // v0.9.3: Fernzugriff, Dienste und Aufräumen im Arbeitsordner ohne Dialog
        listOf("rm -rf build", "ssh vserver uptime", "scp a.txt vserver:", "systemctl --user restart claudia").forEach { assertNull("ohne Dialog: $it", dialog(it)) }
        assertTrue(runCatching { dialog("rm -rf /") }.exceptionOrNull() is Forbidden)
        // Schlüsseldateien: Schreiben nur mit Dialog
        assertTrue(AutoAllow.shellReason("sudo cat ~/.ssh/id_ed25519", ws, home)!!.critical)
    }

    private fun claudia(backend: ChatBackend): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        return Claudia(Config(tmp.newFolder()), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    @Test fun newDelegatedTaskSupersedesStuckOldOne() {
        var calls = 0
        val c = claudia(object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                if (++calls == 1) { delay(60_000); return ChatReply("zu spät", emptyList()) }
                return ChatReply("neues Ergebnis", emptyList())
            }
        })
        c.SUPERSEDE_AFTER_MS = 300
        val old = c.acceptDelegated("alter Auftrag", "mutter1", listOf("mutter1"))
        Thread.sleep(50)
        // noch nicht hängend → ehrlich „busy“
        assertTrue(runCatching { c.acceptDelegated("zu früh", "mutter1", listOf("mutter1")) }.exceptionOrNull()?.message!!.contains("busy"))
        Thread.sleep(400)
        val t0 = System.currentTimeMillis()
        val new = c.acceptDelegated("neuer Auftrag", "mutter1", listOf("mutter1"))
        val r = c.delegatedResult(new.id, 5000)!!
        assertEquals(DelegatedTask.State.DONE, r.state); assertEquals("neues Ergebnis", r.answer)
        assertTrue("zügig: ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 2500)
        val o = c.delegatedResult(old.id, 0)!!
        assertEquals(DelegatedTask.State.FAILED, o.state); assertTrue(o.error!!, o.error!!.contains("abgelöst"))
        assertTrue(c.history.events.value.any { it.text.contains("Alter Teilauftrag hängt seit") })
    }
}
