package de.hazeberry.keyboard

import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.os.IBinder
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.InputConnection
import android.widget.TextView
import org.robolectric.Robolectric
import java.lang.reflect.Proxy

/** Verbindet die Tastatur mit einem Eingabefeld, so wie Android es vor `onStartInput` tut. */
internal fun KeyboardService.connect(connection: InputConnection, info: EditorInfo) {
    mapOf("mStartedInputConnection" to connection, "mInputEditorInfo" to info, "mInputStarted" to true)
        .forEach { (name, value) ->
            InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
        }
}

internal fun newKeyboard(): KeyboardService = Robolectric.buildService(KeyboardService::class.java).create().get()

/** Blendet die Tastatur ein. Danach läuft alles wie auf dem Gerät, auch `onStartInputView`. */
internal fun KeyboardService.open() {
    // Die Kennung des Fensters vergibt sonst das System.
    window.javaClass.getDeclaredMethod("setToken", IBinder::class.java)
        .apply { isAccessible = true }.invoke(window, Binder())
    showWindow(true)
}

internal val KeyboardService.root: View get() = window.window!!.decorView

/** Die Meldung, die gerade in der Tastatur steht, oder "". */
internal fun KeyboardService.message(): String =
    root.findViewWithTag<TextView>("message")?.takeIf { it.isShown }?.text?.toString().orEmpty()

/** Ein Eingabefeld mit Text, Cursor und Markierung, wie eine App es der Tastatur zeigt. */
internal class FakeEditor(initial: String) {
    val text = StringBuilder(initial)
    var start = initial.length
    var end = initial.length

    /** false: setSelection bleibt ohne Wirkung. Auf dem Gerät erfährt die Tastatur davon nichts ([claimsSelection]). */
    var selectionAccepted = true
    var claimsSelection = false

    /** So viele Zeichen am Ende lässt die App aus, wenn sie einen Bereich markieren soll. */
    var selectionCut = 0

    /** Davor zeigt die App der Tastatur nichts, etwa nur den aktuellen Absatz eines Dokuments. */
    var visibleFrom = 0

    /** false: Die App ist beschäftigt und antwortet auf keine Frage nach dem Text. */
    var answers = true

    /** false: Die App liefert gar keinen Auszug. */
    var extractsText = true
    var extractedTextOverride: ExtractedText? = null

    /** Wie Compose: Änderungen in einer Sammelbearbeitung wirken erst an deren Ende. */
    var defersBatch = false
    private var batchDepth = 0
    private val deferred = ArrayList<() -> Unit>()

    private fun edit(change: () -> Unit): Boolean {
        if (defersBatch && batchDepth > 0) deferred.add(change) else change()
        return true
    }

    val connection: InputConnection = Proxy.newProxyInstance(
        InputConnection::class.java.classLoader, arrayOf(InputConnection::class.java)
    ) { _, m, a ->
        when (m.name.takeIf { answers || !it.startsWith("get") }) {
            "commitText" -> edit {
                val s = (a[0] as CharSequence).toString()
                text.replace(start, end, s); start += s.length; end = start
            }
            "setSelection" -> {
                if (selectionAccepted) edit {
                    start = a[0] as Int
                    end = a[1] as Int
                    if (end > start) end -= selectionCut
                }
                selectionAccepted || claimsSelection
            }
            "deleteSurroundingText" -> edit {
                val n = minOf(a[0] as Int, start)
                text.delete(start - n, start); start -= n; end -= n
            }
            "getTextBeforeCursor" -> text.substring(maxOf(visibleFrom, start - (a[0] as Int)), start)
            "getTextAfterCursor" -> text.substring(end, minOf(text.length, end + (a[0] as Int)))
            // Rechnet wie Android selbst: groß am Satzanfang, wenn das Feld das wünscht.
            "getCursorCapsMode" -> TextUtils.getCapsMode(text, start, a[0] as Int)
            "getSelectedText" -> if (start == end) null else text.substring(start, end)
            "getExtractedText" -> if (!extractsText) null else extractedTextOverride ?: extract(text.substring(visibleFrom))
            "sendKeyEvent" -> {
                val e = a[0] as KeyEvent
                if (e.action == KeyEvent.ACTION_DOWN) when (e.keyCode) {
                    KeyEvent.KEYCODE_ENTER -> edit { text.replace(start, end, "\n"); start++; end = start }
                    KeyEvent.KEYCODE_FORWARD_DEL -> edit { text.delete(end, minOf(text.length, end + 1)) }
                    KeyEvent.KEYCODE_DPAD_LEFT -> edit { start = maxOf(0, start - 1); end = start }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> edit { end = minOf(text.length, end + 1); start = end }
                }
                true
            }
            "beginBatchEdit" -> { batchDepth++; true }
            "endBatchEdit" -> {
                if (--batchDepth == 0) { deferred.forEach { it() }; deferred.clear() }
                true
            }
            else -> when (m.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                else -> null
            }
        }
    } as InputConnection

    /** Auszug, wie ihn Chrome und Compose für den ganzen Text liefern: nur der Anfang steht auf -1. */
    fun extract(content: String) = ExtractedText().apply {
        text = content
        startOffset = visibleFrom
        partialStartOffset = -1
        partialEndOffset = content.length
        selectionStart = start - visibleFrom
        selectionEnd = end - visibleFrom
    }

    fun clear() { text.setLength(0); start = 0; end = 0 }

    override fun toString() = text.toString()
}
