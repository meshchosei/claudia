package app.claudia.tools

/**
 * Einstufung von Shell-Befehlen. READ = direkt ausführen, WRITE = nur nach Bestätigung, FORBIDDEN = nie.
 *
 * READ nur, wenn **jeder** Teil einer Pipe ein bekannter lesender Befehl ist und weder Umleitungen (`>`, `>>`),
 * Befehlsverkettung (`;`, `&&`, `||`, `&`), Ersetzungen (`$(…)`, Backticks) noch gefährliche Optionen vorkommen.
 * Im Zweifel WRITE – lieber einmal zu oft fragen.
 */
object CommandSafety {
    enum class Level { READ, WRITE, FORBIDDEN }

    private val READ_COMMANDS = setOf(
        "ls", "cat", "head", "tail", "wc", "grep", "egrep", "rg", "find", "file", "stat", "du", "df", "pwd", "echo", "which", "whereis",
        "uname", "whoami", "id", "date", "uptime", "free", "ps", "env", "printenv", "tree", "sort", "uniq", "cut", "diff", "cmp",
        "md5sum", "sha256sum", "lsblk", "lsusb", "ip", "ss", "hostname", "nproc", "lscpu", "jq", "less", "more", "basename", "dirname",
        "realpath", "readlink", "column", "awk", "tr", "nl", "journalctl", "systemctl", "dpkg", "apt", "apt-cache", "java", "python3", "node",
    )
    /** Lesende git-Unterbefehle. */
    private val GIT_READ = setOf("status", "diff", "log", "show", "branch", "remote", "rev-parse", "describe", "blame", "ls-files", "shortlog", "tag", "config")

    private val FORBIDDEN = listOf(
        Regex("""\brm\s+(-[a-zA-Z]*[rf][a-zA-Z]*\s+)+(/|~|${'$'}HOME|/\*)(\s|$)"""), Regex("""\bmkfs(\.\w+)?\b"""), Regex("""\bdd\b.*\bof=/dev/"""),
        Regex(""":\(\)\s*\{\s*:\|:&\s*\};:"""), Regex(""">\s*/dev/(sd|nvme|hd)"""), Regex("""\bchmod\s+(-R\s+)?[0-7]*777\s+/(\s|$)"""),
        Regex("""\b(shutdown|reboot|poweroff|halt)\b"""), Regex("""\bcurl\b[^|]*\|\s*(sudo\s+)?(ba|z)?sh\b"""), Regex("""\bwget\b[^|]*\|\s*(sudo\s+)?(ba|z)?sh\b"""),
    )

    fun classify(command: String): Level {
        val c = command.trim()
        if (c.isEmpty()) return Level.WRITE
        // Commit-/PR-Texte (git/gh -m, --body …) sind Daten: „verhindert rm -rf /“ in einer Nachricht sperrt nichts
        val data = AutoAllow.messageArgsBlanked(c)
        if (FORBIDDEN.any { it.containsMatchIn(data) }) return Level.FORBIDDEN
        if (Regex("""(^|[^<>&|])>{1,2}|&>|;|&&|\|\||(?<![|&])&(?!&)|\$\(|`|\btee\b""").containsMatchIn(c.replace(Regex("""2>&1"""), ""))) return Level.WRITE
        if (c.startsWith("sudo ") || c.contains(" sudo ")) return Level.WRITE
        val segments = c.split('|').map { it.trim() }
        return if (segments.all(::readOnlySegment)) Level.READ else Level.WRITE
    }

    private val WRAPPERS = setOf("nohup", "nice", "ionice", "stdbuf", "time", "timeout", "command")
    /** Befehle, die beliebigen anderen Code ausführen – eine Aufgaben-Freigabe dafür wäre ein Freibrief. */
    private val NOT_GRANTABLE = setOf("sudo", "su", "doas", "pkexec", "bash", "sh", "zsh", "dash", "fish", "eval", "exec", "source", ".", "xargs",
        "env", "rm", "dd", "chmod", "chown", "mv", "kill", "pkill", "killall", "crontab", "systemctl", "ssh", "scp", "curl", "wget")

    /**
     * Befehlsnamen für eine Aufgaben-Freigabe von `run_shell`, z. B. `cd /x && nohup python3 a.py &` → {cd, python3}.
     * null = nicht freigebbar (Ersetzungen, Umleitungen in Dateien, Shells/sudo/rm …, gesperrte Befehle).
     */
    fun grantKeys(command: String): Set<String>? {
        val c = command.trim()
        if (c.isEmpty() || classify(c) == Level.FORBIDDEN) return null
        if (Regex("""\$\(|`|<\(|>\(""").containsMatchIn(c)) return null
        val noDevNull = c.replace(Regex("""\d?>&\d"""), "").replace(Regex("""&?\d?>{1,2}\s*/dev/null"""), "")
        if (Regex("""[<>]|\btee\b""").containsMatchIn(noDevNull)) return null
        val keys = mutableSetOf<String>()
        for (seg in noDevNull.split(Regex("""&&|\|\||;|\||&""")).map { it.trim() }.filter { it.isNotEmpty() }) {
            var words = seg.split(Regex("\\s+")).filter { it.isNotEmpty() }.dropWhile { Regex("""^[A-Za-z_][A-Za-z0-9_]*=""").matches(it) }
            while (words.isNotEmpty() && words[0] in WRAPPERS) {
                words = words.drop(1).dropWhile { it.startsWith("-") }
                if (words.firstOrNull()?.matches(Regex("""\d+[smhd]?""")) == true) words = words.drop(1)
            }
            val cmd = words.firstOrNull() ?: return null
            if (cmd in NOT_GRANTABLE || cmd.substringAfterLast('/') in NOT_GRANTABLE) return null
            keys += cmd
        }
        return keys.takeIf { it.isNotEmpty() }
    }

    private fun readOnlySegment(seg: String): Boolean {
        val words = seg.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val cmd = words.firstOrNull() ?: return false
        val args = words.drop(1)
        return when (cmd) {
            "git" -> args.firstOrNull { !it.startsWith("-") } in GIT_READ && args.none { it in setOf("-d", "-D", "--delete", "--set-upstream-to", "-m", "-M", "--unset", "--add") } &&
                !(args.firstOrNull() == "config" && args.none { it in setOf("--get", "--list", "-l", "--get-all") })
            "find" -> args.none { it in setOf("-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fls") }
            "awk" -> args.none { it.contains("system") || it.contains(">") }
            "systemctl" -> args.firstOrNull() in setOf("status", "list-units", "list-unit-files", "is-active", "is-enabled", "show", "cat")
            "journalctl" -> args.none { it.startsWith("--vacuum") || it == "--rotate" || it == "--flush" }
            "dpkg" -> args.firstOrNull() in setOf("-l", "-L", "-s", "-S", "--list", "--status", "--search", "--listfiles")
            "apt", "apt-cache" -> args.firstOrNull() in setOf("list", "show", "search", "policy", "depends", "rdepends")
            "ss" -> args.none { it == "-K" || it == "--kill" || (it.startsWith("-") && !it.startsWith("--") && 'K' in it) }
            "ip" -> args.none { it in setOf("add", "del", "delete", "set", "flush", "change", "replace") }
            "java", "python3", "node" -> args.size == 1 && args[0] in setOf("--version", "-version", "-V")
            "env", "printenv" -> args.isEmpty() || args.all { !it.contains("=") }
            else -> cmd in READ_COMMANDS
        }
    }
}
