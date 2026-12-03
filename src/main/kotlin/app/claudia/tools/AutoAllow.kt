package app.claudia.tools

import java.io.File

/**
 * „Im Nutzerverzeichnis automatisch erlauben“ (Standard an): CLAUDiA arbeitet im eigenen Bereich flüssig ohne Dialog,
 * kritische Aktionen fragen weiter.
 *
 * Ohne Dialog: lesende Werkzeuge; Schreiben im Arbeitsordner oder unter `~` (nicht in Systemordnern, nicht an
 * Schlüssel-/Token-Dateien oder Login-Startdateien); Shell-Befehle ohne Root-Rechte, ohne destruktive Befehle, ohne
 * Systempfade und ohne Fernzugriff.
 *
 * Immer mit Dialog (kritisch, nicht „für die Aufgabe“ freigebbar): `sudo`/`su`/`pkexec`/`doas`, Schreiben außerhalb von
 * `~` und Arbeitsordner, destruktive Lösch-/Formatier-Befehle, schreibende Hardware-MCP-Werkzeuge. Gesperrtes
 * (z. B. `rm -rf /`, `mkfs`) bleibt gesperrt.
 */
object AutoAllow {
    /** Systemordner: hier nie automatisch schreiben. */
    val SYSTEM_DIRS = listOf("/etc", "/usr", "/bin", "/sbin", "/boot", "/sys", "/proc", "/var", "/lib", "/lib32", "/lib64", "/libx32",
        "/opt", "/root", "/dev", "/run", "/srv", "/snap", "/lost+found")

    fun systemPath(path: String): Boolean = SYSTEM_DIRS.any { path == it || path.startsWith("$it/") }

    /** Dienst-Datenordner von CLAUDiA: `/var/lib/claudia-headless`, `/var/lib/claudia-clone-<name>` (systemd-Dienst eines Klons). */
    private val SERVICE_DIR = Regex("""^/var/lib/claudia-(headless|clone-[A-Za-z0-9._-]+)(/.*)?$""")

    /**
     * Eigener Arbeitsordner eines als Dienst laufenden Klons (unter `/var/lib/claudia-headless` bzw. `/var/lib/claudia-clone-*`):
     * dieser Ordner samt Unterordnern gilt nicht als Systemordner. null = Arbeitsordner liegt nicht dort. Nur der Arbeitsordner
     * selbst – nicht der übrige Dienstordner (Konfiguration) und keine anderen Ordner unter `/var`.
     */
    fun ownServiceWorkspace(workspace: File): String? = workspace.canonicalPath.takeIf { SERVICE_DIR.matches(it) }

    /** Wie [systemPath], aber der eigene Dienst-Arbeitsordner ([ownServiceWorkspace]) samt Unterordnern ist ausgenommen. */
    fun systemPath(path: String, workspace: File): Boolean {
        val own = ownServiceWorkspace(workspace)
        if (own != null && (path == own || path.startsWith("$own/"))) return false
        return systemPath(path)
    }

    fun under(f: File, dir: File): Boolean = f.canonicalPath.let { p -> dir.canonicalPath.let { d -> p == d || p.startsWith(d + File.separator) } }

    /**
     * Dateien unter `~`, die Programme beim Anmelden/Starten ausführen – wer dort schreibt, kann dauerhaft Befehle einschleusen.
     * Schreiben nur mit Dialog.
     */
    private val STARTUP = listOf(Regex("""^\.(bashrc|bash_profile|bash_login|bash_logout|profile|zshrc|zprofile|zshenv|zlogin|xprofile|xinitrc|xsession|inputrc)$"""),
        Regex("""^\.config/(autostart|systemd|environment\.d)(/|$)"""), Regex("""^\.local/share/applications(/|$)"""), Regex("""^\.local/bin(/|$)"""),
        Regex("""^\.config/fish/config\.fish$"""), Regex("""^\.pam_environment$"""))

    fun startupFile(f: File, home: File): Boolean {
        if (!under(f, home)) return false
        val rel = f.canonicalPath.removePrefix(home.canonicalPath).trimStart('/')
        return STARTUP.any { it.containsMatchIn(rel) }
    }

    // ------------------------------------------------------------------ Shell

    private val PRIVILEGED = Regex("""(^|[\s;&|(`$])(sudo|su|pkexec|doas|run0)(\s|$)""")
    private val DESTRUCTIVE = listOf(
        Regex("""\brm\s+(-[a-zA-Z]*\s+)*-[a-zA-Z]*[rR]""") to "rekursives Löschen (rm -r)",
        Regex("""\brm\s+.*--recursive\b""") to "rekursives Löschen (rm --recursive)",
        Regex("""\b(dd|mkfs(\.\w+)?|mkswap|wipefs|shred|fdisk|sfdisk|cfdisk|parted|gdisk|sgdisk|blkdiscard|cryptsetup)\b""") to "Datenträger-/Formatier-Befehl",
        Regex("""\bfind\b.*\s-delete\b""") to "Löschen mit find -delete",
        Regex("""\b(chmod|chown|chgrp)\s+(-[a-zA-Z]*\s+)*-[a-zA-Z]*R""") to "rekursive Rechteänderung",
        Regex("""\bgit\s+(clean\s+[^;&|]*-[a-zA-Z]*f|reset\s+--hard|push\b[^;&|]*\s(--force|-f\b))""") to "unwiderrufliche git-Aktion",
        Regex("""\b(truncate|kill\s+-9\s+-1|killall|pkill)\b""") to "Prozesse beenden / Dateien kürzen",
        Regex("""\bcrontab\s+-r\b""") to "crontab löschen",
    )
    private val REMOTE = Regex("""(^|[\s;&|(])(ssh|scp|sftp|rsync\s+.*:|telnet|nc|ncat|socat)(\s|$)""")
    private val PIPE_TO_SHELL = Regex("""\|\s*(sudo\s+)?(ba|z|da|fi)?sh\b|\beval\b|\bsource\b|(^|[\s;&|])\.\s+\S""")
    private val KEY_FILES = Regex("""(^|[\s/'"=])(\.ssh|\.gnupg)(/|\s|$)|\.config/claudia/(config\.properties|remotes\.json|secure_clones\.json)|(^|[\s/'"=])\.(env|netrc|git-credentials)(\s|$|\.)|\.java/\.userPrefs""")
    private val PERSIST = Regex("""\bcrontab\b|\bsystemctl\s+(--user\s+)?(enable|disable|mask|stop|start|restart|daemon-reload)\b|\bat\s+now\b""")

    /**
     * Grund, warum ein (nicht rein lesender) Shell-Befehl trotz Automatik einen Dialog braucht – null = ohne Dialog erlaubt.
     * [critical] in der Antwort: Root-Rechte, Systempfade und destruktive Befehle fragen bei jedem Aufruf.
     */
    data class Reason(val text: String, val critical: Boolean)

    fun shellReason(command: String, workspace: File, home: File): Reason? {
        // Nachrichtentexte von git/gh (Commit-Nachricht, PR-Titel/-Text) sind Daten, kein Befehl: „fix .env in /etc docs“
        // oder „sudo-Hinweis“ darin lösen keinen Dialog aus
        val c = messageArgsBlanked(command.trim())
        if (PRIVILEGED.containsMatchIn(c)) return Reason("Root-Rechte (sudo/su/pkexec/doas)", true)
        DESTRUCTIVE.firstOrNull { it.first.containsMatchIn(c) }?.let { return Reason(it.second, true) }
        if (systemPath(workspace.canonicalPath, workspace)) return Reason("Arbeitsordner ist ein Systemordner", true)
        // absolute Pfade in Systemordnern (außer /dev/null & Co.) – auch als Ziel von Umleitungen oder cd
        Regex("""(?<![\w.~-])(/[\w.+@-]+(?:/[\w.+@-]*)*)""").findAll(c).map { it.groupValues[1] }
            .firstOrNull { systemPath(it, workspace) && it !in setOf("/dev/null", "/dev/stdout", "/dev/stderr", "/dev/zero", "/dev/urandom", "/dev/random", "/dev/tty") }
            ?.let { return Reason("Systempfad $it", true) }
        // relative ../-Ausbrüche: wie absolute Pfade prüfen (Systemordner bzw. außerhalb von Arbeitsordner und ~)
        pathArgs(c).filter { it.split('/').contains("..") }.forEach { t ->
            val r = resolveArg(t, workspace, home) ?: return@forEach
            if (systemPath(r, workspace)) return Reason("Systempfad $r", true)
            if (!under(File(r), home) && !under(File(r), workspace)) return Reason("außerhalb des Nutzerbereichs: $r", true)
        }
        // Schlüssel-, Token- und Zugangsdateien (auch relativ, z. B. im Dienst-Arbeitsordner eines Klons) nie ohne Dialog
        sensitiveReference(c, workspace, home)?.let { return Reason("Schlüssel-/Token-Datei", true) }
        if (PIPE_TO_SHELL.containsMatchIn(c)) return Reason("führt erzeugten Code in einer Shell aus", false)
        if (REMOTE.containsMatchIn(c)) return Reason("Fernzugriff (ssh/scp …)", false)
        if (PERSIST.containsMatchIn(c)) return Reason("Dienste/Autostart ändern", false)
        // ~-Pfade außerhalb des Nutzerbereichs gibt es nicht; ../-Ausbrüche aus ~ werden über absolute Pfade oben erfasst
        return null
    }

    /**
     * Option-Werte, die bei `git`/`gh` reiner Text sind (`-m`, `--message`, `--title`, `--body`, `--notes`, `-t`, `-b`), durch
     * `""` ersetzt – nur in Anführungszeichen und ohne Befehlsersetzung darin (`$(cat <<EOF …)` wird ebenfalls geleert, wenn
     * sie nur `cat` mit Heredoc in einfachen Anführungszeichen enthält, `<<'EOF'` – darin wird nichts ausgeführt). Alles andere bleibt unverändert.
     */
    fun messageArgsBlanked(command: String): String {
        val out = StringBuilder()
        var i = 0; var from = 0; var segStart = 0
        var quote = 0.toChar()
        while (i < command.length) {
            val ch = command[i]
            when {
                quote == '\'' -> if (ch == '\'') quote = 0.toChar()
                quote == '"' -> if (ch == '\\') i++ else if (ch == '"') quote = 0.toChar()
                ch == '\'' || ch == '"' -> quote = ch
                ch == '\\' -> i++
                ch in ";&|\n" -> segStart = i + 1
                else -> {
                    // Nachrichten-Option außerhalb von Anführungszeichen, in einem git-/gh-Befehl → Wert leeren
                    val opt = MSG_OPT.find(command, i)?.takeIf { it.range.first == i }
                    if (opt != null && GIT_GH.containsMatchIn(command.substring(segStart, i))) {
                        val v = opt.range.last + 1
                        val value = (HEREDOC_MSG.find(command, v) ?: QUOTED_MSG.find(command, v))?.takeIf { it.range.first == v }
                        if (value != null) {
                            out.append(command, from, v).append("\"\"")
                            from = value.range.last + 1; i = from
                            continue
                        }
                    }
                }
            }
            i++
        }
        return out.append(command, minOf(from, command.length), command.length).toString()
    }
    /** Segment beginnt mit git/gh (ggf. nach `VAR=wert`). */
    private val GIT_GH = Regex("""^\s*(?:[A-Za-z_][A-Za-z0-9_]*=\S*\s+)*(?:git|gh)\s""")
    private val MSG_OPT = Regex("""\s(?:-m|--message|--title|--body|--notes|-t|-b)(?:=|\s+)""")
    /** `"$(cat <<'EOF' … EOF)"` – Heredoc in einfachen Anführungszeichen: darin wird nichts ersetzt oder ausgeführt. */
    private val HEREDOC_MSG = Regex(""""\$\(cat\s+<<-?\s*'(\w+)'\n[\s\S]*?\n\s*\1\s*\)"""")
    /** Text in Anführungszeichen ohne `$`/Backticks (sonst könnte darin etwas ausgeführt werden). */
    private val QUOTED_MSG = Regex(""""(?:[^"\\`$]|\\[^`$])*"|'[^']*'""")

    /** Pfadartige Wörter eines Befehls (mit `/`, `~`, `.` am Anfang oder Dateiname mit Endung wie `keys.json`), ohne Optionen. */
    fun pathArgs(command: String): List<String> = command.split(Regex("""[\s;&|<>()=]+""")).map { it.trim('"', '\'') }
        .filter { it.isNotEmpty() && !it.startsWith("-") && !it.contains("://") &&
            ('/' in it || it.startsWith("~") || it.startsWith(".") || Regex("""^[\w-]+\.[\w.]+$""").matches(it)) }

    private fun resolveArg(t: String, workspace: File, home: File): String? = runCatching {
        val p = when { t == "~" -> home.path; t.startsWith("~/") -> File(home, t.drop(2)).path; else -> t }
        (File(p).takeIf { it.isAbsolute } ?: File(workspace, p)).canonicalPath
    }.getOrNull()

    /**
     * Spricht der Befehl eine Schlüssel-, Token- oder Zugangsdatei an (`~/.ssh/…`, `.env`, `config.properties` von CLAUDiA,
     * `keys.json`, `/etc/shadow` …)? Gilt auch für rein lesende Befehle – deren Ausgabe ginge sonst ungefragt ans Modell.
     * Geprüft wird nur der Teil unterhalb von ~ bzw. des Arbeitsordners (ein Projekt namens „tokenizer“ löst nichts aus).
     */
    fun sensitiveReference(raw: String, workspace: File, home: File): String? {
        val command = messageArgsBlanked(raw)                   // Commit-/PR-Texte sind keine Dateizugriffe
        if (KEY_FILES.containsMatchIn(command)) return raw
        val bases = listOf(workspace.canonicalPath, home.canonicalPath).sortedByDescending { it.length }
        return pathArgs(command).firstOrNull { t ->
            val r = resolveArg(t, workspace, home) ?: return@firstOrNull false
            val rel = bases.firstOrNull { r == it || r.startsWith("$it/") }?.let { r.removePrefix(it).ifEmpty { "/" } } ?: r
            FileGuard.SENSITIVE.any { it.containsMatchIn(rel) }
        }
    }

    // ------------------------------------------------------------------ MCP

    /** Schreibende Hardware-/Geräte-Werkzeuge: immer einzeln bestätigen (nicht für die ganze Aufgabe freigebbar). */
    private val HARDWARE = Regex("""(?i)^(set_|send_|flash|reboot|factory|reset|write_|delete_|remove_|erase|format|update_firmware|apply_)""")

    fun hardwareTool(tool: String): Boolean = HARDWARE.containsMatchIn(tool)
}
