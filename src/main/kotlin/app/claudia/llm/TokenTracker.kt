package app.claudia.llm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Token-Verbrauch einer Modell-Antwort (v0.9.36). [input] = neu verarbeitete Eingabe **ohne** Cache; [cacheRead] = aus dem
 * Prompt-Cache gelesen, [cacheWrite] = in den Cache geschrieben (v1.5.0, getrennt erfasst). [estimated] = der Anbieter hat
 * keine Zahlen geliefert, CLAUDiA hat aus der Textlänge geschätzt (≈ 4 Zeichen je Token).
 */
data class TokenUsage(val input: Long, val output: Long, val estimated: Boolean = false, val cacheRead: Long = 0, val cacheWrite: Long = 0) {
    val total: Long get() = input + cacheRead + cacheWrite + output
}

/** Aufsummierter Stand (je Modell bzw. je Tab): Eingabe (ohne Cache), Ausgabe, Antworten, davon geschätzt, Cache-Read/-Write. */
data class TokenCount(val input: Long = 0, val output: Long = 0, val calls: Int = 0, val estimatedCalls: Int = 0,
                      val cacheRead: Long = 0, val cacheWrite: Long = 0) {
    val total: Long get() = input + cacheRead + cacheWrite + output
    /** „Neu-Input“: alles, was neu verarbeitet wurde (auch das, was dabei in den Cache ging). */
    val newInput: Long get() = input + cacheWrite
    operator fun plus(u: TokenUsage) = TokenCount(input + u.input, output + u.output, calls + 1, estimatedCalls + if (u.estimated) 1 else 0,
        cacheRead + u.cacheRead, cacheWrite + u.cacheWrite)
    operator fun plus(o: TokenCount) = TokenCount(input + o.input, output + o.output, calls + o.calls, estimatedCalls + o.estimatedCalls,
        cacheRead + o.cacheRead, cacheWrite + o.cacheWrite)

    fun toJson(): JSONObject = JSONObject().put("input", input).put("output", output).put("calls", calls).put("estimated_calls", estimatedCalls)
        .put("cache_read_input_tokens", cacheRead).put("cache_creation_input_tokens", cacheWrite)

    companion object {
        val ZERO = TokenCount()
        fun fromJson(o: JSONObject?): TokenCount {
            if (o == null) return ZERO
            fun n(k: String) = o.optLong(k).coerceAtLeast(0)
            return TokenCount(n("input"), n("output"), o.optInt("calls").coerceAtLeast(0), o.optInt("estimated_calls").coerceAtLeast(0),
                n("cache_read_input_tokens"), n("cache_creation_input_tokens"))
        }
    }
}

/** Stand gegenüber einem Warnlimit: kein Limit, darunter, ab 80 % „nah dran“, erreicht/überschritten. */
enum class TokenLevel { NONE, OK, NEAR, OVER }

/**
 * Einheitliche Token-Erfassung über alle Backends (v0.9.36):
 *  - OpenAI-kompatibel (OpenAI, OpenRouter, Ollama, LM Studio, Lemonade, FreeLLMAPI, Kilo, Katalog-Anbieter …): `usage`
 *    mit `prompt_tokens` / `completion_tokens` (bzw. `input_tokens` / `output_tokens` bei Responses-artigen Antworten),
 *  - Anthropic-Format und Claude CLI (`stream-json`, Ereignis `result`): `usage.input_tokens` / `output_tokens`,
 *    Cache getrennt (`cache_read_input_tokens`, `cache_creation_input_tokens`; OpenAI: `prompt_tokens_details.cached_tokens`),
 *  - Gemini: `usageMetadata.promptTokenCount` / `candidatesTokenCount` (+ `thoughtsTokenCount`),
 *  - alles andere (CLI-Programme mit reiner Textausgabe, Server ohne `usage`): Schätzung aus der Textlänge.
 */
object Tokens {
    /** Zeichen je Token für die Schätzung (übliche Faustregel für gemischten Text/Code). */
    const val CHARS_PER_TOKEN = 4.0
    /** Ab diesem Anteil des Limits wird der Zähler gelb („nah dran“). */
    const val NEAR_FRACTION = 0.8

    /** Usage aus einer Antwort (Objekt mit `usage` oder `usageMetadata`, oder das Usage-Objekt selbst); null = nichts gemeldet. */
    fun parse(o: JSONObject?): TokenUsage? {
        if (o == null) return null
        o.optJSONObject("usageMetadata")?.let { m ->
            val inp = m.optLong("promptTokenCount", -1)
            val out = m.optLong("candidatesTokenCount", 0) + m.optLong("thoughtsTokenCount", 0)
            // Gemini zählt den Cache-Anteil in promptTokenCount mit
            val cached = m.optLong("cachedContentTokenCount", 0).coerceIn(0, inp.coerceAtLeast(0))
            if (inp >= 0 || out > 0) return TokenUsage(inp.coerceAtLeast(0) - cached, out, cacheRead = cached)
            val total = m.optLong("totalTokenCount", -1)
            if (total >= 0) return TokenUsage(total, 0)
        }
        val u = o.optJSONObject("usage") ?: o.takeIf { it.has("prompt_tokens") || it.has("input_tokens") || it.has("completion_tokens") || it.has("output_tokens") }
            ?: return null
        val details = u.optJSONObject("prompt_tokens_details") ?: u.optJSONObject("input_tokens_details")
        fun first(vararg values: Long?) = values.firstOrNull { it != null && it > 0 } ?: 0L
        val cacheRead = first(u.optLong("cache_read_input_tokens"), details?.optLong("cached_tokens"), u.optLong("prompt_cache_hit_tokens"))
        val cacheWrite = first(u.optLong("cache_creation_input_tokens"), details?.optLong("cache_write_tokens"))
        // OpenAI-Format: die Gesamtzahl enthält den Cache-Anteil; Anthropic (`input_tokens` ohne Details): sie enthält ihn nicht
        fun uncached(all: Long) = if (all >= cacheRead + cacheWrite) all - cacheRead - cacheWrite else all
        val input = when {
            u.has("prompt_tokens") -> uncached(u.optLong("prompt_tokens"))
            u.has("input_tokens") -> if (u.has("input_tokens_details")) uncached(u.optLong("input_tokens")) else u.optLong("input_tokens")
            else -> -1
        }
        val output = when {
            u.has("completion_tokens") -> u.optLong("completion_tokens")
            u.has("output_tokens") -> u.optLong("output_tokens")
            else -> -1
        }
        if (input < 0 && output < 0) {
            val total = u.optLong("total_tokens", -1)
            return if (total >= 0) TokenUsage(total, 0) else null
        }
        return TokenUsage(input.coerceAtLeast(0), output.coerceAtLeast(0), cacheRead = cacheRead, cacheWrite = cacheWrite)
    }

    /** Geschätzte Tokens für [chars] Zeichen (aufgerundet; leerer Text = 0). */
    fun estimate(chars: Int): Long = if (chars <= 0) 0 else Math.ceil(chars / CHARS_PER_TOKEN).toLong()

    /** Schätzung für eine Anfrage ohne `usage`: Text aller Nachrichten → Eingabe, Antworttext und Werkzeugaufrufe → Ausgabe. */
    fun estimate(messages: List<JSONObject>, reply: ChatReply): TokenUsage {
        val inChars = messages.sumOf { textLength(it.opt("content")) }
        val outChars = (reply.content?.length ?: 0) + reply.toolCalls.sumOf { it.name.length + it.arguments.toString().length }
        return TokenUsage(estimate(inChars), estimate(outChars), estimated = true)
    }

    private fun textLength(c: Any?): Int = when (c) {
        is String -> c.length
        is JSONArray -> (0 until c.length()).sumOf { i -> c.optJSONObject(i)?.optString("text")?.length ?: 0 }
        else -> 0
    }

    /**
     * Kompakte Anzeige: `950`, `12,4k`, `48,2k`, `1,3M` (deutsches Komma; englisch mit Punkt). Ab 100k ohne Nachkommastelle.
     */
    fun compact(n: Long, english: Boolean = app.claudia.i18n.I18n.lang == app.claudia.i18n.Lang.EN): String {
        fun one(v: Double, suffix: String): String {
            val s = if (v >= 100) Math.floor(v).toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", Math.floor(v * 10) / 10)
            return (if (english) s else s.replace('.', ',')) + suffix
        }
        return when {
            n < 1000 -> n.toString()
            n < 1_000_000 -> one(n / 1000.0, "k")
            else -> one(n / 1_000_000.0, "M")
        }
    }

    /** Volle Zahl mit Tausenderpunkten (`12.437`) bzw. -kommas (`12,437`). */
    fun exact(n: Long, english: Boolean = app.claudia.i18n.I18n.lang == app.claudia.i18n.Lang.EN): String =
        String.format(java.util.Locale.ROOT, "%,d", n).replace(',', if (english) ',' else '.')

    /**
     * Eingabe für ein Warnlimit: `50000`, `50k`, `50 k`, `1,5M`, `1.5m`, `12.000` → Tokens; leer/0 → null (kein Limit);
     * Unsinn → [Result.failure].
     */
    fun parseLimit(input: String): Result<Long?> {
        val s = input.trim().lowercase().replace(" ", "").removeSuffix("tokens").removeSuffix("tok")
        if (s.isEmpty()) return Result.success(null)
        val m = Regex("""^(\d+(?:[.,]\d+)*)([km]?)$""").find(s) ?: return Result.failure(IllegalArgumentException(input))
        val (num, unit) = m.destructured
        // ohne Einheit: Punkte/Kommas sind Tausendertrenner (12.000 = 12000); mit k/M Dezimaltrenner (1,5M)
        val parsed: Double? = if (unit.isEmpty()) num.replace(".", "").replace(",", "").toDoubleOrNull()
            else num.replace(',', '.').let { t -> if (t.count { it == '.' } > 1) null else t.toDoubleOrNull() }
        val value = parsed ?: return Result.failure(IllegalArgumentException(input))
        val n = Math.round(value * when (unit) { "k" -> 1_000.0; "m" -> 1_000_000.0; else -> 1.0 })
        return Result.success(n.takeIf { it > 0 })
    }

    fun level(total: Long, limit: Long?): TokenLevel = when {
        limit == null || limit <= 0 -> TokenLevel.NONE
        total >= limit -> TokenLevel.OVER
        total >= limit * NEAR_FRACTION -> TokenLevel.NEAR
        else -> TokenLevel.OK
    }

    /** Hat diese Antwort das Limit gerade erst erreicht (vorher darunter, jetzt ≥ Limit)? Dann genau eine Warnung. */
    fun crossed(before: Long, after: Long, limit: Long?): Boolean = limit != null && limit > 0 && before < limit && after >= limit
}

/** Eintrag in `token_stats.json`: Verbrauch eines Modells, sein Warnlimit und der Anzeigename des Backends. */
data class ModelTokens(val count: TokenCount = TokenCount.ZERO, val limit: Long? = null, val backend: String = "", val since: Long = 0) {
    val level: TokenLevel get() = Tokens.level(count.total, limit)
}

/**
 * Dauerhafter Token-Zähler je LLM-Backend/Modell (`token_stats.json`, Schlüssel = [LlmModel.key], z. B. `OLLAMA:qwen3:8b`).
 * Schreibt atomar (tmp + move, 0600). [file] = null → nur im Speicher (abgesicherte Klone, Tests ohne Datei).
 */
class TokenTracker(private val file: File?, private val now: () -> Long = System::currentTimeMillis) {
    private val _stats = MutableStateFlow(load())
    val stats: StateFlow<Map<String, ModelTokens>> = _stats

    fun of(modelKey: String): ModelTokens = _stats.value[modelKey] ?: ModelTokens()

    /** Aus der Datei neu laden (nach einem Backup-Import, v0.9.37). */
    @Synchronized fun reload() { _stats.value = load() }

    /** Summe je Backend (Anbieter-Teil des Schlüssels vor dem ersten `:`), z. B. alle Ollama-Modelle zusammen. */
    fun backendTotal(providerName: String): TokenCount = _stats.value.filterKeys { it.substringBefore(':') == providerName }.values
        .fold(TokenCount.ZERO) { a, m -> a + m.count }

    /** Antwort verbuchen; true = das Warnlimit dieses Modells wurde damit gerade erreicht. */
    @Synchronized fun record(model: LlmModel, usage: TokenUsage): Boolean {
        val old = of(model.key)
        val new = old.copy(count = old.count + usage, backend = model.provider.label, since = old.since.takeIf { it > 0 } ?: now())
        _stats.value = _stats.value + (model.key to new)
        save()
        return Tokens.crossed(old.count.total, new.count.total, new.limit)
    }

    /** Zähler eines Modells auf 0 (das Limit bleibt). */
    @Synchronized fun reset(modelKey: String) {
        val old = _stats.value[modelKey] ?: return
        _stats.value = _stats.value + (modelKey to old.copy(count = TokenCount.ZERO, since = now()))
        save()
    }

    /** Warnlimit setzen (null/≤ 0 = keins). */
    @Synchronized fun setLimit(modelKey: String, limit: Long?, backend: String = "") {
        val old = of(modelKey)
        _stats.value = _stats.value + (modelKey to old.copy(limit = limit?.takeIf { it > 0 }, backend = old.backend.ifEmpty { backend }))
        save()
    }

    private fun load(): Map<String, ModelTokens> {
        val f = file?.takeIf { it.isFile } ?: return emptyMap()
        val o = runCatching { JSONObject(f.readText()) }.getOrNull()?.optJSONObject("models") ?: return emptyMap()
        return o.keySet().associateWith { k ->
            val e = o.getJSONObject(k)
            ModelTokens(TokenCount.fromJson(e), e.optLong("limit", 0).takeIf { it > 0 }, e.optString("backend"), e.optLong("since"))
        }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            val models = JSONObject()
            _stats.value.toSortedMap().forEach { (k, m) ->
                models.put(k, m.count.toJson().putOpt("limit", m.limit).put("backend", m.backend).put("since", m.since))
            }
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("version", 1).put("models", models).toString(1))
            runCatching { java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }

    companion object { const val FILE = "token_stats.json" }
}

/**
 * Zählt jede Antwort von [inner] über [onUsage]: `usage` des Anbieters, sonst Schätzung ([Tokens.estimate]). Liegt direkt
 * um das eigentliche Backend – bei Ausweichmodellen ([FallbackChat]) wird so das Modell verbucht, das wirklich geantwortet hat.
 */
class TokenCountingChat(private val inner: ChatBackend, private val onUsage: (LlmModel, TokenUsage) -> Unit) : ChatBackend {
    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply =
        inner.complete(model, messages, tools).also { count(model, messages, it) }

    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply =
        inner.ask(model, messages, timeoutMs).also { count(model, messages, it) }

    private fun count(model: LlmModel, messages: List<JSONObject>, reply: ChatReply) {
        val u = reply.usage ?: Tokens.estimate(messages, reply)
        runCatching { onUsage(model, u) }
    }
}
