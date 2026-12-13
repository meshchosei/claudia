package app.claudia

import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.Redact
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpServer
import app.claudia.peer.CloneAdmin
import app.claudia.tools.AutoAllow
import app.claudia.tools.FileGuard
import app.claudia.tools.ProcessRunner
import app.claudia.tools.RunShellTool
import app.claudia.tools.UrlGuard
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** Sicherheits-Audit vor v0.9: jede hier geprüfte Lücke wurde im Audit gefunden und geschlossen. */
class AuditSecurityTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    /** SSRF: Cloud-Metadaten auch über IPv6-Tunnel-Präfixe (NAT64, 6to4, IPv4-kompatibel) gesperrt. */
    @Test fun ssrfBlocksMetadataAlsoViaIpv6Embeddings() {
        fun ip(s: String) = InetAddress.getByName(s)
        listOf("169.254.169.254", "64:ff9b::a9fe:a9fe", "64:ff9b::7f00:1", "2002:a9fe:a9fe::1", "2002:c0a8:0101::1", "::a9fe:a9fe",
            "::ffff:169.254.169.254", "fd00:ec2::254", "fec0::1", "100.100.100.200", "0.0.0.0", "::")
            .forEach { assertFalse(it, UrlGuard.public(ip(it))) }
        listOf("93.184.216.34", "2606:2800:220:1:248:1893:25c8:1946", "64:ff9b::5db8:d822", "2002:5db8:d822::1").forEach { assertTrue(it, UrlGuard.public(ip(it))) }
        assertNotNull(UrlGuard.check("http://[64:ff9b::a9fe:a9fe]/latest/meta-data/") { listOf(ip("64:ff9b::a9fe:a9fe")) })
        assertNotNull(UrlGuard.check("http://metadata.google.internal/computeMetadata/v1/") { listOf(ip("169.254.169.254")) })
    }

    /** Keys/Tokens werden in Verlauf und Shell-Ausgabe geschwärzt – auch Groq, Hugging Face, Google, Zuweisungen, PEM. */
    @Test fun redactsAllCommonSecretFormats() {
        val secrets = listOf("gsk_" + "Ab3".repeat(15), "hf_" + "Xy9".repeat(12), "AIza" + "Sy_0".repeat(9), "xai-" + "q1W".repeat(10),
            "github_pat_" + "11AB".repeat(8), "sk-or-v1-" + "a1".repeat(20))
        secrets.forEach { s -> assertFalse(s, Redact.text("Fehler mit Key $s im Text").contains(s)) }
        listOf("GROQ_API_KEY=abcd1234efgh5678ijkl", "password=Sup3rGeheim!", "\"token\": \"abcdefghijkl12345\"", "client_secret=zzzzzzzzyyyy",
            "https://x.example/api?key=abcdefgh12345678&q=1", "Authorization: Basic dXNlcjpwYXNzd29yZA==")
            .forEach { line -> val r = Redact.text(line); assertTrue("$line → $r", r.contains("•••")) }
        val pem = "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAA\n-----END OPENSSH PRIVATE KEY-----"
        assertEquals("•••", Redact.text(pem))
        // normale Texte bleiben unverändert
        listOf("Token für „claudia“", "git log --oneline", "passwort vergessen?").forEach { assertEquals(it, Redact.text(it)) }
    }

    /** run_shell: auch rein lesende Befehle auf Schlüssel-/Token-Dateien nur mit kritischer Freigabe; ../-Ausbrüche erkannt. */
    @Test fun shellGuardsSecretFilesAndRelativeEscapes() {
        val home = tmp.newFolder("home"); val ws = File(home, "projekte/tokenizer").apply { mkdirs() }
        val sh = RunShellTool(ProcessRunner { ws }, autoAllow = { true }, workspace = { ws }, home = home)
        fun req(c: String) = sh.confirmation(JSONObject().put("command", c))
        listOf("cat ~/.ssh/id_ed25519", "head -5 .env", "grep key ~/.config/claudia/config.properties", "cat ../../.aws/credentials",
            "cat /etc/shadow", "less ~/.netrc", "jq . keys.json", "cat ~/.docker/config.json").forEach { c ->
            val r = req(c); assertNotNull(c, r); assertTrue(c, r!!.critical)
        }
        // Projekt heißt „tokenizer“ – normale Lesebefehle bleiben ohne Dialog
        listOf("cat src/main.kt", "ls -la", "grep -r token src").forEach { c -> assertNull(c, req(c)) }
        // relative Ausbrüche aus dem Nutzerbereich (schreibend) → kritisch
        assertTrue(AutoAllow.shellReason("cp a.txt ../../../../../../../../../../etc/cron.d/x", ws, home)!!.critical)
        assertNull(AutoAllow.shellReason("cp a.txt ../b.txt", ws, home))
    }

    /** Ausgabe von run_shell (z. B. env/printenv) geht nie mit Keys im Klartext ans Modell. */
    @Test fun shellOutputIsRedacted() = runBlocking {
        val ws = tmp.newFolder("ws")
        val key = "gsk_" + "Zq7".repeat(15)
        val sh = RunShellTool(ProcessRunner { ws }, workspace = { ws })
        val out = sh.run(JSONObject().put("command", "echo GROQ_API_KEY=$key"))
        assertFalse(out.text, out.text.contains(key))
    }

    /** clone_read_file: Schlüssel-/Token-Dateien auf Headless-Klonen nie ohne Freigabe am Gerät (auch nicht per --no-auth-LAN). */
    @Test fun headlessCloneRefusesSecretFilesButReadsNormalOnes() {
        val home = tmp.newFolder()
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), gui = false,
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
        c.gate = Headless.denyGate(c)
        val read = c.servedTools().first { it.name == CloneAdmin.READ_FILE }
        val normal = File(tmp.root, "notiz.txt").apply { writeText("hallo") }
        assertEquals("hallo", read.handler(JSONObject().put("path", normal.path)).getString("text"))
        val dir = tmp.newFolder("proj")
        listOf(File(dir, ".env"), File(dir, ".config/claudia/config.properties"), File(dir, ".ssh/id_rsa"), File(dir, "keys.json")).forEach { f ->
            f.parentFile.mkdirs(); f.writeText("GEHEIM")
            try { read.handler(JSONObject().put("path", f.path)); fail("${f.path} gelesen") }
            catch (e: Exception) { assertTrue("${f.path}: ${e.message}", e.message!!.contains("Schlüssel")) }
        }
    }

    /** MCP: übergroße Anfragen werden mit 413 abgewiesen, bevor sie im Speicher landen. */
    @Test fun mcpRejectsOversizedBodies() {
        val token = "audit-token-".repeat(3)
        val s = McpServer({ token }, { emptyList() }, port = 0).also { it.start() }
        try {
            // Nur die Kopfzeilen senden: Der Server lehnt anhand von Content-Length ab, ohne den Rumpf zu lesen. Ein Client,
            // der noch 16 MB schreibt, sähe dabei gelegentlich einen Verbindungsabbruch statt der Antwort.
            Socket(InetAddress.getLoopbackAddress(), s.actualPort).use { sock ->
                sock.soTimeout = 10_000
                sock.getOutputStream().write(("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer $token\r\n" +
                    "Content-Length: ${McpServer.MAX_BODY + 1}\r\n\r\n").toByteArray())
                assertEquals("413", sock.getInputStream().bufferedReader().readLine().split(' ')[1])
            }
            val ok = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI(s.url)).header("Authorization", "Bearer $token")
                .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")).build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(200, ok.statusCode())
        } finally { s.stop() }
    }

    /** config.properties (Keys) entsteht direkt mit 0600 – kein Moment, in dem sie für andere lesbar ist; keine Reste. */
    @Test fun configIsWrittenOwnerOnlyAndAtomically() {
        val dir = tmp.newFolder("cfg")
        val c = Config(dir)
        c["provider.groq.key"] = "gsk_" + "k".repeat(40)
        val f = File(dir, "config.properties")
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        assertFalse(File(dir, "config.properties.tmp").exists())
        assertEquals("gsk_" + "k".repeat(40), Config(dir)["provider.groq.key"])
    }

    /** System-Prompt: Web/Wetter immer über fetch_url, nie curl/wget per run_shell. */
    @Test fun systemPromptSendsWebQueriesToFetchUrl() {
        val home = tmp.newFolder()
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
        val p = c.systemPrompt()
        assertTrue(p.contains("IMMER fetch_url")); assertTrue(p.contains("NIE curl oder wget über run_shell"))
        assertFalse(p.contains("curl -s"))
    }

    /** systemd: Headless- und Klon-Dienst gehärtet (Home geschützt, keine Kernel-/Cgroup-Änderungen, kein SUID). */
    @Test fun serviceUnitsAreHardened() {
        listOf("packaging/headless/claudia-headless.service", "packaging/clone/clone.service.in").forEach { f ->
            val lines = File(f).readLines().map { it.trim() }
            listOf("NoNewPrivileges=yes", "PrivateTmp=yes", "ProtectSystem=full", "ProtectKernelTunables=yes", "ProtectKernelModules=yes",
                "ProtectControlGroups=yes", "RestrictSUIDSGID=yes", "UMask=0077").forEach { assertTrue("$f: $it", it in lines) }
            assertTrue(f, lines.any { it.startsWith("ProtectHome=") })
        }
    }

    /** Repo-Hygiene: keine Schlüssel-/Log-Dateien eingecheckt, .gitignore schützt Geheimnisse. */
    @Test fun repositoryHasNoSecretsOrLogs() {
        val ignore = File(".gitignore").readLines()
        listOf(".env", "*.pem", "*.key", "keys.json", "config.properties", "*.log").forEach { assertTrue(it, it in ignore) }
        val tracked = ProcessBuilder("git", "ls-files").start().inputStream.bufferedReader().readLines()
        val bad = tracked.filter { Regex("""(^|/)(\.env(\..*)?|keys\.json|config\.properties|.*\.(pem|key|p12|jks|log))$""").containsMatchIn(it) }
        assertTrue("eingecheckt: $bad", bad.isEmpty())
    }
}
