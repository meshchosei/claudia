package app.claudia

import app.claudia.i18n.tr
import app.claudia.tools.Scratch
import java.io.File
import kotlinx.coroutines.Job

// Selbstbereinigung (nur Klon/Headless).

/** Ablaufzeit prüfen bzw. überwachen; true = sofort bereinigt. */
internal fun Claudia.armSelfWipe(): Boolean {
    if (gui) return false
    selfWipeRules.problems().forEach(::wipeLog)
    if (selfWipeRules.expiresAt() == null) return false
    if (selfWipeRules.due()) return selfWipe()
    Thread({
        while (!wiping && !selfWipeRules.due()) {
            val at = selfWipeRules.expiresAt() ?: return@Thread
            Thread.sleep((at - nowMs()).coerceIn(10, wipeCheckMs.coerceAtLeast(10)))
        }
        selfWipe()
    }, "claudia-selfwipe-timer").apply { isDaemon = true; start() }
    return false
}

/** Aus dem Kanal: true = Nachricht verbraucht. Die PIN erscheint weder im Verlauf noch beim Modell. */
internal fun Claudia.wipeCommand(m: app.claudia.channel.IncomingMessage, permitted: Boolean): Boolean {
    if (gui || m.channel.receiveOnly) return false          // öffentliche Kommentare sind nie ein Befehl
    when (selfWipeRules.command(m, permitted)) {
        app.claudia.core.SelfWipeService.Command.ACCEPTED ->
            // eigener Thread: die Bereinigung beendet auch den Kanal, der gerade diese Nachricht liefert
            Thread({ selfWipe(m) }, "claudia-selfwipe").start()
        app.claudia.core.SelfWipeService.Command.REFUSED -> wipeLog(tr("{0}: Bereinigungs-Befehl von {1} abgelehnt", m.channel.label, m.sender))
        // normale Nachricht: geht auch auf einem abgesicherten Klon an die KI
        app.claudia.core.SelfWipeService.Command.NONE -> return false
    }
    return true
}

internal fun Claudia.wipeRoots(): List<File> {
    val home = File(System.getProperty("user.home"))
    val standard = config.dir.canonicalFile == File(home, ".config/claudia").canonicalFile
    return listOf(config.dir, archiveDir) +
        listOfNotNull(scratchDir.takeIf { standard || it.canonicalFile != Scratch.defaultDir().canonicalFile }) +
        if (standard) listOf(".local/share/claudia", ".local/state/claudia", ".cache/claudia").map { File(home, it) } else emptyList()
}

/**
 * Alles anhalten, Daten und (soweit schreibbar) Programmdateien überschreiben und löschen, Bestätigung senden, Prozess
 * beenden. false = nicht ausgeführt, weil eine Oberfläche mit denselben Daten läuft. [trigger] = auslösende Nachricht.
 */
internal fun Claudia.selfWipe(trigger: app.claudia.channel.IncomingMessage? = null): Boolean {
    synchronized(wipeDone) {
        if (wiping) return true
        val desktop = app.claudia.peer.MotherLock(if (config.dir.canonicalFile == File(System.getProperty("user.home"), ".config/claudia").canonicalFile)
            app.claudia.peer.MotherLock.defaultFile() else File(config.dir, "mother.lock")).holder()
        if (gui || desktop != null) {
            wipeLog(tr("Selbstbereinigung nicht ausgeführt: Eine CLAUDiA-Oberfläche nutzt dieselben Daten."))
            return false
        }
        wiping = true
    }
    try {
        // Absender der Bestätigung merken, solange die Einstellungen noch da sind
        val targets = channels.channels.value.values.toList().ifEmpty {
            app.claudia.channel.ChannelType.entries.map(::channelConfig).filter { it.enabled }
                .mapNotNull { runCatching { it.create(scope, config) }.getOrNull() }
        }
        val sender = displayName                           // solange der Eintrag noch da ist
        config.seal()
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(5_000) { channels.stopAll() } }
        runCatching { server.stop() }; runCatching { lan.stop() }; runCatching { instances.unregister() }; runCatching { motherLock?.release() }
        (_sessions.value + _background.value).forEach { it.job?.cancel() }
        runCatching { wipeKill() }
        var report = app.claudia.core.SelfWipeService.wipeData(wipeRoots())
        app.claudia.core.SelfWipeService.mark(config.dir, nowMs())
        val note = tr("Klon-Daten bereinigt. Instanz beendet.") +
            if (report.failed.isEmpty()) "" else " " + tr("({0} Dateien nicht löschbar)", report.failed.size)
        kotlinx.coroutines.runBlocking {
            targets.forEach { c ->
                runCatching {
                    kotlinx.coroutines.withTimeoutOrNull(10_000) {
                        app.claudia.channel.ChannelManager.sendVia(c, app.claudia.channel.OutgoingMessage(note, trigger?.takeIf { it.channel == c.type }?.conversationId, sender = sender))
                    }
                }
            }
            kotlinx.coroutines.withTimeoutOrNull(5_000) { scope.coroutineContext[Job]?.let { it.cancel(); it.join() } }
        }
        report += app.claudia.core.SelfWipeService.wipeData(wipeRoots())       // was beim Beenden noch entstanden ist
        if (!lock.quiet) {                                                     // vor den Jars: danach wird nichts mehr nachgeladen
            System.err.println(note)
            report.failed.forEach { System.err.println("  " + it.path) }
        }
        val left = app.claudia.core.SelfWipeService.wipeProgram(wipePrograms()).failed
        if (!lock.quiet) left.forEach { System.err.println("  " + it.path) }
    } finally {
        wipeDone.countDown()
        wipeExit(0)                                        // Exit 0: systemd startet nicht neu
    }
    return true
}
