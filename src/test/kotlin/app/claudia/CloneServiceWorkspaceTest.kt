package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.History
import app.claudia.agent.HistoryEvent.Kind
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.tools.AutoAllow
import app.claudia.tools.FileGuard
import app.claudia.tools.ReadFileTool
import app.claudia.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Eigener Dienst-Arbeitsordner eines Klons (`/var/lib/claudia-clone-*`) ist kein Systemordner; Schleifenbremse bei Sperren. */
class CloneServiceWorkspaceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ws = File("/var/lib/claudia-clone-vserver")

    @Test fun ownCloneWorkspaceIsAllowed() {
        val home = tmp.newFolder("home")
        assertEquals("/var/lib/claudia-clone-vserver", AutoAllow.ownServiceWorkspace(ws))
        assertEquals("/var/lib/claudia-headless/projekt", AutoAllow.ownServiceWorkspace(File("/var/lib/claudia-headless/projekt")))
        assertNull(AutoAllow.ownServiceWorkspace(File("/var/lib/postgresql")))
        assertNull(AutoAllow.ownServiceWorkspace(File("/var/lib/claudia-clone-x/../dpkg")))
        assertFalse(AutoAllow.systemPath("/var/lib/claudia-clone-vserver/notes/a.txt", ws))
        // echte Systemordner bleiben geschützt – auch vom Klon aus
        listOf("/etc/passwd", "/usr/bin/x", "/boot/vmlinuz", "/root/.bashrc", "/var/log/syslog", "/var/lib/claudia-clone-other/x", "/var/lib/dpkg/status")
            .forEach { assertTrue(it, AutoAllow.systemPath(it, ws)) }
        // Dateien: lesen/schreiben im eigenen Arbeitsordner ohne Dialog
        val g = FileGuard({ ws }, home, scratch = File(home, ".cache/claudia/scratch"), autoAllow = { true })
        val f = File(ws, "bericht.md")
        assertNull(g.writeConfirmation("write_file", f, "schreiben", ""))
        assertNull(g.readConfirmation("read_file", f))
        assertTrue(g.writeConfirmation("write_file", File("/etc/hosts"), "schreiben", "")!!.critical)
        assertTrue(g.writeConfirmation("write_file", File("/var/log/x.log"), "schreiben", "")!!.critical)
        // Klon-Konfiguration mit Keys bleibt sensibel
        assertTrue(g.readConfirmation("read_file", File(ws, ".config/claudia/config.properties"))!!.critical)
        // Shell: im eigenen Arbeitsordner wie im Nutzer-Workspace
        assertNull(AutoAllow.shellReason("ls -la /var/lib/claudia-clone-vserver/notes && wc -l bericht.md", ws, home))
        assertNull(AutoAllow.shellReason("echo hallo > /var/lib/claudia-clone-vserver/out.txt", ws, home))
        assertNotNull(AutoAllow.shellReason("cat /etc/shadow", ws, home))
        assertNotNull(AutoAllow.shellReason("echo x >> /var/log/syslog", ws, home))
        assertNotNull(AutoAllow.shellReason("cat .config/claudia/config.properties", ws, home))
        // ohne Dienst-Arbeitsordner bleibt /var/lib/claudia-* ein Systemordner
        assertTrue(AutoAllow.systemPath("/var/lib/claudia-clone-vserver/x", tmp.root))
    }

    /** Derselbe gesperrte Aufruf mit derselben Meldung → nach 2 Versuchen Abbruch mit Begründung statt 80 Schritten. */
    @Test fun repeatedBlockedCallStopsAfterTwoAttempts() = runBlocking {
        val wsDir = tmp.newFolder("ws"); val home = tmp.newFolder("h")
        val g = FileGuard({ wsDir }, home)
        var calls = 0
        val llm = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                calls++
                return ChatReply(null, listOf(ToolCall("c$calls", "read_file", JSONObject().put("path", "/etc/shadow"))))
            }
        }
        val h = History()
        val loop = AgentLoop(llm, ToolRegistry(listOf(ReadFileTool(g))), { false }, h, { "SYSTEM" }, maxSteps = 80)
        val out = loop.run("lies /etc/shadow", LlmModel(Provider.OLLAMA, "m"))
        assertTrue(out, out.contains("2×") && out.startsWith("Abgebrochen"))
        assertEquals(2, calls)
        assertTrue(h.events.value.any { it.kind == Kind.ERROR && it.text.contains("blockiert") })
        // Verlauf bleibt gültig: jede tool_call-ID hat eine Antwort, letzte Nachricht ist die Begründung
        val toolIds = loop.conversation.filter { it.optString("role") == "tool" }.map { it.getString("tool_call_id") }
        assertEquals(listOf("c1", "c2"), toolIds)
        assertEquals(out, loop.conversation.last().getString("content"))
    }
}
