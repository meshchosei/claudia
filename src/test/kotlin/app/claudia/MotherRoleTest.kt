package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpClient
import app.claudia.mcp.McpServer
import app.claudia.mcp.ServedTool
import app.claudia.peer.CloneAdmin
import app.claudia.peer.CloneAdminTool
import app.claudia.peer.CloneBuild
import app.claudia.peer.CloneList
import app.claudia.peer.LanAnnounce
import app.claudia.peer.LanDiscovery
import app.claudia.peer.LanPacket
import app.claudia.peer.MotherLock
import app.claudia.peer.ROLE_GONE
import app.claudia.peer.ROLE_MOTHER
import app.claudia.peer.ROLE_SISTER
import app.claudia.peer.RemoteInstance
import app.claudia.peer.Role
import app.claudia.peer.STATUS_READY
import app.claudia.peer.SecureClone
import app.claudia.peer.Team
import app.claudia.ui.ADMIN_TAB
import app.claudia.ui.BUILD_CLONE_TOGGLE
import app.claudia.ui.CLONE_ADMIN
import app.claudia.ui.CLONE_DELETE
import app.claudia.ui.CLONE_NAME
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.HANDOVER_NONE
import app.claudia.ui.HANDOVER_PICK
import app.claudia.ui.HANDOVER_TRANSFER
import app.claudia.ui.HandoverDialog
import app.claudia.ui.MODEL_ACTIVE
import app.claudia.ui.MODEL_PICK
import app.claudia.ui.KEY_STATUS_ROW
import app.claudia.ui.KEY_EDITOR
import app.claudia.ui.KEY_FIELD
import app.claudia.ui.KEY_SEND
import app.claudia.ui.KEY_DELETE
import app.claudia.ui.REFRESH_CLONE_MODELS
import app.claudia.ui.SISTER_NOTICE
import app.claudia.ui.TAKE_MOTHER
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.assert
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress

/** Eine Mutter (mother.lock + role in der LAN-Discovery), Übergabe, Admin-Sperre auf Schwestern, Modelle der Klone, ältere Klon-Builds. */
class MotherRoleTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val servers = mutableListOf<McpServer>()
    @After fun tearDown() { apps.forEach { it.shutdown() }; servers.forEach { it.stop() } }

    private val lockFile by lazy { File(tmp.newFolder("state"), "mother.lock") }
    private val instDir by lazy { tmp.newFolder("instances") }

    private fun gui(lock: MotherLock? = MotherLock(lockFile), http: app.claudia.core.Http = JdkHttp()): Claudia {
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), http, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = instDir,
            discovery = { LlmDiscovery(app.claudia.FakeHttp(), home, env = emptyMap()) }, motherLock = lock).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    // ------------------------------------------------------------------ mother.lock & Übergabe

    @Test fun onlyOneMotherSecondGuiIsSisterAndHandoverWorks() {
        val a = gui(); val b = gui()
        assertEquals(Role.MOTHER, a.role.value); assertEquals(Role.SISTER, b.role.value)
        assertTrue(a.startServer()); assertTrue(b.startServer())
        val holder = MotherLock(lockFile).holder()!!
        assertEquals(a.instances.selfId, holder.id); assertEquals(a.server.actualPort, holder.port)
        assertTrue(b.motherInfo()!!.contains(a.instances.selfId))
        // Rollen im Handshake: a sieht b als Schwester → Übergabe-Kandidat
        val peers = runBlocking { a.peers.refresh() }
        assertEquals("sister", peers.single().role); assertEquals(listOf(b.instances.selfId), a.handoverCandidates().map { it.id })
        // Übergabe: b übernimmt sofort, a wird Schwester
        runBlocking { a.transferMother(b.instances.selfId) }
        assertEquals(Role.MOTHER, b.role.value); assertEquals(Role.SISTER, a.role.value)
        assertEquals(b.instances.selfId, MotherLock(lockFile).holder()!!.id)
        assertTrue(b.history.events.value.any { it.text.startsWith("Diese Instanz ist jetzt die Mutter") })
        // Mutter beendet: Sperre und Datei weg – a wird NICHT von selbst Mutter, die nächste gestartete Instanz schon
        b.shutdown(); apps.remove(b)
        assertFalse(lockFile.exists()); assertNull(MotherLock(lockFile).holder())
        assertEquals(Role.SISTER, a.role.value); assertNull(a.motherInfo())
        val c = gui()
        assertEquals(Role.MOTHER, c.role.value)
    }

    @Test fun staleLockFileWithoutHolderDoesNotBlock() {
        lockFile.writeText(MotherLock.Info("caltalt", 999999, 47920, 1).toJson().toString())   // von einem Absturz übrig
        assertNull(MotherLock(lockFile).holder())
        assertEquals(Role.MOTHER, gui().role.value)
    }

    @Test fun failedHandoverKeepsMother() {
        val a = gui(); a.startServer()
        try { runBlocking { a.transferMother("cgibtsnicht") }; fail() } catch (e: Exception) { assertTrue(e.message!!.contains("fehlgeschlagen")) }
        assertEquals(Role.MOTHER, a.role.value); assertEquals(a.instances.selfId, MotherLock(lockFile).holder()!!.id)
    }

    @Test fun headlessAndSecuredClonesAreNeverMother() {
        val home = tmp.newFolder()
        val h = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), gui = false,
            discovery = { LlmDiscovery(app.claudia.FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        assertEquals(Role.CLONE, h.role.value); assertNull(h.motherLock)
        val s = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock("ab".repeat(32)),
            discovery = { LlmDiscovery(app.claudia.FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        assertEquals(Role.CLONE, s.role.value)
        assertTrue(s.servedTools().none { it.name == "claudia_take_mother" })
    }

    // ------------------------------------------------------------------ LAN: role=mother, Abmeldung, eine Mutter im Team

    @Test fun lanAnnouncesRoleSignedByTeamAndByeRemovesImmediately() {
        val team = Team("team-secret-lang")
        val a = LanAnnounce("cmother1", "box", 47920, null, STATUS_READY, System.currentTimeMillis(), role = ROLE_MOTHER, since = 1000)
        val bytes = LanPacket.encode(a, team)
        val d = LanPacket.decode(bytes)!!
        assertEquals(ROLE_MOTHER, d.role); assertEquals(1000L, d.since); assertTrue(d.mother)
        assertTrue(LanPacket.sameTeam(d, team, System.currentTimeMillis()))
        // Rolle gefälscht → kein Team-Nachweis mehr
        val forged = String(bytes).replace("\"since\":1000", "\"since\":1")
        assertFalse(LanPacket.sameTeam(LanPacket.decode(forged.toByteArray())!!, team, System.currentTimeMillis()))
        // Abmeldung beim Beenden entfernt den Eintrag sofort (kein Geist)
        val lan = LanDiscovery("cself01", { null }, { team })
        assertTrue(lan.receive(bytes, bytes.size, InetAddress.getLoopbackAddress())); assertEquals(1, lan.found.value.size)
        val bye = LanPacket.encode(a.copy(role = ROLE_GONE, since = 0, ts = System.currentTimeMillis()), team)
        lan.receive(bye, bye.size, InetAddress.getLoopbackAddress())
        assertTrue(lan.found.value.isEmpty())
    }

    @Test fun youngerMotherYieldsToOlderTeamMotherInLan() {
        val a = gui(); assertTrue(a.isMother)
        val team = Team("team-secret-lang"); a.setTeamSecret("team-secret-lang")
        fun inst(id: String, since: Long, role: String = ROLE_MOTHER) = app.claudia.peer.LanInstance(
            LanAnnounce(id, "andere", 47920, null, STATUS_READY, System.currentTimeMillis(), role = role, since = since), "192.168.1.9", true, System.currentTimeMillis())
        a.checkLanMother(listOf(inst("cjung01", System.currentTimeMillis() + 60_000)))           // jüngere Mutter: bleibt
        assertTrue(a.isMother)
        a.checkLanMother(listOf(inst("calt001", 5, ROLE_SISTER)))                              // Schwester: egal
        assertTrue(a.isMother)
        a.checkLanMother(listOf(inst("calt001", 5)))                                            // ältere Team-Mutter: Schwester werden
        assertEquals(Role.SISTER, a.role.value); assertFalse(lockFile.exists())
        assertTrue(a.history.events.value.any { it.text.startsWith("Im LAN ist bereits eine Mutter aktiv") })
        assertTrue(team.token.isNotEmpty())
    }

    // ------------------------------------------------------------------ Admin-Sperre auf Schwestern

    @Test fun sisterHasNoAdminRights() {
        val a = gui(); val b = gui()
        assertTrue(a.isMother); assertFalse(b.isMother)
        val msg = "Nur die aktive Mutter-Instanz hat Admin-Rechte"
        listOf<() -> Unit>(
            { b.addRemote(RemoteInstance.of("10.0.0.2", 47920, "x".repeat(32), "x")) },
            { b.removeRemote(RemoteInstance.of("10.0.0.2", 47920, "x".repeat(32), "x")) },
            { b.forgetSecureClone("x") },
            { runBlocking { b.cloneCall("cirgend1", CloneAdmin.STATUS) } },
            { runBlocking { b.transferMother("cirgend1") } },
        ).forEach { f -> try { f(); fail() } catch (e: IllegalStateException) { assertTrue(e.message, e.message!!.startsWith(msg)) } }
        assertNull(b.buildSecureClone("test-box", CloneBuild.Expiry.HOUR, "amd64", false)); assertEquals(msg, b.cloneBuild.value.error)
        val out = runBlocking { (b.tools["clone_admin"] as CloneAdminTool).run(JSONObject().put("instance", "x").put("action", "status")) }
        assertTrue(out.isError); assertEquals(msg, out.text)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun sisterUiShowsNoticeDisablesAdminAndCanTakeOverWhenNoMother() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val a = gui(); a.startServer()
        // b ist Schwester, hat aber einen (früher eingetragenen) Klon in seiner Konfiguration
        val b = gui(); b.startServer()
        b.secureClones.add(SecureClone("probe", "ab".repeat(32), 0, "amd64", 47999))
        b.remotes.add(RemoteInstance("127.0.0.1", 47999, "ab".repeat(32), "claudia-clone-probe (SSH-Tunnel)"))
        setContent { ClaudiaTheme(false) { ClaudiaApp(b, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithText("Schwester").assertExists()                                                  // Cockpit
        onNodeWithText("Mutter: ${a.instances.selfId} · Port ${a.server.actualPort} (dieser Rechner)").assertExists()
        b.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(SISTER_NOTICE).assertExists()
        onNodeWithText("Nur die aktive Mutter-Instanz hat Admin-Rechte").assertExists()
        onNodeWithText("Schwester (diese Instanz · Port ${b.server.actualPort})").assertExists()
        onNodeWithContentDescription(CLONE_ADMIN + "claudia-clone-probe").assertIsNotEnabled()
        onNodeWithContentDescription(CLONE_DELETE + "claudia-clone-probe").assertIsNotEnabled()
        runCatching { onNodeWithContentDescription(BUILD_CLONE_TOGGLE).performClick() }                // gesperrt: klappt nicht auf
        waitForIdle(); onNodeWithContentDescription(CLONE_NAME).assertDoesNotExist()
        onNodeWithContentDescription(TAKE_MOTHER).assertDoesNotExist()                              // es gibt ja eine Mutter
        // Mutter beendet ohne Übergabe → b bietet „Mutter-Rolle übernehmen“ an
        a.shutdown(); apps.remove(a)
        b.closeSettings(); waitForIdle(); b.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithText("Keine Mutter aktiv (nächste gestartete Instanz wird Mutter)").assertExists()
        onNodeWithContentDescription(TAKE_MOTHER).performClick(); waitForIdle()
        assertEquals(Role.MOTHER, b.role.value)
        onNodeWithContentDescription(SISTER_NOTICE).assertDoesNotExist()
        onNodeWithText("Mutter (diese Instanz · Port ${b.server.actualPort})").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun handoverDialogTransfersOrLeavesNoMother() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val a = gui(); a.startServer(); val b = gui(); b.startServer()
        runBlocking { a.peers.refresh() }
        var exited = 0; var cancelled = 0
        setContent { ClaudiaTheme(false) { HandoverDialog(a, onExit = { exited++ }, onCancel = { cancelled++ }) } }
        waitForIdle()
        onNodeWithText("MUTTER-ROLLE ÜBERTRAGEN").assertExists()
        onNodeWithText(app.claudia.ui.HANDOVER_TEXT).assertExists()
        onNodeWithText("Mutter-Rolle an eine laufende Schwester übertragen?").assertDoesNotExist()       // keine Dopplung mehr
        onNodeWithContentDescription(HANDOVER_PICK + b.instances.selfId).assertExists()
            .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, true))
        // drei gleich hohe, einzeilige Knöpfe in einer Reihe: Abbrechen · Ohne Übergabe beenden · Übertragen & beenden
        val btn = listOf(app.claudia.ui.HANDOVER_CANCEL, HANDOVER_NONE, HANDOVER_TRANSFER).map { onNodeWithContentDescription(it).getBoundsInRoot() }
        assertTrue("gleich hoch: $btn", btn.map { it.bottom - it.top }.distinct().size == 1)
        assertTrue("eine Reihe: $btn", btn.map { it.top }.distinct().size == 1)
        assertTrue("Reihenfolge: $btn", btn[0].right < btn[1].left && btn[1].right < btn[2].left)
        listOf("Abbrechen", "Ohne Übergabe beenden", "Übertragen & beenden").forEach { t ->
            val n = onNodeWithText(t, useUnmergedTree = true).fetchSemanticsNode(); assertTrue("$t einzeilig: ${n.size}", n.size.height < 30)
        }
        onNodeWithContentDescription(HANDOVER_TRANSFER).performClick()
        waitUntil(5000) { exited == 1 }
        assertEquals(Role.MOTHER, b.role.value); assertEquals(Role.SISTER, a.role.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun handoverDialogWithoutMotherReleasesOnly() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val a = gui(); a.startServer(); val b = gui(); b.startServer()
        runBlocking { a.peers.refresh() }
        var exited = 0
        setContent { ClaudiaTheme(false) { HandoverDialog(a, onExit = { exited++ }, onCancel = {}) } }
        waitForIdle()
        onNodeWithContentDescription(HANDOVER_NONE).performClick(); waitForIdle()
        assertEquals(1, exited); assertFalse(a.isMother); assertFalse(b.isMother); assertNull(MotherLock(lockFile).holder())
    }

    // ------------------------------------------------------------------ clone_get_models / clone_set_model

    private val tags = HttpResult(200, """{"models":[{"name":"qwen2.5-coder:7b"},{"name":"llama3.2:3b"}]}""")

    private fun securedCloneWithModels(t: HttpResult = tags): Claudia {
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock("cd".repeat(32)),
            discovery = { LlmDiscovery(app.claudia.FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to t)), home, env = emptyMap()) })
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() }; assertTrue(it.startServer()) }
    }

    private fun mcp(c: Claudia, tool: String, args: JSONObject = JSONObject()): Pair<JSONObject, Boolean> {
        val (t, e) = McpClient(JdkHttp(), "t", c.server.url) { c.lock.secret ?: c.config.mcpToken }.callTool(tool, args)
        return runCatching { JSONObject(t) }.getOrElse { JSONObject().put("error", t) } to e
    }

    @Test fun getAndSetModelOnClone() {
        val c = securedCloneWithModels()
        val g = mcp(c, CloneAdmin.GET_MODELS).first
        val models = g.getJSONArray("models").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        assertEquals(setOf("qwen2.5-coder:7b", "llama3.2:3b"), models.map { it.getString("id") }.toSet())
        assertEquals(c.model.value!!.id, g.getJSONObject("active").getString("id"))
        val other = models.first { it.getString("id") != c.model.value!!.id }
        val s = mcp(c, CloneAdmin.SET_MODEL, JSONObject().put("model", other.getString("key"))).first
        assertTrue(s.getBoolean("ok")); assertEquals(other.getString("id"), c.model.value!!.id)
        assertEquals(other.getString("id"), mcp(c, CloneAdmin.GET_MODELS).first.getJSONObject("active").getString("id"))
        assertTrue(mcp(c, CloneAdmin.SET_MODEL, JSONObject().put("model", "gibt-es-nicht")).second)
        // per id geht auch (eindeutig)
        assertTrue(mcp(c, CloneAdmin.SET_MODEL, JSONObject().put("model", "qwen2.5-coder:7b")).first.getBoolean("ok"))
        assertEquals("qwen2.5-coder:7b", c.model.value!!.id)
    }

    @Test fun normalClaudiaAsksBeforeRemoteModelSwitch() {
        val home = tmp.newFolder()
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), motherLock = null,
            discovery = { LlmDiscovery(app.claudia.FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to tags)), home, env = emptyMap()) }).also { apps += it }
        runBlocking { c.discoverModels() }; c.startServer()
        val before = c.model.value!!.id
        c.gate = app.claudia.tools.ConfirmationGate { false }
        assertFalse(mcp(c, CloneAdmin.GET_MODELS).second)                                          // lesen ohne Rückfrage
        assertTrue(mcp(c, CloneAdmin.SET_MODEL, JSONObject().put("model", "llama3.2:3b")).second)
        assertEquals(before, c.model.value!!.id)
    }

    /** Viele Modelle (echter Klon nach „Klon-Modelle neu laden“): das Menü klappt trotzdem direkt unter dem Knopf auf. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun modelMenuOpensRightBelowItsButtonEvenWithManyModels() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val many = HttpResult(200, """{"models":[""" + (1..120).joinToString(",") { """{"name":"modell-%03d:7b"}""".format(it) } + "]}")
        val clone = securedCloneWithModels(many)
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        ctrl.secureClones.add(SecureClone("x", "cd".repeat(32), 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, "cd".repeat(32), "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        waitUntil(5000) { runCatching { onNodeWithContentDescription(MODEL_ACTIVE).assertExists(); true }.getOrDefault(false) }
        val field = onNodeWithContentDescription(MODEL_PICK).fetchSemanticsNode().boundsInWindow
        assertEquals("kompakte 40-dp-Zeile", 40f, field.bottom - field.top, 1f)
        onNodeWithText("120 Modelle", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(MODEL_PICK).performClick(); waitForIdle()
        val active = clone.model.value!!
        val item = onNodeWithContentDescription("$MODEL_PICK: ${active.key}").fetchSemanticsNode().boundsInWindow
        // Menü direkt unter der Zeile, bündig, aktives Modell im Blick – nicht oben links im Fenster
        assertTrue("Zeile $field, aktiv $item", item.top >= field.bottom - 1 && item.bottom <= 860)
        assertTrue("Zeile $field, aktiv $item", kotlin.math.abs(item.left - field.left) <= 2)
        // wie oben: Suchfeld, Gruppenkopf mit Anzahl, begrenzte Höhe mit sichtbarem Scrollbalken – nichts abgeschnitten
        onNodeWithContentDescription(app.claudia.ui.MODEL_FILTER).assertExists()
        onNodeWithText("Ollama (lokal)  ·  120", substring = true, useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(app.claudia.ui.CLONE_MODEL_SCROLLBAR).assertExists()
        val box = onNodeWithContentDescription(app.claudia.ui.MODEL_MENU_BOX).fetchSemanticsNode().boundsInWindow
        assertTrue("Menü passt ins Fenster: $box", box.bottom <= 860 && box.bottom - box.top <= 420)
        // nur sichtbare Zeilen werden aufgebaut
        assertTrue(onAllNodes(androidx.compose.ui.test.hasContentDescription("$MODEL_PICK: ", substring = true)).fetchSemanticsNodes().size < 30)
        // Filter grenzt ein
        onNodeWithContentDescription(app.claudia.ui.MODEL_FILTER).performTextInput("modell-11"); waitForIdle()
        onNodeWithText("Ollama (lokal)  ·  10", substring = true, useUnmergedTree = true).assertExists()   // 110–119
        onNodeWithContentDescription(app.claudia.ui.MODEL_FILTER).performTextClearance(); waitForIdle()
        // anderes Modell (ganz unten) anklicken → sofort auf dem Klon aktiv
        val other = clone.models.value.maxBy { it.id.lowercase() }
        onNodeWithContentDescription(app.claudia.ui.CLONE_MODEL_MENU)
            .performScrollToNode(androidx.compose.ui.test.hasContentDescription("$MODEL_PICK: ${other.key}"))
        onNodeWithContentDescription("$MODEL_PICK: ${other.key}").performClick(); waitForIdle()
        waitUntil(10_000) { clone.model.value?.key == other.key }
    }

    /** Anbieter & Keys: nur die aufklappbare Liste – Zeile anklicken → 40-dp-Key-Feld mit Speichern/Löschen direkt darunter. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun providerListExpandsKeyFieldUnderTheRow() = runDesktopComposeUiTest(width = 1360, height = 1000) {
        val clone = securedCloneWithModels()
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        ctrl.secureClones.add(SecureClone("x", "cd".repeat(32), 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, "cd".repeat(32), "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        waitUntil(5000) { runCatching { onNodeWithContentDescription(KEY_STATUS_ROW + "groq").assertExists(); true }.getOrDefault(false) }
        // keine doppelte Knopfleiste und kein freistehendes Key-Feld
        listOf("hugging-face", "openrouter", "groq", "mistral-ai", "custom").forEach {
            onNodeWithContentDescription(KEY_STATUS_ROW + it).assertExists()
            onNodeWithContentDescription("Klon-Anbieter: $it").assertDoesNotExist()
        }
        onNodeWithContentDescription(KEY_FIELD).assertDoesNotExist()
        onNodeWithText("An Klon senden").assertDoesNotExist()
        // aufklappen: Feld direkt unter der Zeile
        val row = onNodeWithContentDescription(KEY_STATUS_ROW + "groq").performScrollTo().fetchSemanticsNode().boundsInWindow
        assertEquals(40f, row.bottom - row.top, 1f)
        onNodeWithContentDescription(KEY_STATUS_ROW + "groq").performClick(); waitForIdle()
        val ed = onNodeWithContentDescription(KEY_EDITOR + "groq", useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
        assertTrue("$row / $ed", ed.top >= row.bottom - 1 && ed.top <= row.bottom + 4)
        val f = onNodeWithContentDescription(KEY_FIELD).fetchSemanticsNode().boundsInWindow
        assertEquals(40f, f.bottom - f.top, 1f)
        onNodeWithContentDescription(KEY_DELETE + ": groq").assertDoesNotExist()       // noch kein Key → kein Löschen
        onNodeWithContentDescription(KEY_FIELD).performTextInput("gsk_" + "t".repeat(40)); waitForIdle()
        onNodeWithContentDescription(KEY_SEND).performClick()
        // gesetzt → Zeile zeigt „✓ gesetzt“, erneut aufklappen bietet „Löschen“
        waitUntil(10_000) { runCatching { onNodeWithText("✓ gesetzt", substring = true, useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
        onNodeWithContentDescription(KEY_STATUS_ROW + "groq").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(KEY_DELETE + ": groq").performClick()
        waitUntil(10_000) { runCatching { onNodeWithText("✓ Key gelöscht", useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
        // die Statusliste lädt asynchron vom Klon nach
        waitUntil(10_000) { runCatching { onNodeWithText("✓ gesetzt", substring = true, useUnmergedTree = true).assertDoesNotExist(); true }.getOrDefault(false) }
        onNodeWithContentDescription(REFRESH_CLONE_MODELS).assertExists()
    }

    /**
     * „Keys & Modell von Mutter übernehmen“ ohne Oberfläche: ALLE Keys (auch OpenRouter, Mistral) und eigene Endpunkte samt
     * Name, URL, Key und vollständiger Modellliste landen auf dem Klon; danach ist das aktive Modell der Mutter dort aktiv.
     */
    @Test fun pushKeysTransfersAllProvidersCustomEndpointsAndActiveModel() = runBlocking {
        // Klon erreicht den eigenen Endpunkt der Mutter (liefert seine Modellliste) und lokal Ollama
        // Erkennung mit dem Katalog des Klons (wie im echten Betrieb) – dort landen die übernommenen Endpunkte
        lateinit var clone: Claudia
        val chome = tmp.newFolder()
        clone = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock("cd".repeat(32)),
            discovery = { LlmDiscovery(app.claudia.FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to tags,
                "https://llm.example.org/v1/models" to HttpResult(200, """{"data":[{"id":"modell-a"},{"id":"modell-b"}]}"""))), chome, env = emptyMap(),
                catalog = { clone.catalog.list() }) })
        apps += clone; clone.setWorkspace(tmp.newFolder()); clone.discoverModels(); assertTrue(clone.startServer())
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        val or = "sk-or-v1-" + "o".repeat(40); val mi = "mistral" + "m".repeat(30); val gq = "gsk_" + "g".repeat(40); val ck = "ck-" + "c".repeat(30)
        ctrl.config["openrouter_api_key"] = or                       // Alt-Schlüssel der Mutter (vor provider.openrouter.key)
        ctrl.config["provider.mistral-ai.key"] = mi
        ctrl.config["provider.groq.key"] = gq
        val ep = ctrl.catalog.addCustom("Mein Server", "https://llm.example.org/v1", listOf("modell-a", "modell-b"), anonymous = false)
        ctrl.config["provider.${ep.slug}.key"] = ck
        val active = app.claudia.llm.LlmModel(app.claudia.llm.Provider(ep.slug, ep.name, ep.baseUrl), "modell-b", free = true)
        ctrl.selectModel(active)
        // gesammelt werden alle – kein Key im Klartext außer im Übertragungs-Objekt
        val ids = ctrl.motherProviderKeys { null }.map { it.getString("providerId") }
        listOf("openrouter", "mistral-ai", "groq", "custom").forEach { assertTrue("$it in $ids", it in ids) }
        ctrl.secureClones.add(SecureClone("x", "cd".repeat(32), 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, "cd".repeat(32), "claudia-clone-x (SSH-Tunnel)"))
        ctrl.peers.refresh()
        val peerId = ctrl.peers.peers.value.single().id
        val r = ctrl.pushKeysToClone(peerId, setModel = true)
        assertEquals(r.toString(), 0, r.getJSONArray("failed").length())
        // Keys auf dem Klon
        assertEquals(or, clone.config["provider.openrouter.key"])
        assertEquals(mi, clone.config["provider.mistral-ai.key"])
        assertEquals(gq, clone.config["provider.groq.key"])
        // eigener Endpunkt: Name, URL, Key und beide Modelle
        val cep = clone.catalog.providers.value.single { it.slug == ep.slug }
        assertEquals("Mein Server", cep.name); assertEquals("https://llm.example.org/v1", cep.baseUrl)
        assertEquals(listOf("modell-a", "modell-b"), cep.models.map { it.id })
        assertEquals(ck, clone.config["provider.${ep.slug}.key"])
        // aktives Modell der Mutter ist jetzt aktives (gespeichertes) Standard-Modell des Klons
        assertEquals(r.toString(), active.key, clone.model.value?.key)
        assertEquals(active.key, clone.config.lastModel)
        assertEquals("modell-b", r.getString("model"))
        assertTrue(ctrl.history.events.value.any { it.text.contains("aktives Modell: modell-b") && it.text.contains("OpenRouter") && it.text.contains("Mistral") })
        // keine Keys im Verlauf der Mutter
        listOf(or, mi, gq, ck).forEach { k -> assertFalse(ctrl.history.events.value.any { it.text.contains(k) }) }
    }

    /** OpenRouter: Key der Mutter → Klon speichert ihn, lädt den vollen OpenRouter-Katalog und aktiviert das aktive Modell der Mutter. */
    @Test fun pushKeysActivatesMothersOpenRouterModelOnClone() = runBlocking {
        val orCatalog = HttpResult(200, """{"data":[
            {"id":"meta-llama/llama-3.3-70b-instruct:free","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["tools"]},
            {"id":"openai/gpt-4.1-mini","pricing":{"prompt":"0.0000004","completion":"0.0000016"},"supported_parameters":["tools"],"context_length":1047576},
            {"id":"anthropic/claude-opus-4.5","pricing":{"prompt":"0.000005","completion":"0.000025"},"supported_parameters":["tools"]}]}""")
        lateinit var clone: Claudia
        val chome = tmp.newFolder()
        val chttp = app.claudia.FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to tags, "https://openrouter.ai/api/v1/models" to orCatalog))
        clone = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock("cd".repeat(32)),
            discovery = { LlmDiscovery(chttp, chome, env = emptyMap(), catalog = { clone.catalog.list() }) })
        apps += clone; clone.setWorkspace(tmp.newFolder()); clone.discoverModels(); assertTrue(clone.startServer())
        assertTrue("vor der Übernahme kein OpenRouter", clone.models.value.none { it.provider.name == "OPENROUTER" })
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        val or = "sk-or-v1-" + "a1".repeat(32)
        ctrl.config["provider.openrouter.key"] = or
        val active = app.claudia.llm.LlmModel(app.claudia.llm.Provider.OPENROUTER, "openai/gpt-4.1-mini", free = false)
        ctrl.selectModel(active)
        ctrl.secureClones.add(SecureClone("x", "cd".repeat(32), 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, "cd".repeat(32), "claudia-clone-x (SSH-Tunnel)"))
        ctrl.peers.refresh()
        val r = ctrl.pushKeysToClone(ctrl.peers.peers.value.single().id, setModel = true)
        assertEquals(r.toString(), 0, r.getJSONArray("failed").length())
        assertEquals(or, clone.config["provider.openrouter.key"])
        // Katalog des Klons neu geladen: voller OpenRouter-Katalog (auch große kostenpflichtige Modelle)
        assertTrue(clone.models.value.any { it.key == "OPENROUTER:anthropic/claude-opus-4.5" })
        assertEquals(r.toString(), "OPENROUTER:openai/gpt-4.1-mini", clone.model.value?.key)
        assertEquals("OPENROUTER:openai/gpt-4.1-mini", clone.config.lastModel)
        assertFalse(ctrl.history.events.value.any { it.text.contains(or) })
    }

    /** Klon übernimmt Anbieter, die er nicht kennt (z. B. Anthropic aus den Katalog-Quellen der Mutter), als eigenen Endpunkt. */
    @Test fun cloneAcceptsUnknownProviderAsEndpointAndResolvesModelByProvider() {
        val clone = securedCloneWithModels()
        // unbekannte Quelle der Mutter → auf dem Klon mit demselben Slug (Modell-Schlüssel „acme-ai:…“ passen dann direkt)
        val (r, err) = mcp(clone, CloneAdmin.SET_PROVIDER_KEY, JSONObject().put("providerId", "acme-ai").put("key", "sk-acme-" + "a".repeat(30))
            .put("name", "Acme AI").put("url", "https://api.acme.example/v1").put("models", org.json.JSONArray(listOf("acme-x", "acme-y"))))
        assertFalse(r.toString(), err)
        val p = clone.catalog.providers.value.single { it.slug == "acme-ai" }
        assertEquals(listOf("acme-x", "acme-y"), p.models.map { it.id })
        assertEquals("sk-acme-" + "a".repeat(30), clone.config["provider.acme-ai.key"])
        // bekannte Standard-Quelle (Anthropic aus providers.json): Key gesetzt, Modelle ohne /models direkt aus den Daten, kostenpflichtig
        val (r2, err2) = mcp(clone, CloneAdmin.SET_PROVIDER_KEY, JSONObject().put("providerId", "anthropic").put("key", "sk-ant-" + "b".repeat(30))
            .put("name", "Anthropic").put("url", "https://api.anthropic.com/v1").put("models", org.json.JSONArray(listOf("claude-opus-5-5"))))
        assertFalse(r2.toString(), err2)
        assertFalse("unverändert → nicht als bearbeitet markiert", clone.catalog.providers.value.single { it.slug == "anthropic" }.edited)
        val claude = clone.models.value.single { it.key == "anthropic:claude-opus-5-5" }
        assertFalse(claude.free)
        // auf der Mutter bearbeitete Quelle (andere URL) → der Klon übernimmt dieselbe Fassung
        val (r3, err3) = mcp(clone, CloneAdmin.SET_PROVIDER_KEY, JSONObject().put("providerId", "groq").put("key", "gsk_" + "c".repeat(40))
            .put("name", "Groq EU").put("url", "https://eu.groq.example/openai/v1").put("edited", true).put("models", org.json.JSONArray(listOf("llama-eu"))))
        assertFalse(r3.toString(), err3)
        val g = clone.catalog.providers.value.single { it.slug == "groq" }
        assertEquals("https://eu.groq.example/openai/v1", g.baseUrl); assertEquals(listOf("llama-eu"), g.models.map { it.id }); assertTrue(g.edited)
    }

    /** Klon lehnt Schreibzugriffe ab (schreibgeschützt / keine Freigabe) → klare Meldung, nichts übernommen. */
    @Test fun pushKeysReportsReadOnlyClone() = runBlocking {
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        ctrl.config["provider.groq.key"] = "gsk_" + "g".repeat(40)
        val sister = gui(lock = MotherLock(File(tmp.newFolder(), "s.lock"))).also { assertTrue(it.startServer()) }
        sister.gate = app.claudia.tools.ConfirmationGate { false }          // niemand gibt frei
        ctrl.remotes.add(RemoteInstance("127.0.0.1", sister.server.actualPort, sister.config.mcpToken, "nur-lesen"))
        ctrl.peers.refresh()
        val peerId = ctrl.peers.peers.value.single { it.url.contains(":${sister.server.actualPort}/") }.id
        val r = ctrl.pushKeysToClone(peerId)
        assertTrue(r.toString(), r.optString("refused").contains("schreibgeschützt"))
        assertNull(sister.config["provider.groq.key"])
        assertTrue(ctrl.history.events.value.any { it.text.contains("Übernahme abgelehnt") })
    }

    /** „Keys & Modell von Mutter übernehmen“: alle Keys der Mutter per clone_set_provider_key auf den Klon, Modelle neu laden. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun copyKeysAndModelFromMotherInOneClick() = runDesktopComposeUiTest(width = 1360, height = 1000) {
        val clone = securedCloneWithModels()
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        ctrl.config["provider.groq.key"] = "gsk_" + "g".repeat(40)
        ctrl.config["openrouter_api_key"] = "sk-or-v1-" + "o".repeat(40)
        val sent = ctrl.motherProviderKeys { null }.map { it.getString("providerId") }
        assertEquals(listOf("openrouter", "groq"), sent)
        ctrl.secureClones.add(SecureClone("x", "cd".repeat(32), 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, "cd".repeat(32), "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        waitUntil(5000) { runCatching { onNodeWithContentDescription(app.claudia.ui.KEYS_FROM_MOTHER).assertExists(); true }.getOrDefault(false) }
        onNodeWithContentDescription(app.claudia.ui.KEYS_FROM_MOTHER).performScrollTo().performClick()
        waitUntil(20_000) { clone.config["provider.groq.key"] != null && clone.config["provider.openrouter.key"] != null }
        assertEquals("gsk_" + "g".repeat(40), clone.config["provider.groq.key"])
        assertEquals("sk-or-v1-" + "o".repeat(40), clone.config["provider.openrouter.key"])
        waitUntil(20_000) { runCatching { onNodeWithText("✓ Keys übertragen: OpenRouter, Groq", substring = true, useUnmergedTree = true).assertExists(); true }.getOrDefault(false) }
        // Keys erscheinen nie im Klartext in der Oberfläche
        onNodeWithText("gsk_", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun controlTabShowsActiveModelAndSwitchesIt() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val clone = securedCloneWithModels()
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        ctrl.secureClones.add(SecureClone("x", "cd".repeat(32), 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, "cd".repeat(32), "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        val active = clone.model.value!!
        waitUntil(5000) { runCatching { onNodeWithContentDescription(MODEL_ACTIVE).assertExists(); true }.getOrDefault(false) }
        onNodeWithText(active.id).assertExists()
        val target = clone.models.value.first { it.id != active.id }
        onNodeWithContentDescription(MODEL_PICK).performClick(); waitForIdle()
        onNodeWithContentDescription("$MODEL_PICK: ${target.key}").performClick(); waitForIdle()
        // Klick übernimmt sofort – kein extra „Modell wechseln“
        onNodeWithText("Modell wechseln").assertDoesNotExist()
        waitUntil(5000) { clone.model.value?.id == target.id }
        waitUntil(5000) { runCatching { onNodeWithText("✓ Aktives Modell: ${target.id}").assertExists(); true }.getOrDefault(false) }
    }

    // ------------------------------------------------------------------ ältere Klon-Builds

    @OptIn(ExperimentalTestApi::class)
    @Test fun olderCloneBuildGetsAClearHint() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val token = "ee".repeat(32)
        // „alter“ Klon: kennt nur clone_status (kein claudia_hello, kein clone_services/clone_get_models)
        val old = McpServer({ token }, { listOf(ServedTool(CloneAdmin.STATUS, "alt", JSONObject().put("type", "object"), true) {
            JSONObject().put("instance_id", "calt001").put("port", 1).put("hostname", "alt").put("status", STATUS_READY) }) }, port = 0).also { servers += it; it.start() }
        val ctrl = gui(lock = MotherLock(File(tmp.newFolder(), "m.lock")))
        ctrl.addRemote(RemoteInstance.of("127.0.0.1", old.actualPort, token, "alter-klon"))
        val id = runBlocking { ctrl.peers.refresh() }.single().id
        try { runBlocking { ctrl.cloneCall(id, CloneAdmin.SERVICES) }; fail() }
        catch (e: IllegalStateException) { assertEquals("Dieser Klon nutzt eine ältere Build-Version – bitte Klon neu bauen/aktualisieren", e.message) }
        assertTrue(outdated(IllegalStateException("x", RuntimeException("t: Unbekanntes Werkzeug „clone_logs“"))))
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Dienste & Prozesse").performClick()
        waitUntil(5000) { runCatching { onNodeWithText("✕ Dieser Klon nutzt eine ältere Build-Version – bitte Klon neu bauen/aktualisieren").assertExists(); true }.getOrDefault(false) }
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick()
        waitUntil(5000) { runCatching { onNodeWithContentDescription("Modell-Fehler").assertExists(); true }.getOrDefault(false) }
    }
}
