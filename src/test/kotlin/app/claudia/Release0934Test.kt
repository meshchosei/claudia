package app.claudia

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.claudia.Claudia.SettingsPage
import app.claudia.agent.ContextWindow
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SetupBackup
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.ConfirmationGate
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.DOCTOR_ROW
import app.claudia.ui.DOCTOR_RUN
import app.claudia.ui.ROLE_PREFIX
import app.claudia.ui.SETTINGS_NAV_PREFIX
import app.claudia.ui.SECTION_PREFIX
import app.claudia.ui.TEMPLATE_USE
import app.claudia.ui.nextScheduleFor
import app.claudia.ui.CloneMonitorRow
import app.claudia.ui.cloneMonitorLines
import app.claudia.ui.MONITOR_CHECK
import app.claudia.ui.MONITOR_ROW
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.time.LocalDateTime

/** v0.9.34: Klon-Status in CLAUDiA-KLONE, Agenten-Profile, Komplett-Backup, Sitzungssuche/Vorlagen/Verdichten, System-Doctor. */
class Release0934Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun claudia(config: Config = Config(tmp.newFolder())) = Claudia(config, JdkHttp(), object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
    }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
        autoFollowUp = false, instancesDir = tmp.newFolder(), gui = true).also { apps += it }

    private fun clone(name: String, port: Int = 1) = SecureClone(name, "geheim-$name", Long.MAX_VALUE, "amd64", port)

    @Test fun versionIs0934() {
        assertEquals("1.5.1", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"1.5.1\""))
        assertEquals("# CLAUDiA v1.5.1", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 1.5.1"))
        val page = File("docs/index.html").readText()
        assertTrue(page.contains("\"softwareVersion\": \"1.5.1\""))
        assertTrue(page.contains("claudia_1.5.1_amd64.deb"))
    }

    // ---------------------------------------------------------------- Agenten-Profile

    @Test fun rolesFilterConfirmations() {
        assertTrue(AgentRole.CODE_WORKSHOP.permits("write_file"))
        assertFalse(AgentRole.RESEARCH_NEWS.permits("write_file"))
        assertFalse(AgentRole.RESEARCH_NEWS.permits("run_shell"))
        assertTrue(AgentRole.RESEARCH_NEWS.permits("fetch_url"))
        assertFalse(AgentRole.CAREFUL_REVIEWER.permits("read_file"))
        assertEquals(AgentRole.CAREFUL_REVIEWER, AgentRole.parse("careful_reviewer"))
        assertEquals(AgentRole.DEFAULT, AgentRole.parse("unbekannt"))
        assertEquals(AgentRole.DEFAULT, AgentRole.parse(null))
    }

    @Test fun roleIsPersistedAndGatesBeforeDialog() = runBlocking {
        val cfg = Config(tmp.newFolder())
        val app = claudia(cfg)
        var asked = 0
        app.gate = ConfirmationGate { asked++; true }
        val req = ConfirmRequest("write_file", "Datei schreiben")
        assertTrue(app.roleGate(app.activeTab.value, req)); assertEquals(1, asked)
        app.setAgentRole(AgentRole.CAREFUL_REVIEWER)
        assertFalse(app.roleGate(app.activeTab.value, req)); assertEquals(1, asked)     // kein Dialog
        assertTrue(app.history.events.value.any { it.text.contains("write_file abgelehnt") })
        assertTrue(app.systemPrompt().contains("Vorsichtiger Prüfer"))
        assertEquals("CAREFUL_REVIEWER", Config(cfg.dir)[AgentRole.KEY])
        app.setAgentRole(AgentRole.CODE_WORKSHOP)
        assertNull(Config(cfg.dir)[AgentRole.KEY])                                       // Standard wird nicht gespeichert
        assertFalse(app.systemPrompt().contains("AKTIVES PROFIL"))
    }

    // ---------------------------------------------------------------- Vorlagen, Suche, Verdichten

    @Test fun templatesPersist() {
        val f = File(tmp.newFolder(), "prompt_templates.json")
        val s = PromptTemplateStore(f)
        assertEquals(PromptTemplateStore.DEFAULTS, s.list.value)
        val t = s.save(PromptTemplate("t1", "  Wetter ", "Wie wird das Wetter in Berlin?", AgentRole.RESEARCH_NEWS.name))
        assertEquals("Wetter", t.title)
        s.remove("tpl-code-review")
        val again = PromptTemplateStore(f).list.value
        assertTrue(again.any { it.id == "t1" && it.role == "RESEARCH_NEWS" })
        assertTrue(again.none { it.id == "tpl-code-review" })
        assertTrue(runCatching { s.save(PromptTemplate("t2", "", "x")) }.isFailure)
    }

    @Test fun insertIsConsumedOnce() {
        val app = claudia()
        app.openSettings(SettingsPage.AGENT_ROLES)
        app.insertIntoInput("Hallo Vorlage")
        assertNull(app.settings.value)
        assertEquals("Hallo Vorlage", app.consumeInsert())
        assertNull(app.consumeInsert())
    }

    @Test fun compactKeepsRecentTurnsAndArchivesRest() {
        val app = claudia()
        val conv = app.activeTab.value.agent.conversation
        for (i in 1..4) {
            conv += JSONObject().put("role", "user").put("content", "Frage $i zu Kotlin")
            conv += JSONObject().put("role", "assistant").put("content", "Antwort $i")
        }
        assertEquals(4, app.compactChat(keepTurns = 2))
        assertEquals("system", conv.first().getString("role"))
        assertTrue(conv.first().getString("content").startsWith(ContextWindow.SUMMARY_HEAD))
        assertEquals(listOf("Frage 3 zu Kotlin", "Antwort 3", "Frage 4 zu Kotlin", "Antwort 4"), conv.drop(1).map { it.getString("content") })
        assertTrue(app.archive.search("Frage 1 Kotlin").isNotEmpty())                    // Volltext liegt im Archiv
        assertEquals(0, app.compactChat(keepTurns = 2))                                  // nichts mehr zu tun
    }

    // ---------------------------------------------------------------- Klon-Monitor

    @Test fun nextRunCalculation() {
        val mon10 = LocalDateTime.of(2026, 12, 7, 10, 0)                                  // Montag
        val fixed = Schedule("s1", "Bericht", "p", time = "09:00")
        assertEquals(mon10, ScheduleRules.nextRun(fixed, mon10))                          // fällig (Nachholfenster)
        assertEquals(LocalDateTime.of(2026, 12, 8, 9, 0), ScheduleRules.nextRun(fixed.copy(lastRunDate = "2026-12-07"), mon10))
        assertEquals(LocalDateTime.of(2026, 12, 7, 18, 30), ScheduleRules.nextRun(fixed.copy(time = "18:30"), mon10))
        val weekend = fixed.copy(days = Schedule.Days.WEEKEND)
        assertEquals(LocalDateTime.of(2026, 12, 12, 9, 0), ScheduleRules.nextRun(weekend, mon10))
        assertNull(ScheduleRules.nextRun(fixed.copy(enabled = false), mon10))
        assertNull(ScheduleRules.nextRun(fixed.copy(mode = Schedule.Mode.RESULT, clone = "box"), mon10))
    }

    @Test fun monitorPicksEarliestTaskOfClone() {
        val now = LocalDateTime.of(2026, 12, 7, 10, 0)
        val box = clone("box")
        val list = listOf(
            Schedule("a", "Abend", "p", target = "box", time = "20:00"),
            Schedule("b", "Mittag", "p", target = "BOX", time = "12:00"),
            Schedule("c", "Fremd", "p", target = "andere", time = "11:00"),
            Schedule("d", "Folge", "p", mode = Schedule.Mode.RESULT, clone = "box"))
        val next = nextScheduleFor(box, list, now)
        assertEquals("Mittag", next?.first?.name)
        assertEquals(LocalDateTime.of(2026, 12, 7, 12, 0), next?.second)
        assertEquals("Folge", nextScheduleFor(box, list.filter { it.id == "d" }, now)?.first?.name)
        assertNull(nextScheduleFor(clone("leer"), list, now))
    }

    @Test fun compactStatusLineWithoutNoTaskHint() {
        val t = LocalDateTime.of(2026, 12, 7, 10, 15, 42)
        val box = clone("box", 47950)
        assertEquals(listOf("127.0.0.1:47950 · geprüft 10:15:42"), cloneMonitorLines(CloneMonitorRow(box, true, t, null)))
        assertEquals(listOf("127.0.0.1:47950"), cloneMonitorLines(CloneMonitorRow(box, null, null, null)))   // noch nicht geprüft
        val s = Schedule("s", "Bericht", "p", target = "box", time = "12:00")
        val lines = cloneMonitorLines(CloneMonitorRow(box, true, t, s to LocalDateTime.of(2026, 12, 7, 12, 0)))
        assertEquals(2, lines.size); assertTrue(lines[1].startsWith("Nächster Auftrag: Bericht"))
        assertFalse(lines.any { "Kein Auftrag" in it })
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun cloneStatusLivesInClonesCardOnly() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        c.secureClones.add(clone("box", 47950))
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        assertTrue(onAllNodesWithText("KLON-MONITOR", substring = true).fetchSemanticsNodes().isEmpty())
        assertEquals(1, onAllNodesWithContentDescription(MONITOR_CHECK).fetchSemanticsNodes().size)       // ↻ in CLAUDiA-KLONE
        waitUntil(10_000) { onAllNodesWithText("127.0.0.1:47950 · geprüft", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, onAllNodesWithContentDescription(MONITOR_ROW + "box").fetchSemanticsNodes().size)
        onNodeWithContentDescription(MONITOR_CHECK).performClick(); waitForIdle()
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        assertTrue(onAllNodesWithText("KLON-MONITOR", substring = true).fetchSemanticsNodes().isEmpty())
        // Seitenleiste + Klon-Eintrag in den Einstellungen – je genau eine Zusatzzeile, keine eigene Monitor-Ansicht
        assertEquals(2, onAllNodesWithContentDescription(MONITOR_ROW + "box").fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithText("Kein Auftrag geplant").fetchSemanticsNodes().isEmpty())
    }

    // ---------------------------------------------------------------- Komplett-Backup

    @Test fun completeBackupCarriesSchedulesTemplatesAndEncryptedClones() {
        val src = claudia()
        src.schedules.save(Schedule("s1", "Bericht", "Bericht schreiben", time = "07:30"))
        src.templates.save(PromptTemplate("t1", "Wetter", "Wetter Berlin?"))
        src.secureClones.add(clone("box", 47950))
        src.setAgentRole(AgentRole.RESEARCH_NEWS)
        val pw = "langes-passwort".toCharArray()

        val plain = File(tmp.root, "plain.zip")
        val p = SetupBackup.export(src.config, plain, SetupBackup.KeyMode.OMIT)
        assertTrue(p.files.containsAll(listOf("schedules.json", "prompt_templates.json")))
        assertFalse("Klone nie unverschlüsselt", SetupBackup.CLONES in p.files)

        val enc = File(tmp.root, "enc.zip")
        val e = src.exportSetup(enc, SetupBackup.KeyMode.ENCRYPTED, pw)
        assertTrue(SetupBackup.CLONES in e.files)
        assertFalse(String(enc.readBytes(), Charsets.ISO_8859_1).contains("geheim-box"))
        assertTrue(SetupBackup.needsPassword(enc))

        val dst = claudia()
        dst.importSetup(enc, pw)
        assertEquals(listOf("box"), dst.secureClones.list.value.map { it.name })
        assertEquals("Bericht", dst.schedules.get("s1")?.name)
        assertTrue(dst.templates.list.value.any { it.id == "t1" })
        assertEquals(AgentRole.RESEARCH_NEWS, dst.agentRole.value)

        val noPw = claudia()
        noPw.importSetup(enc, null)                                                       // ohne Passwort: Klone übersprungen
        assertTrue(noPw.secureClones.list.value.isEmpty())
        assertTrue(runCatching { claudia().importSetup(enc, "falsches-passwort".toCharArray()) }.isFailure)
    }

    // ---------------------------------------------------------------- System-Doctor

    @Test fun doctorHelpers() {
        val bin = tmp.newFolder("bin")
        File(bin, "fakecmd").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        assertEquals(File(bin, "fakecmd").path, SystemDoctor.which("fakecmd", bin.path))
        assertNull(SystemDoctor.which("gibtsnicht", bin.path))
        assertEquals(SystemDoctor.Level.OK, SystemDoctor.writable("Ordner", "x", tmp.newFolder()).level)
        assertEquals(0, tmp.root.walkTopDown().count { it.name.startsWith(".doctor-") })
        ServerSocket(0).use { s -> assertTrue(SystemDoctor.tcpOpen("127.0.0.1", s.localPort)) }
        assertFalse(SystemDoctor.tcpOpen("127.0.0.1", 0))
        assertEquals(SystemDoctor.Level.FAIL, SystemDoctor.url("g", "n", "kein url", SystemDoctor.Level.FAIL).level)
    }

    /** Mini-Klon: beantwortet initialize, tools/list (clone_status) und clone_status mit [version]. */
    private fun fakeClone(version: String): com.sun.net.httpserver.HttpServer =
        com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/mcp") { ex ->
                val req = JSONObject(ex.requestBody.readBytes().decodeToString())
                val result = when (req.optString("method")) {
                    "initialize" -> JSONObject().put("serverInfo", JSONObject().put("name", "claudia"))
                    "tools/list" -> JSONObject().put("tools", JSONArray().put(JSONObject().put("name", "clone_status")))
                    "tools/call" -> if (req.getJSONObject("params").optString("name") == "clone_status")
                        JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text")
                            .put("text", JSONObject().put("version", version).put("status", "ready").toString())))
                        else JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "Unbekanntes Werkzeug"))).put("isError", true)
                    else -> null
                }
                val body = (if (result == null) "" else JSONObject().put("jsonrpc", "2.0").put("id", req.opt("id")).put("result", result).toString()).toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(if (result == null) 202 else 200, if (body.isEmpty()) -1 else body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }

    @Test fun doctorVersionStatus() {
        assertEquals(SystemDoctor.Level.WARN to "v0.9.31 – ältere Version, Update nötig", SystemDoctor.versionStatus("0.9.31", "0.9.36"))
        assertEquals(SystemDoctor.Level.OK to "v0.9.36 – aktuell", SystemDoctor.versionStatus("v0.9.36", "0.9.36"))
        assertEquals(SystemDoctor.Level.OK, SystemDoctor.versionStatus("0.10.0", "0.9.36").first)
        assertEquals(SystemDoctor.Level.WARN to "Version unbekannt", SystemDoctor.versionStatus(null, "0.9.36"))
        val ok = SystemDoctor.cloneCheck(SystemDoctor.CloneProbe("bunker", "192.168.1.5:47950", true, true, "0.9.31"), "0.9.36")
        assertEquals("192.168.1.5:47950 erreichbar (v0.9.31 – ältere Version, Update nötig)", ok.detail)
        assertEquals(SystemDoctor.Level.FAIL, SystemDoctor.cloneCheck(SystemDoctor.CloneProbe("x", "h:1", false, false, null, tunnel = true)).level)
        assertEquals(SystemDoctor.Level.WARN, SystemDoctor.cloneCheck(SystemDoctor.CloneProbe("x", "h:1", true, false, null, "HTTP 500")).level)
    }

    @Test fun doctorChecksAllClonesWithVersion() {
        val app = claudia()
        val old = fakeClone("0.9.31"); val cur = fakeClone(AppVersion.NAME)
        try {
            // ungesicherter LAN-/Remote-Klon (remotes.json) mit alter Version, abgesicherter Klon aktuell, einer offline
            app.remotes.add(RemoteInstance.of("127.0.0.1", old.address.port, "tok-bunker-0123456789", "bunker"))
            app.secureClones.add(clone("v05", cur.address.port))
            app.secureClones.add(clone("aus", 1))
            val r = SystemDoctor.run(app).filter { it.group == "Klone" }
            val bunker = r.single { it.name == "bunker" }
            assertEquals(SystemDoctor.Level.WARN, bunker.level)
            assertTrue(bunker.detail, bunker.detail.endsWith("erreichbar (v0.9.31 – ältere Version, Update nötig)"))
            val v05 = r.single { it.name == "claudia-clone-v05" }
            assertEquals(SystemDoctor.Level.OK, v05.level)
            assertTrue(v05.detail, v05.detail.endsWith("erreichbar (v${AppVersion.NAME} – aktuell)"))
            assertEquals(SystemDoctor.Level.FAIL, r.single { it.name == "claudia-clone-aus" }.level)
            assertEquals(3, r.size)
        } finally { old.stop(0); cur.stop(0) }
    }

    @Test fun doctorReportsClonesAndFolders() {
        val app = claudia()
        app.secureClones.add(clone("aus", 1))
        val r = SystemDoctor.run(app)
        assertEquals(SystemDoctor.Level.FAIL, r.single { it.group == "Klone" && it.name == "claudia-clone-aus" }.level)
        assertEquals(SystemDoctor.Level.OK, r.single { it.name == "Konfiguration" }.level)
        assertTrue(r.any { it.group == "LLM-Backends" && it.name == "Ollama" })
        assertEquals(SystemDoctor.Level.OK, SystemDoctor.run(claudia()).single { it.group == "Klone" }.level)   // keine Klone → OK
        // Claude Code steht jetzt im eigenen Abschnitt (nicht mehr als „Claude CLI“ unter LLM-Backends)
        assertEquals(SystemDoctor.HARNESSES.size, r.count { it.group == SystemDoctor.HARNESS_GROUP })
        assertTrue(r.any { it.group == SystemDoctor.HARNESS_GROUP && it.name == "Claude Code (claude)" })
        assertFalse(r.any { it.group == "LLM-Backends" && it.name.startsWith("Claude") })
    }

    // ---------------------------------------------------------------- CLI-Agenten / Harnesses

    private fun script(dir: File, name: String, body: String): File =
        File(dir.apply { mkdirs() }, name).apply { writeText("#!/bin/sh\n$body\n"); setExecutable(true) }

    @Test fun cliPathsFindClaudeOutsideDesktopPath() {
        val home = tmp.newFolder("h")
        val empty = mapOf("PATH" to tmp.newFolder("leer").path)
        assertNull(app.claudia.llm.CliPaths.find("claude", empty, home))
        // npm-global, ~/.claude/local, nvm (neueste Version zuerst), volta, fnm, Login-Shell-/Systemordner (extra)
        val npm = script(File(home, ".npm-global/bin"), "claude", "echo npm")
        assertEquals(npm, app.claudia.llm.CliPaths.find("claude", empty, home))
        assertEquals(npm, app.claudia.llm.CliBackends.find("claude", empty, home))                     // CLI-Backend nutzt dieselbe Suche
        script(File(home, ".nvm/versions/node/v18.19.0/bin"), "codex", "echo alt")
        val nvmNew = script(File(home, ".nvm/versions/node/v20.11.1/bin"), "codex", "echo neu")
        assertEquals(nvmNew, app.claudia.llm.CliPaths.find("codex", empty, home))
        assertEquals(script(File(home, ".claude/local"), "hermes", "true"), app.claudia.llm.CliPaths.find("hermes", empty, home))
        assertEquals(script(File(home, ".volta/bin"), "gemini", "true"), app.claudia.llm.CliPaths.find("gemini", empty, home))
        assertEquals(script(File(home, ".local/share/fnm/node-versions/v22.1.0/installation/bin"), "opencode", "true"),
            app.claudia.llm.CliPaths.find("opencode", empty, home))
        val login = tmp.newFolder("login-bin")
        val aider = script(login, "aider", "true")
        assertNull(app.claudia.llm.CliPaths.find("aider", empty, home))
        assertEquals(aider, app.claudia.llm.CliPaths.find("aider", empty, home, listOf(login)))
        // PATH der eigenen Umgebung hat Vorrang
        val own = script(tmp.newFolder("own"), "claude", "echo own")
        assertEquals(own, app.claudia.llm.CliPaths.find("claude", mapOf("PATH" to own.parent), home))
        // Login-Shell-Ausgabe: nur der markierte Teil zählt (Startdateien dürfen etwas ausgeben)
        assertEquals("/a/bin:/b/bin", app.claudia.llm.CliPaths.parseMarked("Willkommen!\n__CLAUDIA_PATH__/a/bin:/b/bin__END__\n"))
        assertEquals("", app.claudia.llm.CliPaths.parseMarked("kein Marker"))
        assertTrue(app.claudia.llm.CliPaths.compareVersions("v20.11.1", "v9.0.0") > 0)
        // CLI-Backends finden claude jetzt auch ohne PATH-Eintrag
        val (ms, _) = app.claudia.llm.CliBackends.detect(app.claudia.llm.CliBackends.DEFAULT_TEXT, empty, home)
        assertTrue(ms.any { it.id == "claude-sonnet" && it.provider.cli!!.command.first() == npm.path })
    }

    @Test fun cliVersionFindsHelpersNextToProgram() {
        // npm-Skripte mit `#!/usr/bin/env node`: node liegt im selben Ordner (nvm) – der kommt vorn in den PATH
        val dir = tmp.newFolder("nvm-bin")
        script(dir, "fakenode", "echo '2.0.14 (Claude Code)'")
        val claude = script(dir, "claude", "fakenode")
        assertEquals("2.0.14 (Claude Code)", app.claudia.llm.CliPaths.version(claude))
        assertNull(app.claudia.llm.CliPaths.version(script(dir, "kaputt", "exit 3")))
    }

    @Test fun doctorVersionLabels() {
        assertEquals("Claude Code 2.0.14", SystemDoctor.versionLabel("Claude Code", "2.0.14 (Claude Code)"))
        assertEquals("codex-cli 0.46.0", SystemDoctor.versionLabel("OpenAI Codex CLI", "codex-cli 0.46.0"))
        assertEquals("Gemini CLI 0.9.0", SystemDoctor.versionLabel("Gemini CLI", "0.9.0"))
        assertEquals("OpenCode 1.0.3", SystemDoctor.versionLabel("OpenCode", "v1.0.3"))
        val h = SystemDoctor.Harness("Claude Code", "claude")
        assertEquals(SystemDoctor.Level.INFO, SystemDoctor.harnessCheck(h, null, null).level)
        assertEquals("nicht installiert (optional)", SystemDoctor.harnessCheck(h, null, null).detail)
        assertEquals(SystemDoctor.Level.WARN, SystemDoctor.harnessCheck(h, null, null, "Claude CLI (Abo)").level)
        assertEquals(SystemDoctor.Level.WARN, SystemDoctor.harnessCheck(h, "/x/claude", null).level)
    }

    @Test fun doctorFindsClaudeCodeAndHarnesses() {
        val home = tmp.newFolder("home")
        val claude = script(File(home, ".local/bin"), "claude", "echo '2.0.14 (Claude Code)'")
        val codex = script(File(home, ".nvm/versions/node/v20.11.1/bin"), "codex", "echo 'codex-cli 0.46.0'")
        val gemini = script(File(home, ".npm-global/bin"), "gemini", "exit 1")                   // ohne Version
        val sys = tmp.newFolder("usr-local-bin")
        val ag = script(sys, "antigravity", "printf '1.11.2\\nabc123\\nx64\\n'")
        val backends = app.claudia.llm.CliBackends.parse("Aider-Test | m | aider --model {model}")
        val r = SystemDoctor.harnesses(mapOf("PATH" to tmp.newFolder("desktop").path), home, listOf(sys), backends)
        assertEquals(SystemDoctor.HARNESSES.size, r.size)
        assertTrue(r.all { it.group == SystemDoctor.HARNESS_GROUP })
        fun row(p: String) = r.single { it.name.endsWith("($p)") }
        assertEquals(SystemDoctor.Level.OK, row("claude").level)
        assertEquals("${claude.path} (Claude Code 2.0.14)", row("claude").detail)
        assertEquals("${codex.path} (codex-cli 0.46.0)", row("codex").detail)
        assertEquals(SystemDoctor.Level.WARN, row("gemini").level)
        assertEquals("${gemini.path} (Version nicht ermittelbar)", row("gemini").detail)
        assertEquals("${ag.path} (Antigravity 1.11.2)", row("antigravity").detail)
        assertEquals(SystemDoctor.Level.WARN, row("aider").level)                                // fehlt, aber als Backend eingetragen
        assertEquals(SystemDoctor.Level.INFO, row("hermes").level)
        assertEquals("nicht installiert (optional)", row("opencode").detail)
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun doctorRowsWrapInsteadOfEllipsis() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 400, height = 800) {
        val long = SystemDoctor.Check("Klone", "bunker", SystemDoctor.Level.WARN,
            "192.168.178.20:47950 erreichbar (v0.9.31 – ältere Version, Update nötig) über einen sehr langen Pfad /home/nutzer/.nvm/versions/node/v20.11.1/bin")
        val short = SystemDoctor.Check("Klone", "kurz", SystemDoctor.Level.OK, "ok")
        setContent { ClaudiaTheme(false) { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.width(220.dp)) {
            app.claudia.ui.DoctorRow(long); app.claudia.ui.DoctorRow(short) } } }
        waitForIdle()
        val hLong = onNodeWithContentDescription(DOCTOR_ROW + "bunker: WARN").fetchSemanticsNode().size.height
        val hShort = onNodeWithContentDescription(DOCTOR_ROW + "kurz: OK").fetchSemanticsNode().size.height
        assertTrue("lang=$hLong kurz=$hShort", hLong >= hShort * 3)                               // mehrere Zeilen statt „…“
        onAllNodesWithText("Update nötig", substring = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
    }

    // ---------------------------------------------------------------- Oberfläche

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun settingsPagesWork() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        c.templates.save(PromptTemplate("t9", "Recherche-Test", "Suche News zu Kotlin", AgentRole.RESEARCH_NEWS.name))
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.AGENT_ROLES); waitForIdle()
        onNodeWithContentDescription(ROLE_PREFIX + AgentRole.CAREFUL_REVIEWER.name).performScrollTo().performClick(); waitForIdle()
        assertEquals(AgentRole.CAREFUL_REVIEWER, c.agentRole.value)
        onNodeWithContentDescription(TEMPLATE_USE + "Recherche-Test").performScrollTo().performClick(); waitForIdle()
        assertEquals(AgentRole.RESEARCH_NEWS, c.agentRole.value)
        assertNull(c.settings.value)                                                      // Overlay zu, Text im Eingabefeld
        assertEquals("Suche News zu Kotlin", c.activeTab.value.draft)

        c.openSettings(SettingsPage.SYSTEM_DOCTOR); waitForIdle()
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "System-Check").performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription(DOCTOR_RUN).performClick()
        waitUntil(30_000) { onAllNodesWithContentDescription(DOCTOR_ROW + "Konfiguration: OK").fetchSemanticsNodes().isNotEmpty() }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun memoryMovedToProfilesAndSessions() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        assertEquals("Klone", SettingsPage.CLONES.title)
        assertEquals("Profile & Sitzungen", SettingsPage.AGENT_ROLES.title)
        assertFalse(SettingsPage.values().any { "Gedächtnis" in it.title })
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(SECTION_PREFIX + "CLAUDiA-KLONE").assertExists()
        assertTrue(onAllNodesWithContentDescription(SECTION_PREFIX + "GEDÄCHTNIS").fetchSemanticsNodes().isEmpty())
        onNodeWithContentDescription(SETTINGS_NAV_PREFIX + "Profile & Sitzungen").performClick(); waitForIdle()
        onNodeWithContentDescription(SECTION_PREFIX + "GEDÄCHTNIS").assertExists()
        onNodeWithContentDescription("✎ Global: 0/40 Fakten").performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription("✎ Projekt: 0/40 Fakten").performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription(ROLE_PREFIX + AgentRole.CODE_WORKSHOP.name).performScrollTo().assertIsDisplayed()
    }
}
