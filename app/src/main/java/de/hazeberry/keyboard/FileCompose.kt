package de.hazeberry.keyboard

/** Eine gespeicherte Abfrage: Name für die Auswahl, Text für den Chat. */
data class QueryTemplate(val name: String, val text: String)

/**
 * Abfrage-Vorlagen und das Zusammensetzen des Textes aus Dateien und Abfrage, ohne Android-Code.
 *
 * Vorlagen stehen in den Einstellungen als ein einziger Text, damit sich alles an einer Stelle
 * bearbeiten lässt:
 *
 *     === Zusammenfassen
 *     Fasse den Text oben in fünf Stichpunkten zusammen.
 *
 *     === Übersetzen
 *     Übersetze den Text oben ins Englische.
 *
 * Eine Zeile aus `===` und einem Namen beginnt eine Vorlage; alles bis zur nächsten solchen Zeile
 * ist ihr Text. Bewusst kein Markdown-Zeichen: Gute Abfragen bestehen oft selbst aus Abschnitten
 * mit `## Überschrift`. Text vor der ersten solchen Zeile wird eine Vorlage "Abfrage".
 */
object FileCompose {

    const val DEFAULT_TEMPLATES = """=== Zusammenfassen
Fasse den Text oben verständlich in fünf Stichpunkten zusammen. Nenne die wichtigsten Fakten und offenen Fragen.

=== Analysieren
Analysiere den Text oben. Trenne Fakten von Annahmen, zeige Widersprüche und fasse die zentralen Erkenntnisse zusammen.

=== Fragen finden
Lies den Text oben und erstelle zehn gezielte Fragen, mit denen ich die wichtigsten Inhalte überprüfen kann."""

    /** Linie zwischen Dateiinhalt und Abfrage (damit das Modell beides auseinanderhält). */
    const val SEPARATOR = "———"

    const val MAX_TEMPLATES = 30

    // ------------------------------------------------------------------ Vorlagen

    /** Vorlagen aus dem Einstellungstext lesen. Vorlagen ohne Text fallen weg. */
    fun parseTemplates(source: String): List<QueryTemplate> {
        val result = ArrayList<QueryTemplate>()
        val used = HashSet<String>()
        var name = "Abfrage"
        val body = StringBuilder()

        fun flush() {
            val text = body.toString().trim()
            if (text.isNotEmpty() && result.size < MAX_TEMPLATES) {
                // Gemerkt wird die Abfrage über ihren Namen, deshalb muss er eindeutig sein.
                var unique = name
                var i = 2
                while (!used.add(unique)) unique = "$name (${i++})"
                result.add(QueryTemplate(unique, text))
            }
            body.setLength(0)
        }

        for (line in source.lineSequence()) { // trennt auch an \r\n und \r
            val header = headerName(line)
            if (header != null) {
                flush()
                name = header
            } else {
                body.append(line).append('\n')
            }
        }
        flush()
        return result
    }

    /** "=== Name", auch ohne Leerzeichen, eingerückt oder mit === am Ende. Nur "===" ist keine. */
    private fun headerName(line: String): String? {
        val t = line.trim()
        return if (t.startsWith("===")) t.trim('=').trim().ifEmpty { null } else null
    }

    /** Die Vorlage mit diesem Namen oder null (auch bei leerem Namen = "keine Abfrage"). */
    fun find(templates: List<QueryTemplate>, name: String?): QueryTemplate? =
        if (name.isNullOrEmpty()) null else templates.firstOrNull { it.name == name }

    // ------------------------------------------------------------------ Zusammensetzen

    /**
     * Verteilt [maxChars] der Reihe nach auf die Dateien: Was nicht mehr ganz passt, wird gekürzt,
     * was gar nicht mehr passt, verliert seinen Text und nennt den Grund. Das geschieht erst hier
     * und nicht beim Lesen, damit eine abgewählte Datei Platz für die anderen macht.
     */
    fun fit(parts: List<Part>, maxChars: Int): List<Part> {
        var left = maxChars
        return parts.map { part ->
            val text = part.text ?: return@map part
            val room = left
            left -= text.length
            when {
                room <= 0 -> Part(part.name, null, problem = DocumentReader.REASON_NO_ROOM)
                text.length <= room -> part
                else -> part.copy(
                    text = DocumentReader.safeCut(text, room),
                    truncated = true,
                    // Bei einem Archiv gilt der Hinweis jetzt dem Ganzen, siehe [notes].
                    children = part.children.map { it.copy(truncated = false) }
                )
            }
        }
    }

    /** Die Dateien hintereinander. Mehrere (oder [forceHeaders]) bekommen `[Datei: name]` davor. */
    fun body(parts: List<Part>, forceHeaders: Boolean): String {
        val files = parts.filter { it.text != null }
        val headers = files.size > 1 || forceHeaders
        return files.joinToString("\n\n") { if (headers) "[Datei: ${it.name}]\n${it.text}" else it.text!! }
    }

    /**
     * Hängt die Abfrage an. Sie steht hinter dem Inhalt, weil Modelle lange Texte besser
     * bearbeiten, wenn die Frage danach kommt, und du dort direkt weitertippen kannst.
     * Ohne Dateiinhalt bleibt das Ergebnis leer.
     */
    fun withQuery(body: String, query: QueryTemplate?): String =
        if (query == null || body.isEmpty()) body else "$body\n\n$SEPARATOR\n\n${query.text}"

    fun build(query: QueryTemplate?, parts: List<Part>, forceHeaders: Boolean): String =
        withQuery(body(parts, forceHeaders), query)

    /** Hinweise, eine Zeile je Datei: erst Gekürztes, dann was fehlt. Archive samt Inhalt. */
    fun notes(parts: List<Part>, maxChars: Int): List<String> {
        val cut = ArrayList<String>()
        val missing = ArrayList<String>()
        fun visit(p: Part, prefix: String) {
            val name = prefix + p.name
            when {
                p.text == null -> if (p.children.isEmpty()) missing.add("• $name: ${p.problem ?: "nicht lesbar"}")
                // Wurde schon eine Datei im Archiv gekürzt, steht der Hinweis dort.
                p.truncated && p.children.none { it.truncated } ->
                    cut.add("• $name: gekürzt (höchstens ${count(maxChars)} Zeichen insgesamt)")
            }
            p.missing?.let { missing.add("• $name: $it") }
            p.children.forEach { visit(it, "$name › ") }
        }
        parts.forEach { visit(it, "") }
        return cut + missing
    }

    // ------------------------------------------------------------------ Anzeige

    /** Anfang des Textes für die Vorschau, an einer Zeilengrenze gekürzt, wenn möglich. */
    fun preview(text: String, maxChars: Int = 700): String {
        if (text.length <= maxChars) return text
        var cut = DocumentReader.safeCut(text, maxChars)
        val lineEnd = cut.lastIndexOf('\n')
        if (lineEnd > maxChars / 2) cut = cut.substring(0, lineEnd)
        return cut.trimEnd() + "\n…"
    }

    /** Zahl mit deutschem Tausenderpunkt: 12345 -> "12.345". */
    fun count(n: Int): String = n.toString().reversed().chunked(3).joinToString(".").reversed()
}
