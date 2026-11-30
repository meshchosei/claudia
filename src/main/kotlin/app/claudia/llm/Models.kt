package app.claudia.llm

/**
 * Woher ein Modell kommt – bestimmt Endpunkt und Authentifizierung. Lokal und OpenRouter sind fest, alle weiteren
 * Anbieter kommen aus dem Free-LLM-Katalog (`providers.json`) bzw. als eigener Endpunkt des Nutzers.
 * [name] ist Teil des Modell-Schlüssels (`NAME:modell`) und für Katalog-Anbieter der Slug (z. B. `groq`).
 */
data class Provider(val name: String, val label: String, val baseUrl: String, val local: Boolean = false,
                    /** Gesetzt bei lokalen CLI-Programmen ([CliBackends]); [baseUrl] ist dann der Programmpfad. */
                    val cli: CliSpec? = null) {
    companion object {
        val OLLAMA = Provider("OLLAMA", "Ollama (lokal)", "http://127.0.0.1:11434/v1", local = true)
        val LMSTUDIO = Provider("LMSTUDIO", "LM Studio (lokal)", "http://127.0.0.1:1234/v1", local = true)
        val OPENROUTER = Provider("OPENROUTER", "OpenRouter", "https://openrouter.ai/api/v1")
        /** Lokales freellmapi-Gateway (Router über viele kostenlose Anbieter) – nur bei eingeschaltetem Schalter abgefragt. */
        val FREELLMAPI = Provider("FREELLMAPI", "FreeLLMAPI (lokal :3001)", "http://127.0.0.1:3001/v1", local = true)
    }
}

/** Gruppen im Modell-Dropdown – in dieser Reihenfolge. */
enum class Tier(val title: String) {
    LOCAL("LOKAL"),
    /** Lokale CLI-Programme ([CliBackends]); im Dropdown je Programm eine eigene Gruppe mit dessen Namen. */
    CLI("CLI-PROGRAMME"),
    /** Lokales freellmapi-Gateway auf :3001. */
    GATEWAY("LOKALES GATEWAY · FREELLMAPI"),
    KEY_TOOLS("KOSTENLOS MIT KEY · TOOLS & CODING"),
    ANONYMOUS("ANONYM · OHNE ANMELDUNG"),
    FREE_OTHER("WEITERE KOSTENLOSE"),
    PAID("OPENROUTER · STANDARD (kostenpflichtig)"),
}

data class LlmModel(
    val provider: Provider,
    val id: String,
    val name: String = id,
    /** Kostenlos (lokal, OpenRouter `:free`, Free-Tier eines Katalog-Anbieters). */
    val free: Boolean = provider != Provider.OPENROUTER,
    /** Unterstützt Tool-Calling (bei lokalen Modellen unbekannt → true angenommen). */
    val tools: Boolean = true,
    val contextLength: Int? = null,
    /** Ohne Anmeldung und ohne Key nutzbar. */
    val anonymous: Boolean = false,
    val reasoning: Boolean = false,
    val vision: Boolean = false,
    /** Vom Katalog empfohlen („Best Free Models“). */
    val preferred: Boolean = false,
) {
    /** Eindeutiger Schlüssel für Einstellungen, z. B. `OLLAMA:qwen2.5-coder:7b`. */
    val key: String get() = "${provider.name}:$id"
    val local: Boolean get() = provider.local
    val coder: Boolean get() = CODER.containsMatchIn(id)
    /** Läuft über ein lokales CLI-Programm (Werkzeuge führt das Programm selbst aus). */
    val cli: Boolean get() = provider.cli != null

    val tier: Tier get() = when {
        provider == Provider.FREELLMAPI -> Tier.GATEWAY
        local -> Tier.LOCAL
        cli -> Tier.CLI
        !free -> Tier.PAID
        anonymous -> Tier.ANONYMOUS
        tools -> Tier.KEY_TOOLS
        else -> Tier.FREE_OTHER
    }

    /** Kennzeichen für das Dropdown: Tools, Coding, Reasoning, Vision, Kontext (z. B. `128K`, `1M`). */
    val badges: List<String> get() = listOfNotNull(
        "CLI-Tools".takeIf { cli }, "Tools".takeIf { tools && !local && !cli }, "Coding".takeIf { coder }, "Reasoning".takeIf { reasoning }, "Vision".takeIf { vision },
        contextLength?.let { contextLabel(it) })

    companion object {
        val CODER = Regex("""(?i)coder|codestral|deepseek-?coder|codellama|starcoder|qwen.*code|devstral|code|laguna""")
        private val REASONING = Regex("""(?i)(^|[/:_-])(r1|o\d)([/:_-]|$)|reason|think|gpt-oss|qwq|deepseek-v[34]|kimi|magistral|qwen3""")
        private val VISION = Regex("""(?i)(^|[-_/.])vl([-_/.:]|$)|vision|omni|pixtral|llama-4|gemini|gemma-?[34]""")

        fun guessReasoning(id: String) = REASONING.containsMatchIn(id)
        fun guessVision(id: String) = VISION.containsMatchIn(id)

        /** 131072 → `128K`, 1048576 → `1M`. */
        fun contextLabel(n: Int): String = when {
            n >= 1_000_000 -> "${Math.round(n / 1_048_576.0).coerceAtLeast(1)}M"
            n >= 1000 && n % 1000 == 0 -> "${n / 1000}K"      // dezimale Angaben (32000 → 32K, 262000 → 262K)
            n >= 1000 -> "${Math.round(n / 1024.0)}K"
            else -> n.toString()
        }

        /**
         * Übersichtliche Reihenfolge: Gruppen nach [Tier]; innerhalb der Cloud-Gruppen Werkzeug-fähige vor anderen, Coder zuerst,
         * dann größerer Kontext. Lokale und kostenpflichtige Modelle behalten ihre Reihenfolge.
         */
        fun sortByCapability(models: List<LlmModel>): List<LlmModel> = models.withIndex().sortedWith(
            compareBy<IndexedValue<LlmModel>> { it.value.tier.ordinal }
                .thenByDescending { it.value.ranked && it.value.tools }
                .thenByDescending { it.value.ranked && it.value.preferred }
                .thenByDescending { it.value.ranked && it.value.coder }
                .thenByDescending { if (it.value.ranked) it.value.contextLength ?: 0 else 0 }
                .thenBy { it.index }
        ).map { it.value }

        private val LlmModel.ranked: Boolean get() = tier != Tier.LOCAL && tier != Tier.PAID && tier != Tier.CLI && tier != Tier.GATEWAY
    }
}
