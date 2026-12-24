package app.claudia.llm

import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Schreibender Datei-Aufruf eines Modells, auch wenn seine Parameter erst teilweise angekommen sind. Entweder [content]
 * (ganze Datei), [old]/[new] (Ersetzung) oder [edits] (mehrere Ersetzungen nacheinander); null = noch nicht angekommen.
 */
data class FileEdit(val path: String, val content: String? = null, val old: String? = null, val new: String? = null, val all: Boolean = false,
                    val edits: List<Swap> = emptyList()) {
    data class Swap(val old: String, val new: String, val all: Boolean = false)

    companion object {
        private enum class Kind { WRITE, EDIT, PATCH }
        /** Datei-Werkzeuge von CLAUDiA, der claude CLI und gängige Namen anderer Modelle; Vergleich siehe [kind]. */
        private val TOOLS = mapOf(
            "write" to Kind.WRITE, "writefile" to Kind.WRITE, "createfile" to Kind.WRITE,
            "edit" to Kind.EDIT, "editfile" to Kind.EDIT, "multiedit" to Kind.EDIT, "notebookedit" to Kind.EDIT,
            "patch" to Kind.PATCH, "applypatch" to Kind.PATCH,
        )
        private val PATH = listOf("path", "file_path", "filePath", "filename", "file", "notebook_path")
        private val CONTENT = listOf("content", "contents", "text", "file_text")
        private val OLD = listOf("old_text", "old_string", "oldText", "oldString", "old_str")
        private val NEW = listOf("new_text", "new_string", "newText", "newString", "new_str")
        private val ALL = listOf("replace_all", "replaceAll")
        private val PATCH = listOf("patch", "diff", "input", "patch_text")
        private val PATCH_FILE = Regex("(?m)^(?:\\*\\*\\* (?:Update|Add) File: |\\+\\+\\+ (?:b/)?)([^\\t\\r\\n]+)[^\\n]*\\n")

        /** Groß-/Kleinschreibung und Trennzeichen zählen nicht: `MultiEdit` = `multi_edit`. */
        private fun kind(tool: String): Kind? = TOOLS[tool.lowercase().filter { it != '_' && it != '-' }]
        fun writes(tool: String): Boolean = kind(tool) != null

        /** Vollständiger Aufruf; null = kein schreibendes Datei-Werkzeug oder kein Pfad. */
        fun of(tool: String, args: JSONObject): FileEdit? =
            of(tool, args.keySet().associateWith { PartialJson.Value(args.opt(it).toString(), true) })

        /** Aufruf aus den bisher empfangenen Parametern; null, solange der Pfad nicht vollständig ist. */
        fun partial(tool: String, raw: String): FileEdit? = of(tool, PartialJson.parse(raw))

        private fun of(tool: String, args: Map<String, PartialJson.Value>): FileEdit? {
            val kind = kind(tool) ?: return null
            fun arg(keys: List<String>) = keys.firstNotNullOfOrNull(args::get)
            val path = PATH.firstNotNullOfOrNull { k -> args[k]?.takeIf { it.complete && it.text.isNotBlank() } }?.text
                ?: (if (kind == Kind.PATCH) arg(PATCH)?.let(::patched) else null) ?: return null
            return when (kind) {
                Kind.WRITE -> FileEdit(path, content = arg(CONTENT)?.text)
                Kind.PATCH -> FileEdit(path)
                // der gesuchte Text zählt erst, wenn er ganz da ist – vorher ließe sich die Stelle nicht sicher bestimmen
                Kind.EDIT -> FileEdit(path, null, arg(OLD)?.takeIf { it.complete }?.text, arg(NEW)?.text, arg(ALL)?.text == "true",
                    args["edits"]?.takeIf { it.complete }?.let { swaps(it.text) }.orEmpty())
            }
        }

        /** Erste Zieldatei eines Patches; eine noch unvollständige Zeile zählt nicht. */
        private fun patched(v: PartialJson.Value): String? = PATCH_FILE.findAll(if (v.complete) v.text + "\n" else v.text)
            .map { it.groupValues[1].trim() }.firstOrNull { it.isNotEmpty() && it != "/dev/null" }

        private fun swaps(raw: String): List<Swap> {
            val a = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
                fun text(keys: List<String>) = keys.firstOrNull { o.has(it) }?.let { o.optString(it) }
                Swap(text(OLD) ?: return@mapNotNull null, text(NEW).orEmpty(), ALL.any { o.optBoolean(it) })
            }
        }
    }
}

/** Liest die obersten Felder eines JSON-Objekts, das noch mitten in der Übertragung ist. */
object PartialJson {
    /** [complete] = false: der Text bricht hier ab, weil der Rest noch nicht angekommen ist. */
    data class Value(val text: String, val complete: Boolean)

    fun parse(raw: String): Map<String, Value> {
        val out = LinkedHashMap<String, Value>()
        var i = raw.indexOf('{') + 1
        if (i == 0) return out
        fun string(): Value {
            val sb = StringBuilder(); i++
            while (i < raw.length) {
                val c = raw[i]
                if (c == '"') { i++; return Value(sb.toString(), true) }
                if (c != '\\') { sb.append(c); i++; continue }
                if (i + 1 >= raw.length) break
                when (val e = raw[i + 1]) {
                    'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                    'u' -> {
                        if (i + 6 > raw.length) break
                        sb.append(raw.substring(i + 2, i + 6).toIntOrNull(16)?.toChar() ?: '\uFFFD'); i += 4
                    }
                    else -> sb.append(e)
                }
                i += 2
            }
            i = raw.length
            if (sb.isNotEmpty() && sb.last().isHighSurrogate()) sb.setLength(sb.length - 1)
            return Value(sb.toString(), false)
        }
        while (i < raw.length) {
            when {
                raw[i] == '}' -> return out
                raw[i] != '"' -> { i++; continue }
            }
            val key = string()
            while (i < raw.length && (raw[i].isWhitespace() || raw[i] == ':')) i++
            if (!key.complete || i >= raw.length) return out
            if (raw[i] == '"') { out[key.text] = string(); continue }
            // Zahl, Wahrheitswert, Liste oder Objekt: als Rohtext übernehmen
            val from = i; var depth = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '"') { string(); continue }
                if (c == '{' || c == '[') depth++
                if (depth == 0 && (c == ',' || c == '}')) break
                if (c == '}' || c == ']') depth--
                i++
            }
            out[key.text] = Value(raw.substring(from, i).trim(), i < raw.length)
        }
        return out
    }
}

/** Was ein Modell gerade mit einer Datei tut – für die Live-Anzeige im Code-Fenster seines Tabs. */
sealed interface ToolEvent {
    /** Der Aufruf [id] entsteht ([running] = false) bzw. ist vollständig und wird gleich ausgeführt ([running] = true). */
    data class Writing(val id: String, val edit: FileEdit, val running: Boolean,
                       /** Die Datei ist sicher noch unverändert (CLI-Programme schreiben womöglich schon). */ val untouched: Boolean = false) : ToolEvent
    /** Ausgeführt; [ok] = [path] wurde geschrieben. */
    data class Finished(val id: String, val ok: Boolean, val path: String?) : ToolEvent
    /** Nichts mehr unterwegs (Lauf beendet, Anfrage abgebrochen oder fehlgeschlagen). */
    data object Idle : ToolEvent
}

/**
 * Liegt dieses Element im Coroutine-Kontext, fordern [ChatClient] und [CliChat] die Antwort als Datenstrom an und melden
 * entstehende Datei-Aufrufe sofort. Ohne das Element bleiben die Anfragen unverändert.
 */
class ToolStream(private val onEvent: (ToolEvent) -> Unit) : AbstractCoroutineContextElement(ToolStream) {
    companion object Key : CoroutineContext.Key<ToolStream> { private const val MIN_GAP_NS = 100_000_000L }
    private var next = Long.MIN_VALUE

    /** Zwischenstand; lange Texte und langsame Empfänger bekommen seltener einen (außer [last]). */
    @Synchronized fun draft(id: String, tool: String, raw: CharSequence, last: Boolean = false) {
        if (!FileEdit.writes(tool)) return
        val start = System.nanoTime()
        if (!last && next != Long.MIN_VALUE && start - next < 0) return
        val edit = FileEdit.partial(tool, raw.toString()) ?: return
        emit(ToolEvent.Writing(id, edit, running = false))
        val end = System.nanoTime()
        next = end + maxOf(MIN_GAP_NS, 4 * (end - start), raw.length * 10_000L)
    }

    /** Eine Störung der Anzeige darf die Antwort des Modells nicht abbrechen. */
    fun emit(e: ToolEvent) { runCatching { onEvent(e) } }
}

/** Setzt die Teilstücke eines `text/event-stream` von `/chat/completions` wieder zu einer vollständigen Antwort zusammen. */
internal class SseReply(private val live: ToolStream) {
    private class Call(val index: Int, var id: String, var name: String, val args: StringBuilder = StringBuilder())
    private val content = StringBuilder()
    private val calls = mutableListOf<Call>()
    private var usage: JSONObject? = null
    /** Fehlermeldung aus dem Datenstrom. */
    var error: JSONObject? = null
        private set
    /** Kam überhaupt ein Datenstrom an? */
    var started = false
        private set
    /** Hat der Server das Ende gemeldet? Sonst könnte ein Aufruf unvollständig sein. */
    var finished = false
        private set

    fun line(line: String) {
        if (!line.startsWith("data:")) return
        val data = line.substring(5).trim()
        if (data == "[DONE]") { started = true; finished = true; return }
        val o = runCatching { JSONObject(data) }.getOrNull() ?: return
        started = true
        if (!o.isNull("error")) { error = o; return }
        o.optJSONObject("usage")?.let { usage = it }
        val choice = o.optJSONArray("choices")?.optJSONObject(0) ?: return
        val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message")
        if (delta != null) {
            if (!delta.isNull("content")) content.append(delta.optString("content"))
            delta.optJSONArray("tool_calls")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let(::call) }
        }
        if (!choice.isNull("finish_reason")) { finished = true; calls.lastOrNull()?.let { draft(it, last = true) } }
    }

    private fun call(d: JSONObject) {
        val id = if (d.isNull("id")) "" else d.optString("id")
        val f = d.optJSONObject("function") ?: JSONObject()
        val known = if (d.has("index")) calls.lastOrNull { it.index == d.optInt("index") } else calls.lastOrNull()
        // manche Server zählen `index` nicht hoch: eine andere Kennung ist trotzdem ein neuer Aufruf
        val c = known?.takeIf { id.isEmpty() || it.id.isEmpty() || it.id == id } ?: run {
            calls.lastOrNull()?.let { draft(it, last = true) }
            Call(d.optInt("index", calls.size), id, "").also { calls += it }
        }
        if (c.id.isEmpty()) c.id = id
        if (c.name.isEmpty() && !f.isNull("name")) c.name = f.optString("name")
        when (val a = f.opt("arguments")) { is String -> c.args.append(a); is JSONObject -> c.args.append(a.toString()) }
        draft(c)
    }

    private fun idOf(c: Call) = c.id.ifEmpty { "call_${calls.indexOf(c)}" }
    private fun draft(c: Call, last: Boolean = false) = live.draft(idOf(c), c.name, c.args, last)

    /** Antwort in derselben Form wie ohne Datenstrom. */
    fun body(): String = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", content.toString()).apply {
        if (calls.isNotEmpty()) put("tool_calls", JSONArray(calls.map { c ->
            JSONObject().put("id", idOf(c)).put("type", "function").put("function", JSONObject().put("name", c.name).put("arguments", c.args.toString()))
        }))
    }))).putOpt("usage", usage).toString()
}

/** Datei-Aufrufe aus der `stream-json`-Ausgabe von `claude -p`, die ihre Werkzeuge selbst ausführt. */
internal class CliToolEvents(private val live: ToolStream) {
    private class Block(val id: String, val name: String, val raw: StringBuilder = StringBuilder())
    private val blocks = HashMap<String, Block>()
    private val paths = HashMap<String, String>()

    /** true = reines Teilstück, das nicht zur Antwort gehört. */
    fun line(line: String): Boolean {
        val j = line.trim().takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return false
        when (j.optString("type")) {
            "stream_event" -> { j.optJSONObject("event")?.let { partial(it, j.optString("parent_tool_use_id")) }; return true }
            "assistant" -> content(j, "tool_use").forEach { t ->
                val id = t.optString("id")
                FileEdit.of(t.optString("name"), t.optJSONObject("input") ?: JSONObject())?.let { e ->
                    paths[id] = e.path
                    live.emit(ToolEvent.Writing(id, e, running = true))
                }
            }
            "user" -> content(j, "tool_result").forEach { r ->
                val id = r.optString("tool_use_id")
                paths.remove(id)?.let { live.emit(ToolEvent.Finished(id, !r.optBoolean("is_error"), it)) }
            }
        }
        return false
    }

    private fun content(j: JSONObject, type: String): List<JSONObject> = j.optJSONObject("message")?.optJSONArray("content")
        ?.let { c -> (0 until c.length()).mapNotNull { c.optJSONObject(it) }.filter { it.optString("type") == type } }.orEmpty()

    private fun partial(e: JSONObject, parent: String) {
        val key = parent + ":" + e.optInt("index")
        when (e.optString("type")) {
            "content_block_start" -> e.optJSONObject("content_block")?.takeIf { it.optString("type") == "tool_use" }
                ?.let { blocks[key] = Block(it.optString("id"), it.optString("name")) } ?: blocks.remove(key)
            "content_block_delta" -> blocks[key]?.let { b ->
                b.raw.append(e.optJSONObject("delta")?.optString("partial_json").orEmpty())
                live.draft(b.id, b.name, b.raw)
            }
            "content_block_stop" -> blocks.remove(key)?.let { live.draft(it.id, it.name, it.raw, last = true) }
        }
    }
}
