package app.claudia

import app.claudia.llm.LlmDiscovery
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.mcp.McpClient
import app.claudia.mcp.McpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Eigener MCP-Server (für Claude Code) über echtes HTTP – und der MCP-Client von CLAUDiA dagegen. */
class McpTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var app: Claudia
    private val http = JdkHttp()
    private val noLlm = object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("x", emptyList()) }

    @Before fun setUp() {
        app = Claudia(config = Config(tmp.newFolder("cfg")), http = FakeHttp(), llmOverride = noLlm, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) })
        app.server.start()
    }
    @After fun tearDown() = app.shutdown()

    private fun post(body: String, token: String? = app.config.mcpToken, origin: String? = null) =
        http.post(app.server.url, body, buildMap { token?.let { put("Authorization", "Bearer $it") }; origin?.let { put("Origin", it) } })!!

    @Test fun onlyLoopbackWithTokenAndForeignOriginsRejected() {
        assertTrue(app.server.url.startsWith("http://127.0.0.1:"))
        val init = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""
        assertEquals(401, post(init, token = null).status)
        assertEquals(401, post(init, token = "falsch").status)
        assertEquals(403, post(init, origin = "https://evil.example").status)
        assertEquals(200, post(init, origin = "http://localhost:3000").status)
        assertEquals(405, http.get(app.server.url, mapOf("Authorization" to "Bearer ${app.config.mcpToken}"))!!.status)
        assertEquals(202, post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").status)
        assertEquals("24 Zufallsbytes als Hex", 48, app.config.mcpToken.length)
    }

    @Test fun initializeAndToolsList() {
        val r = JSONObject(post("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}""").body).getJSONObject("result")
        assertEquals("2025-06-18", r.getString("protocolVersion"))
        assertEquals("claudia", r.getJSONObject("serverInfo").getString("name"))
        val tools = JSONObject(post("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""").body).getJSONObject("result").getJSONArray("tools")
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        assertEquals(listOf("get_claudia_status", "get_claudia_history", "post_claudia_review", "claudia_hello", "delegate_task", "delegate_result", "clone_status", "get_clone_status", "update_clone_config", "clone_exec", "clone_shutdown", "clone_services", "clone_logs", "clone_read_file", "clone_write_file", "clone_control", "clone_get_provider_status", "clone_refresh_models", "clone_set_provider_key", "clone_delete_provider_key", "clone_get_models", "clone_ping_model", "clone_set_model","claudia_take_mother", "clone_list_schedules", "clone_save_schedule", "clone_delete_schedule",
            "clone_task_list", "clone_task_add", "clone_task_update", "clone_task_remove", "clone_outbox", "clone_outbox_ack"), names)
        assertTrue(tools.getJSONObject(0).getJSONObject("annotations").getBoolean("readOnlyHint"))
        assertFalse(tools.getJSONObject(2).getJSONObject("annotations").getBoolean("readOnlyHint"))
        assertEquals(-32601, JSONObject(post("""{"jsonrpc":"2.0","id":3,"method":"resources/list"}""").body).getJSONObject("error").getInt("code"))
    }

    @Test fun claudeCodeCanReadStatusHistoryAndPostAReviewViaTheClient() {
        app.history.add(HistoryEvent.Kind.PROMPT, "Repariere den Test, Key sk-or-v1-abcdefghijklmnopqrstuvwxyz123456")
        app.history.add(HistoryEvent.Kind.FILE_CHANGE, "geändert: src/Main.kt", tool = "edit_file", file = "src/Main.kt")
        val client = McpClient(http, "claudia", app.server.url) { app.config.mcpToken }
        assertEquals(33, client.listTools().size)
        assertEquals("claudia", client.serverName)

        val (status, err) = client.callTool("get_claudia_status", JSONObject())
        assertFalse(err)
        val st = JSONObject(status)
        assertEquals(app.workspace.value.path, st.getString("workspace")); assertFalse(st.getBoolean("busy")); assertTrue(st.isNull("model"))

        val (hist, _) = client.callTool("get_claudia_history", JSONObject().put("limit", 10))
        val events = JSONObject(hist).getJSONArray("events")
        assertEquals(2, events.length())
        assertFalse("API-Key geschwärzt", hist.contains("abcdefghijklmnop"))
        assertEquals("src/Main.kt", events.getJSONObject(1).getString("file"))
        assertEquals(1, JSONObject(client.callTool("get_claudia_history", JSONObject().put("kinds", JSONArray(listOf("file_change")))).first).getJSONArray("events").length())

        val (ok, e2) = client.callTool("post_claudia_review", JSONObject().put("text", "Nullprüfung in Zeile 12 fehlt.").put("severity", "warning").put("file", "src/Main.kt").put("line", 12))
        assertFalse(ok, e2)
        val r = app.reviews.value.single()
        assertEquals("warning", r.severity); assertEquals(12, r.line); assertEquals("Nullprüfung in Zeile 12 fehlt.", r.text)
        assertEquals(HistoryEvent.Kind.REVIEW, app.history.events.value.last().kind)
        // ungültig: leerer Text → isError, nichts angezeigt
        assertTrue(client.callTool("post_claudia_review", JSONObject().put("text", " ")).second)
        assertEquals(1, app.reviews.value.size)
    }

    @Test fun clientReportsMissingTokenAndParsesSse() {
        val bad = McpClient(http, "claudia", app.server.url) { null }
        try { bad.listTools(); org.junit.Assert.fail() } catch (e: McpClient.McpError) { assertTrue(e.unauthorized) }
        assertEquals("""{"jsonrpc":"2.0","id":1,"result":{}}""", McpClient.sseJson("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}\n\n"))
        assertNull(McpServer(token = { "t" }, tools = { emptyList() }).dispatch(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized")))
        assertTrue(McpServer.claudeCodeCommand("http://127.0.0.1:47920/mcp", "abc").startsWith("claude mcp add --transport http claudia "))
        assertEquals("Bearer abc", JSONObject(McpServer.mcpJson("u", "abc")).getJSONObject("mcpServers").getJSONObject("claudia").getJSONObject("headers").getString("Authorization"))
    }
}
