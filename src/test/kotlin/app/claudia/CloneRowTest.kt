package app.claudia

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.ui.ADMIN_LAYER
import app.claudia.ui.ADMIN_CLOSE
import app.claudia.ui.BUILD_CLONE_TOGGLE
import app.claudia.ui.CLONE_ADMIN
import app.claudia.ui.CLONE_BUILD
import app.claudia.ui.CLONE_CHECK
import app.claudia.ui.CLONE_CHECK_RESULT
import app.claudia.ui.CLONE_DELETE
import app.claudia.ui.CLONE_DELETE_CANCEL
import app.claudia.ui.CLONE_DELETE_CONFIRM
import app.claudia.ui.CLONE_DELETE_QUESTION
import app.claudia.ui.CLONE_EDIT
import app.claudia.ui.CLONE_NAME
import app.claudia.ui.CLONE_TARGET
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.REMOTE_HOST
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Klon-Zeilen: Text-Buttons Prüfen/Bearbeiten/Admin/Löschen, Lösch-Bestätigung, Ziel-Modus Server/Lokal beim Bauen. */
class CloneRowTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val secret = "c1".repeat(32)
    private val name = "claudia-clone-probe"

    private fun claudia(lock: SecureLock = SecureLock.NONE, cfg: Config = Config(tmp.newFolder()), port: Int = 0, fixed: Boolean = false): Claudia {
        val home = tmp.newFolder()
        return Claudia(cfg, JdkHttp(), mcpPort = port, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), fixedPort = fixed,
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = lock).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    /** Steuernde CLAUDiA mit eingetragenem abgesicherten Klon (läuft auf [port]). */
    private fun controller(port: Int): Claudia = claudia().also { c ->
        val sc = SecureClone("probe", secret, 0, "amd64", port)
        c.secureClones.add(sc); c.remotes.add(RemoteInstance("127.0.0.1", port, secret, "$name (SSH-Tunnel)"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun rowHasLargeTextButtonsAndDeleteNeedsConfirmation() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = controller(47999)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        // keine Mini-Symbole mehr, sondern Text-Buttons mit Mindestgröße und Abstand; Löschen abgesetzt ganz rechts
        listOf("▼", " ✎", " ✕", " ▸").forEach { onNodeWithText(it).assertDoesNotExist() }
        val bounds = listOf(CLONE_CHECK, CLONE_EDIT, CLONE_ADMIN, CLONE_DELETE).map { onNodeWithContentDescription(it + name).performScrollTo().getBoundsInRoot() }
        bounds.forEach { r -> assertTrue("$r", r.bottom - r.top >= 34.dp && r.right - r.left >= 60.dp) }
        val (check, edit, admin, delete) = bounds
        assertTrue(edit.left >= check.right + 6.dp && admin.left >= edit.right + 6.dp)
        assertTrue("Löschen deutlich abgesetzt", delete.left >= admin.right + 100.dp)
        onNodeWithText("Löschen").assertExists()
        // Löschen → erst Bestätigung; Abbrechen ändert nichts
        onNodeWithContentDescription(CLONE_DELETE + name).performClick(); waitForIdle()
        onNodeWithText("Klon ‚$name‘ wirklich löschen? (Schlüssel und Eintrag werden entfernt)").assertExists()
        onNodeWithContentDescription(CLONE_DELETE_CANCEL).performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_DELETE_QUESTION).assertDoesNotExist()
        assertEquals(1, c.secureClones.list.value.size); assertEquals(1, c.remotes.list.value.size)
        // Bearbeiten öffnet den Host/Port-Dialog
        onNodeWithContentDescription(CLONE_EDIT + name).performClick(); waitForIdle()
        onNodeWithContentDescription(REMOTE_HOST).assertExists()
        onNodeWithText("Abbrechen").performClick(); waitForIdle()
        // Admin klappt Details/Admin auf
        onNodeWithContentDescription(CLONE_ADMIN + name).performClick(); waitForIdle()
        onNodeWithContentDescription(ADMIN_LAYER).assertExists()                                  // Admin-Overlay
        onNodeWithText("Der Klon ist nicht verbunden", substring = true).assertExists()
        onNodeWithContentDescription(ADMIN_CLOSE).performClick(); waitForIdle()
        onNodeWithContentDescription(ADMIN_LAYER).assertDoesNotExist()
        // Bestätigen löscht überall
        onNodeWithContentDescription(CLONE_DELETE + name).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_DELETE_CONFIRM).performClick(); waitForIdle()
        assertTrue(c.secureClones.list.value.isEmpty() && c.remotes.list.value.isEmpty())
        onNodeWithContentDescription(CLONE_DELETE + name).assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun checkButtonConnectsAndReportsFailure() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val clone = claudia(SecureLock(secret)); assertTrue(clone.startServer())
        val c = controller(clone.server.actualPort)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithText("  nicht erreichbar").assertExists()                                       // noch kein Durchlauf
        onNodeWithContentDescription(CLONE_CHECK + name).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { c.peers.peers.value.isNotEmpty() }
        waitForIdle()
        onNodeWithText("✓ verbunden", substring = true).assertExists()
        onNodeWithText("  verbunden", substring = true).assertExists()
        // Admin des verbundenen Klons ist da
        onNodeWithContentDescription(CLONE_ADMIN + name).performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(ADMIN_LAYER).assertExists()
        waitUntil(5000) { runCatching { onNodeWithText("Hostname").assertExists(); true }.getOrDefault(false) }
        onNodeWithContentDescription(ADMIN_CLOSE).performClick(); waitForIdle()
        // Klon weg → Prüfen meldet den Fehler und nimmt ihn aus der Liste
        clone.server.stop()
        onNodeWithContentDescription(CLONE_CHECK + name).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { c.peers.peers.value.isEmpty() }
        waitForIdle()
        assertTrue(onNodeWithContentDescription(CLONE_CHECK_RESULT + name).fetchSemanticsNode().config.toString().contains("✕"))
    }

    private fun sources(): File = tmp.newFolder().apply {
        File(this, "build.gradle.kts").writeText(""); File(this, CloneBuild.SCRIPT).writeText("")
    }

    @Test fun localTargetUsesDirectPortsFrom47930AndConnectsRightAway() {
        val cfg = Config(tmp.newFolder("cfg")); cfg["clone_source_dir"] = sources().path
        val c = claudia(cfg = cfg)
        var cmd = emptyList<String>()
        c.cloneRunner = CloneBuild.Runner { cm, _, _, onLine -> cmd = cm; onLine("PAKET: /x/claudia-clone-${cm[cm.indexOf("--name") + 1]}.tar.gz"); 0 }
        // 47930 belegt → 47931
        runBlocking { c.buildSecureClone("lokal-test", CloneBuild.Expiry.HOUR, "amd64", false, tmp.newFolder("o"), target = CloneBuild.Target.LOCAL,
            portFree = { it != 47930 })!!.join() }
        val sc = c.secureClones.list.value.single()
        assertTrue(sc.local); assertEquals(47931, sc.localPort); assertEquals(47931, sc.remotePort)
        assertEquals("47931", cmd[cmd.indexOf("--port") + 1])
        assertEquals("http://127.0.0.1:47931/mcp", c.remotes.list.value.single().url)
        assertEquals("claudia-clone-lokal-test (lokal)", c.remotes.list.value.single().name)
        assertEquals("/x/claudia-clone-lokal-test/start.sh", sc.startCommand)
        assertEquals("sudo ./claudia-clone-lokal-test/install-service.sh --port 47931", sc.serviceCommand)
        // Server-Ziel bleibt beim Tunnel-Port 47950 und Server-Port 47920 (kein --port)
        runBlocking { c.buildSecureClone("server-test", CloneBuild.Expiry.HOUR, "amd64", false, tmp.newFolder("o2"))!!.join() }
        val srv = c.secureClones.list.value.first { it.name == "server-test" }
        assertFalse(srv.local); assertEquals(47950, srv.localPort); assertFalse("--port" in cmd)
        // „sofort verbunden“: Klon mit dem gespeicherten Schlüssel auf genau diesem Port starten → erster Durchlauf verbindet
        val real = claudia(cfg = Config(tmp.newFolder("cfg2")).apply { this["clone_source_dir"] = sources().path })
        real.cloneRunner = c.cloneRunner
        runBlocking { real.buildSecureClone("echt", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder("o3"), target = CloneBuild.Target.LOCAL)!!.join() }
        val e = real.secureClones.list.value.single()
        assertTrue(e.localPort >= 47930)
        val clone = claudia(SecureLock(e.secret), port = e.localPort, fixed = true); assertTrue(clone.startServer())
        val p = runBlocking { real.peers.refresh() }.single()
        assertEquals(clone.instances.selfId, p.id); assertEquals("http://127.0.0.1:${e.localPort}/mcp", p.url)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun targetChoiceInBuildForm() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val cfg = Config(tmp.newFolder("cfg")); cfg["clone_source_dir"] = sources().path
        val c = claudia(cfg = cfg)
        c.cloneRunner = CloneBuild.Runner { cm, _, _, onLine -> onLine("PAKET: /x/claudia-clone-${cm[cm.indexOf("--name") + 1]}.tar.gz"); 0 }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(BUILD_CLONE_TOGGLE).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(CLONE_TARGET + "Server (SSH-Tunnel 47950+)").assertExists()
        onNodeWithContentDescription(CLONE_NAME).performScrollTo().performTextInput("testbox")
        onNodeWithContentDescription(CLONE_TARGET + "Lokal (direkt 47930+)").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithText("Test-Klon auf diesem Rechner", substring = true).assertExists()
        onNodeWithContentDescription(CLONE_BUILD).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        runBlocking { repeat(100) { if (c.secureClones.list.value.isEmpty()) delay(20) } }
        val sc = c.secureClones.list.value.single()
        assertTrue(sc.local); assertTrue(sc.localPort in 47930..47949)
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.CLONE_ROW + "claudia-clone-testbox").assertExists()   // Einstellungs-Liste (Name steht auch in der Seitenleiste)
    }
}
