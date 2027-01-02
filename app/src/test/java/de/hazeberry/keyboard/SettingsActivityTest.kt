package de.hazeberry.keyboard

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Switch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/** Einstellungen auf dem simulierten Android: Vorlagen bearbeiten, Rückfragen, Speichern. */
@RunWith(RobolectricTestRunner::class)
class SettingsActivityTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val store get() = SignatureStore(context)

    // ------------------------------------------------------------------ Hilfen

    private fun open(): ActivityController<SettingsActivity> =
        Robolectric.buildActivity(SettingsActivity::class.java).setup()

    private fun <T : View> ActivityController<SettingsActivity>.find(type: Class<T>, match: (T) -> Boolean): T {
        fun search(view: View): T? {
            if (type.isInstance(view) && match(type.cast(view)!!)) return type.cast(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) search(view.getChildAt(i))?.let { return it }
            return null
        }
        return search(get().window.decorView) ?: throw AssertionError("nicht gefunden: ${type.simpleName}")
    }

    private fun ActivityController<SettingsActivity>.field(hint: String) = find(EditText::class.java) { it.hint == hint }

    private fun ActivityController<SettingsActivity>.button(prefix: String) =
        find(Button::class.java) { it.text.startsWith(prefix) }

    private fun click(button: Button) {
        button.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun question(): AlertDialog? = ShadowAlertDialog.getLatestAlertDialog()?.takeIf { it.isShowing }

    // ------------------------------------------------------------------ Tastenklang

    private fun setSystemVolume(volume: Int) = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        .setStreamVolume(AudioManager.STREAM_SYSTEM, volume, 0)

    /** Lädt die Klänge fertig, wartet die Kostprobe ab und gibt zurück, was dabei erklungen ist. */
    private fun ActivityController<SettingsActivity>.sample(): List<Int> {
        val sound = ReflectionHelpers.getField<KeySound>(get(), "sound")
        val looper = shadowOf(sound.handler.looper)
        looper.idle()
        val pool = shadowOf(sound.pool ?: return emptyList())
        val files = KeySoundStyle.entries.flatMap { it.all }
        assertTrue("Erst laden, dann spielen", files.none { pool.wasResourcePlayed(it) })
        store.keySound!!.all.forEach { pool.notifyResourceLoaded(it, true) }
        looper.idleFor(Duration.ofSeconds(3))
        return files.filter { pool.wasResourcePlayed(it) }.also { pool.clearPlayed() }
    }

    @Test
    fun choosingASoundPlaysAndStoresIt() {
        setSystemVolume(5)
        val settings = open()
        val button = settings.button("Tastenklang")
        assertEquals("Tastenklang: Satt", button.text)
        click(button)
        val list = question()!!.listView
        assertEquals(listOf("Aus", "Satt", "Hell", "Weich", "Schreibmaschine"), (0 until list.count).map { list.getItemAtPosition(it) })
        assertEquals("Der jetzige ist markiert", 1, list.checkedItemPosition)

        for ((row, style) in KeySoundStyle.entries.withIndex()) {
            shadowOf(question()).clickOnItem(row + 1)
            assertEquals(style, store.keySound)
            assertEquals("Tastenklang: ${style.label}", button.text)
            val played = settings.sample()
            assertTrue("Nur der gewählte Klang", style.all.containsAll(played))
            for (key in listOf(SoundKey.LETTER, SoundKey.SPACE, SoundKey.ENTER)) {
                assertTrue("$key beim Drücken", played.any { it in style.down(key) })
                assertTrue("$key beim Loslassen", played.any { it in style.up(key) })
            }
        }

        shadowOf(question()).clickOnItem(0)
        assertEquals(null, store.keySound)
        assertEquals("Tastenklang: aus", button.text)
        assertEquals(emptyList<Int>(), settings.sample())
        assertNull("Mit Ton gibt es nichts zu erklären", ShadowToast.getLatestToast())
        settings.pause()
        assertNull("Bleibt auch nach dem Verlassen aus", store.keySound)
    }

    @Test
    fun volumeIsStoredAndASilentPhoneIsExplained() {
        setSystemVolume(5)
        val settings = open()
        val bar = settings.find(SeekBar::class.java) { true }
        assertEquals(70, bar.progress)
        val listener = shadowOf(bar).onSeekBarChangeListener
        listener.onStartTrackingTouch(bar)
        listener.onProgressChanged(bar, 40, true)
        listener.onStopTrackingTouch(bar)
        assertEquals(40, store.keySoundVolume)
        assertTrue("Man hört die neue Lautstärke", settings.sample().isNotEmpty())
        assertNull(ShadowToast.getLatestToast())

        setSystemVolume(0)
        listener.onStopTrackingTouch(bar)
        assertTrue(ShadowToast.getTextOfLatestToast().contains("stumm"))
    }

    // ------------------------------------------------------------------ Abfragen

    @Test
    fun untouchedDefaultTemplatesAreNotStored() {
        open().pause()
        val prefs = context.getSharedPreferences("hazeberry_keyboard", Context.MODE_PRIVATE)
        // Sonst kämen verbesserte Vorlagen einer neuen Version nie an.
        assertTrue(!prefs.contains("query_templates"))
        assertEquals(FileCompose.DEFAULT_TEMPLATES, store.queryTemplatesText)
    }

    @Test
    fun resettingTemplatesAsksBeforeOverwritingOwnOnes() {
        store.queryTemplatesText = "=== Eigene\nMach etwas."
        val settings = open()
        val field = settings.field("Abfragen")
        click(settings.button("Vorlagen zurücksetzen"))
        question()!!.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertEquals("=== Eigene\nMach etwas.", field.text.toString())

        click(settings.button("Vorlagen zurücksetzen"))
        question()!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(FileCompose.DEFAULT_TEMPLATES, field.text.toString())

        // Es gibt nichts zu verlieren, also auch keine Frage.
        click(settings.button("Vorlagen zurücksetzen"))
        assertNull(question())
    }

    @Test
    fun newQueryKeepsEverythingAndSelectsItsName() {
        // Auch eine Abfrage, die bisher ohne Namen allein im Feld stand, bleibt erhalten.
        store.queryTemplatesText = "Fasse zusammen."
        val settings = open()
        val field = settings.field("Abfragen")
        click(settings.button("Neue Abfrage anlegen"))
        assertEquals("Neue Abfrage", field.text.substring(field.selectionStart, field.selectionEnd))
        field.text.replace(field.selectionStart, field.selectionEnd, "Übersetzen")
        field.append("Übersetze den Text oben.")
        settings.pause()
        assertEquals(
            listOf(QueryTemplate("Abfrage", "Fasse zusammen."), QueryTemplate("Übersetzen", "Übersetze den Text oben.")),
            store.queryTemplates
        )
    }

    @Test
    fun preselectedQueryIsShownAndCanBeCleared() {
        store.lastQuery = "Analysieren"
        val settings = open()
        val button = settings.button("Vorausgewählte Abfrage")
        assertEquals("Vorausgewählte Abfrage: Analysieren", button.text.toString())

        click(button)
        val list = question()!!.listView
        assertEquals(
            listOf("Keine Abfrage", "Zusammenfassen", "Analysieren", "Fragen finden"),
            (0 until list.count).map { list.getItemAtPosition(it).toString() }
        )
        assertEquals(2, list.checkedItemPosition)
        shadowOf(question()).clickOnItem(0)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("", store.lastQuery)
        assertEquals("Vorausgewählte Abfrage: keine", button.text.toString())
    }

    // ------------------------------------------------------------------ Signatur

    private fun taskerSets(text: String) {
        store.taskerToken = "geheim"
        TaskerReceiver().onReceive(
            context,
            Intent(TaskerReceiver.ACTION_SET_SIGNATURE)
                .putExtra(TaskerReceiver.EXTRA_TOKEN, "geheim")
                .putExtra(TaskerReceiver.EXTRA_TEXT, text)
        )
        assertEquals(text, store.signature)
    }

    @Test
    fun signatureSetByTaskerSurvivesOpenSettings() {
        store.signature = "Alt"
        val settings = open()
        val field = settings.field("Signatur (Ziel, Regeln, Stand)")

        // Seite im Hintergrund: Beim Zurückkommen steht die neue im Feld.
        settings.pause()
        taskerSets("Von Tasker\n")
        settings.resume()
        assertEquals("Von Tasker", field.text.toString())
        settings.pause()
        assertEquals("Von Tasker\n", store.signature)

        // Seite vorn: Verlassen oder "Speichern" schreibt die alte nicht zurück.
        settings.resume()
        taskerSets("Noch neuer")
        click(settings.button("Speichern"))
        assertEquals("Noch neuer", store.signature)
        assertEquals("Noch neuer", field.text.toString())
    }

    @Test
    fun editedSignatureIsSaved() {
        store.signature = "Alt"
        val settings = open()
        settings.field("Signatur (Ziel, Regeln, Stand)").setText("  Selbst geändert \n")
        settings.pause()
        assertEquals("Selbst geändert", store.signature)
        settings.resume()
        settings.field("Signatur (Ziel, Regeln, Stand)").setText("")
        settings.pause()
        assertEquals("", store.signature)
    }

    @Test
    fun exampleAsksBeforeOverwritingTheSignature() {
        store.signature = "Meine Signatur"
        val settings = open()
        val field = settings.field("Signatur (Ziel, Regeln, Stand)")
        click(settings.button("Beispiel einfügen"))
        assertEquals("Meine Signatur", field.text.toString())
        question()!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(field.text.toString(), field.text.startsWith("[Erinnerung an das Ziel]"))

        field.setText("")
        click(settings.button("Beispiel einfügen"))
        assertNull(question())
        assertTrue(field.text.startsWith("[Erinnerung an das Ziel]"))
    }

    // ------------------------------------------------------------------ FORGE

    @Test
    fun forgeKeyCanBeHiddenAndForgeOpensFromHere() {
        val settings = open()
        val switch = settings.find(Switch::class.java) { it.text.startsWith("Taste </>") }
        assertTrue(switch.isChecked)
        switch.isChecked = false
        settings.pause()
        assertFalse(store.forgeKey)
        settings.resume()
        assertFalse(switch.isChecked)

        click(settings.button("FORGE öffnen"))
        val started = shadowOf(settings.get()).nextStartedActivity
        assertEquals(ForgeActivity::class.java.name, started.component?.className)
        // Ohne Chat dahinter kommt der Code in die Zwischenablage statt in irgendein Feld.
        assertNull(started.getStringExtra(ForgeActivity.EXTRA_PACKAGE))
    }
}
