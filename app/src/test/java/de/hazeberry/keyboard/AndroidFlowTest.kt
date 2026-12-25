package de.hazeberry.keyboard

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.RadioButton
import android.widget.TextView
import android.inputmethodservice.InputMethodService
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.pow

/**
 * Tests auf dem simulierten Android (Robolectric): Auswahl-Activity mit ihren Dialogen,
 * Übergabe an die Tastatur und der Datei-Anbieter für Anhänge.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidFlowTest {

    private companion object {
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var dir: File

    @Before
    fun setUp() {
        FileBridge.clear()
        FilePickerActivity.lastToast = null
        FilePickerActivity.lastSummary = null
        FilePickerActivity.ocrEngine = object : OcrEngine {
            override fun image(file: File, progress: Progress) = "Text aus dem Bild"
            override fun pdfPages(file: File, password: String?, pages: List<Int>, progress: Progress, onPage: (Int, String) -> Boolean) {}
        }
        dir = File(context.cacheDir, "testfiles").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        FilePickerActivity.ocrEngine = null
        dir.deleteRecursively()
    }

    // ------------------------------------------------------------------ Hilfen

    private fun idleUntil(what: String, timeoutMs: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("Zeitüberschreitung: $what")
    }

    private fun dialogTitled(prefix: String): AlertDialog? {
        val d = ShadowAlertDialog.getLatestAlertDialog() ?: return null
        val title = shadowOf(d).title?.toString().orEmpty()
        return if (d.isShowing && title.startsWith(prefix)) d else null
    }

    private fun waitForDialog(prefix: String): AlertDialog {
        var found: AlertDialog? = null
        idleUntil("Dialog „$prefix“") { dialogTitled(prefix)?.also { found = it } != null }
        return found!!
    }

    /** Wartet auf die Vorschau und drückt "Einfügen". */
    private fun confirmPreview(titlePrefix: String): AlertDialog {
        val dialog = waitForDialog(titlePrefix)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        return dialog
    }

    private fun <T : View> AlertDialog.view(tag: String): T = window!!.decorView.findViewWithTag(tag)

    private fun launch(vararg files: File, mimeTypes: Array<String> = emptyArray()): FilePickerActivity {
        val intent = Intent(context, FilePickerActivity::class.java)
            .putExtra(FilePickerActivity.EXTRA_PACKAGE, "com.example.chat")
            .putExtra(FilePickerActivity.EXTRA_MIME_TYPES, mimeTypes)
            .putExtra(FilePickerActivity.EXTRA_NO_PICKER, true)
        val activity = Robolectric.buildActivity(FilePickerActivity::class.java, intent).setup().get()
        activity.start(files.map { Uri.fromFile(it) })
        return activity
    }

    private fun write(name: String, text: String) = write(name, text.toByteArray())

    private fun write(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    private fun encryptedZip(name: String, password: String): File {
        val f = File(dir, name)
        val zip = net.lingala.zip4j.ZipFile(f, password.toCharArray())
        for ((n, t) in listOf("plan.md" to "# Geheimer Plan", "notiz.txt" to "Nur für mich")) {
            zip.addStream(ByteArrayInputStream(t.toByteArray()), ZipParameters().apply {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                fileNameInZip = n
            })
        }
        zip.close()
        return f
    }

    private fun zipFile(name: String, vararg entries: Pair<String, String>): File {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((entry, text) in entries) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return write(name, bytes.toByteArray())
    }

    /** Tippt eine Zeile im Archiv-Dialog an. */
    private fun AlertDialog.tapRow(row: Int) {
        listView.performItemClick(listView, row, row.toLong())
    }

    private fun enterPassword(dialog: AlertDialog, password: String) {
        val box = shadowOf(dialog).view as FrameLayout
        (box.getChildAt(0) as EditText).setText(password)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
    }

    // ------------------------------------------------------------------ Auswahl-Activity

    @Test
    fun textFileEndsUpInBridge() {
        val activity = launch(write("notizen.md", "# Einkauf\n- Milch".toByteArray()))
        confirmPreview("1 Datei bereit")
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals("[Datei: notizen.md]\n# Einkauf\n- Milch", FileBridge.take("com.example.chat"))
        assertEquals("Bereit. Tippe ins Eingabefeld.", FilePickerActivity.lastToast)
    }

    @Test
    fun encryptedZipAsksSelectionThenPasswordAndRetriesWrongOne() {
        val activity = launch(encryptedZip("geheim.zip", "sesam"))

        val selection = waitForDialog("Aus geheim.zip einfügen")
        // Nur plan.md behalten: Zeile 0 ist "Alle", 1 plan.md, 2 notiz.txt
        selection.tapRow(2)
        selection.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        enterPassword(waitForDialog("Passwort nötig"), "falsch")
        enterPassword(waitForDialog("Falsches Passwort"), "sesam")
        confirmPreview("1 Datei bereit")

        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals("[Datei: plan.md]\n# Geheimer Plan", FileBridge.take("com.example.chat"))
    }

    @Test
    fun archiveSelectionTogglesEverythingAtOnce() {
        fun AlertDialog.rows() = (0 until listView.count).map { listView.isItemChecked(it) }
        launch(zipFile("a.zip", "a.txt" to "Alpha", "b.txt" to "Beta", "c.txt" to "Gamma"))
        val d = waitForDialog("Aus a.zip einfügen")
        assertEquals("Alle 3 Dateien", d.listView.getItemAtPosition(0).toString())
        assertEquals(listOf(true, true, true, true), d.rows())
        d.tapRow(2)
        assertEquals(listOf(false, true, false, true), d.rows()) // "Alle" stimmt nicht mehr
        d.tapRow(2)
        assertEquals(listOf(true, true, true, true), d.rows())
        d.tapRow(0)
        assertEquals(listOf(false, false, false, false), d.rows())

        // Ohne Auswahl bleibt der Dialog offen.
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertTrue(d.isShowing)
        assertEquals("Nichts ausgewählt.", FilePickerActivity.lastToast)

        d.tapRow(0)
        d.tapRow(1)
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertEquals(
            "[Datei: b.txt]\nBeta\n\n[Datei: c.txt]\nGamma",
            waitForDialog("2 Dateien bereit").view<TextView>("preview").text.toString()
        )
    }

    @Test
    fun archiveWithOneFileNeedsNoToggle() {
        launch(zipFile("a.zip", "a.txt" to "Alpha"))
        val d = waitForDialog("Aus a.zip einfügen")
        assertEquals(1, d.listView.count)
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertEquals("[Datei: a.txt]\nAlpha", waitForDialog("1 Datei bereit").view<TextView>("preview").text.toString())
    }

    @Test
    fun skippingPasswordReportsIt() {
        val activity = launch(encryptedZip("zu.zip", "pw"), write("offen.txt", "offen".toByteArray()))
        // Mehrfachauswahl: Archive werden ohne Auswahldialog gelesen, aber nach dem Passwort gefragt.
        waitForDialog("Passwort nötig").getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        // Die Vorschau nennt, was fehlt, und enthält nur die lesbare Datei.
        val preview = waitForDialog("1 Datei bereit")
        val notes = preview.view<TextView>("notes").text.toString()
        assertTrue(notes, notes.contains("zu.zip: Übersprungen, die Datei ist passwortgeschützt."))
        assertTrue(!FileBridge.hasPending()) // erst nach "Einfügen"
        preview.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals("[Datei: offen.txt]\noffen", FileBridge.take("com.example.chat"))
    }

    @Test
    fun passwordPdfThroughActivity() {
        val f = File(dir, "vertrag.pdf")
        com.tom_roush.pdfbox.pdmodel.PDDocument().use { doc ->
            val page = com.tom_roush.pdfbox.pdmodel.PDPage()
            doc.addPage(page)
            com.tom_roush.pdfbox.pdmodel.PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA, 12f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("Vertragstext")
                cs.endText()
            }
            doc.protect(com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy(
                "owner", "4711", com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission()
            ).apply { encryptionKeyLength = 128 })
            doc.save(f)
        }
        val activity = launch(f)
        enterPassword(waitForDialog("Passwort nötig"), "4711")
        confirmPreview("1 Datei bereit")
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals("[Datei: vertrag.pdf]\nVertragstext", FileBridge.take("com.example.chat"))
    }

    @Test
    fun unsupportedFileShowsSummaryAndNothingPending() {
        launch(write("lied.mp3", ByteArray(100)))
        val summary = waitForDialog("Nichts eingefügt")
        assertNotNull(summary)
        assertTrue(FilePickerActivity.lastSummary!!.contains("Audio"))
        assertTrue(!FileBridge.hasPending())
    }

    @Test
    fun imageCanBeAttachedWhenFieldAcceptsImages() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val activity = launch(write("foto.png", png), mimeTypes = arrayOf("image/*"))
        val choice = waitForDialog("foto.png")
        val items = (0 until choice.listView.adapter.count).map { choice.listView.adapter.getItem(it).toString() }
        assertEquals(listOf("Text im Bild erkennen und einfügen", "Als Datei anhängen"), items)
        shadowOf(choice).clickOnItem(1)

        idleUntil("Anhang bereit") { FileBridge.hasPending() && activity.isFinishing }
        val attachments = FileBridge.takeAttachments("com.example.chat")!!
        assertEquals(1, attachments.size)
        assertEquals("image/png", attachments[0].mime)
        assertEquals("content", attachments[0].uri.scheme)
        // Der Datei-Anbieter liefert genau die Bytes der Datei.
        val bytes = context.contentResolver.openInputStream(attachments[0].uri)!!.use { it.readBytes() }
        assertTrue(bytes.contentEquals(png))
        assertEquals("image/png", context.contentResolver.getType(attachments[0].uri))
    }

    @Test
    fun imageAsTextUsesOcr() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val activity = launch(write("scan.png", png))
        confirmPreview("1 Datei bereit")
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals("[Datei: scan.png]\nText aus dem Bild", FileBridge.take("com.example.chat"))
        assertTrue(FilePickerActivity.lastToast!!.contains("Texterkennung"))
    }

    // ------------------------------------------------------------------ Vorschau, Abfragen, Zwischenablage

    private fun clipboardText(): String? =
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .primaryClip?.getItemAt(0)?.text?.toString()

    @Test
    fun previewShowsCounterAndText() {
        launch(write("a.txt", "Alpha Beta"))
        val d = waitForDialog("1 Datei bereit")
        // Standardmäßig steht der Dateiname davor.
        assertEquals("[Datei: a.txt]\nAlpha Beta", d.view<TextView>("preview").text.toString())
        assertEquals("25 Zeichen", d.view<TextView>("counter").text.toString())
        // Ohne gewählte Abfrage hängt keine daran.
        assertTrue(d.view<RadioButton>("query:").isChecked)
        assertEquals(View.GONE, d.view<TextView>("notes").visibility)
    }

    @Test
    fun chosenQueryComesAfterTheContentAndIsRemembered() {
        val activity = launch(write("a.txt", "Alpha"))
        val d = waitForDialog("1 Datei bereit")
        d.view<RadioButton>("query:Zusammenfassen").isChecked = true
        val expected = "[Datei: a.txt]\nAlpha\n\n———\n\n" + FileCompose.parseTemplates(FileCompose.DEFAULT_TEMPLATES)[0].text
        assertEquals(expected, d.view<TextView>("preview").text.toString())
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals(expected, FileBridge.take("com.example.chat"))
        assertEquals("Zusammenfassen", SignatureStore(context).lastQuery)
    }

    @Test
    fun longFileStillShowsTheQueryInThePreview() {
        launch(write("a.txt", "Zeile\n".repeat(5_000)))
        val d = waitForDialog("1 Datei bereit")
        d.view<RadioButton>("query:Analysieren").isChecked = true
        val preview = d.view<TextView>("preview").text.toString()
        assertTrue(preview, preview.startsWith("[Datei: a.txt]\nZeile\n"))
        assertTrue(preview, preview.contains("\n…\n\n———\n\nAnalysiere den Text oben."))
        assertTrue("${preview.length}", preview.length < 1_200)
    }

    @Test
    fun queryOnlyCountsWhenTheTextIsUsed() {
        val activity = launch(write("a.txt", "Alpha"))
        val d = waitForDialog("1 Datei bereit")
        d.view<RadioButton>("query:Zusammenfassen").isChecked = true
        d.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        idleUntil("fertig") { activity.isFinishing }
        assertEquals("", SignatureStore(context).lastQuery)
    }

    @Test
    fun rememberedQueryIsPreselectedNextTime() {
        SignatureStore(context).lastQuery = "Analysieren"
        launch(write("a.txt", "Alpha"))
        val d = waitForDialog("1 Datei bereit")
        assertTrue(d.view<RadioButton>("query:Analysieren").isChecked)
        assertTrue(d.view<TextView>("preview").text.contains("\n\n———\n\nAnalysiere den Text oben."))
    }

    @Test
    fun deletedTemplateFallsBackToNoQuery() {
        SignatureStore(context).lastQuery = "Gibt es nicht mehr"
        launch(write("a.txt", "Alpha"))
        assertTrue(waitForDialog("1 Datei bereit").view<RadioButton>("query:").isChecked)
    }

    @Test
    fun filesCanBeDeselectedAndKeepTheirHeaders() {
        val activity = launch(write("a.txt", "Alpha"), write("b.txt", "Beta"))
        val d = waitForDialog("2 Dateien bereit")
        assertEquals("[Datei: a.txt]\nAlpha\n\n[Datei: b.txt]\nBeta", d.view<TextView>("preview").text.toString())
        d.view<CheckBox>("file:0").isChecked = false
        assertEquals("[Datei: b.txt]\nBeta", d.view<TextView>("preview").text.toString())
        assertEquals("1 von 2 Dateien bereit", shadowOf(d).title.toString())
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals("[Datei: b.txt]\nBeta", FileBridge.take("com.example.chat"))
    }

    @Test
    fun deselectedFileMakesRoomForTheOthers() {
        val activity = launch(
            write("a.txt", "a".repeat(95_000)), write("b.txt", "b".repeat(50_000)), write("c.txt", "c".repeat(10))
        )
        // a und der Anfang von b füllen die 100.000 Zeichen, für c bleibt nichts.
        val d = waitForDialog("2 von 3 Dateien bereit")
        assertEquals("b.txt · 50.000 Zeichen", d.view<CheckBox>("file:1").text.toString())
        val notes = d.view<TextView>("notes")
        assertEquals(
            "• b.txt: gekürzt (höchstens 100.000 Zeichen insgesamt)\n• c.txt: Nicht mehr eingefügt, die Höchstlänge ist erreicht.",
            notes.text.toString()
        )
        // Ohne a passt der Rest ganz hinein, und die Hinweise verschwinden.
        d.view<CheckBox>("file:0").isChecked = false
        assertEquals("", notes.text.toString())
        assertEquals(View.GONE, notes.visibility)
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals(
            "[Datei: b.txt]\n${"b".repeat(50_000)}\n\n[Datei: c.txt]\n${"c".repeat(10)}",
            FileBridge.take("com.example.chat")
        )
    }

    @Test
    fun deselectedArchiveEntryMakesRoomToo() {
        launch(zipFile("a.zip", "a.txt" to "a".repeat(90_000), "b.txt" to "b".repeat(90_000)))
        waitForDialog("Aus a.zip einfügen").getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        val d = waitForDialog("2 Dateien bereit")
        assertTrue(d.view<TextView>("notes").text.contains("b.txt: gekürzt"))
        d.view<CheckBox>("file:0").isChecked = false
        assertEquals("", d.view<TextView>("notes").text.toString())
        assertEquals("90.015 Zeichen", d.view<TextView>("counter").text.toString())
    }

    @Test
    fun textRecognitionStopsOnceTheLimitIsReached() {
        // Sie dauert lange; wer das Bild will, wählt es allein. Text wird weiter gelesen.
        var recognized = 0
        FilePickerActivity.ocrEngine = object : OcrEngine {
            override fun image(file: File, progress: Progress): String { recognized++; return "Bild" }
            override fun pdfPages(file: File, password: String?, pages: List<Int>, progress: Progress, onPage: (Int, String) -> Boolean) {}
        }
        launch(write("a.txt", "a".repeat(100_001)), write("scan.png", PNG), write("b.txt", "Beta"))
        val d = waitForDialog("1 von 2 Dateien bereit")
        assertEquals(0, recognized)
        assertEquals("a.txt · über 100.000 Zeichen", d.view<CheckBox>("file:0").text.toString())
        assertTrue(d.view<TextView>("notes").text.contains("scan.png: Nicht mehr erkannt"))
        d.view<CheckBox>("file:0").isChecked = false
        assertEquals("[Datei: b.txt]\nBeta", d.view<TextView>("preview").text.toString())
    }

    @Test
    fun manyFilesGetNoCheckboxList() {
        val files = (1..31).map { write("f$it.txt", "Text $it") }.toTypedArray()
        launch(*files)
        val d = waitForDialog("31 Dateien bereit")
        assertNull(d.window!!.decorView.findViewWithTag<View>("file:0"))
        assertTrue(d.view<TextView>("counter").text.toString().endsWith("Zeichen"))
        assertTrue(d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
    }

    @Test
    fun nothingSelectedDisablesButtons() {
        launch(write("a.txt", "Alpha"), write("b.txt", "Beta"))
        val d = waitForDialog("2 Dateien bereit")
        d.view<CheckBox>("file:0").isChecked = false
        d.view<CheckBox>("file:1").isChecked = false
        assertEquals("Keine Datei ausgewählt.", d.view<TextView>("preview").text.toString())
        assertEquals("0 Zeichen", d.view<TextView>("counter").text.toString())
        assertTrue(!d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertTrue(!d.view<Button>("copy").isEnabled)
        d.view<CheckBox>("file:1").isChecked = true
        assertTrue(d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertTrue(d.view<Button>("copy").isEnabled)
    }

    @Test
    fun clipboardButtonCopiesInsteadOfInserting() {
        val activity = launch(write("a.txt", "Alpha"))
        val d = waitForDialog("1 Datei bereit")
        d.view<RadioButton>("query:Fragen finden").isChecked = true
        d.view<Button>("copy").performClick()
        idleUntil("fertig") { activity.isFinishing }
        assertTrue(!FileBridge.hasPending())
        val clip = clipboardText()!!
        assertTrue(clip, clip.startsWith("[Datei: a.txt]\nAlpha\n\n———\n\nLies den Text oben und erstelle zehn gezielte Fragen"))
        assertTrue(FilePickerActivity.lastToast!!.contains("Zwischenablage"))
        assertEquals("Fragen finden", SignatureStore(context).lastQuery)
    }

    @Test
    fun cancelInsertsNothing() {
        val activity = launch(write("a.txt", "Alpha"))
        waitForDialog("1 Datei bereit").getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        idleUntil("fertig") { activity.isFinishing }
        assertTrue(!FileBridge.hasPending())
        assertNull(clipboardText())
    }

    /** Tippen auf die abgedunkelte Fläche neben dem Fenster, so wie Android es dem Dialog meldet. */
    private fun tapOutside(dialog: AlertDialog) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, -500f, -500f, 0)
            dialog.dispatchTouchEvent(event)
            event.recycle()
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun tapBesideTheWindowKeepsEverything() {
        val activity = launch(encryptedZip("geheim.zip", "sesam"))
        val selection = waitForDialog("Aus geheim.zip einfügen")
        tapOutside(selection)
        assertTrue(selection.isShowing)
        selection.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        val password = waitForDialog("Passwort nötig")
        tapOutside(password)
        assertTrue(password.isShowing)
        enterPassword(password, "sesam")

        val preview = waitForDialog("2 Dateien bereit")
        tapOutside(preview)
        assertTrue(preview.isShowing && !activity.isFinishing)
        // Die Zurück-Taste bricht weiterhin ab.
        preview.onBackPressed()
        idleUntil("fertig") { activity.isFinishing }
        assertTrue(!FileBridge.hasPending())
    }

    @Test
    fun tapBesideTheProgressDoesNotStopTextRecognition() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        FilePickerActivity.ocrEngine = object : OcrEngine {
            override fun image(file: File, progress: Progress): String { started.countDown(); release.await(); return "Text" }
            override fun pdfPages(file: File, password: String?, pages: List<Int>, progress: Progress, onPage: (Int, String) -> Boolean) {}
        }
        val activity = launch(write("scan.png", PNG))
        idleUntil("Texterkennung läuft") { started.count == 0L }
        tapOutside(ShadowAlertDialog.getLatestAlertDialog())
        val finishing = activity.isFinishing
        release.countDown()
        assertTrue(!finishing)
        waitForDialog("1 Datei bereit")
    }

    // ------------------------------------------------------------------ Aussehen

    private fun luminance(color: Int): Double {
        fun part(value: Int): Double {
            val x = value / 255.0
            return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * part(Color.red(color)) + 0.7152 * part(Color.green(color)) + 0.0722 * part(Color.blue(color))
    }

    /** Alle Beschriftungen im Dialog mit weniger als 4,5:1 Kontrast (WCAG AA) zum Hintergrund. */
    private fun paleTexts(dialog: AlertDialog): List<String> {
        val attributes = dialog.context.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackgroundFloating))
        val background = attributes.getColor(0, Color.MAGENTA)
        attributes.recycle()
        val pale = ArrayList<String>()
        fun visit(view: View, alpha: Float) {
            val visible = alpha * view.alpha
            if (view is TextView && view.isShown && view.isEnabled && (view.text.isNotEmpty() || view is EditText)) {
                val text = view.currentTextColor
                val a = visible * Color.alpha(text) / 255f
                fun mix(channel: (Int) -> Int) = (channel(text) * a + channel(background) * (1 - a)).toInt()
                val shown = luminance(Color.rgb(mix(Color::red), mix(Color::green), mix(Color::blue)))
                val behind = luminance(background)
                val contrast = (maxOf(shown, behind) + 0.05) / (minOf(shown, behind) + 0.05)
                if (contrast < 4.5) pale.add("„${view.text.ifEmpty { view.hint }.take(20)}“ %.1f:1".format(contrast))
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i), visible)
        }
        visit(dialog.window!!.decorView, 1f)
        return pale
    }

    private fun checkContrast(mode: String) {
        RuntimeEnvironment.setQualifiers("+$mode")
        launch(encryptedZip("geheim.zip", "sesam"), write("a.txt", "Alpha"), write("lied.mp3", ByteArray(9)))
        val password = waitForDialog("Passwort nötig")
        assertEquals(emptyList<String>(), paleTexts(password))
        enterPassword(password, "sesam")
        assertEquals(emptyList<String>(), paleTexts(waitForDialog("2 Dateien bereit")))
    }

    @Test
    fun everythingIsReadableInLightMode() = checkContrast("notnight")

    @Test
    fun everythingIsReadableInDarkMode() = checkContrast("night")

    /**
     * Beschriftungen, die im Dialog nicht ganz zu sehen sind. Android bricht die Knopfleiste um, wenn
     * die Knöpfe nicht nebeneinander passen, und bei langem Inhalt verschwinden dann die hinteren.
     * Klicken ließen sie sich im Test trotzdem, deshalb wird hier gemessen.
     */
    private fun hiddenTexts(dialog: AlertDialog, vararg views: View): List<String> {
        val decor = dialog.window!!.decorView
        val screen = context.resources.displayMetrics
        // Der simulierte Dialog bekommt den ganzen Bildschirm. Auf dem Handy sind es höchstens 95 %
        // der Breite, und oben und unten fehlen die Systemleisten.
        decor.measure(
            View.MeasureSpec.makeMeasureSpec((screen.widthPixels * 0.95).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screen.heightPixels - (48 * screen.density).toInt(), View.MeasureSpec.AT_MOST)
        )
        decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
        return views.filter { view ->
            val rect = Rect(0, 0, view.width, view.height)
            var current = view
            var inside = view.width > 0 && view.height > 0
            while (inside && current !== decor) {
                val parent = current.parent as ViewGroup
                rect.offset(current.left - parent.scrollX, current.top - parent.scrollY)
                inside = Rect(0, 0, parent.width, parent.height).contains(rect)
                current = parent
            }
            !inside
        }.map { (it as TextView).text.toString() }
    }

    private fun checkButtons(screen: String, fontScale: Float, files: Int) {
        RuntimeEnvironment.setQualifiers("$screen-xhdpi")
        RuntimeEnvironment.setFontScale(fontScale)
        val entries = (1..files).map { "projekt/notizen-$it.txt" to "Eine Zeile Text\n".repeat(100) }
        launch(zipFile("unterlagen.zip", *entries.toTypedArray()))

        val selection = waitForDialog("Aus unterlagen.zip einfügen")
        val insert = selection.getButton(AlertDialog.BUTTON_POSITIVE)
        assertEquals(emptyList<String>(), hiddenTexts(selection, insert, selection.getButton(AlertDialog.BUTTON_NEGATIVE)))
        insert.performClick()

        val preview = waitForDialog("$files Dateien bereit")
        assertEquals(
            emptyList<String>(),
            hiddenTexts(
                preview,
                preview.getButton(AlertDialog.BUTTON_POSITIVE), preview.getButton(AlertDialog.BUTTON_NEGATIVE),
                preview.view("copy"), preview.view("query:") // öffnet oben, nicht beim Vorschautext
            )
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // echte Textbreiten
    fun allButtonsAreVisible() = checkButtons("w411dp-h891dp", 1f, files = 3)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun allButtonsAreVisibleOnSmallPhonesWithLargeText() = checkButtons("w360dp-h640dp", 1.3f, files = 14)

    @Test
    fun previewNamesProblems() {
        launch(write("a.txt", "Alpha"), write("lied.mp3", ByteArray(50)))
        val d = waitForDialog("1 Datei bereit")
        val notes = d.view<TextView>("notes").text.toString()
        assertTrue(notes, notes.contains("lied.mp3") && notes.contains("Audio"))
        assertEquals("[Datei: a.txt]\nAlpha", d.view<TextView>("preview").text.toString())
    }

    @Test
    fun previewWarnsAboutOcr() {
        launch(write("scan.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        val d = waitForDialog("1 Datei bereit")
        assertTrue(d.view<TextView>("notes").text.toString().contains("Texterkennung"))
        assertEquals("[Datei: scan.png]\nText aus dem Bild", d.view<TextView>("preview").text.toString())
    }

    @Test
    fun ocrWarningFollowsTheSelection() {
        val activity = launch(write("scan.png", PNG), write("notizen.txt", "Notiz"))
        val d = waitForDialog("2 Dateien bereit")
        d.view<CheckBox>("file:0").isChecked = false
        assertEquals("", d.view<TextView>("notes").text.toString())
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil("fertig") { activity.isFinishing }
        assertEquals("Bereit. Tippe ins Eingabefeld.", FilePickerActivity.lastToast)
    }

    @Test
    fun withoutPreviewInsertsDirectlyWithLastQuery() {
        SignatureStore(context).apply { filePreview = false; lastQuery = "Analysieren" }
        val activity = launch(write("a.txt", "Alpha"))
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals(
            "[Datei: a.txt]\nAlpha\n\n———\n\n" + FileCompose.parseTemplates(FileCompose.DEFAULT_TEMPLATES)[1].text,
            FileBridge.take("com.example.chat")
        )
        assertEquals("Datei bereit. Tippe ins Eingabefeld.", FilePickerActivity.lastToast)
    }

    @Test
    fun withoutPreviewStillInsertsAndNamesUnreadableFiles() {
        SignatureStore(context).filePreview = false
        launch(write("a.txt", "Alpha"), write("lied.mp3", ByteArray(50)), write("b.txt", "Beta"))
        waitForDialog("2 Dateien bereit")
        assertTrue(FilePickerActivity.lastSummary, FilePickerActivity.lastSummary!!.startsWith("• lied.mp3: "))
        assertEquals("[Datei: a.txt]\nAlpha\n\n[Datei: b.txt]\nBeta", FileBridge.take("com.example.chat"))
    }

    @Test
    fun withoutPreviewTheLimitHoldsAndIsReported() {
        SignatureStore(context).filePreview = false
        launch(write("a.txt", "a".repeat(99_000)), write("b.txt", "b".repeat(5_000)), write("c.txt", "Gamma"))
        waitForDialog("2 Dateien bereit")
        val summary = FilePickerActivity.lastSummary!!
        assertTrue(summary, summary.contains("b.txt: gekürzt") && summary.contains("c.txt: Nicht mehr eingefügt"))
        assertEquals(
            "[Datei: a.txt]\n${"a".repeat(99_000)}\n\n[Datei: b.txt]\n${"b".repeat(1_000)}",
            FileBridge.take("com.example.chat")
        )
    }

    @Test
    fun withoutPreviewAndWithoutQueryKeepsOldBehavior() {
        SignatureStore(context).filePreview = false
        val activity = launch(write("a.txt", "Alpha"))
        idleUntil("Text bereit") { FileBridge.hasPending() && activity.isFinishing }
        assertEquals("[Datei: a.txt]\nAlpha", FileBridge.take("com.example.chat"))
    }

    @Test
    fun storeDefaultsAndEditedTemplates() {
        val store = SignatureStore(context)
        assertTrue(store.filePreview)
        assertEquals(listOf("Zusammenfassen", "Analysieren", "Fragen finden"), store.queryTemplates.map { it.name })
        store.queryTemplatesText = "=== Eigene\nMach etwas."
        assertEquals(listOf(QueryTemplate("Eigene", "Mach etwas.")), SignatureStore(context).queryTemplates)
        // Bewusst leer gelassen: keine Vorlagen (nicht die mitgelieferten).
        store.queryTemplatesText = ""
        assertTrue(SignatureStore(context).queryTemplates.isEmpty())
        launch(write("a.txt", "Alpha"))
        val d = waitForDialog("1 Datei bereit")
        assertTrue(d.window!!.decorView.findViewWithTag<View>("query:Zusammenfassen") == null)
        assertTrue(d.view<RadioButton>("query:").isChecked)
        assertEquals("[Datei: a.txt]\nAlpha", d.view<TextView>("preview").text.toString())
    }

    // ------------------------------------------------------------------ Datei-Anbieter

    @Test
    fun providerRejectsTraversalAndHiddenFiles() {
        val uri = AttachmentProvider.store(context, ByteArrayInputStream("hallo".toByteArray()), "../../geheim.txt", "text/plain")
        assertEquals("geheim.txt", uri.lastPathSegment) // Pfadanteile entfernt
        val id = uri.pathSegments[0]
        for (bad in listOf(
            "content://${AttachmentProvider.AUTHORITY}/$id/.mime",
            "content://${AttachmentProvider.AUTHORITY}/$id/..%2F..%2Fshared_prefs",
            "content://${AttachmentProvider.AUTHORITY}/nicht-uuid/geheim.txt"
        )) {
            try {
                context.contentResolver.openInputStream(Uri.parse(bad))!!.close()
                throw AssertionError("hätte abgelehnt werden müssen: $bad")
            } catch (_: java.io.FileNotFoundException) {
            }
        }
        context.contentResolver.query(uri, null, null, null, null)!!.use { c ->
            c.moveToFirst()
            assertEquals("geheim.txt", c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME)))
            assertEquals(5L, c.getLong(c.getColumnIndexOrThrow(android.provider.OpenableColumns.SIZE)))
        }
        AttachmentProvider.cleanup(context, now = System.currentTimeMillis() + 25 * 60 * 60 * 1000L)
        assertTrue(AttachmentProvider.dir(context).listFiles().isNullOrEmpty())
    }

    // ------------------------------------------------------------------ Tastatur

    private class Recorder {
        val text = StringBuilder()
        val contents = ArrayList<Pair<InputContentInfo, Int>>()
        var accept = true
        val connection: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader, arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "commitText" -> { text.append(args[0] as CharSequence); true }
                "commitContent" -> { contents.add(args[0] as InputContentInfo to args[1] as Int); accept }
                "getTextBeforeCursor", "getTextAfterCursor" -> ""
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    else -> null
                }
            }
        } as InputConnection
    }

    private fun keyboardWith(info: EditorInfo, recorder: Recorder): KeyboardService {
        val service = Robolectric.buildService(KeyboardService::class.java).create().get()
        fun set(name: String, value: Any?) {
            InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(service, value)
        }
        set("mStartedInputConnection", recorder.connection)
        set("mInputEditorInfo", info)
        return service
    }

    private fun editor(pkg: String, type: Int = InputType.TYPE_CLASS_TEXT, mimes: Array<String>? = null) =
        EditorInfo().apply { packageName = pkg; inputType = type; contentMimeTypes = mimes }

    @Test
    fun keyboardInsertsOnlyIntoTheRightAppAndNeverIntoPasswords() {
        FileBridge.put("Dateiinhalt", "com.example.chat")

        val other = Recorder()
        keyboardWith(editor("com.other"), other).also { it.insertPendingFile(editor("com.other")) }
        assertEquals("", other.text.toString())

        val pwInfo = editor("com.example.chat", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val pw = Recorder()
        keyboardWith(pwInfo, pw).also { it.insertPendingFile(pwInfo) }
        assertEquals("", pw.text.toString())
        assertTrue(FileBridge.hasPending())

        val chatInfo = editor("com.example.chat")
        val chat = Recorder()
        keyboardWith(chatInfo, chat).also { it.insertPendingFile(chatInfo) }
        assertEquals("Dateiinhalt", chat.text.toString())
        assertTrue(!FileBridge.hasPending())
    }

    /** Drückt 📁 in dieser App: Verwirft die Tastatur dabei einen Dateidialog, der noch offen ist? */
    private fun filesKeyStartsFresh(pkg: String): Boolean {
        keyboardWith(editor(pkg), Recorder()).openFilePicker()
        val intent = shadowOf(context).nextStartedActivity
        assertEquals(pkg, intent.getStringExtra(FilePickerActivity.EXTRA_PACKAGE))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        return intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0
    }

    @Test
    fun filesKeyInAnotherAppReplacesTheOpenPicker() {
        val activity = launch(write("a.txt", "Alpha")) // aus com.example.chat
        val preview = waitForDialog("1 Datei bereit")
        assertTrue(!filesKeyStartsFresh("com.example.chat")) // kommt zurück, wie er war
        assertTrue(filesKeyStartsFresh("com.other"))
        preview.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil("fertig") { activity.isFinishing }
        assertTrue(filesKeyStartsFresh("com.example.chat"))
    }

    @Test
    fun replacedPickerLeavesTheFilesOfTheNewOneAlone() {
        fun readers() = Thread.getAllStackTraces().keys.count { it.name == "file-reader" }
        /** Texterkennung, die wartet und dann nachsieht, ob ihre Datei noch da ist. */
        class Slow : OcrEngine {
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            override fun image(file: File, progress: Progress): String {
                started.countDown()
                release.await()
                return if (file.exists()) "Text" else "Datei fehlt"
            }
            override fun pdfPages(file: File, password: String?, pages: List<Int>, progress: Progress, onPage: (Int, String) -> Boolean) {}
        }
        val before = readers()
        val first = Slow().also { FilePickerActivity.ocrEngine = it }
        val old = launch(write("alt.png", PNG))
        idleUntil("erste Texterkennung") { first.started.count == 0L }
        old.finish()

        val second = Slow().also { FilePickerActivity.ocrEngine = it }
        launch(write("neu.png", PNG))
        idleUntil("zweite Texterkennung") { second.started.count == 0L }
        first.release.countDown()
        idleUntil("erste aufgeräumt") { readers() == before + 1 }
        second.release.countDown()
        assertEquals("[Datei: neu.png]\nText", waitForDialog("1 Datei bereit").view<TextView>("preview").text.toString())
        // Danach bleibt nichts liegen.
        idleUntil("zweite aufgeräumt") { readers() == before }
        assertEquals(emptyList<String>(), File(context.cacheDir, "picker").list().orEmpty().toList())
    }

    @Test
    fun keyboardCommitsAcceptedAttachmentsOnly() {
        val img = AttachmentProvider.store(context, ByteArrayInputStream(byteArrayOf(1)), "a.png", "image/png")
        val pdf = AttachmentProvider.store(context, ByteArrayInputStream(byteArrayOf(2)), "b.pdf", "application/pdf")
        FileBridge.putAttachments(
            listOf(PendingAttachment(img, "image/png", "a.png"), PendingAttachment(pdf, "application/pdf", "b.pdf")),
            "com.example.chat"
        )
        val info = editor("com.example.chat", mimes = arrayOf("image/*"))
        val rec = Recorder()
        keyboardWith(info, rec).insertPendingFile(info)
        assertEquals(1, rec.contents.size)
        assertEquals(img, rec.contents[0].first.contentUri)
        assertEquals(InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, rec.contents[0].second)
        assertEquals("Die App hat den Anhang nicht angenommen.", ShadowToast.getTextOfLatestToast())
        assertNull(FileBridge.takeAttachments("com.example.chat"))
    }
}
