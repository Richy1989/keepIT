package org.hyperstarit.keepitapp.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** The caret stays with its text when someone else's comes in; the cases of the web's `moveCaret`. */
class TextCaretTest {
    @Test
    fun `the caret stays with the text around it`() {
        assertEquals("a line above moves it along", 12, moveCaret("one\ntwo", "zero\none\ntwo", 7))
        assertEquals("a line below doesn't", 3, moveCaret("one\ntwo", "one\ntwo\nthree", 3))
        assertEquals(7, moveCaret("one\ntwo", "one\ntwo\nthree", 7))
        assertEquals("inside what was replaced", 2, moveCaret("abcdef", "abXYef", 3))
    }
}
