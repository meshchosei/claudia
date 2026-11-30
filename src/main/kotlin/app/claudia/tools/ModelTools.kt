package app.claudia.tools

import app.claudia.core.Redact
import app.claudia.llm.ChatBackend
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Rein lesende Werkzeuge über CLAUDiAs eigene Modelle: [ListModels] (Überblick) und [QueryModel] (kurzer Prompt direkt an
 * ein bestimmtes Modell, ohne Werkzeug-Schleife und ohne Ausweichen). Nur lokale und kostenlose Modelle – nie kostenpflichtige.
 */
object ModelTools {
    const val TIMEOUT_MS = 15_000L
    const val MAX_PROMPT = 4000

    fun all(models: () -> List<LlmModel>, active: () -> LlmModel?, llm: () -> ChatBackend, timeoutMs: Long = TIMEOUT_MS): List<Tool> =
        listOf(ListModels(models, active), QueryModel(models, llm, timeoutMs))

    /** Lokale und kostenlose Modelle in Dropdown-Reihenfolge. */
    fun available(models: List<LlmModel>): List<LlmModel> = LlmModel.sortByCapability(models).filter { it.local || it.free }

    fun access(m: LlmModel): String = when { m.local -> "lokal"; m.anonymous -> "anonym (ohne Key)"; else -> "mit Key" }

    /** `model_id` auflösen: exakter Schlüssel `ANBIETER:id`, sonst ID (bei mehreren Anbietern der erste in Dropdown-Reihenfolge, optional [provider]). */
    fun resolve(list: List<LlmModel>, modelId: String, provider: String?): LlmModel? {
        val id = modelId.trim()
        list.firstOrNull { it.key.equals(id, true) }?.let { return it }
        val same = list.filter { it.id.equals(id, true) }
        return provider?.trim()?.takeIf { it.isNotEmpty() }?.let { p -> same.firstOrNull { it.provider.name.equals(p, true) || it.provider.label.equals(p, true) } }
            ?: same.firstOrNull()
    }

    private class ListModels(private val models: () -> List<LlmModel>, private val active: () -> LlmModel?) : Tool {
        override val name = "list_available_models"
        override val description = "Listet alle aktuell in CLAUDiA verfügbaren lokalen und kostenlosen Sprachmodelle: Modell-ID, Anbieter, Zugang " +
            "(lokal / anonym ohne Key / mit Key), Fähigkeiten (Tools, Coding, Reasoning, Vision) und Kontextgröße. Nur lesend. " +
            "Mit query_model lässt sich einem davon direkt ein kurzer Prompt schicken."
        override val parameters = params("capability" to str("Nur Modelle mit dieser Fähigkeit (Tools, Coding, Reasoning, Vision), optional"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null

        override suspend fun run(args: JSONObject): ToolOutput {
            val cap = args.optString("capability").trim()
            val list = available(models()).filter { m -> cap.isEmpty() || m.badges.any { it.equals(cap, true) } }
            if (list.isEmpty()) return ToolOutput(if (cap.isEmpty()) "Keine lokalen oder kostenlosen Modelle verfügbar." else "Kein verfügbares Modell mit „$cap“.")
            val act = active()?.key
            val out = StringBuilder("${list.size} verfügbare Modelle (lokal und kostenlos)" + (active()?.let { ", aktiv: ${it.key}" } ?: "") + ":\n")
            list.groupBy { it.tier }.forEach { (tier, ms) ->
                out.append("\n").append(tier.title).append("\n")
                ms.forEach { m ->
                    out.append("- ").append(m.id).append(if (m.key == act) "  [aktiv]" else "")
                        .append(" | ").append(m.provider.label).append(" (").append(m.provider.name).append(")")
                        .append(" | ").append(access(m))
                        .append(" | ").append(m.badges.joinToString(", ").ifEmpty { "–" })
                        .append(if (!m.tools && !m.local) " | ohne Tool-Calling" else "")
                        .append("\n")
                }
            }
            out.append("\nmodel_id für query_model: die ID; bei gleicher ID mehrerer Anbieter „ANBIETER:id“ (z. B. ${list.first().key}).")
            return ToolOutput(clip(out.toString()))
        }
    }

    private class QueryModel(private val models: () -> List<LlmModel>, private val llm: () -> ChatBackend, private val timeoutMs: Long) : Tool {
        override val name = "query_model"
        override val description = "Schickt einen kurzen Prompt direkt an ein bestimmtes verfügbares Modell (lokal oder kostenlos) und liefert dessen " +
            "Antwort – ohne Werkzeuge, ohne Ausweichen auf andere Modelle, Timeout ${TIMEOUT_MS / 1000} s. Bei Fehlern kommt der Status zurück " +
            "(z. B. HTTP 429 Rate-Limit, nicht erreichbar, Zeitüberschreitung). Für Vergleiche oder eine zweite Meinung. Erst list_available_models nutzen."
        override val parameters = params("model_id" to str("Modell-ID aus list_available_models (oder ANBIETER:id)"),
            "prompt" to str("Kurzer, in sich verständlicher Prompt (höchstens $MAX_PROMPT Zeichen)"),
            "provider" to str("Anbieter, falls dieselbe ID bei mehreren vorkommt (optional)"), required = listOf("model_id", "prompt"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null

        override suspend fun run(args: JSONObject): ToolOutput {
            val all = available(models())
            val m = resolve(all, args.optString("model_id"), args.optString("provider"))
                ?: return ToolOutput("Modell „${args.optString("model_id")}“ ist nicht verfügbar (nur lokale und kostenlose; siehe list_available_models).", isError = true)
            val prompt = Redact.text(args.optString("prompt").trim())
            if (prompt.isEmpty()) return ToolOutput("prompt fehlt", isError = true)
            if (prompt.length > MAX_PROMPT) return ToolOutput("prompt zu lang (${prompt.length} Zeichen, höchstens $MAX_PROMPT)", isError = true)
            val who = "${m.id} (${m.provider.label}, ${access(m)})"
            val start = System.currentTimeMillis()
            return try {
                val reply = withTimeout(timeoutMs + 1000) { llm().ask(m, listOf(JSONObject().put("role", "user").put("content", prompt)), timeoutMs) }
                val s = "%.1f".format(java.util.Locale.US, (System.currentTimeMillis() - start) / 1000.0)
                val text = reply.content?.trim().orEmpty()
                if (text.isEmpty()) ToolOutput("Antwort von $who nach $s s: (leer)") else ToolOutput(clip("Antwort von $who nach $s s:\n$text", 12_000))
            } catch (e: TimeoutCancellationException) {
                ToolOutput("$who: Zeitüberschreitung nach ${timeoutMs / 1000} s", isError = true)
            } catch (e: LlmException) {
                val status = when {
                    e.status == 429 -> "HTTP 429 (Rate-Limit)"
                    e.status != null -> "HTTP ${e.status}"
                    e.message?.contains("nicht erreichbar") == true -> "nicht erreichbar (oder Zeitüberschreitung nach ${timeoutMs / 1000} s)"
                    else -> "Fehler"
                }
                ToolOutput("$who: $status – ${e.message}", isError = true)
            }
        }
    }
}
