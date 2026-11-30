package app.claudia.llm

import org.json.JSONArray
import org.json.JSONObject

/**
 * Werkzeugaufrufe, die ein Modell als Text statt als strukturierte `tool_calls` liefert – typisch für kleine lokale
 * Ollama-Modelle (z. B. `qwen2.5-coder:7b`). Erkannt wird ein JSON-Objekt `{"name": "<bekanntes Werkzeug>", "arguments": {…}}`
 * (auch `"parameters"`, `arguments` als JSON-String oder als Liste solcher Objekte):
 *  1. in `<tool_call>…</tool_call>`,
 *  2. in ```` ```json ```` bzw. ```` ``` ````-Blöcken,
 *  3. nackt im Antworttext.
 * Die erste Quelle mit Treffern gewinnt (kein doppeltes Ausführen desselben Aufrufs). Unbekannte Namen werden ignoriert.
 */
object TextToolCalls {
    private val TAG = Regex("""<tool_call>\s*(.*?)\s*(?:</tool_call>|$)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val FENCE = Regex("""```[ \t]*(?:json|tool_call|tool)?[ \t]*\r?\n?(.*?)```""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    fun parse(text: String?, known: Set<String>): List<ToolCall> {
        if (text.isNullOrBlank() || known.isEmpty()) return emptyList()
        val sources = listOf(
            TAG.findAll(text).map { it.groupValues[1] }.toList(),
            FENCE.findAll(text).map { it.groupValues[1] }.toList(),
            listOf(text),
        )
        for (chunks in sources) {
            val calls = chunks.flatMap { jsonValues(it) }.flatMap { toCalls(it, known) }
            if (calls.isNotEmpty()) return calls.mapIndexed { i, (n, a) -> ToolCall("text_call_$i", n, a) }
        }
        return emptyList()
    }

    private fun toCalls(v: Any, known: Set<String>): List<Pair<String, JSONObject>> = when (v) {
        is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it) }.flatMap { toCalls(it, known) }
        is JSONObject -> listOfNotNull(toCall(v.optJSONObject("function")?.takeIf { !v.has("name") } ?: v, known))
        else -> emptyList()
    }

    private fun toCall(o: JSONObject, known: Set<String>): Pair<String, JSONObject>? {
        val name = o.optString("name").trim().takeIf { it in known } ?: return null
        val args = when (val a = o.opt("arguments") ?: o.opt("parameters") ?: o.opt("args")) {
            null, JSONObject.NULL -> JSONObject()
            is JSONObject -> a
            is String -> runCatching { JSONObject(a.ifBlank { "{}" }) }.getOrNull() ?: return null
            else -> return null
        }
        return name to args
    }

    /** Alle vollständigen JSON-Objekte/-Listen auf oberster Ebene in [s] (Klammern zählen, Strings beachten). */
    fun jsonValues(s: String): List<Any> {
        val out = mutableListOf<Any>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '{' && c != '[') { i++; continue }
            val end = matchingEnd(s, i)
            if (end < 0) { i++; continue }
            val chunk = s.substring(i, end + 1)
            val v = runCatching { if (c == '{') JSONObject(chunk) else JSONArray(chunk) }.getOrNull()
            if (v != null) { out += v; i = end + 1 } else i++
        }
        return out
    }

    private fun matchingEnd(s: String, start: Int): Int {
        var depth = 0; var inStr = false; var esc = false
        for (j in start until s.length) {
            val c = s[j]
            if (inStr) {
                when { esc -> esc = false; c == '\\' -> esc = true; c == '"' -> inStr = false }
                continue
            }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> depth++
                '}', ']' -> { depth--; if (depth == 0) return j }
            }
        }
        return -1
    }
}
