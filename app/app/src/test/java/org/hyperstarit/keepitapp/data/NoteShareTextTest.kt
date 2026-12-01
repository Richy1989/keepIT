package org.hyperstarit.keepitapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM tests for the plain text the selection's Share sends to other apps. */
class NoteShareTextTest {

    private fun text(id: String, title: String? = null, body: String? = null) =
        NoteDto(id = id, title = title, body = body)

    private fun checklist(id: String, title: String?, vararg rows: Triple<String, Boolean, Int>) =
        NoteDto(
            id = id,
            type = NoteTypes.CHECKLIST,
            title = title,
            checklistItems = rows.mapIndexed { i, (t, checked, indent) ->
                ChecklistItemDto(id = "$id-$i", text = t, isChecked = checked, indent = indent, order = i)
            },
        )

    @Test
    fun `a text note is its title, a blank line, then its body`() {
        assertEquals("Ideas\n\nOne\nTwo", shareText(listOf(text("a", " Ideas ", "One\nTwo\n"))))
    }

    @Test
    fun `a note without a title is its body alone, and one without a body its title`() {
        assertEquals("Just body", shareText(listOf(text("a", body = "Just body"))))
        assertEquals("Just title", shareText(listOf(text("a", title = "Just title", body = "  "))))
    }

    @Test
    fun `a checklist is its rows in display order, ticked ones last, sub-items indented`() {
        val note = checklist(
            "c", "Shopping",
            Triple("Milk", true, 0),
            Triple("Fruit", false, 0),
            Triple("Apples", false, 1),
            Triple(" ", false, 0),
        )
        assertEquals("Shopping\n\n☐ Fruit\n  ☐ Apples\n☑ Milk", shareText(listOf(note)))
    }

    @Test
    fun `several notes are separated by a rule, and empty ones are left out`() {
        val result = shareText(listOf(text("a", "A"), text("b"), text("c", body = "C")))
        assertEquals("A\n\n———\n\nC", result)
    }

    @Test
    fun `the subject is the title of a single note only`() {
        assertEquals("Ideas", shareSubject(listOf(text("a", "Ideas"))))
        assertNull(shareSubject(listOf(text("a", " "))))
        assertNull(shareSubject(listOf(text("a", "A"), text("b", "B"))))
    }
}
