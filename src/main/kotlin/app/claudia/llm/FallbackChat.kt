package app.claudia.llm

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Ausweichen bei Rate-Limits: Liefert ein kostenloses OpenRouter-Modell (`:free`) HTTP 429, werden bis zu
 * [maxAlternatives] andere kostenlose Modelle probiert – bevorzugt `openrouter/free`, `google/gemma…`, `nvidia/nemotron…`,
 * `qwen/…`. Werkzeug-fähige Modelle (`supported_parameters` enthält `"tools"`) kommen immer zuerst; Modelle ohne
 * Tool-Calling nur als letzter Notnagel, wenn nicht genug Werkzeug-fähige übrig sind. Ein funktionierendes Ausweichmodell bleibt für die weiteren Schritte aktiv
 * ([reset] beim Modellwechsel durch den Nutzer). Jeder Schritt wird über [note] im Verlauf vermerkt.
 */
class FallbackChat(
    private val inner: ChatBackend,
    private val models: () -> List<LlmModel>,
    private val note: (String) -> Unit = {},
    private val maxAlternatives: Int = 3,
) : ChatBackend {
    private val sticky = ConcurrentHashMap<String, LlmModel>()

    /** Ausweichmodell für [model] (null = keins aktiv). */
    fun replacementFor(model: LlmModel): LlmModel? = sticky[model.key]
    fun reset() = sticky.clear()

    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
        val first = sticky[model.key] ?: model
        try {
            return inner.complete(first, messages, tools)
        } catch (e: LlmException) {
            if (!rateLimited(e) || !isFreeOpenRouter(first)) throw e
            val tried = mutableSetOf(first.key, model.key)
            val candidates = alternatives(models(), tried).take(maxAlternatives)
            if (candidates.isEmpty()) throw LlmException("${first.id}: Rate-Limit (HTTP 429) – kein anderes kostenloses Modell verfügbar.", 429)
            var last: LlmException = e
            var failed = first
            for (c in candidates) {
                note("${if (rateLimited(last)) "HTTP 429 (Rate-Limit)" else "Fehler"} bei ${failed.id} – versuche ${c.id}")
                try {
                    val r = inner.complete(c, messages, tools)
                    sticky[model.key] = c
                    note("Weiter mit ${c.id} (statt ${model.id}).")
                    return r
                } catch (x: LlmException) { last = x; failed = c }
            }
            throw LlmException("Rate-Limit bei ${first.id} und ${candidates.size} kostenlosen Ausweichmodellen (${candidates.joinToString { it.id }}). " +
                "Später erneut versuchen oder ein lokales Modell nutzen. Letzter Fehler: ${last.message}", last.status ?: 429)
        }
    }

    companion object {
        private val PREFERRED = listOf(Regex("^openrouter/free"), Regex("^google/gemma.*:free$"), Regex("^nvidia/nemotron.*:free$"), Regex("^qwen/.*:free$"))

        fun rateLimited(e: LlmException) = e.status == 429 || Regex("""(?i)\b429\b|rate.?limit""").containsMatchIn(e.message ?: "")
        fun isFreeOpenRouter(m: LlmModel) = m.provider == Provider.OPENROUTER && m.free

        /** Kostenlose OpenRouter-Modelle außer [exclude]: erst alle Werkzeug-fähigen, dann (Notnagel) die ohne Tools – je nach Bevorzugung. */
        fun alternatives(all: List<LlmModel>, exclude: Set<String>): List<LlmModel> =
            all.filter { isFreeOpenRouter(it) && it.key !in exclude }
                .sortedWith(compareByDescending<LlmModel> { it.tools }
                    .thenBy { m -> PREFERRED.indexOfFirst { it.containsMatchIn(m.id) }.let { if (it < 0) PREFERRED.size else it } }
                    .thenByDescending { it.coder })
    }
}
