package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.peer.Peer
import app.claudia.peer.PeerKind
import app.claudia.peer.PeerNetwork
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import app.claudia.ui.handleShortcut as uiShortcut

/** v0.9: Tastenkürzel-Verwaltung, Modell-Vorgabe & Klon-Auflösung bei delegate_task, Zeitplaner, Modell-Suche, Chat-Scrollen. */
class Release09Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val ollama = mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200,
        """{"models":[{"name":"qwen2.5-coder:7b"},{"name":"llama3.2:3b"},{"name":"deepseek-r1:14b"}]}"""))

    /** Instanz mit echtem HTTP zwischen Instanzen; LLM zeichnet (Modell, System-Prompt) auf und antwortet [reply]. */
    private fun instance(dir: File, reply: String = "ok", calls: MutableList<Pair<String, String>> = CopyOnWriteArrayList(), gui: Boolean = true) =
        Claudia(Config(tmp.newFolder()), JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                calls += model.id to messages.first { it.optString("role") == "system" }.optString("content"); return ChatReply(reply, emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(ollama), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
            autoFollowUp = false, instancesDir = dir, gui = gui).also {
            apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() }
            it.selectModel(it.models.value.first { m -> m.id == "qwen2.5-coder:7b" }); it.startServer()
        }

    private fun waitIdle(c: Claudia) { val t0 = System.currentTimeMillis(); while (c.busy.value && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20) }

    // ------------------------------------------------------------------ Version

    @Test fun versionIs091() {
        assertEquals("1.5.2", CLAUDIA_VERSION); assertEquals("1.5.2", AppVersion.NAME)
        assertTrue(File("build-release.sh").readText().contains("appVersion"))           // Paketnamen folgen build.gradle.kts
        assertTrue(File("README.md").readText().contains("claudia-headless_1.5.2_amd64.deb"))
        assertTrue(File("HANDBUCH.md").readText().contains("claudia-headless_1.5.2_amd64.deb"))
        assertFalse(Regex("""_0\.5_amd64|CLAUDiA v0\.5|Version 0\.5""").containsMatchIn(File("README.md").readText() + File("HANDBUCH.md").readText()))
    }

    // ------------------------------------------------------------------ Tastenkürzel

    @Test fun shortcutPresetsCustomBindingConflictsAndPersistence() {
        val f = File(tmp.newFolder(), "shortcuts.json")
        val m = ShortcutManager(f, ShortcutPreset.LINUX)
        assertEquals(ShortcutPreset.LINUX, m.preset)
        assertEquals(KeyCombo("N", ctrl = true), m.binding(ShortcutAction.NEW_CHAT))
        assertEquals(KeyCombo("Esc"), m.binding(ShortcutAction.CANCEL))
        assertEquals(ShortcutAction.SETTINGS, m.match(KeyCombo.parse("strg+,")!!))
        assertTrue("Vorgaben ohne Doppelbelegung", m.conflicts().isEmpty())
        // macOS: Meta statt Ctrl
        m.applyPreset(ShortcutPreset.MAC)
        assertEquals(KeyCombo("N", meta = true), m.binding(ShortcutAction.NEW_CHAT))
        assertNull(m.match(KeyCombo("N", ctrl = true)))
        assertEquals(ShortcutAction.COPY_CHAT, m.match(KeyCombo.parse("Cmd+Shift+C")!!))
        assertTrue(ShortcutAction.entries.all { a -> m.binding(a)!!.let { !it.ctrl } })
        assertEquals(ShortcutPreset.MAC, ShortcutManager(f, ShortcutPreset.LINUX).preset)            // gespeichert
        // individuell: eigene Belegung, Doppelbelegung wird gemeldet
        assertTrue(m.set(ShortcutAction.SCHEDULE, KeyCombo.parse("Ctrl+J")).isEmpty())
        assertEquals(ShortcutPreset.CUSTOM, m.preset)
        assertEquals(listOf(ShortcutAction.SCHEDULE), m.set(ShortcutAction.FOCUS_INPUT, KeyCombo.parse("ctrl+j")))
        assertEquals(mapOf(KeyCombo("J", ctrl = true) to listOf(ShortcutAction.FOCUS_INPUT, ShortcutAction.SCHEDULE)), m.conflicts())
        // ohne Modifikator nur F-Tasten/Esc
        assertTrue(runCatching { m.set(ShortcutAction.HELP, KeyCombo("Q")) }.isFailure)
        assertTrue(m.set(ShortcutAction.HELP, KeyCombo("F12")).isEmpty())
        val again = ShortcutManager(f, ShortcutPreset.LINUX)
        assertEquals(ShortcutPreset.CUSTOM, again.preset)
        assertEquals(KeyCombo("J", ctrl = true), again.binding(ShortcutAction.SCHEDULE)); assertEquals(KeyCombo("F12"), again.binding(ShortcutAction.HELP))
        assertTrue(JSONObject(f.readText()).getJSONObject("bindings").getString("SCHEDULE") == "Ctrl+J")
        // „Individuell“ übernimmt die aktuelle Belegung, Zurücksetzen = Vorgabe des Betriebssystems
        again.applyPreset(ShortcutPreset.CUSTOM); assertEquals(KeyCombo("F12"), again.binding(ShortcutAction.HELP))
        again.reset(); assertEquals(ShortcutPreset.LINUX, again.preset); assertEquals(KeyCombo("F1"), again.binding(ShortcutAction.HELP))
        // Schreibweise
        assertEquals("Ctrl+Shift+C", KeyCombo.parse(" shift + CTRL + c ").toString())
        assertEquals("Strg+Umschalt+C", KeyCombo.parse("Ctrl+Shift+C")!!.display())
        assertNull(KeyCombo.parse("Ctrl+Shift"))
        assertEquals(ShortcutPreset.MAC, ShortcutPreset.forOs("Mac OS X")); assertEquals(ShortcutPreset.LINUX, ShortcutPreset.forOs("Linux"))
    }

    @Test fun shortcutsTriggerActionsAndFollowTheBinding() {
        val c = instance(tmp.newFolder())
        c.history.add(HistoryEvent.Kind.ANSWER, "alte Antwort")
        val from = c.chatFrom.value
        assertTrue(uiShortcut(c, Key.L, ctrl = true)); assertTrue(c.chatFrom.value > from)                     // Chat leeren
        assertTrue(c.history.events.value.any { it.text == "Chat geleert" })
        assertTrue(uiShortcut(c, Key.M, ctrl = true)); assertTrue(c.modelMenu.value)                           // Modell-Auswahl
        assertTrue(uiShortcut(c, Key.Escape)); assertFalse(c.modelMenu.value)
        val f0 = c.focusInput.value; assertTrue(uiShortcut(c, Key.I, ctrl = true, shift = true)); assertEquals(f0 + 1, c.focusInput.value)
        assertTrue(uiShortcut(c, Key.T, ctrl = true)); assertEquals(Claudia.SettingsPage.COMMANDS, c.settings.value)     // Zeitplan
        assertTrue(uiShortcut(c, Key.Escape)); assertNull(c.settings.value)
        assertTrue(uiShortcut(c, Key.I, ctrl = true)); assertTrue(c.about.value)                                         // Über auf/zu
        assertTrue(uiShortcut(c, Key.I, ctrl = true)); assertFalse(c.about.value)
        assertTrue(uiShortcut(c, Key.T, ctrl = true))
        assertTrue(uiShortcut(c, Key.Escape)); assertNull(c.settings.value)
        assertTrue(uiShortcut(c, Key.Comma, ctrl = true)); assertTrue(c.settings.value != null); c.closeSettings()
        // Umbelegen: Neuer Chat auf Strg+J – Strg+N ist danach frei
        c.shortcuts.set(ShortcutAction.NEW_CHAT, KeyCombo("J", ctrl = true))
        val f1 = c.chatFrom.value
        assertFalse(uiShortcut(c, Key.N, ctrl = true)); assertEquals(f1, c.chatFrom.value)
        assertTrue(uiShortcut(c, Key.J, ctrl = true)); assertTrue(c.chatFrom.value > f1)
        // macOS-Vorgabe: Meta+N
        c.shortcuts.applyPreset(ShortcutPreset.MAC)
        val f2 = c.chatFrom.value
        assertTrue(uiShortcut(c, Key.N, meta = true)); assertTrue(c.chatFrom.value > f2)
        // während der Aufzeichnung ruhen alle Kürzel
        c.shortcutRecording = true
        assertFalse(uiShortcut(c, Key.F1)); assertFalse(c.help.value)
        c.shortcutRecording = false
        assertTrue(uiShortcut(c, Key.F1)); assertTrue(c.help.value)
    }

    // ------------------------------------------------------------------ delegate_task: Modell-Vorgabe, bunker/vserver

    @Test fun peerResolutionByIdDisplayNameAndHostname() {
        fun p(id: String, label: String?, host: String?) = Peer(id, 47920, null, null, "ready", "0.9", 0, url = "http://$id/mcp", kind = PeerKind.REMOTE, label = label, hostname = host)
        val list = listOf(p("c-1a2b3c", "bunker", "bunker"), p("c-9f8e7d", "vserver", "v2202401.hosting.example"), p("c-555555", null, "nas.lan"))
        assertEquals("c-9f8e7d", PeerNetwork.resolve(list, "c-9f8e7d")!!.id)
        assertEquals("c-1a2b3c", PeerNetwork.resolve(list, "bunker")!!.id)
        assertEquals("c-9f8e7d", PeerNetwork.resolve(list, "VServer")!!.id)
        assertEquals("c-9f8e7d", PeerNetwork.resolve(list, "v2202401.hosting.example")!!.id)
        assertEquals("c-9f8e7d", PeerNetwork.resolve(list, "v2202401")!!.id)                  // Hostname ohne Domain
        assertEquals("c-555555", PeerNetwork.resolve(list, "nas")!!.id)
        assertNull(PeerNetwork.resolve(list, "gibts-nicht")); assertNull(PeerNetwork.resolve(list, " "))
        // models aus Hello/Status
        assertEquals(listOf("a", "b"), PeerNetwork.modelList(JSONObject().put("models", JSONArray(listOf("a", JSONObject().put("id", "b"))))))
    }

    @Test fun delegateTaskRunsWithMotherChosenModelWithoutChangingTheDefault() = runBlocking {
        val dir = tmp.newFolder()
        val calls = CopyOnWriteArrayList<Pair<String, String>>()
        val worker = instance(dir, "Ergebnis vom Klon", calls, gui = false)
        val boss = instance(dir)
        boss.peers.refresh()
        val peer = boss.peers.peers.value.single()
        assertEquals(listOf("deepseek-r1:14b", "llama3.2:3b", "qwen2.5-coder:7b"), peer.models)             // Katalog des Klons im Handshake
        assertEquals(app.claudia.peer.LanDiscovery.hostname(), peer.hostname)
        // Mutter-Prompt: Steckbrief mit Modellen und Regeln
        val sys = boss.systemPrompt()
        assertTrue(sys, sys.contains("- instance_id ${worker.instances.selfId}") && sys.contains("Modelle (3): deepseek-r1:14b, llama3.2:3b, qwen2.5-coder:7b"))
        listOf("Anzeigename", "Hostname", "passendes Modell", "model", "pingt ihn live an", "ohne den Nutzer zu fragen").forEach { assertTrue("fehlt: $it", sys.contains(it)) }
        // Auftrag mit Modell-Vorgabe – über den Hostnamen angesprochen
        val out = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Fasse die Logs zusammen").put("instance", peer.hostname)
            .put("model", "deepseek-r1:14b").put("wait_seconds", 30))
        assertFalse(out.text, out.isError); assertTrue(out.text.contains("Ergebnis vom Klon"))
        assertEquals("deepseek-r1:14b", calls.single().first)
        assertTrue("strikter Ausführungsprompt", calls.single().second.startsWith("AUSFÜHRUNGSMODUS – TEILAUFTRAG"))
        assertEquals("Standard bleibt", "qwen2.5-coder:7b", worker.model.value!!.id)
        assertTrue(worker.history.events.value.any { it.text.contains("Modell deepseek-r1:14b") })
        // ohne model → Standard-Modell
        waitIdle(worker)
        boss.tools["delegate_task"]!!.run(JSONObject().put("task", "uptime").put("instance", worker.instances.selfId).put("wait_seconds", 30))
        assertEquals("qwen2.5-coder:7b", calls.last().first)
        // unbekanntes Modell → klare Meldung mit verfügbaren Modellen
        waitIdle(worker)
        val bad = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "x").put("instance", worker.instances.selfId).put("model", "gpt-9").put("wait_seconds", 5))
        assertTrue(bad.text, bad.isError && bad.text.contains("nicht im Katalog") && bad.text.contains("llama3.2:3b"))
        // als offline gemeldet (aus der Liste gefallen) → Live-Ping/Reconnect ohne Rückfrage
        waitIdle(worker)
        boss.peers.drop(peer.url)
        assertTrue(boss.peers.peers.value.isEmpty())
        val back = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "df -h").put("instance", worker.instances.selfId).put("wait_seconds", 30))
        assertFalse(back.text, back.isError)
        assertTrue(boss.peers.peers.value.any { it.id == worker.instances.selfId })
        // clone_admin löst ebenfalls über den Hostnamen auf
        val models = boss.tools["clone_admin"]!!.run(JSONObject().put("instance", peer.hostname).put("action", "models"))
        assertFalse(models.text, models.isError); assertTrue(models.text.contains("deepseek-r1:14b"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aboutDialogShortTitleAndThreeEqualButtonsInOneRow() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = instance(tmp.newFolder())
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_BUTTON).performClick(); waitForIdle()
        val dlg = onNodeWithContentDescription(app.claudia.ui.ABOUT_DIALOG).fetchSemanticsNode().boundsInRoot
        val titles = onAllNodes(androidx.compose.ui.test.hasText("Über"), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue("Titel „Über“ im Dialog: $titles / $dlg", titles.any { it.top >= dlg.top && it.bottom <= dlg.top + 60 && it.left >= dlg.left })
        onNodeWithText("ÜBER CLAUDiA", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("v1.5.2 · Linux").assertExists()
        val btns = listOf(app.claudia.ui.ABOUT_CHECK, app.claudia.ui.ABOUT_DISCLAIMER, app.claudia.ui.ABOUT_CLOSE)
            .map { onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot }
        assertTrue("eine Reihe: $btns", btns.all { kotlin.math.abs(it.top - btns[0].top) < 1f })
        assertTrue("gleich breit: $btns", btns.all { kotlin.math.abs(it.width - btns[0].width) < 1.5f })
        assertTrue("Reihenfolge", btns[0].right < btns[1].left && btns[1].right < btns[2].left)
        listOf("Updates", "Disclaimer", "Schließen").forEach { onNodeWithText(it, useUnmergedTree = true).assertExists() }
        assertEquals(listOf("About", "Updates", "Disclaimer", "Close"), listOf("Über", "Updates", "Disclaimer", "Schließen").map { k ->
            app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.EN; try { app.claudia.i18n.tr(k) } finally { app.claudia.i18n.I18n.lang = app.claudia.i18n.Lang.DE } })
        onNodeWithContentDescription(app.claudia.ui.ABOUT_CLOSE).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_DIALOG).assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun topBarIconButtonsHaveNoBorderSameSizeAndHoverHighlight() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = instance(tmp.newFolder())
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val icons = listOf(app.claudia.ui.REFRESH_MODELS, app.claudia.ui.SCHEDULE_BUTTON, app.claudia.ui.HELP_BUTTON)
        val ids = icons + app.claudia.ui.ABOUT_BUTTON
        val sizes = icons.map { onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.size }
        // „Über“ behält die Klickfläche eines Material-Knopfs (≥ 58 × 40 dp)
        onNodeWithContentDescription(app.claudia.ui.ABOUT_BUTTON).fetchSemanticsNode().boundsInRoot.size.let { assertTrue("Über-Fläche: $it", it.width >= 58f && it.height >= 39.5f) }
        assertTrue("gleich groß: $sizes", sizes.all { kotlin.math.abs(it.width - sizes[0].width) < 0.5f && kotlin.math.abs(it.height - sizes[0].height) < 0.5f })
        assertTrue("38 dp", kotlin.math.abs(sizes[0].width - 38f) < 1f)
        val bar = onNodeWithContentDescription(app.claudia.ui.TOP_BAR).captureToImage().toPixelMap()[2, 2]
        ids.forEach { id ->
            val px = onNodeWithContentDescription(id).captureToImage().toPixelMap()
            // Ränder (Mitte jeder Kante) und Ecken haben die Farbe der Kopfleiste – keine Kontur, keine eigene Fläche
            listOf(0 to px.height / 2, px.width - 1 to px.height / 2, px.width / 2 to 0, px.width / 2 to px.height - 1, 3 to 3).forEach { (x, y) ->
                assertEquals("$id ohne Rahmen bei $x,$y", bar, px[x, y])
            }
        }
        // Hover: ruhiges Highlight, danach wieder neutral
        val node = onNodeWithContentDescription(app.claudia.ui.SCHEDULE_BUTTON)
        node.performMouseInput { enter(center) }; waitForIdle()
        node.assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, app.claudia.ui.ICON_HOVERED))
        val hovered = node.captureToImage().toPixelMap()[3, 3]
        assertTrue("Highlight sichtbar: $hovered / $bar", hovered != bar)
        node.performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(-200f, 300f)) }; waitForIdle()
        assertEquals(bar, node.captureToImage().toPixelMap()[3, 3])
        val aboutNode = onNodeWithContentDescription(app.claudia.ui.ABOUT_BUTTON)
        aboutNode.performMouseInput { moveTo(center) }; waitForIdle()
        assertTrue("Über-Hover", aboutNode.captureToImage().toPixelMap()[3, 3] != bar)
        aboutNode.performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(-200f, 300f)) }; waitForIdle()
        assertEquals(bar, aboutNode.captureToImage().toPixelMap()[3, 3])
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun helpButtonAndF1OpenTheHandbookDirectly() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = instance(tmp.newFolder())
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val handbook = app.claudia.ui.HELP_NAV + app.claudia.ui.HELP_HANDBOOK
        val selected = androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, true)
        // Tooltip „Handbuch (F1)“
        onNodeWithContentDescription(app.claudia.ui.HELP_BUTTON).performMouseInput { enter(center) }; mainClock.advanceTimeBy(1500); waitForIdle()
        onNodeWithText("Handbuch (F1)", useUnmergedTree = true).assertExists()
        onNodeWithText("Hilfe & Handbuch", substring = true, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithContentDescription(app.claudia.ui.HELP_BUTTON).performMouseInput { exit() }
        // Klick auf ? → Handbuch aktiv
        onNodeWithContentDescription(app.claudia.ui.HELP_BUTTON).performClick(); waitForIdle()
        assertTrue(c.help.value)
        onNodeWithContentDescription(handbook).assert(selected)
        c.closeHelp(); waitForIdle()
        // F1 → ebenfalls direkt das Handbuch
        assertTrue(uiShortcut(c, Key.F1)); waitForIdle()
        onNodeWithContentDescription(handbook).assert(selected)
        assertEquals("Manual (F1)", app.claudia.i18n.I18n.EN["Handbuch ({0})"]!!.replace("{0}", "F1"))
    }

    @Test fun scheduleAndAboutShortcutsInPresetsAndMigration() {
        val lin = ShortcutManager(tmp.newFile("lin.json").also { it.delete() }, ShortcutPreset.LINUX)
        assertEquals(KeyCombo("T", ctrl = true), lin.binding(ShortcutAction.SCHEDULE))
        assertEquals(KeyCombo("I", ctrl = true), lin.binding(ShortcutAction.ABOUT))
        assertEquals(KeyCombo("I", ctrl = true, shift = true), lin.binding(ShortcutAction.FOCUS_INPUT))
        assertEquals(KeyCombo("Comma", ctrl = true), lin.binding(ShortcutAction.SETTINGS))
        assertTrue("Linux-Vorgabe ohne Doppelbelegung", lin.conflicts().isEmpty())
        assertEquals(listOf("Strg+T", "Strg+I", "Strg+,", "F1"), listOf(ShortcutAction.SCHEDULE, ShortcutAction.ABOUT, ShortcutAction.SETTINGS, ShortcutAction.HELP).map { lin.hint(it) })
        lin.applyPreset(ShortcutPreset.MAC)
        assertEquals(KeyCombo("T", meta = true), lin.binding(ShortcutAction.SCHEDULE)); assertEquals(KeyCombo("I", meta = true), lin.binding(ShortcutAction.ABOUT))
        assertEquals("⌘+T", lin.hint(ShortcutAction.SCHEDULE)); assertTrue("macOS-Vorgabe ohne Doppelbelegung", lin.conflicts().isEmpty())
        // ältere eigene Belegung (ohne ABOUT, Strg+I = Eingabefeld): neue Aktion bleibt unbelegt statt Doppelbelegung
        val old = tmp.newFile("old.json").apply { writeText("""{"preset":"custom","bindings":{"FOCUS_INPUT":"Ctrl+I","SCHEDULE":"Ctrl+Shift+S"}}""") }
        val m = ShortcutManager(old, ShortcutPreset.LINUX)
        assertEquals(KeyCombo("I", ctrl = true), m.binding(ShortcutAction.FOCUS_INPUT)); assertNull(m.binding(ShortcutAction.ABOUT))
        assertEquals(KeyCombo("S", ctrl = true, shift = true), m.binding(ShortcutAction.SCHEDULE))
        assertEquals(KeyCombo("N", ctrl = true), m.binding(ShortcutAction.NEW_CHAT))           // fehlende, freie Vorgabe ergänzt
        assertTrue(m.conflicts().isEmpty())
        assertEquals("Open About dialog", app.claudia.i18n.I18n.EN[ShortcutAction.ABOUT.label])
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun topBarFourMenuItemsInOrderWithShortcutTooltipsAndCalmSidebar() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = instance(tmp.newFolder())
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val ids = listOf(app.claudia.ui.SETTINGS_BUTTON, app.claudia.ui.SCHEDULE_BUTTON, app.claudia.ui.HELP_BUTTON, app.claudia.ui.ABOUT_BUTTON)
        val r = ids.map { onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot }
        val bar = onNodeWithContentDescription(app.claudia.ui.TOP_BAR).fetchSemanticsNode().boundsInRoot
        r.zipWithNext().forEach { (a, b) -> assertTrue("Reihenfolge/Abstand: $a / $b", b.left - a.right in 0f..8f && kotlin.math.abs(a.center.y - b.center.y) < 1f) }
        r.forEach { assertTrue("in der Kopfleiste: $it", it.top >= bar.top && it.bottom <= bar.bottom) }
        assertTrue("⚙ gleich groß wie die anderen Icons", kotlin.math.abs(r[0].width - r[1].width) < 0.5f && kotlin.math.abs(r[0].height - r[1].height) < 0.5f)
        // ⚙ ohne Rahmen
        val barPx = onNodeWithContentDescription(app.claudia.ui.TOP_BAR).captureToImage().toPixelMap()[2, 2]
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).captureToImage().toPixelMap().let { px ->
            listOf(0 to px.height / 2, px.width / 2 to 0, 3 to 3).forEach { (x, y) -> assertEquals("⚙ ohne Rahmen", barPx, px[x, y]) }
        }
        // Tooltips mit Kürzel
        listOf(app.claudia.ui.SETTINGS_BUTTON to "Einstellungen (Strg+,)", app.claudia.ui.SCHEDULE_BUTTON to "Zeitplan (Strg+T)",
            app.claudia.ui.HELP_BUTTON to "Handbuch (F1)", app.claudia.ui.ABOUT_BUTTON to "Über (Strg+I)").forEach { (id, tip) ->
            onNodeWithContentDescription(id).performMouseInput { enter(center) }; mainClock.advanceTimeBy(1500); waitForIdle()
            onNodeWithText(tip, useUnmergedTree = true).assertExists()
            onNodeWithContentDescription(id).performMouseInput { exit() }; mainClock.advanceTimeBy(500); waitForIdle()
        }
        // Seitenleiste: kein Einstellungs-Kasten mehr – nur Status (Arbeitsordner, MCP, Klone)
        val side = onNodeWithContentDescription(app.claudia.ui.SIDE_CARDS).fetchSemanticsNode().boundsInRoot
        assertTrue("Zahnrad nicht in der Seitenleiste", r[0].right < side.left || r[0].bottom <= side.top)
        onAllNodes(androidx.compose.ui.test.hasText("Einstellungen"), useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
            assertFalse("kein Einstellungs-Text in der Seitenleiste", n.boundsInRoot.overlaps(side) && n.boundsInRoot.left >= side.left)
        }
        // ⚙ öffnet/schließt; in den Status-Karten springen nur die Symbole zum Reiter
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).performClick(); waitForIdle()
        assertTrue(c.settings.value != null)
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).performClick(); waitForIdle()
        assertNull(c.settings.value)
        onNodeWithContentDescription(app.claudia.ui.MCP_MANAGE).performClick(); waitForIdle()
        assertEquals(Claudia.SettingsPage.MCP, c.settings.value); c.closeSettings(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.CLONES_MANAGE).performScrollTo().performClick(); waitForIdle()
        assertEquals(Claudia.SettingsPage.CLONES, c.settings.value); c.closeSettings(); waitForIdle()
        // Strg+I öffnet „Über“
        assertTrue(uiShortcut(c, Key.I, ctrl = true)); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_BUTTONS).assertExists()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_CLOSE).performClick(); waitForIdle()
        assertFalse(c.about.value)
    }

    @Test fun copyleftAhghAndNoOldPackageNames() {
        assertTrue(File("LICENSE").readLines()[0] == "Copyright: Copyleft 🄯 2026 AHGH")
        listOf("LICENSE", "THIRD-PARTY-LICENSES.md", "README.md", "HANDBUCH.md").forEach { f ->
            val t = File(f).readText()
            assertFalse("$f: alter Inhaber", t.contains("meshchosei (Andreas)") || t.contains("(Andreas)"))
            assertFalse("$f: 0.5-Pakete", Regex("""_0\.5_amd64""").containsMatchIn(t))
        }
        listOf("THIRD-PARTY-LICENSES.md", "README.md", "HANDBUCH.md").forEach { assertTrue(it, File(it).readText().contains("Copyleft 🄯 2026 AHGH")) }
        val third = File("THIRD-PARTY-LICENSES.md").readText()
        listOf("claudia_1.5.2_amd64.deb", "claudia-headless_1.5.2_amd64.deb").forEach { assertTrue(it, third.contains(it)) }
        assertEquals("Copyleft 🄯 2026 AHGH", app.claudia.ui.COPYLEFT_LINE)
    }

    /** Knopf-Rollen im Quelltext: Schließen/Abbrechen/Fertig neutral, Löschen/Entfernen rot, Speichern/Verbinden blau. */
    @Test fun buttonRolesAreConsistentEverywhere() {
        val call = Regex("""\b(CalmButton|RowButton|BarButton|NeutralButton|DangerButton|PrimaryButton|DisclaimerButton|TextButton|OutlinedButton)\(""")
        val roles = mapOf("Schließen" to "neutral", "Abbrechen" to "neutral", "Fertig" to "neutral", "Löschen" to "red", "Entfernen" to "red",
            "Speichern" to "blue", "Verbinden" to "blue")
        val bad = mutableListOf<String>(); var seen = 0
        File("src/main/kotlin/app/claudia/ui").listFiles()!!.filter { it.extension == "kt" }.forEach { f ->
            f.readLines().forEachIndexed { i, l ->
                if (!call.containsMatchIn(l)) return@forEachIndexed
                roles.forEach { (w, role) ->
                    if (!Regex("""tr\([^)]*"$w"""").containsMatchIn(l)) return@forEach
                    seen++
                    val ok = when (role) {
                        "neutral" -> (l.contains("NeutralButton(") || l.contains("BarButton(") || l.contains("RowButton(")) && !l.contains("b.red") && !l.contains("b.blue") && !l.contains("PrimaryButton(")
                        "red" -> l.contains("DangerButton(") || l.contains("b.red")
                        else -> l.contains("PrimaryButton(") || l.contains("b.blue")
                    }
                    if (!ok) bad += "${f.name}:${i + 1} $w → $role: ${l.trim().take(140)}"
                }
            }
        }
        assertTrue("zu wenige Knöpfe gefunden: $seen", seen >= 25)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun closeButtonsNeutralAndSelectionBlueInDialogs() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = instance(tmp.newFolder())
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_COPYLEFT).assertExists()
        onNodeWithText("Copyleft 🄯 2026 AHGH").assertExists()
        fun edge(id: String) = onNodeWithContentDescription(id).captureToImage().toPixelMap().let { it[0, it.height / 2] to it[it.width / 2, it.height / 2] }
        val about = edge(app.claudia.ui.ABOUT_CLOSE); val upd = edge(app.claudia.ui.ABOUT_CHECK)
        assertEquals("„Schließen“ wie die übrigen neutralen Knöpfe", upd.first, about.first)
        onNodeWithContentDescription(app.claudia.ui.ABOUT_DISCLAIMER).performClick(); waitForIdle()
        val disc = edge(app.claudia.ui.DISCLAIMER_CLOSE)
        assertEquals("Disclaimer-„Schließen“ nicht mehr blau", about.first, disc.first)
        val blue = app.claudia.ui.BauhausLight.blue
        assertTrue("keine blaue Kontur", disc.first != blue)
        onNodeWithContentDescription(app.claudia.ui.DISCLAIMER_CLOSE).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.ABOUT_CLOSE).performClick(); waitForIdle()
        // aktive Auswahl (Zeitmodus/Tage) blau
        c.openSettings(Claudia.SettingsPage.COMMANDS); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SCHED_ADD).performClick(); waitForIdle()
        val chip = onNodeWithContentDescription(app.claudia.ui.SCHED_DAYS + "DAILY").performScrollTo().captureToImage().toPixelMap()
        assertEquals(blue, chip[0, chip.height / 2])
    }

    @Test fun unifiedConnectMessagesWithNameTypeAddressAndModel() = runBlocking {
        fun p(kind: PeerKind, url: String, label: String?, host: String?, model: String?) =
            Peer("c-1a2b3c", 47920, model, null, "ready", "0.9", 0, url = url, kind = kind, label = label, hostname = host)
        assertEquals("Klon vserver verbunden (Abgesichert · 127.0.0.1:47920 · gpt-oss-20b)",
            p(PeerKind.SECURE, "http://127.0.0.1:47920/mcp", "vserver", null, "gpt-oss-20b").connectedText())
        assertEquals("Klon bunker verbunden (LAN · 192.168.178.100:47920 · Qwen2.5-Coder-32B)",
            p(PeerKind.LAN, "http://192.168.178.100:47920/mcp", null, "bunker.fritz.box", "Qwen2.5-Coder-32B").connectedText())
        // per IP eingetragener Klon im Heimnetz: Name aus dem Hostnamen, Typ LAN
        assertEquals("Klon bunker verbunden (LAN · 192.168.178.100:47920 · Qwen2.5-Coder-32B)",
            p(PeerKind.REMOTE, "http://192.168.178.100:47920/mcp", "192.168.178.100", "bunker", "Qwen2.5-Coder-32B").connectedText())
        assertEquals("Klon nas verbunden (Remote · 203.0.113.5:47920)", p(PeerKind.REMOTE, "http://203.0.113.5:47920/mcp", "nas", "x", null).connectedText())
        assertEquals("Klon tunnel verbunden (Remote · 127.0.0.1:47920)", p(PeerKind.REMOTE, "http://127.0.0.1:47920/mcp", "tunnel", null, null).connectedText())
        assertEquals("ohne Name/Host bleibt die ID", "c-1a2b3c", p(PeerKind.REMOTE, "http://h:1/mcp", null, null, null).displayName())
        // echte Verbindung: Meldung im Verlauf im selben Schema
        val dir = tmp.newFolder()
        val worker = instance(dir)
        val m = instance(dir)
        m.peers.refresh()
        val t0 = System.currentTimeMillis()
        while (m.history.events.value.none { it.text.startsWith("Klon ${worker.instances.selfId} verbunden") } && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertTrue(m.history.events.value.any { it.text == "Klon ${worker.instances.selfId} verbunden (lokal · 127.0.0.1:${worker.server.actualPort} · qwen2.5-coder:7b)" })
        // „CLAUDiA im LAN gefunden“ nur für neue, nicht gekoppelte Instanzen
        fun lan(id: String, port: Int) = app.claudia.peer.LanInstance(app.claudia.peer.LanAnnounce(id, "bunker", port, null, "ready", 0), "127.0.0.1", false, 0)
        assertTrue("verbunden → keine LAN-Meldung", m.lanPaired(lan(worker.instances.selfId, worker.server.actualPort)))
        assertFalse(m.lanPaired(lan("c-ffffff", 47999)))
    }

    // ------------------------------------------------------------------ Zeitplaner

    @Test fun scheduleRulesFixedTimeRangeAndDays() {
        val mon = LocalDateTime.of(2026, 12, 7, 7, 30)                       // Montag
        val s = Schedule("s1", "Wetter", "Wie ist das Wetter in Shanghai?", time = "07:30")
        assertTrue(ScheduleRules.due(s, mon))
        assertFalse(ScheduleRules.due(s, mon.minusMinutes(1)))
        assertTrue("nachholen", ScheduleRules.due(s, mon.plusMinutes(90)))
        assertFalse("zu spät", ScheduleRules.due(s, mon.plusHours(3)))
        assertFalse("heute schon gelaufen", ScheduleRules.due(s.copy(lastRunDate = "2026-12-07"), mon))
        assertTrue(ScheduleRules.due(s.copy(lastRunDate = "2026-12-06"), mon))
        assertFalse(ScheduleRules.due(s.copy(enabled = false), mon))
        assertFalse(ScheduleRules.due(s.copy(days = Schedule.Days.WEEKEND), mon))
        assertTrue(ScheduleRules.due(s.copy(days = Schedule.Days.WEEKEND), mon.plusDays(5)))                // Samstag
        assertFalse(ScheduleRules.due(s.copy(days = Schedule.Days.WEEKDAYS), mon.plusDays(6)))             // Sonntag
        val r = s.copy(mode = Schedule.Mode.RANGE, time = "09:00", end = "11:00")
        assertFalse(ScheduleRules.due(r, mon.withHour(8).withMinute(59)))
        assertTrue(ScheduleRules.due(r, mon.withHour(10))); assertTrue(ScheduleRules.due(r, mon.withHour(11).withMinute(0)))
        assertFalse(ScheduleRules.due(r, mon.withHour(11).withMinute(1)))
        assertEquals("09:00–11:00 · Täglich", r.whenText())
        // Prüfung
        listOf(s.copy(name = ""), s.copy(prompt = " "), s.copy(time = "7:30"), s.copy(time = "24:00"), r.copy(end = "08:00")).forEach {
            assertTrue(it.toString(), runCatching { it.validate() }.isFailure)
        }
    }

    @Test fun schedulerRunsLocalAndCloneTasksOncePerDayAndPersists() = runBlocking {
        val dir = tmp.newFolder()
        val calls = CopyOnWriteArrayList<Pair<String, String>>()
        val worker = instance(dir, "Sonnig, 18 °C", calls, gui = false)
        val m = instance(dir, "Bewölkt, 9 °C")
        m.peers.refresh()
        val now = LocalDateTime.of(2026, 12, 7, 7, 31)
        m.schedules.save(Schedule("w1", "Wetter", "Wie ist das Wetter in Shanghai?", time = "07:30"))
        m.schedules.save(Schedule("w2", "Klon-Wetter", "Wie ist das Wetter in Berlin?", target = app.claudia.peer.LanDiscovery.hostname(),
            mode = Schedule.Mode.RANGE, time = "07:00", end = "08:00", days = Schedule.Days.WEEKDAYS))
        val file = File(m.config.dir, "schedules.json")
        assertTrue(file.exists())
        assertEquals(listOf("w1", "w2"), m.schedulerTick(now).sorted())
        waitIdle(m)
        val t0 = System.currentTimeMillis()
        while (m.history.events.value.none { it.text.startsWith("[Zeitplan · Klon-Wetter] · ") } && System.currentTimeMillis() - t0 < 15_000) Thread.sleep(50)
        val ev = m.history.events.value
        assertTrue(ev.any { it.kind == HistoryEvent.Kind.PROMPT && it.text == "[Zeitplan · Wetter] Wie ist das Wetter in Shanghai?" })
        assertTrue(ev.any { it.kind == HistoryEvent.Kind.ANSWER && it.text == "Bewölkt, 9 °C" })
        assertTrue(ev.any { it.kind == HistoryEvent.Kind.ANSWER && it.text.startsWith("[Zeitplan · Klon-Wetter] · ") && it.text.contains("Sonnig, 18 °C") })
        assertTrue(calls.any { it.second.startsWith("AUSFÜHRUNGSMODUS") })                    // Klon lief mit strikter Disziplin
        // last_run_date gespeichert, kein zweiter Lauf am selben Tag
        val saved = JSONObject(file.readText()).getJSONArray("schedules")
        assertEquals(listOf("2026-12-07", "2026-12-07"), (0 until saved.length()).map { saved.getJSONObject(it).getString("last_run_date") })
        assertTrue(m.schedulerTick(now.plusMinutes(5)).isEmpty())
        assertEquals("Bewölkt, 9 °C", ScheduleStore(file).get("w1")!!.lastResult)
        // ▶ Jetzt ausführen: läuft sofort, ändert last_run_date nicht
        waitIdle(m)
        assertTrue(m.runSchedule(m.schedules.get("w1")!!, manual = true, now = now.plusDays(1)))
        waitIdle(m)
        assertEquals("2026-12-07", m.schedules.get("w1")!!.lastRunDate)
        // nächster Tag: wieder fällig
        assertTrue("w1" in m.schedulerTick(now.plusDays(1)))
    }

    @Test fun cloneScheduleToolsOnHeadless() = runBlocking {
        val dir = tmp.newFolder()
        val clone = instance(dir, gui = false)
        val m = instance(dir)
        m.peers.refresh()
        val id = clone.instances.selfId
        val saved = m.peers.call(id, SCHEDULE_SAVE, JSONObject().put("name", "Backup-Check").put("prompt", "Prüfe /var/backups")
            .put("time", "03:15").put("days", "weekdays"))
        val sid = saved.getJSONObject("schedule").getString("id")
        assertEquals("Backup-Check", clone.schedules.get(sid)!!.name)
        assertEquals(Schedule.Days.WEEKDAYS, clone.schedules.get(sid)!!.days)
        assertEquals(sid, m.peers.call(id, SCHEDULE_LIST, JSONObject()).getJSONArray("schedules").getJSONObject(0).getString("id"))
        // ungültig → Fehler mit Klartext
        assertTrue(runCatching { m.peers.call(id, SCHEDULE_SAVE, JSONObject().put("name", "x").put("prompt", "y").put("time", "25:00")) }
            .exceptionOrNull()!!.message!!.contains("ungültig"))
        m.peers.call(id, SCHEDULE_DELETE, JSONObject().put("id", sid))
        assertTrue(clone.schedules.list.value.isEmpty())
        assertTrue(File(clone.config.dir, "schedules.json").exists())
    }

    // ------------------------------------------------------------------ Modell-Suche

    @Test fun modelSearchFilterMatchesIdAndProvider() {
        val models = listOf(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"), LlmModel(Provider.OLLAMA, "llama3.2:3b"),
            LlmModel(Provider.OPENROUTER, "meta-llama/llama-3.3-70b-instruct:free"), LlmModel(Provider("GROQ", "Groq", "https://api.groq.com/openai/v1"), "llama-3.1-8b-instant"))
        assertEquals(models, app.claudia.ui.filterModels(models, ""))
        assertEquals(listOf("qwen2.5-coder:7b"), app.claudia.ui.filterModels(models, "QWEN").map { it.id })
        assertEquals(listOf("llama-3.1-8b-instant"), app.claudia.ui.filterModels(models, "groq").map { it.id })
        assertEquals(listOf("meta-llama/llama-3.3-70b-instruct:free"), app.claudia.ui.filterModels(models, "llama free").map { it.id })   // alle Wörter
        assertTrue(app.claudia.ui.filterModels(models, "gibtsnicht").isEmpty())
        assertTrue(app.claudia.ui.modelMatches("x", "Ollama (lokal)", "lokal"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun modelMenuSearchAtBottomChatScrollbarCopyAndSettingsPages() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = instance(tmp.newFolder())
        repeat(40) { c.history.add(HistoryEvent.Kind.ANSWER, "Antwort $it\nmit zweiter Zeile") }
        c.history.add(HistoryEvent.Kind.PROMPT, "Frage")
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        // Chat: Scrollbalken; „Gesamten Chat kopieren“ als kleines Icon direkt neben dem Chat-Leeren-Icon (kein Text-Button)
        onNodeWithContentDescription(app.claudia.ui.CHAT_SCROLLBAR).assertExists()
        onNodeWithText("Gesamten Chat kopieren", useUnmergedTree = true).assertDoesNotExist()
        val pane = onNodeWithContentDescription(app.claudia.ui.CHAT_PANE).fetchSemanticsNode().boundsInRoot
        val copyBtn = onNodeWithContentDescription(app.claudia.ui.COPY_ALL).fetchSemanticsNode().boundsInRoot
        val clearBtn = onNodeWithContentDescription(app.claudia.ui.CLEAR_CHAT).fetchSemanticsNode().boundsInRoot
        assertTrue("oben rechts: $copyBtn / $pane", copyBtn.top - pane.top < 40 && pane.right - copyBtn.right < 80)
        assertTrue("kompakt, direkt neben Leeren: $copyBtn / $clearBtn", copyBtn.width < 30 && clearBtn.left - copyBtn.right in 0f..6f)
        // Seitenleiste: nur der Arbeitsordner, keine Git-Auflistung
        onNodeWithText("ARBEITSORDNER", useUnmergedTree = true).assertExists()
        onNodeWithText("ARBEITSORDNER & GIT", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithContentDescription(app.claudia.ui.WORKSPACE_PATH).assertExists()
        onNodeWithText("Kein Git-Repository gefunden.", useUnmergedTree = true).assertDoesNotExist()
        // Kopfleiste: ↻ direkt rechts an der LLM-Auswahl; rechts Wecker direkt vor „?“, dann „Über“
        val field = onNodeWithContentDescription(app.claudia.ui.MODEL_FIELD).fetchSemanticsNode().boundsInRoot
        val refresh = onNodeWithContentDescription(app.claudia.ui.REFRESH_MODELS).fetchSemanticsNode().boundsInRoot
        val sched = onNodeWithContentDescription(app.claudia.ui.SCHEDULE_BUTTON).fetchSemanticsNode().boundsInRoot
        val help = onNodeWithContentDescription(app.claudia.ui.HELP_BUTTON).fetchSemanticsNode().boundsInRoot
        val about = onNodeWithContentDescription(app.claudia.ui.ABOUT_BUTTON).fetchSemanticsNode().boundsInRoot
        assertTrue("↻ neben der Auswahl: $refresh / $field", refresh.left - field.right in 0f..12f)
        assertTrue("Zeitplan direkt vor ?: $sched / $help", help.left - sched.right in 0f..8f && kotlin.math.abs(sched.center.y - help.center.y) < 1f)
        assertTrue("Zeitplan rechts, weit weg von der Modell-Gruppe", sched.left - refresh.right > 200f)
        assertTrue("Über ganz rechts, nichts dahinter", about.left > help.right && about.left - help.right < 10f)
        // reine Icons ohne Text-Label (Bedeutung im Tooltip): Wecker als einfarbiges Vektor-Icon (kein Emoji), ↻, ?
        onNodeWithText("⏰", useUnmergedTree = true).assertDoesNotExist(); onNodeWithText("?", useUnmergedTree = true).assertExists()
        listOf("⏰ Zeitplan", "? Hilfe", "↻ Modelle").forEach { onNodeWithText(it, substring = true, useUnmergedTree = true).assertDoesNotExist() }
        listOf(sched, help, refresh).forEach { r -> assertTrue("quadratisches Icon: $r", kotlin.math.abs(r.width - r.height) < 2f && r.width < 45f) }
        // Modell-Menü per Kürzel, Suchfeld unten, filtert, × leert
        uiShortcut(c, Key.M, ctrl = true); waitForIdle()
        val box = onNodeWithContentDescription(app.claudia.ui.MODEL_SEARCH_BOX + app.claudia.ui.MODEL_SEARCH).fetchSemanticsNode().boundsInRoot
        val list = onNodeWithContentDescription(app.claudia.ui.MODEL_MENU).fetchSemanticsNode().boundsInRoot
        assertTrue("Suchfeld unter der Liste: $box / $list", box.top >= list.top && kotlin.math.abs(box.height - 40f) < 2f)
        onNodeWithContentDescription(app.claudia.ui.MODEL_ITEM + "OLLAMA:llama3.2:3b", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(app.claudia.ui.MODEL_SEARCH).performTextInput("deepseek"); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.MODEL_ITEM + "OLLAMA:llama3.2:3b", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithContentDescription(app.claudia.ui.MODEL_ITEM + "OLLAMA:deepseek-r1:14b", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(app.claudia.ui.MODEL_SEARCH_CLEAR + app.claudia.ui.MODEL_SEARCH).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.MODEL_ITEM + "OLLAMA:llama3.2:3b", useUnmergedTree = true).assertExists()
        c.setModelMenu(false); waitForIdle()
        // ⏰ öffnet Befehle & Zeitplan; Aufgabe anlegen
        onNodeWithContentDescription(app.claudia.ui.SCHEDULE_BUTTON).performClick(); waitForIdle()
        assertEquals(Claudia.SettingsPage.COMMANDS, c.settings.value)
        onNodeWithContentDescription(app.claudia.ui.SCHED_ADD).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SCHED_NAME).performTextInput("Wetter")
        onNodeWithContentDescription(app.claudia.ui.SCHED_PROMPT).performTextInput("Wie ist das Wetter in Shanghai?")
        onNodeWithContentDescription(app.claudia.ui.SCHED_MODE + "RANGE").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SCHED_END).performScrollTo().performTextInput("09:30")
        onNodeWithContentDescription(app.claudia.ui.SCHED_DAYS + "WEEKDAYS").performScrollTo().performClick()
        onNodeWithContentDescription(app.claudia.ui.SCHED_SAVE_BTN).performScrollTo().performClick(); waitForIdle()
        val s = c.schedules.list.value.single()
        assertEquals(listOf("Wetter", "08:00", "09:30"), listOf(s.name, s.time, s.end)); assertEquals(Schedule.Days.WEEKDAYS, s.days); assertEquals(Schedule.LOCAL, s.target)
        onNodeWithContentDescription(app.claudia.ui.SCHED_ROW + "Wetter").assertExists()
        onNodeWithContentDescription(app.claudia.ui.SCHED_TOGGLE + "Wetter", useUnmergedTree = true).performClick(); waitForIdle()
        assertFalse(c.schedules.list.value.single().enabled)
        // Oberfläche & Darstellung → Tastenkürzel: macOS-Vorgabe, Aufzeichnen mit Doppelbelegung
        c.openSettings(Claudia.SettingsPage.INTERFACE); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SHORTCUT_PRESET + "MAC").performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SHORTCUT_PRESET + "MAC").assertIsSelected()
        assertEquals(KeyCombo("N", meta = true), c.shortcuts.binding(ShortcutAction.NEW_CHAT))
        onNodeWithContentDescription(app.claudia.ui.SHORTCUT_RESET).performClick(); waitForIdle()
        assertEquals(ShortcutPreset.LINUX, c.shortcuts.preset)
        onNodeWithContentDescription(app.claudia.ui.SHORTCUT_KEY + "SCHEDULE").performClick(); waitForIdle()
        assertTrue(c.shortcutRecording)
        onNodeWithText("Taste drücken …", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(app.claudia.ui.SHORTCUT_KEY + "SCHEDULE").performKeyInput {
            keyDown(Key.CtrlLeft); keyDown(Key.N); keyUp(Key.N); keyUp(Key.CtrlLeft)
        }
        waitForIdle()
        assertFalse(c.shortcutRecording)
        assertEquals(KeyCombo("N", ctrl = true), c.shortcuts.binding(ShortcutAction.SCHEDULE))
        assertEquals(ShortcutPreset.CUSTOM, c.shortcuts.preset)
        onNodeWithContentDescription(app.claudia.ui.SHORTCUT_CONFLICT + "SCHEDULE").assertExists()
        onNodeWithContentDescription(app.claudia.ui.SHORTCUT_PRESET + "CUSTOM").assertIsSelected()
        assertTrue(c.settings.value != null)                                                    // Strg+N hat nichts anderes ausgelöst
    }
}
