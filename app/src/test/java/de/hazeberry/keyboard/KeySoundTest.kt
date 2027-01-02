package de.hazeberry.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Die mitgelieferten Klänge, siehe tools/tastenklang.py. Wann sie erklingen, prüft [KeyboardViewTest]. */
@RunWith(RobolectricTestRunner::class)
class KeySoundTest {

    private val resources = RuntimeEnvironment.getApplication().resources

    private fun name(file: Int) = resources.getResourceEntryName(file)

    @Test
    fun everyFileBelongsToItsKey() {
        for (style in KeySoundStyle.entries) {
            fun check(files: List<Int>, key: String, count: Int) = assertEquals(
                (1..count).map { "${style.name.lowercase()}_${key}_$it" }, files.map { name(it) }
            )
            check(style.down(SoundKey.LETTER), "letter", 5)
            check(style.down(SoundKey.SPACE), "space", 2)
            check(style.down(SoundKey.ENTER), "enter", 1)
            check(style.down(SoundKey.DELETE), "delete", 2)
            check(style.up(SoundKey.LETTER), "letter_up", 3)
            for (key in SoundKey.entries - SoundKey.LETTER) check(style.up(key), "big_up", 1)
            assertEquals(14, style.all.toSet().size)
        }
    }

    /** Nur mit 48 kHz nimmt Android den kurzen Weg zum Lautsprecher, siehe KeySound.RATE. */
    @Test
    fun filesPlayWithoutDelayAndWithoutCracking() {
        for (file in KeySoundStyle.entries.flatMap { it.all }) {
            val name = name(file)
            val data = ByteBuffer.wrap(resources.openRawResource(file).use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("$name: Kanäle", 1, data.getShort(22).toInt())
            assertEquals("$name: Abtastrate", 48000, data.getInt(24))
            assertEquals("$name: Bits", 16, data.getShort(34).toInt())
            val samples = (44 until data.capacity() step 2).map { data.getShort(it).toInt() }
            assertEquals("$name beginnt mit einem Knacken", 0, samples.first())
            assertEquals("$name endet mit einem Knacken", 0, samples.last())
            val peak = samples.maxOf { abs(it) }
            assertTrue("$name: Ausschlag $peak", peak in 3000..30000)
            // Der Schlag kommt sofort: Nach 25 ms muss der lauteste Augenblick vorbei sein.
            assertTrue("$name kommt zu spät", samples.indexOfFirst { abs(it) == peak } < 48 * 25)
        }
    }
}
