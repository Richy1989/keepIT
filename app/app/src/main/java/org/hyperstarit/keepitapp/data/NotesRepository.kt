package org.hyperstarit.keepitapp.data

import android.content.Context
import android.net.Uri
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.hyperstarit.keepitapp.data.offline.CacheSnapshot
import org.hyperstarit.keepitapp.data.offline.CollaboratorPictures
import org.hyperstarit.keepitapp.data.offline.LocalStore
import org.hyperstarit.keepitapp.data.offline.MediaCache
import org.hyperstarit.keepitapp.data.offline.MediaStaging
import org.hyperstarit.keepitapp.data.offline.Outbox
import org.hyperstarit.keepitapp.data.offline.PendingOp
import org.hyperstarit.keepitapp.data.offline.SyncEngine
import org.hyperstarit.keepitapp.data.offline.activeListCounts
import org.hyperstarit.keepitapp.data.offline.applyListOp
import org.hyperstarit.keepitapp.data.offline.applyOp
import org.hyperstarit.keepitapp.data.offline.applyPending
import org.hyperstarit.keepitapp.data.offline.applyPendingLists
import org.hyperstarit.keepitapp.data.offline.changedFields
import org.hyperstarit.keepitapp.data.offline.colorOps
import org.hyperstarit.keepitapp.data.offline.listMembershipOps
import org.hyperstarit.keepitapp.data.offline.noteOrderOf
import org.hyperstarit.keepitapp.data.offline.settleDueReminders
import org.hyperstarit.keepitapp.data.offline.stateOps
import org.hyperstarit.keepitapp.data.offline.visibleNotes
import org.hyperstarit.keepitapp.data.offline.withUploadedMedia
import org.hyperstarit.keepitapp.ui.markdown.stripMarkdown
import org.hyperstarit.keepitapp.widget.KeepItWidget
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Which slice of notes the grid shows — mirrors the web's `NotesView`. */
enum class NotesView { ACTIVE, ARCHIVED, TRASHED, REMINDERS }

/** The grid's current filter: a view plus an optional set of list ids (union). */
data class NotesFilter(
    val view: NotesView = NotesView.ACTIVE,
    val listIds: Set<String> = emptySet(),
)

/**
 * A trimmed note snapshot the widget can render without auth or network. For checklist notes
 * [checklist] holds each item still to do as its own display line (so the widget stacks them), and
 * [ticked] counts the ticked ones, which stay off the widget as they stay off the note's card; for
 * text notes [preview] holds a one-line body excerpt, [checklist] is empty and [ticked] is 0.
 * [background] is the note's background image by name, as [NoteDto.background] holds it.
 */
@Serializable
data class WidgetNote(
    val id: String,
    val title: String,
    val preview: String,
    val color: String?,
    val checklist: List<String> = emptyList(),
    val ticked: Int = 0,
    val background: String? = null,
)

/**
 * App-scoped, **offline-first** state for notes and lists. The merged cache (all three views) is
 * the source of truth the UI reads: it's loaded from disk at startup, refreshed by the sync
 * engine's fetches, and mutated *locally and instantly* — every mutation applies to the cache and
 * lands in the persisted outbox, then the sync engine replays it whenever the server is reachable.
 * Filtering (view / lists / ordering) is local, so browsing works fully offline. The home-screen
 * widget's snapshot is rewritten on every cache change.
 *
 * Standalone mode ([AppMode]) runs on exactly this machinery with the replay switched off: the
 * cache is then the only copy of the notes, and the outbox the record that uploads them if a server
 * is ever connected ([prepareStandaloneUpload], [onSignedIn]). The store is marked as the standalone
 * device's own, so it can't be mistaken for — or merged with — a server account's cache.
 */
class NotesRepository(
    private val client: ApiClient,
    private val appContext: Context,
    private val store: LocalStore,
    private val outbox: Outbox,
    private val scope: CoroutineScope,
    private val staging: MediaStaging,
    private val isStandalone: () -> Boolean,
) : SyncEngine.CacheUpdater {

    private val widgetPrefs = appContext.getSharedPreferences("keepit_widget", Context.MODE_PRIVATE)

    val filter = MutableStateFlow(NotesFilter())

    /** Every note the user can see, across active/archive/trash — pending local edits applied. */
    private val cache = MutableStateFlow<List<NoteDto>>(emptyList())

    /** The unfiltered cache, read-only — the reminder scheduler derives its alarms from this. */
    val allNotes: StateFlow<List<NoteDto>> get() = cache
    private val cachedLists = MutableStateFlow<List<ListDto>>(emptyList())

    /** The `noteOrder` setting as the server last gave it; null until it has been read. */
    private val storedNoteOrder = MutableStateFlow<String?>(null)

    /**
     * How the notes are ordered ([NoteOrders]), on all the user's devices: a choice still queued
     * wins over the server's, so it shows at once, offline and in standalone mode alike.
     */
    val noteOrder: StateFlow<String> =
        combine(storedNoteOrder, outbox.pendingOps) { stored, ops -> noteOrderOf(stored, ops) }
            .stateIn(scope, SharingStarted.Eagerly, NoteOrders.UPDATED)

    /** Which user the on-disk cache belongs to; a different sign-in wipes it. */
    private var cacheUserId: String = ""

    /** temp id → server id for notes created offline, so an open editor survives the remap. */
    private val idAliases = ConcurrentHashMap<String, String>()

    /** temp id → server id for lists created offline — a dialog or editor may still hold the old one. */
    private val listAliases = ConcurrentHashMap<String, String>()

    /** Wired by the app container after construction (repo and engine reference each other). */
    var syncEngine: SyncEngine? = null

    /**
     * Downloaded note images. Keyed by the media id, which is immutable, so nothing here ever needs
     * invalidating — only capping.
     */
    val mediaCache = MediaCache(java.io.File(appContext.filesDir, "offline/media")) { noteId, mediaId, size ->
        client.api.downloadNoteMedia(noteId, mediaId, size)
    }

    /** The faces on shared notes' cards, kept for offline like [mediaCache] (see [CollaboratorPictures]). */
    val collaboratorPictures = CollaboratorPictures(java.io.File(appContext.filesDir, "offline/people")) { userId ->
        client.api.profileImage(userId)
    }

    val notes: StateFlow<List<NoteDto>> =
        combine(cache, filter, noteOrder) { all, f, order -> visibleNotes(all, f, order) }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Lists with their counts recomputed locally, so the drawer stays correct offline. */
    val lists: StateFlow<List<ListDto>> =
        combine(cachedLists, cache) { ls, all ->
            val counts = activeListCounts(all)
            ls.map { it.copy(noteCount = counts[it.id] ?: 0) }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val loading = MutableStateFlow(false)

    private val diskLoad = Mutex()
    private var loadedFromDisk = false

    /**
     * Restores cache + outbox from disk, before the session resolves.
     *
     * Idempotent, and deliberately so: `AppRoot` calls it when the UI composes, but a widget tap
     * can start this process without any UI at all, and the widget's refresh has to be able to load
     * the cache itself rather than sync against an empty outbox. The mutex makes the two callers
     * safe to race — the second one waits and then finds the work already done.
     */
    suspend fun loadFromDisk() {
        diskLoad.withLock {
            if (loadedFromDisk) return@withLock
            outbox.load()
            val snapshot = store.loadCache()
            if (snapshot != null) {
                cacheUserId = snapshot.userId
                cache.value = snapshot.notes
                cachedLists.value = snapshot.lists
                storedNoteOrder.value = snapshot.noteOrder
            } else {
                // No cache, or one that can't be read, beside queued changes: those are shown, and in
                // standalone mode they are every note there is. They stay with whoever made them.
                val queued = outbox.snapshot()
                if (queued.isNotEmpty()) {
                    cacheUserId = if (isStandalone()) STANDALONE_OWNER else client.loadLastUser()?.id.orEmpty()
                    cache.value = queued.fold(emptyList(), ::applyOp)
                    cachedLists.value = queued.fold(emptyList(), ::applyListOp)
                }
            }
            loadedFromDisk = true
        }
    }

    /**
     * Ties the local store to the signed-in user: a different account wipes the previous user's
     * cache and queued changes (they must never replay as someone else). A standalone store is
     * adopted instead — its notes are uploaded into the account that was just connected.
     *
     * Only here does a standalone store change owner. Re-marking it any earlier (while the mode flag
     * still says standalone) would leave a window where a crash restarts the app standalone over a
     * store that looks like an account's, and [onStandalone] would wipe it.
     */
    suspend fun onSignedIn(userId: String) {
        when {
            // Normally readied already, before the mode flipped; repeating it is harmless.
            cacheUserId == STANDALONE_OWNER -> prepareStandaloneUpload()
            cacheUserId.isNotEmpty() && cacheUserId != userId -> forgetLocalData()
        }
        cacheUserId = userId
        persistCache()
    }

    /**
     * Ties the local store to standalone mode. A cache still here from a server account — one whose
     * session expired rather than being signed out — belongs to that account and lives on its
     * server; it is dropped rather than folded into standalone notes that may one day be uploaded
     * into a different account.
     */
    suspend fun onStandalone() {
        if (cacheUserId == STANDALONE_OWNER) return
        if (cacheUserId.isNotEmpty()) forgetLocalData()
        cacheUserId = STANDALONE_OWNER
        persistCache()
    }

    /**
     * Readies a standalone device's notes for upload into the account a server was just connected
     * with. Nothing moves here: the outbox already holds every note, list, reminder and image in the
     * order they were made, and the sync engine uploads them once the mode flips. This only prunes
     * what must not replay (see [org.hyperstarit.keepitapp.data.offline.readiedForUpload]).
     */
    suspend fun prepareStandaloneUpload() {
        outbox.prepareForUpload(System.currentTimeMillis())
    }

    /** Drops all local data (sign-out). The widget keeps its last snapshot, as before. */
    suspend fun clearLocal() {
        forgetLocalData()
        cacheUserId = ""
        store.clear()
    }

    /**
     * Empties the widget's snapshot and redraws it. Sign-out deliberately leaves the snapshot — the
     * notes still exist on the server, and the widget shows the last-known ones. Erasing a
     * standalone device must not: those notes exist nowhere any more, and the home screen would
     * keep showing what the user just deleted.
     */
    suspend fun clearWidget() {
        widgetPrefs.edit().remove(WIDGET_KEY).apply()
        withContext(NonCancellable) {
            runCatching { KeepItWidget().updateAll(appContext) }
        }
    }

    /** Forgets every note, list and queued change on the device, and every image file behind them. */
    private suspend fun forgetLocalData() {
        cache.value = emptyList()
        cachedLists.value = emptyList()
        storedNoteOrder.value = null
        idAliases.clear()
        listAliases.clear()
        outbox.clear()
        // Downloaded images are as personal as the notes they hang off — the next account to sign
        // in on this device must not find them sitting in the cache.
        mediaCache.clear()
        collaboratorPictures.clear()
        // Nor the staged ones, whose ops were just cleared. In standalone mode these are the only
        // copies of the images, so erasing the device has to take them too.
        staging.pruneExcept(emptySet())
    }

    /** Full sync: replay queued changes, then refetch everything. No-op offline (cache stands). */
    suspend fun refreshAll() {
        loading.value = true
        syncEngine?.sync()
        loading.value = false
    }

    fun setFilter(newFilter: NotesFilter) {
        filter.value = newFilter
    }

    fun noteById(id: String): NoteDto? {
        val real = resolve(id)
        return cache.value.find { it.id == real }
    }

    /** Cache first; a direct GET only as fallback (widget deep links after a cache wipe). */
    suspend fun fetchNote(id: String): NoteDto? =
        noteById(id) ?: runCatching { client.api.note(resolve(id)) }.getOrNull()

    // ---- mutations: instant local apply + persisted outbox + sync kick ----

    /**
     * Creates the note locally under a temp id; the sync replaces it with the server's. Content is
     * held to [NoteLimits] here, before it is queued: the server would refuse more, and a refused
     * create is a note the outbox can only drop.
     */
    suspend fun create(dto: CreateNoteDto): NoteDto {
        val op = PendingOp.Create(
            tempId = PendingOp.newTempId(),
            dto = NoteLimits.clamp(dto).copy(listIds = dto.listIds?.map(::resolveList)),
            enqueuedAtUtc = nowUtc(),
        )
        mutate(op)
        return cache.value.first { it.id == op.tempId }
    }

    /**
     * Edits a note's content, held to [NoteLimits] for the same reason as [create]. Only the fields
     * the edit changed are named for the server: queued offline, it may replay long after it was
     * made, and must not undo what changed meanwhile in the parts it never touched. The caller names
     * them when it knows what the edit started from ([fields], as the editor does); otherwise they
     * are the ones that differ from the cached note ([changedFields]). An edit that changes nothing
     * isn't queued at all.
     */
    suspend fun update(id: String, dto: UpdateNoteDto, fields: List<String>? = null) {
        val real = resolve(id)
        val clamped = NoteLimits.clamp(dto)
        val fields = fields ?: noteById(real)?.let { changedFields(it, clamped) }
        if (fields != null && fields.isEmpty()) return
        mutate(PendingOp.Update(real, clamped.copy(fields = fields), enqueuedAtUtc = nowUtc()))
    }

    suspend fun setState(id: String, state: NoteStateDto) =
        mutate(PendingOp.SetState(resolve(id), state, enqueuedAtUtc = nowUtc()))

    suspend fun setLists(id: String, listIds: List<String>) =
        mutate(PendingOp.SetLists(resolve(id), listIds.map(::resolveList), enqueuedAtUtc = nowUtc()))

    suspend fun setReminder(id: String, dto: SetNoteReminderDto) =
        mutate(PendingOp.SetReminder(resolve(id), dto, enqueuedAtUtc = nowUtc()))

    suspend fun clearReminder(id: String) =
        mutate(PendingOp.ClearReminder(resolve(id), enqueuedAtUtc = nowUtc()))

    suspend fun delete(id: String) =
        mutate(PendingOp.Delete(resolve(id), enqueuedAtUtc = nowUtc()))

    /**
     * "Delete all" in the trash, for the notes in [ids]: the ones the user saw there, not whatever
     * the trash holds by the time the op replays. Their own notes are deleted and they leave the
     * ones shared with them; all of them vanish from the cache now.
     */
    suspend fun emptyTrash(ids: List<String>) {
        if (ids.isEmpty()) return
        mutate(PendingOp.EmptyTrash(ids.map(::resolve), enqueuedAtUtc = nowUtc()))
    }

    // ---- the custom note order (issue #66) ----

    /** Chooses how the notes are ordered ([NoteOrders]); turning custom on places the notes without a place. */
    suspend fun setNoteOrder(order: String) {
        if (order == noteOrder.value) return
        mutate(PendingOp.SetNoteOrder(order, enqueuedAtUtc = nowUtc()))
    }

    /**
     * Moves a note in the custom order, between the notes it was dropped between ([afterId] just
     * before it, [beforeId] just after it, as the grid showed them); neither puts it at the top.
     */
    suspend fun moveNote(id: String, afterId: String?, beforeId: String?) =
        mutate(PendingOp.MoveNote(resolve(id), afterId?.let(::resolve), beforeId?.let(::resolve), enqueuedAtUtc = nowUtc()))

    // ---- note media ----

    /**
     * Attaches an image to a note. The bytes are staged locally *first*, so the attachment survives
     * the picker's revocable grant, a reboot, and an arbitrarily long offline stretch.
     *
     * @return false when the picked content could not be read at all.
     */
    suspend fun attachMedia(
        context: Context,
        noteId: String,
        uri: Uri,
        kind: String = MediaKinds.IMAGE,
    ): Boolean {
        val tempMediaId = UUID.randomUUID().toString()
        val staged = staging.stage(context, uri, tempMediaId) ?: return false
        mutate(
            PendingOp.AttachMedia(
                noteId = resolve(noteId),
                stagedPath = staged.absolutePath,
                tempMediaId = tempMediaId,
                kind = kind,
                enqueuedAtUtc = nowUtc(),
            ),
        )
        return true
    }

    /** Removes an image from a note. */
    suspend fun removeMedia(noteId: String, mediaId: String) =
        mutate(PendingOp.DeleteMedia(resolve(noteId), mediaId, enqueuedAtUtc = nowUtc()))

    /**
     * Saves an image, at full size, to the device's gallery. Usually instant: the viewer has already
     * pulled the full rendition into [mediaCache] to show it.
     */
    suspend fun saveMediaToGallery(noteId: String, mediaId: String): SaveImageResult {
        val file = mediaCache.file(resolve(noteId), mediaId, "full") ?: return SaveImageResult.UNAVAILABLE
        return if (GallerySaver.save(appContext, file, "keepIT_${mediaId.take(8)}")) {
            SaveImageResult.SAVED
        } else {
            SaveImageResult.FAILED
        }
    }

    /**
     * Every note's queued attachments, keyed by note id, in the order they were picked — so the
     * editor and the grid show a photo from the moment it is picked: until its upload lands, or, in
     * standalone mode, for good.
     *
     * Projected from the outbox rather than stored on [NoteDto], which must stay an exact mirror of
     * the server DTO — a client-only "pending" field there is precisely the drift the hand-sync
     * rule forbids.
     */
    val pendingMediaByNote: StateFlow<Map<String, List<PendingOp.AttachMedia>>> =
        outbox.pendingOps
            .map { ops -> ops.filterIsInstance<PendingOp.AttachMedia>().groupBy { it.noteId } }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * Withdraws an attachment that hasn't been uploaded — in standalone mode, where nothing is ever
     * uploaded, this is how an image is deleted. Its staged bytes go with it.
     */
    suspend fun removePendingMedia(op: PendingOp.AttachMedia) {
        if (outbox.remove(op.opId) != null) staging.delete(op.stagedPath)
    }

    /** Saves a not-yet-uploaded image — a standalone device's own — to the gallery, from its staged file. */
    suspend fun savePendingMediaToGallery(op: PendingOp.AttachMedia): SaveImageResult {
        val file = File(op.stagedPath)
        if (!file.exists()) return SaveImageResult.UNAVAILABLE
        return if (GallerySaver.save(appContext, file, "keepIT_${op.tempMediaId.take(8)}")) {
            SaveImageResult.SAVED
        } else {
            SaveImageResult.FAILED
        }
    }

    // ---- lists: offline-first like notes — applied locally at once, queued for the server ----

    /**
     * Creates a list under a temp id; notes can be filed into it before the server has seen it. An
     * [icon] the server would refuse (see [NoteLimits.listIconOrNull]) is left off rather than
     * queued, since the refusal would take the whole list out of the outbox.
     *
     * @return the new list's id — the temp one until the create replays. Callers that must file
     *   notes into the list they just made need it (an import restoring a note into a restored
     *   list); the rest can ignore it, and [resolveList] swaps in the server's id either way.
     */
    suspend fun createList(name: String, color: String? = null, icon: String? = null): String {
        val tempId = PendingOp.newTempId()
        mutate(
            PendingOp.CreateList(
                tempId = tempId,
                dto = CreateListDto(NoteLimits.clampListName(name.trim()), color, NoteLimits.listIconOrNull(icon)),
                enqueuedAtUtc = nowUtc(),
            ),
        )
        return tempId
    }

    /**
     * Renames a list and/or changes its icon. A null field is left as it is (so is a blank name),
     * and an empty [icon] removes the icon — the server's PATCH rules. Nothing is queued when
     * nothing changes.
     */
    suspend fun editList(id: String, name: String? = null, icon: String? = null) {
        val newName = name?.trim()?.takeIf { it.isNotEmpty() }?.let(NoteLimits::clampListName)
        val newIcon = if (icon.isNullOrEmpty()) icon else NoteLimits.listIconOrNull(icon)
        if (newName == null && newIcon == null) return
        mutate(
            PendingOp.UpdateList(
                resolveList(id),
                UpdateListDto(name = newName, icon = newIcon),
                enqueuedAtUtc = nowUtc(),
            ),
        )
    }

    /** Deletes a list (notes survive, memberships go), clearing it from the filter if active. */
    suspend fun deleteList(id: String) {
        val real = resolveList(id)
        mutate(PendingOp.DeleteList(real, enqueuedAtUtc = nowUtc()))
        filter.update { f -> if (real in f.listIds) f.copy(listIds = f.listIds - real) else f }
    }

    /**
     * Standalone mode only: moves due reminders on in the cache, as the server's dispatcher would
     * (see [settleDueReminders]). Must run *after* the reminder scheduler has seen the cache — the
     * scheduler posts an occurrence, and this may then advance past it, never the other way round.
     */
    suspend fun settleReminders() {
        val now = System.currentTimeMillis()
        var changed = false
        cache.update { notes -> settleDueReminders(notes, now).also { changed = it != notes } }
        if (changed) persistCache()
    }

    // ---- several notes at once: the note list's multi-select ----

    /**
     * Sets [state]'s flags on each note in [ids] — pin, archive, trash or restore a selection. Notes
     * already in that state queue nothing; see [stateOps].
     */
    suspend fun setStateOf(ids: Collection<String>, state: NoteStateDto) =
        mutateAll(stateOps(cachedNotes(ids), state, nowUtc()))

    /**
     * Recolours each note in [ids] the user can edit; view-only ones keep their colour, as the
     * server would insist. See [colorOps] for why this is a full content update per note.
     */
    suspend fun recolor(ids: Collection<String>, color: String?) =
        mutateAll(colorOps(cachedNotes(ids), color, nowUtc()))

    /** Files each note in [ids] into [listId] when [member], or takes it out, leaving its other lists be. */
    suspend fun setListMembership(ids: Collection<String>, listId: String, member: Boolean) =
        mutateAll(listMembershipOps(cachedNotes(ids), resolveList(listId), member, nowUtc()))

    /**
     * The cached notes behind [ids], read when the action runs rather than when the screen last
     * drew: a colour change sends the note's whole content, and that must be the latest.
     */
    private fun cachedNotes(ids: Collection<String>): List<NoteDto> {
        val real = ids.mapTo(HashSet(), ::resolve)
        return cache.value.filter { it.id in real }
    }

    private suspend fun mutate(op: PendingOp) = mutateAll(listOf(op))

    /** Applies [ops] in order, as [mutate] would one by one, with one disk write and one sync kick. */
    private suspend fun mutateAll(ops: List<PendingOp>) {
        if (ops.isEmpty()) return
        // Intent lands on disk before the cache: after a crash the worst case is a re-sent op
        // (replay is idempotent), never a change that looks saved but was lost.
        val dropped = outbox.enqueueAll(ops)
        // Coalescing can discard a queued attachment (deleting the note annihilates its ops); the
        // staged bytes are ours, so they go with it rather than sitting in staging forever.
        dropped.filterIsInstance<PendingOp.AttachMedia>().forEach { staging.delete(it.stagedPath) }
        cache.update { ops.fold(it, ::applyOp) }
        cachedLists.update { ops.fold(it, ::applyListOp) }
        persistCache()
        syncEngine?.kick()
    }

    /**
     * The id a note goes by now: the server's once a note created offline has synced, else [id].
     * Anything that holds on to a note across a sync — the open editor — must look it up through
     * this, or it loses the note the moment its temp id is swapped out.
     */
    fun resolve(id: String): String = idAliases[id] ?: id

    /** [resolve] for lists: a list created offline goes by the server's id once it has synced. */
    private fun resolveList(id: String): String = listAliases[id] ?: id

    // ---- SyncEngine.CacheUpdater ----

    override suspend fun onFetched(notes: List<NoteDto>, lists: List<ListDto>, stillPending: List<PendingOp>, noteOrder: String?) {
        if (noteOrder != null) storedNoteOrder.value = noteOrder
        // Overlay anything still queued so local edits don't flicker away mid-replay.
        cache.value = applyPending(notes, stillPending)
        cachedLists.value = applyPendingLists(lists, stillPending)
        persistCache()
        prefetch()
    }

    private var prefetchJob: Job? = null

    /**
     * Starts a thumbnail warm-up alongside the sync instead of inside it.
     *
     * Awaiting it here used to make every `sync()` last as long as [MAX_PREFETCH] downloads, which
     * the widget's refresh feels most: its [SyncEngine.sync] runs inside a broadcast's async window,
     * and that window is measured in seconds. Notes are on screen the moment [persistCache] has run,
     * so the images can keep arriving afterwards. Cancel-and-replace because two overlapping passes
     * would also mean two evictions.
     */
    private fun prefetch() {
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            val notes = cache.value
            prefetchThumbnails(notes)
            prefetchCollaboratorPictures(notes)
        }
    }

    /**
     * Warms the thumbnail cache for the notes in the grid, then trims it.
     *
     * Without this the grid works offline for everything *except* images, which is exactly the
     * moment a photo note is least useful. Best-effort and bounded: a failure here must never
     * surface as a sync error, and only thumbnails are warmed — full-size images are fetched on
     * demand when a note is opened.
     */
    private suspend fun prefetchThumbnails(notes: List<NoteDto>) {
        notes.asSequence()
            .filter { !it.isTrashed }
            .flatMap { note -> note.media.asSequence().map { note.id to it.id } }
            .take(MAX_PREFETCH)
            .forEach { (noteId, mediaId) ->
                runCatching { mediaCache.file(noteId, mediaId, "thumb") }
            }

        mediaCache.evict(MAX_MEDIA_CACHE_BYTES)
    }

    /**
     * Fetches the faces on shared cards that aren't on disk yet, for offline, and forgets everyone
     * who is on no note any more. Best-effort like the thumbnails: a face that fails shows its
     * initial, and the card fetches it again when it is next drawn.
     */
    private suspend fun prefetchCollaboratorPictures(notes: List<NoteDto>) {
        val current = notes.asSequence()
            .flatMap { it.collaborators.asSequence() }
            .mapNotNull { person -> person.profileImageVersion?.let { person.userId to it } }
            .toMap()
        current.forEach { (userId, version) -> runCatching { collaboratorPictures.file(userId, version) } }
        collaboratorPictures.retain(current)
    }

    override suspend fun onIdRemapped(tempId: String, realId: String) {
        idAliases[tempId] = realId
        cache.update { all -> all.map { if (it.id == tempId) it.copy(id = realId) else it } }
        persistCache()
    }

    override suspend fun onMediaUploaded(noteId: String, media: NoteMediaDto) {
        cache.update { withUploadedMedia(it, noteId, media) }
        persistCache()
    }

    override suspend fun onListIdRemapped(tempId: String, realId: String) {
        listAliases[tempId] = realId
        fun List<String>.remapped() = map { if (it == tempId) realId else it }
        cachedLists.update { all -> all.map { if (it.id == tempId) it.copy(id = realId) else it } }
        cache.update { all -> all.map { n -> if (tempId in n.listIds) n.copy(listIds = n.listIds.remapped()) else n } }
        filter.update { f -> if (tempId in f.listIds) f.copy(listIds = f.listIds - tempId + realId) else f }
        persistCache()
    }

    override suspend fun onNoteOrderSaved(order: String) {
        storedNoteOrder.value = order
        persistCache()
    }

    override suspend fun onListDropped(tempId: String) {
        // Exactly what deleting it would have done locally.
        val gone = PendingOp.DeleteList(tempId)
        cachedLists.update { applyListOp(it, gone) }
        cache.update { applyOp(it, gone) }
        filter.update { f -> if (tempId in f.listIds) f.copy(listIds = f.listIds - tempId) else f }
        persistCache()
    }

    // ---- persistence + widget ----

    private suspend fun persistCache() {
        store.saveCache(CacheSnapshot(cacheUserId, cache.value, cachedLists.value, storedNoteOrder.value))
        updateWidget()
    }

    /**
     * Re-render requests, coalesced. Glance holds a session lock for the better part of a minute
     * after rendering and silently drops update requests that arrive while it's held, so a burst of
     * `updateAll` calls can leave a widget stuck on its loading layout. Bursts are the normal case
     * here, not the exception: replaying the outbox and `onFetched` after a full refetch both walk
     * the cache and persist repeatedly. [collectLatest] cancels the previous wait, so N requests in
     * quick succession collapse into one render [WIDGET_RENDER_DEBOUNCE_MS] after the last.
     *
     * The snapshot itself is still written synchronously on every change — it's only SharedPrefs,
     * and the widget reads it on its next render, so delaying the render never shows stale data.
     */
    private val widgetRenderRequests = MutableStateFlow(0)

    init {
        scope.launch {
            // drop(1): the StateFlow's initial value is not a request, just its starting state.
            widgetRenderRequests.drop(1).collectLatest {
                delay(WIDGET_RENDER_DEBOUNCE_MS)
                // NonCancellable: the debounce guards the *wait*, not the render. Letting a newer
                // request cancel an in-flight updateAll would tear down a half-set-up Glance
                // session, which is the very thing that wedges a widget on its loading layout.
                withContext(NonCancellable) {
                    runCatching { KeepItWidget().updateAll(appContext) }
                }
            }
        }
    }

    /** Writes the top notes to the widget's local cache and asks Glance to re-render. */
    private fun updateWidget() {
        writeWidgetSnapshot()
        widgetRenderRequests.update { it + 1 }
    }

    private fun writeWidgetSnapshot() {
        // In the order the grid shows them, so the widget's first notes are the grid's.
        val notes = visibleNotes(cache.value, NotesFilter(), noteOrder.value)
        widgetPrefs.edit().putString(WIDGET_KEY, encodeWidgetSnapshot(widgetNotesFrom(notes))).apply()
    }

    /**
     * Writes the widget snapshot and renders it **now**, skipping the burst debounce.
     *
     * The debounced path above is built for the app: many cache writes, one render once they settle.
     * A widget tap is the opposite — a single deliberate request whose result has to be on screen
     * before the process is allowed to die, and after the refresh callback returns this process is a
     * cached one that Android may kill long before a delayed render would have run.
     */
    suspend fun renderWidgetNow() {
        // Only rewrite the snapshot when there is a cache behind it. A process that started purely
        // to serve this tap and found nothing on disk must re-render what the widget already had,
        // not blank it. An account that genuinely has no notes still empties it the normal way,
        // through the [onFetched] -> [persistCache] path.
        if (cache.value.isNotEmpty()) writeWidgetSnapshot()
        withContext(NonCancellable) {
            runCatching { KeepItWidget().updateAll(appContext) }
        }
    }

    companion object {
        /**
         * The owner recorded on a standalone device's store, in place of a user id. Never a valid
         * account id (those are GUIDs), so a sign-in can always tell standalone notes — to be
         * adopted — from another account's — to be wiped.
         */
        private const val STANDALONE_OWNER = "standalone"

        private const val WIDGET_KEY = "notes_json"
        private const val WIDGET_NOTE_COUNT = 6
        private const val WIDGET_CHECKLIST_LINES = 4
        private const val WIDGET_RENDER_DEBOUNCE_MS = 500L
        private val WidgetJson = Json { ignoreUnknownKeys = true }

        private fun nowUtc(): String = Instant.now().toString()

        /**
         * Projects the note cache into the widget's snapshot. Pure and free of Android types on
         * purpose: this is the write half of the two-process contract [readWidgetNotes] reads, and
         * the only part of the widget's data path worth pinning in a JVM test.
         */
        internal fun widgetNotesFrom(notes: List<NoteDto>): List<WidgetNote> =
            notes.take(WIDGET_NOTE_COUNT).map { n ->
                val isChecklist = n.type == NoteTypes.CHECKLIST
                WidgetNote(
                    id = n.id,
                    title = n.title?.takeIf { it.isNotBlank() } ?: "",
                    // The Glance widget renders plain strings, so Markdown syntax is stripped here.
                    preview = if (isChecklist) "" else stripMarkdown(n.body ?: "").replace('\n', ' ').take(100),
                    color = n.color,
                    checklist = if (isChecklist) {
                        // Only what's still to do, as on the note's card: the ticked items are
                        // counted below, so the few lines that fit the widget never go to them.
                        n.checklistItems
                            .inDisplayOrder()
                            .filterNot { it.isChecked }
                            .take(WIDGET_CHECKLIST_LINES)
                            .map { "☐ " + (if (it.indent > 0) "  " else "") + it.text }
                    } else {
                        emptyList()
                    },
                    ticked = if (isChecklist) n.checklistItems.count { it.isChecked } else 0,
                    background = n.background,
                )
            }

        /** Serializes a snapshot into the SharedPrefs blob the widget process reads. */
        internal fun encodeWidgetSnapshot(notes: List<WidgetNote>): String = Json.encodeToString(notes)

        /**
         * Parses a snapshot blob. Total by design: the blob outlives app updates, so one written
         * by an older (or newer) build has to degrade to "no notes" rather than throw inside the
         * widget's composition — [WidgetJson] ignores unknown keys, and anything else falls
         * through to an empty list.
         */
        internal fun decodeWidgetSnapshot(raw: String?): List<WidgetNote> {
            if (raw == null) return emptyList()
            return runCatching {
                WidgetJson.decodeFromString<List<WidgetNote>>(raw)
            }.getOrDefault(emptyList())
        }

        /** Upper bound on thumbnails warmed after a sync — bounded work, not the whole library. */
        private const val MAX_PREFETCH = 200

        /** Cache ceiling for downloaded images; oldest are evicted past this. */
        private const val MAX_MEDIA_CACHE_BYTES = 256L * 1024 * 1024

        /** Read side for the Glance widget (sync, no network, works while signed out). */
        fun readWidgetNotes(context: Context): List<WidgetNote> = decodeWidgetSnapshot(
            context.getSharedPreferences("keepit_widget", Context.MODE_PRIVATE)
                .getString(WIDGET_KEY, null)
        )
    }
}
