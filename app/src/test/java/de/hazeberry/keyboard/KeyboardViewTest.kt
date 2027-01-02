package de.hazeberry.keyboard

import android.content.pm.PackageInfo
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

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
