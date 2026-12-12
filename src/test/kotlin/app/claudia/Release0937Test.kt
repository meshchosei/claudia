package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.core.SetupBackup
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.TokenCount
import app.claudia.llm.TokenUsage
import app.claudia.ui.CLOSE_BACKGROUND
import app.claudia.ui.CLOSE_DELETE
import app.claudia.ui.CLOSE_DIALOG
import app.claudia.ui.CLOSE_KEEP
import app.claudia.ui.CLOSE_STOP
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.TAB_CLOSE
import app.claudia.ui.TAB_DELETE_CONFIRM
import app.claudia.ui.TAB_ENTRY
import app.claudia.ui.TAB_ENTRY_DELETE
import app.claudia.ui.TAB_ENTRY_NAME_APPLY
import app.claudia.ui.TAB_ENTRY_NAME_ERROR
import app.claudia.ui.TAB_ENTRY_NAME_FIELD
import app.claudia.ui.TAB_ENTRY_OPEN
import app.claudia.ui.TAB_ENTRY_RENAME
import kotlinx.coroutines.delay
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

/** v0.9.37: zentrale Fenster- & Tab-Verwaltung, Backup von named_tabs.json/token_stats.json, 4-Wege-Schutzabfrage beim Schließen. */
@OptIn(ExperimentalTestApi::class)
class Release0937Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { release = true; apps.forEach { runCatching { it.shutdown() } } }

    /** true = Backend antwortet sofort; sonst „arbeitet“ es (abbrechbar), bis [release] gesetzt wird. */
    @Volatile private var release = true
    @Volatile private var finished = 0

    private val gate = object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            while (!release) delay(10)
            finished++
            return ChatReply("fertige antwort", emptyList(), usage = TokenUsage(1000, 200))
        }
    }

    private fun claudia(config: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"},{"name":"qwen3"}]}""")))
        return Claudia(config, http, gate, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun waitFor(what: String, ms: Long = 5000, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!cond() && System.currentTimeMillis() - t0 < ms) Thread.sleep(10)
        assertTrue(what, cond())
    }

    private fun sendAndWait(c: Claudia, s: ChatSession, prompt: String) {
        assertTrue(c.send(prompt, session = s))
        waitFor("fertig") { !s.busy.value }
    }

    /** Startet einen Auftrag, der erst nach [release] endet. */
    private fun startBusy(c: Claudia, s: ChatSession, prompt: String = "lange aufgabe") {
        release = false
        assertTrue(c.send(prompt, session = s))
        waitFor("arbeitet") { s.busy.value }
    }

    @Test fun versionIs0937() {
        assertEquals("1.0.0", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"1.0.0\""))
        assertEquals("# CLAUDiA v1.0.0", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 1.0.0"))
        assertTrue(File("docs/index.html").readText().contains("claudia_1.0.0_amd64.deb"))
    }

    // ---------------------------------------------------------------- Komplett-Backup

    @Test fun backupCarriesNamedTabsAndTokenStats() {
        val src = claudia()
        val s = src.newTab(); src.renameTab(s.id, "meshchosei")
        sendAndWait(src, s, "frage")
        src.setTabTokenLimit(s.id, 9000)
        val m = src.activeTab.value.model.value!!
        src.tokenTracker.record(m, TokenUsage(40_000, 8_234)); src.setModelTokenLimit(m.key, 100_000)
        assertTrue(src.closeTab(s.id))
        assertEquals(listOf("meshchosei"), src.namedTabs.closed.value.map { it.name })

        val zip = File(tmp.root, "backup.zip")
        val sum = src.exportSetup(zip, SetupBackup.KeyMode.OMIT)
        assertTrue(sum.files.containsAll(listOf(SetupBackup.NAMED_TABS, SetupBackup.TOKEN_STATS)))

        val dstCfg = Config(tmp.newFolder())
        val dst = claudia(dstCfg)
        assertTrue(dst.namedTabs.closed.value.isEmpty())
        dst.importSetup(zip)
        val e = dst.namedTabs.find("MESHCHOSEI")
        assertNotNull(e); assertEquals(1200L, e!!.totalTokens)
        assertEquals(49_434L, dst.tokenTracker.of(m.key).count.total)
        assertEquals(100_000L, dst.tokenTracker.of(m.key).limit)
        // wiederherstellbar mit Verlauf, Tokens und Limit
        val r = dst.restoreNamedTab("meshchosei")!!
        assertEquals(TokenCount(1000, 200, 1, 0), r.tokens.value); assertEquals(9000L, r.tokenLimit.value)
        // beide Dateien liegen nach dem Einspielen nur für den Nutzer lesbar da
        for (n in listOf(SetupBackup.NAMED_TABS, SetupBackup.TOKEN_STATS)) {
            val f = File(dstCfg.dir, n); assertTrue(n, f.isFile)
            assertEquals(n, "rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.toPath())))
        }
    }

    // ---------------------------------------------------------------- Schließen-Dialog (Logik)

    @Test fun freeTabClosesWithoutDialog() {
        val c = claudia(); val s = c.newTab()
        assertTrue(c.requestCloseTab(s.id))
        assertNull(c.closeAsk.value); assertEquals(1, c.sessions.value.size)
    }

    @Test fun busyTabAsksAndKeepLeavesEverythingRunning() {
        val c = claudia(); val s = c.newTab()
        startBusy(c, s)
        assertTrue(c.requestCloseTab(s.id))
        assertEquals(s.id, c.closeAsk.value)
        assertEquals(2, c.sessions.value.size)
        assertFalse(c.resolveCloseTab(s.id, Claudia.CloseChoice.KEEP))                   // 1: Fenster so lassen
        assertNull(c.closeAsk.value)
        assertEquals(2, c.sessions.value.size); assertTrue(s.busy.value)
        assertTrue(c.backgroundTabs.value.isEmpty())
        release = true; waitFor("fertig") { !s.busy.value }
        assertEquals(1, finished)
    }

    @Test fun backgroundKeepsRunningAndSavesResultInNamedTab() {
        val c = claudia(); val s = c.newTab()
        c.renameTab(s.id, "ROADKILL")
        startBusy(c, s)
        assertTrue(c.requestCloseTab(s.id))
        assertTrue(c.resolveCloseTab(s.id, Claudia.CloseChoice.BACKGROUND))               // 2: weiterlaufen, Fenster zu
        assertEquals(1, c.sessions.value.size)
        assertEquals(listOf(s), c.backgroundTabs.value)
        assertTrue(s.busy.value)
        assertEquals(TabInfo.State.BACKGROUND, c.tabOverview().first { it.id == s.id }.state)
        assertNull(c.namedTabs.find("ROADKILL"))                                          // noch nicht fertig
        release = true
        waitFor("im Archiv der benannten Tabs") { c.namedTabs.find("ROADKILL") != null }
        assertTrue(c.backgroundTabs.value.isEmpty())
        assertEquals(1, finished)                                                         // Auftrag wurde zu Ende geführt
        val r = c.restoreNamedTab("ROADKILL")!!
        assertTrue(r.history.events.value.any { it.text == "fertige antwort" })           // Ergebnis liegt vollständig vor
        assertEquals(TokenCount(1000, 200, 1, 0), r.tokens.value)
    }

    @Test fun backgroundUnnamedTabGoesToSessionArchive() {
        val c = claudia(); val s = c.newTab()
        startBusy(c, s, "unbenannt")
        assertTrue(c.resolveCloseTab(s.id, Claudia.CloseChoice.BACKGROUND))
        release = true
        waitFor("Hintergrund beendet") { c.backgroundTabs.value.isEmpty() && !s.busy.value }
        assertEquals(1, finished)
        assertTrue(c.namedTabs.closed.value.isEmpty())                                    // unbenannt: kein benannter Tab …
        assertEquals(1, c.sessions.value.size)
        assertTrue(c.tabOverview().none { it.id == s.id })
    }

    @Test fun backgroundTabCanBeBroughtBack() {
        val c = claudia(); val s = c.newTab()
        startBusy(c, s)
        assertTrue(c.resolveCloseTab(s.id, Claudia.CloseChoice.BACKGROUND))
        val info = c.tabOverview().first { it.id == s.id }
        assertTrue(c.openTabEntry(info))
        assertEquals(2, c.sessions.value.size); assertEquals(s, c.activeTab.value)
        assertTrue(c.backgroundTabs.value.isEmpty()); assertTrue(s.busy.value)
        release = true; waitFor("fertig") { !s.busy.value }
    }

    @Test fun stopAndCloseAbortsButNamedTabStaysRestorable() {
        val c = claudia(); val s = c.newTab()
        c.renameTab(s.id, "ZephCore")
        startBusy(c, s)
        assertTrue(c.resolveCloseTab(s.id, Claudia.CloseChoice.STOP_CLOSE))              // 3: beenden & Fenster zu
        waitFor("abgebrochen") { !s.busy.value && s.job?.isCompleted == true }
        assertEquals(1, c.sessions.value.size); assertTrue(c.backgroundTabs.value.isEmpty())
        assertNotNull(c.namedTabs.find("zephcore"))                                       // Stand bleibt wiederherstellbar
        release = true; Thread.sleep(150)
        assertEquals(0, finished)                                                         // der Auftrag wurde nicht zu Ende geführt
        val r = c.restoreNamedTab("ZephCore")!!
        assertTrue(r.history.events.value.any { it.text == "lange aufgabe" })
    }

    @Test fun stopAndDeleteRemovesTabEverywhere() {
        val c = claudia(); val s = c.newTab()
        c.renameTab(s.id, "ZephCore")
        c.closeTab(s.id)                                                                  // alter Stand liegt schon in named_tabs.json
        val t = c.restoreNamedTab("ZephCore")!!
        assertNull(c.namedTabs.find("ZephCore"))
        startBusy(c, t)
        assertTrue(c.resolveCloseTab(t.id, Claudia.CloseChoice.STOP_DELETE))             // 4: beenden & endgültig löschen
        waitFor("abgebrochen") { !t.busy.value }
        assertEquals(1, c.sessions.value.size); assertTrue(c.backgroundTabs.value.isEmpty())
        assertNull(c.namedTabs.find("ZephCore")); assertNull(c.restoreNamedTab("ZephCore"))
        assertFalse(File(c.config.dir, NamedTabStore.FILE).readText().contains("ZephCore"))
        assertTrue(c.tabOverview().none { it.name == "ZephCore" })
    }

    // ---------------------------------------------------------------- Schließen-Dialog (Oberfläche)

    @Test fun closeDialogOffersFourChoicesInUi() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia(); val s = c.newTab(); c.renameTab(s.id, "meshchosei")
        startBusy(c, s)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_CLOSE + "meshchosei").performClick(); waitForIdle()
        onNodeWithContentDescription(CLOSE_DIALOG + "meshchosei").assertExists()
        for (d in listOf(CLOSE_KEEP, CLOSE_BACKGROUND, CLOSE_STOP, CLOSE_DELETE)) onNodeWithContentDescription(d).assertExists()
        // 1: so lassen
        onNodeWithContentDescription(CLOSE_KEEP).performClick(); waitForIdle()
        onNodeWithContentDescription(CLOSE_DIALOG + "meshchosei").assertDoesNotExist()
        assertEquals(2, c.sessions.value.size); assertTrue(s.busy.value)
        // 2: im Hintergrund weiterlaufen
        onNodeWithContentDescription(TAB_CLOSE + "meshchosei").performClick(); waitForIdle()
        onNodeWithContentDescription(CLOSE_BACKGROUND).performClick(); waitForIdle()
        assertEquals(1, c.sessions.value.size); assertEquals(listOf(s), c.backgroundTabs.value)
        release = true
        waitFor("gesichert") { c.namedTabs.find("meshchosei") != null }
    }

    @Test fun closeDialogStopAndDeleteInUi() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia(); val s = c.newTab(); c.renameTab(s.id, "ROADKILL")
        val t = c.newTab(); c.renameTab(t.id, "ZephCore")
        startBusy(c, s); c.send("noch einer", session = t); waitFor("t arbeitet") { t.busy.value }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_CLOSE + "ROADKILL").performClick(); waitForIdle()
        onNodeWithContentDescription(CLOSE_STOP).performClick(); waitForIdle()
        assertNotNull(c.namedTabs.find("ROADKILL"))
        onNodeWithContentDescription(TAB_CLOSE + "ZephCore").performClick(); waitForIdle()
        onNodeWithContentDescription(CLOSE_DELETE).performClick(); waitForIdle()
        assertNull(c.namedTabs.find("ZephCore"))
        assertEquals(1, c.sessions.value.size)
    }

    // ---------------------------------------------------------------- Fenster- & Tab-Verwaltung

    @Test fun overviewListsOpenWorkingBackgroundAndClosedTabs() {
        val c = claudia()
        val open = c.activeTab.value
        val work = c.newTab(); c.renameTab(work.id, "arbeiter")
        val bg = c.newTab(); c.renameTab(bg.id, "hintergrund")
        val gone = c.newTab(); c.renameTab(gone.id, "weg")
        sendAndWait(c, gone, "hallo"); c.closeTab(gone.id)
        startBusy(c, work); c.send("x", session = bg); waitFor("bg arbeitet") { bg.busy.value }
        c.resolveCloseTab(bg.id, Claudia.CloseChoice.BACKGROUND)
        val all = c.tabOverview().associateBy { it.name }
        assertEquals(TabInfo.State.OPEN, all[open.title.value]!!.state)
        assertEquals(TabInfo.State.WORKING, all["arbeiter"]!!.state); assertTrue(all["arbeiter"]!!.busy)
        assertEquals(TabInfo.State.BACKGROUND, all["hintergrund"]!!.state); assertTrue(all["hintergrund"]!!.busy)
        val closed = all["weg"]!!
        assertEquals(TabInfo.State.CLOSED, closed.state); assertNull(closed.id)
        assertEquals(1200L, closed.tokens.total); assertEquals(2, closed.messages)       // Frage + Antwort
        assertEquals(c.activeTab.value.workspace.value.path, all[open.title.value]!!.workspace)
        assertNotNull(closed.model)
        release = true; waitFor("fertig") { !work.busy.value && c.backgroundTabs.value.isEmpty() }
    }

    @Test fun managerActionsOpenRenameAndDelete() {
        val c = claudia()
        val a = c.newTab(); c.renameTab(a.id, "meshchosei")
        val b = c.newTab(); c.renameTab(b.id, "ZephCore")
        c.closeTab(b.id)
        fun entry(n: String) = c.tabOverview().first { it.name == n }
        // geschlossen → Öffnen stellt wieder her
        assertTrue(c.openTabEntry(entry("ZephCore")))
        assertEquals("ZephCore", c.activeTab.value.title.value)
        // offen → Wechseln springt hin
        assertTrue(c.openTabEntry(entry("meshchosei"))); assertEquals(a, c.activeTab.value)
        // Umbenennen: Konflikt wird abgelehnt, freier Name klappt – auch bei geschlossenen Tabs
        assertNotNull(c.renameTabEntry(entry("meshchosei"), "zephcore"))
        assertNull(c.renameTabEntry(entry("meshchosei"), "mesh"))
        assertEquals("mesh", a.title.value)
        c.closeTab(a.id)
        assertNotNull(c.renameTabEntry(entry("mesh"), "ZEPHCORE"))
        assertNull(c.renameTabEntry(entry("mesh"), "ROADKILL"))
        assertNotNull(c.namedTabs.find("roadkill")); assertNull(c.namedTabs.find("mesh"))
        // Löschen: geschlossen → aus named_tabs.json
        assertTrue(c.deleteTabEntry(entry("ROADKILL"))); assertNull(c.namedTabs.find("ROADKILL"))
        // Löschen: offener Tab → geschlossen und nicht aufbewahrt; war es der letzte, tritt ein leerer Tab an seine Stelle
        val keep = c.sessions.value.size
        assertTrue(c.deleteTabEntry(entry("ZephCore")))
        assertEquals(keep - 1, c.sessions.value.size)
        assertNull(c.namedTabs.find("ZephCore"))
        while (c.sessions.value.size > 1) c.closeTab(c.sessions.value.last().id)
        val last = c.sessions.value.single()
        assertTrue(c.deleteTabEntry(c.tabOverview().first { it.id == last.id }))
        assertEquals(1, c.sessions.value.size); assertTrue(c.sessions.value.single() !== last)
    }

    @Test fun deleteOfBackgroundTabAbortsItAndKeepsNothing() {
        val c = claudia(); val s = c.newTab(); c.renameTab(s.id, "hintergrund")
        startBusy(c, s)
        c.resolveCloseTab(s.id, Claudia.CloseChoice.BACKGROUND)
        assertTrue(c.deleteTabEntry(c.tabOverview().first { it.id == s.id }))
        waitFor("abgebrochen") { !s.busy.value && s.job?.isCompleted == true }
        release = true; Thread.sleep(150)
        assertTrue(c.backgroundTabs.value.isEmpty()); assertNull(c.namedTabs.find("hintergrund")); assertEquals(0, finished)
    }

    @Test fun settingsCardListsTabsWithActions() = runDesktopComposeUiTest(width = 1600, height = 1000) {
        val c = claudia()
        val a = c.newTab(); c.renameTab(a.id, "meshchosei")
        val b = c.newTab(); c.renameTab(b.id, "ZephCore"); c.closeTab(b.id)
        val w = c.newTab(); c.renameTab(w.id, "arbeiter"); startBusy(c, w)
        c.openSettings(Claudia.SettingsPage.AGENT_ROLES)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_ENTRY + "meshchosei: OPEN").assertExists()
        onNodeWithContentDescription(TAB_ENTRY + "ZephCore: CLOSED").assertExists()
        onNodeWithContentDescription(TAB_ENTRY + "arbeiter: WORKING").assertExists()
        // Umbenennen eines geschlossenen Tabs: vergebener Name → Hinweis, freier Name → übernommen
        onNodeWithContentDescription(TAB_ENTRY_RENAME + "ZephCore").performClick(); waitForIdle()
        onNodeWithContentDescription(TAB_ENTRY_NAME_FIELD + "ZephCore").performTextReplacement("MESHCHOSEI")
        onNodeWithContentDescription(TAB_ENTRY_NAME_APPLY + "ZephCore").performClick(); waitForIdle()
        onNodeWithContentDescription(TAB_ENTRY_NAME_ERROR + "ZephCore").assertExists()
        onNodeWithContentDescription(TAB_ENTRY_NAME_FIELD + "ZephCore").performTextReplacement("ROADKILL")
        onNodeWithContentDescription(TAB_ENTRY_NAME_APPLY + "ZephCore").performClick(); waitForIdle()
        assertNotNull(c.namedTabs.find("ROADKILL"))
        // Löschen eines arbeitenden Tabs braucht die Sicherheitsabfrage
        onNodeWithContentDescription(TAB_ENTRY_DELETE + "arbeiter").performClick(); waitForIdle()
        assertTrue(w.busy.value); assertTrue(c.sessions.value.contains(w))
        onNodeWithContentDescription(TAB_DELETE_CONFIRM).performClick(); waitForIdle()
        waitFor("gelöscht") { !c.sessions.value.contains(w) && !w.busy.value }
        assertNull(c.namedTabs.find("arbeiter"))
        // Öffnen eines geschlossenen Tabs aus der Karte
        onNodeWithContentDescription(TAB_ENTRY_OPEN + "ROADKILL").performClick(); waitForIdle()
        assertEquals("ROADKILL", c.activeTab.value.title.value)
        assertNull(c.settings.value)                                                      // Einstellungen schließen sich, Tab ist zu sehen
    }
}
