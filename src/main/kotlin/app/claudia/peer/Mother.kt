package app.claudia.peer

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException

/** Rolle einer CLAUDiA-Instanz: genau eine GUI ist Mutter (Admin), weitere GUIs sind Schwestern, Headless-Instanzen Klone. */
enum class Role { MOTHER, SISTER, CLONE }

/**
 * Die eine Mutter je Rechner: exklusive Datei-Sperre auf `~/.local/state/claudia/mother.lock` (Inhalt: ID, PID, Port, seit).
 * Das Betriebssystem gibt die Sperre auch bei einem Absturz frei – eine liegengebliebene Datei ohne Sperre gilt nicht.
 * Schwestern übernehmen die Rolle nur ausdrücklich (Übergabe) – nie von selbst.
 */
class MotherLock(val file: File) {
    data class Info(val id: String, val pid: Long, val port: Int, val sinceMs: Long) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("pid", pid).put("port", port).put("since_ms", sinceMs)

        companion object {
            fun parse(text: String): Info? = runCatching {
                JSONObject(text).let { Info(it.getString("id"), it.getLong("pid"), it.optInt("port"), it.optLong("since_ms")) }
            }.getOrNull()
        }
    }

    @Volatile private var channel: FileChannel? = null
    @Volatile private var lock: FileLock? = null
    @Volatile private var own: Info? = null
    val held: Boolean get() = lock != null

    /** Sperre holen (true = diese Instanz ist Mutter). Hält schon jemand sie (anderer Prozess oder andere Instanz hier) → false. */
    @Synchronized fun tryAcquire(info: Info): Boolean {
        if (lock != null) { write(info); return true }
        file.parentFile?.mkdirs()
        val ch = runCatching { RandomAccessFile(file, "rw").channel }.getOrNull() ?: return false
        val l = try { ch.tryLock() } catch (_: OverlappingFileLockException) { null } catch (_: java.io.IOException) { null }
        if (l == null) { ch.close(); return false }
        channel = ch; lock = l
        write(info)
        return true
    }

    /** Port/ID nachtragen (Server läuft). */
    @Synchronized fun update(info: Info) { if (lock != null) write(info) }

    private fun write(info: Info) {
        own = info
        val ch = channel ?: return
        val b = info.toJson().toString().toByteArray()
        ch.truncate(0); ch.write(java.nio.ByteBuffer.wrap(b), 0); ch.force(false)
    }

    /** Rolle abgeben: Inhalt leeren, Datei löschen, Sperre lösen. */
    @Synchronized fun release() {
        val l = lock ?: return
        runCatching { channel?.truncate(0) }
        runCatching { file.delete() }
        runCatching { l.release() }; runCatching { channel?.close() }
        lock = null; channel = null; own = null
    }

    /** Aktuelle Mutter auf diesem Rechner (null = keine; eine Datei ohne gehaltene Sperre zählt nicht). */
    fun holder(): Info? {
        own?.let { if (lock != null) return it }
        if (!file.isFile) return null
        val ch = runCatching { RandomAccessFile(file, "r").channel }.getOrNull() ?: return null
        val heldElsewhere = ch.use {
            try { val probe = it.tryLock(0, Long.MAX_VALUE, true); if (probe != null) { probe.release(); false } else true }
            catch (_: OverlappingFileLockException) { true }                                // andere Instanz in diesem Prozess
            catch (_: java.io.IOException) { true }
        }
        return if (heldElsewhere) runCatching { Info.parse(file.readText()) }.getOrNull() else null   // ohne Sperre: veraltet
    }

    companion object {
        fun defaultFile(): File = File(System.getProperty("user.home"), ".local/state/claudia/mother.lock")
    }
}
