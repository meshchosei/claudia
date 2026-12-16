package app.claudia.peer

import app.claudia.Daemon
import app.claudia.channel.ChannelKeys
import app.claudia.channel.ChannelType
import app.claudia.core.CloneDisplayName
import app.claudia.core.CloneHandover
import app.claudia.core.Config
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Zustand eines Klons in der Übersicht. */
enum class CloneState(val label: String) { RUNNING("Läuft"), PAUSED("Pausiert"), STOPPED("Gestoppt") }

/**
 * Steuerung lokaler Klone (Ziel „Lokal“): eigener Konfigurationsordner je Klon (`<Paket>/data`, per `--config-dir`), die
 * `config.properties` dort entsteht aus den Kanal-Angaben des Klons plus den Anbieter-Keys des gewählten Modells. Start,
 * Stopp und Kanal-Pause schreiben diese Datei neu; Status und Kanal-/API-Prüfung landen im Klon-Log (`data/clone.log`).
 */
class LocalClones(
    /** Startet den Klon-Prozess im Hintergrund, Ausgabe in [log]; liefert den Exit-Code des Starts (0 = gestartet). */
    private val spawner: (cmd: List<String>, log: File) -> Int = ::spawnDetached,
    /** Führt ein kurzes Skript (stop.sh, tar) aus; liefert den Exit-Code. */
    private val runner: (cmd: List<String>, dir: File) -> Int = ::runBlocking,
) {
    companion object {
        const val LOG = "clone.log"
        private val STAMP = DateTimeFormatter.ofPattern("HH:mm:ss")

        /** Ordner des entpackten Pakets (neben der `.tar.gz`). */
        fun packageDir(c: SecureClone, home: String = System.getProperty("user.home")): File {
            val tar = File(c.packages.firstOrNull { it.endsWith(".tar.gz") } ?: "$home/claudia-clones/${c.pkg}.tar.gz")
            return File(tar.parentFile, c.pkg)
        }
        fun tarball(c: SecureClone, home: String = System.getProperty("user.home")): File =
            File(c.packages.firstOrNull { it.endsWith(".tar.gz") } ?: "$home/claudia-clones/${c.pkg}.tar.gz")

        /** Eigener Konfigurations- und Datenordner des Klons. */
        fun dataDir(c: SecureClone): File = File(packageDir(c), "data")
        fun logFile(c: SecureClone): File = File(dataDir(c), LOG)

        fun spawnDetached(cmd: List<String>, log: File): Int = runCatching {
            log.parentFile?.mkdirs()
            val pb = ProcessBuilder(Daemon.detached(cmd)).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            val proc = pb.start()
            if (proc.waitFor(Daemon.WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) proc.exitValue() else 0
        }.getOrElse { log.appendText(it.message.orEmpty() + "\n"); -1 }

        fun runBlocking(cmd: List<String>, dir: File): Int = runCatching {
            ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()
        }.getOrDefault(-1)

        /** Zustand aus Erreichbarkeit und Pause-Merker. */
        fun state(c: SecureClone, reachable: Boolean): CloneState = when {
            !reachable -> CloneState.STOPPED
            c.spec?.paused == true -> CloneState.PAUSED
            else -> CloneState.RUNNING
        }

        /** Kanäle des Klons für die Anzeige, z. B. `ntfy · KI-Antwort AN`. */
        fun channelSummary(c: SecureClone): List<String> {
            val h = c.spec?.handover ?: return emptyList()
            return h.channels.sorted().map { t ->
                val auto = h.overrides[t]?.get(ChannelKeys.AUTO_REPLY)?.takeIf { it.isNotEmpty() } ?: (!t.receiveOnly).toString()
                "${t.label} · " + if (auto == "true") "KI-Antwort AN" else "KI-Antwort AUS"
            }
        }

        fun providersOf(settings: Map<String, String>, config: Config): Set<String> = CloneHandover.providersOf(settings, config)

        /** Einstellungen für `<data>/config.properties`: Kanäle (bei Pause aus), Keys des Anbieters, Modell. */
        fun settings(c: SecureClone, mother: Config): Map<String, String> {
            val spec = c.spec ?: CloneSpec()
            val out = sortedMapOf<String, String>()
            // Wipe-Regeln gibt es für lokale Klone nicht – sie würden den Datenordner dieses Rechners betreffen
            out.putAll(spec.handover.copy(expiresAt = "", wipePin = "", displayName = CloneDisplayName.resolve(spec.handover.displayName, c.name)).settings(mother))
            if (spec.paused) out.keys.filter { it.startsWith("channel.") && it.endsWith("." + ChannelKeys.ENABLED) }.forEach { out[it] = "false" }
            out["mcp.server.enabled"] = "true"
            return out
        }

        /** Welche Anbieter-Keys fehlen (Name der Anbieter, deren Modell gewählt ist, aber ohne Key in den Klon-Einstellungen). */
        fun missingKeys(settings: Map<String, String>, mother: Config): List<String> = CloneHandover.missingKeys(settings, mother)
    }

    /** `config.properties` des Klons neu schreiben; alte Kanal-Schlüssel, die es nicht mehr gibt, entfallen. */
    fun writeConfig(c: SecureClone, mother: Config): Config {
        val dir = dataDir(c).apply { mkdirs() }
        val clone = Config(dir)
        val fresh = settings(c, mother)
        val stale = clone.all().keys.filter { (it.startsWith("channel.") || it.startsWith("provider.")) && it !in fresh }.associateWith { null as String? }
        clone.update(stale + fresh)
        return clone
    }

    private fun log(c: SecureClone, line: String) {
        val f = logFile(c); f.parentFile?.mkdirs()
        f.appendText("[" + LocalTime.now().format(STAMP) + "] " + line + "\n")
    }

    /** Letzte Zeilen des Klon-Logs. */
    fun logTail(c: SecureClone, n: Int = 14): List<String> = runCatching { logFile(c).readLines().takeLast(n) }.getOrDefault(emptyList())

    /**
     * Klon starten: Paket bei Bedarf entpacken, Konfiguration schreiben, Prozess mit `--config-dir` im Hintergrund starten und
     * Kanal- und API-Status ins Klon-Log schreiben. Ergebnis: null = gestartet, sonst die Fehlermeldung.
     */
    fun start(c: SecureClone, mother: Config): String? {
        if (!c.local) return "Nur lokale Klone lassen sich hier starten"
        val dir = packageDir(c)
        if (!File(dir, "bin/${c.pkg}").exists()) {
            val tar = tarball(c)
            if (!tar.isFile) return "Paket fehlt: ${tar.path}"
            if (runner(listOf("tar", "xzf", tar.path), tar.parentFile) != 0) return "Entpacken fehlgeschlagen: ${tar.path}"
        }
        val bin = File(dir, "bin/${c.pkg}")
        if (!bin.exists()) return "Startprogramm fehlt: ${bin.path}"
        val cfg = writeConfig(c, mother)
        val set = cfg.all()
        log(c, "Start: ${c.pkg} · Port ${c.localPort} · Konfiguration ${cfg.dir.path}")
        val summary = channelSummary(c)
        log(c, "Kanäle: " + if (summary.isEmpty()) "keine" else summary.joinToString(", ") + if (c.spec?.paused == true) " (pausiert)" else "")
        val missing = missingKeys(set, mother)
        if (missing.isEmpty()) log(c, "API: Key für das gewählte Modell vorhanden" + (set["last_model"]?.let { " ($it)" } ?: ""))
        else log(c, "API: Key fehlt für " + missing.joinToString(", ") + " – Antworten über die Kanäle schlagen fehl")
        val code = spawner(listOf(bin.path, "--config-dir", cfg.dir.path, "--port", c.localPort.toString(), "--strict-port"), logFile(c))
        if (code != 0) { log(c, "Start fehlgeschlagen (Exit-Code $code)"); return "Start fehlgeschlagen (Exit-Code $code) – siehe Klon-Log" }
        return null
    }

    /** Klon beenden (`stop.sh` des Pakets). */
    fun stop(c: SecureClone): String? {
        val stop = File(packageDir(c), "stop.sh")
        if (!stop.isFile) return "stop.sh fehlt: ${stop.path}"
        val code = runner(listOf("sh", stop.path), stop.parentFile)
        log(c, if (code == 0) "Gestoppt" else "Stoppen: Exit-Code $code")
        return if (code == 0) null else "Stoppen fehlgeschlagen (Exit-Code $code)"
    }

    /** Pausiert-Zustand umschalten und die Konfiguration neu schreiben; der Aufrufer startet einen laufenden Klon neu. */
    fun withPaused(c: SecureClone, paused: Boolean): SecureClone = c.copy(spec = (c.spec ?: CloneSpec()).copy(paused = paused))

    fun noteLog(c: SecureClone, line: String) = log(c, line)
}

/** Kanäle, die ein Klon nutzt (für Einstellungen → Nachrichtenkanäle). */
fun SecureClone.channelTypes(): Set<ChannelType> = spec?.handover?.channels.orEmpty()
