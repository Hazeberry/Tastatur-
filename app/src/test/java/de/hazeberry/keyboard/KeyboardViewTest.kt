package de.hazeberry.keyboard

import android.content.Context
import android.content.pm.PackageInfo
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowInputMethodManager
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CompletableFuture

/** Die offene Tastatur mit echten Berührungen: Umschalttaste, Symbolseiten, Meldungen. */
@RunWith(RobolectricTestRunner::class)
class KeyboardViewTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val editor = FakeEditor("")
    private lateinit var keyboard: KeyboardService

    @After
    fun tearDown() {
        KeyboardService.testTermux = null
    }

    private fun open(type: Int = InputType.TYPE_CLASS_TEXT) {
        audio.setStreamVolume(AudioManager.STREAM_SYSTEM, 5, 0) // Hier ist das Handy sonst stumm.
        val info = EditorInfo().apply { packageName = "com.example.chat"; inputType = type }
        keyboard = newKeyboard().apply { connect(editor.connection, info); onStartInput(info, false); open() }
        idle(1000) // Die Uhr startet hier fast bei 0, das erste Antippen von ⇧ wäre sonst ein doppeltes.
    }

    /** Wechselt bei offener Tastatur in ein anderes Feld. */
    private fun switchTo(field: EditorInfo, text: String = "") {
        editor.clear()
        editor.connection.commitText(text, 1)
        keyboard.connect(editor.connection, field)
        keyboard.onStartInput(field, false)
        keyboard.onStartInputView(field, false)
        idle()
    }

    private val chat get() = EditorInfo().apply { packageName = "com.example.chat"; inputType = InputType.TYPE_CLASS_TEXT }

    /** So meldet sich der Editor von FORGE, siehe ForgeActivity.EditorView. */
    private val forge get() = EditorInfo().apply {
        packageName = context.packageName
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        privateImeOptions = ForgeActivity.FIELD
    }

    private fun idle(millis: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    // ------------------------------------------------------------------ Finger

    private fun texts(v: View = keyboard.root): List<TextView> = when {
        !v.isShown -> emptyList()
        v is TextView -> listOf(v)
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun key(label: String): TextView = texts().first { it.text.toString().equals(label, ignoreCase = true) }

    private fun area(v: View) = Rect(0, 0, v.width, v.height)
        .also { (keyboard.root as ViewGroup).offsetDescendantRectToMyCoords(v, it) }

    /** Aufgelegte Finger in der Reihenfolge des Auflegens: Nummer, Beschriftung beim Auflegen, Ort. */
    private val fingers = ArrayList<Triple<Int, String, Rect>>()
    private var downTime = 0L

    private fun press(label: String) {
        val number = (0..9).first { n -> fingers.none { it.first == n } }
        fingers += Triple(number, label, area(key(label)))
        if (fingers.size == 1) downTime = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, fingers.lastIndex)
    }

    private fun release(label: String) {
        val index = fingers.indexOfFirst { it.second == label }
        send(MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, index)
        fingers.removeAt(index)
    }

    private fun send(single: Int, further: Int, index: Int) {
        val action = if (fingers.size == 1) single else further or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, fingers.size,
            fingers.map { MotionEvent.PointerProperties().apply { id = it.first } }.toTypedArray(),
            fingers.map { f ->
                MotionEvent.PointerCoords().apply { x = f.third.exactCenterX(); y = f.third.exactCenterY() }
            }.toTypedArray(),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        keyboard.root.dispatchTouchEvent(event)
        idle()
    }

    private fun tap(label: String) {
        press(label)
        idle(80)
        release(label)
    }

    /** Tippt auf der Buchstabenseite, samt Leertaste und Punkt. */
    private fun type(s: String) = s.forEach { tap(if (it == ' ') "␣" else it.toString()) }

    // ------------------------------------------------------------------ Tastenklang

    private val store get() = SignatureStore(context)
    private val audio get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Die Klänge seit dem letzten Aufruf: Datei und Lautstärke. */
    private fun played(): List<Pair<Int, Float>> {
        val sound = ReflectionHelpers.getField<KeySound>(keyboard, "sound")
        shadowOf(sound.handler.looper).idle()
        val pool = shadowOf(sound.pool ?: return emptyList())
        val playbacks = KeySoundStyle.entries.flatMap { it.all }
            .flatMap { file -> pool.getResourcePlaybacks(file).map { file to it } }
        pool.clearPlayed()
        assertTrue("Anderes Tempo kommt später an", playbacks.all { it.second.rate == 1f })
        return playbacks.map { (file, playback) -> file to playback.leftVolume }
    }

    private fun assertPlays(expected: List<Int>, action: () -> Unit) {
        played()
        action()
        val files = played().map { it.first }
        assertEquals("Genau ein Klang: $files", 1, files.size)
        assertTrue("${files.single()} nicht in $expected", files.single() in expected)
    }

    @Test
    fun everyKeyClicksDownAndUp() {
        open()
        val style = KeySoundStyle.RICH // So klingt es, ohne dass man etwas einstellt.
        val keys = mapOf(
            "a" to SoundKey.LETTER, "," to SoundKey.LETTER, "⇧" to SoundKey.LETTER, "Sig" to SoundKey.LETTER,
            "␣" to SoundKey.SPACE, "⏎" to SoundKey.ENTER, "⌫" to SoundKey.DELETE
        )
        for ((label, key) in keys) {
            assertPlays(style.down(key)) { press(label) }
            assertPlays(style.up(key)) { release(label) }
        }
        val pool = ReflectionHelpers.getField<KeySound>(keyboard, "sound").pool!!
        val usage = ReflectionHelpers.getField<AudioAttributes>(pool, "mAttributes").usage
        assertEquals("Auf lautlos muss Ruhe sein", AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, usage)
    }

    /** Sonst könnte man aus einer Tonaufnahme heraushören, was jemand tippt. */
    @Test
    fun soundSaysNothingAboutTheLetter() {
        open()
        for (letter in listOf("a", "m")) {
            val files = (1..80).map {
                played()
                press(letter)
                val file = played().single().first
                release(letter)
                file
            }
            assertEquals("Taste $letter", KeySoundStyle.RICH.down(SoundKey.LETTER).toSet(), files.toSet())
            assertTrue("Zweimal nacheinander derselbe Klang", files.zipWithNext().none { (a, b) -> a == b })
        }
    }

    @Test
    fun heldBackspaceClicksOnce() {
        editor.connection.commitText("x".repeat(100), 1)
        open()
        assertPlays(KeySoundStyle.RICH.down(SoundKey.DELETE)) { press("⌫"); idle(2000) }
        assertTrue("Gelöscht wird trotzdem", editor.text.length < 80)
        assertPlays(KeySoundStyle.RICH.up(SoundKey.DELETE)) { release("⌫") }
    }

    @Test
    fun silentPhoneKeepsKeysSilent() {
        open()
        audio.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
        played()
        type("ab c")
        assertEquals(emptyList<Any>(), played())
        audio.setStreamVolume(AudioManager.STREAM_SYSTEM, 5, 0)
        assertPlays(KeySoundStyle.RICH.down(SoundKey.LETTER)) { press("a") }
    }

    @Test
    fun settingsApplyInTheNextField() {
        open()
        store.keySound = KeySoundStyle.BRIGHT
        switchTo(chat)
        assertPlays(KeySoundStyle.BRIGHT.down(SoundKey.LETTER)) { press("a") }
        release("a")

        fun loudest(volume: Int): Float {
            store.keySoundVolume = volume
            played()
            repeat(20) { tap("a") }
            return played().maxOf { it.second }
        }
        assertEquals(1f, loudest(100), 0.15f)
        assertEquals(0.25f, loudest(50), 0.04f)
        assertEquals(0f, loudest(0), 0f)

        store.keySound = null
        switchTo(chat)
        played()
        type("ab c")
        assertEquals(emptyList<Any>(), played())
    }

    // ------------------------------------------------------------------ Andere Tastatur (🌐)

    /** Zählt, wie oft Android seine Liste der Tastaturen zeigen sollte. */
    @Implements(InputMethodManager::class)
    class PickerShadow : ShadowInputMethodManager() {
        companion object {
            var shown = 0
        }

        @Implementation
        fun showInputMethodPicker() {
            shown++
        }
    }

    /** Was die Tastatur beim System beantragt hat, um zu wechseln. Erlaubt wird nur, was in [granted] steht. */
    private val requests = ArrayList<String>()
    private var granted = emptySet<String>()

    private fun connectSystem() {
        val type = Class.forName("com.android.internal.inputmethod.IInputMethodPrivilegedOperations")
        val system = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, m, a ->
            if (m.name.startsWith("switchTo")) {
                requests += m.name
                @Suppress("UNCHECKED_CAST")
                (a.last() as CompletableFuture<Any>).complete(m.name in granted)
            }
            null
        }
        val operations = ReflectionHelpers.getField<Any>(keyboard, "mPrivOps")
        ReflectionHelpers.callInstanceMethod<Any>(operations, "set", ClassParameter(type, system))
        PickerShadow.shown = 0
    }

    @Test
    @Config(shadows = [PickerShadow::class])
    fun globeSwitchesToThePreviousKeyboard() {
        open()
        connectSystem()
        val previous = "switchToPreviousInputMethod"
        val next = "switchToNextInputMethod"

        granted = setOf(previous, next)
        tap("🌐")
        assertEquals(listOf(previous) to 0, requests to PickerShadow.shown)

        // Frisch eingerichtet gibt es noch keine vorige.
        requests.clear()
        granted = setOf(next)
        tap("🌐")
        assertEquals(listOf(previous, next) to 0, requests to PickerShadow.shown)

        requests.clear()
        granted = emptySet()
        tap("🌐")
        assertEquals(listOf(previous, next) to 1, requests to PickerShadow.shown)

        // Android 8 kennt den direkten Wechsel noch nicht.
        requests.clear()
        val sdk = Build.VERSION.SDK_INT
        try {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.O_MR1)
            tap("🌐")
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }
        assertEquals(emptyList<String>() to 2, requests to PickerShadow.shown)
    }

    @Test
    @Config(shadows = [PickerShadow::class])
    fun holdingGlobeShowsAllKeyboards() {
        open()
        connectSystem()
        granted = setOf("switchToPreviousInputMethod", "switchToNextInputMethod")
        press("🌐")
        idle(600)
        assertEquals("Schon beim Halten", 1, PickerShadow.shown)
        release("🌐")
        assertEquals(emptyList<String>() to 1, requests to PickerShadow.shown)
    }

    // ------------------------------------------------------------------ Löschtaste

    /** An einem echten Textfeld: Emojis bestehen intern aus bis zu elf Zeichen. */
    @Test
    fun backspaceRemovesWholeEmoji() {
        val field = EditText(context)
        val info = EditorInfo().apply { packageName = "com.example.chat" }
        val connection = field.onCreateInputConnection(info)!!
        keyboard = newKeyboard().apply { connect(connection, info); onStartInput(info, false); open() }
        idle(1000)
        for (last in listOf("b", "ä", "\n", "😅", "👍🏽", "❤️", "✅", "🇩🇪", "👨‍👩‍👧")) {
            field.setText("")
            connection.commitText("a😀$last", 1)
            tap("⌫")
            assertEquals("Nach $last", "a😀", field.text.toString())
        }
        tap("⌫"); tap("⌫"); tap("⌫")
        assertEquals("", field.text.toString())
    }

    // ------------------------------------------------------------------ Nachrichten zählen

    /** Das Feld einer Chat-App. Alle Felder einer Compose-App und alle einer Webseite haben dieselbe Nummer. */
    private val message get() = chat.apply { fieldId = 7; inputType = inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE }

    /** Ein Chat mit Signatur alle zehn Nachrichten. Gibt zurück, wie viele schon zählen. */
    private fun openChat(): () -> Int {
        FileBridge.clear()
        val store = SignatureStore(context)
        store.signature = "ZIEL"
        store.messageInterval = 10
        open()
        switchTo(message)
        return { 10 - store.messagesUntilDue()!! }
    }

    /** Die App leert das Feld und meldet das nur als neue Cursorstelle. */
    private fun clearedByApp() {
        val (start, end) = editor.start to editor.end
        editor.clear()
        keyboard.onUpdateSelection(start, end, 0, 0, -1, -1)
    }

    private fun select(start: Int, end: Int) {
        val (oldStart, oldEnd) = editor.start to editor.end
        editor.start = start; editor.end = end
        keyboard.onUpdateSelection(oldStart, oldEnd, start, end, -1, -1)
    }

    /** "Alles markieren" lässt vor und hinter der Markierung nichts übrig. Das sah aus wie ein leeres Feld. */
    @Test
    fun selectingEverythingIsNotSending() {
        val sent = openChat()
        type("hallo")
        repeat(2) { select(0, 5); select(5, 5) }
        assertEquals(0, sent())
        select(0, 5)
        keyboard.onStartInput(message, true)
        assertEquals("Auch wenn das Feld neu anfängt", 0, sent())
        clearedByApp()
        assertEquals(1, sent())
    }

    /** So melden es setText("") und das übliche Textfeld von Compose: Das Feld fängt neu an, auch verdeckt. */
    @Test
    fun fieldThatStartsAgainEmptyWasSent() {
        val sent = openChat()
        for (round in 1..3) {
            type("ok")
            editor.clear()
            keyboard.onStartInput(message, true)
            assertEquals(round, sent())
            keyboard.onUpdateSelection(2, 2, 0, 0, -1, -1)
            assertEquals("Einmal je Nachricht", round, sent())
        }
        type("ok")
        keyboard.onStartInput(message, true)
        assertEquals("Noch da, also nicht gesendet", 3, sent())
    }

    /** Manche Apps schließen erst die Tastatur und leeren das Feld danach. Zu sehen ist es erst bei der Rückkehr. */
    @Test
    fun clearedAfterLeavingCountsOnReturn() {
        val sent = openChat()
        type("ok")
        val list = EditorInfo().apply { packageName = "com.example.chat" } // kein Textfeld
        keyboard.connect(FakeEditor("").connection, list)
        keyboard.onStartInput(list, false)
        assertEquals(0, sent())
        switchTo(message)
        assertEquals(1, sent())
    }

    /** Ein Formular im Browser: Das nächste leere Feld ist keine gesendete Nachricht. */
    @Test
    fun nextFieldOfAFormIsNotSending() {
        val sent = openChat()
        fun line(action: Int) = message.apply { inputType = InputType.TYPE_CLASS_TEXT; imeOptions = action }
        fun typeAndLeave(field: EditorInfo, next: EditorInfo) {
            switchTo(field)
            type("ada")
            switchTo(next)
        }
        typeAndLeave(line(EditorInfo.IME_ACTION_NEXT), line(EditorInfo.IME_ACTION_NEXT))
        typeAndLeave(line(EditorInfo.IME_ACTION_NEXT), message)
        assertEquals(0, sent())
        switchTo(line(EditorInfo.IME_ACTION_NEXT))
        typeAndLeave(line(EditorInfo.IME_ACTION_SEND), line(EditorInfo.IME_ACTION_SEND))
        assertEquals("Einzeilig, aber mit Senden-Taste", 1, sent())
    }

    @Test
    fun deletingByHandIsNotSending() {
        val sent = openChat()
        type("ok")
        repeat(2) {
            tap("⌫")
            keyboard.onUpdateSelection(editor.start + 1, editor.start + 1, editor.start, editor.start, -1, -1)
        }
        keyboard.onStartInput(message, true)
        assertEquals(0, sent())
    }

    /** Antwortet die App nicht rechtzeitig, weiß die Tastatur nicht, ob das Feld leer ist. */
    @Test
    fun noAnswerIsNotAnEmptyField() {
        val sent = openChat()
        type("hallo")
        SignatureStore(context).pending = true
        editor.answers = false
        keyboard.onUpdateSelection(5, 5, 5, 5, -1, -1)
        keyboard.onStartInput(message, true)
        type("x")
        editor.answers = true
        assertEquals("Keine Signatur mitten im Text", "hallox", editor.toString())
        assertEquals(0, sent())
        clearedByApp()
        assertEquals(1, sent())
        type("x")
        assertEquals("ZIEL\n\nx", editor.toString())
    }

    /** Das Terminal von Termux ist für die Tastatur immer leer. Eine Signatur wäre dort ein Befehl. */
    @Test
    fun terminalGetsNoSignature() {
        val sent = openChat()
        SignatureStore(context).pending = true
        // Die zweite Art gilt mit "enforce-char-based-input" in termux.properties.
        val charByChar = InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        for (type in listOf(InputType.TYPE_NULL, charByChar, InputType.TYPE_CLASS_NUMBER)) {
            val terminal = EditorInfo().apply { packageName = TermuxLogic.PACKAGE; inputType = type }
            switchTo(terminal)
            keyboard.onChar("1")
            assertEquals("1", editor.toString())
            editor.clear()
            keyboard.onStartInput(terminal, true)
        }
        assertEquals(0, sent())
    }

    /** Gibt eine App nur "mehrzeilig" an und vergisst "Text", ist es trotzdem ein Nachrichtenfeld. */
    @Test
    fun fieldWithoutClassIsAMessageField() {
        val sent = openChat()
        val field = message.apply { inputType = InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        switchTo(field)
        type("ok")
        clearedByApp()
        assertEquals(1, sent())
        SignatureStore(context).pending = true
        type("x")
        assertEquals("ZIEL\n\nx", editor.toString())
    }

    // ------------------------------------------------------------------ FORGE

    /** Tippt man Code, zählen andere Tasten, und eine Signatur hätte dort nichts zu suchen. */
    @Test
    fun forgeGetsCodeKeysAndNoSignature() {
        FileBridge.clear()
        val store = SignatureStore(context)
        store.signature = "ZIEL"
        store.pending = true
        open()
        assertTrue(texts().any { it.text == "</>" })
        switchTo(forge)
        assertEquals("< > = \"\" () {} : ; - ← →", texts().take(11).joinToString(" ") { it.text })
        assertTrue("Die übrige Leiste macht Platz", texts().none { it.text in listOf("📁", "Sig", "</>") })

        FileBridge.put("Text für den Chat", "com.example.chat")
        FileBridge.put("Für ein Feld der App", context.packageName)
        keyboard.insertPendingFile(forge)
        tap("<"); type("p"); tap(">"); tap("←"); tap("←"); tap("="); tap("→")
        type("x")
        tap("→"); tap("{}"); type("y")
        assertEquals("<=px>{y}", editor.toString())

        // Leert man den Editor, war das keine Nachricht.
        val before = store.messagesUntilDue()
        editor.clear()
        keyboard.onUpdateSelection(5, 5, 0, 0, -1, -1)
        assertEquals(before, store.messagesUntilDue())

        FileBridge.put("Code aus FORGE", "com.example.chat")
        switchTo(chat)
        assertEquals("Zurück im Chat gilt wieder alles", "ZIEL\n\nCode aus FORGE", editor.toString())
        assertTrue(texts().any { it.text == "📁" } && texts().none { it.text == "←" })
    }

    /** ``` gilt nur am Zeilenanfang als Codeblock. */
    @Test
    fun codeBlockStartsOnItsOwnLine() {
        FileBridge.clear()
        open()
        fun arrives(text: String, field: String): String {
            FileBridge.put(text, "com.example.chat")
            switchTo(chat, field)
            return editor.toString()
        }
        val block = "```js\nf();\n```\n"
        assertEquals("Was ist falsch?\n$block", arrives(block, "Was ist falsch?"))
        assertEquals("Was ist falsch?\n$block", arrives(block, "Was ist falsch?\n"))
        assertEquals(block, arrives(block, ""))
        assertEquals("Ein Wort bleibt in der Zeile", "Name: Ada", arrives("Ada", "Name: "))
    }

    /** Das Testfeld in den Einstellungen gehört zur selben App, ist aber keins für Code. */
    @Test
    fun otherFieldsOfTheAppStayNormal() {
        open()
        switchTo(chat.apply { packageName = context.packageName })
        assertTrue(texts().any { it.text == "📁" })
    }

    /** Ein Fehltipp auf "()" ist mit einem Tipp wieder weg. Woanders löscht ⌫ immer nur ein Zeichen. */
    @Test
    fun backspaceRemovesAnEmptyPairInCode() {
        open()
        switchTo(forge, "f")
        for (pair in listOf("()", "\"\"", "{}")) {
            tap(pair); tap("⌫")
            assertEquals("f", editor.toString())
        }
        tap("()"); type("x"); tap("⌫")
        assertEquals("Erst der Inhalt", "f()", editor.toString())
        tap("→"); tap("⌫")
        assertEquals("Hinter dem Paar nur die Klammer", "f(", editor.toString())

        switchTo(chat, "()")
        editor.start = 1; editor.end = 1
        tap("⌫")
        assertEquals(")", editor.toString())
    }

    @Test
    fun heldArrowKeepsMoving() {
        open()
        switchTo(forge, "abcdefghij")
        press("←"); idle(380 + 45 * 3); release("←")
        assertEquals(5, editor.start)
        idle(500)
        assertEquals(5, editor.start)
    }

    @Test
    fun forgeKeyOpensForgeForThisChat() {
        open()
        tap("</>")
        val intent = shadowOf(context).nextStartedActivity
        assertEquals(ForgeActivity::class.java.name, intent.component!!.className)
        assertEquals("com.example.chat", intent.getStringExtra(ForgeActivity.EXTRA_PACKAGE))

        SignatureStore(context).forgeKey = false
        switchTo(chat)
        assertTrue("Lässt sich ausblenden", texts().none { it.text == "</>" })
    }

    /** Mit allen Tasten bleibt für den Text wenig Platz. Er muss trotzdem ganz zu lesen sein. */
    @Test
    @Config(qualifiers = "w411dp-h891dp-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // echte Textbreiten
    fun statusFitsNextToFiveKeys() {
        val store = SignatureStore(context)
        store.termuxEnabled = true
        FileBridge.clear()
        fun check(expected: String) {
            open()
            val status = texts().first()
            assertEquals(expected, status.text.toString())
            val layout = status.layout
            val shown = (0 until layout.lineCount).sumOf { layout.getEllipsisCount(it) }
            assertTrue("Abgeschnitten: $expected", shown == 0 && layout.lineCount <= 2 && layout.height <= status.height)
        }
        check("Signatur aus")
        store.signature = "ZIEL"
        store.pending = true
        check("Signatur fällig: kommt vor die nächste Nachricht")
        store.messageInterval = 10
        store.takeDueSignature()
        check("Noch 10 Nachricht(en) bis zur Signatur")
        FileBridge.put("Code", "com.example.other")
        check("📁 Text wartet auf ein Eingabefeld in der App")
        FileBridge.clear()
    }

    // ------------------------------------------------------------------ Umschalttaste

    @Test
    fun oneTapMakesOneLetterBig() {
        open()
        tap("⇧")
        type("okay")
        assertEquals("Okay", editor.toString())
    }

    @Test
    fun doubleTapKeepsLettersBigUntilNextTap() {
        open()
        tap("⇧"); idle(100); tap("⇧")
        type("okay so")
        tap("⇪"); idle(500)
        type("geht es")
        assertEquals("OKAY SOgeht es", editor.toString())
    }

    @Test
    fun holdingShiftKeepsLettersBigUntilNextTap() {
        open()
        press("⇧"); idle(500); release("⇧")
        type("okay so")
        // Auch wer beim Ausschalten lange drückt, schaltet aus.
        press("⇪"); idle(600); release("⇪")
        type("geht es")
        assertEquals("OKAY SOgeht es", editor.toString())
    }

    /** Am Satzanfang ist ⇧ schon von selbst an. Antippen schaltet sie aus, alles andere wirkt wie sonst. */
    @Test
    fun shiftAtSentenceStart() {
        val sentences = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        fun typed(shift: () -> Unit): String {
            editor.clear()
            open(sentences)
            shift()
            return editor.toString()
        }
        assertEquals("Okay", typed { type("okay") })
        assertEquals("okay", typed { tap("⇧"); type("okay") })
        assertEquals("OKAY", typed { tap("⇧"); idle(100); tap("⇧"); type("okay") })
        assertEquals("OKAY", typed { press("⇧"); idle(500); release("⇧"); type("okay") })
        assertEquals("OKay. So", typed { press("⇧"); type("ok"); release("⇧"); type("ay. so") })
    }

    /** Wie am PC: groß, solange ⇧ gedrückt ist, danach wieder klein. */
    @Test
    fun lettersTypedWhileHoldingShiftAreBig() {
        open()
        press("⇧")
        type("okay so")
        idle(600)
        type("x")
        release("⇧")
        type("geht es")
        assertEquals("OKAY SOXgeht es", editor.toString())
    }

    /** Wer schnell tippt, berührt den Buchstaben, bevor ⇧ losgelassen ist. */
    @Test
    fun shiftWorksOnTouch() {
        open()
        press("⇧"); press("o"); release("⇧"); release("o")
        type("kay")
        assertEquals("Okay", editor.toString())
    }

    // ------------------------------------------------------------------ Symbolseiten

    @Test
    fun paragraphSignIsThereAndNoOtherCharacterIsLost() {
        open()
        val offered = HashSet<String>()
        for (page in listOf("123", "=\\<")) {
            tap(page)
            offered += texts().map { it.text.toString() }
        }
        val expected = "§\$€@#%&-+()/*\"':;!?[]{}<>^~|\\`=_.,1234567890"
        assertEquals("", expected.filter { it.toString() !in offered })
        tap("§"); tap("\$")
        assertEquals("§\$", editor.toString())
    }

    // ------------------------------------------------------------------ Meldungen

    private fun withTermux(): ArrayList<(TermuxResult) -> Unit> {
        SignatureStore(context).termuxEnabled = true
        val answers = ArrayList<(TermuxResult) -> Unit>()
        KeyboardService.testTermux = object : TermuxRunner {
            override fun run(label: String, args: List<String>, stdin: String?, callback: (TermuxResult) -> Unit) {
                answers += callback
            }
        }
        return answers
    }

    private fun output(s: String) = TermuxResult(s, "", 0, TermuxResult.RESULT_OK, null, false)

    /** Ab Android 13 unterdrückt das System Toasts einer Tastatur. ▶ blieb deshalb ohne Termux einfach stumm. */
    @Test
    fun resultWhileTypingKeepsShift() {
        val calls = withTermux()
        SignatureStore(context).termuxTriggers = true
        open()
        "am ;;x".forEach { keyboard.onChar(it.toString()) }
        type(" um")
        tap("⇧")
        calls.single()(output("Montag\n"))
        type("b")
        assertEquals("am Montag umB", editor.toString())
    }

    @Test
    fun termuxKeySaysWhatIsMissing() {
        SignatureStore(context).termuxEnabled = true
        open()
        tap("▶"); idle()
        assertEquals("Termux ist nicht installiert.", keyboard.message())

        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = TermuxLogic.PACKAGE })
        tap("▶"); idle()
        assertTrue(keyboard.message(), keyboard.message().contains("darf Termux noch nicht steuern"))
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun messageLetsTouchesThroughAndDisappears() {
        val answers = withTermux()
        open()
        type("ok")
        tap("▶")
        answers.removeAt(0)(output("ok"))
        idle()
        assertTrue(keyboard.message().contains("ohne sichtbare Änderung"))

        val space = area(key("␣"))
        val message = area(keyboard.root.findViewWithTag("message"))
        assertTrue("Die Meldung liegt über der Leertaste", message.contains(space.centerX(), space.centerY()))
        type(" so")
        assertEquals("ok so", editor.toString())

        idle(2000)
        assertTrue("Zeit zum Lesen", keyboard.message().isNotEmpty())
        idle(5000)
        assertEquals("", keyboard.message())
    }

    @Test
    fun newRunHidesOldMessage() {
        val answers = withTermux()
        open()
        type("ok")
        tap("▶")
        answers.removeAt(0)(output("ok"))
        assertTrue(keyboard.message().isNotEmpty())
        tap("▶")
        assertEquals("", keyboard.message())
        answers.removeAt(0)(output("OK"))
        assertEquals("OK", editor.toString())
        assertEquals("", keyboard.message())
    }

    /** Tippt einen Text, startet ▶, schließt die Tastatur und lässt Termux erst dann mit einem Fehler antworten. */
    private fun failAfterClosing() {
        val answers = withTermux()
        open()
        type("ok")
        tap("▶")
        keyboard.hideWindow()
        answers.removeAt(0)(TermuxResult.failure("Fehler aus Termux"))
        assertEquals("", keyboard.message())
    }

    @Test
    fun messageWaitsForTheKeyboard() {
        failAfterClosing()
        idle(60_000)
        keyboard.showWindow(true); idle()
        assertEquals("Fehler aus Termux", keyboard.message())
        // Nur einmal, nicht bei jedem Öffnen.
        idle(10_000)
        keyboard.hideWindow()
        keyboard.showWindow(true); idle()
        assertEquals("", keyboard.message())
    }

    @Test
    fun oldMessageIsDropped() {
        failAfterClosing()
        idle(4 * 60_000)
        keyboard.showWindow(true); idle()
        assertEquals("", keyboard.message())
    }

    /** Dort kommt ein Toast an, auch bei geschlossener Tastatur. */
    @Test
    fun upToAndroid12ClosedKeyboardUsesToast() {
        val sdk = Build.VERSION.SDK_INT
        try {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.S_V2)
            failAfterClosing()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }
        assertEquals("Fehler aus Termux", ShadowToast.getTextOfLatestToast())
        keyboard.showWindow(true); idle()
        assertEquals("", keyboard.message())
    }
}
