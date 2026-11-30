package app.claudia.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * Stufe 2 des Gedächtnisses: gleitendes Kontextfenster mit Rolling Summary – verhindert, dass lange Sitzungen das
 * Kontextfenster (und die Token-Kosten) sprengen. Aus dem vollständigen Gesprächsverlauf wird je Modell-Anfrage gebaut:
 *  - die letzten [window] Nachrichten im Volltext;
 *  - der laufende Auftrag (ab der letzten Nutzer-Nachricht) bleibt immer vollständig in seiner Struktur erhalten
 *    (tool_calls ↔ tool-Antworten), ältere Werkzeug-Ergebnisse darin werden zu kompakten Einzeilern;
 *  - frühere Aufträge außerhalb des Fensters werden zu einer knappen Zusammenfassung (höchstens [summaryLines] Zeilen)
 *    als System-Nachricht verdichtet – ohne zusätzlichen LLM-Aufruf;
 *  - Werkzeug-Ergebnisse früherer Aufträge werden auch im Fenster zu Einzeilern.
 */
object ContextWindow {
    const val WINDOW = 8
    const val SUMMARY_LINES = 5
    const val ONE_LINER = 160
    const val SUMMARY_HEAD = "ZUSAMMENFASSUNG FRÜHERER GESPRÄCHSTEILE (verdichtet; Details bei Bedarf mit search_history nachschlagen):"

    fun build(conversation: List<JSONObject>, window: Int = WINDOW, summaryLines: Int = SUMMARY_LINES): List<JSONObject> {
        if (conversation.size <= window) return conversation
        val lastUser = conversation.indexOfLast { it.optString("role") == "user" }.coerceAtLeast(0)
        val windowStart = (conversation.size - window).coerceAtLeast(0)
        val out = mutableListOf<JSONObject>()

        // Frühere Aufträge (vor der letzten Nutzer-Nachricht)
        val prior = conversation.subList(0, lastUser)
        val priorOutside = prior.subList(0, minOf(windowStart, prior.size))
        val priorInside = if (windowStart < lastUser) prior.subList(windowStart, lastUser) else emptyList()
        summarize(priorOutside, summaryLines)?.let { out += JSONObject().put("role", "system").put("content", "$SUMMARY_HEAD\n$it") }
        out += flatten(priorInside)

        // Laufender Auftrag: Struktur bleibt, Werkzeug-Ergebnisse außerhalb des Fensters → Einzeiler
        conversation.subList(lastUser, conversation.size).forEachIndexed { i, m ->
            val idx = lastUser + i
            out += if (m.optString("role") == "tool" && idx < windowStart) JSONObject(m.toString()).put("content", oneLiner(m.optString("content"))) else m
        }
        return out
    }

    /**
     * Frühere Nachrichten im Fenster ohne Werkzeug-Struktur: assistant + seine tool-Antworten → eine Assistant-Nachricht mit
     * „[Werkzeug x → Einzeiler]“. So bleiben tool_call-IDs nie verwaist (Anbieter lehnen das ab).
     */
    private fun flatten(msgs: List<JSONObject>): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        for (m in msgs) when (m.optString("role")) {
            "tool" -> {
                val note = "[${m.optString("name", "Werkzeug")} → ${oneLiner(m.optString("content"))}]"
                val prev = out.lastOrNull()?.takeIf { it.optString("role") == "assistant" }
                if (prev != null) prev.put("content", (prev.optString("content") + "\n" + note).trim())
                else out += JSONObject().put("role", "assistant").put("content", note)
            }
            "assistant" -> {
                val calls = m.optJSONArray("tool_calls")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optJSONObject("function")?.optString("name").orEmpty() } }.orEmpty()
                val text = m.optString("content").trim()
                out += JSONObject().put("role", "assistant").put("content", (text + if (calls.isNotEmpty() && text.isEmpty()) "(ruft ${calls.joinToString()} auf)" else "").trim())
            }
            else -> out += JSONObject(m.toString())
        }
        return out.filter { it.optString("content").isNotBlank() }
    }

    /** Knappe Zusammenfassung: je Auftrag eine Zeile „Nutzer: … → Werkzeuge … → Antwort: …“, höchstens [lines] Zeilen. */
    fun summarize(msgs: List<JSONObject>, lines: Int = SUMMARY_LINES): String? {
        if (msgs.isEmpty()) return null
        data class Turn(var ask: String = "", val tools: LinkedHashSet<String> = LinkedHashSet(), var answer: String = "")
        val turns = mutableListOf<Turn>()
        for (m in msgs) when (m.optString("role")) {
            "user" -> turns += Turn(ask = clip(m.optString("content"), 90))
            "assistant" -> {
                val t = turns.lastOrNull() ?: Turn().also { turns += it }
                m.optJSONArray("tool_calls")?.let { a -> (0 until a.length()).forEach { t.tools += a.getJSONObject(it).optJSONObject("function")?.optString("name").orEmpty() } }
                m.optString("content").trim().takeIf { it.isNotEmpty() }?.let { t.answer = clip(it, 90) }
            }
        }
        val rendered = turns.map { t ->
            buildString {
                append("- Nutzer: ").append(t.ask.ifEmpty { "–" })
                if (t.tools.isNotEmpty()) append(" → Werkzeuge: ").append(t.tools.filter { it.isNotEmpty() }.joinToString())
                if (t.answer.isNotEmpty()) append(" → Antwort: ").append(t.answer)
            }
        }
        if (rendered.isEmpty()) return null
        // Rolling: die jüngsten Aufträge zählen mehr – ältere werden zu einer Sammelzeile
        if (rendered.size <= lines) return rendered.joinToString("\n")
        val older = turns.dropLast(lines - 1)
        val head = "- (${older.size} ältere Aufträge: " + older.joinToString("; ") { clip(it.ask, 30) }.let { clip(it, 200) } + ")"
        return (listOf(head) + rendered.takeLast(lines - 1)).joinToString("\n")
    }

    /** Werkzeug-Ergebnis als kompakter Einzeiler (Fehler bleiben erkennbar). */
    fun oneLiner(s: String): String {
        val lines = s.lines().filter { it.isNotBlank() }
        val first = lines.firstOrNull()?.trim().orEmpty()
        val more = if (lines.size > 1) " (+${lines.size - 1} Zeilen, gekürzt)" else ""
        return clip(first, ONE_LINER) + more
    }

    private fun clip(s: String, n: Int): String {
        val one = s.replace(Regex("\\s+"), " ").trim()
        return if (one.length <= n) one else one.take(n - 1) + "…"
    }

    /** Hilfsfunktion für Tests/Diagnose: Zeichen aller Inhalte. */
    fun size(msgs: List<JSONObject>): Int = msgs.sumOf { it.optString("content").length + (it.optJSONArray("tool_calls") ?: JSONArray()).toString().length }
}
