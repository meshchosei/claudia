package app.claudia.llm

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Erweiterte Programmsuche für CLI-Agenten (v0.9.34) – gemeinsam für CLI-Backends ([CliBackends.find]) und System-Check.
 * Desktop-Starter haben oft nur einen knappen `PATH`; npm/nvm/volta/fnm/bun-Installationen (z. B. `claude`, `codex`,
 * `gemini`) liegen dann außerhalb. Gesucht wird in dieser Reihenfolge:
 *  1. `PATH` der eigenen Umgebung,
 *  2. typische Ordner im Home ([homeDirs]: `~/.local/bin`, `~/.npm-global/bin`, `~/.claude/local`, nvm/volta/fnm/bun …),
 *  3. [extra]: `PATH` der Login-Shell und Systemordner ([machineDirs], nur im echten Betrieb – nicht in Tests).
 */
object CliPaths {
    /** Bekannte Systemordner (fehlen sie im Desktop-`PATH`, z. B. `/usr/local/bin`). */
    val SYSTEM_DIRS = listOf("/usr/local/bin", "/usr/bin", "/bin", "/snap/bin", "/opt/homebrew/bin", "/usr/share/antigravity/bin")

    /** Ordner im [home] (und aus Variablen wie `NVM_BIN`, `VOLTA_HOME`, `FNM_DIR`, `PNPM_HOME`, `BUN_INSTALL`). */
    fun homeDirs(home: File, env: Map<String, String>): List<File> {
        fun h(p: String) = File(home, p)
        fun versions(root: File, sub: String): List<File> =                              // neueste Node-Version zuerst
            root.listFiles { f -> f.isDirectory }.orEmpty()
                .sortedWith { a, b -> compareVersions(b.name, a.name) }.map { File(it, sub) }
        val nvm = env["NVM_DIR"]?.let(::File) ?: h(".nvm")
        val fnmRoots = listOfNotNull(env["FNM_DIR"]?.let(::File), h(".local/share/fnm"), h(".fnm"))
        return buildList {
            add(h(".local/bin"))
            add(h(".claude/local"))                                                       // „claude migrate-installer“
            add(h(".npm-global/bin")); add(h(".npm/bin")); add(h(".node_modules/bin"))
            env["NVM_BIN"]?.let { add(File(it)) }
            addAll(versions(File(nvm, "versions/node"), "bin"))
            env["VOLTA_HOME"]?.let { add(File(it, "bin")) }; add(h(".volta/bin"))
            env["FNM_MULTISHELL_PATH"]?.let { add(File(it, "bin")) }
            fnmRoots.forEach { r -> add(File(r, "aliases/default/bin")); addAll(versions(File(r, "node-versions"), "installation/bin")) }
            env["PNPM_HOME"]?.let { add(File(it)) }; add(h(".local/share/pnpm"))
            env["BUN_INSTALL"]?.let { add(File(it, "bin")) }; add(h(".bun/bin"))
            add(h(".yarn/bin")); add(h(".cargo/bin")); add(h(".opencode/bin")); add(h("bin"))
        }
    }

    /** Alle Suchordner in Reihenfolge, ohne Doppelte. */
    fun dirs(env: Map<String, String>, home: File, extra: List<File> = emptyList()): List<File> =
        (split(env["PATH"]) + homeDirs(home, env) + extra).distinctBy { it.path }

    /** Ausführbares [program] (Name oder Pfad `/…`, `~/…`, `./…`) – sonst null. */
    fun find(program: String, env: Map<String, String>, home: File, extra: List<File> = emptyList()): File? {
        fun ok(f: File) = f.isFile && f.canExecute()
        if ('/' in program) return File(if (program.startsWith("~/")) home.path + program.substring(1) else program).takeIf(::ok)
        return dirs(env, home, extra).asSequence().map { File(it, program) }.firstOrNull(::ok)
    }

    /** Ordner, die nur im echten Betrieb dazukommen: `PATH` der Login-Shell + [SYSTEM_DIRS]. */
    fun machineDirs(env: Map<String, String> = System.getenv()): List<File> =
        split(loginShellPath(env)) + SYSTEM_DIRS.map(::File)

    @Volatile private var cachedLoginPath: String? = null

    /**
     * `PATH` der Login-Shell (`$SHELL -lc`), einmal je Programmlauf ermittelt (höchstens 4 s). Eine Markierung trennt den
     * Wert von Ausgaben der Startdateien; ohne Shell oder bei Zeitüberschreitung leer.
     */
    fun loginShellPath(env: Map<String, String> = System.getenv()): String {
        cachedLoginPath?.let { return it }
        val shell = env["SHELL"]?.takeIf { File(it).canExecute() } ?: "/bin/bash".takeIf { File(it).canExecute() } ?: return ""
        val out = runCatching {
            val p = ProcessBuilder(shell, "-lc", "printf '\\n__CLAUDIA_PATH__%s__END__\\n' \"\$PATH\"")
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).redirectErrorStream(true).start()
            val text = StringBuilder()
            val reader = Thread { runCatching { text.append(p.inputStream.bufferedReader().readText()) } }.apply { isDaemon = true; start() }
            if (!p.waitFor(4, TimeUnit.SECONDS)) { p.destroyForcibly(); "" }
            else { reader.join(1000); parseMarked(text.toString()) }
        }.getOrDefault("")
        return out.also { cachedLoginPath = it }
    }

    /** Wert zwischen `__CLAUDIA_PATH__` und `__END__` (sonst leer). */
    fun parseMarked(text: String): String = text.substringAfter("__CLAUDIA_PATH__", "").substringBefore("__END__", "")

    fun split(path: String?): List<File> = path.orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }.map(::File)

    /** `v20.11.1` vs `v18.19.0` → numerisch; Nicht-Zahlen zählen als 0. */
    fun compareVersions(a: String, b: String): Int {
        val x = a.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (c != 0) return c }
        return 0
    }

    /**
     * `--version` eines gefundenen Programms (stdin leer, höchstens [timeoutMs]). Der Ordner des Programms steht vorn im
     * `PATH`, damit npm-Skripte mit `#!/usr/bin/env node` (nvm/fnm) ihr node finden. Erste nicht-leere Zeile oder null.
     */
    fun version(bin: File, searchDirs: List<File> = emptyList(), timeoutMs: Long = 6000): String? = runCatching {
        val pb = ProcessBuilder(bin.path, "--version").redirectErrorStream(true)
            .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
        pb.environment()["PATH"] = (listOfNotNull(bin.parentFile) + split(pb.environment()["PATH"]) + searchDirs)
            .distinctBy { it.path }.joinToString(File.pathSeparator) { it.path }
        val p = pb.start()
        val text = StringBuilder()
        val reader = Thread { runCatching { text.append(p.inputStream.bufferedReader().readText()) } }.apply { isDaemon = true; start() }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) { p.destroyForcibly(); return@runCatching null }
        reader.join(1000)
        if (p.exitValue() != 0) return@runCatching null
        text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(80)
    }.getOrNull()
}
