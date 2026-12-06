package app.claudia.tools

import app.claudia.i18n.tr
import org.json.JSONArray
import org.json.JSONObject

/**
 * Freigabe-Anfrage an den Menschen (Dialog in der Oberfläche).
 * [grants] = Freigabe-Schlüssel, die der Nutzer „für diese Aufgabe“ erteilen kann (leer = nur einzeln erlaubbar).
 * Sind alle Schlüssel bereits erteilt, läuft der Aufruf bis zum Ende der Aufgabe ohne Rückfrage. Kritische Anfragen nie.
 */
data class ConfirmRequest(val tool: String, val summary: String, val detail: String = "", val critical: Boolean = false,
    val grants: Set<String> = emptySet()) {
    val grantable: Boolean get() = !critical && grants.isNotEmpty()
    /** Lesbare Beschreibung der Aufgaben-Freigabe, z. B. „Befehle: cd, python3“. */
    fun grantLabel(): String = grants.groupBy({ it.substringBefore(':') }, { it.substringAfter(':') }).entries.joinToString(" · ") { (k, v) ->
        when (k) { "run_shell" -> tr("Befehle: {0}", v.joinToString()); "mcp_call" -> tr("MCP: {0}", v.joinToString()); "write" -> tr("Dateien in: {0}", v.joinToString()); else -> "$k ${v.joinToString()}".trim() }
    }
}

/** Fragt den Nutzer; true = erlaubt. */
fun interface ConfirmationGate { suspend fun confirm(req: ConfirmRequest): Boolean }

/** Ergebnis eines Werkzeugs. [changedFile] = geänderte Datei (für Verlauf/Git-Aktualisierung). */
data class ToolOutput(val text: String, val isError: Boolean = false, val changedFile: String? = null)

/**
 * Ein Werkzeug für den Agenten. [confirmation] liefert für die konkreten Argumente eine Freigabe-Anfrage
 * (null = ohne Rückfrage erlaubt) bzw. wirft [Forbidden] für gesperrte Aktionen.
 */
interface Tool {
    val name: String
    val description: String
    val parameters: JSONObject
    fun confirmation(args: JSONObject): ConfirmRequest?
    suspend fun run(args: JSONObject): ToolOutput

    fun schema(): JSONObject = JSONObject().put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", description).put("parameters", parameters))
}

class Forbidden(msg: String) : Exception(msg)

fun params(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject =
    JSONObject().put("type", "object").put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        .put("required", JSONArray(required))

fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
fun obj(desc: String) =JSONObject().put("type", "object").put("description", desc)

class ToolRegistry(tools: List<Tool>) {
    private val byName = LinkedHashMap<String, Tool>().apply { tools.forEach { put(it.name, it) } }
    val all: List<Tool> get() = byName.values.toList()
    operator fun get(name: String): Tool? = byName[name]
    fun schemas(): JSONArray = JSONArray(byName.values.map { it.schema() })
}

/** Lange Ausgaben kürzen (Kontextfenster lokaler Modelle). */
fun clip(s: String, max: Int = 20_000): String = if (s.length <= max) s else s.take(max) + "\n… (${s.length - max} Zeichen gekürzt)"
