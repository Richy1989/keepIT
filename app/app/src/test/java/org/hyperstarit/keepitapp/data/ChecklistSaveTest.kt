package org.hyperstarit.keepitapp.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which checklist rows the editor saves ([rowsToSave]). The web client's `rowsToSave` in
 * `web/src/features/notes/checklist.ts` is the same rule, with the same cases in its tests.
 */
class ChecklistSaveTest {

    private fun row(text: String, order: Int) =
        ChecklistItemDto(id = "i$order", text = text, isChecked = false, indent = 0, order = order)

    @Test
    fun `an empty row between filled ones is kept and the empty rows at the end are dropped`() {
        val saved = listOf(row(" Milk ", 0), row("", 1), row("  ", 2), row("Eggs", 3), row("", 4), row(" ", 5)).rowsToSave()

        assertEquals(listOf("Milk", "", "", "Eggs"), saved.map { it.text })
        assertEquals(listOf(0, 1, 2, 3), saved.map { it.order })
    }

    @Test
    fun `a list of nothing but empty rows saves as no rows`() {
        assertEquals(emptyList<ChecklistItemDto>(), listOf(row("", 0), row(" ", 1)).rowsToSave())
    }
}
