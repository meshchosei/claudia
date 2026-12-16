package app.claudia.channel

import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.JdkHttp
import app.claudia.i18n.tr
import app.claudia.mcp.McpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject

/**
 * MeshCore über den MCP-Server von meshchōsei: eingehende Nachrichten mit `get_companion_messages`, Antworten über
 * dessen Sende-Werkzeug (aus der Werkzeugliste erkannt; fehlt es, kann der Kanal nur mitlesen).
 *
 * Ausgehend gelten hart höchstens [MAX_LENGTH] Zeichen.
 */
class MeshCoreMessageChannel(
    private val config: MeshCoreConfig,
    scope: CoroutineScope,
    private val settings: Config,
    private val http: Http = JdkHttp(followRedirects = false),
    private val pollMs: Long = 10_000,
    backoffStartMs: Long = 2_000,
    backoffMaxMs: Long = 120_000,
) : BaseChannel(ChannelType.MESHCORE, scope, backoffStartMs, backoffMaxMs) {
    override val maxLength = MAX_LENGTH

    private class Session(val client: McpClient, val tools: List<McpClient.RemoteTool>)
    @Volatile private var session: Session? = null
    @Volatile private var lastConversation: String? = null
    private val seen = LinkedHashSet<String>()
    private var primed = false
    @Volatile private var channels: Map<String, String> = emptyMap()
    private val sent = java.util.Collections.synchronizedList(mutableListOf<String>())

    private val byUrl get() = config.server.trim().startsWith("http", ignoreCase = true)

    override fun problem(): String? {
        val server = config.server.trim()
        if (server.isEmpty()) return tr("MCP-Server fehlt")
        if (byUrl) return Config.checkServerUrl(server)?.let { tr(it) }
        if (!Config.isValidServerName(server) || settings.serverUrl(server) == null)
            return tr("MCP-Server „{0}“ ist nicht eingetragen (Einstellungen → MCP & Vernetzung).", server)
        if (!settings.serverEnabled(server)) return tr("MCP-Server „{0}“ ist ausgeschaltet.", server)
        return null
    }

    private fun connectMcp(): Session {
        session?.let { return it }
        problem()?.let { error(it) }
        val server = config.server.trim()
        val url = if (byUrl) server else settings.serverUrl(server)!!
        val client = McpClient(http, if (byUrl) "meshchosei" else server, url) { if (byUrl) config.token else settings.serverToken(server) }
        val tools = client.listTools()
        if (tools.none { it.name == READ_TOOL }) error(tr("Der MCP-Server hat kein Werkzeug „{0}“ – ist es wirklich meshchōsei?", READ_TOOL))
        return Session(client, tools).also { session = it }
    }

    /** Werkzeug aufrufen; nach einem Fehler wird beim nächsten Mal neu verbunden. */
    private fun call(tool: String, args: JSONObject, timeoutMs: Long = 30_000): String = try {
        val (text, failed) = connectMcp().client.callTool(tool, args, timeoutMs)
        if (failed) error(runCatching { JSONObject(text).optString("error") }.getOrNull()?.takeIf { it.isNotEmpty() } ?: text.take(200))
        text
    } catch (e: McpClient.McpError) {
        session = null
        if (e.unauthorized) throw Fatal(e.message.orEmpty())
        throw e
    }

    private fun sendTool(s: Session): McpClient.RemoteTool? {
        val wanted = config.sendTool.trim()
        val names = if (wanted.isEmpty()) SEND_TOOLS else listOf(wanted)
        return names.firstNotNullOfOrNull { name -> s.tools.firstOrNull { it.name == name } }
    }

    private val noSendTool get() = tr("Nur Empfang: der MCP-Server bietet kein Werkzeug zum Senden an.")

    override suspend fun testConnection(): Result<String> = attempt {
        runInterruptible(Dispatchers.IO) {
            session = null
            val s = connectMcp()
            call(READ_TOOL, JSONObject().put("limit", 1))
            nodeFault(s)?.let { error(it) }
            readChannels(s)
            missingChannel()?.let { error(it) }
            val tool = sendTool(s) ?: error(noSendTool)
            "${s.client.serverName ?: "meshchōsei"} · ${tool.name}"
        }
    }

    override fun shorten(text: String): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= MAX_LENGTH) return flat
        // am Wortende abschneiden, wenn dadurch nicht zu viel verloren geht
        val space = flat.lastIndexOf(' ', MAX_LENGTH - 1)
        return if (space >= MAX_LENGTH * 2 / 3) flat.substring(0, space).trimEnd(' ', ',', ';', ':') + "…"
        else ChannelManager.fit(flat, MAX_LENGTH)
    }

    override fun noticeTarget(): String? = config.target.trim().toIntOrNull()?.let { "channel:$it" }

    override suspend fun send(message: OutgoingMessage): Result<Unit> = attempt {
        val text = shorten(message.text)
        runInterruptible(Dispatchers.IO) {
            val s = connectMcp()
            val tool = sendTool(s) ?: error(noSendTool)
            val target = message.conversationId?.takeIf { it.isNotBlank() } ?: lastConversation
                ?: config.target.trim().toIntOrNull()?.let { "channel:$it" }
                ?: error(tr("Kein Ziel – erst eine Nachricht empfangen oder einen Kanal-Index als Filter eintragen."))
            sent += text
            while (sent.size > 50) sent.removeAt(0)
            call(tool.name, arguments(tool, target, text), SEND_TIMEOUT_MS)
            Unit
        }
    }

    /** Argumente passend zum Eingabe-Schema des Sende-Werkzeugs. */
    private fun arguments(tool: McpClient.RemoteTool, target: String, text: String): JSONObject {
        val names: Set<String> = tool.schema.optJSONObject("properties")?.keySet().orEmpty()
        fun pick(vararg options: String) = options.firstOrNull { it in names } ?: if (names.isEmpty()) options.first() else null
        val channel = target.startsWith("channel:")
        val id = target.substringAfter(':')
        val unknown = tr("Sende-Werkzeug {0}: unbekannte Parameter", tool.name)
        val textKey = pick("text", "message", "body") ?: error(unknown)
        val targetKey = (if (channel) pick("channel", "channel_index", "channel_idx")
            else pick("to", "recipient", "contact", "key_prefix", "sender_key_prefix")) ?: error(unknown)
        val value: Any = if (channel) id.toIntOrNull() ?: id else id
        val args = JSONObject().put(textKey, text).put(targetKey, value)
        if ("kind" in names) args.put("kind", if (channel) "channel" else "direct")
        return args
    }

    override suspend fun CoroutineScope.receive() {
        pollLoop(pollMs) {
            val found = runInterruptible(Dispatchers.IO) { fetchNew() }
            for (m in found) emit(m)
        }
    }

    /** meshchōsei antwortet auch ohne Node – dann mit leerer Liste, was sonst wie „nichts Neues“ aussieht. */
    private fun nodeFault(s: Session): String? {
        if (s.tools.none { it.name == STATUS_TOOL }) return null
        val status = runCatching { JSONObject(call(STATUS_TOOL, JSONObject())) }
            .getOrElse { if (it is org.json.JSONException) return null else throw it }
        if (status.optBoolean("companion_active", true)) return null
        val reason = status.optString("last_error")
        return tr("meshchōsei hat keinen Companion-Node verbunden – es kann nichts ankommen.") + if (reason.isEmpty()) "" else " ($reason)"
    }

    /** Kanäle des Nodes (Index → Name), nur wenn nach einem Kanalnamen gefiltert wird. */
    private fun readChannels(s: Session) {
        if (!config.target.trim().startsWith("#") || s.tools.none { it.name == CONFIG_TOOL }) return
        val list = runCatching { JSONObject(call(CONFIG_TOOL, JSONObject())).optJSONArray("channels") }
            .getOrElse { if (it is org.json.JSONException) null else throw it } ?: return
        channels = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.associate { it.optString("index") to it.optString("name") }
    }

    private fun sameChannel(a: String, b: String) = a.trim().removePrefix("#").equals(b.trim().removePrefix("#"), ignoreCase = true)

    /** Ohne den Kanal (und damit seinen Schlüssel) entschlüsselt der Node die Nachrichten nicht. */
    private fun missingChannel(): String? {
        val want = config.target.trim()
        val names = channels.values.filter { it.isNotBlank() }
        if (!want.startsWith("#") || names.isEmpty() || names.any { sameChannel(it, want) }) return null
        return tr("Kanal „{0}“ ist im Companion-Node nicht eingerichtet (vorhanden: {1}).", want, names.joinToString(", "))
    }

    private fun fetchNew(): List<IncomingMessage> {
        val answer = call(READ_TOOL, JSONObject().put("limit", 100))
        val s = connectMcp()
        fault = nodeFault(s)
        if (fault == null) readChannels(s)
        warning = listOfNotNull(missingChannel(), if (sendTool(s) == null) noSendTool else null).joinToString(" ").ifEmpty { null }
        val list = runCatching { JSONObject(answer).optJSONArray("messages") }.getOrNull() ?: error(tr("Ungültige Antwort vom Server"))
        val out = mutableListOf<IncomingMessage>()
        for (i in 0 until list.length()) {
            val m = list.optJSONObject(i) ?: continue
            val key = listOf("received", "kind", "channel_index", "sender", "sender_key_prefix", "text").joinToString("\u0000") { m.optString(it) }
            if (!seen.add(key)) continue
            if (primed) accept(m)?.let { out += it }
        }
        while (seen.size > 2_000) seen.remove(seen.first())
        primed = true                                          // alles beim Start Vorgefundene gilt als alt
        return out
    }

    private fun matchesTarget(m: JSONObject, channel: Boolean): Boolean {
        val want = config.target.trim()
        if (want.isEmpty() || want == "*") return true
        val index = m.optString("channel_index")
        return if (channel) index == want || sameChannel(m.optString("channel_name").ifEmpty { channels[index].orEmpty() }, want)
        else m.optString("sender_name").equals(want, ignoreCase = true) || sameKey(want, m.optString("sender_key_prefix"))
    }

    /** [entry] ist ein Präfix (ab 4 Hex-Zeichen) oder der ganze Public Key; meshchōsei nennt nur 6 Byte davon. */
    private fun sameKey(entry: String, prefix: String) =
        prefix.isNotEmpty() && ((entry.length >= 4 && prefix.startsWith(entry, ignoreCase = true)) || isFullKeyOf(entry, prefix))

    private fun isFullKeyOf(entry: String, prefix: String) =
        prefix.length >= 12 && FULL_KEY.matches(entry) && entry.startsWith(prefix, ignoreCase = true)

    private fun accept(m: JSONObject): IncomingMessage? {
        val channel = m.optString("kind") == "channel"
        val text = m.optString("text").trim()
        if (text.isEmpty() || text in sent || !matchesTarget(m, channel)) return null
        val prefix = m.optString("sender_key_prefix")
        val sender = (if (channel) m.optString("sender") else m.optString("sender_name").ifEmpty { prefix }).trim().ifEmpty { "?" }
        // ein als voller Public Key freigegebener Absender zählt auch über das kurze Präfix
        val alias = config.allowedSenders.map { it.trim() }.firstOrNull { isFullKeyOf(it, prefix) } ?: prefix
        val conversation = if (channel) "channel:" + m.optString("channel_index") else "direct:$prefix"
        val incoming = IncomingMessage(m.optString("received") + prefix, ChannelType.MESHCORE, sender, conversation, text,
            System.currentTimeMillis(), if (prefix.isEmpty()) emptyMap() else mapOf("alias" to alias))
        if (config.route.permits(incoming)) lastConversation = conversation
        return incoming
    }

    companion object {
        const val MAX_LENGTH = 120
        const val READ_TOOL = "get_companion_messages"
        const val STATUS_TOOL = "get_connection_status"
        const val CONFIG_TOOL = "get_companion_config"
        private val FULL_KEY = Regex("[0-9a-fA-F]{64}")
        /** Mögliche Namen des Sende-Werkzeugs. */
        val SEND_TOOLS = listOf("send_companion_message", "send_message", "send_channel_message", "send_text_message")
        /** meshchōsei kann vor dem Senden in der App nachfragen. */
        private const val SEND_TIMEOUT_MS = 90_000L
    }
}
