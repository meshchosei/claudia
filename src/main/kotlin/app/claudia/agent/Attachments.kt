package app.claudia.agent

import app.claudia.i18n.tr
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64

/**
 * Dateien im Chat anhängen (Drag & Drop oder Büroklammer): Text-/Code-/Logdateien werden strukturiert an die Nachricht
 * gehängt, Bilder gehen bei multimodalen Modellen als Bild-Content-Part (`image_url` mit data-URL) mit. Reine
 * Text-Modelle bekommen statt des Bildes einen klaren Hinweis.
 *
 * Im Gespräch steht die Nachricht als Text (`content`) – die Bilder liegen daneben in [IMAGES_FIELD] und werden erst
 * beim Senden in Content-Parts umgesetzt ([wire]); Zusammenfassung und Archiv sehen so nie Base64-Daten.
 */
data class Attachment(val name: String, val path: String, val kind: Kind, val size: Long, val text: String? = null,
                      val mime: String? = null, val base64: String? = null, val truncated: Boolean = false) {
    enum class Kind { TEXT, IMAGE }
    val isImage: Boolean get() = kind == Kind.IMAGE
}

object Attachments {
    const val IMAGES_FIELD = "_images"
    /** Textanhang: höchstens so viele Zeichen (größere Dateien werden gekürzt). */
    const val MAX_TEXT_CHARS = 100_000
    /** Rohdatei höchstens so groß (Text). */
    const val MAX_TEXT_BYTES = 5L * 1024 * 1024
    /** Bild höchstens so groß. */
    const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
    const val MAX_COUNT = 10

    val IMAGE_TYPES = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp", "gif" to "image/gif")
    val TEXT_TYPES = setOf("txt", "md", "markdown", "log", "json", "jsonl", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties", "xml",
        "html", "htm", "css", "csv", "tsv", "kt", "kts", "java", "py", "sh", "bash", "zsh", "fish", "js", "mjs", "ts", "tsx", "jsx", "c", "h",
        "cpp", "hpp", "cc", "rs", "go", "rb", "php", "pl", "lua", "sql", "gradle", "env", "diff", "patch", "service", "desktop", "rst", "tex")
    /** Code-Sprache für den Markdown-Block. */
    private val LANG = mapOf("kt" to "kotlin", "kts" to "kotlin", "py" to "python", "sh" to "bash", "bash" to "bash", "js" to "javascript",
        "ts" to "typescript", "md" to "markdown", "yml" to "yaml", "rs" to "rust", "rb" to "ruby", "htm" to "html")

    /** Datei laden; Fehlertext (übersetzbar) bei nicht unterstützter, zu großer oder unlesbarer Datei. */
    fun load(f: File): Result<Attachment> = runCatching {
        require(f.isFile) { tr("Keine Datei: {0}", f.name) }
        val ext = f.extension.lowercase()
        val size = f.length()
        IMAGE_TYPES[ext]?.let { mime ->
            require(size <= MAX_IMAGE_BYTES) { tr("Bild zu groß (höchstens 8 MB): {0}", f.name) }
            return@runCatching Attachment(f.name, f.absolutePath, Attachment.Kind.IMAGE, size, mime = mime, base64 = Base64.getEncoder().encodeToString(f.readBytes()))
        }
        require(size <= MAX_TEXT_BYTES) { tr("Datei zu groß (höchstens 5 MB): {0}", f.name) }
        val bytes = f.readBytes()
        // Unbekannte Endung: nur annehmen, wenn es nach Text aussieht (keine NUL-Bytes, gültiges UTF-8)
        val looksText = bytes.take(8192).none { it == 0.toByte() }
        require(ext in TEXT_TYPES || (looksText && (ext.isEmpty() || f.name.startsWith(".")))) { tr("Dateityp nicht unterstützt: {0}", f.name) }
        require(looksText) { tr("Keine Textdatei: {0}", f.name) }
        val text = String(bytes, Charsets.UTF_8)
        val cut = text.length > MAX_TEXT_CHARS
        Attachment(f.name, f.absolutePath, Attachment.Kind.TEXT, size, text = if (cut) text.take(MAX_TEXT_CHARS) else text, truncated = cut)
    }

    /** Zeilen einer Textdatei (abschließender Zeilenumbruch zählt nicht als eigene Zeile). */
    fun lineCount(a: Attachment): Int = a.text.orEmpty().trimEnd('\n').lines().size

    /** Nachrichtentext: Eingabe + Textanhänge als markierte Blöcke + Liste der Bilder. */
    fun messageText(prompt: String, list: List<Attachment>): String {
        if (list.isEmpty()) return prompt
        val sb = StringBuilder(prompt.trim())
        list.filter { !it.isImage }.forEach { a ->
            val lang = a.name.substringAfterLast('.', "").lowercase().let { LANG[it] ?: it }
            val lines = lineCount(a)
            sb.append("\n\n--- Anhang: ").append(a.name).append(" (").append(a.path).append(", ").append(lines).append(" Zeilen")
                .append(if (a.truncated) ", gekürzt auf $MAX_TEXT_CHARS Zeichen" else "").append(") ---\n```").append(lang).append('\n')
                .append(a.text.orEmpty().trimEnd()).append("\n```\n--- Ende Anhang: ").append(a.name).append(" ---")
        }
        list.filter { it.isImage }.takeIf { it.isNotEmpty() }?.let { imgs ->
            sb.append("\n\n[Bild-Anhänge: ").append(imgs.joinToString { "${it.name} (${it.path})" }).append(']')
        }
        return sb.toString().trim()
    }

    /** Nutzer-Nachricht fürs Gespräch: Text samt Textanhängen, Bilder als data-URLs in [IMAGES_FIELD]. */
    fun userMessage(prompt: String, list: List<Attachment>): JSONObject {
        val m = JSONObject().put("role", "user").put("content", messageText(prompt, list))
        val imgs = list.filter { it.isImage }
        if (imgs.isNotEmpty()) m.put(IMAGES_FIELD, JSONArray(imgs.map { JSONObject().put("name", it.name).put("url", "data:${it.mime};base64,${it.base64}") }))
        return m
    }

    /** Hinweis an ein Modell ohne Bildverarbeitung. */
    fun noVisionNote(names: List<String>, model: String): String =
        "[Hinweis von CLAUDiA: Angehängte Bilder (${names.joinToString()}) wurden NICHT übertragen – das Modell $model kann keine Bilder " +
            "verarbeiten. Sag dem Nutzer, dass er für Bilder ein multimodales Modell (Vision) wählen soll.]"

    /**
     * Für die Anfrage aufbereiten: Nachrichten mit Bildern werden bei [vision] zu Content-Parts (Text + `image_url`),
     * sonst bekommt der Text einen Hinweis. [IMAGES_FIELD] geht nie an den Server.
     */
    fun wire(messages: List<JSONObject>, vision: Boolean, model: String): List<JSONObject> = messages.map { m ->
        val imgs = m.optJSONArray(IMAGES_FIELD) ?: return@map m
        val copy = JSONObject(m.toString()).apply { remove(IMAGES_FIELD) }
        val text = m.optString("content")
        if (vision) {
            val parts = JSONArray().put(JSONObject().put("type", "text").put("text", text))
            for (i in 0 until imgs.length()) parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", imgs.getJSONObject(i).getString("url"))))
            copy.put("content", parts)
        } else copy.put("content", text + "\n\n" + noVisionNote((0 until imgs.length()).map { imgs.getJSONObject(it).optString("name") }, model))
    }

    /** Dateien aus einem Drop (URIs `file:/…` oder Pfade). */
    fun filesFromDrop(items: List<String>): List<File> = items.mapNotNull { s ->
        runCatching { if (s.startsWith("file:")) File(java.net.URI(s)) else File(s) }.getOrNull()?.takeIf { it.isFile }
    }
}
