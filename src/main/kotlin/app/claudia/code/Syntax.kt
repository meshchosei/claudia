package app.claudia.code

/** Bedeutung eines hervorgehobenen Abschnitts; die Farben dazu legt die Oberfläche je Hell/Dunkel fest. */
enum class SyntaxKind { KEYWORD, STRING, COMMENT, NUMBER, TYPE }

/** Hervorgehobener Abschnitt [start, end) des Textes. */
data class SyntaxSpan(val start: Int, val end: Int, val kind: SyntaxKind)

/** Sprachen des Code-Fensters, erkannt an der Dateiendung. */
enum class CodeLanguage(val label: String, vararg val extensions: String) {
    KOTLIN("Kotlin", "kt", "kts"),
    JAVA("Java", "java"),
    PYTHON("Python", "py", "pyw"),
    JAVASCRIPT("JavaScript", "js", "mjs", "cjs", "jsx", "ts", "tsx"),
    JSON("JSON", "json"),
    XML("XML", "xml", "svg", "xsd", "xsl", "plist"),
    HTML("HTML", "html", "htm", "xhtml"),
    CSS("CSS", "css", "scss"),
    SHELL("Shell", "sh", "bash", "zsh", "ksh"),
    MARKDOWN("Markdown", "md", "markdown"),
    PLAIN("Text");

    companion object {
        fun of(name: String): CodeLanguage {
            val n = name.substringAfterLast('/').lowercase()
            if (n in setOf("gradlew", ".bashrc", ".profile", ".zshrc", ".bash_aliases", "postinst", "prerm", "postrm", "preinst")) return SHELL
            val ext = n.substringAfterLast('.', "")
            return entries.firstOrNull { ext in it.extensions } ?: PLAIN
        }

        /** Sprache eines ```-Blocks in Markdown (Name oder Endung). */
        fun ofFence(tag: String): CodeLanguage = tag.trim().lowercase().let { t ->
            entries.firstOrNull { it != PLAIN && (it.name.lowercase() == t || t in it.extensions) } ?: PLAIN
        }
    }
}

/**
 * Syntax-Hervorhebung als einfacher Durchlauf von links nach rechts – ohne reguläre Ausdrücke, damit auch lange oder
 * unvollständige Dateien (während des Tippens) schnell und ohne Stapelüberlauf verarbeitet werden. Die Abschnitte sind
 * aufsteigend sortiert und überlappen nicht.
 */
object Syntax {
    fun highlight(text: String, language: CodeLanguage): List<SyntaxSpan> = ArrayList<SyntaxSpan>().also { scan(text, 0, text.length, language, it) }

    private fun scan(t: String, from: Int, to: Int, language: CodeLanguage, out: MutableList<SyntaxSpan>) {
        when (language) {
            CodeLanguage.PLAIN -> {}
            CodeLanguage.XML -> markup(t, from, to, false, out)
            CodeLanguage.HTML -> markup(t, from, to, true, out)
            CodeLanguage.MARKDOWN -> markdown(t, from, to, out)
            CodeLanguage.JSON -> json(t, from, to, out)
            CodeLanguage.CSS -> css(t, from, to, out)
            else -> code(t, from, to, RULES.getValue(language), out)
        }
    }

    // ------------------------------------------------------------------ Programmiersprachen

    private class Rules(val keywords: Set<String>, val types: Set<String> = emptySet(), val slashComments: Boolean = false, val hashComments: Boolean = false,
                        val nestedComments: Boolean = false, /** Dreifach-Anführungszeichen beginnen mehrzeilige Texte. */ val triple: String = "",
                        val quotes: String = "\"'", /** Diese Zeichen dürfen über mehrere Zeilen gehen. */ val multiline: String = "",
                        /** `${…}` in Texten mit diesen Zeichen enthält wieder Code. */ val templates: String = "",
                        /** Ohne Escape-Zeichen (Shell: '…'). */ val raw: String = "", val upperTypes: Boolean = true, val annotations: Boolean = false)

    private fun words(s: String) = s.split(' ').toSet()

    private val RULES: Map<CodeLanguage, Rules> = mapOf(
        CodeLanguage.KOTLIN to Rules(words("abstract actual annotation as break by catch class companion const constructor continue crossinline data do dynamic else enum " +
            "expect external false final finally for fun get if import in infix init inline inner interface internal is lateinit noinline null object open operator out " +
            "override package private protected public reified return sealed set super suspend tailrec this throw true try typealias typeof val value var vararg when where while"),
            slashComments = true, nestedComments = true, triple = "\"", templates = "\"", annotations = true),
        CodeLanguage.JAVA to Rules(words("abstract assert break case catch class const continue default do else enum extends final finally for goto if implements import " +
            "instanceof interface native new non-sealed null package permits private protected public record return sealed static strictfp super switch synchronized this throw " +
            "throws transient true false try var volatile while yield"), words("boolean byte char double float int long short void"),
            slashComments = true, triple = "\"", annotations = true),
        CodeLanguage.PYTHON to Rules(words("False None True and as assert async await break case class continue def del elif else except finally for from global if import in is " +
            "lambda match nonlocal not or pass raise return self try while with yield"), words("bool bytes dict float int list object set str tuple"),
            hashComments = true, triple = "\"'", annotations = true),
        CodeLanguage.JAVASCRIPT to Rules(words("abstract as async await break case catch class const continue debugger declare default delete do else enum export extends false " +
            "finally for from function get if implements import in instanceof interface let new null of private protected public readonly return set static super switch this " +
            "throw true try type typeof undefined var void while with yield"), words("any bigint boolean never number string symbol unknown"),
            slashComments = true, quotes = "\"'`", multiline = "`", templates = "`", annotations = true),
        CodeLanguage.SHELL to Rules(words("alias break case cd continue declare do done echo elif else esac eval exec exit export fi for function if in local printf read " +
            "readonly return select set shift source test then time trap true false unset until while"),
            hashComments = true, quotes = "\"'", multiline = "\"'", raw = "'", upperTypes = false),
    )

    private fun wordStart(c: Char) = c.isLetter() || c == '_'
    private fun wordPart(c: Char) = c.isLetterOrDigit() || c == '_'

    private fun code(t: String, from: Int, to: Int, r: Rules, out: MutableList<SyntaxSpan>) {
        var i = from
        while (i < to) {
            val c = t[i]
            val start = i
            when {
                r.slashComments && t.startsWith("//", i) -> { i = lineEnd(t, i, to); out += SyntaxSpan(start, i, SyntaxKind.COMMENT) }
                r.slashComments && t.startsWith("/*", i) -> { i = blockEnd(t, i, to, r.nestedComments); out += SyntaxSpan(start, i, SyntaxKind.COMMENT) }
                // Shell: `#` nur am Wortanfang (nicht in $#, ${x#y}, a#b)
                r.hashComments && c == '#' && (i == from || t[i - 1].isWhitespace() || t[i - 1] in ";()" || r.triple.isNotEmpty()) -> {
                    i = lineEnd(t, i, to); out += SyntaxSpan(start, i, SyntaxKind.COMMENT)
                }
                c in r.quotes -> { i = stringEnd(t, i, to, r); out += SyntaxSpan(start, i, SyntaxKind.STRING) }
                c == '\\' -> i += 2
                c.isDigit() -> { i = numberEnd(t, i, to); out += SyntaxSpan(start, i, SyntaxKind.NUMBER) }
                r.annotations && c == '@' && i + 1 < to && wordStart(t[i + 1]) -> {
                    i++; while (i < to && (wordPart(t[i]) || t[i] == '.')) i++
                    out += SyntaxSpan(start, i, SyntaxKind.TYPE)
                }
                wordStart(c) -> {
                    while (i < to && wordPart(t[i])) i++
                    val w = t.substring(start, i)
                    val member = start > from && t[start - 1] == '.'
                    when {
                        w in r.keywords && !member && !(start > from && t[start - 1] == '$') -> out += SyntaxSpan(start, i, SyntaxKind.KEYWORD)
                        w in r.types && !member -> out += SyntaxSpan(start, i, SyntaxKind.TYPE)
                        r.upperTypes && c.isUpperCase() && w.any { it.isLowerCase() } -> out += SyntaxSpan(start, i, SyntaxKind.TYPE)
                    }
                }
                else -> i++
            }
        }
    }

    private fun lineEnd(t: String, i: Int, to: Int): Int = t.indexOf('\n', i).let { if (it < 0 || it > to) to else it }

    private fun blockEnd(t: String, start: Int, to: Int, nested: Boolean): Int {
        var i = start + 2; var depth = 1
        while (i < to) {
            if (t.startsWith("*/", i)) { i += 2; if (--depth == 0) return minOf(i, to) }
            else if (nested && t.startsWith("/*", i)) { depth++; i += 2 }
            else i++
        }
        return to
    }

    private fun numberEnd(t: String, start: Int, to: Int): Int {
        var i = start
        while (i < to && (wordPart(t[i]) || (t[i] == '.' && i + 1 < to && t[i + 1].isDigit()))) i++
        return i
    }

    /** Ende des Textes, der bei [start] beginnt. Einzeilige Texte enden spätestens am Zeilenende (offenes Anführungszeichen). */
    private fun stringEnd(t: String, start: Int, to: Int, r: Rules, depth: Int = 0): Int {
        val q = t[start]
        val triple = q in r.triple && t.startsWith("$q$q$q", start)
        var i = start + if (triple) 3 else 1
        while (i < to) {
            val c = t[i]
            when {
                triple && t.startsWith("$q$q$q", i) -> { i += 3; while (i < to && t[i] == q) i++; return minOf(i, to) }
                !triple && c == q -> return i + 1
                !triple && c == '\n' && q !in r.multiline -> return i
                c == '\\' && q !in r.raw && !(triple && q in r.templates) -> i += 2
                q in r.templates && t.startsWith("\${", i) && depth < MAX_TEMPLATE_DEPTH -> {
                    i += 2; var open = 1
                    while (i < to && open > 0) when {
                        t[i] == '{' -> { open++; i++ }
                        t[i] == '}' -> { open--; i++ }
                        t[i] == '\n' && !triple && q !in r.multiline -> open = 0
                        t[i] in r.quotes -> i = stringEnd(t, i, to, r, depth + 1)
                        else -> i++
                    }
                }
                else -> i++
            }
        }
        return to
    }
    private const val MAX_TEMPLATE_DEPTH = 20

    /** Text in einfachen/doppelten Anführungszeichen ohne Besonderheiten; [multiline] = darf Zeilen überspannen. */
    private fun quoted(t: String, start: Int, to: Int, multiline: Boolean, escapes: Boolean = true): Int {
        var i = start + 1
        while (i < to) when {
            t[i] == t[start] -> return i + 1
            t[i] == '\n' && !multiline -> return i
            t[i] == '\\' && escapes -> i += 2
            else -> i++
        }
        return to
    }

    // ------------------------------------------------------------------ JSON

    private fun json(t: String, from: Int, to: Int, out: MutableList<SyntaxSpan>) {
        var i = from
        while (i < to) {
            val start = i; val c = t[i]
            when {
                c == '"' -> {
                    i = quoted(t, i, to, multiline = false)
                    var n = i; while (n < to && t[n].isWhitespace()) n++
                    out += SyntaxSpan(start, i, if (n < to && t[n] == ':') SyntaxKind.TYPE else SyntaxKind.STRING)
                }
                c.isDigit() || (c == '-' && i + 1 < to && t[i + 1].isDigit()) -> {
                    i++; while (i < to && (t[i].isLetterOrDigit() || t[i] == '.' || (t[i] in "+-" && t[i - 1] in "eE"))) i++
                    out += SyntaxSpan(start, i, SyntaxKind.NUMBER)
                }
                c.isLetter() -> {
                    while (i < to && t[i].isLetter()) i++
                    if (t.substring(start, i) in setOf("true", "false", "null")) out += SyntaxSpan(start, i, SyntaxKind.KEYWORD)
                }
                else -> i++
            }
        }
    }

    // ------------------------------------------------------------------ XML / HTML

    private fun markup(t: String, from: Int, to: Int, html: Boolean, out: MutableList<SyntaxSpan>) {
        var i = from
        while (i < to) {
            val open = t.indexOf('<', i)
            if (open < 0 || open >= to) return
            i = open
            if (t.startsWith("<!--", i)) {
                val end = t.indexOf("-->", i + 4).let { if (it < 0 || it + 3 > to) to else it + 3 }
                out += SyntaxSpan(i, end, SyntaxKind.COMMENT); i = end; continue
            }
            if (t.startsWith("<![CDATA[", i)) { i = t.indexOf("]]>", i).let { if (it < 0 || it + 3 > to) to else it + 3 }; continue }
            var n = i + 1
            if (n < to && t[n] in "/?!") n++
            val name = n
            while (n < to && (wordPart(t[n]) || t[n] in ":-.")) n++
            if (n == name) { i++; continue }
            out += SyntaxSpan(i, n, SyntaxKind.KEYWORD)
            val tag = t.substring(name, n).lowercase()
            val closing = t[i + 1] == '/'
            i = n
            // Attribute bis zum Ende des Tags
            while (i < to && t[i] != '>' && t[i] != '<') {
                val start = i
                when {
                    t[i] == '"' || t[i] == '\'' -> { i = quoted(t, i, to, multiline = true, escapes = false); out += SyntaxSpan(start, i, SyntaxKind.STRING) }
                    wordStart(t[i]) -> { while (i < to && (wordPart(t[i]) || t[i] in ":-.")) i++; out += SyntaxSpan(start, i, SyntaxKind.TYPE) }
                    else -> i++
                }
            }
            if (i < to && t[i] == '>') { out += SyntaxSpan(i, i + 1, SyntaxKind.KEYWORD); i++ }
            if (html && !closing && (tag == "script" || tag == "style")) {
                val end = t.indexOf("</$tag", i, ignoreCase = true).let { if (it < 0 || it > to) to else it }
                scan(t, i, end, if (tag == "script") CodeLanguage.JAVASCRIPT else CodeLanguage.CSS, out)
                i = end
            }
        }
    }

    // ------------------------------------------------------------------ CSS

    private fun css(t: String, from: Int, to: Int, out: MutableList<SyntaxSpan>) {
        var i = from; var depth = 0
        while (i < to) {
            val start = i; val c = t[i]
            when {
                t.startsWith("/*", i) -> { i = blockEnd(t, i, to, false); out += SyntaxSpan(start, i, SyntaxKind.COMMENT) }
                c == '"' || c == '\'' -> { i = quoted(t, i, to, multiline = false); out += SyntaxSpan(start, i, SyntaxKind.STRING) }
                c == '{' -> { depth++; i++ }
                c == '}' -> { depth = (depth - 1).coerceAtLeast(0); i++ }
                c == '@' -> { i++; while (i < to && (wordPart(t[i]) || t[i] == '-')) i++; out += SyntaxSpan(start, i, SyntaxKind.KEYWORD) }
                c == '#' && depth > 0 -> { i++; while (i < to && t[i].isLetterOrDigit()) i++; out += SyntaxSpan(start, i, SyntaxKind.NUMBER) }
                c.isDigit() -> { i = numberEnd(t, i, to); if (i < to && t[i] == '%') i++; out += SyntaxSpan(start, i, SyntaxKind.NUMBER) }
                wordStart(c) || c == '-' -> {
                    while (i < to && (wordPart(t[i]) || t[i] == '-')) i++
                    var n = i; while (n < to && t[n] == ' ') n++
                    if (depth == 0) out += SyntaxSpan(start, i, SyntaxKind.TYPE)
                    else if (n < to && t[n] == ':') out += SyntaxSpan(start, i, SyntaxKind.KEYWORD)
                }
                else -> i++
            }
        }
    }

    // ------------------------------------------------------------------ Markdown

    private fun markdown(t: String, from: Int, to: Int, out: MutableList<SyntaxSpan>) {
        var i = from
        while (i < to) {
            val end = lineEnd(t, i, to)
            var s = i
            while (s < end && t[s] == ' ') s++
            val fence = when { t.startsWith("```", s) -> "```"; t.startsWith("~~~", s) -> "~~~"; else -> null }
            if (fence != null) {
                out += SyntaxSpan(s, end, SyntaxKind.KEYWORD)
                val body = minOf(end + 1, to)
                var p = body
                while (p < to) { val e = lineEnd(t, p, to); if (t.substring(p, e).trim().let { it.startsWith(fence) && it.trim(fence[0]).isEmpty() }) break; p = minOf(e + 1, to) }
                val lang = CodeLanguage.ofFence(t.substring(minOf(s + 3, end), end))
                if (lang == CodeLanguage.PLAIN) { if (p > body) out += SyntaxSpan(body, p, SyntaxKind.STRING) } else scan(t, body, p, lang, out)
                if (p < to) { val e = lineEnd(t, p, to); out += SyntaxSpan(p, e, SyntaxKind.KEYWORD); p = e }
                i = minOf(p + 1, to)
                continue
            }
            when {
                s < end && t[s] == '#' -> out += SyntaxSpan(s, end, SyntaxKind.KEYWORD)
                s < end && t[s] == '>' -> out += SyntaxSpan(s, end, SyntaxKind.COMMENT)
                else -> {
                    if (s + 1 < end && t[s] in "-*+" && t[s + 1] == ' ') { out += SyntaxSpan(s, s + 1, SyntaxKind.KEYWORD); s++ }
                    else {
                        var d = s; while (d < end && t[d].isDigit()) d++
                        if (d > s && d < end && t[d] in ".)") { out += SyntaxSpan(s, d + 1, SyntaxKind.NUMBER); s = d + 1 }
                    }
                    inline(t, s, end, out)
                }
            }
            i = end + 1
        }
    }

    private fun inline(t: String, from: Int, to: Int, out: MutableList<SyntaxSpan>) {
        var i = from
        while (i < to) {
            fun close(mark: String): Int? = t.indexOf(mark, i + mark.length).takeIf { it in (i + mark.length + 1)..(to - mark.length) }?.plus(mark.length)
            val hit: Pair<Int, SyntaxKind>? = when {
                t[i] == '`' -> close("`")?.let { it to SyntaxKind.STRING }
                t.startsWith("**", i) -> close("**")?.let { it to SyntaxKind.TYPE }
                t[i] == '[' -> t.indexOf("](", i).takeIf { it in i until to }?.let { m -> t.indexOf(')', m).takeIf { it in m until to } }?.let { it + 1 to SyntaxKind.TYPE }
                else -> null
            }
            if (hit != null) { out += SyntaxSpan(i, hit.first, hit.second); i = hit.first } else i++
        }
    }
}
