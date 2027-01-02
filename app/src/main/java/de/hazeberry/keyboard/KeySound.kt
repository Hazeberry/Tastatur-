package de.hazeberry.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import kotlin.random.Random

/** Was gedrückt wurde. Große Tasten klingen anders als ein Buchstabe. */
enum class SoundKey { LETTER, SPACE, ENTER, DELETE }

/**
 * Die Klänge zur Auswahl, je Taste beim Drücken und beim Loslassen. Mehrere Fassungen, damit schnelles Tippen
 * lebendig klingt. Alles ist berechnet und nicht aufgenommen: siehe tools/tastenklang.py.
 */
enum class KeySoundStyle(
    val label: String,
    private val letter: List<Int>,
    private val space: List<Int>,
    private val enter: List<Int>,
    private val delete: List<Int>,
    private val letterUp: List<Int>,
    private val bigUp: List<Int>
) {
    RICH(
        "Satt",
        letter = listOf(
            R.raw.rich_letter_1, R.raw.rich_letter_2, R.raw.rich_letter_3, R.raw.rich_letter_4, R.raw.rich_letter_5
        ),
        space = listOf(R.raw.rich_space_1, R.raw.rich_space_2),
        enter = listOf(R.raw.rich_enter_1),
        delete = listOf(R.raw.rich_delete_1, R.raw.rich_delete_2),
        letterUp = listOf(R.raw.rich_letter_up_1, R.raw.rich_letter_up_2, R.raw.rich_letter_up_3),
        bigUp = listOf(R.raw.rich_big_up_1)
    ),
    BRIGHT(
        "Hell",
        letter = listOf(
            R.raw.bright_letter_1, R.raw.bright_letter_2, R.raw.bright_letter_3, R.raw.bright_letter_4,
            R.raw.bright_letter_5
        ),
        space = listOf(R.raw.bright_space_1, R.raw.bright_space_2),
        enter = listOf(R.raw.bright_enter_1),
        delete = listOf(R.raw.bright_delete_1, R.raw.bright_delete_2),
        letterUp = listOf(R.raw.bright_letter_up_1, R.raw.bright_letter_up_2, R.raw.bright_letter_up_3),
        bigUp = listOf(R.raw.bright_big_up_1)
    ),
    SOFT(
        "Weich",
        letter = listOf(
            R.raw.soft_letter_1, R.raw.soft_letter_2, R.raw.soft_letter_3, R.raw.soft_letter_4, R.raw.soft_letter_5
        ),
        space = listOf(R.raw.soft_space_1, R.raw.soft_space_2),
        enter = listOf(R.raw.soft_enter_1),
        delete = listOf(R.raw.soft_delete_1, R.raw.soft_delete_2),
        letterUp = listOf(R.raw.soft_letter_up_1, R.raw.soft_letter_up_2, R.raw.soft_letter_up_3),
        bigUp = listOf(R.raw.soft_big_up_1)
    ),
    TYPEWRITER(
        "Schreibmaschine",
        letter = listOf(
            R.raw.typewriter_letter_1, R.raw.typewriter_letter_2, R.raw.typewriter_letter_3,
            R.raw.typewriter_letter_4, R.raw.typewriter_letter_5
        ),
        space = listOf(R.raw.typewriter_space_1, R.raw.typewriter_space_2),
        enter = listOf(R.raw.typewriter_enter_1),
        delete = listOf(R.raw.typewriter_delete_1, R.raw.typewriter_delete_2),
        letterUp = listOf(R.raw.typewriter_letter_up_1, R.raw.typewriter_letter_up_2, R.raw.typewriter_letter_up_3),
        bigUp = listOf(R.raw.typewriter_big_up_1)
    );

    val all: List<Int> get() = letter + space + enter + delete + letterUp + bigUp

    fun down(key: SoundKey): List<Int> = when (key) {
        SoundKey.LETTER -> letter
        SoundKey.SPACE -> space
        SoundKey.ENTER -> enter
        SoundKey.DELETE -> delete
    }

    fun up(key: SoundKey): List<Int> = if (key == SoundKey.LETTER) letterUp else bigUp
}

/**
 * Lässt die Tasten klingen. Läuft in einem eigenen Thread, denn Android braucht für jeden Klang bis zu 10 ms,
 * und so lange müsste sonst das Tippen warten.
 *
 * Welche Fassung erklingt, entscheidet allein der Zufall, nie der Buchstabe. Sonst könnte man aus einer
 * Tonaufnahme heraushören, was jemand tippt.
 */
class KeySound(context: Context, private val store: SignatureStore) {

    private companion object {
        /** Zählt wie die Tastentöne des Systems: Auf lautlos und Vibration bleibt alles still. */
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        /** So viele Klänge dürfen gleichzeitig ausklingen. */
        const val STREAMS = 8

        /** Immer das Originaltempo. Jedes andere müsste Android umrechnen, und der Klang käme später. */
        const val RATE = 1f
    }

    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val thread = HandlerThread("Tastenklang", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    internal val handler = Handler(thread.looper)

    // Alles Weitere wird nur in diesem Thread benutzt.
    internal var pool: SoundPool? = null
    private var style: KeySoundStyle? = null
    private val ids = HashMap<Int, Int>()
    private val lastPlayed = HashMap<List<Int>, Int>()
    private var stillLoading = 0
    private var afterLoading: () -> Unit = {}

    /** Sind die Tasten gerade unhörbar, weil das Handy auf lautlos oder Vibration steht? */
    val muted: Boolean get() = audio.getStreamVolume(AudioManager.STREAM_SYSTEM) == 0

    /** Lädt den eingestellten Klang, damit er beim ersten Tastendruck bereit ist. */
    fun prepare() {
        handler.post { load() }
    }

    fun down(key: SoundKey) {
        handler.post { play { it.down(key) } }
    }

    fun up(key: SoundKey) {
        handler.post { play { it.up(key) } }
    }

    /** Kostprobe für die Einstellungen: ein kurzes Wort, Leertaste, noch eins, Enter. */
    fun preview() {
        handler.removeCallbacksAndMessages(null)
        handler.post { load(::playSample) }
    }

    fun release() {
        handler.post {
            pool?.release()
            pool = null
            style = null
        }
        thread.quitSafely()
    }

    /** Lädt den eingestellten Klang, wenn er noch nicht da ist. [then] läuft, sobald alles bereit ist. */
    private fun load(then: () -> Unit = {}) {
        val wanted = store.keySound
        if (wanted != style) {
            pool?.release()
            ids.clear()
            style = wanted
            stillLoading = wanted?.all?.size ?: 0
            pool = wanted?.let {
                SoundPool.Builder().setMaxStreams(STREAMS).setAudioAttributes(ATTRIBUTES).build()
            }?.also { new ->
                // Ein eben abgelöster Klang meldet sich vielleicht noch.
                new.setOnLoadCompleteListener { which, _, _ -> if (which == pool && --stillLoading == 0) afterLoading() }
                wanted.all.forEach { ids[it] = new.load(app, it, 1) }
            }
        }
        if (stillLoading == 0) then() else afterLoading = then
    }

    private fun play(choose: (KeySoundStyle) -> List<Int>) {
        val sounds = choose(style ?: return)
        if (muted) return // Gar nicht erst anfangen, das spart Akku.
        val sound = sounds.filter { it != lastPlayed[sounds] }.ifEmpty { sounds }.random()
        lastPlayed[sounds] = sound
        // Das Ohr hört nicht linear: Erst das Quadrat macht den Regler gleichmäßig. Kein Anschlag ist gleich fest.
        val level = store.keySoundVolume / 100f
        val volume = level * level * Random.nextDouble(0.85, 1.0).toFloat()
        pool?.play(ids.getValue(sound), volume, volume, 1, 0, RATE)
    }

    private fun playSample() {
        var at = 0L
        for (key in listOf(SoundKey.LETTER, SoundKey.LETTER, SoundKey.LETTER, SoundKey.LETTER, SoundKey.SPACE,
            SoundKey.LETTER, SoundKey.LETTER, SoundKey.LETTER, SoundKey.ENTER)) {
            handler.postDelayed({ play { it.down(key) } }, at)
            handler.postDelayed({ play { it.up(key) } }, at + 80)
            at += Random.nextLong(110, 190)
        }
    }
}
