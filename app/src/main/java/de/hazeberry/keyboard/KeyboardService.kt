package de.hazeberry.keyboard

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.icu.text.BreakIterator
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

private enum class Page { LETTERS, SYMBOLS, SYMBOLS2, EMOJI, TERMUX }
private enum class Shift { OFF, ONCE, LOCK }
private enum class Kind { LETTER, SPECIAL, ACCENT }

private class Palette(night: Boolean) {
    val background = if (night) 0xFF1A1719.toInt() else 0xFFE9E2E7.toInt()
    val key = if (night) 0xFF3A3238.toInt() else 0xFFFFFFFF.toInt()
    val keyPressed = if (night) 0xFF5B4A57.toInt() else 0xFFD8CCD5.toInt()
    val special = if (night) 0xFF2A2428.toInt() else 0xFFCFC3CC.toInt()
    val accent = 0xFF9C5C85.toInt()
    val text = if (night) 0xFFF3EDF1.toInt() else 0xFF1E1A1D.toInt()
    val hint = if (night) 0xFFB8A9B3.toInt() else 0xFF6B5E67.toInt()
}

private val EMOJIS = listOf(
    "😀", "😂", "😊", "😍", "🤔", "😅", "😉", "😎", "🙂", "😢",
    "👍", "👎", "🙏", "👏", "🔥", "✅", "❌", "⚠️", "💡", "🚀",
    "🎉", "❤️", "💬", "📌", "📎", "🔧", "🐛", "📝", "📦", "🔒"
)

/**
 * Die Tasten über den Buchstaben, solange man in FORGE tippt: Zeichen, die in HTML, CSS und JavaScript
 * am häufigsten vorkommen und sonst jedes Mal ein bis zwei Umschaltungen kosten. Paare kommen zusammen,
 * und der Cursor steht dazwischen: FORGE schließt Klammern nicht von selbst.
 */
private val CODE_KEYS = listOf("<", ">", "=", "\"\"", "()", "{}", ":", ";", "-")

/** Wonach sich die oberste Leiste richtet. Ändert sich das, wird sie neu gebaut. */
private data class Bar(val code: Boolean, val termux: Boolean, val forge: Boolean)

class KeyboardService : InputMethodService() {

    companion object {
        /** Nur für Tests: Termux-Aufrufe abfangen. */
        @Volatile
        internal var testTermux: TermuxRunner? = null

        /** So viel Text wird um den Cursor gelesen: ein Zeichen mehr, als an Termux gehen darf. */
        private const val READ_LIMIT = TermuxLogic.MAX_INPUT + 1

        private const val NO_VISIBLE_CHANGE =
            "Fertig, ohne sichtbare Änderung. ▶ lange drücken: alle Aktionen."

        /** So lange wartet eine Meldung auf die nächste sichtbare Tastatur. Danach versteht sie niemand mehr. */
        private const val MESSAGE_WAIT_MS = 3 * 60 * 1000L

        /** Manche Apps geben für ihr Textfeld nur die Art an (etwa mehrzeilig) und vergessen die Klasse. */
        private const val NO_CLASS = 0

        /** So lange muss man ⇧ oder eine Taste mit Langdruck halten. */
        private const val LONG_PRESS_MS = 450L

        /** Ist diese Tastatur gerade die ausgewählte? */
        fun isSelected(context: Context): Boolean =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                .orEmpty().startsWith("${context.packageName}/")
    }

    private lateinit var store: SignatureStore
    private lateinit var palette: Palette
    private lateinit var sound: KeySound

    private var keysContainer: LinearLayout? = null
    private var statusView: TextView? = null
    private var shiftKey: KeyView? = null
    private val letterKeys = mutableListOf<KeyView>()

    private var page = Page.LETTERS
    private var shift = Shift.OFF
    private var lastShiftTap = 0L

    /** Solange ⇧ gehalten wird: War sie vorher schon an? Kam schon ein Buchstabe? */
    private var shiftWasOn = false
    private var typedWhileShiftHeld = false
    private val lockShift = Runnable {
        if (store.haptics) shiftKey?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        setShift(Shift.LOCK)
    }

    private var messageView: TextView? = null
    private val hideMessage = Runnable { messageView?.visibility = View.GONE }

    /** Meldung, die auf die nächste sichtbare Tastatur wartet, und seit wann. */
    private var waitingMessage: String? = null
    private var waitingSince = 0L

    /** Das Feld, in dem zuletzt eine Nachricht stand. Ist es wieder leer, wurde sie gesendet. */
    private var filledField: String? = null

    // ------------------------------------------------------------------ Termux-Zustand
    private val termux: TermuxRunner by lazy { testTermux ?: TermuxClient(this) }

    /** Was der Nutzer zuletzt selbst getippt hat (für Kürzel; nie Text aus Apps, Dateien oder Skripten). */
    private val typedBuffer = StringBuilder()

    /** Kürzel, auf deren Ersatztext die Tastatur gerade wartet. */
    private val openTriggers = ArrayList<OpenTrigger>()

    /** Zählt jedes Eingabefeld, das Android meldet. Eine eigene Kennung dafür gibt es nicht. */
    private var inputSession = 0

    /** Laufende Termux-Aufrufe und der Name des letzten, für die Statuszeile. */
    private var termuxJobs = 0
    private var termuxLabel: String? = null

    /** Laufende Aktionen mit ihrem Ziel. Wer ungeduldig noch einmal ▶ tippt, startet sie nicht doppelt. */
    private val runningActions = HashSet<Pair<String, TermuxTarget>>()

    /** Aktionsliste aus Termux (null = wird geladen) bzw. Fehlermeldung dazu. */
    private var termuxActions: List<String>? = null
    private var termuxActionsError: String? = null

    /** So wurde die Leiste gebaut. */
    private var bar = Bar(code = false, termux = false, forge = false)

    override fun onCreate() {
        super.onCreate()
        store = SignatureStore(this)
        palette = Palette(isNight())
        sound = KeySound(this, store)
        sound.prepare()
    }

    override fun onDestroy() {
        sound.release()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        setInputView(onCreateInputView())
    }

    // ------------------------------------------------------------------ Oberfläche

    override fun onCreateInputView(): View {
        palette = Palette(isNight())

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
            setPadding(dp(4), dp(2), dp(4), dp(8))
        }
        bar = wantedBar()
        val keys = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(if (bar.code) codeRow() else statusRow())
        container.addView(keys)

        // Liegt über der untersten Tastenreihe und nimmt keine Berührungen an: Man kann weitertippen.
        val message = TextView(this).apply {
            tag = "message"
            textSize = 14f
            setTextColor(palette.background)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(palette.text)
            }
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }

        keysContainer = keys
        messageView = message
        render()
        refreshStatus()

        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        return FrameLayout(this).apply {
            addView(container, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, wrap))
            addView(
                message,
                FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                    .apply { setMargins(dp(6), 0, dp(6), dp(8)) }
            )
        }
    }

    private fun wantedBar() = Bar(inForge(), store.termuxEnabled, store.forgeKey)

    /** Links, wann die Signatur kommt, rechts die Sondertasten. */
    private fun statusRow(): LinearLayout {
        val status = TextView(this).apply {
            setTextColor(palette.hint)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            // Neben fünf Tasten ist es eng: zwei Zeilen, und die Schrift wird kleiner, bevor etwas fehlt.
            setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, TypedValue.COMPLEX_UNIT_SP)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(4), 0)
        }
        statusView = status
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(status, LinearLayout.LayoutParams(0, dp(36), 1f))
        val width = if (bar.termux || bar.forge) 46 else 52
        if (bar.termux) {
            // Tippen: Standard-Aktion. Lange drücken: Liste aller Aktionen.
            row.addView(smallKey("▶", width, onLongPress = { showTermuxPage() }) { runDefaultAction() })
        }
        if (bar.forge) row.addView(smallKey("</>", width) { openForge() })
        row.addView(smallKey("📁", width) { openFilePicker() })
        row.addView(smallKey("Sig", width) { insertSignatureManually() })
        // Tippen: zurück zur vorigen Tastatur. Lange drücken: Liste aller Tastaturen.
        row.addView(smallKey("🌐", width, onLongPress = { showKeyboardPicker() }) { switchKeyboard() })
        return row
    }

    /** In FORGE steht hier, was beim Programmieren ständig fehlt. So breit wie die Buchstaben darunter. */
    private fun codeRow(): LinearLayout {
        statusView = null
        fun move(code: Int) {
            typedBuffer.setLength(0) // Davor steht jetzt etwas anderes, also kein Kürzel mehr.
            sendDownUpKeyEvents(code)
        }
        val keys = CODE_KEYS.map { s ->
            key(s, 1f, Kind.SPECIAL) {
                onChar(s)
                if (s.length == 2) move(KeyEvent.KEYCODE_DPAD_LEFT)
            }
        } + key("←", 1f, Kind.SPECIAL, repeat = true) { move(KeyEvent.KEYCODE_DPAD_LEFT) } +
            key("→", 1f, Kind.SPECIAL, repeat = true) { move(KeyEvent.KEYCODE_DPAD_RIGHT) }
        keys.forEach { it.layoutParams.height = dp(32) }
        return row(keys)
    }

    private fun render() {
        val keys = keysContainer ?: return
        keys.removeAllViews()
        letterKeys.clear()
        shiftKey = null

        when (page) {
            Page.LETTERS -> {
                keys.addView(row("qwertzuiopü".map { letterKey(it) }))
                keys.addView(row("asdfghjklöä".map { letterKey(it) }))
                @SuppressLint("ClickableViewAccessibility")
                val sk = key(shiftLabel(), 1.5f, Kind.SPECIAL) {}.apply { setOnTouchListener(::onShiftTouch) }
                shiftKey = sk
                keys.addView(
                    row(
                        listOf(sk) +
                            "yxcvbnmß".map { letterKey(it) } +
                            key("⌫", 1.5f, Kind.SPECIAL, repeat = true) { backspace() }
                    )
                )
                keys.addView(bottomRow("123") { setPage(Page.SYMBOLS) })
                refreshShiftKey()
            }

            Page.SYMBOLS -> {
                keys.addView(row("1234567890".map { charKey(it.toString()) }))
                keys.addView(row("@#€%&-+()/".map { charKey(it.toString()) }))
                keys.addView(
                    row(
                        listOf(key("=\\<", 1.5f, Kind.SPECIAL) { setPage(Page.SYMBOLS2) }) +
                            "*\"':;!?".map { charKey(it.toString()) } +
                            key("⌫", 1.5f, Kind.SPECIAL, repeat = true) { backspace() }
                    )
                )
                keys.addView(bottomRow("ABC") { setPage(Page.LETTERS) })
            }

            Page.SYMBOLS2 -> {
                keys.addView(row("[]{}<>^~|\\".map { charKey(it.toString()) }))
                keys.addView(row("§`=_+-#\$*&".map { charKey(it.toString()) }))
                keys.addView(
                    row(
                        listOf(key("123", 1.5f, Kind.SPECIAL) { setPage(Page.SYMBOLS) }) +
                            ".,?!'\";".map { charKey(it.toString()) } +
                            key("⌫", 1.5f, Kind.SPECIAL, repeat = true) { backspace() }
                    )
                )
                keys.addView(bottomRow("ABC") { setPage(Page.LETTERS) })
            }

            Page.TERMUX -> renderTermuxPage(keys)

            Page.EMOJI -> {
                EMOJIS.chunked(10).forEach { chunk ->
                    keys.addView(row(chunk.map { e -> key(e, 1f, Kind.LETTER) { type(e) } }))
                }
                keys.addView(
                    row(
                        listOf(
                            key("ABC", 2f, Kind.SPECIAL) { setPage(Page.LETTERS) },
                            key("␣", 4f, Kind.LETTER) { onChar(" ") },
                            key("⌫", 2f, Kind.SPECIAL, repeat = true) { backspace() }
                        )
                    )
                )
            }
        }
    }

    private fun bottomRow(switchLabel: String, onSwitch: () -> Unit): LinearLayout {
        val items = mutableListOf<View>()
        items += key(switchLabel, 1.5f, Kind.SPECIAL) { onSwitch() }
        items += key("☺", 1.2f, Kind.SPECIAL) { setPage(Page.EMOJI) }
        items += charKey(",")
        items += key("␣", 4f, Kind.LETTER) { onChar(" ") }
        items += charKey(".")
        items += key("⏎", 1.6f, Kind.ACCENT) { enter() }
        return row(items)
    }

    private fun row(views: List<View>): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it) }
    }

    private fun key(
        label: String,
        weight: Float = 1f,
        kind: Kind = Kind.LETTER,
        repeat: Boolean = false,
        onLongPress: (() -> Unit)? = null,
        onTap: () -> Unit
    ): KeyView = KeyView(label, weight, kind, repeat, onLongPress, onTap)

    private fun charKey(s: String): KeyView = key(s, 1f, Kind.LETTER) { onChar(s) }

    private fun letterKey(c: Char): KeyView {
        val k = key(shiftedText(c), 1f, Kind.LETTER) { onLetter(c) }
        k.letter = c
        letterKeys += k
        return k
    }

    private fun smallKey(
        label: String,
        widthDp: Int = 52,
        onLongPress: (() -> Unit)? = null,
        onTap: () -> Unit
    ): KeyView {
        val k = key(label, 1f, Kind.SPECIAL, onLongPress = onLongPress, onTap = onTap)
        k.textSize = 14f
        k.layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(32)).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        }
        return k
    }

    private fun makeBackground(kind: Kind): StateListDrawable {
        val base = when (kind) {
            Kind.LETTER -> palette.key
            Kind.SPECIAL -> palette.special
            Kind.ACCENT -> palette.accent
        }
        fun shape(color: Int) = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(color)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), shape(palette.keyPressed))
            addState(intArrayOf(), shape(base))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private inner class KeyView(
        label: String,
        weight: Float,
        private val kind: Kind,
        private val repeat: Boolean,
        private val onLongPress: (() -> Unit)?,
        private val onTap: () -> Unit
    ) : TextView(this@KeyboardService) {

        private var longPressed = false
        private val longPress = Runnable {
            longPressed = true
            if (store.haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPress?.invoke()
        }

        private val soundKey = when (label) {
            "␣" -> SoundKey.SPACE
            "⏎" -> SoundKey.ENTER
            "⌫" -> SoundKey.DELETE
            else -> SoundKey.LETTER
        }

        var letter: Char? = null

        private val repeater = object : Runnable {
            override fun run() {
                onTap()
                this@KeyView.postDelayed(this, 45)
            }
        }

        init {
            text = label
            gravity = Gravity.CENTER
            textSize = if (kind == Kind.LETTER) 20f else 16f
            setTextColor(if (kind == Kind.ACCENT) 0xFFFFFFFF.toInt() else palette.text)
            background = makeBackground(kind)
            layoutParams = LinearLayout.LayoutParams(0, dp(50), weight).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            setOnTouchListener { v, event -> handleTouch(v, event) }
        }

        private fun handleTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    sound.down(soundKey)
                    if (store.haptics) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (onLongPress != null) {
                        // Mit Langdruck: erst beim Loslassen entscheiden, was gemeint war.
                        longPressed = false
                        this@KeyView.postDelayed(longPress, LONG_PRESS_MS)
                    } else {
                        onTap()
                        if (repeat) this@KeyView.postDelayed(repeater, 380)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    sound.up(soundKey)
                    this@KeyView.removeCallbacks(repeater)
                    if (onLongPress != null) {
                        this@KeyView.removeCallbacks(longPress)
                        if (!longPressed) onTap()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    this@KeyView.removeCallbacks(repeater)
                    this@KeyView.removeCallbacks(longPress)
                }
            }
            return true
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(repeater)
            removeCallbacks(longPress)
            super.onDetachedFromWindow()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun isNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun setPage(p: Page) {
        page = p
        keysContainer?.post { render() }
    }

    // ------------------------------------------------------------------ Umschalt-Taste

    private fun shiftedText(c: Char): String =
        if (shift != Shift.OFF && c != 'ß') c.uppercaseChar().toString() else c.toString()

    private fun shiftLabel(): String = if (shift == Shift.LOCK) "⇪" else "⇧"

    private fun updateLetterLabels() {
        letterKeys.forEach { k -> k.letter?.let { k.text = shiftedText(it) } }
    }

    private fun refreshShiftKey() {
        val k = shiftKey ?: return
        k.text = shiftLabel()
        k.background = makeBackground(if (shift == Shift.OFF) Kind.SPECIAL else Kind.ACCENT)
        k.setTextColor(if (shift == Shift.OFF) palette.text else 0xFFFFFFFF.toInt())
    }

    private fun setShift(s: Shift) {
        if (s == shift) return
        shift = s
        updateLetterLabels()
        refreshShiftKey()
    }

    /**
     * Antippen: Der nächste Buchstabe wird groß. Doppelt antippen oder halten: alle, bis zum nächsten
     * Antippen. Kommt beim Halten vorher schon ein Buchstabe, gilt sie wie am PC bis zum Loslassen.
     *
     * Sie wirkt schon beim Berühren. Sonst bliebe der Buchstabe klein, wenn jemand schnell tippt.
     */
    private fun onShiftTouch(key: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                key.isPressed = true
                sound.down(SoundKey.LETTER)
                if (store.haptics) key.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val now = SystemClock.uptimeMillis()
                val doubleTap = now - lastShiftTap < 350
                lastShiftTap = now
                shiftWasOn = shift == Shift.ONCE
                setShift(
                    when {
                        shift == Shift.LOCK -> Shift.OFF
                        doubleTap -> Shift.LOCK
                        else -> Shift.ONCE
                    }
                )
                if (shift == Shift.ONCE) key.postDelayed(lockShift, LONG_PRESS_MS)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                key.isPressed = false
                if (event.actionMasked == MotionEvent.ACTION_UP) sound.up(SoundKey.LETTER)
                key.removeCallbacks(lockShift)
                if (typedWhileShiftHeld) {
                    updateAutoCap()
                } else if (shiftWasOn && shift == Shift.ONCE) {
                    setShift(Shift.OFF) // Erst jetzt, denn beim Berühren konnte es noch ein Halten werden.
                }
                typedWhileShiftHeld = false
            }
        }
        return true
    }

    /** Großbuchstabe am Satzanfang, wenn das Feld das wünscht. */
    private fun updateAutoCap() {
        if (shift == Shift.LOCK || shiftKey?.isPressed == true) return
        val info = currentInputEditorInfo
        val ic = currentInputConnection
        val caps = if (info != null && ic != null && info.inputType != InputType.TYPE_NULL) {
            ic.getCursorCapsMode(info.inputType)
        } else {
            0
        }
        setShift(if (caps != 0) Shift.ONCE else Shift.OFF)
    }

    // ------------------------------------------------------------------ Eingabe

    /** Steht vor und hinter dem Cursor nichts? Null: Die App hat nicht rechtzeitig geantwortet. */
    private fun nothingAround(): Boolean? {
        val ic = currentInputConnection ?: return null
        val before = ic.getTextBeforeCursor(1, 0) ?: return null
        val after = ic.getTextAfterCursor(1, 0) ?: return null
        return before.isEmpty() && after.isEmpty()
    }

    /** Ist das Feld leer? Auch eine Markierung ist Text. Null: Die App hat nicht rechtzeitig geantwortet. */
    private fun isFieldEmpty(): Boolean? {
        val nothing = nothingAround()
        return if (nothing == true) currentInputConnection?.getSelectedText(0).isNullOrEmpty() else nothing
    }

    /** Passwortfelder werden nie gezählt und nie mit einer Signatur versehen. */
    private fun isSensitiveField(): Boolean {
        val t = currentInputEditorInfo?.inputType ?: return false
        val variation = t and InputType.TYPE_MASK_VARIATION
        return when (t and InputType.TYPE_MASK_CLASS) {
            NO_CLASS, InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** Tippt der Nutzer gerade in FORGE? Ein anderes Feld der App ist das nicht. */
    private fun inForge(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return info.packageName == packageName && info.privateImeOptions == ForgeActivity.FIELD
    }

    /**
     * Kann hier eine Nachricht stehen? Nur dort zählt die Signatur, also nicht im Code und nie bei
     * Passwörtern. Auch nicht in Feldern für Zahlen und im Terminal (TYPE_NULL): Dort wäre sie ein Befehl.
     */
    private fun isMessageField(): Boolean {
        val type = currentInputEditorInfo?.inputType ?: InputType.TYPE_NULL
        val cls = type and InputType.TYPE_MASK_CLASS
        val text = type != InputType.TYPE_NULL && (cls == InputType.TYPE_CLASS_TEXT || cls == NO_CLASS)
        return text && !isSensitiveField() && !inForge()
    }

    /** Setzt Text ein. Ist das Feld leer und die Signatur fällig, kommt sie davor. */
    private fun insertText(text: String) {
        val ic = currentInputConnection ?: return
        if (isMessageField() && nothingAround() == true) {
            store.takeDueSignature()?.let {
                ic.commitText(it + "\n\n", 1)
                refreshStatus()
            }
        }
        ic.commitText(text, 1)
        trackMessage(hasText = true)
    }

    /** Vom Nutzer getippt. Nur das zählt für Kürzel. */
    private fun type(text: String) {
        insertText(text)
        typedBuffer.append(text)
        if (typedBuffer.length > 80) typedBuffer.delete(0, typedBuffer.length - 80)
        openTriggers.forEach { it.typedOn.append(text) }
    }

    private fun onLetter(c: Char) {
        type(shiftedText(c))
        if (shiftKey?.isPressed == true) {
            typedWhileShiftHeld = true
            shiftKey?.removeCallbacks(lockShift)
        } else if (shift == Shift.ONCE) {
            setShift(Shift.OFF)
        }
    }

    internal fun onChar(s: String) {
        // Kürzel wie ";;datum": vor dem Leerzeichen prüfen, danach normal weitertippen.
        val trigger = if (s == " ") pendingTrigger() else null
        type(s)
        updateAutoCap()
        trigger?.let { runTrigger(it) }
    }

    internal fun backspace() {
        val ic = currentInputConnection ?: return
        val count = if (ic.getSelectedText(0).isNullOrEmpty()) lastCharLength(ic) else 0
        if (count > 0) {
            // Im Code verschwindet ein leeres Paar wie "()" ganz, so wie es mit einer Taste gekommen ist.
            // Mit Entf, denn aus deleteSurroundingText(1, 1) macht der Editor von FORGE eine einzelne ⌫.
            if (inForge() && "${ic.getTextBeforeCursor(1, 0)}${ic.getTextAfterCursor(1, 0)}" in CODE_KEYS) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_FORWARD_DEL)
            }
            ic.deleteSurroundingText(count, 0)
            openTriggers.forEach { it.deleted(count) }
        } else {
            ic.commitText("", 1)
        }
        typedBuffer.setLength((typedBuffer.length - count.coerceAtLeast(1)).coerceAtLeast(0))
        trackMessage()
        updateAutoCap()
    }

    /**
     * Länge des sichtbaren Zeichens vor dem Cursor. Ein Emoji besteht intern aus mehreren Zeichen;
     * wird nur das letzte gelöscht, bleibt ein kaputter Rest stehen.
     */
    private fun lastCharLength(ic: InputConnection): Int {
        val before = ic.getTextBeforeCursor(64, 0)?.toString()
        if (before.isNullOrEmpty()) return 1 // Manche Apps verraten ihren Text nicht, löschen aber trotzdem.
        val chars = BreakIterator.getCharacterInstance().apply { setText(before) }
        return chars.last() - chars.previous()
    }

    internal fun enter() {
        val ic = currentInputConnection ?: return
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val noEnterAction = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!noEnterAction &&
            action != EditorInfo.IME_ACTION_NONE &&
            action != EditorInfo.IME_ACTION_UNSPECIFIED
        ) {
            ic.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            openTriggers.forEach { it.typedOn.append('\n') }
        }
        updateAutoCap()
    }

    private fun insertSignatureManually() {
        val ic = currentInputConnection ?: return
        if (store.signature.isBlank() || isSensitiveField()) return
        ic.commitText(store.signature, 1)
        trackMessage()
        store.reset()
        refreshStatus()
    }

    /** Öffnet den Dateidialog. Das Ergebnis kommt über [FileBridge] zurück (siehe unten). */
    internal fun openFilePicker() {
        val target = currentInputEditorInfo?.packageName
        val intent = Intent(this, FilePickerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Nur in diese App wird der Dateiinhalt später eingefügt.
            .putExtra(FilePickerActivity.EXTRA_PACKAGE, target)
            // Welche Dateitypen das Eingabefeld als Anhang annimmt (oft keine).
            .putExtra(FilePickerActivity.EXTRA_MIME_TYPES, currentInputEditorInfo?.contentMimeTypes ?: emptyArray<String>())
        // Ist noch ein Dateidialog offen, holt Android nur den nach vorn. Für dieselbe App ist das gut
        // (eine Texterkennung läuft weiter), aus einer anderen App ginge die Datei an die falsche.
        if (!FilePickerActivity.isOpenFor(target)) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            showMessage("Dateidialog konnte nicht geöffnet werden.")
        }
    }

    /** Öffnet FORGE. Von dort geht es mit "In den Chat" hierher zurück, über [insertPendingFile]. */
    internal fun openForge() {
        val intent = Intent(this, ForgeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(ForgeActivity.EXTRA_PACKAGE, currentInputEditorInfo?.packageName)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            showMessage("FORGE konnte nicht geöffnet werden.")
        }
    }

    /**
     * Setzt zuvor gewählte Dateien oder Text aus FORGE ein, sobald die App, aus der 📁 oder </> kam,
     * wieder ein Eingabefeld hat. Das klappt auch, wenn die Tastatur dabei noch nicht sichtbar ist.
     */
    internal fun insertPendingFile(info: EditorInfo?) {
        val ic = currentInputConnection
        if (!FileBridge.hasPending() || info == null || ic == null) return
        if (info.inputType == InputType.TYPE_NULL) return
        // Weder in ein Passwortfeld noch in den Code. Er wartet, bis ein normales Feld kommt.
        if (!isMessageField()) return
        FileBridge.take(info.packageName)?.let { text ->
            // Mehrzeiliges beginnt in einer eigenen Zeile. Sonst klebt ein Codeblock am Text davor, und
            // kein Chat erkennt ihn als Code.
            val before = ic.getTextBeforeCursor(1, 0)
            val glued = '\n' in text && !before.isNullOrEmpty() && !before.endsWith("\n")
            insertText(if (glued) "\n$text" else text)
            updateAutoCap()
        }
        FileBridge.takeAttachments(info.packageName)?.let { list ->
            val accepted = info.contentMimeTypes.orEmpty()
            var rejected = 0
            for (a in list) {
                val fits = accepted.any { ClipDescription.compareMimeTypes(a.mime, it) }
                val ok = fits && ic.commitContent(
                    InputContentInfo(a.uri, ClipDescription(a.label, arrayOf(a.mime)), null),
                    InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                    null
                )
                if (!ok) rejected++
            }
            if (rejected > 0) {
                showMessage("Die App hat ${if (rejected == 1) "den Anhang" else "$rejected Anhänge"} nicht angenommen.")
            }
        }
    }

    /** Zurück zur vorigen Tastatur, sonst zur nächsten. Gibt es keine andere, hilft nur noch Androids Liste. */
    private fun switchKeyboard() {
        val switched = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            (switchToPreviousInputMethod() || switchToNextInputMethod(false))
        if (!switched) showKeyboardPicker()
    }

    private fun showKeyboardPicker() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    // ------------------------------------------------------------------ Termux

    /** Tippen auf ▶: die Standard-Aktion aus den Einstellungen. */
    private fun runDefaultAction() {
        val name = store.termuxAction.trim()
        if (!TermuxLogic.isValidActionName(name)) {
            showMessage("Ungültiger Name der Standard-Aktion. Bitte in den Einstellungen prüfen.")
            return
        }
        runAction(name)
    }

    /** Lange auf ▶ drücken: Aktionen aus Termux laden und als Tastenseite zeigen. */
    private fun showTermuxPage() {
        termuxActions = null
        termuxActionsError = null
        setPage(Page.TERMUX)
        startTermux("Aktionen laden", TermuxLogic.listCommand(), null) { result ->
            if (result.success) {
                termuxActions = TermuxLogic.parseActionList(result.stdout)
                if (termuxActions!!.isEmpty()) {
                    termuxActionsError = "Keine Aktionen in ~/.tastatur/aktionen. Einrichtungsskript in den Einstellungen."
                }
            } else {
                termuxActions = emptyList()
                termuxActionsError = TermuxLogic.describeFailure(result)
            }
            if (page == Page.TERMUX) render()
        }
    }

    private fun renderTermuxPage(keys: LinearLayout) {
        val actions = termuxActions
        val message = when {
            actions == null -> "Lade Aktionen aus Termux …"
            termuxActionsError != null -> termuxActionsError
            else -> null
        }
        if (message != null) {
            keys.addView(TextView(this).apply {
                text = message
                setTextColor(palette.hint)
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(16), dp(12), dp(16))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4 * 54)))
        } else {
            // Bis zu 12 Aktionen sichtbar, drei je Zeile.
            actions!!.take(12).chunked(3).forEach { chunk ->
                val views = chunk.map { name ->
                    key(name, 1f, Kind.SPECIAL) {
                        setPage(Page.LETTERS)
                        runAction(name)
                    }.apply { textSize = 14f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
                }
                keys.addView(row(views + List(3 - views.size) { spacer() }))
            }
        }
        keys.addView(
            row(
                listOf(
                    key("ABC", 2f, Kind.SPECIAL) { setPage(Page.LETTERS) },
                    key("↻", 1f, Kind.SPECIAL) { showTermuxPage() }
                )
            )
        )
    }

    private fun spacer(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
    }

    /**
     * Führt eine Aktion aus: auf der Markierung, sonst auf dem ganzen Feld. Bei leerem Feld
     * bekommt das Skript keinen Text, und seine Ausgabe wird eingefügt.
     */
    internal fun runAction(name: String) {
        val ic = currentInputConnection ?: return
        if (isSensitiveField()) {
            showMessage("Termux-Aktionen sind in Passwortfeldern gesperrt.")
            return
        }
        val target = readTarget(if (ic.getSelectedText(0).isNullOrEmpty()) TermuxMode.FIELD else TermuxMode.SELECTION)
        if (target == null) {
            showMessage("Feld nicht vollständig lesbar. Bitte den Text markieren, dann ▶.")
            return
        }
        if (target.original.length > TermuxLogic.MAX_INPUT) {
            showMessage("Zu viel Text für Termux (höchstens ${TermuxLogic.MAX_INPUT / 1000}.000 Zeichen).")
            return
        }
        val job = name to target
        if (!runningActions.add(job)) {
            showMessage("Läuft noch: $name")
            return
        }
        startTermux(name, TermuxLogic.actionCommand(name), target.original) {
            runningActions.remove(job)
            applyTermuxResult(target, it)
        }
    }

    /** Kürzel vor dem Cursor, das der Nutzer gerade selbst getippt hat, oder null. */
    private fun pendingTrigger(): TermuxTarget? {
        if (!store.termuxEnabled || !store.termuxTriggers || isSensitiveField()) return null
        val before = currentInputConnection?.getTextBeforeCursor(48, 0) ?: return null
        val token = TermuxLogic.findTrigger(before, typedBuffer) ?: return null
        return readTarget(TermuxMode.TRIGGER, ";;$token")
    }

    /** [typed]: das Kürzel, wie es vor dem Leerzeichen dastand. Ersetzt wird beides zusammen. */
    private fun runTrigger(typed: TermuxTarget) {
        val token = typed.original.removePrefix(";;")
        val open = OpenTrigger(typed.copy(original = "${typed.original} "))
        openTriggers.add(open)
        startTermux(typed.original, TermuxLogic.triggerCommand(token), null) {
            openTriggers.remove(open)
            applyTermuxResult(open.target, it, open)
        }
    }

    /**
     * Liest das Ziel eines Aufrufs, so wie es jetzt im Feld steht: beim Start und noch einmal vor
     * dem Einsetzen. Null, wenn die App es nicht eindeutig hergibt. [trigger]: was bei
     * [TermuxMode.TRIGGER] direkt vor dem Cursor stehen muss.
     */
    private fun readTarget(mode: TermuxMode, trigger: String = ""): TermuxTarget? {
        val ic = currentInputConnection ?: return null
        val before = ic.getTextBeforeCursor(READ_LIMIT, 0)?.toString() ?: return null
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        val (original, place) = when (mode) {
            TermuxMode.SELECTION -> selected to before
            TermuxMode.FIELD -> (completeFieldText(ic, before, selected) ?: return null) to ""
            TermuxMode.TRIGGER -> {
                // Eine Markierung hinter dem Kürzel würde beim Einsetzen mit überschrieben.
                if (selected.isNotEmpty() || !before.endsWith(trigger)) return null
                trigger to before.removeSuffix(trigger)
            }
        }
        val info = currentInputEditorInfo
        return TermuxTarget(info?.packageName, info?.fieldId ?: 0, inputSession, mode, original, place)
    }

    /**
     * Ganzer Text des Felds, aber nur, wenn er sicher vollständig ist, sonst null. Eine App darf
     * einen Ausschnitt liefern, auch ohne es zu melden (`hintMaxChars` ist nur eine Bitte). Deshalb
     * muss er sich mit dem Text rund um den Cursor decken.
     */
    private fun completeFieldText(ic: InputConnection, before: String, selected: String): String? {
        val extract = ic.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = READ_LIMIT }, 0)
        val text = extract?.text?.toString() ?: return null
        // Teiländerung: Anfang und Ende gesetzt. Beim ganzen Text steht der Anfang auf -1 (das Ende
        // nicht immer); manche Editoren setzen beides nie, also 0. Dann entscheidet der Vergleich.
        val partial = extract.partialStartOffset >= 0 && extract.partialEndOffset > 0
        if (extract.startOffset != 0 || partial) return null
        if (text.length > TermuxLogic.MAX_INPUT) return text // Zu lang für Termux, vollständig oder nicht.
        val after = ic.getTextAfterCursor(READ_LIMIT, 0) ?: return null
        return text.takeIf { it == "$before$selected$after" }
    }

    private fun startTermux(label: String, args: List<String>, stdin: String?, done: (TermuxResult) -> Unit) {
        termuxJobs++
        termuxLabel = label
        hideMessage.run() // Gehört zu einem früheren Aufruf.
        refreshStatus()
        termux.run(label, args, stdin) { result ->
            termuxJobs = (termuxJobs - 1).coerceAtLeast(0)
            refreshStatus()
            done(result)
        }
    }

    /**
     * Setzt das Ergebnis nur ein, wenn das Ziel noch genau so dasteht wie beim Start. Hinter einem
     * Kürzel ([open]) darf inzwischen weitergetippt worden sein.
     */
    private fun applyTermuxResult(target: TermuxTarget, result: TermuxResult, open: OpenTrigger? = null) {
        if (!result.success) {
            showMessage(TermuxLogic.describeFailure(result))
            return
        }
        val text = TermuxLogic.normalizeOutput(result.stdout)
        // Ein Kürzel darf bewusst nur Leerraum liefern (Tabulator), aber nicht gar nichts.
        val nothing = if (target.mode == TermuxMode.TRIGGER) text.isEmpty() else text.isBlank()
        if (nothing && target.original.isNotBlank()) {
            showMessage("Das Skript hat nichts ausgegeben. Der Text bleibt unverändert.")
            return
        }
        // ▶ muss sich immer melden, wenn man am Text nichts sieht. Sonst wirkt die Taste kaputt.
        val action = target.mode != TermuxMode.TRIGGER
        if (action && text == target.original) {
            showMessage(if (text.isEmpty()) "Das Feld ist leer, und das Skript hat nichts ausgegeben." else NO_VISIBLE_CHANGE)
            return
        }
        if (result.stdoutTruncated) {
            // Termux behält nur das Ende. Ohne ihren Anfang darf die Ausgabe keinen Text ersetzen.
            if (action && target.original.isNotEmpty()) {
                copyToClipboard(text, "der Anfang fehlt (zu lang)")
                return
            }
            showMessage("Ausgabe zu lang für Termux, der Anfang fehlt.")
        }

        val ic = currentInputConnection
        val expected = open?.expected() ?: target
        if (ic == null || isSensitiveField() || readTarget(target.mode, expected.original) != expected) {
            copyToClipboard(text, "das Feld hat sich geändert")
            return
        }
        val typedOn = open?.typedOn?.toString().orEmpty()
        when (target.mode) {
            TermuxMode.SELECTION -> ic.commitText(text, 1)
            TermuxMode.FIELD -> if (target.original.isEmpty()) {
                insertText(text)
            } else if (!replaceWholeField(ic, target.original, text)) {
                copyToClipboard(text, "die App lehnt das Ersetzen ab")
                return
            }
            TermuxMode.TRIGGER -> {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(expected.original.length, 0)
                ic.commitText("$text $typedOn", 1)
                ic.endBatchEdit()
                if (open != null) openTriggers.forEach { it.otherReplaced(open, "$text ") }
            }
        }
        // Das Eingesetzte hat niemand getippt, es darf also kein Kürzel auslösen.
        typedBuffer.setLength(0)
        typedBuffer.append(typedOn)
        trackMessage()
        if (typedOn.isEmpty()) updateAutoCap() // Mitten im Tippen nicht, sonst ginge ein ⇧ verloren.
        if (action && target.original.isNotEmpty() && text.trimEnd() == target.original.trimEnd()) {
            showMessage(NO_VISIBLE_CHANGE) // Nur Leerraum am Ende ist weggefallen oder dazugekommen.
        }
    }

    /**
     * Ersetzt den ganzen Text, wenn die App ihn markieren lässt. Sonst bleibt das Feld, wie es war.
     *
     * Die Rückgabe von `setSelection` sagt auf dem Gerät nur, dass der Aufruf unterwegs ist. Ob die
     * App ihn befolgt hat, zeigt erst die Markierung selbst. Kein `beginBatchEdit` darum herum:
     * Compose-Apps markieren dann erst am Ende.
     */
    private fun replaceWholeField(ic: InputConnection, original: String, text: String): Boolean {
        val start = ic.getTextBeforeCursor(READ_LIMIT, 0)?.length ?: return false
        val end = start + (ic.getSelectedText(0)?.length ?: 0)
        val selected = ic.setSelection(0, original.length) && ic.getSelectedText(0)?.toString() == original
        // Bei Ablehnung Cursor zurück: Eine halbe Markierung würde der nächste Buchstabe überschreiben.
        if (selected) ic.commitText(text, 1) else ic.setSelection(start, end)
        return selected
    }

    private fun copyToClipboard(text: String, reason: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Termux", text))
        showMessage("Ergebnis in der Zwischenablage, $reason.")
    }

    // ------------------------------------------------------------------ Meldungen

    /**
     * Zeigt eine Meldung in der Tastatur selbst. Ein Toast käme ab Android 13 nicht an: Das System
     * unterdrückt ihn bei Apps ohne Benachrichtigungsrecht, sobald sie nicht im Vordergrund sind, und
     * eine Tastatur gilt nicht als Vordergrund. Ist sie gerade zu, wartet die Meldung.
     */
    private fun showMessage(text: String) {
        val view = messageView
        if (isInputViewShown && view != null) {
            view.text = text
            view.visibility = View.VISIBLE
            view.removeCallbacks(hideMessage)
            view.postDelayed(hideMessage, 2000L + 50L * text.length) // Zeit zum Lesen
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        } else {
            waitingMessage = text
            waitingSince = SystemClock.elapsedRealtime()
        }
    }

    private fun showWaitingMessage() {
        val text = waitingMessage ?: return
        waitingMessage = null
        if (SystemClock.elapsedRealtime() - waitingSince < MESSAGE_WAIT_MS) showMessage(text)
    }

    // ------------------------------------------------------------------ Status

    private fun statusText(): String = when {
        termuxJobs > 0 -> "⏳ Termux: ${termuxLabel ?: "läuft"} …"
        FileBridge.hasPending() -> "📁 Text wartet auf ein Eingabefeld in der App"
        !store.enabled || store.signature.isBlank() -> "Signatur aus"
        store.isDue() -> "Signatur fällig: kommt vor die nächste Nachricht"
        else -> store.messagesUntilDue()?.let { "Noch $it Nachricht(en) bis zur Signatur" }
            ?: "Signatur nach Zeitplan oder per Tasker"
    }

    private fun refreshStatus() {
        statusView?.text = statusText()
    }

    // ------------------------------------------------------------------ Nachrichten erkennen

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        sound.prepare() // Vielleicht wurde in den Einstellungen ein anderer Klang gewählt.
        if (wantedBar() != bar) setInputView(onCreateInputView())
        if (!restarting) {
            val cls = (info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
            page = if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE) {
                Page.SYMBOLS
            } else {
                Page.LETTERS
            }
        }
        render()
        updateAutoCap()
        refreshStatus()
        showWaitingMessage()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        // Auch bei restarting: So melden Browser und Compose-Apps den Wechsel zu einem anderen Feld.
        // onStartInputView zählt nicht mit, denn das kommt auch beim bloßen Wieder-Einblenden.
        inputSession++
        typedBuffer.setLength(0)
        trackMessage(byApp = isChatField(attribute))
        insertPendingFile(attribute)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd
        )
        // Markiert oder Cursor deutlich zurückgesetzt: getippte Folge gilt nicht mehr für Kürzel.
        if (newSelStart != newSelEnd || oldSelStart - newSelStart > 2) typedBuffer.setLength(0)
        trackMessage(byApp = true, hasText = newSelStart != newSelEnd)
    }

    /**
     * Die Tastatur sieht den Senden-Knopf der App nicht. Als Näherung gilt: Im Feld stand eine Nachricht, und
     * die App hat es geleert ([byApp]), also wurde sie abgeschickt. Was die Tastatur selbst leert, zählt nicht.
     */
    private fun trackMessage(byApp: Boolean = false, hasText: Boolean = false) {
        val info = currentInputEditorInfo?.takeIf { isMessageField() } ?: return
        val empty = if (hasText) false else isFieldEmpty() ?: return
        // In Compose-Apps und im Browser haben alle Felder dieselbe Nummer. Die Art der Eingabe trennt sie grob.
        val field = "${info.packageName}/${info.fieldId}/${info.inputType}"
        if (!empty) {
            filledField = field
        } else if (filledField == field) {
            filledField = null
            if (byApp) {
                store.registerMessageSent()
                refreshStatus()
            }
        }
    }

    /**
     * Sieht das Feld nach einem Chat aus: mehrzeilig oder mit "Senden" auf der Eingabetaste? Meldet Android ein
     * leeres Feld neu, ist es nur dann geleert worden. In einem Formular ist es einfach das nächste Feld.
     */
    private fun isChatField(info: EditorInfo?): Boolean = info != null &&
        (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 ||
            info.imeOptions and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEND)
}
