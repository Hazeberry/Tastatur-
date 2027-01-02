package de.hazeberry.keyboard

/** Ein Text, wie er in den Editor von FORGE kommt. Die Endung von [name] und [mode] passen zusammen. */
data class ForgeSource(val name: String, val mode: String, val code: String)

/**
 * Findet in einer KI-Antwort den Code, den FORGE ausführen kann, und baut umgekehrt den Text, der aus
 * FORGE in den Chat geht. Ohne Android-Code (testbar auf dem Rechner).
 *
 * Eine kopierte Antwort besteht aus Sätzen und Codeblöcken zwischen ``` oder ~~~. FORGE nimmt genau
 * eine Datei, also kommt der passende Block heraus. Liefert die KI HTML, CSS und JavaScript getrennt,
 * werden sie zu einer Seite zusammengesetzt.
 */
object ForgeCode {

    // Die Modi von FORGE (Werte seiner Auswahl)
    const val STATIC = "static"
    const val WORKER = "worker"
    const val DOM = "dom"

    private enum class Kind { HTML, CSS, JS, OTHER }
    private class Block(val kind: Kind, val code: String)

    private val FENCE = Regex("^([ \\t]*)(`{3,}|~{3,})[ \\t]*([^\\s`{]*)[^`]*$")
    private val LANGUAGES = mapOf(
        "html" to Kind.HTML, "htm" to Kind.HTML, "xhtml" to Kind.HTML, "svg" to Kind.HTML,
        "css" to Kind.CSS,
        "js" to Kind.JS, "javascript" to Kind.JS, "mjs" to Kind.JS
    )

    /** Diese Angaben sagen nichts über den Inhalt. */
    private val VAGUE = setOf("", "text", "txt", "plaintext", "code", "xml", "markup")

    // Abstände haben eine Obergrenze: Sonst rechnet die Suche an großen Texten ohne ">" minutenlang.
    private const val IN_TAG = "[^<>]{0,2000}"
    private const val TAGS = "html|head|body|title|meta|link|style|script|div|span|p|a|b|i|u|s|em|strong|small|h[1-6]|" +
        "[uod]l|li|d[td]|table|thead|tbody|tfoot|tr|t[dh]|form|button|input|label|select|option|textarea|fieldset|" +
        "img|picture|video|audio|canvas|svg|g|path|rect|circle|line|text|nav|main|section|article|aside|header|" +
        "footer|figure|figcaption|details|summary|dialog|template|iframe|br|hr|pre|code|blockquote|progress|output"
    private val TAG = regex("<!doctype|</?(?:$TAGS)(?:\\s$IN_TAG)?/?>")

    /** Steht so etwas am Zeilenanfang, ist es eine Seite, auch wenn davor noch ein Satz aus dem Chat steht. */
    private val PAGE_LINE = Regex("^[ \\t]*<(?:!doctype|html|head|body|script|style)\\b", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val PAGE = regex("<!doctype html|<html[\\s>]")
    private const val PAGE_END = "</html>"

    private val SCRIPT = regex("<script[\\s>]|<[a-z]$IN_TAG\\son[a-z]+\\s*=")
    private val STYLE = regex("<style[\\s>]")
    private val CSS_RULE = regex("(?:^|[}\\n])[^{};=()]{1,200}\\{\\s*[a-z-]+\\s*:[^{}]*[;}]")
    private val JS_HINT = Regex(
        "\\b(?:const|let|var)\\s+(?:[\\w$]+|[\\[{][^\\]}]{0,500}[\\]}])\\s*(?:[=;]|of\\b)|\\bfunction\\b\\s*\\*?\\s*[\\w$]*\\s*\\(|" +
            "\\bconsole\\.\\w+\\(|\\bdocument\\.(?:body|head|title|get|query|create|add|write)|\\)\\s*=>\\s*[{(]|[(=,]\\s*[\\w$]+\\s*=>\\s*\\S"
    )
    private val DOM_USE = Regex("\\bdocument\\s*\\.")

    // Verweise auf mitgelieferte Dateien. Adressen aus dem Netz sind keine. ("*+" und "?+" geben nichts
    // zurück, sonst fände die Suche einen Weg um das Verbot herum.)
    private const val LOCAL = "\\s*=\\s*+[\"']?+(?!https?:|//|data:)$IN_TAG>"
    private val LOCAL_STYLE = regex("<link\\b(?=$IN_TAG\\bstylesheet\\b)$IN_TAG\\bhref$LOCAL")
    private val LOCAL_SCRIPT = regex("<script\\b$IN_TAG\\bsrc$LOCAL\\s*</script>")
    private val INLINE_SCRIPT = regex("<script\\b(?!$IN_TAG\\bsrc\\s*=)")
    private val MODULE = regex("\\btype\\s*=\\s*[\"']?module")

    private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    /**
     * Der Code aus [text], bereit für FORGE. [name] ist nur die Beschriftung, ohne Endung. Null, wenn
     * der Text Codeblöcke enthält, aber keinen, den FORGE ausführen kann (Python, Shell ...).
     */
    fun fromText(text: String, name: String): ForgeSource? {
        val blocks = blocks(text)
        if (blocks.isEmpty()) return source(name, wholePage(text))

        fun List<Block>.longest() = maxByOrNull { it.code.length }
        val css = blocks.filter { it.kind == Kind.CSS }
        val js = blocks.filter { it.kind == Kind.JS }
        val html = blocks.filter { it.kind == Kind.HTML }.longest()
        return when {
            html != null -> source(name, merge(html.code, css.map { it.code }, js.map { it.code }), Kind.HTML)
            js.isNotEmpty() -> source(name, js.longest()!!.code, Kind.JS)
            css.isNotEmpty() -> source(name, "<style>\n${css.longest()!!.code}\n</style>\n", Kind.HTML)
            else -> null
        }
    }

    /** Ist das Code für FORGE? Nur dann fragt die App von sich aus, ob sie die Zwischenablage öffnen soll. */
    fun looksLikeCode(text: String): Boolean {
        val blocks = blocks(text)
        return if (blocks.isEmpty()) kindOf(text) != Kind.OTHER else blocks.any { it.kind != Kind.OTHER }
    }

    private fun source(name: String, code: String, kind: Kind = kindOf(code)): ForgeSource = when {
        kind == Kind.HTML -> ForgeSource("$name.html", if (SCRIPT.containsMatchIn(code)) DOM else STATIC, code)
        kind == Kind.CSS -> source(name, "<style>\n$code\n</style>\n", Kind.HTML)
        // Greift das Skript auf die Seite zu, braucht es auch eine. Der Worker-Modus hat keine.
        DOM_USE.containsMatchIn(code) -> ForgeSource("$name.html", DOM, "<!doctype html>\n<body>\n<script>\n${inScript(code)}\n</script>\n")
        else -> ForgeSource("$name.js", WORKER, code)
    }

    private fun kindOf(code: String): Kind = when {
        code.trimStart().startsWith("<") && TAG.containsMatchIn(code) || PAGE_LINE.containsMatchIn(code) -> Kind.HTML
        // Vor den Tags, denn JavaScript enthält oft HTML in Zeichenketten.
        JS_HINT.containsMatchIn(code) -> Kind.JS
        TAG.containsMatchIn(code) -> Kind.HTML
        CSS_RULE.containsMatchIn(code) -> Kind.CSS
        else -> Kind.OTHER
    }

    /** Beim Markieren im Chat geraten leicht Sätze vor oder hinter die Seite. */
    private fun wholePage(text: String): String {
        val start = PAGE.find(text)?.range?.first ?: return text
        val end = text.lastIndexOf(PAGE_END, ignoreCase = true)
        return if (end > start) text.substring(start, end + PAGE_END.length) else text.substring(start)
    }

    /** Alle Codeblöcke. Fehlt das Ende (abgebrochene Antwort), reicht der letzte bis zum Schluss. */
    private fun blocks(text: String): List<Block> {
        val result = ArrayList<Block>()
        var fence: MatchResult? = null
        val code = ArrayList<String>()
        fun close() {
            val (indent, _, language) = fence!!.destructured
            // In Aufzählungen ist der ganze Block eingerückt.
            val body = code.joinToString("\n") { line -> if (line.startsWith(indent)) line.substring(indent.length) else line.trimStart() }
            val label = language.lowercase().substringBefore(':')
            val kind = if (label in VAGUE) kindOf(body) else LANGUAGES[label] ?: Kind.OTHER
            if (body.isNotBlank()) result += Block(kind, body)
            fence = null
            code.clear()
        }
        for (line in text.lineSequence()) {
            val open = fence
            if (open == null) {
                fence = FENCE.matchEntire(line)
            } else if (endsBlock(line.trim(), open.groupValues[2])) {
                close()
            } else {
                code += line
            }
        }
        if (fence != null) close()
        return result
    }

    private fun endsBlock(line: String, fence: String): Boolean =
        line.length >= fence.length && line.all { it == fence[0] }

    /** Setzt getrennt gelieferte Dateien in die Seite ein, aber nur, wenn sie dort fehlen. */
    private fun merge(html: String, css: List<String>, js: List<String>): String {
        var page = html
        if (css.isNotEmpty() && (LOCAL_STYLE.containsMatchIn(page) || !STYLE.containsMatchIn(page))) {
            page = insert(LOCAL_STYLE.replace(page, ""), "</head>", atStart = true, "<style>\n${css.joinToString("\n\n")}\n</style>\n")
        }
        if (js.isNotEmpty() && (LOCAL_SCRIPT.containsMatchIn(page) || !INLINE_SCRIPT.containsMatchIn(page))) {
            val module = LOCAL_SCRIPT.findAll(page).any { MODULE.containsMatchIn(it.value) }
            val tag = if (module) "<script type=\"module\">" else "<script>"
            // Ans Ende, auch wenn der Verweis oben stand: Mit "defer" lief die Datei erst nach dem Aufbau der Seite.
            page = insert(LOCAL_SCRIPT.replace(page, ""), "</body>", atStart = false, "$tag\n${js.joinToString("\n\n") { inScript(it) }}\n</script>\n")
        }
        return page
    }

    private fun insert(page: String, before: String, atStart: Boolean, part: String): String {
        val at = page.lastIndexOf(before, ignoreCase = true)
        return when {
            at >= 0 -> page.substring(0, at) + part + page.substring(at)
            atStart -> part + page
            else -> page.trimEnd() + "\n" + part
        }
    }

    /** "</script>" in einer Zeichenkette würde das Skript mitten im Code beenden. */
    private fun inScript(code: String): String = code.replace("</script", "<\\/script", ignoreCase = true)

    /**
     * Text für den Chat: Code und Konsolenausgabe je als Block. Endet mit einem Zeilenumbruch, damit
     * die eigene Frage nicht am Zaun klebt. Höchstens [max] Zeichen; bei Überlänge verliert die Ausgabe
     * ihren Anfang. Null, wenn schon der Code nicht passt.
     */
    fun forChat(code: String?, mode: String, log: String?, max: Int): String? {
        val parts = ArrayList<String>()
        if (code != null) parts += fenced(code.trimEnd(), if (mode == WORKER) "js" else "html")
        if (log != null) {
            val head = "Ausgabe beim Ausführen:\n"
            val used = parts.sumOf { it.length + 1 } + head.length
            var text = log.trimEnd()
            val room = max - used - fenced("", "text").length - text.fenceLength()
            if (room < text.length) text = CUT + text.takeLast((room - CUT.length).coerceAtLeast(0))
            parts += head + fenced(text, "text")
        }
        return parts.joinToString("\n").takeIf { it.length <= max }
    }

    private const val CUT = "… (Anfang gekürzt)\n"

    private fun String.fenceLength(): Int = maxOf(3, (Regex("`+").findAll(this).maxOfOrNull { it.value.length } ?: 0) + 1)

    /** Der Zaun ist länger als jede Folge von ` im Text, sonst endet der Block mittendrin. */
    private fun fenced(text: String, language: String): String {
        val fence = "`".repeat(text.fenceLength())
        return "$fence$language\n$text\n$fence\n"
    }
}
