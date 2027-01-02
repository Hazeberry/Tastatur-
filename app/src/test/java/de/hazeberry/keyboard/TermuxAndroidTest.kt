package de.hazeberry.keyboard

import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Binder
import android.os.Bundle
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import java.time.Duration

/** Termux-Anbindung auf dem simulierten Android: Aufruf, Rückgabe, Taste, Kürzel, Schutzregeln. */
@RunWith(RobolectricTestRunner::class)
class TermuxAndroidTest {

    private val context get() = RuntimeEnvironment.getApplication()

    /** Termux-Ersatz: merkt sich Aufrufe, der Test beantwortet sie. */
    private class FakeTermux : TermuxRunner {
        class Call(val label: String, val args: List<String>, val stdin: String?, val callback: (TermuxResult) -> Unit)
        val calls = ArrayList<Call>()
        override fun run(label: String, args: List<String>, stdin: String?, callback: (TermuxResult) -> Unit) {
            calls.add(Call(label, args, stdin, callback))
        }
        fun answer(stdout: String, exit: Int = 0, stderr: String = "", truncated: Boolean = false) =
            calls.removeAt(0).callback(TermuxResult(stdout, stderr, exit, TermuxResult.RESULT_OK, null, truncated))
    }

    private lateinit var fake: FakeTermux

    /** Die zuletzt geöffnete Tastatur. */
    private lateinit var opened: KeyboardService

    @Before
    fun setUp() {
        fake = FakeTermux()
        KeyboardService.testTermux = fake
        SignatureStore(context).apply { termuxEnabled = true; termuxTriggers = true; termuxAction = "standard" }
    }

    @After
    fun tearDown() {
        KeyboardService.testTermux = null
        FileBridge.clear()
        assertEquals("Ab Android 13 kommt ein Toast der Tastatur nicht an", 0, ShadowToast.shownToastCount())
    }

    /** Offene Tastatur in diesem Feld. */
    private fun keyboard(editor: FakeEditor, type: Int = InputType.TYPE_CLASS_TEXT): KeyboardService {
        val service = newKeyboard()
        val info = EditorInfo().apply { packageName = "com.example.chat"; inputType = type; fieldId = 42 }
        connect(service, editor, info)
        service.open()
        opened = service
        return service
    }

    private fun connect(service: KeyboardService, editor: FakeEditor, info: EditorInfo, restarting: Boolean = false) {
        service.connect(editor.connection, info)
        service.onStartInput(info, restarting)
    }

    private fun clipboardText(): String? =
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .primaryClip?.getItemAt(0)?.text?.toString()

    private fun message(): String = opened.message()

    private fun typeChars(service: KeyboardService, s: String) = s.forEach { service.onChar(it.toString()) }

    // ------------------------------------------------------------------ Aktionen

    @Test
    fun actionReplacesWholeField() {
        val editor = FakeEditor("hallo welt")
        keyboard(editor).runAction("standard")
        val call = fake.calls.single()
        assertEquals(listOf("${TermuxLogic.ACTIONS_DIR}/standard"), call.args)
        assertEquals("hallo welt", call.stdin)
        fake.answer("HALLO WELT\n")
        assertEquals("HALLO WELT", editor.toString())
    }

    @Test
    fun actionReplacesOnlySelection() {
        val editor = FakeEditor("eins zwei drei").apply { start = 5; end = 9 }
        keyboard(editor).runAction("grossbuchstaben")
        assertEquals("zwei", fake.calls.single().stdin)
        fake.answer("ZWEI\n")
        assertEquals("eins ZWEI drei", editor.toString())
    }

    @Test
    fun emptyFieldInsertsOutput() {
        val editor = FakeEditor("")
        keyboard(editor).runAction("vorlage")
        assertEquals("", fake.calls.single().stdin)
        fake.answer("Sehr geehrte Damen und Herren,\n")
        assertEquals("Sehr geehrte Damen und Herren,", editor.toString())
    }

    @Test
    fun changedTextGoesToClipboardInstead() {
        val editor = FakeEditor("Entwurf")
        keyboard(editor).runAction("standard")
        editor.text.append(" geändert") // Nutzer tippt weiter, während Termux arbeitet
        editor.start = editor.text.length; editor.end = editor.start
        fake.answer("ERGEBNIS\n")
        assertEquals("Entwurf geändert", editor.toString())
        assertEquals("ERGEBNIS", clipboardText())
        assertTrue(message().contains("Zwischenablage"))
    }

    @Test
    fun emptyOutputNeverDeletesText() {
        val editor = FakeEditor("wichtiger Text")
        keyboard(editor).runAction("kaputt")
        fake.answer("")
        assertEquals("wichtiger Text", editor.toString())
        assertTrue(message().contains("nichts ausgegeben"))
    }

    /** „standard“ gibt ordentlichen Text unverändert zurück. Ohne Meldung sähe es so aus, als täte ▶ nichts. */
    @Test
    fun resultWithoutVisibleChangeIsReported() {
        val same = FakeEditor("Hallo Welt").apply { start = 5; end = 5 }
        keyboard(same).runAction("standard")
        fake.answer("Hallo Welt\n")
        assertEquals("Hallo Welt", same.toString())
        assertEquals("Der Cursor bleibt, wo er war", 5, same.start)
        assertTrue(message().contains("ohne sichtbare Änderung"))

        // Nur das Leerzeichen am Ende fällt weg. Auch das sieht niemand.
        val trailing = FakeEditor("Hallo Welt ")
        keyboard(trailing).runAction("standard")
        fake.answer("Hallo Welt")
        assertEquals("Hallo Welt", trailing.toString())
        assertTrue(message().contains("ohne sichtbare Änderung"))

        // Eine Markierung bleibt stehen, damit man gleich eine andere Aktion darauf anwenden kann.
        val selection = FakeEditor("eins zwei drei").apply { start = 5; end = 9 }
        keyboard(selection).runAction("standard")
        fake.answer("zwei")
        assertEquals("zwei", selection.text.substring(selection.start, selection.end))
        assertTrue(message().contains("ohne sichtbare Änderung"))
        assertNull(clipboardText())

        // Wo man es sieht, braucht es keine Meldung.
        val visible = FakeEditor("hallo")
        keyboard(visible).runAction("grossbuchstaben")
        fake.answer("HALLO\n")
        assertEquals("HALLO", visible.toString())
        assertEquals("", message())
    }

    @Test
    fun unchangedResultNeedsNoClipboardWhenUserTypedOn() {
        val editor = FakeEditor("Entwurf")
        keyboard(editor).runAction("standard")
        editor.text.append(" zwei"); editor.start = editor.text.length; editor.end = editor.start
        fake.answer("Entwurf\n")
        assertEquals("Entwurf zwei", editor.toString())
        assertNull(clipboardText())
        assertTrue(message().contains("ohne sichtbare Änderung"))
    }

    @Test
    fun emptyFieldWithoutOutputIsReportedAndKeepsSignatureDue() {
        val store = SignatureStore(context).apply { enabled = true; signature = "SIGNATUR"; pending = true }
        val editor = FakeEditor("")
        keyboard(editor).runAction("standard")
        fake.answer("")
        assertEquals("Ohne Ausgabe kommt auch keine Signatur ins Feld", "", editor.toString())
        assertTrue("Die Signatur bleibt für die nächste Nachricht fällig", store.isDue())
        assertTrue(message().contains("Feld ist leer"))
    }

    /** Termux braucht einen Moment, da tippt man leicht ein zweites Mal auf ▶. */
    @Test
    fun secondTapDoesNotRunTheSameActionAgain() {
        val editor = FakeEditor("hallo  welt")
        val service = keyboard(editor)
        service.runAction("standard")
        service.runAction("standard")
        assertEquals(1, fake.calls.size)
        assertTrue(message().contains("Läuft noch"))
        fake.answer("hallo welt\n")
        assertEquals("hallo welt", editor.toString())
        assertNull(clipboardText())

        // Eine andere Aktion darf daneben laufen, und danach geht auch dieselbe wieder.
        service.runAction("standard")
        service.runAction("liste")
        assertEquals(listOf("standard", "liste"), fake.calls.map { it.label })
        fake.answer("", exit = 1, stderr = "Fehler")
        fake.answer("", exit = 1, stderr = "Fehler")
        service.runAction("standard")
        assertEquals("Auch nach einem Fehler", 1, fake.calls.size)
    }

    /** Termux schickt von zu langer Ausgabe nur das Ende. Damit darf kein Text ersetzt werden. */
    @Test
    fun truncatedOutputNeverReplacesText() {
        val whole = FakeEditor("langer Text")
        keyboard(whole).runAction("standard")
        fake.answer("Ende A", truncated = true)
        assertEquals("langer Text", whole.toString())
        assertEquals("Ende A", clipboardText())

        val selection = FakeEditor("langer Text").apply { start = 7 }
        keyboard(selection).runAction("standard")
        fake.answer("Ende B", truncated = true)
        assertEquals("langer Text", selection.toString())
        assertEquals("Ende B", clipboardText())
        assertTrue(message().contains("der Anfang fehlt"))

        // Ins leere Feld geht nichts verloren, also einsetzen und nur Bescheid sagen.
        val empty = FakeEditor("")
        keyboard(empty).runAction("vorlage")
        fake.answer("Ende C", truncated = true)
        assertEquals("Ende C", empty.toString())
        assertTrue(message().contains("der Anfang fehlt"))

        // Bei einem Kürzel auch nicht: Ersetzt wird nur das Kürzel selbst.
        val shortcut = FakeEditor("")
        typeChars(keyboard(shortcut), ";;lang ")
        fake.answer("Ende D", truncated = true)
        assertEquals("Ende D ", shortcut.toString())
    }

    @Test
    fun scriptErrorIsShown() {
        val editor = FakeEditor("x")
        keyboard(editor).runAction("standard")
        fake.answer("", exit = 1, stderr = "curl: (6) Could not resolve host")
        assertEquals("x", editor.toString())
        assertEquals("Skript-Fehler: curl: (6) Could not resolve host", message())
    }

    @Test
    fun passwordFieldsAreLocked() {
        val editor = FakeEditor("geheim")
        keyboard(editor, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).runAction("standard")
        assertTrue(fake.calls.isEmpty())
        assertTrue(message().contains("Passwortfeldern"))
    }

    // ------------------------------------------------------------------ Kürzel

    @Test
    fun triggerAfterSpaceIsReplaced() {
        val editor = FakeEditor("Heute ist ")
        val service = keyboard(editor)
        typeChars(service, ";;datum ")
        val call = fake.calls.single()
        assertEquals(listOf(TermuxLogic.TRIGGER_SCRIPT, "datum"), call.args)
        assertNull(call.stdin)
        fake.answer("16.11.2026\n")
        assertEquals("Heute ist 16.11.2026 ", editor.toString())
    }

    @Test
    fun triggerNotFiredForPrefilledTextOrWhenOff() {
        val editor = FakeEditor("Vorgabe ;;datum")
        typeChars(keyboard(editor), " ")
        assertTrue("Von der App vorgegebener Text darf nichts auslösen", fake.calls.isEmpty())

        SignatureStore(context).termuxTriggers = false
        val other = FakeEditor("")
        typeChars(keyboard(other), ";;datum ")
        assertTrue(fake.calls.isEmpty())
        assertEquals(";;datum ", other.toString())
    }

    @Test
    fun shortcutIsReplacedWhenUserTypedOn() {
        val editor = FakeEditor("Es ist  am Montag").apply { start = 7; end = 7 }
        val service = keyboard(editor)
        typeChars(service, ";;zeit ")
        typeChars(service, "Uhr.") // weitergetippt, bevor Termux antwortet
        service.backspace()
        service.enter()
        typeChars(service, "Los")
        fake.answer("14:05\n")
        assertEquals("Es ist 14:05 Uhr\nLos am Montag", editor.toString())
        assertEquals("Der Cursor bleibt hinter dem Getippten", "Es ist 14:05 Uhr\nLos".length, editor.start)
        assertNull(clipboardText())
    }

    /** Nur was die Tastatur selbst dahinter getippt hat, darf sie beim Ersetzen neu schreiben. */
    @Test
    fun shortcutStaysWhenOtherTextFollows() {
        val editor = FakeEditor("")
        val service = keyboard(editor)
        typeChars(service, ";;zeit Uhr")
        editor.text.append(" @Name"); editor.start = editor.text.length; editor.end = editor.start
        fake.answer("14:05\n")
        assertEquals(";;zeit Uhr @Name", editor.toString())
        assertEquals("14:05", clipboardText())
    }

    /** Das erste Ergebnis verschiebt den Text rund um das zweite Kürzel. Die Reihenfolge ist offen. */
    @Test
    fun twoShortcutsInARowAreBothReplaced() {
        for (secondFirst in listOf(false, true)) {
            val editor = FakeEditor("Am ")
            typeChars(keyboard(editor), ";;datum um ;;zeit los")
            if (secondFirst) fake.calls.reverse()
            fake.answer(if (secondFirst) "14:05\n" else "25.12.2026\n")
            typeChars(opened, "!")
            fake.answer(if (secondFirst) "25.12.2026\n" else "14:05\n")
            assertEquals("Am 25.12.2026 um 14:05 los!", editor.toString())
        }
        assertNull(clipboardText())
    }

    /** Das erste Ergebnis kommt, während das zweite Kürzel erst halb dasteht. */
    @Test
    fun shortcutTypedDuringReplacementStillRuns() {
        val editor = FakeEditor("")
        val service = keyboard(editor)
        typeChars(service, ";;datum ;;ze")
        fake.answer("25.12.2026\n")
        typeChars(service, "it ")
        assertEquals(listOf(TermuxLogic.TRIGGER_SCRIPT, "zeit"), fake.calls.single().args)
        fake.answer("14:05\n")
        assertEquals("25.12.2026 14:05 ", editor.toString())
    }

    /** Dasselbe Kürzel steht zweimal da, und der Cursor sitzt inzwischen hinter dem falschen. */
    @Test
    fun sameShortcutAtAnotherPlaceUsesClipboard() {
        val editor = FakeEditor(";;zeit und ")
        typeChars(keyboard(editor), ";;zeit ")
        editor.start = 7; editor.end = 7
        fake.answer("14:05\n")
        assertEquals(";;zeit und ;;zeit ", editor.toString())
        assertEquals("14:05", clipboardText())
    }

    /** Der Text vor dem Cursor stimmt noch, aber dahinter ist etwas markiert. Das würde überschrieben. */
    @Test
    fun shortcutDoesNotOverwriteNewSelection() {
        val editor = FakeEditor("um  am Bahnhof").apply { start = 3; end = 3 }
        typeChars(keyboard(editor), ";;zeit ")
        editor.end = editor.text.length
        fake.answer("14:05\n")
        assertEquals("um ;;zeit  am Bahnhof", editor.toString())
        assertEquals("14:05", clipboardText())
    }

    @Test
    fun typedShortcutStillRunsAfterFileImport() {
        val editor = FakeEditor("")
        val service = keyboard(editor)
        val info = service.currentInputEditorInfo
        FileBridge.put("Import", info.packageName)
        service.onStartInput(info, false)
        typeChars(service, " ;;datum ")
        assertEquals(listOf(TermuxLogic.TRIGGER_SCRIPT, "datum"), fake.calls.single().args)
        fake.answer("16.11.2026\n")
        assertEquals("Import 16.11.2026 ", editor.toString())
    }

    /** Auch was ein Skript ausgibt, hat der Nutzer nicht getippt. */
    @Test
    fun shortcutInScriptOutputDoesNotRun() {
        val empty = FakeEditor("")
        val service = keyboard(empty)
        service.runAction("vorlage")
        fake.answer("Heute: ;;datum\n")
        typeChars(service, " ")
        assertEquals("Heute: ;;datum ", empty.toString())

        val filled = FakeEditor("")
        val other = keyboard(filled)
        typeChars(other, "am  ;;datum")
        other.runAction("standard")
        fake.answer("am ;;datum\n")
        typeChars(other, " ")
        assertEquals("am ;;datum ", filled.toString())
        assertTrue(fake.calls.isEmpty())
    }

    /** Hat die Aktion nichts geändert, steht dort weiter das selbst getippte Kürzel. */
    @Test
    fun typedShortcutStillRunsAfterActionWithoutChange() {
        val editor = FakeEditor("")
        val service = keyboard(editor)
        typeChars(service, "am ;;datum")
        service.runAction("standard")
        fake.answer("am ;;datum\n")
        typeChars(service, " ")
        assertEquals(listOf(TermuxLogic.TRIGGER_SCRIPT, "datum"), fake.calls.single().args)
        fake.answer("25.12.2026\n")
        assertEquals("am 25.12.2026 ", editor.toString())
    }

    @Test
    fun importedShortcutDoesNotRunWhenSpaceIsTyped() {
        val editor = FakeEditor("")
        val service = keyboard(editor)
        val info = service.currentInputEditorInfo
        FileBridge.put("Import ;;datum", info.packageName)
        service.onStartInput(info, false)
        assertEquals("Import ;;datum", editor.toString())

        typeChars(service, " ")
        assertEquals("Import ;;datum ", editor.toString())
        assertEquals("Aufrufe nach Dateiimport", 0, fake.calls.size)
    }

    @Test
    fun movingToAnIdenticalSelectionUsesClipboard() {
        val editor = FakeEditor("eins eins").apply { start = 0; end = 4 }
        val service = keyboard(editor)
        service.runAction("standard")
        assertEquals("eins", fake.calls.single().stdin)

        editor.start = 5
        editor.end = 9
        service.onUpdateSelection(0, 4, 5, 9, -1, -1)
        fake.answer("EINS")

        assertEquals("eins eins", editor.toString())
        assertEquals("EINS", clipboardText())
    }

    @Test
    fun differentInputSessionWithSameFieldIdUsesClipboard() {
        val original = FakeEditor("eins").apply { start = 0; end = 4 }
        val service = keyboard(original)
        service.runAction("standard")
        assertEquals("eins", fake.calls.single().stdin)

        val anotherField = FakeEditor("eins").apply { start = 0; end = 4 }
        val previousInfo = service.currentInputEditorInfo
        val newInfo = EditorInfo().apply {
            packageName = previousInfo.packageName
            inputType = previousInfo.inputType
            fieldId = previousInfo.fieldId
        }
        connect(service, anotherField, newInfo)
        fake.answer("EINS")

        assertEquals("eins", original.toString())
        assertEquals("eins", anotherField.toString())
        assertEquals("EINS", clipboardText())
    }

    /** Im Browser und in Compose-Apps kommt der Wechsel zu einem anderen Feld nur als Neustart an. */
    @Test
    fun restartedInputUsesClipboard() {
        val original = FakeEditor("eins").apply { start = 0 }
        val service = keyboard(original)
        service.runAction("standard")
        val anotherField = FakeEditor("eins").apply { start = 0 }
        connect(service, anotherField, service.currentInputEditorInfo, restarting = true)
        fake.answer("EINS")
        assertEquals("eins", anotherField.toString())
        assertEquals("EINS", clipboardText())
    }

    /** Tastatur nur aus- und wieder eingeblendet: Es ist noch dasselbe Feld. */
    @Test
    fun reopenedKeyboardStillGetsResult() {
        val editor = FakeEditor("Entwurf")
        val service = keyboard(editor)
        service.runAction("standard")
        service.onStartInputView(service.currentInputEditorInfo, false)
        fake.answer("ERGEBNIS")
        assertEquals("ERGEBNIS", editor.toString())
    }

    /** Beim ganzen Feld ist die Stelle des Cursors gleichgültig, es wird ohnehin alles ersetzt. */
    @Test
    fun movedCursorStillReplacesWholeField() {
        val editor = FakeEditor("hallo welt")
        keyboard(editor).runAction("standard")
        editor.start = 5; editor.end = 5
        fake.answer("HALLO WELT")
        assertEquals("HALLO WELT", editor.toString())
    }

    // ------------------------------------------------------------------ Ganzes Feld: nur vollständig

    @Test
    fun extractedTextWithNonzeroOffsetDoesNotChangeField() {
        val editor = FakeEditor("vorne hinten").apply {
            extractedTextOverride = ExtractedText().apply {
                text = "hinten"
                startOffset = 6
                partialStartOffset = -1
                partialEndOffset = -1
                selectionStart = 6
                selectionEnd = 6
            }
        }
        keyboard(editor).runAction("standard")
        if (fake.calls.isNotEmpty()) fake.answer("HINTEN")

        assertEquals("vorne hinten", editor.toString())
    }

    @Test
    fun extractedTextWithPartialUpdateOffsetsDoesNotChangeField() {
        val editor = FakeEditor("vorne hinten").apply {
            extractedTextOverride = ExtractedText().apply {
                text = "vorne"
                startOffset = 0
                partialStartOffset = 0
                partialEndOffset = 5
                selectionStart = 12
                selectionEnd = 12
            }
        }
        keyboard(editor).runAction("standard")
        if (fake.calls.isNotEmpty()) fake.answer("VORNE")

        assertEquals("vorne hinten", editor.toString())
    }

    /** Kein Auszug, oder einer, dem hinten etwas fehlt, ohne dass die App es sagt. */
    @Test
    fun missingOrSilentlyShortenedExtractStartsNothing() {
        val none = FakeEditor("vorne hinten").apply { extractsText = false }
        keyboard(none).runAction("standard")
        assertTrue(message().contains("nicht vollständig lesbar"))

        for (cursor in listOf(0, 5, 12)) {
            val short = FakeEditor("vorne hinten").apply { start = cursor; end = cursor }
            short.extractedTextOverride = short.extract("vorne")
            keyboard(short).runAction("standard")
        }
        assertTrue(fake.calls.isEmpty())
    }

    /** Auch wenn sonst alles zusammenpasst: Meldet die App selbst einen Ausschnitt, gilt das. */
    @Test
    fun extractReportedAsPartialStartsNothing() {
        val paragraph = FakeEditor("eins\neins").apply { visibleFrom = 5 }
        keyboard(paragraph).runAction("standard")

        val change = FakeEditor("vorne hinten")
        change.extractedTextOverride = change.extract("vorne hinten").apply { partialStartOffset = 0; partialEndOffset = 5 }
        keyboard(change).runAction("standard")
        assertTrue(fake.calls.isEmpty())
    }

    /** Der Auszug wird erst unvollständig, während das Skript läuft. */
    @Test
    fun extractShortenedMeanwhileUsesClipboard() {
        val editor = FakeEditor("vorne hinten")
        keyboard(editor).runAction("standard")
        editor.extractedTextOverride = editor.extract("vorne")
        fake.answer("ERGEBNIS")
        assertEquals("vorne hinten", editor.toString())
        assertEquals("ERGEBNIS", clipboardText())
    }

    /** Der Sora-Editor (in vielen Code-Apps) setzt die Angaben zu Teiländerungen nie: Beide sind 0. */
    @Test
    fun completeExtractWithoutPartialOffsetsIsAccepted() {
        val editor = FakeEditor("val x = 1").apply { extractedTextOverride = ExtractedText().apply { text = "val x = 1" } }
        keyboard(editor).runAction("standard")
        fake.answer("val x = 2")
        assertEquals("val x = 2", editor.toString())
    }

    @Test
    fun wholeFieldWorksUpToTheLimit() {
        val full = FakeEditor("x".repeat(TermuxLogic.MAX_INPUT)).apply { start = 70_000; end = 70_000 }
        keyboard(full).runAction("standard")
        assertEquals(TermuxLogic.MAX_INPUT, fake.calls.single().stdin!!.length)
        fake.answer("kurz")
        assertEquals("kurz", full.toString())

        val tooLong = FakeEditor("x".repeat(TermuxLogic.MAX_INPUT + 50_000)).apply { start = 120_000; end = 120_000 }
        keyboard(tooLong).runAction("standard")
        assertTrue(fake.calls.isEmpty())
        assertEquals("Zu viel Text für Termux (höchstens 100.000 Zeichen).", message())
    }

    /** Compose wendet Änderungen einer Sammelbearbeitung erst am Ende an, auch die Markierung. */
    @Test
    fun editorDeferringBatchesGetsResults() {
        val editor = FakeEditor("hallo welt").apply { defersBatch = true }
        val service = keyboard(editor)
        service.runAction("standard")
        fake.answer("HALLO WELT")
        assertEquals("HALLO WELT", editor.toString())
        typeChars(service, " ;;zeit ")
        fake.answer("14:05\n")
        assertEquals("HALLO WELT 14:05 ", editor.toString())
    }

    @Test
    fun editorRejectingSelectionLeavesWholeFieldUntouchedAndUsesClipboard() {
        val editor = FakeEditor("Entwurf").apply { selectionAccepted = false }
        keyboard(editor).runAction("standard")
        assertEquals("Entwurf", fake.calls.single().stdin)
        fake.answer("ERGEBNIS")

        assertEquals("Entwurf", editor.toString())
        assertEquals("ERGEBNIS", clipboardText())
    }

    /** So sieht eine Ablehnung auf dem Gerät aus: setSelection meldet Erfolg, markiert ist nichts. */
    @Test
    fun editorIgnoringSelectionLeavesWholeFieldUntouchedAndUsesClipboard() {
        val editor = FakeEditor("Entwurf").apply { selectionAccepted = false; claimsSelection = true }
        keyboard(editor).runAction("standard")
        fake.answer("ERGEBNIS")
        assertEquals("Entwurf", editor.toString())
        assertEquals("ERGEBNIS", clipboardText())
    }

    /** Bliebe die halbe Markierung stehen, würde der nächste Buchstabe sie überschreiben. */
    @Test
    fun cursorReturnsWhenEditorSelectsTooLittle() {
        val editor = FakeEditor("ein Entwurf").apply { start = 2; end = 2; selectionCut = 1 }
        keyboard(editor).runAction("standard")
        fake.answer("ERGEBNIS")
        assertEquals("ein Entwurf", editor.toString())
        assertEquals(2 to 2, editor.start to editor.end)
        assertEquals("ERGEBNIS", clipboardText())
    }

    // ------------------------------------------------------------------ Kürzel ohne Ausgabe

    @Test
    fun emptyShortcutOutputKeepsShortcutAndSpace() {
        val editor = FakeEditor("")
        val service = keyboard(editor)
        typeChars(service, ";;datum ")
        assertEquals(1, fake.calls.size)
        fake.answer("\n")

        assertEquals(";;datum ", editor.toString())
        assertTrue(message().contains("nichts ausgegeben"))
    }

    /** Leerraum ist eine Ausgabe: Ein Kürzel für den Tabulator soll funktionieren. */
    /** Der Hinweis auf ▶ gilt nur für Aktionen. Hier hat niemand ▶ getippt. */
    @Test
    fun shortcutReturningItselfShowsNoActionMessage() {
        val editor = FakeEditor("")
        typeChars(keyboard(editor), ";;echo ")
        fake.answer(";;echo\n")
        assertEquals(";;echo ", editor.toString())
        assertEquals("", message())
    }

    @Test
    fun shortcutMayInsertWhitespace() {
        val editor = FakeEditor("")
        typeChars(keyboard(editor), ";;tab ")
        fake.answer("\t\n")
        assertEquals("\t ", editor.toString())
    }

    // ------------------------------------------------------------------ Echter Client: Intent und Rückgabe

    private val service = ComponentName(TermuxLogic.PACKAGE, TermuxClient.SERVICE)

    private fun installTermux() {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = TermuxLogic.PACKAGE })
        shadowOf(context).grantPermissions(TermuxClient.PERMISSION)
        shadowOf(context).setComponentNameAndServiceForBindService(service, Binder())
    }

    /** Der Befehl, den die Tastatur schon an Termux geschickt hat. Die Verbindung davor hat keine Aktion. */
    private fun sentCommand(): Intent? =
        generateSequence { shadowOf(context).nextStartedService }.firstOrNull { it.action != null }

    /** Lässt die Verbindung zustande kommen, erst danach schickt die Tastatur den Befehl. */
    private fun nextCommand(): Intent {
        shadowOf(Looper.getMainLooper()).idle()
        return sentCommand()!!
    }

    @Test
    fun clientBuildsTermuxIntentAndReceivesResult() {
        installTermux()
        var result: TermuxResult? = null
        TermuxClient(context).run("Test", listOf("-c", "echo ok"), "eingabe") { result = it }

        val intent = nextCommand()
        assertEquals(TermuxClient.ACTION_RUN_COMMAND, intent.action)
        assertEquals(TermuxLogic.PACKAGE, intent.component!!.packageName)
        assertEquals(TermuxClient.SERVICE, intent.component!!.className)
        assertEquals(TermuxLogic.BASH, intent.getStringExtra(TermuxClient.EXTRA_PATH))
        assertEquals(listOf("-c", "echo ok"), intent.getStringArrayExtra(TermuxClient.EXTRA_ARGUMENTS)!!.toList())
        assertEquals("eingabe", intent.getStringExtra(TermuxClient.EXTRA_STDIN))
        assertEquals(TermuxLogic.HOME, intent.getStringExtra(TermuxClient.EXTRA_WORKDIR))
        assertTrue(intent.getBooleanExtra(TermuxClient.EXTRA_BACKGROUND, false))

        // So antwortet Termux: das Ergebnis-Bundle an den PendingIntent anhängen.
        @Suppress("DEPRECATION")
        val pending = intent.getParcelableExtra<PendingIntent>(TermuxClient.EXTRA_PENDING_INTENT)!!
        val reply = Intent(shadowOf(pending).savedIntent).putExtra("result", Bundle().apply {
            putString("stdout", "ok\n")
            putString("stdout_original_length", "3")
            putString("stderr", "")
            putInt("exitCode", 0)
            putInt("err", TermuxResult.RESULT_OK)
        })
        TermuxResultReceiver().onReceive(context, reply)
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(result)
        assertTrue(result!!.success)
        assertEquals("ok\n", result!!.stdout)
        assertFalse(result!!.stdoutTruncated)
    }

    /** Termux nennt die ursprüngliche Länge der Ausgabe als Text; ist sie größer, wurde gekürzt. */
    @Test
    fun clientNoticesTruncatedOutput() {
        installTermux()
        var result: TermuxResult? = null
        TermuxClient(context).run("Test", listOf("-c", "seq 99999"), null) { result = it }
        @Suppress("DEPRECATION")
        val pending = nextCommand()
            .getParcelableExtra<PendingIntent>(TermuxClient.EXTRA_PENDING_INTENT)!!
        TermuxResultReceiver().onReceive(context, Intent(shadowOf(pending).savedIntent).putExtra("result", Bundle().apply {
            putString("stdout", "99999\n")
            putString("stdout_original_length", "588888")
            putInt("exitCode", 0)
        }))
        assertTrue(result!!.success)
        assertTrue(result!!.stdoutTruncated)
    }

    @Test
    fun clientReportsMissingTermuxAndPermission() {
        var result: TermuxResult? = null
        TermuxClient(context).run("Test", listOf("-c", "true"), null) { result = it }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Termux ist nicht installiert.", result!!.errmsg)

        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = TermuxLogic.PACKAGE })
        result = null
        TermuxClient(context).run("Test", listOf("-c", "true"), null) { result = it }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(result!!.errmsg!!.contains("Berechtigung"))
        assertNull(shadowOf(context).nextStartedService)
    }

    @Test
    fun clientTimesOutOnlyWhileACallIsOpen() {
        val looper = shadowOf(Looper.getMainLooper())
        val results = ArrayList<TermuxResult>()
        TermuxClient(context).run("beantwortet", listOf("-c", "true"), null) { results.add(it) }
        looper.idle()
        assertEquals("Termux ist nicht installiert.", results.single().errmsg)
        assertEquals("Die Zeitüberschreitung muss mit der Antwort entfallen", Duration.ZERO, looper.nextScheduledTaskTime)

        installTermux()
        results.clear()
        TermuxClient(context).run("ohne Antwort", listOf("-c", "sleep 999"), null) { results.add(it) }
        looper.idleFor(Duration.ofMillis(TermuxLogic.TIMEOUT_MS - 1))
        assertTrue(results.isEmpty())
        looper.idleFor(Duration.ofMillis(1))
        assertEquals("Termux hat nicht rechtzeitig geantwortet.", results.single().errmsg)
    }

    // ------------------------------------------------------------------ Termux ist geschlossen

    private val bound get() = shadowOf(context).boundServiceConnections

    /**
     * Hat Android Termux im Hintergrund eingeschränkt, verwirft es den Start einer geschlossenen App. Solange
     * die Tastatur verbunden ist, gilt Termux als benutzt. Deshalb erst verbinden und bis zum Ergebnis halten.
     */
    @Test
    fun clientHoldsTermuxUntilTheResultIsThere() {
        installTermux()
        val results = ArrayList<TermuxResult>()
        TermuxClient(context).run("Test", listOf("-c", "true"), null) { results.add(it) }
        assertEquals(1, bound.size)
        assertNull("Noch nicht verbunden", sentCommand())

        val command = nextCommand()
        assertEquals("Verbunden, bis die Antwort da ist", 1, bound.size)
        @Suppress("DEPRECATION")
        val answer = command.getParcelableExtra<PendingIntent>(TermuxClient.EXTRA_PENDING_INTENT)!!
        TermuxResultReceiver().onReceive(context, Intent(shadowOf(answer).savedIntent).putExtra("result", Bundle()))
        assertEquals(1, results.size)
        assertEquals("Danach darf Android Termux wieder schlafen legen", 0, bound.size)
    }

    @Test
    fun clientNoticesThatTermuxDied() {
        installTermux()
        val results = ArrayList<TermuxResult>()
        TermuxClient(context).run("Test", listOf("-c", "sleep 999"), null) { results.add(it) }
        nextCommand()
        val connection = bound.single()
        connection.onServiceDisconnected(service)
        connection.onServiceConnected(service, Binder()) // Android verbindet von selbst noch einmal.
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Termux wurde beendet, bevor das Ergebnis da war.", results.single().errmsg)
        assertNull("Der Befehl darf nicht ein zweites Mal laufen", sentCommand())
        assertEquals(0, bound.size)
    }

    /** Früher hieß es in beiden Fällen "nicht installiert oder zu alt". */
    @Test
    fun clientTellsABlockedStartFromAnOldTermux() {
        installTermux()
        val refusing = object : ContextWrapper(context) {
            override fun getApplicationContext() = this
            override fun startForegroundService(service: Intent): ComponentName? = null
        }
        fun message(): String {
            val results = ArrayList<TermuxResult>()
            TermuxClient(refusing).run("Test", listOf("-c", "true"), null) { results.add(it) }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, bound.size)
            return results.single().errmsg!!
        }
        assertTrue(message().contains("Termux ist zu alt"))

        shadowOf(context.packageManager).addServiceIfNotPresent(service)
        assertTrue(message().contains("Akku"))
    }

    /** Lässt sich Termux nicht verbinden, versucht es die Tastatur wie früher auf direktem Weg. */
    @Test
    fun clientStartsTermuxEvenWithoutAConnection() {
        installTermux()
        shadowOf(context).declareComponentUnbindable(service)
        TermuxClient(context).run("Test", listOf("-c", "true"), null) {}
        assertEquals(TermuxClient.ACTION_RUN_COMMAND, nextCommand().action)
    }
}
