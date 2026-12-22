package org.hyperstarit.keepitapp.data.offline

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.hyperstarit.keepitapp.data.ApiClient
import org.hyperstarit.keepitapp.data.EmptyTrashDto
import org.hyperstarit.keepitapp.data.ListDto
import org.hyperstarit.keepitapp.data.MoveNoteDto
import org.hyperstarit.keepitapp.data.NoteOrders
import org.hyperstarit.keepitapp.data.RefreshFailedException
import org.hyperstarit.keepitapp.data.NoteDto
import org.hyperstarit.keepitapp.data.NoteMediaDto
import org.hyperstarit.keepitapp.data.ServerFeatures
import org.hyperstarit.keepitapp.data.SetNoteListsDto
import org.hyperstarit.keepitapp.data.plainErrorText
import retrofit2.HttpException
import java.util.concurrent.atomic.AtomicBoolean

/** What the sync engine is doing right now, for the notes screen's status strip. */
enum class SyncStatus { IDLE, SYNCING, OFFLINE }

/**
 * Drains the [Outbox] against the REST API and then refetches everything — the counterpart of the
 * web's "mutate then refetch", batched up for reconnection. Triggered ([kick]) on sign-in, on
 * connectivity return, on every enqueue, on SignalR pushes, and by pull-to-refresh; runs are
 * single-flight, and a kick during a run gets a follow-up pass only if the run's fetch didn't
 * already cover it — which is what keeps the server's echo of this device's own writes from
 * costing a second full refetch ([SyncGate] has the reasoning).
 *
 * Every request counts against the server's rate limit, so a pass is kept to what it needs: the
 * server's version is read once per connection rather than every pass ([ServerFeatures.refreshIfStale]),
 * and a 429 makes the engine wait as long as the server's `Retry-After` says, then try again by
 * itself — rather than retrying on the next trigger, straight back into the limit.
 *
 * Failure policy per op: network/5xx stops the run (the queue keeps its head and a later trigger
 * retries); a 401 defers to the session (queue retained — re-login resumes replay). Any other 4xx
 * is taken for the server's word only once it is known to be the server's: a proxy whose server is
 * down for an update answers 404 or 403 too, and believing it threw away the whole queue. So keepIT
 * is asked for its version ([keepItAnswers]) and the op sent once more; without an answer the run
 * stops like any outage, and a second refusal is permanent for that op, which is dropped with a message on [syncErrors] so the user learns a
 * change didn't stick (e.g. the note was deleted on another device). Nothing the user made is
 * dropped with it: a refused image goes to the gallery, a refused note's text to Documents
 * ([NoteTextRescue]). An op the server fails on every time (5xx) while it answers otherwise is
 * reported as [SyncProblem.StuckChange], for the user to skip, with the same rescue. What stopped a run is handed
 * to [ConnectivityMonitor.markOffline] as a [SyncProblem], so "offline" can say why.
 *
 * In standalone mode ([isStandalone]) there is no server, so every run is a no-op and the outbox is
 * left exactly as it is — it is the device's record of everything, waiting for a server to be
 * connected. This holds for every caller, the widget's refresh and background worker included,
 * which is why the check lives here rather than at the call sites.
 */
class SyncEngine(
    private val client: ApiClient,
    private val outbox: Outbox,
    private val connectivity: ConnectivityMonitor,
    private val scope: CoroutineScope,
    private val updater: CacheUpdater,
    private val staging: MediaStaging,
    private val textRescue: NoteTextRescue,
    private val serverFeatures: ServerFeatures,
    private val isStandalone: () -> Boolean,
) {
    /** How synced data lands in the repository's cache — implemented by NotesRepository. */
    interface CacheUpdater {
        /**
         * The server's data, with [noteOrder] its `noteOrder` setting: null when it wasn't read
         * (the server's version isn't known yet), [org.hyperstarit.keepitapp.data.NoteOrders.UPDATED]
         * from a server older than 1.7, which has no other.
         */
        suspend fun onFetched(notes: List<NoteDto>, lists: List<ListDto>, stillPending: List<PendingOp>, noteOrder: String?)
        suspend fun onIdRemapped(tempId: String, realId: String)
        suspend fun onMediaUploaded(noteId: String, media: NoteMediaDto)
        suspend fun onListIdRemapped(tempId: String, realId: String)

        /**
         * The server took a note order: it is the stored one from now on, before the op that chose
         * it leaves the outbox, so the grid doesn't flick back to the old order until the next fetch.
         */
        suspend fun onNoteOrderSaved(order: String)

        /** A list the server refused to create is gone for good; drop it and every membership in it. */
        suspend fun onListDropped(tempId: String)
    }

    var onUnauthorized: (() -> Unit)? = null

    val status = MutableStateFlow(SyncStatus.IDLE)

    /** Human-readable messages for ops dropped as permanently failed. */
    val syncErrors = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** How often in a row the op at the head failed with a server error while the server was up. */
    private var failing: Pair<String, Int>? = null

    private val syncMutex = Mutex()
    private val gate = SyncGate(System::currentTimeMillis)

    /** Whether a [kick] loop is running; one at a time, and it picks up every kick made meanwhile. */
    private val loopRunning = AtomicBoolean(false)

    /** Fire-and-forget sync request; safe to call from anywhere, collapses concurrent calls. */
    fun kick() {
        if (isStandalone()) return
        gate.request()
        if (loopRunning.compareAndSet(false, true)) scope.launch { runLoop() }
        // Otherwise the running loop sees the request: its next check finds it uncovered.
    }

    /**
     * Passes until every kick is covered. Waits out a 429 first, and goes round again after one,
     * which is the retry a rate-limited device needs and nothing else would schedule. Any other
     * failure ends the loop, as before: the next trigger (connectivity, a push, an edit) restarts it.
     */
    private suspend fun runLoop() {
        var seen = 0L
        try {
            while (true) {
                gate.waitMs().takeIf { it > 0 }?.let { delay(it) }
                if (isStandalone()) break
                val ok = pass()
                val rateLimited = gate.waitMs() > 0
                if (!(ok || rateLimited) || !gate.hasUncovered) break
            }
        } finally {
            seen = gate.snapshot()
            loopRunning.set(false)
        }
        // A kick between the last check and the flag going down found the flag still up and left
        // its request to this loop, which had already decided to stop. Start again for it.
        if (gate.snapshot() != seen) kick()
    }

    /**
     * Replays the outbox, then refetches notes + lists. Suspends until this pass completes. While
     * the server's rate-limit wait lasts it makes no request at all: the [kick] loop syncs as soon as
     * the wait is over.
     */
    suspend fun sync() {
        if (isStandalone()) return
        if (gate.waitMs() > 0) return
        pass()
    }

    /** One replay-and-refetch; true when both went through. */
    private suspend fun pass(): Boolean = syncMutex.withLock {
        status.value = SyncStatus.SYNCING
        // Before the replay: what the queued ops may say depends on the server's version.
        serverFeatures.refreshIfStale()
        val replay = replay()
        if (!replay.drained) {
            status.value = SyncStatus.OFFLINE
            return@withLock false
        }
        // The server pushes `Changed` for each write before it answers, so the echo of what was just
        // sent is usually here already. A moment's grace lets the last one land before the snapshot
        // below, where it counts as covered — the writes are on the server, so the fetch holds them.
        if (replay.sent > 0) delay(ECHO_GRACE_MS)
        val snapshot = gate.snapshot()
        val fetched = fetchAll()
        if (fetched) gate.covered(snapshot)
        status.value = if (fetched) SyncStatus.IDLE else SyncStatus.OFFLINE
        fetched
    }

    /** How a replay went: whether the queue fully drained, and how many ops reached the server. */
    private data class Replay(val drained: Boolean, val sent: Int)

    /** Drains the queue (permanent 4xx drops count as drained). */
    private suspend fun replay(): Replay {
        var sent = 0
        // The op refused a moment ago, by what then proved to be keepIT.
        var refusedOnce: String? = null
        while (true) {
            val op = outbox.peek() ?: return Replay(drained = true, sent = sent)
            try {
                when (op) {
                    is PendingOp.Create -> {
                        // Marked first: if the answer is lost, the server may hold the note already.
                        outbox.markSent(op.opId)
                        val created = client.api.createNote(op.dto.copy(id = PendingOp.clientIdOf(op.tempId)))
                        outbox.remapId(op.tempId, created.id)
                        updater.onIdRemapped(op.tempId, created.id)
                    }

                    is PendingOp.Update -> client.api.updateNote(
                        op.noteId,
                        op.dto.forServer(storesBackgrounds = serverFeatures.backgrounds == true),
                    )
                    is PendingOp.SetState -> client.api.setNoteState(op.noteId, op.state)
                    is PendingOp.SetLists -> client.api.setNoteLists(op.noteId, SetNoteListsDto(op.listIds))
                    is PendingOp.SetReminder -> client.api.setReminder(op.noteId, op.dto)
                    is PendingOp.ClearReminder -> client.api.clearReminder(op.noteId)
                    is PendingOp.Delete -> client.api.deleteNote(op.noteId)
                    is PendingOp.EmptyTrash -> client.api.emptyTrash(EmptyTrashDto(op.noteIds))

                    is PendingOp.AttachMedia -> {
                        val file = java.io.File(op.stagedPath)
                        if (!file.exists()) {
                            // Nothing left to send — drop it rather than retry forever.
                            outbox.removeFirst(op.opId)
                            continue
                        }
                        val media = client.api.uploadNoteMedia(
                            op.noteId,
                            MultipartBody.Part.createFormData(
                                "file",
                                "image.jpg",
                                file.asRequestBody("image/*".toMediaType()),
                            ),
                            // So a resend whose first answer was lost gets that attachment back, not a copy.
                            PendingOp.clientIdOf(op.tempMediaId)?.toRequestBody(),
                        )
                        staging.delete(op.stagedPath)
                        // Into the cache before the op leaves the outbox, so the image hands over
                        // from its pending preview to the real thing instead of vanishing until the
                        // refetch below.
                        updater.onMediaUploaded(op.noteId, media)
                    }

                    is PendingOp.DeleteMedia -> client.api.deleteNoteMedia(op.noteId, op.mediaId)

                    is PendingOp.CreateList -> {
                        outbox.markSent(op.opId)
                        val created = client.api.createList(op.dto.copy(id = PendingOp.clientIdOf(op.tempId)))
                        outbox.remapListId(op.tempId, created.id)
                        updater.onListIdRemapped(op.tempId, created.id)
                    }

                    is PendingOp.UpdateList -> client.api.updateList(op.listId, op.dto)
                    is PendingOp.DeleteList -> client.api.deleteList(op.listId)

                    // A server older than 1.7 keeps no custom order: the move stays on this device,
                    // and the next fetch puts the server's order back.
                    is PendingOp.MoveNote -> {
                        val move = moveForServer(op)
                        if (serverFeatures.noteOrder != true || move == null) {
                            outbox.removeFirst(op.opId)
                            continue
                        }
                        client.api.moveNote(op.noteId, move)
                    }

                    // The server sets theme and accent from every update, so they go back as it has them.
                    is PendingOp.SetNoteOrder -> {
                        if (serverFeatures.noteOrder != true) {
                            outbox.removeFirst(op.opId)
                            continue
                        }
                        val saved = client.api.updateSettings(client.api.settings().copy(noteOrder = op.order))
                        updater.onNoteOrderSaved(NoteOrders.of(saved.noteOrder))
                    }
                }
                outbox.removeFirst(op.opId)
                sent++
                connectivity.markOnline()
            } catch (t: Throwable) {
                when {
                    t is HttpException && t.code() == 401 -> {
                        onUnauthorized?.invoke()
                        return Replay(drained = false, sent = sent)
                    }

                    t is HttpException && isRefusal(t.code()) -> {
                        if (refusedOnce != op.opId) {
                            if (!keepItAnswers()) {
                                stopped(t)
                                return Replay(drained = false, sent = sent)
                            }
                            refusedOnce = op.opId
                            continue
                        }
                        val said = runCatching { t.response()?.errorBody()?.string() }.getOrNull()?.let(::plainErrorText)
                        val rescued = giveUp(op)
                        syncErrors.tryEmit(permanentFailureMessage(op, t.code(), rescued, said))
                    }

                    else -> {
                        stopped(t, stuckOn(op, t))
                        return Replay(drained = false, sent = sent)
                    }
                }
            }
        }
    }

    /**
     * Takes [op] out of the queue for good, saving what only it held. The clean-up comes before the
     * op leaves the queue: a crash in between then leaves an op whose file is gone (dropped on the
     * next run), never an orphan file.
     *
     * @return whether anything was saved to the phone's own folders.
     */
    private suspend fun giveUp(op: PendingOp): Boolean {
        var rescued = false
        when (op) {
            // The op is going away for good, so its staged bytes go with it — otherwise every
            // rejected image leaks a file into staging forever. To the gallery first, though: for a
            // photo taken offline or in standalone mode, the staged file is the only copy there is.
            is PendingOp.AttachMedia -> {
                rescued = staging.rescueToGallery(op.stagedPath)
                staging.delete(op.stagedPath)
            }
            // The same for text: a refused create or edit is dropped, and the refetch that follows
            // replaces the phone's copy with the server's. For a note written offline or in
            // standalone mode, this op was the only copy.
            is PendingOp.Create, is PendingOp.Update -> rescued = textRescue.rescue(op)
            // Everything still naming the list would be refused in turn.
            is PendingOp.CreateList -> {
                outbox.forgetList(op.tempId)
                updater.onListDropped(op.tempId)
            }
            else -> Unit
        }
        outbox.removeFirst(op.opId)
        return rescued
    }

    /** Whether keepIT itself is there, not only something in front of it. */
    private suspend fun keepItAnswers(): Boolean = try {
        client.api.meta().version.isNotBlank()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * [op] as a [SyncProblem.StuckChange] when the server has failed on it [STUCK_AFTER] runs in a
     * row and answers otherwise; null while it may still be an outage.
     */
    private suspend fun stuckOn(op: PendingOp, t: Throwable): SyncProblem? {
        if (t !is HttpException || t.code() < 500 || !keepItAnswers()) return null
        val times = (failing?.takeIf { it.first == op.opId }?.second ?: 0) + 1
        failing = op.opId to times
        return if (times < STUCK_AFTER) null else SyncProblem.StuckChange(op.opId, describe(op), t.code())
    }

    /**
     * Goes on without the change the server can't save, at the user's word. Its text or image is
     * saved to the phone first; nothing happens when it went through meanwhile.
     */
    suspend fun skipStuck(problem: SyncProblem.StuckChange) {
        syncMutex.withLock {
            val op = outbox.peek()?.takeIf { it.opId == problem.opId } ?: return@withLock
            syncErrors.tryEmit("Skipped ${problem.what}.${keptNote(op, giveUp(op))}")
        }
        kick()
    }

    /**
     * Pulls the complete dataset — all three views plus lists, in parallel — and hands it to the
     * repository with a snapshot of anything still queued so local edits overlay the server truth.
     */
    private suspend fun fetchAll(): Boolean = try {
        coroutineScope {
            val active = async { client.api.notes() }
            val archived = async { client.api.notes(archived = true) }
            val trashed = async { client.api.notes(trashed = true) }
            val lists = async { client.api.lists() }
            // One request more per pass, and only from a server that has the setting.
            val settings = if (serverFeatures.noteOrder == true) async { client.api.settings() } else null
            updater.onFetched(
                notes = active.await() + archived.await() + trashed.await(),
                lists = lists.await(),
                stillPending = outbox.snapshot(),
                noteOrder = when (serverFeatures.noteOrder) {
                    true -> NoteOrders.of(settings?.await()?.noteOrder)
                    false -> NoteOrders.UPDATED
                    null -> null
                },
            )
        }
        connectivity.markOnline()
        true
    } catch (t: Throwable) {
        if (t is HttpException && t.code() == 401) onUnauthorized?.invoke() else stopped(t)
        false
    }

    /**
     * Records what stopped a run, for the status strip and for `adb logcat`. A cancelled pass (the
     * widget's broadcast window closing) is left out: it says nothing about the server, and would
     * otherwise leave the app announcing a failure that never happened.
     */
    private fun stopped(t: Throwable, known: SyncProblem? = null) {
        if (t is CancellationException) return
        rateLimitWaitMs(t)?.let { wait ->
            gate.rateLimited(wait)
            // A pass that wasn't started by a kick (the widget's) has no loop to retry it.
            kick()
        }
        val problem = known ?: syncProblemOf(t, client.baseUrl?.toHttpUrlOrNull()?.host)
        Log.w(TAG, "Sync stopped: ${problem.message}", t)
        connectivity.markOffline(problem)
    }

    /**
     * How long the server asked us to wait, when [t] is its rate limiter's 429 — from the sync's
     * own request, or from the token refresh it needed first (which says nothing about how long).
     */
    private fun rateLimitWaitMs(t: Throwable): Long? = when {
        t is HttpException && t.code() == 429 ->
            retryAfterMillis(t.response()?.headers()?.get("Retry-After"), System.currentTimeMillis())
        t is RefreshFailedException && t.httpCode == 429 -> DEFAULT_RETRY_AFTER_MS
        else -> null
    }

    private fun describe(op: PendingOp): String = when (op) {
        is PendingOp.Create -> "creating a note"
        is PendingOp.Update -> "an edit"
        is PendingOp.SetState -> "a note change"
        is PendingOp.SetLists -> "a list change"
        is PendingOp.SetReminder -> "a reminder"
        is PendingOp.ClearReminder -> "a reminder change"
        is PendingOp.Delete -> "a deletion"
        is PendingOp.EmptyTrash -> "emptying the trash"
        is PendingOp.AttachMedia -> if (op.isAudio) "a voice note" else "an image"
        is PendingOp.DeleteMedia -> "removing an image"
        is PendingOp.CreateList -> "creating a list"
        is PendingOp.UpdateList -> "renaming a list"
        is PendingOp.DeleteList -> "deleting a list"
        is PendingOp.MoveNote -> "moving a note"
        is PendingOp.SetNoteOrder -> "the note order"
    }

    /** Where the content of a dropped [op] went; empty when there was none to save. */
    private fun keptNote(op: PendingOp, rescued: Boolean): String = when {
        !rescued -> ""
        op is PendingOp.AttachMedia -> " It was saved to Pictures/keepIT instead."
        else -> " Its text was saved to Documents/keepIT."
    }

    /** [said] is the server's own sentence, when it sent one. */
    private fun permanentFailureMessage(op: PendingOp, code: Int, rescued: Boolean, said: String?): String {
        val kept = keptNote(op, rescued)
        if (said != null && op is PendingOp.AttachMedia) return "Couldn't sync ${describe(op)}. $said$kept"
        val isListOp = op is PendingOp.CreateList || op is PendingOp.UpdateList || op is PendingOp.DeleteList
        val why = when (code) {
            404 -> if (isListOp) "the list no longer exists" else "the note no longer exists"
            403 -> "you no longer have access"
            // The media endpoint's own limits — worth naming, since "the server refused it"
            // tells someone nothing about a photo that was simply too big.
            409 -> "the note already has the maximum number of images"
            413 -> "the image is too large (max 10 MB and 100 megapixels)"
            400 -> if (op is PendingOp.AttachMedia) "the file isn't a supported image" else "the server refused it"
            else -> "the server refused it"
        }
        return "Couldn't sync ${describe(op)} — $why.$kept"
    }

    /**
     * [op]'s neighbours as the server can take them, or null when it should not be sent at all. A
     * neighbour still under a temp id was never created on the server (its create was refused, or it
     * was deleted before it replayed): it is left out, and the server places the note by the other
     * one. A move whose every named neighbour is gone so is dropped, as the server would leave the
     * note where it is — sending it with none would put the note at the top instead.
     */
    private fun moveForServer(op: PendingOp.MoveNote): MoveNoteDto? {
        val after = op.afterNoteId?.takeUnless(PendingOp::isTempId)
        val before = op.beforeNoteId?.takeUnless(PendingOp::isTempId)
        val namedAny = op.afterNoteId != null || op.beforeNoteId != null
        if (namedAny && after == null && before == null) return null
        return MoveNoteDto(afterNoteId = after, beforeNoteId = before)
    }

    private companion object {
        const val TAG = "SyncEngine"

        /** Long enough for a push sent just before the write's answer to arrive; short enough not to notice. */
        const val ECHO_GRACE_MS = 300L

        /** Failed runs before a change counts as stuck: a server that is only restarting is back by then. */
        const val STUCK_AFTER = 3
    }
}

/**
 * Whether an answer with status [code] refuses the change it answers, so that sending it again is
 * pointless: every 4xx but the session's 401, and the two that ask for patience (408, 429).
 */
internal fun isRefusal(code: Int): Boolean = code in 400..499 && code != 401 && code != 408 && code != 429
