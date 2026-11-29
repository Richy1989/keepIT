package org.hyperstarit.keepitapp.offline

import org.hyperstarit.keepitapp.data.CreateNoteDto
import org.hyperstarit.keepitapp.data.NoteDto
import org.hyperstarit.keepitapp.data.NoteOrders
import org.hyperstarit.keepitapp.data.NotesFilter
import org.hyperstarit.keepitapp.data.NotesView
import org.hyperstarit.keepitapp.data.offline.PendingOp
import org.hyperstarit.keepitapp.data.offline.applyOp
import org.hyperstarit.keepitapp.data.offline.applyPending
import org.hyperstarit.keepitapp.data.offline.coalesce
import org.hyperstarit.keepitapp.data.offline.noteOrderOf
import org.hyperstarit.keepitapp.data.offline.remapNoteIds
import org.hyperstarit.keepitapp.data.offline.visibleNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * The custom note order offline (issue #66): how a queued move and the order setting change the
 * cache, how they coalesce and remap, and how the grid sorts. The server is the authority — these
 * hold the app to its rules (`NoteOrderService`), so a note placed offline or in standalone mode
 * lands where the server will put it.
 */
class NoteOrderOpsTest {

    private fun note(id: String, key: String?, updatedAtUtc: String = "2026-11-01T10:00:00Z", pinned: Boolean = false, archived: Boolean = false) =
        NoteDto(id = id, sortKey = key, updatedAtUtc = updatedAtUtc, isPinned = pinned, isArchived = archived)

    private fun grid(notes: List<NoteDto>, view: NotesView = NotesView.ACTIVE) =
        visibleNotes(notes, NotesFilter(view), NoteOrders.CUSTOM).map { it.id }

    private val abc = listOf(note("a", "a0"), note("b", "a1"), note("c", "a2"))

    @Test
    fun `a move lands between the notes it was dropped between`() {
        assertEquals(listOf("b", "c", "a"), grid(applyOp(abc, PendingOp.MoveNote("a", afterNoteId = "c"))))
        assertEquals(listOf("b", "a", "c"), grid(applyOp(abc, PendingOp.MoveNote("a", afterNoteId = "b", beforeNoteId = "c"))))
        assertEquals(listOf("c", "a", "b"), grid(applyOp(abc, PendingOp.MoveNote("c", afterNoteId = null, beforeNoteId = "a"))))
    }

    @Test
    fun `a move with no neighbours goes to the top, and one whose neighbours are gone stays`() {
        assertEquals(listOf("c", "a", "b"), grid(applyOp(abc, PendingOp.MoveNote("c"))))
        assertEquals(abc, applyOp(abc, PendingOp.MoveNote("a", afterNoteId = "gone")))
    }

    @Test
    fun `a move skips notes hidden from the view, as the server does`() {
        // The archived note sits between A and B in the one order all views share.
        val notes = listOf(note("a", "a0"), note("x", "a1", archived = true), note("b", "a2"), note("c", "a3"))

        val moved = applyOp(notes, PendingOp.MoveNote("c", afterNoteId = "a", beforeNoteId = "b"))

        assertEquals(listOf("a", "c", "b"), grid(moved))
        assertEquals(listOf("a", "c", "x", "b"), moved.sortedBy { it.sortKey }.map { it.id })
    }

    @Test
    fun `a note made offline goes on top of the custom order`() {
        val created = applyOp(abc, PendingOp.Create("local-1", CreateNoteDto(title = "New")))

        assertEquals(listOf("local-1", "a", "b", "c"), grid(created))
    }

    @Test
    fun `turning custom on places the notes without a place after the rest, newest first`() {
        val notes = listOf(
            note("old", null, updatedAtUtc = "2026-01-01T00:00:00Z"),
            note("placed", "a0"),
            note("edited", null, updatedAtUtc = "2026-11-20T00:00:00Z"),
        )

        val placed = applyOp(notes, PendingOp.SetNoteOrder(NoteOrders.CUSTOM))

        assertEquals(listOf("placed", "edited", "old"), grid(placed))
        placed.forEach { assertNotNull(it.id, it.sortKey) }
    }

    @Test
    fun `pins stay on top, and reminders and trash ignore the custom order`() {
        val notes = listOf(note("a", "a0"), note("b", "a1", pinned = true))
        assertEquals(listOf("b", "a"), grid(notes))

        val trashed = listOf(
            note("old", "a0", updatedAtUtc = "2026-01-01T00:00:00Z").copy(isTrashed = true),
            note("new", "a1", updatedAtUtc = "2026-11-01T00:00:00Z").copy(isTrashed = true),
        )
        assertEquals(listOf("new", "old"), grid(trashed, NotesView.TRASHED))
    }

    @Test
    fun `latest first ignores the keys`() {
        val notes = listOf(note("old", "a0", "2026-01-01T00:00:00Z"), note("new", "a1", "2026-11-01T00:00:00Z"))

        assertEquals(listOf("new", "old"), visibleNotes(notes, NotesFilter(), NoteOrders.UPDATED).map { it.id })
    }

    @Test
    fun `a later move of a note replaces the earlier, and the last order chosen wins`() {
        val first = PendingOp.MoveNote("a", afterNoteId = "b")
        val second = PendingOp.MoveNote("a", afterNoteId = "c")
        val other = PendingOp.MoveNote("b", afterNoteId = "c")

        assertEquals(listOf(other, second), coalesce(coalesce(listOf(first), other), second))

        val orders = coalesce(listOf(PendingOp.SetNoteOrder(NoteOrders.CUSTOM)), PendingOp.SetNoteOrder(NoteOrders.UPDATED))
        assertEquals(1, orders.size)
        assertEquals(NoteOrders.UPDATED, noteOrderOf(NoteOrders.CUSTOM, orders))
        assertEquals(NoteOrders.CUSTOM, noteOrderOf(NoteOrders.CUSTOM, emptyList()))
        assertEquals(NoteOrders.UPDATED, noteOrderOf(null, emptyList()))
    }

    @Test
    fun `deleting a note drops its queued moves`() {
        val ops = coalesce(listOf(PendingOp.MoveNote("a", afterNoteId = "b")), PendingOp.Delete("a"))

        assertEquals(listOf("delete"), ops.map { if (it is PendingOp.Delete) "delete" else "other" })
    }

    @Test
    fun `a note made offline is remapped wherever a move names it`() {
        val ops = listOf(
            PendingOp.MoveNote("local-1", afterNoteId = "a"),
            PendingOp.MoveNote("b", afterNoteId = "local-1", beforeNoteId = "c"),
            PendingOp.MoveNote("c", beforeNoteId = "local-1"),
        )

        val remapped = remapNoteIds(ops, "local-1", "real").filterIsInstance<PendingOp.MoveNote>()

        assertEquals(listOf("real", "b", "c"), remapped.map { it.noteId })
        assertEquals("real", remapped[1].afterNoteId)
        assertEquals("real", remapped[2].beforeNoteId)
    }

    @Test
    fun `a queued move survives a refetch that knows nothing of it`() {
        val fetched = abc
        val pending = listOf(PendingOp.MoveNote("a", afterNoteId = "c"))

        assertEquals(listOf("b", "c", "a"), grid(applyPending(fetched, pending)))
    }
}
