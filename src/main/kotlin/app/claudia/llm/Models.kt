package app.claudia.llm

/** Woher ein Modell kommt – bestimmt Endpunkt und Authentifizierung. */
enum class Provider(val label: String, val baseUrl: String) {
    OLLAMA("Ollama (lokal)", "http://127.0.0.1:11434/v1"),
    LMSTUDIO("LM Studio (lokal)", "http://127.0.0.1:1234/v1"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1"),
}

data class LlmModel(
    val provider: Provider,
    val id: String,
    val name: String = id,
    /** Kostenlos (lokal oder OpenRouter `:free`). */
    val free: Boolean = provider != Provider.OPENROUTER,
    /** Unterstützt Tool-Calling (bei lokalen Modellen unbekannt → true angenommen). */
    val tools: Boolean = true,
    val contextLength: Int? = null,
) {
    /** Eindeutiger Schlüssel für Einstellungen, z. B. `OLLAMA:qwen2.5-coder:7b`. */
    val key: String get() = "${provider.name}:$id"
    val local: Boolean get() = provider != Provider.OPENROUTER
    val coder: Boolean get() = CODER.containsMatchIn(id)

    companion object {
        val CODER = Regex("""(?i)coder|codestral|deepseek-?coder|codellama|starcoder|qwen.*code|devstral|code""")
    }
}
