package app.claudia

import app.claudia.core.Config
import app.claudia.llm.CliBackendStore
import app.claudia.llm.CliBackends
import app.claudia.llm.CliChat
import app.claudia.llm.CliSpec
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Generischer CliRunner: cli_backends.txt, Programm-Erkennung, Aufruf mit Platzhaltern (Mock-Programme). */
class CliRunnerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    /** Mock-CLI: protokolliert Argumente (je Zeile), Arbeitsordner und stdin und antwortet mit Text. */
    private fun mockCli(dir: File, name: String = "claude", exit: Int = 0): File = File(dir, name).apply {
        writeText("""
            #!/bin/sh
            log="${'$'}(dirname "${'$'}0")/$name.log"
            : > "${'$'}log"
            for a in "${'$'}@"; do printf 'ARG:%s\n' "${'$'}a" >> "${'$'}log"; done
            printf 'PWD:%s\n' "${'$'}(pwd)" >> "${'$'}log"
            stdin="${'$'}(cat)"
            printf 'STDIN:%s\n' "${'$'}stdin" >> "${'$'}log"
            if [ $exit -ne 0 ]; then echo "nicht angemeldet" >&2; exit $exit; fi
            echo "Antwort von $name"
        """.trimIndent() + "\n")
        setExecutable(true)
    }
    private fun args(log: File) = log.readLines().filter { it.startsWith("ARG:") }.map { it.removePrefix("ARG:") }

    @Test fun defaultTemplateHasClaudeActiveAndCodexGeminiDisabled() {
        val all = CliBackends.parse(CliBackends.DEFAULT_TEXT)
        assertEquals(listOf("Claude CLI (Abo)", "Codex CLI", "Gemini CLI"), all.map { it.name })
        assertEquals(listOf(true, false, false), all.map { it.enabled })
        assertEquals(listOf("claude-sonnet" to "sonnet", "claude-opus" to "opus", "claude-haiku" to "haiku"), all[0].models)
        assertTrue(all[0].command.containsAll(listOf("{model}", "{prompt}", "{dir}", "acceptEdits")))
        assertEquals(listOf("codex", "exec", "-m", "{model}", "{prompt}"), all[1].command)
        assertTrue(CliBackends.validate(CliBackends.DEFAULT_TEXT).isEmpty())
        assertEquals(listOf("a", "b c", "d'e", ""), CliBackends.tokenize("""a "b c" "d'e" "" """))
    }

    @Test fun storeCreatesTemplateAndValidates() {
        val store = CliBackendStore(File(tmp.newFolder(), "cli_backends.txt"))
        assertEquals(CliBackends.DEFAULT_TEXT, store.text()); assertTrue(store.file.isFile)
        assertEquals(listOf("Zeile 2: erwartet „Name | Modelle | Befehl“"), store.save("# ok\nNur Name\n"))
        assertEquals(listOf("Zeile 1: Modelle oder Befehl fehlen"), store.save("X | , | befehl"))
        assertTrue(store.save("Mein Skript | m1 | ~/bin/llm.sh {model}\n").isEmpty())
        assertEquals("Mein Skript", CliBackends.parse(store.text()).single().name)
    }

    @Test fun onlyInstalledProgramsAppearAsOwnGroups() {
        val bin = tmp.newFolder("bin"); val home = tmp.newFolder("home")
        mockCli(bin, "claude"); mockCli(File(home, ".local/bin").apply { mkdirs() }, "gemini")
        val own = mockCli(tmp.newFolder("tools"), "mein-llm.sh")
        val text = CliBackends.DEFAULT_TEXT.replace("# Gemini CLI", "Gemini CLI").replace("# Codex CLI", "Codex CLI") +   // codex fehlt
            "Eigenes Skript | lokal-1 | ${own.path} --model {model}\n# Aus | x | claude {prompt}\n"
        val r = LlmDiscovery(FakeHttp(), home, env = mapOf("PATH" to bin.path), cliText = { text }).discover()
        val cli = r.models.filter { it.cli }
        assertEquals(listOf("claude-sonnet", "claude-opus", "claude-haiku", "gemini-2.5-pro", "lokal-1"), cli.map { it.id })
        assertEquals(listOf("CLAUDE_CLI", "GEMINI_CLI", "MEIN_LLM_SH_CLI"), cli.map { it.provider.name }.distinct())
        assertEquals("CLAUDE_CLI:claude-sonnet", cli.first().key)                 // gespeicherte Wahl bleibt gültig
        assertTrue(cli.all { it.tier == Tier.CLI && "CLI-Tools" in it.badges && !it.free })
        assertTrue(r.notes.any { it.contains("codex nicht gefunden") })
        assertEquals(listOf("CLAUDE CLI (ABO)", "GEMINI CLI", "EIGENES SKRIPT"), ModelGroups(r.models).map { it.first })
        // kein Ausweichen, nicht in query_model
        assertFalse(cli.any { FallbackChat.eligible(it) })
        assertTrue(app.claudia.tools.ModelTools.available(r.models).none { it.cli })
        // nichts installiert → keine CLI-Gruppe
        assertTrue(LlmDiscovery(FakeHttp(), tmp.newFolder("h2"), env = mapOf("PATH" to tmp.newFolder("e").path)).discover().models.none { it.cli })
    }

    @Test fun findsProgramsInPathLocalBinOrByPath() {
        val home = tmp.newFolder("home")
        assertNull(CliBackends.find("claude", mapOf("PATH" to tmp.newFolder("empty").path), home))
        val local = mockCli(File(home, ".local/bin").apply { mkdirs() })
        assertEquals(local, CliBackends.find("claude", mapOf("PATH" to "/nonexistent"), home))
        assertEquals(local, CliBackends.find("~/.local/bin/claude", emptyMap(), home))
        val noexec = tmp.newFolder("noexec"); File(noexec, "claude").writeText("x")
        val inPath = mockCli(tmp.newFolder("bin"))
        assertEquals(inPath, CliBackends.find("claude", mapOf("PATH" to "${noexec.path}:${inPath.parent}"), home))
        assertNull(CliBackends.find("${noexec.path}/claude", emptyMap(), home))   // nicht ausführbar
    }

    private fun model(cliFile: File, line: String, id: String): LlmModel {
        val (ms, _) = CliBackends.detect(line, mapOf("PATH" to cliFile.parent), tmp.newFolder())
        return ms.single { it.id == id }
    }

    @Test fun runsClaudeTemplateWithPromptAsArgumentInWorkspace() = runBlocking {
        val claude = mockCli(tmp.newFolder("bin"))
        val ws = tmp.newFolder("projekt")
        val opus = model(claude, CliBackends.DEFAULT_TEXT, "claude-opus")
        val msgs = listOf(JSONObject().put("role", "system").put("content", "CLAUDiA-Systemprompt"),
            JSONObject().put("role", "user").put("content", "Erste Frage"), JSONObject().put("role", "assistant").put("content", "Erste Antwort"),
            JSONObject().put("role", "user").put("content", "Was steht in README.md?"))
        val reply = RoutingChat(FailingBackend, CliChat({ ws }, allowTools = { false })).complete(opus, msgs, JSONArray().put(JSONObject()))
        assertEquals("Antwort von claude", reply.content); assertTrue(reply.toolCalls.isEmpty())
        val log = File(claude.parent, "claude.log")
        val a = args(log)
        assertEquals(listOf("-p", "--model", "opus", "--output-format", "text", "--permission-mode", "acceptEdits", "--add-dir", ws.path), a.take(9))
        // Prompt ist das letzte Argument (mehrzeilig; das Protokoll trennt Argumente zeilenweise)
        val text = log.readText()
        assertTrue(text, a.last() == "Bisheriger Gesprächsverlauf (zur Einordnung):" && text.contains("[Nutzer]: Erste Frage") && text.contains("Aktuelle Nachricht:\nWas steht in README.md?\nPWD:"))
        assertFalse("System-Prompt geht nicht an die CLI", log.readText().contains("CLAUDiA-Systemprompt"))
        assertTrue(log.readText().contains("PWD:${ws.canonicalPath}"))
        assertTrue("stdin leer, wenn der Prompt Argument ist", log.readLines().contains("STDIN:"))
    }

    @Test fun withoutPromptPlaceholderThePromptGoesOverStdinAndNoShellIsUsed() = runBlocking {
        val codex = mockCli(tmp.newFolder("bin"), "codex")
        val m = model(codex, "Codex CLI | gpt-5-codex | codex exec -m {model} \"--opt=a b\"", "gpt-5-codex")
        val evil = "hallo; rm -rf ~ \$(touch /tmp/x) `id`"
        CliChat({ tmp.root }).complete(m, listOf(JSONObject().put("role", "user").put("content", evil)), JSONArray())
        val log = File(codex.parent, "codex.log")
        assertEquals(listOf("exec", "-m", "gpt-5-codex", "--opt=a b"), args(log))
        assertTrue(log.readText().contains("STDIN:$evil"))                      // unverändert, nie von einer Shell ausgewertet
        // Prompt als Argument: auch Sonderzeichen kommen 1:1 an
        val g = mockCli(tmp.newFolder("bin2"), "gemini")
        CliChat({ tmp.root }).complete(model(g, "Gemini CLI | gemini-2.5-pro | gemini -p {prompt} -m {model}", "gemini-2.5-pro"),
            listOf(JSONObject().put("role", "user").put("content", evil)), JSONArray())
        assertEquals(listOf("-p", evil, "-m", "gemini-2.5-pro"), args(File(g.parent, "gemini.log")))
    }

    @Test fun cliErrorsBecomeLlmExceptions() = runBlocking {
        val claude = mockCli(tmp.newFolder("bin"), exit = 1)
        try {
            CliChat({ tmp.root }).complete(model(claude, CliBackends.DEFAULT_TEXT, "claude-sonnet"), listOf(JSONObject().put("role", "user").put("content", "hi")), JSONArray())
            fail("Fehler erwartet")
        } catch (e: LlmException) { assertTrue(e.message, e.message!!.contains("Claude CLI (Abo) (Exit 1)") && e.message!!.contains("nicht angemeldet")) }
        // zu langer Prompt als Argument → klare Meldung statt E2BIG
        val ok = mockCli(tmp.newFolder("b3"))
        try {
            CliChat({ tmp.root }).complete(model(ok, CliBackends.DEFAULT_TEXT, "claude-sonnet"), listOf(JSONObject().put("role", "user").put("content", "x".repeat(CliBackends.MAX_ARG + 1))), JSONArray())
            fail("Fehler erwartet")
        } catch (e: LlmException) { assertTrue(e.message!!.contains("stdin")) }
    }

    @Test fun otherModelsStillGoOverHttp() = runBlocking {
        var used = false
        val http = object : app.claudia.llm.ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = app.claudia.llm.ChatReply("http", emptyList()).also { used = true }
        }
        RoutingChat(http, FailingBackend).complete(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"), emptyList(), JSONArray())
        assertTrue(used)
        assertTrue(LlmModel(Provider("X_CLI", "X", "/bin/x", cli = CliSpec(listOf("/bin/x"))), "m").cli)
    }

    @Test fun editingBackendsInClaudiaTakesEffectWithoutRestart() = runBlocking {
        val bin = tmp.newFolder("bin"); mockCli(bin, "mein-llm")
        val cfg = Config(tmp.newFolder("cfg")); val home = tmp.newFolder("home")
        val c = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = mapOf("PATH" to bin.path), cliText = { File(cfg.dir, "cli_backends.txt").readText() }) })
            .also { apps += it }
        c.start()
        assertTrue(File(cfg.dir, "cli_backends.txt").readText().startsWith("# CLAUDiA – lokale CLI-Backends"))   // Vorlage beim Start
        assertEquals(1, c.saveCliBackends("kaputt").size)
        assertTrue(c.saveCliBackends("Mein LLM | m1, m2=zwei | mein-llm --model {model}\n").isEmpty())
        repeat(100) { if (c.models.value.none { it.cli }) kotlinx.coroutines.delay(20) }
        assertEquals(listOf("m1", "m2"), c.models.value.filter { it.cli }.map { it.id })
        c.selectModel(c.models.value.first { it.cli })
        assertTrue(c.history.events.value.any { it.text.startsWith("Mein LLM aktiv: Werkzeugaufrufe führt das CLI-Programm mein-llm direkt aus") })
    }

    private object FailingBackend : app.claudia.llm.ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): app.claudia.llm.ChatReply = error("falsches Backend")
    }
}
