package de.hazeberry.keyboard

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.UUID

private const val EXAMPLE_SIGNATURE =
    "[Erinnerung an das Ziel]\n" +
        "Wir bauen eine GitHub Action, die bei jedem Push auf main die Tests ausführt " +
        "und bei Erfolg ein Release-Artefakt erzeugt.\n" +
        "Regeln: nur YAML in .github/workflows, keine Secrets außer GITHUB_TOKEN, Node 20.\n" +
        "Stand: Test-Job läuft, Release-Job fehlt noch.\n" +
        "Bleib bei diesem Ziel und frag nach, wenn etwas unklar ist."

class SettingsActivity : Activity() {

    private companion object {
        const val REQUEST_TERMUX = 7
    }

    private lateinit var store: SignatureStore
    private lateinit var sound: KeySound
    private lateinit var systemStatus: TextView
    private lateinit var counterStatus: TextView
    private lateinit var enabledSwitch: Switch
    private lateinit var signatureField: EditText

    /** Signatur, wie sie zuletzt geladen oder gespeichert wurde, siehe [saveValues]. */
    private var knownSignature = ""
    private lateinit var messagesField: EditText
    private lateinit var minutesField: EditText
    private lateinit var soundButton: Button
    private lateinit var hapticsSwitch: Switch
    private lateinit var fileHeaderSwitch: Switch
    private lateinit var filePreviewSwitch: Switch
    private lateinit var queriesField: EditText
    private lateinit var lastQueryButton: Button
    private lateinit var forgeKeySwitch: Switch
    private lateinit var termuxSwitch: Switch
    private lateinit var termuxTriggerSwitch: Switch
    private lateinit var termuxActionField: EditText
    private lateinit var termuxStatus: TextView
    private lateinit var tokenField: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SignatureStore(this)
        sound = KeySound(this, store)
        setContentView(buildUi())
        loadValues()
    }

    override fun onDestroy() {
        sound.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        loadSignature()
        refreshStatus()
    }

    override fun onPause() {
        saveValues()
        super.onPause()
    }

    // ------------------------------------------------------------------ Aufbau

    private fun buildUi(): View {
        systemStatus = TextView(this).apply { textSize = 15f }
        counterStatus = TextView(this).apply { textSize = 15f }
        enabledSwitch = Switch(this).apply { text = "Signatur automatisch einfügen" }
        hapticsSwitch = Switch(this).apply { text = "Vibration beim Tippen" }
        fileHeaderSwitch = Switch(this).apply { text = "Dateinamen über den Inhalt setzen" }
        filePreviewSwitch = Switch(this).apply { text = "Vorschau vor dem Einfügen" }
        queriesField = input("Abfragen", multiline = true).apply {
            minLines = 8
            setHorizontallyScrolling(false)
        }
        forgeKeySwitch = Switch(this).apply { text = "Taste </> in der Leiste" }
        termuxSwitch = Switch(this).apply { text = "Termux-Anbindung (Taste ▶)" }
        termuxTriggerSwitch = Switch(this).apply { text = "Kürzel wie ;;datum (nach der Leertaste)" }
        termuxActionField = input("Standard-Aktion beim Tippen auf ▶ (z. B. standard)")
        termuxStatus = TextView(this).apply { textSize = 15f }
        signatureField = input("Signatur (Ziel, Regeln, Stand)", multiline = true)
        messagesField = input("Nach wie vielen Nachrichten (0 = aus)", numeric = true)
        minutesField = input("Nach wie vielen Minuten (0 = aus)", numeric = true)
        tokenField = input("Token für Tasker (leer = Fernänderung gesperrt)")

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(32))
        }

        page.addView(heading("Einrichtung"))
        page.addView(systemStatus)
        page.addView(button("Tastatur aktivieren") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        page.addView(button("Tastatur auswählen") { inputMethodManager().showInputMethodPicker() })

        page.addView(heading("Signatur"))
        page.addView(enabledSwitch)
        page.addView(signatureField)
        page.addView(button("Beispiel einfügen (GitHub Action)") {
            replaceText(signatureField, EXAMPLE_SIGNATURE, "Deine Signatur durch das Beispiel ersetzen?")
        })

        page.addView(heading("Wann kommt die Signatur?"))
        page.addView(note("Sie wird der nächsten Nachricht vorangestellt, sobald du darin das erste Zeichen tippst."))
        page.addView(messagesField)
        page.addView(minutesField)
        page.addView(counterStatus)
        page.addView(button("Jetzt fällig machen") {
            store.pending = true
            refreshStatus()
        })
        page.addView(button("Zähler zurücksetzen") {
            store.reset()
            refreshStatus()
        })

        page.addView(button("Speichern") {
            saveValues()
            loadSignature()
            refreshStatus()
            Toast.makeText(this, "Gespeichert", Toast.LENGTH_SHORT).show()
        })

        page.addView(heading("Klang und Vibration"))
        soundButton = button("") { chooseKeySound() }
        page.addView(soundButton)
        page.addView(note("Lautstärke der Tasten"))
        page.addView(volumeBar())
        page.addView(
            note(
                "Steht das Handy auf lautlos oder Vibration, bleiben auch die Tasten still. Die Lautstärke " +
                    "hängt außerdem von den Systemtönen des Handys ab (bei Samsung der Regler „System“)."
            )
        )
        page.addView(hapticsSwitch)

        page.addView(heading("Tastatur ausprobieren"))
        page.addView(input("Hier tippen", multiline = true))

        page.addView(heading("Dateien (Taste 📁)"))
        page.addView(
            note(
                "Fügt den Text von Dateien ein: Textdateien, PDF (auch eingescannt, per " +
                    "Texterkennung), Word, Excel und PowerPoint (neu und alt, auch mit Passwort), " +
                    "LibreOffice, RTF, E-Books, Outlook-Mails, Google Docs aus Drive, Bilder " +
                    "(Texterkennung) und Archive (ZIP, 7z, tar.gz …). Mehrere Dateien auf einmal " +
                    "gehen auch. Höchstens ${FilePickerActivity.MAX_CHARS / 1000}.000 Zeichen.\n\n" +
                    "Nimmt das Eingabefeld Dateien an, kannst du sie stattdessen anhängen oder " +
                    "über „Teilen“ an die App senden.\n\n" +
                    "Ohne Speicher-Berechtigung: Die App sieht nur die Dateien, die du antippst. " +
                    "Alles passiert auf dem Handy."
            )
        )
        page.addView(fileHeaderSwitch)
        page.addView(filePreviewSwitch)
        page.addView(
            note(
                "Mit Vorschau siehst du vor dem Einfügen den fertigen Text, kannst Dateien abwählen " +
                    "und eine Abfrage anhängen. Dort gibt es auch „In Zwischenablage“, falls " +
                    "die Tastatur nach der Auswahl nicht von selbst erscheint. Ohne Vorschau wird " +
                    "sofort eingefügt, mit der vorausgewählten Abfrage (siehe unten)."
            )
        )

        page.addView(heading("Abfragen (Vorlagen für Dateien)"))
        page.addView(
            note(
                "Eine Abfrage steht hinter dem Dateiinhalt, getrennt durch eine Linie, und sagt dem " +
                    "Modell, was es damit tun soll. Jede Vorlage beginnt mit einer Zeile \"=== Name\", " +
                    "darunter steht ihr Text. Überschriften mit # sind im Text erlaubt."
            )
        )
        page.addView(queriesField)
        page.addView(button("Neue Abfrage anlegen") { addQuery() })
        lastQueryButton = button("") { chooseLastQuery() }
        page.addView(lastQueryButton)
        page.addView(button("Vorlagen zurücksetzen") {
            replaceText(queriesField, FileCompose.DEFAULT_TEMPLATES, "Deine Abfragen durch die mitgelieferten ersetzen?")
        })

        page.addView(heading("FORGE (Taste </>)"))
        page.addView(
            note(
                "Ein Arbeitsraum für Code: HTML, CSS und JavaScript ansehen, ändern und ausführen, ohne " +
                    "Internet. Hast du im Chat Code kopiert, bietet FORGE beim Öffnen an, ihn zu laden. Aus " +
                    "einer ganzen KI-Antwort nimmt es nur den Code.\n\n" +
                    "„In den Chat“ setzt Code oder Ausgabe ins Eingabefeld ein. Beim Tippen in FORGE steht " +
                    "über den Buchstaben eine Reihe mit Code-Zeichen, und die Signatur bleibt draußen.\n\n" +
                    "FORGE hat auch ein eigenes Symbol bei deinen Apps. In manchen Apps steht nach dem " +
                    "Markieren „In FORGE öffnen“ im Menü. Was in FORGE liegt, geht beim Deinstallieren " +
                    "verloren: Wichtiges bitte mit „Export“ sichern."
            )
        )
        page.addView(forgeKeySwitch)
        page.addView(button("FORGE öffnen") { startActivity(Intent(this, ForgeActivity::class.java)) })

        page.addView(heading("Termux"))
        page.addView(
            note(
                "Mit Termux kann die Tastatur eigene Skripte ausführen: Tippen auf ▶ schickt den " +
                    "markierten Text (oder das ganze Feld) an die Standard-Aktion und setzt das Ergebnis " +
                    "ein. Lange drücken zeigt alle Aktionen. Die mitgelieferte Aktion „standard“ entfernt " +
                    "nur überflüssige Leerzeichen und Leerzeilen. Kürzel wie ;;datum werden nach der " +
                    "Leertaste ersetzt.\n\n" +
                    "Die Skripte liegen in Termux unter ~/.tastatur/ (Text über stdin, Ergebnis über " +
                    "stdout). Die Tastatur selbst liest keine Dateien und hat kein Internet; was ein " +
                    "Skript tut, bestimmst du.\n\n" +
                    "Einrichten: 1. Termux von F-Droid oder GitHub installieren. 2. Einrichtungsskript " +
                    "kopieren, in Termux einfügen, Enter. 3. Berechtigung erteilen. 4. Verbindung testen."
            )
        )
        page.addView(termuxStatus)
        page.addView(termuxSwitch)
        page.addView(termuxTriggerSwitch)
        page.addView(termuxActionField)
        page.addView(button("Einrichtungsskript kopieren") {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Termux-Einrichtung", TermuxLogic.SETUP_SCRIPT))
            Toast.makeText(this, "Kopiert. In Termux einfügen und Enter drücken.", Toast.LENGTH_LONG).show()
        })
        page.addView(button("Berechtigung für Termux erteilen") {
            if (!TermuxClient.isInstalled(this)) {
                Toast.makeText(this, "Termux ist nicht installiert.", Toast.LENGTH_LONG).show()
            } else {
                requestPermissions(arrayOf(TermuxClient.PERMISSION), REQUEST_TERMUX)
            }
        })
        page.addView(button("Verbindung testen") { testTermux() })

        page.addView(heading("Tasker"))
        page.addView(
            note(
                "Aktion \"Intent senden\", Ziel \"Broadcast-Empfänger\", Paket \"$packageName\".\n\n" +
                    "Signatur fällig:\n${TaskerReceiver.ACTION_SIGNATURE_DUE}\n\n" +
                    "Zähler zurücksetzen:\n${TaskerReceiver.ACTION_RESET}\n\n" +
                    "Signatur ändern (nur mit Token):\n${TaskerReceiver.ACTION_SET_SIGNATURE}\n" +
                    "Extras: token:<dein Token>  und  text:<neuer Text>\n\n" +
                    "Öffne diese App einmal, damit Android Broadcasts zustellt."
            ).apply { setTextIsSelectable(true) }
        )
        page.addView(tokenField)
        page.addView(button("Zufälligen Token erzeugen") {
            tokenField.setText(UUID.randomUUID().toString().replace("-", "").take(20))
        })

        page.addView(heading("Allgemein"))
        page.addView(
            note(
                "Alles bleibt auf dem Gerät. Die App hat keine Internet-Berechtigung. " +
                    "In Passwortfeldern wird nie gezählt oder eingefügt."
            )
        )

        return ScrollView(this).apply {
            fitsSystemWindows = true
            addView(page)
        }
    }

    private fun heading(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(6))
    }

    private fun note(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setPadding(0, 0, 0, dp(6))
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun input(
        hintText: String,
        multiline: Boolean = false,
        numeric: Boolean = false
    ): EditText = EditText(this).apply {
        hint = hintText
        inputType = when {
            numeric -> InputType.TYPE_CLASS_NUMBER
            multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            else -> InputType.TYPE_CLASS_TEXT
        }
        if (multiline) {
            minLines = 4
            gravity = Gravity.TOP
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Setzt einen vorgegebenen Text ein. Steht schon etwas Eigenes im Feld, wird vorher gefragt. */
    private fun replaceText(field: EditText, newText: String, question: String) {
        fun replace() {
            field.setText(newText)
            refreshStatus()
        }
        val current = field.text.toString().trim()
        if (current.isEmpty() || current == newText) return replace()
        AlertDialog.Builder(this)
            .setMessage(question)
            .setPositiveButton("Ersetzen") { _, _ -> replace() }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ------------------------------------------------------------------ Abfragen

    private fun queriesInField() = FileCompose.parseTemplates(queriesField.text.toString())

    /** Hängt eine leere Vorlage an und markiert ihren Namen, damit man ihn gleich überschreibt. */
    private fun addQuery() {
        val before = queriesField.text.toString().trimEnd()
        val start = if (before.isEmpty()) "=== " else "$before\n\n=== "
        val name = "Neue Abfrage"
        queriesField.setText("$start$name\n")
        queriesField.requestFocus()
        queriesField.setSelection(start.length, start.length + name.length)
    }

    private fun showLastQuery() {
        val name = FileCompose.find(queriesInField(), store.lastQuery)?.name ?: "keine"
        lastQueryButton.text = "Vorausgewählte Abfrage: $name"
    }

    private fun chooseLastQuery() {
        val names = queriesInField().map { it.name }
        AlertDialog.Builder(this)
            .setTitle("Vorausgewählte Abfrage")
            .setSingleChoiceItems((listOf("Keine Abfrage") + names).toTypedArray(), names.indexOf(store.lastQuery) + 1) { dialog, which ->
                store.lastQuery = if (which == 0) "" else names[which - 1]
                showLastQuery()
                dialog.dismiss()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ------------------------------------------------------------------ Tastenklang

    private fun showKeySound() {
        soundButton.text = "Tastenklang: ${store.keySound?.label ?: "aus"}"
    }

    /** Jeder Klang ist beim Antippen gleich zu hören. */
    private fun chooseKeySound() {
        val styles = listOf(null) + KeySoundStyle.entries
        AlertDialog.Builder(this)
            .setTitle("Tastenklang")
            .setSingleChoiceItems(
                styles.map { it?.label ?: "Aus" }.toTypedArray(), styles.indexOf(store.keySound)
            ) { _, which ->
                store.keySound = styles[which]
                showKeySound()
                playSample()
            }
            .setPositiveButton("Fertig", null)
            .show()
    }

    private fun volumeBar() = SeekBar(this).apply {
        contentDescription = "Lautstärke der Tasten"
        max = 100
        progress = store.keySoundVolume
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) store.keySoundVolume = value
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = playSample()
        })
    }

    private fun playSample() {
        sound.preview()
        if (sound.muted && store.keySound != null) {
            Toast.makeText(this, "Dein Handy ist stumm, deshalb hörst du nichts.", Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------ Daten

    private fun loadValues() {
        enabledSwitch.isChecked = store.enabled
        showKeySound()
        hapticsSwitch.isChecked = store.haptics
        fileHeaderSwitch.isChecked = store.fileHeader
        filePreviewSwitch.isChecked = store.filePreview
        queriesField.setText(store.queryTemplatesText)
        forgeKeySwitch.isChecked = store.forgeKey
        termuxSwitch.isChecked = store.termuxEnabled
        termuxTriggerSwitch.isChecked = store.termuxTriggers
        termuxActionField.setText(store.termuxAction)
        loadSignature()
        messagesField.setText(store.messageInterval.toString())
        minutesField.setText(store.minuteInterval.toString())
        tokenField.setText(store.taskerToken)
    }

    private fun loadSignature() {
        knownSignature = store.signature.trim()
        if (signatureField.text.toString().trim() != knownSignature) signatureField.setText(knownSignature)
    }

    private fun saveValues() {
        store.enabled = enabledSwitch.isChecked
        store.haptics = hapticsSwitch.isChecked
        store.fileHeader = fileHeaderSwitch.isChecked
        store.filePreview = filePreviewSwitch.isChecked
        store.queryTemplatesText = queriesField.text.toString().trim()
        store.forgeKey = forgeKeySwitch.isChecked
        store.termuxEnabled = termuxSwitch.isChecked
        store.termuxTriggers = termuxTriggerSwitch.isChecked
        store.termuxAction = termuxActionField.text.toString().trim().ifEmpty { "standard" }
        // Nur speichern, wenn sie hier geändert wurde. Tasker kann sie setzen, während diese Seite
        // offen ist oder im Hintergrund liegt; sonst käme beim Verlassen die alte zurück.
        val signature = signatureField.text.toString().trim()
        if (signature != knownSignature) {
            store.signature = signature
            knownSignature = signature
        }
        store.messageInterval = messagesField.text.toString().toIntOrNull() ?: 0
        store.minuteInterval = minutesField.text.toString().toIntOrNull() ?: 0
        store.taskerToken = tokenField.text.toString().trim()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    private fun testTermux() {
        saveValues()
        Toast.makeText(this, "Frage Termux …", Toast.LENGTH_SHORT).show()
        TermuxClient(this).run("Verbindungstest", TermuxLogic.testCommand(), null) { result ->
            val message = if (result.success) {
                val count = result.stdout.lines().getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                "Verbindung klappt. $count Aktion(en) in ~/.tastatur/aktionen."
            } else {
                TermuxLogic.describeFailure(result)
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            refreshStatus()
        }
    }

    private fun inputMethodManager(): InputMethodManager =
        getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun isEnabledInSystem(): Boolean =
        inputMethodManager().enabledInputMethodList.any { it.packageName == packageName }

    private fun refreshStatus() {
        showLastQuery()
        systemStatus.text = when {
            !isEnabledInSystem() -> "Die Tastatur ist noch nicht aktiviert."
            !KeyboardService.isSelected(this) -> "Aktiviert, aber nicht ausgewählt. Wähle sie beim Tippen über das Tastatursymbol."
            else -> "Die Tastatur ist aktiviert und ausgewählt."
        }
        termuxStatus.text = when {
            !TermuxClient.isInstalled(this) -> "Termux: nicht installiert."
            !TermuxClient.hasPermission(this) -> "Termux: installiert, Berechtigung fehlt noch."
            else -> "Termux: installiert, Berechtigung erteilt."
        }
        counterStatus.text =
            "Gezählt seit der letzten Signatur: ${store.count}\n" +
                "Signatur fällig: ${if (store.isDue()) "ja" else "nein"}"
    }
}
