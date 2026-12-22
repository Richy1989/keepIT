package org.hyperstarit.keepitapp.offline

import org.hyperstarit.keepitapp.data.UpdateNoteDto
import org.hyperstarit.keepitapp.data.NoteFields
import org.hyperstarit.keepitapp.data.NoteTypes
import org.hyperstarit.keepitapp.data.offline.PendingOp
import org.hyperstarit.keepitapp.data.offline.coalesce
import org.hyperstarit.keepitapp.data.offline.isRefusal
import org.hyperstarit.keepitapp.data.plainErrorText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which answers end a queued change, what the user is told, and what a merged text edit started from. */
class RefusalTest {

    @Test
    fun `only an answer that will stay the same is a refusal`() {
        assertEquals(listOf(400, 403, 404, 409, 413), listOf(400, 401, 403, 404, 408, 409, 413, 429, 500, 502, 503).filter(::isRefusal))
    }

    @Test
    fun `the server's sentence is shown, a proxy's page is not`() {
        assertEquals("There is no storage space left.", plainErrorText("There is no storage space left.\n"))
        assertEquals("Quoted.", plainErrorText("\"Quoted.\""))
        assertNull(plainErrorText("<html><body>413</body></html>"))
        assertNull(plainErrorText("""{"title":"x"}"""))
        assertNull(plainErrorText(""))
        assertNull(plainErrorText("x".repeat(201)))
    }

    private fun edit(body: String, base: String?, vararg fields: String) = PendingOp.Update(
        "n", UpdateNoteDto(type = NoteTypes.TEXT, body = body, bodyBase = base, fields = fields.toList()),
    )

    @Test
    fun `two queued text edits merge into one that starts where the first did`() {
        val merged = coalesce(listOf(edit("ab", "a", NoteFields.BODY)), edit("abc", "ab", NoteFields.BODY)).single() as PendingOp.Update
        assertEquals("abc" to "a", merged.dto.body to merged.dto.bodyBase)
    }

    @Test
    fun `an earlier edit of something else leaves the text's start alone`() {
        val merged = coalesce(listOf(edit("a", "a", NoteFields.TITLE)), edit("ab", "a2", NoteFields.BODY)).single() as PendingOp.Update
        assertEquals("a2", merged.dto.bodyBase)
    }
}
