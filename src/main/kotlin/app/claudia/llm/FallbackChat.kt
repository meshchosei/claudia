package app.claudia.llm

import app.claudia.agent.Attachments
import app.claudia.i18n.tr
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Ausweichen bei Rate-Limits: Liefert ein kostenloses Cloud-Modell (OpenRouter `:free`, Free-Tier mit Key, anonymer
 * Endpunkt) HTTP 429, werden bis zu [maxAlternatives] andere kostenlose Modelle probiert – anbieterübergreifend
 * (z. B. OpenRouter → Groq → OVHcloud anonym), denn ein Rate-Limit gilt meist für den ganzen Anbieter. Werkzeug-fähige
 * Modelle kommen immer zuerst; Modelle ohne Tool-Calling nur als letzter Notnagel. Ein funktionierendes Ausweichmodell
 * bleibt für die weiteren Schritte aktiv ([reset] beim Modellwechsel durch den Nutzer). Jeder Schritt wird über [note]
 * im Verlauf vermerkt. Lokale und kostenpflichtige Modelle weichen nie aus.
 */
class FallbackChat(
    private val inner: ChatBackend,
    private val models: () -> List<LlmModel>,
    private val note: (String) -> Unit = {},
    private val maxAlternatives: Int = 3,
    /** Nennt ein Anbieter eine kurze Wartezeit („retry in 45 seconds“), wird bis zu so lange gewartet und einmal erneut versucht. */
    private val maxWaitS: Long = 60,
    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    /**
     * Headless-Klon: auch lokale Modelle (Ollama, FreeLLMAPI-Gateway …) weichen bei 429 aus und sind Ausweichziele –
     * auf dem Server soll eine Aufgabe nie an einem einzelnen Rate-Limit hängen bleiben. Nie CLI- oder kostenpflichtige Modelle.
     */
    private val includeLocal: () -> Boolean = { false },
    /** Hat CLAUDiA für den Anbieter des Modells einen Key? Anbieter ohne Key (und nicht anonym/lokal) sind keine Ausweichziele. */
    private val keyAvailable: (LlmModel) -> Boolean = { true },
) : ChatBackend {
    private val sticky = ConcurrentHashMap<String, LlmModel>()
    /** Anbieter, die in dieser Sitzung mit HTTP 401/402 abgelehnt haben (Key fehlt/falsch, Bezahlung nötig) – sofort überspringen. */
    private val deadProviders = ConcurrentHashMap.newKeySet<String>()

    /** Nach Key-Änderungen: abgelehnte Anbieter wieder zulassen. */
    fun forgetDead() = deadProviders.clear()
    fun dead(): Set<String> = deadProviders.toSet()
    private fun noteFailure(m: LlmModel, x: LlmException) { if (x.status == 401 || x.status == 402) deadProviders += m.provider.name }
    private fun usable(m: LlmModel) = m.provider.name !in deadProviders && (m.anonymous || m.local || keyAvailable(m))

    /** Ausweichmodell für [model] (null = keins aktiv). */
    fun replacementFor(model: LlmModel): LlmModel? = sticky[model.key]
    fun reset() = sticky.clear()

    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
        val first = sticky[model.key] ?: model
        // Bildanhänge nie an ein Modell ohne Vision: je Anfrage höchstens ein Hinweis im Verlauf
        var imagesNoted = false
        fun forTarget(target: LlmModel): List<JSONObject> = forModel(target, messages).also { out ->
            if (out !== messages && !imagesNoted) { imagesNoted = true; note(tr("Bildanhänge entfernt – {0} kann keine Bilder verarbeiten.", target.id)) }
        }
        try {
            return inner.complete(first, forTarget(first), tools)
        } catch (e: LlmException) {
            val wide = includeLocal()
            noteFailure(first, e)
            if (!(rateLimited(e) || authRequired(e, first) || serverError(e)) || !eligible(first, wide)) throw e
            val tried = mutableSetOf(first.key, model.key)
            // tote Endpunkte (ohne Key, schon mit 401/402 abgelehnt) gar nicht erst probieren
            val candidates = alternatives(models(), tried, failed = first, includeLocal = wide).filter(::usable).take(maxAlternatives)
            if (candidates.isEmpty()) throw LlmException(when {
                rateLimited(e) -> "${first.id}: Rate-Limit (HTTP 429) – kein anderes kostenloses Modell verfügbar."
                serverError(e) -> "${first.id}: Anbieter gestört (HTTP ${e.status}) – kein anderes kostenloses Modell verfügbar."
                else -> "${first.id}: verlangt eine Anmeldung (HTTP ${e.status}) – kein anderes kostenloses Modell verfügbar." }, e.status ?: 429)
            var last: LlmException = e
            var failed = first
            val hints = mutableListOf<Pair<LlmModel, Long>>()
            retryAfterSeconds(e)?.let { hints += first to it }
            for (c in candidates) {
                if (!usable(c)) continue                                 // inzwischen als tot erkannt (z. B. gleicher Anbieter → 401)
                note(when {
                    rateLimited(last) -> tr("HTTP 429 (Rate-Limit) bei {0} – versuche {1}", failed.id, c.id)
                    serverError(last) -> tr("HTTP {0} (Anbieter gestört) bei {1} – versuche {2}", last.status, failed.id, c.id)
                    authRequired(last, failed) -> tr("HTTP {0} bei {1}: Anmeldung nötig (kein anonymer Zugang) – versuche {2}", last.status, failed.id, c.id)
                    else -> tr("Fehler bei {0} – versuche {1}", failed.id, c.id)
                })
                try {
                    val r = inner.complete(c, forTarget(c), tools)
                    sticky[model.key] = c
                    note(tr("Weiter mit {0} (statt {1}).", c.id, model.id))
                    return r
                } catch (x: LlmException) { last = x; failed = c; noteFailure(c, x); if (rateLimited(x)) retryAfterSeconds(x)?.let { hints += c to it } }
            }
            // Alle limitiert: kürzeste genannte Wartezeit abwarten (z. B. anonyme Kontingente) und dieses Modell noch einmal versuchen
            hints.filter { it.second <= maxWaitS }.minByOrNull { it.second }?.let { (m, s) ->
                note(tr("Alle kostenlosen Modelle im Rate-Limit – warte {0} s und versuche {1} erneut.", s, m.id))
                sleep(s * 1000)
                try {
                    val r = inner.complete(m, forTarget(m), tools)
                    if (m.key != model.key) { sticky[model.key] = m; note(tr("Weiter mit {0} (statt {1}).", m.id, model.id)) }
                    return r
                } catch (x: LlmException) { last = x }
            }
            throw LlmException((if (rateLimited(e)) "Rate-Limit" else if (serverError(e)) "Anbieter gestört (HTTP ${e.status})" else "Anmeldung nötig (HTTP ${e.status})") + " bei ${first.id} und ${candidates.size} kostenlosen Ausweichmodellen (${candidates.joinToString { it.id }}). " +
                "Später erneut versuchen oder ein lokales Modell nutzen. Letzter Fehler: ${last.message}", last.status ?: 429)
        }
    }

    companion object {
        private val PREFERRED = listOf(Regex("^openrouter/free"), Regex("^google/gemma.*:free$"), Regex("^nvidia/nemotron.*:free$"), Regex("^qwen/.*:free$"))

        /**
         * Nachrichten für das Ausweichmodell [target]: Bild-Teile (`image_url`) gehen nur an Modelle mit Vision. Sonst
         * bleibt der Text, die Bilder werden durch den Hinweis aus [Attachments.noVisionNote] ersetzt.
         */
        fun forModel(target: LlmModel, messages: List<JSONObject>): List<JSONObject> {
            if (target.vision || messages.none(::hasImages)) return messages
            return messages.map { m ->
                if (!hasImages(m)) return@map m
                val parts = m.opt("content") as JSONArray
                val texts = mutableListOf<String>()
                var images = 0
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    if (p.optString("type") == "image_url") images++ else p.optString("text").takeIf { it.isNotEmpty() }?.let { texts += it }
                }
                JSONObject(m.toString()).put("content", (texts + Attachments.noVisionNote(List(images) { "Bild ${it + 1}" }, target.id)).joinToString("\n\n"))
            }
        }

        /** Enthält die Nachricht Bild-Teile (`image_url`)? */
        private fun hasImages(m: JSONObject): Boolean = (m.opt("content") as? JSONArray)?.let { parts ->
            (0 until parts.length()).any { parts.optJSONObject(it)?.optString("type") == "image_url" }
        } == true

        private val RETRY = Regex("""(?i)retry (?:in|after) (\d+(?:\.\d+)?) ?s|"retry_after"\s*:\s*(\d+)""")

        /** Vom Anbieter genannte Wartezeit in Sekunden (aufgerundet, mindestens 1), sonst null. */
        fun retryAfterSeconds(e: LlmException): Long? = RETRY.find(e.message ?: "")?.let { m ->
            (m.groupValues[1].ifEmpty { m.groupValues[2] }).toDoubleOrNull()?.let { Math.ceil(it).toLong().coerceAtLeast(1) }
        }

        /** Anonymes Modell (ohne Key) verlangt doch eine Anmeldung – z. B. „HTTP 401 You need to sign in to use this model“. */
        fun authRequired(e: LlmException, m: LlmModel) = m.anonymous && (e.status == 401 || e.status == 403)

        /** Anbieter gestört (HTTP 5xx, z. B. 502 Bad Gateway) – lohnt den Wechsel zu einem anderen kostenlosen Modell. */
        fun serverError(e: LlmException) = (e.status ?: 0) in 500..599

        fun rateLimited(e: LlmException) = e.status == 429 || Regex("""(?i)\b429\b|rate.?limit""").containsMatchIn(e.message ?: "")
        /** Darf ausweichen bzw. Ausweichziel sein: kostenlos und nicht lokal ([includeLocal]: auch lokal, nie CLI). */
        fun eligible(m: LlmModel, includeLocal: Boolean = false) = m.free && !m.cli && (includeLocal || !m.local)

        /**
         * Kostenlose Cloud-Modelle außer [exclude] in Ausweich-Reihenfolge: erst alle Werkzeug-fähigen, dann (Notnagel) die
         * ohne Tools. Innerhalb: Gruppe (mit Key → anonym → weitere), Bevorzugung, Coder. Danach reihum je Anbieter –
         * andere Anbieter vor dem von [failed], damit ein anbieterweites Rate-Limit nicht alle Versuche kostet.
         */
        fun alternatives(all: List<LlmModel>, exclude: Set<String>, failed: LlmModel? = null, includeLocal: Boolean = false): List<LlmModel> {
            val sorted = all.filter { eligible(it, includeLocal) && it.key !in exclude }
                .sortedWith(compareBy<LlmModel> { it.tier.ordinal }
                    .thenBy { m -> PREFERRED.indexOfFirst { it.containsMatchIn(m.id) }.let { if (it < 0) PREFERRED.size else it } }
                    .thenByDescending { it.preferred }
                    .thenByDescending { it.coder })
            return interleave(sorted.filter { it.tools }, failed?.provider) + interleave(sorted.filterNot { it.tools }, failed?.provider)
        }

        /** Reihum je Anbieter (Reihenfolge des ersten Auftretens; [last] ans Ende). */
        private fun interleave(list: List<LlmModel>, last: Provider?): List<LlmModel> {
            val groups = list.groupBy { it.provider }.entries.sortedBy { it.key == last }.map { ArrayDeque(it.value) }
            val out = mutableListOf<LlmModel>()
            while (groups.any { it.isNotEmpty() }) groups.forEach { g -> g.removeFirstOrNull()?.let { out += it } }
            return out
        }
    }
}
