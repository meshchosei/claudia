package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.cloneModelGroups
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
import java.util.concurrent.CopyOnWriteArrayList

/** Strikte Auftrags-Disziplin bei delegate_task (Klon) und unverfälschtes Zusammenführen (Mutter); gruppierte Klon-Modellliste. */
class DelegationDisciplineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    /** Instanz, deren LLM die System-Prompts aufzeichnet und [reply] antwortet. */
    private fun instance(dir: File, reply: String, prompts: MutableList<String> = CopyOnWriteArrayList(), gui: Boolean = true) =
        Claudia(Config(tmp.newFolder()), JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                prompts += messages.first { it.optString("role") == "system" }.optString("content"); return ChatReply(reply, emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
            autoFollowUp = false, instancesDir = dir, gui = gui).also {
            apps += it; it.setWorkspace(tmp.newFolder()); it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")); it.startServer()
        }

    @Test fun cloneGetsStrictExecutionPromptOnlyForDelegatedTasks() = runBlocking {
        val dir = tmp.newFolder()
        val prompts = CopyOnWriteArrayList<String>()
        val worker = instance(dir, "| Dienst | Status |\n|---|---|\n| nginx | active |", prompts, gui = false)
        val boss = instance(dir, "ok")
        boss.peers.refresh()
        val out = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Liste laufende Dienste als Tabelle").put("wait_seconds", 30))
        assertFalse(out.text, out.isError)
        val sys = prompts.single()
        assertTrue("Ausführungsmodus steht ganz vorn", sys.startsWith("AUSFÜHRUNGSMODUS – TEILAUFTRAG"))
        listOf("NUR diesen Teilauftrag", "KEINE Gegenfragen", "Delegiere nicht weiter", "exakt im geforderten Format", "DIESEN Host",
            "run_shell", "systemctl", "journalctl", "list_dir", "read_file", "search_files", "uname", "df -h", "nicht ermittelt",
            worker.instances.selfId, app.claudia.peer.LanDiscovery.hostname(), "headless")
            .forEach { assertTrue("fehlt: $it", sys.contains(it)) }
        // Auftrag selbst ebenfalls klar gerahmt
        val p = worker.history.events.value.first { it.kind == HistoryEvent.Kind.PROMPT }.text
        assertTrue(p, p.contains("nur diesen Auftrag ausführen, keine Gegenfragen") && p.endsWith("Liste laufende Dienste als Tabelle"))
        // normaler Auftrag ohne Ausführungsmodus
        prompts.clear()
        assertTrue(worker.send("Hallo"))
        val t0 = System.currentTimeMillis(); while (worker.busy.value && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertFalse(prompts.single().contains("AUSFÜHRUNGSMODUS"))
        // GUI-Instanz: kein Headless-Hinweis
        assertFalse(boss.delegatedPrompt().contains("headless"))
    }

    @Test fun motherTakesResultsVerbatimAndMergesSeveralClones() = runBlocking {
        val dir = tmp.newFolder()
        val exact = "CPU: 4 Kerne\nRAM: 7.6 GiB  frei 2.1 GiB\n/var  83%  ← fast voll"
        val a = instance(dir, exact)
        val bb = instance(dir, "CPU: 2 Kerne\nRAM: 3.8 GiB")
        val boss = instance(dir, "ok")
        boss.peers.refresh()
        assertEquals(2, boss.peers.peers.value.count { it.ready })
        // ein Klon: Antwort wörtlich zwischen Markern
        val one = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Systeminfo").put("instance", a.instances.selfId).put("wait_seconds", 30))
        assertTrue(one.text, one.text.contains("=== Ergebnis von Klon ${a.instances.selfId}") && one.text.contains("unverändert übernehmen ===\n$exact\n=== Ende Klon ${a.instances.selfId} ==="))
        // mehrere Klone parallel, je Klon ein Abschnitt in Auftragsreihenfolge, fehlender Klon sichtbar
        val ids = listOf(a.instances.selfId, bb.instances.selfId)
        val many = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Systeminfo").put("instances", ids.joinToString(",") + ",gibt-es-nicht").put("wait_seconds", 30))
        assertFalse(many.text, many.isError)
        assertTrue(many.text, many.text.startsWith("Teilauftrag an 3 Klone (2 erfolgreich)"))
        val i1 = many.text.indexOf("## Klon ${ids[0]}"); val i2 = many.text.indexOf("## Klon ${ids[1]}"); val i3 = many.text.indexOf("## Klon gibt-es-nicht – FEHLGESCHLAGEN")
        assertTrue(many.text, i1 in 0 until i2 && i2 < i3)
        assertTrue(many.text.contains(exact) && many.text.contains("CPU: 2 Kerne\nRAM: 3.8 GiB"))
        // „alle“ = alle freien Klone
        boss.peers.refresh()
        val all = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "uptime").put("instances", "alle").put("wait_seconds", 30))
        assertTrue(all.text, all.text.startsWith("Teilauftrag an 2 Klone (2 erfolgreich)"))
        // Mutter-Prompt: Regeln für unverfälschtes Zusammenführen
        boss.peers.refresh()
        val sys = boss.systemPrompt()
        listOf("unverfälscht", "wörtlich", "je Klon in einem eigenen Abschnitt mit Klon-ID", "Abweichungen", "instances").forEach { assertTrue("fehlt: $it", sys.contains(it)) }
        assertFalse(sys.contains("AUSFÜHRUNGSMODUS"))
    }

    @Test fun cloneModelGroupsKeepEveryModelGroupedAndSorted() {
        fun m(id: String, provider: String, local: Boolean? = null) = JSONObject().put("id", id).put("key", "$provider:$id").put("provider", provider)
            .apply { if (local != null) put("local", local) }
        val models = (1..60).map { m("modell-%02d".format(61 - it), "OpenRouter", false) } + (1..40).map { m("z-$it", "Groq", false) } +
            listOf(m("Qwen", "Ollama (lokal)", true), m("alpha", "Ollama (lokal)", true), m("beta", "LM Studio")) +       // LM Studio ohne local-Feld (älterer Klon)
            (1..30).map { m("x$it", "Kilo Code", false) } + listOf(m("eigen", "Eigener Endpunkt", false))
        val g = cloneModelGroups(models)
        // nichts geht verloren, nichts doppelt
        assertEquals(models.size, g.sumOf { it.second.size })
        assertEquals(models.map { it.optString("key") }.toSet(), g.flatMap { it.second }.map { it.optString("key") }.toSet())
        // lokale Anbieter zuerst, dann Anbieter A–Z
        assertEquals(listOf("LM Studio", "Ollama (lokal)", "Eigener Endpunkt", "Groq", "Kilo Code", "OpenRouter"), g.map { it.first })
        // innerhalb jeder Gruppe A–Z (ohne Groß-/Kleinschreibung)
        g.forEach { (_, l) -> val ids = l.map { it.optString("id") }; assertEquals(ids.sortedWith(String.CASE_INSENSITIVE_ORDER), ids) }
        assertEquals(listOf("alpha", "Qwen"), g.first { it.first == "Ollama (lokal)" }.second.map { it.optString("id") })
        // Filter nach Modell oder Anbieter
        assertEquals(listOf("Groq"), cloneModelGroups(models, "groq").map { it.first })
        assertEquals(listOf("modell-07"), cloneModelGroups(models, "MODELL-07").flatMap { it.second }.map { it.optString("id") })
        assertTrue(cloneModelGroups(models, "gibtsnicht").isEmpty())
    }
}
