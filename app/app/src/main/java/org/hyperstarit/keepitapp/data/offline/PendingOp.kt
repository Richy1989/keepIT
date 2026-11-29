package org.hyperstarit.keepitapp.data.offline

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.hyperstarit.keepitapp.data.CreateListDto
import org.hyperstarit.keepitapp.data.CreateNoteDto
import org.hyperstarit.keepitapp.data.MediaKinds
import org.hyperstarit.keepitapp.data.NoteStateDto
import org.hyperstarit.keepitapp.data.SetNoteReminderDto
import org.hyperstarit.keepitapp.data.UpdateListDto
import org.hyperstarit.keepitapp.data.UpdateNoteDto
import java.util.UUID

/**
 * One queued offline mutation, mirroring the [org.hyperstarit.keepitapp.data.NotesRepository]
 * mutations 1:1 — the note ops (create, update, set-state, set-lists, set-reminder,
 * clear-reminder, delete, attach/delete media, empty trash, move in the custom order), the list
 * ops (create, rename, delete) and the note-order setting. Ops are
 * persisted in the outbox file and replayed FIFO against the same REST endpoints once the server is
 * reachable — payloads are absolute (full DTOs, not diffs), so replay is idempotent. An [Update]
 * names the fields it changed ([org.hyperstarit.keepitapp.data.UpdateNoteDto.fields]) and the
 * server sets only those, so concurrent edits are last-write-wins per field rather than per note.
 *
 * A note or list created offline is identified by a client-generated temp id ([Create.tempId],
 * [CreateList.tempId], prefixed so it can never collide with a server GUID); ops queued against it
 * are rewritten to the real id when the POST lands (see [Outbox.remapId] and [Outbox.remapListId]).
 * The POST carries the temp id's UUID ([clientIdOf]), which the server keeps as the real id: a
 * create sent again because its answer was lost gets back what the first one made, not a copy. The
 * server answers such a resend with what it already holds, so a create that has gone out ([sent])
 * takes in nothing more — see [coalesce].
 *
 * In standalone mode the queue never drains: it is the complete record of everything made on this
 * device, kept so that connecting to a server later can replay it into an account.
 */
@Serializable
sealed class PendingOp {
    abstract val opId: String
    abstract val enqueuedAtUtc: String

    /**
     * What this op targets — the temp id for a [Create] or [CreateList], the note id for the other
     * note ops, the list id for the other list ops. Note and list ids never collide (server GUIDs
     * and random temp ids alike), so one field serves both. [EmptyTrash] targets several notes and
     * so none on its own: its empty id matches nothing.
     */
    val targetId: String
        get() = when (this) {
            is Create -> tempId
            is Update -> noteId
            is SetState -> noteId
            is SetLists -> noteId
            is SetReminder -> noteId
            is ClearReminder -> noteId
            is Delete -> noteId
            is AttachMedia -> noteId
            is DeleteMedia -> noteId
            is EmptyTrash -> ""
            is MoveNote -> noteId
            // A setting of the user's, not of a note or list.
            is SetNoteOrder -> ""
            is CreateList -> tempId
            is UpdateList -> listId
            is DeleteList -> listId
        }

    @Serializable
    @SerialName("create")
    data class Create(
        val tempId: String,
        val dto: CreateNoteDto,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
        /**
         * True once the POST has gone out ([Outbox.markSent]), answered or not: the server may hold
         * the note already, and would answer a resend with that, ignoring [dto]. So later changes
         * queue as ops of their own instead of folding into this one.
         */
        val sent: Boolean = false,
    ) : PendingOp()

    @Serializable
    @SerialName("update")
    data class Update(
        val noteId: String,
        val dto: UpdateNoteDto,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    @Serializable
    @SerialName("setState")
    data class SetState(
        val noteId: String,
        val state: NoteStateDto,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    @Serializable
    @SerialName("setLists")
    data class SetLists(
        val noteId: String,
        val listIds: List<String>,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    @Serializable
    @SerialName("setReminder")
    data class SetReminder(
        val noteId: String,
        val dto: SetNoteReminderDto,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    @Serializable
    @SerialName("clearReminder")
    data class ClearReminder(
        val noteId: String,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    @Serializable
    @SerialName("delete")
    data class Delete(
        val noteId: String,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    /**
     * Attaches an image to a note. Unlike every other op this one references a *file*:
     * [stagedPath] points at an app-private copy made when the user picked the image.
     *
     * A `content://` grant is revocable and dies on reboot, while this op routinely outlives both —
     * so the bytes must be ours before the op is queued. The staged file is deleted once the upload
     * lands or fails for good (see [SyncEngine]).
     */
    @Serializable
    @SerialName("attachMedia")
    data class AttachMedia(
        val noteId: String,
        val stagedPath: String,
        val tempMediaId: String,
        /**
         * [org.hyperstarit.keepitapp.data.MediaKinds] - what the staged file is, so the UI can draw
         * a queued recording as a player without opening the file to find out.
         */
        val kind: String = MediaKinds.IMAGE,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp() {
        /** True for a queued voice note. */
        val isAudio: Boolean get() = kind == MediaKinds.AUDIO
    }

    /** Removes an image from a note. */
    @Serializable
    @SerialName("deleteMedia")
    data class DeleteMedia(
        val noteId: String,
        val mediaId: String,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    /**
     * Empties the trash of [noteIds], the notes the user saw there when they chose "Delete all":
     * their own notes are deleted, and they leave the ones shared with them. One op rather than a
     * Delete per note, because a note shared with the user can't be deleted by them, and one
     * request instead of hundreds. Never carries a temp id: see [coalesce].
     */
    @Serializable
    @SerialName("emptyTrash")
    data class EmptyTrash(
        val noteIds: List<String>,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    /**
     * Moves a note in the custom order (issue #66), between the notes it was dropped between as the
     * grid showed them: right after [afterNoteId], else right before [beforeNoteId], else (neither
     * named) to the top — the server's rule, which [applyOp] follows locally. Neighbours rather than
     * a key, so a move replayed long after it was made (standalone, or offline) still lands next to
     * the same notes; either may be a temp id, remapped like the moved note's own ([Outbox.remapId]).
     */
    @Serializable
    @SerialName("moveNote")
    data class MoveNote(
        val noteId: String,
        val afterNoteId: String? = null,
        val beforeNoteId: String? = null,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    /**
     * Chooses how the notes are ordered ([org.hyperstarit.keepitapp.data.NoteOrders]), a setting the
     * server keeps for all the user's devices. Queued like a note change, so it works offline and in
     * standalone mode, where the queue is where the choice lives until a server is connected.
     */
    @Serializable
    @SerialName("setNoteOrder")
    data class SetNoteOrder(
        val order: String,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    /**
     * Creates a list under a temp id. Notes can be filed into it straight away: their queued ops
     * carry the temp id until this op replays and [Outbox.remapListId] swaps in the server's.
     */
    @Serializable
    @SerialName("createList")
    data class CreateList(
        val tempId: String,
        val dto: CreateListDto,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
        /** True once the POST has gone out; see [Create.sent]. */
        val sent: Boolean = false,
    ) : PendingOp()

    /** Renames and/or recolors a list; a null field in [dto] is left unchanged, as on the server. */
    @Serializable
    @SerialName("updateList")
    data class UpdateList(
        val listId: String,
        val dto: UpdateListDto,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    /** Deletes a list. The notes filed in it survive; only their membership goes. */
    @Serializable
    @SerialName("deleteList")
    data class DeleteList(
        val listId: String,
        override val opId: String = newOpId(),
        override val enqueuedAtUtc: String = "",
    ) : PendingOp()

    companion object {
        /** Prefix marking a client-generated note or list id awaiting its server id. */
        const val TEMP_ID_PREFIX = "local-"

        fun newTempId(): String = TEMP_ID_PREFIX + UUID.randomUUID()

        fun newOpId(): String = UUID.randomUUID().toString()

        fun isTempId(id: String): Boolean = id.startsWith(TEMP_ID_PREFIX)

        /**
         * The id a create sends for the note, list or attachment queued under [localId]: its UUID,
         * without the temp prefix. Null when there is none to send (the server then picks one).
         */
        fun clientIdOf(localId: String): String? =
            localId.removePrefix(TEMP_ID_PREFIX).takeIf { id ->
                runCatching { UUID.fromString(id) }.getOrNull()?.toString() == id.lowercase()
            }
    }
}
