package de.hazeberry.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vom Chat nach FORGE und zurück: welcher Code herauskommt, in welchem Modus, und wie er wieder in den Chat geht. */
class ForgeCodeTest {

    private fun open(text: String) = ForgeCode.fromText(text, "Auswahl")!!

    // ------------------------------------------------------------------ Aus dem Chat

    @Test
    fun codeWithoutFencesStaysAsItIs() {
        val html = "<!doctype html>\n<h1>Hallo</h1>\n"
        assertEquals(ForgeSource("Auswahl.html", ForgeCode.STATIC, html), open(html))
        val js = "const a = [3, 1, 2];\na.sort();\nconsole.log(a);\n"
        assertEquals(ForgeSource("Auswahl.js", ForgeCode.WORKER, js), open(js))
        // Skripte und Klick-Handler laufen nur im Modus mit JavaScript.
        assertEquals(ForgeCode.DOM, open("<p id=x></p>\n<script>\nx.textContent = 1\n</script>").mode)
        assertEquals(ForgeCode.DOM, open("<button onclick=\"zaehl()\">+</button>").mode)
        assertEquals(ForgeCode.STATIC, open("<p>Der Monat hat 30 Tage, one = eins</p>").mode)
    }

    @Test
    fun takesTheCodeOutOfAWholeAnswer() {
        val answer = "Klar, hier ist dein Skript:\n\n```js\nconsole.log(\"summe\", 1 + 1);\n```\n\nViel Spaß damit!"
        assertEquals(ForgeSource("Auswahl.js", ForgeCode.WORKER, "console.log(\"summe\", 1 + 1);"), open(answer))
        assertEquals("<h1>Hallo</h1>", open("Text\n~~~html\n<h1>Hallo</h1>\n~~~\nText").code)
        // Sprache mit Dateinamen, großgeschrieben, mit Leerzeichen
        for (info in listOf("html:index.html", "HTML", " html title=\"index.html\"")) {
            assertEquals(info, "<h1>Hallo</h1>", open("```$info\n<h1>Hallo</h1>\n```").code)
        }
        // Ohne Angabe entscheidet der Inhalt.
        assertEquals(ForgeCode.WORKER, open("```\nlet x = 5;\nconsole.log(x);\n```").mode)
        assertEquals(ForgeCode.STATIC, open("```\n<b>fett</b>\n```").mode)
    }

    @Test
    fun fencesInListsAndLongerFencesAndMissingEnds() {
        assertEquals("if (a) {\n  b();\n}", open("1. Datei anlegen:\n\n   ```js\n   if (a) {\n     b();\n   }\n   ```\n2. Starten").code)
        // Ein längerer Zaun darf kürzere enthalten.
        assertEquals("const s = `a`;\n```\nconsole.log(s);", open("````js\nconst s = `a`;\n```\nconsole.log(s);\n````").code)
        // Abgebrochene Antwort: Der letzte Block reicht bis zum Schluss.
        assertEquals("<h1>Hallo</h1>\n<p>Mitt", open("Hier:\n```html\n<h1>Hallo</h1>\n<p>Mitt").code)
        // Drei Backticks mitten in der Zeile sind kein Codeblock.
        assertEquals("```const a = 1``` ist kurz", open("```const a = 1``` ist kurz").code)
        // Windows-Zeilenenden
        assertEquals("let a = 1;\nlet b = 2;", open("Text\r\n```js\r\nlet a = 1;\r\nlet b = 2;\r\n```\r\n").code)
    }

    @Test
    fun picksTheWholeProgramNotTheSnippet() {
        val page = "<!doctype html>\n<style>b { color: red; }</style>\n<b>Spiel</b>\n<script>\nlet punkte = 0;\n</script>"
        val answer = "```bash\nnpm start, das ist hier egal, aber sehr sehr lang, länger als der ganze Rest zusammen genommen ".repeat(5) +
            "\n```\nDie Seite:\n```html\n$page\n```\nWillst du es blau, ändere:\n```css\nb { color: blue; }\n```\nund\n```js\npunkte = 5;\n```"
        // Die Seite hat schon Stil und Skript, die Schnipsel sind nur Vorschläge.
        assertEquals(ForgeSource("Auswahl.html", ForgeCode.DOM, page), open(answer))
        assertEquals("let lang = 1;\nconsole.log(lang);", open("```js\nx();\n```\n```js\nlet lang = 1;\nconsole.log(lang);\n```").code)
    }

    @Test
    fun cutsProseAroundAMarkedPage() {
        val page = "<!DOCTYPE html>\n<html>\n<body>Hallo</body>\n</html>"
        assertEquals(page, open("Hier ist die Seite:\n\n$page\n\nSag Bescheid, wenn etwas fehlt.").code)
        assertEquals("<html><p>abgeschnitten", open("Hier: <html><p>abgeschnitten").code)
    }

    // ------------------------------------------------------------------ Mehrere Dateien

    @Test
    fun joinsPageStyleAndScript() {
        val answer = """
            **index.html**
            ```html
            <!doctype html>
            <html>
            <head>
            <link rel="stylesheet" href="style.css">
            <script src="script.js" defer></script>
            </head>
            <body>
            <p id="x">Text</p>
            </body>
            </html>
            ```
            **style.css**
            ```css
            p { color: red; }
            ```
            **script.js**
            ```javascript
            document.querySelector('#x').textContent = 'Hallo </script>';
            ```
        """.trimIndent()
        val result = open(answer)
        assertEquals(ForgeCode.DOM, result.mode)
        assertEquals(
            """
            <!doctype html>
            <html>
            <head>


            <style>
            p { color: red; }
            </style>
            </head>
            <body>
            <p id="x">Text</p>
            <script>
            document.querySelector('#x').textContent = 'Hallo <\/script>';
            </script>
            </body>
            </html>
            """.trimIndent(),
            result.code
        )
    }

    @Test
    fun joinsWithoutReferencesAndKeepsModules() {
        val loose = open("```html\n<p>Hallo</p>\n```\n```css\np { color: red; }\n```\n```js\nconsole.log(1);\n```")
        assertEquals("<style>\np { color: red; }\n</style>\n<p>Hallo</p>\n<script>\nconsole.log(1);\n</script>\n", loose.code)
        assertEquals(ForgeCode.DOM, loose.mode)
        // "$" im Skript ist für die Ersetzung nichts Besonderes.
        val module = open("```html\n<body>\n<script type=\"module\" src=\"./main.js\"></script>\n</body>\n```\n```js\nconst t = `\${'$'}{1}\$0`;\n```")
        assertEquals("<body>\n\n<script type=\"module\">\nconst t = `\${'$'}{1}\$0`;\n</script>\n</body>", module.code)
        // Ein Skript aus dem Netz ist keins der gelieferten.
        val cdn = open("```html\n<script src=\"https://cdn.example.com/x.js\"></script>\n<p>x</p>\n```\n```js\nlos();\n```")
        assertTrue(cdn.code, cdn.code.startsWith("<script src=\"https://cdn.example.com/x.js\"></script>") && cdn.code.contains("los();"))
        // Eigenes Skript in der Seite: Der zweite Block ist nur ein Vorschlag.
        assertFalse(open("```html\n<p>x</p><script>a()</script>\n```\n```js\nb();\n```").code.contains("b()"))
    }

    @Test
    fun scriptThatNeedsAPageGetsOne() {
        val result = open("```js\ndocument.body.textContent = 'Hallo';\n```")
        assertEquals(ForgeSource("Auswahl.html", ForgeCode.DOM, "<!doctype html>\n<body>\n<script>\ndocument.body.textContent = 'Hallo';\n</script>\n"), result)
        // HTML in einer Zeichenkette macht aus einem Skript keine Seite.
        assertEquals(ForgeCode.WORKER, open("const s = '<b>fett</b>';\nconsole.log(s);").mode)
        assertEquals("<style>\nb { color: red; }\n</style>\n", open("```css\nb { color: red; }\n```").code)
        assertEquals("<style>\nb { color: red; }\n</style>\n", open("b { color: red; }").code)
    }

    @Test
    fun proseBeforeAFragmentDoesNotTurnItIntoAScript() {
        assertEquals(ForgeCode.DOM, open("Hier dein Zähler:\n<button id=b>0</button>\n<script>\nlet n = 0;\n</script>").mode)
        // Umgekehrt bleibt ein Skript mit HTML darin ein Skript.
        assertEquals(ForgeCode.WORKER, open("const s = `\n  <div>x</div>\n`;\nconsole.log(s);").mode)
        assertEquals(ForgeCode.STATIC, open("```xml\n<svg viewBox=\"0 0 9 9\"><circle r=\"4\"/></svg>\n```").mode)
    }

    @Test
    fun otherLanguagesAreRefused() {
        assertNull(ForgeCode.fromText("So:\n```python\nprint(1)\n```\nFertig.", "Auswahl"))
        assertNull(ForgeCode.fromText("```tsx\nconst App = () => <b>x</b>;\n```", "Auswahl"))
    }

    // ------------------------------------------------------------------ Zwischenablage

    @Test
    fun asksOnlyForRealCode() {
        for (code in listOf(
            "```js\nx\n```", "<p>Hallo</p>", "<!doctype html><title>x</title>", "const a = 1;", "function los() {}",
            "console.log('x')", "body { margin: 0; }", "liste.map(x => x + 1)",
            "for (const [k, v] of karte) {}", "document.getElementById('x')", "Text davor\n<div class=\"a\">x</div>"
        )) assertTrue(code, ForgeCode.looksLikeCode(code))
        for (text in listOf(
            "", "Hallo, wie geht es dir?", "Preis < 5 € und > 3 €", "https://example.com/a?b=c&d=e", "hazel@example.com",
            "Xk3<9z>!pQ", "A -> B => C, dann weiter", "Lass uns var und let vergleichen.", "```python\nprint(1)\n```", "[Datei: x.txt] {Notiz}",
            "Einkauf: Milch; Brot; Eier", "Die Funktion ist gut (sehr).", "val x: List<String> = listOf()", "Max <max@example.com>",
            "Lies das document.pdf bitte", "(siehe oben) => morgen", "let us in, please"
        )) assertFalse(text, ForgeCode.looksLikeCode(text))
    }

    /** Dauert rund zwei Sekunden. Sucht ein Muster immer wieder von vorn, werden daraus Minuten. */
    @Test(timeout = 20_000)
    fun hugeOddTextsDoNotHang() {
        val pieces = listOf(
            "<a ", "<", "<script src=", "<link stylesheet ", "```", "{", "a{b:", "function x", "``` `\n", "\n", "\na", " ", "let [", "x {\n"
        )
        for (piece in pieces) {
            val text = piece.repeat(200_000 / piece.length)
            ForgeCode.looksLikeCode(text)
            ForgeCode.fromText("```html\n$text\n```\n```css\nx\n```\n```js\ny\n```", "x")
        }
    }

    // ------------------------------------------------------------------ Zurück in den Chat

    @Test
    fun chatTextWithCodeAndOutput() {
        assertEquals("```html\n<b>x</b>\n```\n", ForgeCode.forChat("<b>x</b>\n", ForgeCode.DOM, null, 1000))
        assertEquals("Ausgabe beim Ausführen:\n```text\nFehler: x\n```\n", ForgeCode.forChat(null, ForgeCode.DOM, "Fehler: x", 1000))
        assertEquals(
            "```js\nlet a;\n```\n\nAusgabe beim Ausführen:\n```text\n1\n2\n```\n",
            ForgeCode.forChat("let a;", ForgeCode.WORKER, "1\n2\n", 1000)
        )
        // Backticks im Code dürfen den Block nicht beenden.
        assertEquals("````js\nlet s = `\n```\n`;\n````\n", ForgeCode.forChat("let s = `\n```\n`;", ForgeCode.WORKER, null, 1000))
    }

    @Test
    fun chatTextStaysWithinTheLimit() {
        assertNull(ForgeCode.forChat("x".repeat(990), ForgeCode.DOM, null, 1000))
        val text = ForgeCode.forChat("let a;", ForgeCode.WORKER, "Zeile\n".repeat(500) + "Fehler: am Ende", 1000)!!
        assertTrue("${text.length}", text.length in 990..1000)
        assertTrue(text, text.startsWith("```js\nlet a;\n```\n\nAusgabe beim Ausführen:\n```text\n… (Anfang gekürzt)\n"))
        assertTrue(text, text.endsWith("Fehler: am Ende\n```\n"))
        // Der Code allein passt gerade noch, für die Ausgabe ist kein Platz mehr.
        assertNull(ForgeCode.forChat("x".repeat(980), ForgeCode.DOM, "Ausgabe", 1000))
    }
}
