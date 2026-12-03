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
    /** Partitionieren, Formatieren, Verschlüsseln von Datenträgern (mkfs und dd auf Geräte sind ohnehin gesperrt). */
    private val DISK = Regex("""(^|[\s;&|(])(mkswap|wipefs|fdisk|sfdisk|cfdisk|parted|gdisk|sgdisk|blkdiscard|cryptsetup)(\s|$)""")
    private val KEY_FILES = Regex("""(^|[\s/'"=])(\.ssh|\.gnupg)(/|\s|$)|\.config/claudia/(config\.properties|remotes\.json|secure_clones\.json)|(^|[\s/'"=])\.(env|netrc|git-credentials)(\s|$|\.)|\.java/\.userPrefs""")
    /** Gerätedateien, in die jedes Programm gefahrlos schreibt. */
    private val HARMLESS_DEV = setOf("/dev/null", "/dev/stdout", "/dev/stderr", "/dev/zero", "/dev/urandom", "/dev/random", "/dev/tty", "/dev/fd")

    /**
     * Grund, warum ein (nicht rein lesender) Shell-Befehl trotz Automatik einen Dialog braucht – null = ohne Dialog erlaubt.
     * Mit Automatik fragt CLAUDiA nur noch bei echten System-Gefahren (immer kritisch, jedes Mal):
     *  - Root-Rechte (`sudo`, `su`, `pkexec`, `doas`, `run0`);
     *  - **Schreiben** in Systemordner (`/etc`, `/boot`, `/usr`, `/opt`, `/var`, `/dev` …): Umleitungen (`>`, `>>`, `tee`),
     *    Ziele von `cp`/`mv`/`install`/`ln`/`rsync`, `rm`/`touch`/`mkdir`/`chmod`/`chown`, `sed -i`, `dd of=`, `tar -C`,
     *    `unzip -d`, `find … -delete/-exec` und jeder nicht lesende Befehl nach `cd` in einen Systemordner;
     *  - Partitionieren/Formatieren (`fdisk`, `parted`, `wipefs`, `cryptsetup` …);
     *  - rekursives Löschen außerhalb von Arbeitsordner und `/tmp` (`rm -r ~/Fotos`);
     *  - Schlüssel-, Token- und Zugangsdateien (`~/.ssh`, `.env`, `config.properties` …) – deren Inhalt ginge sonst ans Modell.
     * Ohne Dialog: Lesen überall (auch `/usr/lib/jvm`, `/etc/os-release`, `/dev/ttyUSB0` als Argument), Verkettungen, git/gh
     * (auch `push --force`, `reset --hard`), `rm -rf build` im Arbeitsordner, ssh/scp, `source venv/bin/activate` …
     * Gesperrt bleibt, was [CommandSafety] sperrt (`rm -rf /`, `mkfs`, `dd of=/dev/…`, `curl … | sh`, `shutdown`).
     */
    data class Reason(val text: String, val critical: Boolean)

    fun shellReason(command: String, workspace: File, home: File): Reason? {
        // Nachrichtentexte von git/gh (Commit-Nachricht, PR-Titel/-Text) sind Daten, kein Befehl
        val c = messageArgsBlanked(command.trim())
        if (PRIVILEGED.containsMatchIn(c)) return Reason("Root-Rechte (sudo/su/pkexec/doas)", true)
        if (DISK.containsMatchIn(c)) return Reason("Datenträger-/Formatier-Befehl", true)
        if (systemPath(workspace.canonicalPath, workspace)) return Reason("Arbeitsordner ist ein Systemordner", true)
        systemWrite(c, workspace, home)?.let { return it }
        // Schlüssel-, Token- und Zugangsdateien (auch relativ, z. B. im Dienst-Arbeitsordner eines Klons) nie ohne Dialog
        sensitiveReference(c, workspace, home)?.let { return Reason("Schlüssel-/Token-Datei", true) }
        return null
    }

    // ---- Schreibziele eines Befehls (kleiner Shell-Lexer)

    private class Seg(val words: MutableList<String> = mutableListOf(), val outs: MutableList<String> = mutableListOf())

    /** Zerlegt einen Befehl in einfache Befehle (Wörter ohne Anführungszeichen) samt Umleitungszielen; `$(…)`/Backticks rekursiv. */
    private fun lex(s: String, out: MutableList<Seg>, depth: Int = 0) {
        if (depth > 8) return
        var seg = Seg().also { out += it }
        val word = StringBuilder(); var inWord = false; var redirect = false
        fun endWord() {
            if (inWord) { val w = word.toString(); if (redirect) { seg.outs += w; redirect = false } else seg.words += w }
            word.clear(); inWord = false
        }
        fun newSeg() { endWord(); redirect = false; seg = Seg().also { out += it } }
        fun nested(from: Int, to: Int) { lex(s.substring(from, minOf(to, s.length)), out, depth + 1); word.append("\$X"); inWord = true }
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            when {
                ch == '\\' -> { if (i + 1 < s.length) { word.append(s[i + 1]); inWord = true }; i += 2; continue }
                ch == '\'' -> { val e = s.indexOf('\'', i + 1).let { if (it < 0) s.length else it }; word.append(s, i + 1, e); inWord = true; i = e + 1; continue }
                ch == '"' -> {
                    var j = i + 1; inWord = true
                    while (j < s.length && s[j] != '"') {
                        when {
                            s[j] == '\\' && j + 1 < s.length -> { word.append(s[j + 1]); j += 2 }
                            s[j] == '$' && j + 1 < s.length && s[j + 1] == '(' -> { val e = closing(s, j + 1); nested(j + 2, e); j = e + 1 }
                            s[j] == '`' -> { val e = s.indexOf('`', j + 1).let { if (it < 0) s.length else it }; nested(j + 1, e); j = e + 1 }
                            else -> { word.append(s[j]); j++ }
                        }
                    }
                    i = j + 1; continue
                }
                (ch == '$' || ch == '<' || ch == '>') && i + 1 < s.length && s[i + 1] == '(' -> { val e = closing(s, i + 1); nested(i + 2, e); i = e + 1; continue }
                ch == '`' -> { val e = s.indexOf('`', i + 1).let { if (it < 0) s.length else it }; nested(i + 1, e); i = e + 1; continue }
                ch == '<' && s.startsWith("<<", i) && !s.startsWith("<<<", i) -> {
                    // Heredoc: Text bis zur Endmarke ist Eingabe, kein Befehl
                    val m = Regex("""<<-?\s*['"]?(\w+)['"]?""").find(s, i)?.takeIf { it.range.first == i }
                    if (m == null) { i += 2; continue }
                    endWord()
                    val nl = s.indexOf('\n', m.range.last + 1)
                    if (nl < 0) { i = m.range.last + 1; continue }
                    // Rest der Zeile weiter lesen, Text danach bis zur Endmarke überspringen
                    val rest = s.substring(m.range.last + 1, nl)
                    val end = Regex("""(?m)^\s*""" + Regex.escape(m.groupValues[1]) + """\s*$""").find(s, nl + 1)
                    val after = if (end == null) "" else s.substring(end.range.last + 1)
                    lex(rest + after, out, depth + 1)
                    return
                }
                ch == '<' -> { endWord(); redirect = false; i++; if (i < s.length && s[i] == '<') i++; while (i < s.length && s[i].isWhitespace()) i++
                    // Eingabe-Datei überspringen (wird nur gelesen)
                    while (i < s.length && !s[i].isWhitespace() && s[i] !in ";&|()") i++; continue }
                ch == '>' || (ch == '&' && i + 1 < s.length && s[i + 1] == '>') -> {
                    if (inWord && word.all { it.isDigit() }) { word.clear(); inWord = false } else endWord()
                    i += if (ch == '&') 2 else 1
                    if (i < s.length && (s[i] == '>' || s[i] == '|')) i++
                    if (i < s.length && s[i] == '&') { i++; while (i < s.length && (s[i].isDigit() || s[i] == '-')) i++; continue }   // 2>&1
                    redirect = true; continue
                }
                ch in ";|&\n(){}" -> { newSeg(); i++; continue }
                ch.isWhitespace() -> { endWord(); i++; continue }
                else -> { word.append(ch); inWord = true }
            }
            i++
        }
        endWord()
    }

    /** Index der schließenden Klammer zu `(` an [open] (grob, Anführungszeichen übersprungen). */
    private fun closing(s: String, open: Int): Int {
        var d = 0; var i = open; var q = 0.toChar()
        while (i < s.length) {
            val ch = s[i]
            if (q != 0.toChar()) { if (ch == q) q = 0.toChar() else if (ch == '\\' && q == '"') i++ }
            else when (ch) { '\'', '"' -> q = ch; '\\' -> i++; '(' -> d++; ')' -> { d--; if (d == 0) return i } }
            i++
        }
        return s.length
    }

    private val ASSIGN = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")
    private val PREFIX = setOf("nohup", "nice", "ionice", "stdbuf", "time", "timeout", "command", "exec", "env", "then", "do", "else", "elif", "if", "while", "until", "!")
    private val TARGET_LAST = setOf("cp", "mv", "install", "ln", "rsync")
    private val TARGET_ALL = setOf("rm", "rmdir", "touch", "mkdir", "chmod", "chown", "chgrp", "truncate", "shred", "unlink", "mkfifo", "mknod", "tee")
    private val SHELLS = setOf("sh", "bash", "zsh", "dash", "fish", "ksh")

    private val TMP = File("/tmp")

    private fun systemWrite(command: String, workspace: File, home: File, start: File = workspace): Reason? {
        val segs = mutableListOf<Seg>()
        lex(command, segs)
        var cwd = start.canonicalFile
        fun res(t: String): File? = runCatching {
            val p = when { t == "~" -> home.path; t.startsWith("~/") -> File(home, t.drop(2)).path; else -> t }
            (File(p).takeIf { it.isAbsolute } ?: File(cwd, p)).canonicalFile
        }.getOrNull()
        fun sys(f: File) = systemPath(f.path, workspace) && HARMLESS_DEV.none { f.path == it || f.path.startsWith("$it/") }
        fun writeTo(t: String): Reason? = res(t)?.takeIf { sys(it) }?.let { Reason("Schreibzugriff auf Systempfad ${it.path}", true) }
        fun deleteTree(t: String): Reason? = res(t)?.takeIf { f -> !under(f, workspace) && (under(f, home) || !under(f, TMP)) }
            ?.let { Reason("rekursives Löschen außerhalb des Arbeitsordners: ${it.path}", true) }
        var previous: List<String> = emptyList()
        for (seg in segs) {
            seg.outs.forEach { t -> writeTo(t)?.let { return it } }
            var w: List<String> = seg.words.dropWhile { ASSIGN.matches(it) }
            while (w.isNotEmpty() && w[0] in PREFIX) {
                w = w.drop(1).dropWhile { it.startsWith("-") || ASSIGN.matches(it) }
                if (w.firstOrNull()?.matches(Regex("""\d+(\.\d+)?[smhd]?""")) == true) w = w.drop(1)
            }
            val cmd = w.firstOrNull()?.substringAfterLast('/')
            val args = w.drop(1)
            val paths = args.filter { !it.startsWith("-") }
            val reason: Reason? = when {
                cmd == null -> null
                cmd == "cd" || cmd == "pushd" -> { cwd = res(paths.firstOrNull() ?: home.path) ?: cwd; null }
                cmd in SHELLS -> args.indexOf("-c").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }?.let { systemWrite(it, workspace, home, cwd) }
                cmd == "eval" -> systemWrite(args.joinToString(" "), workspace, home, cwd)
                cmd == "rm" && args.any { it == "--recursive" || (it.startsWith("-") && !it.startsWith("--") && (it.contains('r') || it.contains('R'))) } ->
                    paths.firstNotNullOfOrNull { writeTo(it) ?: deleteTree(it) }
                cmd in TARGET_ALL -> paths.firstNotNullOfOrNull { writeTo(it) }
                cmd in TARGET_LAST -> paths.lastOrNull()?.takeIf { !it.contains(':') }?.let { writeTo(it) }
                cmd == "dd" -> args.filter { it.startsWith("of=") }.firstNotNullOfOrNull { writeTo(it.removePrefix("of=")) }
                (cmd == "sed" || cmd == "perl") && args.any { it.startsWith("-i") || it.startsWith("--in-place") || (it.startsWith("-") && !it.startsWith("--") && 'i' in it && cmd == "perl") } ->
                    paths.firstNotNullOfOrNull { writeTo(it) }
                cmd == "tar" -> (args.zipWithNext().filter { it.first == "-C" }.map { it.second } + args.filter { it.startsWith("--directory=") }.map { it.substringAfter('=') } +
                    (if (args.firstOrNull()?.let { !it.startsWith("--") && 'c' in it && 'f' in it } == true) listOfNotNull(args.getOrNull(1)) else emptyList()))
                    .firstNotNullOfOrNull { writeTo(it) }
                cmd == "unzip" -> args.zipWithNext().filter { it.first == "-d" }.firstNotNullOfOrNull { writeTo(it.second) }
                cmd == "find" && args.any { it in setOf("-delete", "-exec", "-execdir", "-ok", "-okdir") } ->
                    args.takeWhile { !it.startsWith("-") && it != "(" && it != "!" }.ifEmpty { listOf(".") }
                        .firstNotNullOfOrNull { writeTo(it) ?: if ("-delete" in args) deleteTree(it) else null }
                cmd == "xargs" || cmd == "parallel" -> {
                    val inner = args.firstOrNull { !it.startsWith("-") }?.substringAfterLast('/')
                    if (inner in TARGET_ALL || inner in TARGET_LAST || inner == "sed")
                        (paths.drop(1) + previous.filter { !it.startsWith("-") }.drop(1)).firstNotNullOfOrNull { writeTo(it) } else null
                }
                // nicht lesender Befehl, während der aktuelle Ordner ein Systemordner ist (cd /opt/tool && make)
                sys(cwd) && CommandSafety.classify(w.joinToString(" ")) != CommandSafety.Level.READ -> Reason("Schreibzugriff auf Systempfad ${cwd.path}", true)
                else -> null
            }
            if (reason != null) return reason
            if (w.isNotEmpty()) previous = w
        }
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
