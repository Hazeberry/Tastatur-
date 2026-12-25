package de.hazeberry.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileComposeTest {

    private fun part(name: String, text: String?) = Part(name, text, problem = if (text == null) "x" else null)

    // ------------------------------------------------------------------ Vorlagen lesen

    @Test
    fun defaultTemplates() {
        val t = FileCompose.parseTemplates(FileCompose.DEFAULT_TEMPLATES)
        assertEquals(listOf("Zusammenfassen", "Analysieren", "Fragen finden"), t.map { it.name })
        // Die Abfrage steht hinter dem Inhalt, also "oben" und nicht "folgenden".
        assertTrue(t.all { it.text.contains("Text oben") && !it.text.contains("folgend") && !it.text.contains("===") })
    }

    @Test
    fun customTemplatesWithManyLinesAndCrLf() {
        val source = "=== Übersetzen\r\nÜbersetze ins Englische.\r\nBehalte die Absätze.\r\n\r\n===  Kurz  \r\nSag es in einem Satz.\r\n"
        val t = FileCompose.parseTemplates(source)
        assertEquals(
            listOf(
                QueryTemplate("Übersetzen", "Übersetze ins Englische.\nBehalte die Absätze."),
                QueryTemplate("Kurz", "Sag es in einem Satz.")
            ),
            t
        )
    }

    @Test
    fun headerLineIsForgiving() {
        // Ohne Leerzeichen, eingerückt, mit === am Ende. Eine Linie nur aus === gehört zum Text.
        val t = FileCompose.parseTemplates("===Knapp\nA\n  === Eingerückt ===\nTitel\n=====\nB\n==== a = b\nC")
        assertEquals(
            listOf(QueryTemplate("Knapp", "A"), QueryTemplate("Eingerückt", "Titel\n=====\nB"), QueryTemplate("a = b", "C")),
            t
        )
    }

    @Test
    fun templatesWithoutTextAreSkipped() {
        val source = "\n\n=== Leer\n\n=== Gut\nText\n=== Auch leer"
        assertEquals(listOf(QueryTemplate("Gut", "Text")), FileCompose.parseTemplates(source))
    }

    @Test
    fun textWithoutHeadingIsNeverLost() {
        assertEquals(
            listOf(QueryTemplate("Abfrage", "Fasse zusammen.\nKurz.")),
            FileCompose.parseTemplates("  Fasse zusammen.\nKurz.  \n")
        )
        // Auch dann nicht, wenn danach eine Vorlage mit Namen dazukommt.
        assertEquals(
            listOf(QueryTemplate("Abfrage", "Fasse zusammen."), QueryTemplate("Neu", "Text")),
            FileCompose.parseTemplates("Fasse zusammen.\n\n=== Neu\nText")
        )
        assertTrue(FileCompose.parseTemplates("").isEmpty())
        assertTrue(FileCompose.parseTemplates(" \n\t ").isEmpty())
    }

    @Test
    fun markdownHeadingsStayInsideTheQuery() {
        val text = "## Rolle\nDu bist Entwickler.\n\n## Aufgabe\nPrüfe den Code.\n### Format\n# Tabelle"
        assertEquals(listOf(QueryTemplate("Code-Review", text)), FileCompose.parseTemplates("=== Code-Review\n$text"))
        // Auch ganz ohne Kopfzeile bleibt eine gegliederte Abfrage eine einzige.
        assertEquals(listOf(QueryTemplate("Abfrage", text)), FileCompose.parseTemplates(text))
    }

    @Test
    fun namesAreNeverMixedUp() {
        val start = "Übersetzen ins Englische, formeller Ton, für" // über 40 gleiche Zeichen
        val t = FileCompose.parseTemplates("=== $start Kunden\nK1\n=== $start Kollegen\nK2\n=== Doppelt\nD1\n=== Doppelt\nD2\n=== Doppelt\nD3")
        assertEquals("K2", FileCompose.find(t, "$start Kollegen")?.text)
        assertEquals(listOf("Doppelt", "Doppelt (2)", "Doppelt (3)"), t.drop(2).map { it.name })
        for (q in t) assertEquals(q, FileCompose.find(t, q.name))
    }

    @Test
    fun atMostThirtyTemplates() {
        val many = (1..50).joinToString("\n") { "=== V$it\nText $it" }
        assertEquals(FileCompose.MAX_TEMPLATES, FileCompose.parseTemplates(many).size)
    }

    @Test
    fun findByName() {
        val t = FileCompose.parseTemplates(FileCompose.DEFAULT_TEMPLATES)
        assertEquals("Analysieren", FileCompose.find(t, "Analysieren")?.name)
        assertNull(FileCompose.find(t, ""))
        assertNull(FileCompose.find(t, null))
        assertNull(FileCompose.find(t, "gibt es nicht"))
    }

    // ------------------------------------------------------------------ Zusammensetzen

    @Test
    fun filesComeFirstThenSeparatorThenQuery() {
        val q = QueryTemplate("Z", "Fasse zusammen.")
        assertEquals(
            "[Datei: a.txt]\nAlpha\n\n[Datei: b.md]\nBeta\n\n———\n\nFasse zusammen.",
            FileCompose.build(q, listOf(part("a.txt", "Alpha"), part("b.md", "Beta")), forceHeaders = false)
        )
    }

    @Test
    fun singleFileHeaderFollowsSetting() {
        val one = listOf(part("a.txt", "Alpha"))
        assertEquals("Alpha", FileCompose.build(null, one, forceHeaders = false))
        assertEquals("[Datei: a.txt]\nAlpha", FileCompose.build(null, one, forceHeaders = true))
        assertEquals("Alpha\n\n———\n\nQ", FileCompose.build(QueryTemplate("n", "Q"), one, forceHeaders = false))
    }

    @Test
    fun filesWithoutTextAreIgnoredAndNoFilesMeansEmpty() {
        val mixed = listOf(part("kaputt.pdf", null), part("a.txt", "Alpha"))
        assertEquals("Alpha", FileCompose.build(null, mixed, false))
        assertEquals("", FileCompose.build(QueryTemplate("n", "Q"), listOf(part("kaputt.pdf", null)), false))
        assertEquals("", FileCompose.build(QueryTemplate("n", "Q"), emptyList(), false))
    }

    // ------------------------------------------------------------------ Zeichengrenze

    @Test
    fun limitIsSharedInOrder() {
        val parts = listOf(part("a", "a".repeat(6)), part("kaputt", null), part("b", "b".repeat(6)), part("c", "c"))
        val fitted = FileCompose.fit(parts, 10)
        assertEquals(listOf("aaaaaa", null, "bbbb", null), fitted.map { it.text })
        assertEquals(listOf(false, false, true, false), fitted.map { it.truncated })
        assertEquals("x", fitted[1].problem) // der eigene Grund bleibt
        assertEquals(DocumentReader.REASON_NO_ROOM, fitted[3].problem)
        // Ohne a passt alles.
        assertEquals(parts.drop(1), FileCompose.fit(parts.drop(1), 10))
        assertEquals(listOf(part("a", "aaaa")), FileCompose.fit(listOf(part("a", "aaaa")), 4))
    }

    @Test
    fun limitNeverBreaksEmoji() {
        assertEquals("ab", FileCompose.fit(listOf(part("a", "ab🚀cd")), 3).single().text)
    }

    // ------------------------------------------------------------------ Hinweise

    @Test
    fun notesNameEverythingThatIsMissing() {
        val archive = Part(
            "a.zip", "Text", truncated = true,
            children = listOf(
                Part("lang.txt", "Text", truncated = true),
                part("ok.txt", "Text"),
                Part("innen.zip", "Text", children = listOf(part("ok.txt", "Text"), part("kaputt.docx", null)))
            )
        )
        val cutLater = Part("b.zip", "Text", truncated = true, children = listOf(part("ok.txt", "Text")))
        val scan = Part("scan.pdf", "Text", missing = "Seiten fehlen")
        assertEquals(
            listOf(
                "• a.zip › lang.txt: gekürzt (höchstens 100.000 Zeichen insgesamt)",
                "• b.zip: gekürzt (höchstens 100.000 Zeichen insgesamt)",
                "• a.zip › innen.zip › kaputt.docx: x",
                "• scan.pdf: Seiten fehlen",
                "• weg.txt: x"
            ),
            FileCompose.notes(listOf(archive, cutLater, scan, part("gut.txt", "Text"), part("weg.txt", null)), 100_000)
        )
        assertTrue(FileCompose.notes(listOf(part("gut.txt", "Text")), 100_000).isEmpty())
    }

    @Test
    fun archiveThatIsCutLaterIsNamedAsAWhole() {
        // Beim Lesen wurde nur die letzte Datei gekürzt, beim Verteilen trifft es das ganze Archiv.
        val archive = Part(
            "a.zip", "x".repeat(100), truncated = true,
            children = listOf(part("eins.txt", "x"), Part("zwei.txt", "x", truncated = true))
        )
        val fitted = FileCompose.fit(listOf(part("gross.txt", "x".repeat(60)), archive), 100)
        assertEquals(listOf("• a.zip: gekürzt (höchstens 100 Zeichen insgesamt)"), FileCompose.notes(fitted, 100))
    }

    // ------------------------------------------------------------------ Vorschau

    @Test
    fun previewCutsAtLineBoundaryAndNeverBreaksEmoji() {
        assertEquals("kurz", FileCompose.preview("kurz"))
        val lines = (1..100).joinToString("\n") { "Zeile $it" }
        val p = FileCompose.preview(lines, 50)
        assertTrue(p, p.endsWith("\n…"))
        assertTrue(p, p.length <= 53)
        assertTrue(p, !p.removeSuffix("\n…").endsWith(" ") && lines.startsWith(p.removeSuffix("\n…")))
        // Surrogatpaar genau an der Grenze
        val emoji = "a".repeat(9) + "🚀" + "b".repeat(50)
        val e = FileCompose.preview(emoji, 10)
        assertTrue(e, !e.contains('\uD83D') || e.contains("🚀"))
    }

    @Test
    fun germanThousands() {
        assertEquals("0", FileCompose.count(0))
        assertEquals("999", FileCompose.count(999))
        assertEquals("1.000", FileCompose.count(1000))
        assertEquals("12.345", FileCompose.count(12345))
        assertEquals("1.234.567", FileCompose.count(1234567))
    }
}
