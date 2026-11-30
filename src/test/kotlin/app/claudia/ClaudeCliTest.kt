package app.claudia

import app.claudia.llm.ClaudeCli
import app.claudia.llm.ClaudeCliChat
import app.claudia.llm.FallbackChat
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.RoutingChat
import app.claudia.llm.Tier
import app.claudia.ui.ModelGroups
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ClaudeCliTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Mock-`claude`: protokolliert Argumente, Arbeitsordner und stdin und antwortet mit Text. */
    private fun mockClaude(dir: File, exit: Int = 0): File = File(dir, "claude").apply {
        writeText("""
            #!/bin/sh
            log="${'$'}(dirname "${'$'}0")/calls.log"
            printf 'ARGS:%s\n' "${'$'}*" > "${'$'}log"
            printf 'PWD:%s\n' "${'$'}(pwd)" >> "${'$'}log"
            stdin="${'$'}(cat)"
            printf 'STDIN:%s\n' "${'$'}stdin" >> "${'$'}log"
            if [ $exit -ne 0 ]; then echo "nicht angemeldet" >&2; exit $exit; fi
            echo "Antwort von der CLI"
        """.trimIndent() + "\n")
        setExecutable(true)
    }

    @Test fun detectsClaudeInPathOrLocalBin() {
        val home = tmp.newFolder("home")
        assertNull(ClaudeCli.find(mapOf("PATH" to tmp.newFolder("empty").path), home))
        // ~/.local/bin/claude, auch ohne PATH-Eintrag
        val local = mockClaude(File(home, ".local/bin").apply { mkdirs() })
        assertEquals(local, ClaudeCli.find(mapOf("PATH" to "/nonexistent"), home))
        // PATH hat Vorrang; nicht ausführbare Dateien zählen nicht
        val bin = tmp.newFolder("bin"); val noexec = tmp.newFolder("noexec")
        File(noexec, "claude").writeText("x")
        val inPath = mockClaude(bin)
        assertEquals(inPath, ClaudeCli.find(mapOf("PATH" to "${noexec.path}:${bin.path}"), home))
    }

    @Test fun discoveryOffersClaudeCliGroupWithSonnetFirst() {
        val bin = tmp.newFolder("bin"); mockClaude(bin)
        val r = LlmDiscovery(FakeHttp(), tmp.newFolder("home"), env = mapOf("PATH" to bin.path)).discover()
        val cli = r.models.filter { it.cli }
        assertEquals(listOf("claude-sonnet", "claude-opus", "claude-haiku"), cli.map { it.id })
        assertTrue(cli.all { it.tier == Tier.CLAUDE_CLI && it.provider.name == "CLAUDE_CLI" && "CLI-Tools" in it.badges })
        assertTrue(r.notes.any { it.startsWith("Claude CLI (Abo)") })
        val groups = ModelGroups(r.models)
        assertEquals("CLAUDE CLI (ABO)", groups.single { g -> g.second.any { it.cli } }.first)
        // kein Ausweichen von/zu Abo-Modellen, nicht in query_model (nur lokal/kostenlos)
        assertFalse(cli.any { FallbackChat.eligible(it) })
        assertTrue(app.claudia.tools.ModelTools.available(r.models).none { it.cli })
        // ohne claude: keine Gruppe
        assertTrue(LlmDiscovery(FakeHttp(), tmp.newFolder("h2"), env = mapOf("PATH" to tmp.newFolder("e").path)).discover().models.none { it.cli })
    }

    @Test fun runsOfficialCliInWorkspaceWithPromptOnStdin() = runBlocking {
        val bin = tmp.newFolder("bin"); val claude = mockClaude(bin)
        val ws = tmp.newFolder("projekt")
        val opus = ClaudeCli.models(claude).single { it.id == "claude-opus" }
        assertEquals(listOf(claude.path, "-p", "--model", "opus", "--output-format", "text", "--permission-mode", "acceptEdits", "--add-dir", ws.path),
            ClaudeCli.command(opus, ws))
        val msgs = listOf(
            JSONObject().put("role", "system").put("content", "CLAUDiA-Systemprompt"),
            JSONObject().put("role", "user").put("content", "Erste Frage"),
            JSONObject().put("role", "assistant").put("content", "Erste Antwort"),
            JSONObject().put("role", "user").put("content", "Was steht in README.md?"))
        val reply = RoutingChat(FailingBackend, ClaudeCliChat({ ws })).complete(opus, msgs, JSONArray().put(JSONObject()))
        assertEquals("Antwort von der CLI", reply.content)
        assertTrue(reply.toolCalls.isEmpty())
        val log = File(bin, "calls.log").readText()
        assertTrue(log, log.contains("ARGS:-p --model opus --output-format text --permission-mode acceptEdits --add-dir ${ws.path}"))
        assertTrue(log, log.contains("PWD:${ws.canonicalPath}"))
        assertTrue(log, log.contains("[Nutzer]: Erste Frage") && log.contains("[Assistent]: Erste Antwort") && log.contains("Aktuelle Nachricht:\nWas steht in README.md?"))
        assertFalse("System-Prompt geht nicht an die CLI", log.contains("CLAUDiA-Systemprompt"))
    }

    @Test fun cliErrorBecomesLlmException() = runBlocking {
        val claude = mockClaude(tmp.newFolder("bin"), exit = 1)
        try {
            ClaudeCliChat({ tmp.root }).complete(ClaudeCli.models(claude).first(), listOf(JSONObject().put("role", "user").put("content", "hi")), JSONArray())
            fail("Fehler erwartet")
        } catch (e: LlmException) { assertTrue(e.message, e.message!!.contains("Exit 1") && e.message!!.contains("nicht angemeldet")) }
    }

    @Test fun otherModelsStillGoOverHttp() = runBlocking {
        var used = false
        val http = object : app.claudia.llm.ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = app.claudia.llm.ChatReply("http", emptyList()).also { used = true }
        }
        RoutingChat(http, FailingBackend).complete(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"), emptyList(), JSONArray())
        assertTrue(used)
    }

    private object FailingBackend : app.claudia.llm.ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): app.claudia.llm.ChatReply = error("falsches Backend")
    }
}
