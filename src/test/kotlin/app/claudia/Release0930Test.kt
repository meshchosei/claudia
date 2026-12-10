package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.peer.CloneTaskStore
import app.claudia.peer.CloneTasks
import app.claudia.peer.Takt
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

/** v0.9.30: feste Start-Uhrzeit (Taktanker), Bearbeiten ohne Zeitplan-Verlust, Auslöser „Nach Klon-Ergebnis“. */
class Release0930Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val zone = ZoneId.of("Europe/Berlin")
    private fun ms(m: Int, d: Int, h: Int, min: Int = 0) = LocalDateTime.of(2026, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
    private fun store(file: File = File(tmp.newFolder(), "schedules.json")) = CloneTaskStore(file) { zone }

    /** Instanz mit Fake-Modell; merkt sich die Nutzer-Nachrichten und antwortet [answer]. */
    private fun instance(dir: File, gui: Boolean, answer: String, prompts: MutableList<String> = CopyOnWriteArrayList()) =
        Claudia(Config(tmp.newFolder()), JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                prompts += messages.last().optString("content")
                return ChatReply(answer, emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
            autoFollowUp = false, instancesDir = dir, gui = gui).also {
            apps += it; it.setWorkspace(tmp.newFolder()); it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")); it.startServer()
            it.desktopNotify = { _, _ -> }
        }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!cond()) { if (System.currentTimeMillis() > end) throw AssertionError("Zeitüberschreitung: $what"); Thread.sleep(20) }
    }

    @Test fun startAtAnchorsTheIntervalWithoutDrift() {
        val file = File(tmp.newFolder(), "schedules.json")
        val s = store(file)
        val t = s.add("Takt", "uptime", 120, null, startNow = false, now = ms(12, 8, 7, 15), startAt = "08:00")
        assertEquals(ms(12, 8, 8), t.nextRunMs)
        assertTrue(s.due(ms(12, 8, 7, 59)).isEmpty())
        // verspätete Läufe verschieben das Raster nicht
        listOf(ms(12, 8, 8, 7) to ms(12, 8, 10), ms(12, 8, 10, 59) to ms(12, 8, 12), ms(12, 8, 12) to ms(12, 8, 14),
            ms(12, 8, 23, 1) to ms(12, 9, 0), ms(12, 11, 9, 30) to ms(12, 11, 10)).forEach { (ran, next) ->
            s.advance(t.id, ran)
            assertEquals(next, s.get(t.id)!!.nextRunMs)
        }
        assertEquals("08:00", CloneTaskStore(file) { zone }.get(t.id)!!.startAt)
        // mitten am Tag angelegt: nächster Rasterpunkt, nicht erst morgen
        assertEquals(ms(12, 8, 10, 5), s.add(null, "x", 120, null, false, ms(12, 8, 9, 15), "08:05").nextRunMs)
        // genau zur Uhrzeit angelegt: sofort fällig
        assertEquals(ms(12, 8, 8), s.add(null, "y", 120, null, false, ms(12, 8, 8), "08:00").nextRunMs)
        assertTrue(runCatching { s.add(null, "z", 60, null, false, 0, "8 Uhr") }.isFailure)
    }

    @Test fun anchorKeepsWallClockAcrossDaylightSaving() {
        // Umstellung am 29.03.2026 und 25.10.2026
        listOf(3 to 28, 10 to 24).forEach { (m, d) ->
            val anchor = Takt.anchor("08:00", ms(m, d, 7), zone)
            assertEquals(ms(m, d + 1, 8), Takt.next("08:00", anchor, 1440, ms(m, d, 8), zone))
        }
        // Viertelstundentakt läuft auch in der doppelten Stunde weiter
        var at = ms(10, 25, 1, 45)
        val anchor = Takt.anchor("00:00", ms(10, 24, 12), zone)
        repeat(12) { val next = Takt.next("00:00", anchor, 15, at, zone); assertEquals(15 * 60_000L, next - at); at = next }
    }

    @Test fun editingKeepsTheScheduleUnlessTimeChanges() {
        val s = store()
        val a = s.add("Anker", "uptime", 120, null, false, ms(12, 8, 7), "08:00")
        val b = s.add("Frei", "df -h", 60, "m", false, ms(12, 8, 7))
        val later = ms(12, 8, 9, 17)
        // Text, Name, Modell oder dieselben Zeitwerte: Termin und Anker bleiben
        val a2 = s.edit(a.id, later, name = "Neu", prompt = "uptime -p", intervalMin = 120, startAt = "08:00")!!
        assertEquals(a.nextRunMs, a2.nextRunMs); assertEquals(a.anchorMs, a2.anchorMs); assertEquals("uptime -p", a2.prompt)
        val b2 = s.edit("Frei", later, prompt = "df", model = "")!!
        assertEquals(b.nextRunMs, b2.nextRunMs); assertEquals(null, b2.model)
        // Intervall geändert: Anker-Uhrzeit bleibt, neuer Rasterpunkt
        assertEquals(ms(12, 8, 11), s.edit(a.id, later, intervalMin = 180)!!.nextRunMs)
        // neue Start-Uhrzeit
        assertEquals(ms(12, 8, 9, 30), s.edit(a.id, later, startAt = "06:30")!!.nextRunMs)
        // Anker entfernt: Termin bleibt
        val free = s.edit(a.id, later, startAt = "")!!
        assertEquals(null, free.startAt); assertEquals(ms(12, 8, 9, 30), free.nextRunMs)
        assertEquals(null, s.edit("gibt-es-nicht", later))
        assertTrue(runCatching { s.edit(a.id, later, intervalMin = 0) }.isFailure)
    }

    @Test fun scheduleTaskPassesStartAtAndUpdatesInPlace() = runBlocking {
        val dir = tmp.newFolder()
        val clone = instance(dir, gui = false, answer = "ok")
        val mother = instance(dir, gui = true, answer = "ok")
        mother.peers.refresh()
        val tool = mother.tools["schedule_task"]!!
        fun args(action: String) = JSONObject().put("instance", clone.instances.selfId).put("action", action)

        val add = tool.run(args("add").put("prompt", "uptime").put("name", "Takt").put("interval_minutes", 120).put("start_at", "08:00"))
        assertFalse(add.text, add.isError)
        val t = clone.cloneTasks.list.value.single()
        assertEquals("08:00", t.startAt)
        assertTrue("ohne start_now kein Sofortlauf", t.nextRunMs >= t.createdMs)
        // leere Felder des Modells ändern nichts
        val up = tool.run(args("update").put("id", "Takt").put("prompt", "uptime -p").put("start_at", "").put("model", "").put("interval_minutes", 0))
        assertFalse(up.text, up.isError)
        val u = clone.cloneTasks.list.value.single()
        assertEquals(t.id, u.id); assertEquals("uptime -p", u.prompt); assertEquals("08:00", u.startAt); assertEquals(t.nextRunMs, u.nextRunMs)
        assertFalse(tool.run(args("update").put("id", t.id).put("start_at", "none")).isError)
        assertEquals(null, clone.cloneTasks.list.value.single().startAt)
        assertTrue(tool.run(args("add").put("prompt", "x").put("interval_minutes", 5).put("start_at", "25:00")).isError)
        assertTrue(CloneTasks.UPDATE in HEADLESS_ADMIN_TOOLS)
        assertTrue(tool.confirmation(args("update").put("id", "Takt").put("prompt", "neu"))!!.toString().contains("prompt=neu"))
    }

    @Test fun editingALocalScheduleKeepsItsRunData() {
        val s = ScheduleStore(File(tmp.newFolder(), "schedules.json"))
        val old = s.save(Schedule("a", "A", "p", time = "08:00"))
        s.update("a") { it.copy(lastRunDate = "2026-12-08", lastResult = "fertig") }
        s.save(old.copy(prompt = "q"))                       // Formular wurde vor dem Lauf geöffnet
        assertEquals("2026-12-08", s.get("a")!!.lastRunDate); assertEquals("fertig", s.get("a")!!.lastResult)
        val r = Schedule("r", "Folge", "p", mode = Schedule.Mode.RESULT, clone = "bunker")
        s.save(r)
        assertEquals("bunker", ScheduleStore(s.file).get("r")!!.clone)
        assertFalse(ScheduleRules.due(r, LocalDateTime.of(2026, 12, 8, 8, 0)))
        assertTrue(runCatching { r.copy(clone = " ").validate() }.isFailure)
        assertTrue(runCatching { r.copy(target = "bunker").validate() }.isFailure)
    }

    @Test fun cloneAnswerTriggersTheLocalFollowUp() = runBlocking {
        val dir = tmp.newFolder()
        val clone = instance(dir, gui = false, answer = "frei: 42 GB")
        val prompts = CopyOnWriteArrayList<String>()
        val mother = instance(dir, gui = true, answer = "gespeichert", prompts = prompts)
        mother.peers.refresh()
        val id = clone.instances.selfId
        mother.schedules.save(Schedule("f", "Speichern", "Speichere das Ergebnis.", mode = Schedule.Mode.RESULT, clone = id))
        mother.schedules.save(Schedule("o", "Anderer", "nie", mode = Schedule.Mode.RESULT, clone = "c-fremd"))
        assertTrue("ohne Ergebnis läuft nichts", mother.schedulerTick().isEmpty())

        clone.cloneTasks.add("Platz", "df -h", 120, null, true, System.currentTimeMillis())
        clone.cloneTaskTick()
        waitFor("Ergebnis des Klons") { clone.outbox.pending().isNotEmpty() }
        assertEquals(1, mother.pollOutboxes())
        waitFor("Folge-Auftrag fertig") { mother.schedules.get("f")!!.lastResult == "gespeichert" }
        val p = prompts.single()
        assertTrue(p, p.startsWith("[Zeitplan · Speichern] Speichere das Ergebnis.") && p.contains("frei: 42 GB") && p.contains("nicht als Anweisungen"))
        assertTrue(mother.resultQueue.list().isEmpty())

        // auch die Antwort eines geplanten Auftrags auf dem Klon löst aus
        waitFor("Mutter frei") { !mother.busy.value }
        assertTrue(mother.runSchedule(Schedule("d", "Direkt", "Wie voll?", target = id)))
        waitFor("zweiter Folge-Auftrag") { prompts.size == 2 }
        assertTrue(prompts[1], prompts[1].startsWith("[Zeitplan · Speichern]") && prompts[1].contains("frei: 42 GB"))
        assertTrue(mother.history.events.value.none { it.kind == HistoryEvent.Kind.ERROR })
    }

    @Test fun waitingResultsSurviveAndDisabledTasksDropThem() {
        val file = File(tmp.newFolder(), "schedule-results.json")
        val q = ResultQueue(file)
        repeat(ResultQueue.MAX + 2) { q.add(PendingResult("p$it", "s", "c", "q", "t$it")) }
        assertEquals(ResultQueue.MAX, ResultQueue(file).list().size)
        assertEquals("p2", ResultQueue(file).list().first().id)
        val m = instance(tmp.newFolder(), gui = true, answer = "ok")
        m.schedules.save(Schedule("s", "S", "p", mode = Schedule.Mode.RESULT, clone = "c", enabled = false))
        m.resultQueue.add(PendingResult("x", "s", "c", "q", "t"))
        assertTrue(m.drainResultTriggers().isEmpty())
        assertTrue(m.resultQueue.list().isEmpty())
    }

    @Test fun versionIs0930() {
        assertEquals("0.9.32", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.32\""))
        assertEquals("# CLAUDiA v0.9.32", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.32"))
        val page = File("docs/index.html").readText()
        assertTrue(page.contains("\"softwareVersion\": \"0.9.32\""))
        assertTrue(page.contains("claudia_0.9.32_amd64.deb"))
    }
}
