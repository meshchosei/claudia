package app.claudia.core

import app.claudia.channel.IncomingMessage
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant

/**
 * Ablauf- & Notfall-Bereinigung für Klon- und Headless-Instanzen. Ohne `clone.expires.at` bzw. `clone.wipe.pin` in
 * `config.properties` ist sie vollständig aus. Die Oberfläche löst sie nie aus (siehe `Claudia`).
 *
 * Hier liegen die Regeln (Ablaufzeit, Fernbefehl) und das Löschen selbst; das Anhalten der Instanz übernimmt `Claudia`.
 * Grenzen: Auf SSDs und Copy-on-Write-Dateisystemen garantiert Überschreiben nicht, dass alte Blöcke verschwinden.
 */
class SelfWipeService(private val config: Config, private val now: () -> Long = System::currentTimeMillis) {

    /** Sicherheits-Code für den Fernbefehl; null = nicht gesetzt oder zu kurz. */
    fun pin(): String? = config[PIN_KEY]?.trim()?.takeIf { it.length >= MIN_PIN }

    /**
     * Ablaufzeitpunkt in Epoch-Millisekunden; null = keiner oder ungültig. Eine Laufzeit in Stunden wird beim ersten
     * Lesen als fester Zeitpunkt zurückgeschrieben, damit ein Neustart sie nicht verlängert.
     */
    fun expiresAt(): Long? {
        val raw = config[EXPIRES_KEY]?.trim().orEmpty()
        relativeMs(raw)?.let { ms ->
            val at = now() + ms
            config[EXPIRES_KEY] = Instant.ofEpochMilli(at).toString()
            return at
        }
        return instant(raw)
    }

    fun due(): Boolean = expiresAt()?.let { now() >= it } == true

    /** Gesetzte, aber unbrauchbare Werte – damit niemand sich auf eine abgeschaltete Funktion verlässt. */
    fun problems(): List<String> = listOfNotNull(
        config[EXPIRES_KEY]?.trim()?.takeIf { it.isNotEmpty() && !unlimited(it) && relativeMs(it) == null && instant(it) == null }
            ?.let { "$EXPIRES_KEY ungültig – keine Ablauf-Bereinigung (${CloneExpiryParser.FORMATS})" },
        config[PIN_KEY]?.trim()?.takeIf { it.isNotEmpty() && it.length < MIN_PIN }
            ?.let { "$PIN_KEY hat weniger als $MIN_PIN Zeichen – kein Fernbefehl" },
    )

    enum class Command { NONE, ACCEPTED, REFUSED }

    private val failures = mutableMapOf<String, Pair<Int, Long>>()

    /**
     * Ist die Nachricht ein Bereinigungs-Befehl? [permitted] = Absender laut Kanal-Einstellungen freigegeben.
     * Ohne PIN ist jede Nachricht [Command.NONE]. Ein [Command.REFUSED] darf nirgends weitergereicht werden.
     */
    @Synchronized fun command(m: IncomingMessage, permitted: Boolean): Command {
        val pin = pin() ?: return Command.NONE
        // E-Mail: der Befehl darf der ganze Text oder der ganze Betreff sein
        val lines = listOfNotNull(m.text, m.metadata["body"], m.metadata["subject"]).map { it.trim() }
        val attempts = lines.filter { it == COMMAND || (it.startsWith(COMMAND) && it[COMMAND.length].isWhitespace()) }
        if (attempts.isEmpty()) return Command.NONE
        val who = "${m.channel}:${m.sender}"
        val (count, since) = failures[who] ?: (0 to 0L)
        val locked = count >= MAX_FAILURES && now() - since < LOCK_MS
        val expected = "$COMMAND $pin".toByteArray()
        if (permitted && !locked && attempts.any { MessageDigest.isEqual(it.toByteArray(), expected) }) return Command.ACCEPTED
        if (!locked) {
            if (failures.size >= 1000) failures.clear()
            failures[who] = (if (count >= MAX_FAILURES) 1 else count + 1) to now()
        }
        return Command.REFUSED
    }

    data class Report(val wiped: Int, val failed: List<File>) {
        operator fun plus(o: Report) = Report(wiped + o.wiped, (failed + o.failed).distinct())
    }

    companion object {
        const val EXPIRES_KEY = "clone.expires.at"
        const val PIN_KEY = "clone.wipe.pin"
        const val MIN_PIN = 8
        const val COMMAND = "/wipe"
        /** Merker ohne Inhalt außer dem Zeitpunkt: eine bereinigte Instanz startet nicht wieder. */
        const val MARKER = "wiped"
        private const val MAX_FAILURES = 5
        private const val LOCK_MS = 15 * 60_000L
        /** Leer oder „never“ (auch „unbegrenzt“/„none“/„0“) = kein Ablauf – siehe [CloneExpiryParser]. */
        fun unlimited(raw: String): Boolean = CloneExpiryParser.unlimited(raw)

        /**
         * Zeitpunkt zu einer Eingabe nach [CloneExpiryParser]: reine Zahl = Stunden (`72`), Zahl mit Einheit (`72h`, `3d`,
         * `1w`, `30m`), Datum/Uhrzeit (`2030-01-31 18:30`) oder ISO-8601. null = unbrauchbar oder unbegrenzt (dann [unlimited] prüfen).
         */
        fun expiryOf(raw: String, now: Long): Long? = CloneExpiryParser.expiresAt(raw, now)?.takeIf { it > 0 }

        /** Dauer in Millisekunden zu `72`, `72h`, `3d`, `1w`, `30m`; null = keine Dauer. */
        fun relativeMs(raw: String): Long? = CloneExpiryParser.relativeMs(raw)

        private fun instant(raw: String): Long? = CloneExpiryParser.instant(raw)

        fun marker(configDir: File) = File(configDir, MARKER)
        fun wiped(configDir: File): Boolean = marker(configDir).isFile

        fun mark(configDir: File, at: Long = System.currentTimeMillis()) {
            runCatching { configDir.mkdirs(); marker(configDir).writeText(Instant.ofEpochMilli(at).toString() + "\n") }
        }

        /** Nie als Ganzes löschen: Wurzelverzeichnis, das Home und alles darüber. */
        fun safeRoot(dir: File, home: File = File(System.getProperty("user.home"))): Boolean {
            val d = dir.canonicalFile
            return d.parentFile != null && !home.canonicalFile.toPath().startsWith(d.toPath())
        }

        /** Inhalte der Datenordner überschreiben und löschen; symbolischen Links darin wird nie gefolgt. */
        fun wipeData(roots: List<File>, home: File = File(System.getProperty("user.home"))): Report =
            roots.map { it.canonicalFile }.distinct().fold(Report(0, emptyList())) { sum, root ->
                if (!root.isDirectory) sum
                else if (!safeRoot(root, home)) sum + Report(0, listOf(root))
                else root.listFiles().orEmpty().filter { it.name != MARKER }.fold(sum) { acc, f -> acc + wipe(f) }
            }

        /** Datei oder Ordner überschreiben und löschen. */
        fun wipe(file: File): Report {
            val path = file.toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                val inner = file.listFiles().orEmpty().fold(Report(0, emptyList())) { acc, f -> acc + wipe(f) }
                return if (file.delete()) inner else inner + Report(0, listOf(file))
            }
            val overwritten = !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || overwrite(file)
            val gone = file.delete() || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)
            return if (overwritten && gone) Report(1, emptyList()) else Report(0, listOf(file))
        }

        /** Erst Zufallsbytes, dann Nullen, jeweils bis auf den Datenträger geschrieben. */
        fun overwrite(file: File): Boolean = runCatching {
            if (!file.canWrite()) file.setWritable(true, true)
            RandomAccessFile(file, "rw").use { f ->
                val length = f.length()
                val buffer = ByteArray(64 * 1024)
                val random = SecureRandom()
                for (zeros in listOf(false, true)) {
                    f.seek(0)
                    var left = length
                    while (left > 0) {
                        if (zeros) buffer.fill(0) else random.nextBytes(buffer)
                        val n = minOf(left, buffer.size.toLong()).toInt()
                        f.write(buffer, 0, n)
                        left -= n
                    }
                    f.channel.force(true)
                }
            }
        }.isSuccess

        /** Die Jar (bzw. der Klassenordner), aus der CLAUDiA läuft. */
        fun ownCodeSource(): File? = runCatching { File(SelfWipeService::class.java.protectionDomain.codeSource.location.toURI()) }.getOrNull()

        /**
         * Eigene Programmdateien, die den Schlüssel oder CLAUDiA enthalten: die CLAUDiA-Jar, die Jars des Klassenpfads im
         * selben Ordner und im Klon-Paket das Installationsskript (enthält das Token),
         * die mitgegebene `config.properties` (Kanal-Tokens) samt Archiv. Fremde Jars im selben
         * Ordner bleiben; läuft CLAUDiA nicht aus einer `claudia*.jar` (Entwicklung), ist die Liste leer.
         */
        fun programFiles(codeSource: File? = ownCodeSource(), classPath: String = System.getProperty("java.class.path").orEmpty()): List<File> {
            val own = codeSource?.takeIf { it.isFile && it.name.startsWith("claudia") && it.name.endsWith(".jar") }?.canonicalFile ?: return emptyList()
            val dir = own.parentFile
            val jars = classPath.split(File.pathSeparator).filter { it.isNotBlank() }.map { File(it).canonicalFile }
                .filter { it.parentFile == dir && it.name.endsWith(".jar") && it.isFile }
            val pkg = dir.parentFile?.takeIf { dir.name == "lib" && it.name.startsWith("claudia-") }
            val extra = listOfNotNull(pkg?.let { File(it, "install-service.sh") }, pkg?.let { File(it.parentFile, it.name + ".tar.gz") },
                pkg?.let { File(it, "config.properties") }).filter { it.isFile }
            // die eigene Jar und die Kotlin-Laufzeit zuletzt: davon wird bis zum Schluss noch gelesen
            return extra + jars.filter { it != own }.sortedBy { it.name.startsWith("kotlin") } + own
        }

        /** Nur schreibbare Dateien in schreibbaren Ordnern anfassen (z. B. nicht `/opt` eines Dienstes). */
        fun wipeProgram(files: List<File>): Report = files.distinct().fold(Report(0, emptyList())) { acc, f ->
            if (f.canWrite() && f.parentFile?.canWrite() == true) acc + wipe(f) else acc + Report(0, listOf(f))
        }
    }
}
