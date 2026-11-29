package app.claudia.llm

import app.claudia.core.Http
import org.json.JSONObject
import java.io.File

/**
 * Findet automatisch nutzbare Modelle – ohne Einstellungen:
 *  1. lokal: Ollama (`/api/tags`, Port 11434) und LM Studio (`/v1/models`, Port 1234)
 *  2. OpenRouter: Key aus `OPENROUTER_API_KEY`, `~/.config/claudia`, `~/.bashrc`/`~/.profile`/`~/.zshrc`;
 *     dann `/models` → alle kostenlosen (`:free` bzw. Preis 0) plus eine kleine Auswahl Standard-Modelle.
 * [pickDefault] wählt: zuletzt genutztes (falls noch da) → lokales Coder-Modell → lokales → freies Coder-Modell → frei.
 */
class LlmDiscovery(private val http: Http, private val home: File = File(System.getProperty("user.home")), private val env: Map<String, String> = System.getenv()) {

    data class Result(val models: List<LlmModel>, val openRouterKey: String?, val notes: List<String>)

    fun discover(configKey: String? = null): Result {
        val notes = mutableListOf<String>()
        val models = mutableListOf<LlmModel>()
        ollama()?.let { models += it; notes += "Ollama: ${it.size} Modell(e)" } ?: notes.add("Ollama nicht erreichbar")
        lmStudio()?.let { models += it; notes += "LM Studio: ${it.size} Modell(e)" } ?: notes.add("LM Studio nicht erreichbar")
        val key = openRouterKey(configKey)
        if (key != null) {
            openRouter(key)?.let { models += it; notes += "OpenRouter: ${it.count { m -> m.free }} kostenlose + ${it.count { m -> !m.free }} Standard-Modelle" }
                ?: notes.add("OpenRouter nicht erreichbar")
        } else notes += "Kein OPENROUTER_API_KEY gefunden"
        return Result(models, key, notes)
    }

    fun ollama(): List<LlmModel>? {
        val r = http.get("http://127.0.0.1:11434/api/tags")?.takeIf { it.status == 200 } ?: return null
        return runCatching {
            val a = JSONObject(r.body).optJSONArray("models") ?: return null
            (0 until a.length()).map { a.getJSONObject(it).getString("name") }.map { LlmModel(Provider.OLLAMA, it) }
        }.getOrNull()
    }

    fun lmStudio(): List<LlmModel>? {
        val r = http.get("http://127.0.0.1:1234/v1/models")?.takeIf { it.status == 200 } ?: return null
        return runCatching {
            val a = JSONObject(r.body).optJSONArray("data") ?: return null
            (0 until a.length()).map { a.getJSONObject(it).getString("id") }
                .filterNot { it.contains("embed", true) }.map { LlmModel(Provider.LMSTUDIO, it) }
        }.getOrNull()
    }

    /** Key-Suche: Umgebung → Konfiguration → Shell-Startdateien (`export OPENROUTER_API_KEY=…`). */
    fun openRouterKey(configKey: String? = null): String? {
        val rcFiles = listOf(".bashrc", ".profile", ".bash_profile", ".zshrc").mapNotNull { f -> runCatching { File(home, f).readText() }.getOrNull() }
        return env["OPENROUTER_API_KEY"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: configKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: rcFiles.firstNotNullOfOrNull(::keyFromShellRc)
            // z. B. Claude Code über OpenRouter: ANTHROPIC_AUTH_TOKEN=sk-or-v1-… (Umgebung oder Alias in ~/.bashrc)
            ?: env["ANTHROPIC_AUTH_TOKEN"]?.let(::openRouterToken)
            ?: rcFiles.firstNotNullOfOrNull(::openRouterToken)
    }

    fun openRouter(key: String): List<LlmModel>? {
        val r = http.get("https://openrouter.ai/api/v1/models", mapOf("Authorization" to "Bearer $key"), timeoutMs = 8000)?.takeIf { it.status == 200 } ?: return null
        return runCatching { parseOpenRouter(r.body) }.getOrNull()
    }

    companion object {
        private val EXPORT = Regex("""^\s*(?:export\s+)?OPENROUTER_API_KEY\s*=\s*(['"]?)([^'"\s#]+)\1""", RegexOption.MULTILINE)

        /** Letzte Zuweisung gewinnt (wie in der Shell); auskommentierte Zeilen zählen nicht. */
        fun keyFromShellRc(text: String): String? = EXPORT.findAll(text).lastOrNull()?.groupValues?.get(2)?.takeIf { !it.startsWith("$") }

        /** OpenRouter-Schlüsselformat: `sk-or-v1-` + 64 Hex-Zeichen. */
        private val OR_TOKEN = Regex("""sk-or-v1-[0-9a-f]{64}(?![0-9a-zA-Z])""")

        /**
         * Irgendein OpenRouter-Schlüssel im Text (z. B. `alias claude-or="ANTHROPIC_AUTH_TOKEN=sk-or-v1-… claude"`),
         * auskommentierte Zeilen zählen nicht. Auch bei verdoppeltem Präfix (`sk-or-v1-sk-or-v1-…`) wird das gültige
         * Stück gefunden.
         */
        fun openRouterToken(text: String): String? = text.lines().filterNot { it.trimStart().startsWith("#") }
            .flatMap { l -> OR_TOKEN.findAll(l).map { it.value } }.lastOrNull()

        /** Bekannte Standard-Modelle (Präfixe), die zusätzlich zu den kostenlosen angeboten werden. */
        val STANDARD = listOf("anthropic/claude-sonnet", "anthropic/claude-3.5-sonnet", "openai/gpt-4o-mini", "openai/gpt-4.1-mini",
            "google/gemini-2.5-flash", "google/gemini-2.0-flash", "deepseek/deepseek-chat", "qwen/qwen-2.5-coder-32b-instruct", "mistralai/codestral")

        fun parseOpenRouter(body: String): List<LlmModel> {
            val a = JSONObject(body).getJSONArray("data")
            val all = (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                val pr = o.optJSONObject("pricing")
                val free = o.getString("id").endsWith(":free") || (pr != null && pr.optString("prompt") == "0" && pr.optString("completion") == "0")
                val sp = o.optJSONArray("supported_parameters")
                // Tool-Calling nur, wenn OpenRouter es ausdrücklich meldet (`supported_parameters` enthält "tools")
                val tools = sp != null && (0 until sp.length()).any { sp.optString(it) == "tools" }
                LlmModel(Provider.OPENROUTER, o.getString("id"), o.optString("name", o.getString("id")), free = free, tools = tools,
                    contextLength = o.optInt("context_length", 0).takeIf { it > 0 })
            }
            val free = all.filter { it.free }.sortedWith(compareByDescending<LlmModel> { it.tools }.thenByDescending { it.coder }.thenBy { it.id })
            val std = STANDARD.mapNotNull { pre -> all.filter { !it.free && it.id.startsWith(pre) }.minByOrNull { it.id.length } }.distinct()
            return free + std
        }

        /** Vorauswahl ohne Einstellung. */
        fun pickDefault(models: List<LlmModel>, lastKey: String?): LlmModel? =
            models.firstOrNull { it.key == lastKey }
                ?: models.firstOrNull { it.local && it.coder }
                ?: models.firstOrNull { it.local }
                ?: models.firstOrNull { it.free && it.tools && it.coder }
                ?: models.firstOrNull { it.free && it.tools }
                ?: models.firstOrNull()
    }
}
