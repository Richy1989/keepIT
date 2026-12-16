package org.hyperstarit.keepitapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The text size settings: what they store, what they fall back to, and how the steps relate.
 *
 * The keys are written to the phone's preferences, so renaming one would quietly reset everyone who
 * picked it; the fallback is what an existing install gets on the update that introduced the
 * setting, so it must draw at exactly the size the app already had.
 */
class TextSizePrefTest {

    @Test
    fun `the stored keys never change`() {
        // Kept literal: a rename must fail here, not reset users' choices.
        assertEquals(listOf("small", "default", "large", "larger"), TextSizePref.entries.map { it.key })
    }

    @Test
    fun `every choice survives a round trip through its key`() {
        for (size in TextSizePref.entries) assertEquals(size, TextSizePref.fromKey(size.key))
    }

    @Test
    fun `nothing stored means the size the app had before the setting existed`() {
        assertEquals(TextSizePref.Default, TextSizePref.fromKey(null))
        assertEquals(1f, TextSizePref.Default.scale)
    }

    @Test
    fun `a key this build doesn't know falls back rather than throwing`() {
        assertEquals(TextSizePref.Default, TextSizePref.fromKey("huge"))
        assertEquals(TextSizePref.Default, TextSizePref.fromKey(""))
        assertEquals(TextSizePref.Default, TextSizePref.fromKey("LARGE"))
    }

    @Test
    fun `the steps grow in the order the picker lists them`() {
        val scales = TextSizePref.entries.map { it.scale }
        assertEquals(scales.sorted(), scales)
        assertEquals(scales.size, scales.toSet().size)
        assertTrue("a step that shrinks text to nothing", scales.all { it > 0.5f })
    }

    @Test
    fun `notes and the widget keep their sizes apart`() {
        // Two settings: one key for both would make the widget follow the notes, or the reverse.
        assertNotEquals(Appearance.KEY_NOTE_TEXT_SIZE, Appearance.KEY_WIDGET_TEXT_SIZE)
        assertTrue(Appearance.KEY_NOTE_TEXT_SIZE !in listOf(Appearance.KEY_THEME, Appearance.KEY_NOTES_LAYOUT))
        assertTrue(Appearance.KEY_WIDGET_TEXT_SIZE !in listOf(Appearance.KEY_THEME, Appearance.KEY_NOTES_LAYOUT))
    }
}
