package app.claudia.agent

import app.claudia.core.Redact
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.int
import app.claudia.tools.params
import app.claudia.tools.str
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Stufe 3 des Gedächtnisses: abgeschlossene Sitzungen als JSON-Lines-Dateien unter `~/.local/share/claudia/history/`
 * (eine Datei je Sitzung, Rechte 0600, Geheimnisse bereinigt). [search] durchsucht sie gezielt nach Stichwörtern –
 * so muss der alte Verlauf nicht dauerhaft im Kontext mitlaufen.
 */
class SessionArchive(val dir: File, private val now: () -> Long = System::currentTimeMillis, private val maxFiles: Int = 500) {
    data class Hit(val file: String, val timeMs: Long, val workspace: String, val role: String, val snippet: String, val score: Int)

    /**
     * Sitzung ablegen (nur Nutzer-/Assistenten-Text und Werkzeug-Einzeiler). Leere Sitzungen werden übersprungen.
     * Liefert die Datei oder null.
     */
    @Synchronized fun save(conversation: List<JSONObject>, workspace: String): File? {
        val lines = conversation.mapNotNull { m ->
            val role = m.optString("role")
            val text = when (role) {
                "user", "assistant" -> m.optString("content").trim()
                "tool" -> "[${m.optString("name")}] " + ContextWindow.oneLiner(m.optString("content"))
                else -> ""
            }
            if (text.isBlank()) null else JSONObject().put("role", role).put("text", Redact.text(text).take(8000))
        }
        if (lines.none { it.getString("role") == "user" }) return null
        dir.mkdirs()
        runCatching { java.nio.file.Files.setPosixFilePermissions(dir.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
        val t = now()
        val name = FILE_TIME.format(Instant.ofEpochMilli(t)) + "-" + java.util.UUID.randomUUID().toString().take(6) + ".jsonl"
        val f = File(dir, name)
        val head = JSONObject().put("session", name.removeSuffix(".jsonl")).put("time_ms", t).put("workspace", workspace)
        f.writeText((listOf(head) + lines).joinToString("\n") { it.toString() } + "\n")
        runCatching { java.nio.file.Files.setPosixFilePermissions(f.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
        prune()
        return f
    }

    private fun prune() {
        val files = sessions()
        if (files.size > maxFiles) files.take(files.size - maxFiles).forEach { it.delete() }
    }

    /** Sitzungsdateien, älteste zuerst. */
    fun sessions(): List<File> = (dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") } ?: emptyArray()).sortedBy { it.name }

    /** Stichwortsuche (alle Wörter, Groß-/Kleinschreibung egal); beste und neueste Treffer zuerst. */
    fun search(query: String, limit: Int = 8): List<Hit> {
        val terms = query.lowercase().split(Regex("\\s+")).map { it.trim() }.filter { it.length >= 2 }
        if (terms.isEmpty()) return emptyList()
        val hits = mutableListOf<Hit>()
        for (f in sessions()) {
            val rows = runCatching { f.readLines().filter { it.isNotBlank() }.map { JSONObject(it) } }.getOrNull() ?: continue
            val head = rows.firstOrNull() ?: continue
            val ws = head.optString("workspace"); val t = head.optLong("time_ms")
            rows.drop(1).forEach { r ->
                val text = r.optString("text"); val low = text.lowercase()
                val score = terms.count { it in low }
                if (score > 0) hits += Hit(f.name.removeSuffix(".jsonl"), t, ws, r.optString("role"), snippet(text, terms), score)
            }
        }
        return hits.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.timeMs }).take(limit)
    }

    private fun snippet(text: String, terms: List<String>, width: Int = 220): String {
        val one = text.replace(Regex("\\s+"), " ")
        val i = terms.map { one.lowercase().indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
        val from = (i - 60).coerceAtLeast(0)
        return (if (from > 0) "…" else "") + one.substring(from, minOf(one.length, from + width)) + if (from + width < one.length) "…" else ""
    }

    /** `search_history(query)` – nur lesend, ohne Rückfrage. */
    inner class SearchTool : Tool {
        override val name = "search_history"
        override val description = "Durchsucht frühere, abgeschlossene CLAUDiA-Sitzungen (lokales Archiv) nach Stichwörtern – z. B. um nachzuschlagen, " +
            "was in einem alten Gespräch entschieden, gebaut oder herausgefunden wurde. Nur lesend."
        override val parameters = params("query" to str("Stichwörter (alle müssen nicht vorkommen; mehr Treffer = besser)"),
            "limit" to int("Höchstzahl Treffer (Standard 8, höchstens 20)"), required = listOf("query"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null
        override suspend fun run(args: JSONObject): ToolOutput {
            val q = args.optString("query").trim()
            if (q.isEmpty()) return ToolOutput("query fehlt", isError = true)
            val hits = search(q, args.optInt("limit", 8).coerceIn(1, 20))
            if (hits.isEmpty()) return ToolOutput("Keine Treffer für „$q“ in ${sessions().size} archivierten Sitzungen.")
            return ToolOutput("${hits.size} Treffer für „$q“:\n" + hits.joinToString("\n") { h ->
                "- ${SHOW_TIME.format(Instant.ofEpochMilli(h.timeMs))} · ${h.workspace} · ${if (h.role == "user") "Nutzer" else if (h.role == "tool") "Werkzeug" else "CLAUDiA"}: ${h.snippet}"
            })
        }
    }

    companion object {
        fun defaultDir() = File(System.getProperty("user.home"), ".local/share/claudia/history")
        private val FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault())
        private val SHOW_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    }
}
