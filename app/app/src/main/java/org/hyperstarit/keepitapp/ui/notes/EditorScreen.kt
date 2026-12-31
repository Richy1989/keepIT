package org.hyperstarit.keepitapp.ui.notes

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import org.hyperstarit.keepitapp.AppContainer
import org.hyperstarit.keepitapp.data.AudioRecorder
import org.hyperstarit.keepitapp.data.ChecklistItemDto
import org.hyperstarit.keepitapp.data.CreateNoteDto
import org.hyperstarit.keepitapp.data.MediaKinds
import org.hyperstarit.keepitapp.data.NoteDto
import org.hyperstarit.keepitapp.data.NoteLimits
import org.hyperstarit.keepitapp.data.NoteStateDto
import org.hyperstarit.keepitapp.data.NoteTypes
import org.hyperstarit.keepitapp.data.ServerVersions
import org.hyperstarit.keepitapp.data.ServerFeatures
import org.hyperstarit.keepitapp.data.UpdateNoteDto
import org.hyperstarit.keepitapp.data.checklistFromText
import org.hyperstarit.keepitapp.data.mergeChecklist
import org.hyperstarit.keepitapp.data.moveCaret
import org.hyperstarit.keepitapp.data.newChecklistRowId
import org.hyperstarit.keepitapp.data.offline.changedFields
import org.hyperstarit.keepitapp.data.rowsToSave
import org.hyperstarit.keepitapp.data.splitPastedRow
import org.hyperstarit.keepitapp.data.suggestFromChecked
import org.hyperstarit.keepitapp.data.textFromChecklist
import org.hyperstarit.keepitapp.ui.markdown.HighlightMarks
import org.hyperstarit.keepitapp.ui.markdown.MarkdownText
import org.hyperstarit.keepitapp.ui.markdown.MarkdownVisualTransformation
import org.hyperstarit.keepitapp.ui.markdown.applyMarkdown
import org.hyperstarit.keepitapp.ui.markdown.continueListOnEnter
import org.hyperstarit.keepitapp.data.ChecklistDisplayRow
import org.hyperstarit.keepitapp.data.canIndentAt
import org.hyperstarit.keepitapp.data.canOutdentAt
import org.hyperstarit.keepitapp.data.childIndicesOf
import org.hyperstarit.keepitapp.data.insertionIndexAfter
import org.hyperstarit.keepitapp.data.newItemIndentAfter
import org.hyperstarit.keepitapp.data.sections
import org.hyperstarit.keepitapp.data.withCheckedAt
import org.hyperstarit.keepitapp.data.withIndentAt
import org.hyperstarit.keepitapp.ui.theme.KeepItColors
import org.hyperstarit.keepitapp.ui.theme.LocalKeepItPalette
import org.hyperstarit.keepitapp.ui.theme.noteSp
import org.hyperstarit.keepitapp.ui.theme.noteSwatch

/**
 * A checklist row being edited. `id` is kept so the server reconciles instead of recreating;
 * `localId` is a stable client key (for focus targeting) since new rows have no server id yet.
 *
 * The text is held with its caret ([value]), not as a bare String, so that a row made by a paste
 * can say where the caret goes: behind what was pasted, [caret], rather than at the row's start.
 *
 * [addedHere] marks a row this editor made (Add item, Enter, a paste): only such a row is offered
 * a ticked one while it is typed (see [suggestFromChecked]), never one being edited. Taking the
 * offer makes the row that ticked row, [id] included, so it is no longer new — the rows the web
 * picks out by their missing id.
 *
 * A row is one scrolling line, so a long one shows the part around its caret. [isFocused] lets the
 * editor keep the caret at the start of every row that isn't being typed in, so such a row reads
 * from its first word rather than from wherever the last edit left it (the web resets the same).
 */
private class EditableItem(
    id: String?,
    text: String,
    isChecked: Boolean,
    indent: Int = 0,
    caret: Int = text.length,
    addedHere: Boolean = false,
) {
    var id = id
    var addedHere = addedHere
    val localId = nextLocalId++
    val focusRequester = FocusRequester()
    var isFocused = false
    var value by mutableStateOf(TextFieldValue(text, TextRange(caret)))
    val text: String get() = value.text
    var isChecked by mutableStateOf(isChecked)
    var indent by mutableStateOf(indent)

    companion object {
        private var nextLocalId = 0L
    }
}

/**
 * Full-note editor, the phone twin of the web NoteEditorModal: title, body or checklist. Tools that
 * add to the note float at the bottom ([EditorToolbar]); actions on the note — reminder, share, pin,
 * trash, archive — are in the top bar. Trash saves what was typed, closes the editor and hands the
 * note to [onTrashed], for the notes list to offer an Undo. Saves on leaving (back button or the top-left arrow) rather
 * than with an explicit save; viewers see content read-only but may still file the note into their
 * own lists (list membership is per-user).
 *
 * With a null [noteId] it's the composer — the widget's "+" lands here, as does text shared in from
 * another app (via [initialTitle] / [initialBody], ignored when editing an existing note).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    container: AppContainer,
    noteId: String?,
    onDone: () -> Unit,
    onTrashed: (String) -> Unit = { onDone() },
    initialTitle: String? = null,
    initialBody: String? = null,
) {
    val repo = container.notesRepo
    val scope = rememberCoroutineScope()
    val lists by repo.lists.collectAsState()
    // Standalone: no sharing, and queued images are the note's images rather than uploads.
    val standalone by container.appMode.standalone.collectAsState()
    // Backgrounds need a server that stores them (see [backgroundsOffer]).
    val serverVersion by container.serverFeatures.version.collectAsState()
    // Sub-items need a server that stores the indent ([ServerFeatures.SUBITEMS]); an older one
    // would flatten them on the next save. Standalone keeps them on the device, so it always nests.
    val canNest = standalone || ServerVersions.atLeast(serverVersion, ServerFeatures.SUBITEMS) == true
    // Whether the open editor takes in what other people change meanwhile (see [takeInRemoteRows]).
    // An older server replaces the whole list with every save, so there it would only be undone.
    val mergesLive = standalone || ServerVersions.atLeast(serverVersion, ServerFeatures.CHECKLIST_MERGE) == true

    // Existing note: prefer the grid cache, fall back to a direct fetch (widget deep link).
    var loaded by remember { mutableStateOf(noteId == null) }
    var note by remember { mutableStateOf<NoteDto?>(null) }

    var type by remember { mutableStateOf(NoteTypes.TEXT) }
    // Shared-in text seeds the composer; ignored for an existing note (its content loads below).
    var title by remember {
        mutableStateOf(if (noteId == null) NoteLimits.cut(initialTitle.orEmpty(), NoteLimits.TITLE) else "")
    }
    // TextFieldValue (not String) so the Markdown toolbar can rewrite the current selection.
    var body by remember {
        val seed = if (noteId == null) NoteLimits.cut(initialBody.orEmpty(), NoteLimits.BODY) else ""
        mutableStateOf(TextFieldValue(text = seed, selection = TextRange(seed.length)))
    }
    // Shared-in text longer than a note holds was cut above; say so once the screen is up.
    val sharedTextCut = noteId == null &&
        (initialTitle.orEmpty().length > NoteLimits.TITLE || initialBody.orEmpty().length > NoteLimits.BODY)
    var color by remember { mutableStateOf<String?>(null) }
    var background by remember { mutableStateOf<String?>(null) }
    val items = remember { mutableStateListOf<EditableItem>() }
    var listIds by remember { mutableStateOf(setOf<String>()) }
    var showColorSheet by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showReminder by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }
    var showListsSheet by remember { mutableStateOf(false) }
    // The name typed into [ListsSheet] when "Create" was tapped; null while no new list is asked for.
    var newListName by remember { mutableStateOf<String?>(null) }
    // The row whose text field should grab focus next (a just-added checklist item).
    var focusTargetLocalId by remember { mutableStateOf<Long?>(null) }
    // The new row being typed into: the one row a ticked one is offered for. Typing sets it, not
    // focus, so the offer comes and goes with the typing; leaving the row, or anything that moves
    // rows about, clears it.
    var typingLocalId by remember { mutableStateOf<Long?>(null) }
    // The ticked rows fold away under a header that counts them ([TickedHeader]), so the list
    // shows what is still to do. Folded each time a note opens.
    var tickedOpen by remember { mutableStateOf(false) }

    // Drag state for the Google Keep-style grip: which row is moving, how far the finger has
    // travelled, which row it is over, and each row's root coordinates for hit-testing.
    val density = LocalDensity.current
    val indentStepPx = with(density) { 24.dp.toPx() }
    val indentThresholdPx = with(density) { 28.dp.toPx() }
    var draggingLocalId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var dragTargetLocalId by remember { mutableStateOf<Long?>(null) }
    var dragStartCenterY by remember { mutableStateOf(0f) }
    val rowBounds = remember { mutableStateMapOf<Long, ClosedRange<Float>>() }

    // The content as it was loaded, or as it was last saved; see [persist]. List membership isn't in
    // it: that is the caller's own, compared and saved on its own.
    fun contentSignature() = editSignatureOf(type, title, body.text, color, background, emptySet(), items)
    var persistedContent by remember { mutableStateOf<String?>(null) }
    // The same content as it would be sent: what the next save compares against to name the fields
    // it changes. Never the note as cached now — a sync while the editor is open brings in other
    // people's changes, and comparing against those would send this editor's stale copy back.
    var savedContent by remember { mutableStateOf<UpdateNoteDto?>(null) }

    // ---- images ----
    val context = LocalContext.current
    // Live view of this note, so an attachment that lands (or replays from the outbox) shows up
    // without reopening the editor.
    val allNotes by repo.allNotes.collectAsState()
    // Images picked but not yet attached, so a photo-only note still counts as having content and
    // gets created rather than discarded as empty.
    var attachIntent by remember { mutableStateOf(0) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }

    // Why an image didn't make it: unreadable here, or turned down by the server on upload (too
    // large, HEIC). The notes grid reports sync failures too, but it isn't composed while the editor
    // is open, so a refused image used to show as uploading and then just vanish, reason unsaid.
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        container.syncEngine.syncErrors.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        if (sharedTextCut) {
            snackbarHostState.showSnackbar("The shared text was longer than a note can hold, so its end was left out.")
        }
    }

    LaunchedEffect(noteId) {
        if (noteId == null) return@LaunchedEffect
        val n = repo.noteById(noteId) ?: repo.fetchNote(noteId)
        if (n == null) {
            onDone()
            return@LaunchedEffect
        }
        note = n
        type = n.type
        title = n.title ?: ""
        body = TextFieldValue(n.body ?: "")
        color = n.color
        background = n.background
        items.clear()
        n.checklistItems.sortedBy { it.order }.forEach { items.add(EditableItem(it.id, it.text, it.isChecked, it.indent, caret = 0)) }
        listIds = n.listIds.toSet()
        persistedContent = contentSignature()
        savedContent = n.asSaved()
        loaded = true
    }

    // This note as the cache has it right now, looked up through the id alias rather than by
    // `note.id`: a note born in this editor keeps its temp id in `note` for the whole session, while
    // its first sync moves the cached copy over to the server's id. Matching the ids directly lost it
    // there and fell back to the snapshot taken at creation — which has no images — so a photo
    // attached to a new note vanished the moment it finished uploading.
    val live = note?.let { n -> allNotes.find { it.id == repo.resolve(n.id) } ?: n }

    // Attachments still in the outbox, looked up by the resolved id for the same reason as `live`.
    val pendingByNote by repo.pendingMediaByNote.collectAsState()
    val pending = note?.let { n -> pendingByNote[repo.resolve(n.id)] }.orEmpty()

    val canEdit = note?.canEdit ?: true
    val swatch = noteSwatch(color)

    // Queued images count: the server enforces the limit on upload, and in standalone mode they are
    // all the images there are.
    val atImageLimit = (live?.media?.count { !it.isAudio } ?: 0) +
        pending.count { !it.isAudio } >= MAX_IMAGES_PER_NOTE

    /** The editor's rows as DTOs, so the shared indent/checked rules can be applied to them. */
    fun asDtos(): List<ChecklistItemDto> = items.mapIndexed { index, item ->
        ChecklistItemDto(
            id = item.id,
            text = item.text,
            isChecked = item.isChecked,
            indent = item.indent,
            order = index,
        )
    }

    /** The single-level pass the server runs, after a removal that may have orphaned a row. */
    fun normalizeIndents() {
        var seenTopLevel = false
        items.forEach { item ->
            val level = if (item.indent > 0 && seenTopLevel) 1 else 0
            if (level == 0) seenTopLevel = true
            item.indent = level
        }
    }

    /** Adds a new top-level row at the end, where "Add item" and an empty checklist start. */
    fun addItem() {
        if (items.size >= NoteLimits.CHECKLIST_ITEMS) return
        val newItem = EditableItem(newChecklistRowId(), "", false, indent = 0, addedHere = true)
        items.add(newItem)
        focusTargetLocalId = newItem.localId
        typingLocalId = null
    }

    /** Inserts after the row's whole group, at the depth Enter continues, and focuses it. */
    fun insertItemAfter(index: Int) {
        if (items.size >= NoteLimits.CHECKLIST_ITEMS) return
        val dtos = asDtos()
        val at = dtos.insertionIndexAfter(index).coerceIn(0, items.size)
        val newItem = EditableItem(newChecklistRowId(), "", false, indent = dtos.newItemIndentAfter(index), addedHere = true)
        items.add(at, newItem)
        focusTargetLocalId = newItem.localId
        typingLocalId = null
    }

    /** Removes a row; a parent's direct children are promoted rather than silently lost. */
    fun removeItem(index: Int) {
        val children = asDtos().childIndicesOf(index).toSet()
        items.forEachIndexed { at, item -> if (at in children) item.indent = 0 }
        items.removeAt(index)
        normalizeIndents()
        typingLocalId = null
    }

    /** Applies the parent/child checked rule to the editor's rows. */
    fun toggleItem(index: Int, checked: Boolean) {
        val next = asDtos().withCheckedAt(index, checked)
        next.forEachIndexed { at, dto -> items[at].isChecked = dto.isChecked }
        typingLocalId = null
    }

    /** Indents/outdents one row, flattening a parent's group when it moves under a sub-item. */
    fun indentItem(index: Int, level: Int): Boolean {
        // Outdenting is always safe; indenting waits for a server that keeps it (see canNest).
        if (level > 0 && !canNest) return false
        val next = asDtos().withIndentAt(index, level)
        val changed = next[index].indent != items[index].indent
        items[index].indent = next[index].indent
        return changed
    }

    /**
     * Moves a row, or a top-level parent's whole group, to the target's position and level. The
     * dropped row takes the target's indent, so dropping beside a sub-item makes it one too.
     */
    fun moveItem(from: Int, to: Int) {
        if (from == to || from !in items.indices || to !in items.indices) return
        if (items[from].isChecked != items[to].isChecked) return

        val dtos = asDtos()
        val fromIsSub = items[from].indent > 0
        val groupEnd = if (fromIsSub) from + 1 else dtos.insertionIndexAfter(from)
        // A parent cannot land inside its own group.
        if (!fromIsSub && to in from until groupEnd) return

        val targetIsSub = items[to].indent > 0
        val insertion = if (targetIsSub) {
            if (from < to) to + 1 else to
        } else {
            if (from < to) dtos.insertionIndexAfter(to) else to
        }
        val targetIndent = items[to].indent.coerceIn(0, 1)
        val group = items.subList(from, groupEnd).toList()

        repeat(group.size) { items.removeAt(from) }
        val at = (insertion - if (from < insertion) group.size else 0).coerceIn(0, items.size)
        group.first().indent = targetIndent
        items.addAll(at, group)
        normalizeIndents()
    }

    /** Ends a grip drag: horizontal travel wins, otherwise the row moves onto the row it is over. */
    fun finishDrag() {
        val id = draggingLocalId
        val from = items.indexOfFirst { it.localId == id }
        val target = items.indexOfFirst { it.localId == dragTargetLocalId }
        if (from >= 0) {
            if (abs(dragOffset.x) >= indentThresholdPx) {
                indentItem(from, if (dragOffset.x > 0) 1 else 0)
            } else if (target >= 0) {
                moveItem(from, target)
            }
        }

        draggingLocalId = null
        dragOffset = Offset.Zero
        dragTargetLocalId = null
    }

    // The new row [typed] takes the ticked row [offered]: it becomes that row, unticked, in the new
    // row's place (where the user is typing), and the ticked one is gone. The id comes along, so the
    // server sees the item come back rather than a new one; the field stays the same, so the caret
    // and the keyboard stay where they are.
    fun takeOffer(typed: EditableItem, offered: EditableItem) {
        typed.id = offered.id
        typed.value = TextFieldValue(offered.text, TextRange(offered.text.length))
        typed.addedHere = false
        items.remove(offered)
        typingLocalId = null
    }

    // Text with line breaks arrived in the row at [index]: a paste, since the keyboard's Enter is
    // the "next" action and never types one. Each line becomes a row (see [splitPastedRow]), where
    // the one-line field would otherwise keep them all, and the caret ends up behind the paste.
    fun pasteRows(index: Int, pasted: TextFieldValue) {
        val end = pasted.selection.max.coerceIn(0, pasted.text.length)
        val split = splitPastedRow(
            head = pasted.text.substring(0, end),
            tail = pasted.text.substring(end),
            room = (NoteLimits.CHECKLIST_ITEMS - items.size).coerceAtLeast(0),
        )
        val dtos = asDtos()
        val at = dtos.insertionIndexAfter(index).coerceIn(0, items.size)
        val indent = dtos.newItemIndentAfter(index)
        val added = split.rows.drop(1).map { EditableItem(newChecklistRowId(), it, false, indent = indent, caret = 0, addedHere = true) }
        val last = added.lastOrNull() ?: items[index]
        items[index].value = TextFieldValue(split.rows.first(), TextRange(split.rows.first().length))
        last.value = TextFieldValue(last.text, TextRange(split.caret))
        items.addAll(at, added)
        if (added.isNotEmpty()) focusTargetLocalId = last.localId
        typingLocalId = null
    }

    // The Text ↔ Checklist switch converts the note: each line of the text an item, each item a
    // line of the text ([checklistFromText], [textFromChecklist]). The side it leaves is emptied,
    // so a note holds one text whichever way it is shown, and nothing hides behind the switch.
    fun switchToChecklist() {
        val converted = checklistFromText(body.text)
        if (converted == null) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    "Too long for a checklist: it holds ${NoteLimits.CHECKLIST_ITEMS} items " +
                        "of up to ${NoteLimits.CHECKLIST_ITEM_TEXT} characters.",
                )
            }
            return
        }
        items.clear()
        converted.forEach { items.add(EditableItem(newChecklistRowId(), it.text, it.isChecked, caret = 0)) }
        if (items.isEmpty()) {
            val first = EditableItem(newChecklistRowId(), "", false, addedHere = true)
            items.add(first)
            focusTargetLocalId = first.localId
        }
        typingLocalId = null
        body = TextFieldValue("")
        type = NoteTypes.CHECKLIST
    }

    fun switchToText() {
        val text = textFromChecklist(items.map { it.text })
        items.clear()
        typingLocalId = null
        body = TextFieldValue(text, TextRange(text.length))
        type = NoteTypes.TEXT
    }

    fun buildChecklist(): List<ChecklistItemDto> = items
        .mapIndexed { index, item ->
            ChecklistItemDto(
                id = item.id,
                text = item.text,
                isChecked = item.isChecked,
                indent = item.indent,
                order = index,
            )
        }
        .rowsToSave()

    // One serialized save path. Persisting is local + instant (offline outbox), so it's cheap to run
    // often — on every edit (debounced) and whenever the app is backgrounded, not only on close.
    // Saving only on close was the bug: a screen lock mid-edit backgrounds us without closing, and if
    // the process is later reclaimed the in-progress checkbox/text edits (held only in UI state) were
    // lost. The first save of a new note creates it and captures the result, so subsequent saves
    // update that note instead of creating duplicates; the mutex keeps overlapping saves from racing.
    val saveMutex = remember { Mutex() }

    // Both sides are compared and saved, whatever `type` is. The Text ↔ Checklist switch converts
    // one into the other and empties the side it leaves ([switchToChecklist], [switchToText]), so a
    // switched note sends both: the content in its new form, and the old form cleared, which leaves
    // nothing hidden behind the switch on the server either.
    /** The content as a save would send it now: what [persist] sends and the merge compares. */
    fun currentContent() = UpdateNoteDto(
        type = type,
        title = title.trim().ifBlank { null },
        body = body.text.trim().ifBlank { null },
        color = color,
        background = background,
        checklistItems = buildChecklist(),
    )

    suspend fun persist() = saveMutex.withLock {
        val current = note
        if (current == null) {
            val checklist = buildChecklist()
            // A note that will hold nothing but photos still has content worth saving.
            val hasContent =
                title.isNotBlank() || body.text.isNotBlank() || checklist.isNotEmpty() || attachIntent > 0
            if (!hasContent) return@withLock
            note = repo.create(
                CreateNoteDto(
                    type = type,
                    title = title.trim().ifBlank { null },
                    body = body.text.trim().ifBlank { null },
                    color = color,
                    background = background,
                    checklistItems = checklist.ifEmpty { null },
                    listIds = listIds.toList().ifEmpty { null },
                ),
            )
            persistedContent = contentSignature()
            savedContent = UpdateNoteDto(
                type = type,
                title = title.trim().ifBlank { null },
                body = body.text.trim().ifBlank { null },
                color = color,
                background = background,
                checklistItems = checklist,
            )
        } else {
            // Only content that differs from what was loaded or last saved goes out, as on the web.
            // Closing the editor, backgrounding the app and attaching an image all come through here,
            // and an unconditional update marked a note edited for having merely been opened: it
            // jumped to the top of every list and was pushed to every collaborator. Worse, the editor
            // loads a note once, so on a shared note it sent back a stale copy that overwrote whatever
            // a collaborator had changed in the meantime.
            val content = contentSignature()
            if (current.canEdit && content != persistedContent) {
                val dto = currentContent()
                // With the rows it started from, so the server applies only what this editor changed
                // and keeps what someone else ticked, added or deleted meanwhile ([mergeChecklist]).
                repo.update(
                    current.id,
                    dto.copy(bodyBase = savedContent?.body.orEmpty(), checklistBase = savedContent?.checklistItems),
                    fields = savedContent?.let { changedFields(it, dto) },
                )
                persistedContent = content
                savedContent = dto
            }
            if (listIds != current.listIds.toSet()) {
                repo.setLists(current.id, listIds.toList())
                note = repo.noteById(current.id) ?: current
            }
        }
    }

    fun saveAndClose() {
        scope.launch {
            persist()
            onDone()
        }
    }

    /**
     * Moves the note to the trash and closes, or takes it out and closes. What was typed since the
     * last autosave goes first, so a restored note comes back as it was left. Trash is per-user
     * state, so viewers may trash (and restore) too.
     */
    fun trashOrRestore(current: NoteDto) {
        scope.launch {
            persist()
            val id = note?.id ?: current.id
            val trash = !current.isTrashed
            repo.setState(id, NoteStateDto(isTrashed = trash))
            if (trash) onTrashed(id) else onDone()
        }
    }

    /**
     * Brings into the open editor what a sync changed in this note's checklist — a collaborator's
     * tick, a row they added or deleted — instead of showing the list as it was when the note opened
     * until it is closed. Two people with the same list open in a shop see each other's ticks.
     *
     * A three-way merge, the one the server runs on a save ([mergeChecklist]): what was last saved or
     * loaded is the base, this editor's rows are the edit, and [remote] is the note as the cache now
     * has it. Rows keep their [EditableItem] (and so their focus and caret) when they survive, and a
     * row being typed into keeps its text. [remote] then becomes the base, so the next save sends
     * only what this editor changed since; when it changed nothing, nothing is sent.
     */
    fun takeInRemoteRows(remote: List<ChecklistItemDto>) {
        val saved = savedContent ?: return
        val base = saved.checklistItems.orEmpty()
        val theirs = remote.asSavedRows()
        if (theirs == base) return

        // Trimmed, as a save sends them, so a trailing space being typed isn't taken for a rename.
        val mine = asDtos().map { it.copy(text = it.text.trim()) }
        val merged = mergeChecklist(base, mine, theirs)
        val byId = items.associateBy { it.id }
        val next = merged.map { row ->
            byId[row.id]?.also { item ->
                if (item.text.trim() != row.text) {
                    item.value = TextFieldValue(row.text, TextRange(if (item.isFocused) row.text.length else 0))
                }
                item.isChecked = row.isChecked
                item.indent = row.indent
            } ?: EditableItem(row.id, row.text, row.isChecked, row.indent, caret = 0)
        }
        if (next.map { it.localId } != items.map { it.localId }) {
            items.clear()
            items.addAll(next)
        }
        savedContent = saved.copy(checklistItems = theirs)
        // Nothing of this editor's own left to send: the content as it stands is what is saved.
        if (changedFields(savedContent!!, currentContent()).isEmpty()) persistedContent = contentSignature()
    }

    /**
     * The same for the rest of the note: each part this editor hasn't changed since the last save
     * takes what the note has now, so the editor doesn't go on showing, and typing into, a text
     * someone else has moved on from. A part with something unsaved keeps it; the save that follows
     * is merged by the server ([UpdateNoteDto.bodyBase]) and comes back through here.
     */
    fun takeInRemoteText(remote: UpdateNoteDto) {
        val saved = savedContent ?: return
        val mine = currentContent()
        if (remote.type != saved.type) {
            // Switched between text and checklist: the content is in its other form as a whole.
            if (changedFields(saved, mine).isNotEmpty()) return
            type = remote.type
            body = TextFieldValue(remote.body.orEmpty())
            items.clear()
            remote.checklistItems.orEmpty().forEach { items.add(EditableItem(it.id, it.text, it.isChecked, it.indent, caret = 0)) }
            savedContent = saved.copy(type = remote.type, body = remote.body, checklistItems = remote.checklistItems)
        } else {
            if (mine.title == saved.title && remote.title != saved.title) {
                title = remote.title.orEmpty()
                savedContent = savedContent!!.copy(title = remote.title)
            }
            if (mine.body == saved.body && remote.body != saved.body) {
                val text = remote.body.orEmpty()
                body = TextFieldValue(
                    text,
                    TextRange(moveCaret(body.text, text, body.selection.start), moveCaret(body.text, text, body.selection.end)),
                )
                savedContent = savedContent!!.copy(body = remote.body)
            }
            if (mine.color == saved.color && remote.color != saved.color) {
                color = remote.color
                savedContent = savedContent!!.copy(color = remote.color)
            }
            if (mine.background == saved.background && remote.background != saved.background) {
                background = remote.background
                savedContent = savedContent!!.copy(background = remote.background)
            }
        }
        if (changedFields(savedContent!!, currentContent()).isEmpty()) persistedContent = contentSignature()
    }

    val liveContent = live?.asSaved()
    LaunchedEffect(liveContent, loaded, mergesLive) {
        if (!loaded || liveContent == null) return@LaunchedEffect
        // Behind any save in progress, so the base it compares against is the one that save leaves.
        saveMutex.withLock {
            takeInRemoteText(liveContent)
            if (mergesLive) takeInRemoteRows(liveContent.checklistItems.orEmpty())
        }
    }

    /**
     * Attaches picked images, creating the note first when this is the composer — an attachment
     * needs a note id, and the id only exists once the note is saved.
     */
    fun attachImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            attachIntent += uris.size
            persist()
            val id = note?.id
            if (id == null) {
                attachIntent = 0
                return@launch
            }
            val unreadable = uris.count { !repo.attachMedia(context, id, it) }
            attachIntent = 0
            if (unreadable > 0) {
                snackbarHostState.showSnackbar(
                    if (unreadable == 1) "Couldn't read that image." else "Couldn't read $unreadable images.",
                )
            }
        }
    }

    /**
     * Records a voice note, then attaches it exactly as a picked image is attached.
     *
     * Everything past the recorder is shared with images: the same staging copy, the same outbox
     * op, the same upload. A recording made with no signal, or in standalone mode, therefore
     * survives and syncs for free - which is why recording needed no new offline machinery.
     */
    val recorder = remember { AudioRecorder(context) }
    var recordingSince by remember { mutableStateOf<Long?>(null) }
    var recordingElapsed by remember { mutableIntStateOf(0) }

    // A timer while recording: the one thing that tells the user the microphone is actually live.
    LaunchedEffect(recordingSince) {
        val startedAt = recordingSince ?: return@LaunchedEffect
        while (true) {
            recordingElapsed = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            delay(250)
        }
    }

    fun attachRecording(file: java.io.File) {
        scope.launch {
            attachIntent += 1
            persist()
            val id = note?.id
            if (id == null) {
                attachIntent = 0
                file.delete()
                return@launch
            }
            val ok = repo.attachMedia(context, id, Uri.fromFile(file), MediaKinds.AUDIO)
            attachIntent = 0
            // The staged copy is the one that matters from here; this was only the scratch file.
            file.delete()
            if (!ok) snackbarHostState.showSnackbar("Couldn't save that recording.")
        }
    }

    fun stopRecording(keep: Boolean) {
        recordingSince = null
        recordingElapsed = 0
        val file = if (keep) recorder.stop() else null.also { recorder.cancel() }
        if (keep && file == null) {
            scope.launch { snackbarHostState.showSnackbar("That recording was too short.") }
            return
        }
        file?.let(::attachRecording)
    }

    fun beginRecording() {
        if (recorder.start(onLimitReached = { stopRecording(keep = true) }) != null) {
            recordingSince = System.currentTimeMillis()
        } else {
            scope.launch { snackbarHostState.showSnackbar("Couldn't start recording.") }
        }
    }

    val askForMic = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            beginRecording()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Voice notes need access to the microphone.")
            }
        }
    }

    fun toggleRecording() {
        if (recordingSince != null) {
            stopRecording(keep = true)
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) beginRecording() else askForMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Leaving the editor mid-recording must not leave the microphone open.
    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }

    // The system photo picker needs no runtime permission at all.
    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_IMAGES_PER_NOTE),
    ) { uris -> attachImages(uris) }

    // Camera capture writes into our own cache dir and is handed out via FileProvider. We
    // deliberately do NOT declare the CAMERA permission: ACTION_IMAGE_CAPTURE doesn't need it, and
    // declaring it would force a permission prompt for nothing.
    var captureUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) captureUri?.let { attachImages(listOf(it)) }
        captureUri = null
    }

    fun launchCamera() {
        val file = File(context.cacheDir, "capture-${UUID.randomUUID()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        captureUri = uri
        takePhoto.launch(uri)
    }

    BackHandler { saveAndClose() }

    // Autosave: debounce edits so typing and checkbox toggles reach the outbox within a moment,
    // instead of living only in volatile UI state until the editor closes.
    val editSignature = editSignatureOf(type, title, body.text, color, background, listIds, items)
    var savedSignature by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(loaded) {
        // Baseline the loaded content so merely opening a note doesn't enqueue a redundant save.
        if (loaded && savedSignature == null) savedSignature = editSignature
    }
    LaunchedEffect(editSignature) {
        if (!loaded || savedSignature == null || editSignature == savedSignature) return@LaunchedEffect
        delay(600)
        persist()
        savedSignature = editSignature
    }

    // A screen lock or app switch backgrounds us (ON_STOP) without going through close — flush
    // immediately so in-progress edits survive even if the process is reclaimed while away.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) scope.launch { persist() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var menuOpen by remember { mutableStateOf(false) }
    val palette = LocalKeepItPalette.current
    val markdownStyling = remember(palette) { MarkdownVisualTransformation(palette) }

    Scaffold(
        containerColor = swatch.bg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = swatch.bg,
                    titleContentColor = KeepItColors.Text,
                ),
                navigationIcon = {
                    IconButton(onClick = ::saveAndClose) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Save and close",
                            tint = KeepItColors.TextMuted,
                        )
                    }
                },
                title = {},
                actions = {
                    val current = note
                    if (current != null) {
                        // Reminders are per-user (read access suffices) — existing notes only,
                        // since a reminder needs a note id to attach to.
                        if (!current.isTrashed) {
                            IconButton(onClick = { showReminder = true }) {
                                Icon(
                                    Icons.Filled.Alarm,
                                    contentDescription = "Remind me",
                                    tint = if (current.remindAtUtc != null) KeepItColors.AccentInk else KeepItColors.TextMuted,
                                )
                            }
                            // Share management — owners invite/revoke, collaborators see & leave.
                            // Sharing is between accounts on a server, so standalone has none.
                            if (!standalone) {
                                IconButton(onClick = { showShare = true }) {
                                    Icon(
                                        Icons.Filled.PersonAdd,
                                        contentDescription = "Share note",
                                        tint = if (current.isShared) KeepItColors.AccentInk else KeepItColors.TextMuted,
                                    )
                                }
                            }
                        }
                        IconButton(onClick = {
                            scope.launch { repo.setState(current.id, NoteStateDto(isPinned = !current.isPinned)) }
                            note = current.copy(isPinned = !current.isPinned)
                        }) {
                            Icon(
                                imageVector = if (current.isPinned) Icons.Filled.Star else Icons.Outlined.Star,
                                contentDescription = if (current.isPinned) "Unpin" else "Pin",
                                tint = if (current.isPinned) KeepItColors.AccentInk else KeepItColors.TextMuted,
                            )
                        }
                        // In the top bar, not among the tools: those sit a slip away from the camera.
                        IconButton(onClick = { trashOrRestore(current) }) {
                            Icon(
                                imageVector = if (current.isTrashed) Icons.Filled.RestoreFromTrash else Icons.Filled.Delete,
                                contentDescription = if (current.isTrashed) "Restore" else "Move to trash",
                                tint = KeepItColors.TextMuted,
                            )
                        }
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = KeepItColors.TextMuted)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(if (current.isArchived) "Unarchive" else "Archive") },
                                onClick = {
                                    menuOpen = false
                                    scope.launch {
                                        repo.setState(current.id, NoteStateDto(isArchived = !current.isArchived))
                                        onDone()
                                    }
                                },
                            )
                            if (current.isOwner && current.isTrashed) {
                                DropdownMenuItem(
                                    text = { Text("Delete forever") },
                                    onClick = {
                                        menuOpen = false
                                        scope.launch {
                                            repo.delete(current.id)
                                            onDone()
                                        }
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            // Editors only: every tool here adds to the note. Viewers reach the rest from the top bar.
            if (canEdit) {
                EditorToolbar(
                    canFormat = type == NoteTypes.TEXT,
                    isChecklist = type == NoteTypes.CHECKLIST,
                    canAddItem = items.size < NoteLimits.CHECKLIST_ITEMS,
                    hasColor = color != null,
                    recording = recordingSince != null,
                    onAdd = { showAddSheet = true },
                    // Where the list's own "Add item" puts it: last of the unticked rows.
                    onAddItem = { addItem() },
                    onColor = { showColorSheet = true },
                    onToggleChecklist = {
                        if (type == NoteTypes.TEXT) switchToChecklist() else switchToText()
                    },
                    onToggleRecording = ::toggleRecording,
                    // Each button rewrites the body's current selection.
                    onFormat = { action -> body = applyMarkdown(body, action) },
                    onHighlight = { color ->
                        val edit = HighlightMarks.apply(body.text, body.selection.min, body.selection.max, color)
                        body = TextFieldValue(edit.value, TextRange(edit.selectionStart, edit.selectionEnd))
                    },
                )
            }
        },
    ) { padding ->
        if (!loaded) {
            Box(modifier = Modifier.padding(padding).fillMaxSize())
            return@Scaffold
        }

        val bodyScroll = rememberScrollState()
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                // Before the scroll, so it fills the screen; moved by it, so it scrolls with the text.
                .noteBackground(background, swatch, scrolledBy = { bodyScroll.value })
                .verticalScroll(bodyScroll)
                .padding(horizontal = 16.dp),
        ) {
            // The title is the page's headline, and under it the line that says when the note
            // last changed and who else is on it; the reminder and the pictures come after.
            TextField(
                value = title,
                onValueChange = { title = NoteLimits.cut(it, NoteLimits.TITLE) },
                placeholder = {
                    Text("Title", color = KeepItColors.TextFaint, fontSize = noteSp(26), fontWeight = FontWeight.SemiBold)
                },
                supportingText = limitNotice(title.length >= NoteLimits.TITLE, "A title holds up to 1,000 characters."),
                readOnly = !canEdit,
                colors = transparentFieldColors(),
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = noteSp(26),
                    lineHeight = noteSp(32),
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp,
                    color = KeepItColors.Text,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            live?.let { n ->
                NoteMetaLine(
                    note = n,
                    pictures = repo.collaboratorPictures,
                    ring = swatch.bg,
                    // In line with the title's text, which the field insets by 16 dp.
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                )
            }

            note?.let { n ->
                if (n.remindAtUtc != null) {
                    ReminderChip(
                        note = n,
                        onClick = { showReminder = true },
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }

            if (recordingSince != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = "Recording  ${formatDuration(recordingElapsed * 1000)}",
                        color = KeepItColors.Text,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                    )
                    TextButton(onClick = { stopRecording(keep = false) }) {
                        Text("Discard", color = KeepItColors.TextMuted)
                    }
                    TextButton(onClick = { stopRecording(keep = true) }) {
                        Text("Stop")
                    }
                }
            }

            live?.let { n ->
                MediaRow(
                    cache = repo.mediaCache,
                    noteId = n.id,
                    media = n.media,
                    pending = pending,
                    canEdit = canEdit,
                    onRemove = { mediaId -> scope.launch { repo.removeMedia(n.id, mediaId) } },
                    onOpen = { index -> viewerIndex = index },
                    modifier = Modifier.padding(bottom = 4.dp),
                    keptOnDevice = standalone,
                    onRemovePending = { op -> scope.launch { repo.removePendingMedia(op) } },
                )

                viewerIndex?.let { index ->
                    // Same order as the row: stored images first, then (standalone) the device's own.
                    // Matches the strip's own order and filtering, so the index the row hands
                    // over lands on the picture the user actually tapped.
                    val images = n.media.filter { !it.isAudio }.map { ViewerImage.Stored(it) } +
                        if (standalone) {
                            pending.filter { !it.isAudio }.map { ViewerImage.OnDevice(it) }
                        } else {
                            emptyList()
                        }
                    MediaViewer(
                        cache = repo.mediaCache,
                        noteId = n.id,
                        images = images,
                        startIndex = index,
                        onClose = { viewerIndex = null },
                        onSave = { image ->
                            when (image) {
                                is ViewerImage.Stored -> repo.saveMediaToGallery(n.id, image.media.id)
                                is ViewerImage.OnDevice -> repo.savePendingMediaToGallery(image.attachment)
                            }
                        },
                    )
                }
            }

            if (type == NoteTypes.CHECKLIST) {
                // "Add item" sits between the unchecked rows and the checked ones, as on the web:
                // a new row lands at the end of the unchecked block, so the button goes right
                // under it, not below every ticked item.
                val addItem: @Composable () -> Unit = {
                    if (canEdit && items.size >= NoteLimits.CHECKLIST_ITEMS) {
                        Text(
                            "A checklist holds up to 500 items.",
                            color = KeepItColors.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    } else if (canEdit) {
                        // The width of the note and the height of a row, on a wash of its own, laid
                        // out like the rows it adds to: "+" where their checkbox is, the words where
                        // their text starts. A small grey text button was easy to miss between two
                        // rows, and grey is what the ticked rows' header below it is.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(KeepItColors.OverlayLift)
                                .clickable(role = Role.Button) { addItem() },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Filled.Add,
                                    contentDescription = null,
                                    tint = KeepItColors.Text,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Text(
                                "Add item",
                                color = KeepItColors.Text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(start = 16.dp),
                            )
                        }
                    }
                }
                // Active rows in home order, then "Add item", then the folded ticked rows. The
                // sections come from the same rule the web uses: a partial group repeats its
                // unchecked parent as a greyed heading above the checked children.
                val dtos = asDtos()
                val checklistSections = dtos.sections()
                val activeRows = checklistSections.active
                val completedRows = checklistSections.completed
                val tickedCount = completedRows.count { it is ChecklistDisplayRow.Item }
                // The ticked row offered for the new one being typed, if any (see [suggestFromChecked]).
                val typingIndex = items.indexOfFirst { it.localId == typingLocalId }
                val offered = typingIndex.takeIf { it >= 0 && items[it].addedHere }
                    ?.let { typed ->
                        suggestFromChecked(
                            items.map { ChecklistItemDto(text = it.text, isChecked = it.isChecked, indent = it.indent) },
                            typed,
                        )
                    }
                    ?.let { items[it] }
                val visibleItems = activeRows.map { it.index } +
                    if (tickedOpen) completedRows.mapNotNull { (it as? ChecklistDisplayRow.Item)?.index } else emptyList()

                // One real row, used by both sections so their controls and key handling stay
                // identical. `index` is the home-order index every edit addresses.
                val renderChecklistRow: @Composable (Int) -> Unit = { index ->
                    val item = items[index]
                    // Keyed by the row's stable local id so a row that moves (ticking sinks it to
                    // the bottom) carries its composable state — and its focus — along with it.
                    key(item.localId) {
                        // Focus a freshly added row once it's composed (Enter / Add item).
                        LaunchedEffect(Unit) {
                            if (item.localId == focusTargetLocalId) {
                                runCatching { item.focusRequester.requestFocus() }
                                focusTargetLocalId = null
                            }
                        }
                        Column {
                            val dragging = draggingLocalId == item.localId
                            val targetItem = items.firstOrNull { it.localId == dragTargetLocalId }
                            val previewIndent = when {
                                dragging && abs(dragOffset.x) >= indentThresholdPx ->
                                    if (dragOffset.x > 0) {
                                        if (canNest && dtos.canIndentAt(index)) 1 else item.indent
                                    } else {
                                        if (dtos.canOutdentAt(index)) 0 else item.indent
                                    }
                                dragging && targetItem != null -> targetItem.indent.coerceIn(0, 1)
                                else -> item.indent
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = if (item.indent > 0) 24.dp else 0.dp)
                                    .zIndex(if (dragging) 1f else 0f)
                                    .graphicsLayer {
                                        translationX = if (dragging) (previewIndent - item.indent) * indentStepPx else 0f
                                        translationY = if (dragging) dragOffset.y else 0f
                                        shadowElevation = if (dragging) 8f * density.density else 0f
                                    }
                                    .onGloballyPositioned { coords ->
                                        val bounds = coords.boundsInRoot()
                                        rowBounds[item.localId] = bounds.top..bounds.bottom
                                    },
                            ) {
                                if (canEdit) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(32.dp)
                                            .pointerInput(item.localId) {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        draggingLocalId = item.localId
                                                        dragOffset = Offset.Zero
                                                        dragTargetLocalId = null
                                                        val bounds = rowBounds[item.localId]
                                                        dragStartCenterY = bounds
                                                            ?.let { (it.start + it.endInclusive) / 2f }
                                                            ?: 0f
                                                    },
                                                    onDrag = { change, amount ->
                                                        change.consume()
                                                        dragOffset += amount
                                                        val pointerY = dragStartCenterY + dragOffset.y
                                                        val checked = items
                                                            .firstOrNull { it.localId == draggingLocalId }
                                                            ?.isChecked
                                                        dragTargetLocalId = items.firstOrNull { other ->
                                                            other.localId != draggingLocalId &&
                                                                other.isChecked == checked &&
                                                                rowBounds[other.localId]
                                                                    ?.contains(pointerY) == true
                                                        }?.localId
                                                    },
                                                    onDragEnd = { finishDrag() },
                                                    onDragCancel = {
                                                        draggingLocalId = null
                                                        dragOffset = Offset.Zero
                                                        dragTargetLocalId = null
                                                    },
                                                )
                                            },
                                    ) {
                                        Icon(
                                            Icons.Filled.DragHandle,
                                            contentDescription = "Drag to reorder",
                                            tint = KeepItColors.TextFaint,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                Checkbox(
                                    checked = item.isChecked,
                                    onCheckedChange = { if (canEdit) toggleItem(index, it) },
                                    enabled = canEdit,
                                    // The box sits on the note's colour, where BorderStrong
                                    // is at most 1.7:1: BorderControl is the outline that
                                    // shows on all of them. A viewer's boxes are disabled
                                    // and drawn the same, as the web draws them: Material's
                                    // faded default is under 3:1 on most note colours.
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = KeepItColors.Accent,
                                        checkmarkColor = Color.Black,
                                        uncheckedColor = KeepItColors.BorderControl,
                                        disabledCheckedColor = KeepItColors.Accent,
                                        disabledUncheckedColor = KeepItColors.BorderControl,
                                    ),
                                )
                                TextField(
                                    value = item.value,
                                    onValueChange = {
                                        if (it.text.any { c -> c == '\n' || c == '\r' }) {
                                            pasteRows(index, it)
                                        } else {
                                            // A moved caret is no typing: only a changed
                                            // text offers.
                                            if (it.text != item.text) typingLocalId = item.localId
                                            item.value = it.capped(NoteLimits.CHECKLIST_ITEM_TEXT)
                                        }
                                    },
                                    placeholder = { Text("List item", color = KeepItColors.TextFaint) },
                                    readOnly = !canEdit,
                                    singleLine = true,
                                    colors = transparentFieldColors(),
                                    textStyle = androidx.compose.ui.text.TextStyle(
                                        fontSize = noteSp(14),
                                        color = if (item.isChecked) KeepItColors.TextFaint else KeepItColors.Text,
                                    ),
                                    // Enter adds a new item right below and moves the cursor there.
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                    keyboardActions = KeyboardActions(onNext = { insertItemAfter(index) }),
                                    modifier = Modifier
                                        .weight(1f)
                                        .focusRequester(item.focusRequester)
                                        .onFocusChanged {
                                            val left = item.isFocused && !it.isFocused
                                            item.isFocused = it.isFocused
                                            if (!it.isFocused && typingLocalId == item.localId) typingLocalId = null
                                            // Leaving a long row scrolls it back to its first word.
                                            // Only on leaving: a pasted row is composed unfocused
                                            // with its caret already placed for the focus to come.
                                            if (left && item.value.selection != TextRange.Zero) {
                                                item.value = item.value.copy(selection = TextRange.Zero)
                                            }
                                        }
                                        // The tap that enters a row puts the caret behind its text,
                                        // ready to extend it, wherever the finger landed. The field
                                        // places its own caret in the Main pass, so this waits for
                                        // Final. A tap in the row being edited still aims the caret,
                                        // and a word selected by a long press stays selected.
                                        .pointerInput(item.localId, canEdit) {
                                            if (!canEdit) return@pointerInput
                                            awaitEachGesture {
                                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                                val wasFocused = item.isFocused
                                                do {
                                                    val event = awaitPointerEvent(PointerEventPass.Final)
                                                } while (event.changes.any { it.pressed })
                                                if (!wasFocused && item.isFocused && item.value.selection.collapsed) {
                                                    item.value = item.value.copy(selection = TextRange(item.text.length))
                                                }
                                            }
                                        }
                                        .onPreviewKeyEvent { event ->
                                            if (!canEdit || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when (event.key) {
                                                Key.Tab -> {
                                                    val level = if (event.nativeKeyEvent.isShiftPressed) 0 else 1
                                                    if (indentItem(index, level)) true else false
                                                }
                                                Key.DirectionUp, Key.DirectionDown -> {
                                                    val at = visibleItems.indexOf(index)
                                                    val next = visibleItems.getOrNull(
                                                        at + if (event.key == Key.DirectionUp) -1 else 1,
                                                    )
                                                    if (next != null) items[next].focusRequester.requestFocus()
                                                    // At the first/last row, keep the caret here rather than
                                                    // sending it to the start/end of this line.
                                                    true
                                                }
                                                else -> false
                                            }
                                        },
                                )
                                if (canEdit) {
                                    IconButton(onClick = { removeItem(index) }) {
                                        Icon(
                                            Icons.Filled.Clear,
                                            contentDescription = "Remove item",
                                            tint = KeepItColors.TextFaint,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                            if (offered != null && index == typingIndex) {
                                TickedOffer(offered.text, onTake = { takeOffer(item, offered) })
                            }
                        }
                    }
                }

                activeRows.forEach { renderChecklistRow(it.index) }
                key("add-item") { addItem() }
                if (tickedCount > 0) {
                    key("ticked-header") {
                        TickedHeader(count = tickedCount, open = tickedOpen) { tickedOpen = !tickedOpen }
                    }
                    AnimatedVisibility(
                        visible = tickedOpen,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column {
                            completedRows.forEach { row ->
                                when (row) {
                                    is ChecklistDisplayRow.Heading -> ChecklistHeading(row.text, showHandle = canEdit)
                                    is ChecklistDisplayRow.Item -> renderChecklistRow(row.index)
                                }
                            }
                        }
                    }
                }
            } else if (!canEdit) {
                // Viewers get the rendered note, not raw Markdown in a disabled field.
                MarkdownText(
                    source = body.text,
                    fontSize = noteSp(14),
                    lineHeight = noteSp(21),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                TextField(
                    value = body,
                    // Enter inside a list starts the next item (or ends the list on an empty one).
                    onValueChange = { body = continueListOnEnter(body, it).capped(NoteLimits.BODY) },
                    // The raw Markdown, styled in place: what is being written reads as it will look.
                    visualTransformation = markdownStyling,
                    placeholder = { Text("Take a note…", color = KeepItColors.TextFaint) },
                    supportingText = limitNotice(body.text.length >= NoteLimits.BODY, "A note holds up to 100,000 characters."),
                    colors = transparentFieldColors(),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = noteSp(14),
                        lineHeight = noteSp(21),
                        color = KeepItColors.Text,
                    ),
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(modifier = Modifier.size(16.dp))

            Text(
                text = "LISTS",
                color = KeepItColors.TextFaint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.sp,
            )
            Spacer(modifier = Modifier.size(6.dp))
            // Only the lists it is in, each with a way out; "Add to list" opens [ListsSheet] for the
            // rest, which a row of every list didn't leave room for once there were many.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                lists.filter { it.id in listIds }.forEach { list ->
                    InputChip(
                        selected = true,
                        onClick = { listIds = listIds - list.id },
                        label = { Text(list.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { ListGlyph(list.icon, size = 18) },
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Clear,
                                contentDescription = "Remove from ${list.name}",
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
                AssistChip(
                    onClick = { showListsSheet = true },
                    label = { Text(if (listIds.isEmpty()) "Add to list" else "List") },
                    leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
            }

            Spacer(modifier = Modifier.size(48.dp))
        }
    }

    // List membership is per-user and saved with the rest on leaving ([persist]), so the sheet and
    // the new-list dialog only change [listIds]. A new list is queued at once, under a temp id the
    // outbox swaps for the server's before the note's lists replay.
    if (showListsSheet) {
        ListsSheet(
            lists = lists,
            membership = { it in listIds },
            onToggle = { listId, member -> listIds = if (member) listIds + listId else listIds - listId },
            onNewList = { name -> newListName = name },
            onDismiss = { showListsSheet = false },
        )
    }
    newListName?.let { initialName ->
        NewListDialog(
            initialName = initialName,
            onCreate = { name, icon ->
                newListName = null
                scope.launch { listIds = listIds + repo.createList(name, icon = icon) }
            },
            onDismiss = { newListName = null },
        )
    }

    // Share sheet — server-backed, independent of save-on-close.
    note?.let { current ->
        if (showShare) {
            ShareSheet(
                container = container,
                note = current,
                onDismiss = { showShare = false },
                onLeft = {
                    showShare = false
                    onDone()
                },
            )
        }
    }

    // Reminder picker — applies immediately (per-user state, independent of save-on-close).
    note?.let { current ->
        if (showReminder) {
            ReminderDialog(
                note = current,
                onSave = { dto ->
                    scope.launch {
                        repo.setReminder(current.id, dto)
                        note = repo.noteById(current.id) ?: current
                    }
                },
                onClear = {
                    scope.launch {
                        repo.clearReminder(current.id)
                        note = repo.noteById(current.id) ?: current
                    }
                },
                onDismiss = { showReminder = false },
            )
        }
    }

    if (canEdit && showAddSheet) {
        AddToNoteSheet(
            imagesAtLimit = atImageLimit,
            recording = recordingSince != null,
            onDismiss = { showAddSheet = false },
            onTakePhoto = ::launchCamera,
            onPickImages = {
                pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onToggleRecording = ::toggleRecording,
        )
    }

    if (canEdit && showColorSheet) {
        NoteColorSheet(
            selected = color,
            onPick = { color = it },
            onDismiss = { showColorSheet = false },
            backgrounds = backgroundsOffer(standalone, serverVersion),
            background = background,
            onPickBackground = { background = it },
        )
    }
}

/**
 * The greyed, non-interactive copy of a partially completed parent shown in the ticked section
 * above its checked children. It is presentation only: no box to toggle, no field, not focusable.
 */
@Composable
private fun ChecklistHeading(text: String, showHandle: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        if (showHandle) Box(modifier = Modifier.size(32.dp))
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(KeepItColors.BorderControl.copy(alpha = 0.45f)),
            )
        }
        Text(
            text = text,
            color = KeepItColors.TextFaint,
            fontSize = noteSp(14),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

/**
 * The header the ticked rows fold away under, as in Google Keep: a chevron and how many there are,
 * aligned like the rows (the chevron where their checkbox is). A tap opens or closes them; TalkBack
 * reads the count with "expanded" or "collapsed".
 */
@Composable
private fun TickedHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    val turn by animateFloatAsState(if (open) 0f else -90f, label = "ticked chevron")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = KeepItColors.TextMuted,
                modifier = Modifier.size(24.dp).rotate(turn),
            )
        }
        Text(
            text = if (count == 1) "1 ticked item" else "$count ticked items",
            color = KeepItColors.TextMuted,
            fontSize = 14.sp,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

/**
 * The ticked row offered under the new one being typed (see [suggestFromChecked]); a tap takes it.
 * It never takes focus, so the row being typed keeps it and the keyboard stays up: with a mouse or
 * a hardware keyboard a press would otherwise move focus, which ends the offer before the click
 * lands. It is brought into
 * view as it appears: the row being typed is often the last one above the keyboard, and an offer
 * under the keyboard is none.
 */
@Composable
private fun TickedOffer(text: String, onTake: () -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { } // laid out first, or there is nothing to bring into view
        requester.bringIntoView()
    }
    androidx.compose.material3.TextButton(
        onClick = onTake,
        // In line with the row's text: past the checkbox's 48dp, then the field's own 16dp.
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier
            .padding(start = 48.dp)
            .focusProperties { canFocus = false }
            .bringIntoViewRequester(requester),
    ) {
        Icon(
            Icons.Filled.Replay,
            contentDescription = null,
            tint = KeepItColors.TextMuted,
            modifier = Modifier.size(16.dp),
        )
        Text(
            "  $text",
            color = KeepItColors.TextMuted,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(" · from ticked", color = KeepItColors.TextFaint, fontSize = 13.sp, maxLines = 1)
    }
}

/**
 * A cheap fingerprint of everything the editor persists, so the autosave effect only fires on a real
 * content change (not on every recomposition). Includes each checklist item's id, checked state, and
 * text so toggling a box or editing a row counts as an edit.
 */
private fun editSignatureOf(
    type: String,
    title: String,
    body: String,
    color: String?,
    background: String?,
    listIds: Set<String>,
    items: List<EditableItem>,
): String {
    val parts = buildList {
        add(type)
        add(title)
        add(body)
        add(color ?: "")
        add(background ?: "")
        add(listIds.sorted().joinToString(","))
        items.forEach { add("${it.id ?: "*"}=${it.isChecked}:${it.indent}:${it.text}") }
    }
    // Length-prefix each field so no separator char is needed and no two distinct field
    // sets can collide into the same fingerprint.
    return parts.joinToString("") { "${it.length}:$it" }
}

/** Transparent text fields on the note-colored canvas, like the web editor's borderless inputs. */
@Composable
private fun transparentFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    cursorColor = KeepItColors.AccentInk,
)

/**
 * This value with its text cut to [max] (see [NoteLimits.cut]) and the cursor kept inside it — what
 * a paste past the limit leaves behind, rather than a note the server would refuse.
 */
private fun TextFieldValue.capped(max: Int): TextFieldValue {
    if (text.length <= max) return this
    val cut = NoteLimits.cut(text, max)
    return TextFieldValue(
        text = cut,
        selection = TextRange(selection.start.coerceAtMost(cut.length), selection.end.coerceAtMost(cut.length)),
    )
}

/** A field's supporting line saying it is full, shown only while [atLimit]. */
private fun limitNotice(atLimit: Boolean, message: String): (@Composable () -> Unit)? =
    if (!atLimit) null else { { Text(message, color = KeepItColors.TextMuted, fontSize = 12.sp) } }

/**
 * This note's content as the editor would send it once loaded: text trimmed, blank as null, the
 * checklist's blank rows dropped and the rest numbered in stored order — what `persist` builds from
 * the fields, so that comparing the two shows only what was edited.
 */
private fun NoteDto.asSaved() = UpdateNoteDto(
    type = type,
    title = title.orEmpty().trim().ifBlank { null },
    body = body.orEmpty().trim().ifBlank { null },
    color = color,
    background = background,
    checklistItems = checklistItems.asSavedRows(),
)

/** Checklist rows as the editor would send them: in stored order, as [rowsToSave] leaves them. */
private fun List<ChecklistItemDto>.asSavedRows() = sortedBy { it.order }.rowsToSave()

/**
 * The line under the editor's title: "Edited Oct 22", then, on a shared note, the people on it as
 * faces and in words — "Shared with ben@x" for the owner, "Shared by anna@x — view only" for a
 * collaborator, the card's own [sharedLabel]. Edits move it on as they sync, since [note] is the
 * live copy. A note shared by a server too old to list its people just says "Shared".
 */
@Composable
private fun NoteMetaLine(
    note: NoteDto,
    pictures: org.hyperstarit.keepitapp.data.offline.CollaboratorPictures,
    ring: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val edited = runCatching {
        editedLabel(
            java.time.Instant.parse(org.hyperstarit.keepitapp.data.ensureUtc(note.updatedAtUtc))
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate(),
        )
    }.getOrNull()
    val shared = when {
        note.collaborators.isNotEmpty() || !note.isOwner -> sharedLabel(note)
        note.isShared -> "Shared"
        else -> null
    }
    if (edited == null && shared == null) return

    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        if (edited != null) {
            Text(edited, color = KeepItColors.TextMuted, fontSize = 14.sp, maxLines = 1)
        }
        if (edited != null && shared != null) {
            Text("  ·  ", color = KeepItColors.TextFaint, fontSize = 14.sp)
        }
        if (shared != null) {
            if (note.collaborators.isNotEmpty()) {
                CollaboratorFaces(note = note, pictures = pictures, ring = ring)
                Spacer(Modifier.width(6.dp))
            }
            // The faces already say it to TalkBack; the words are for the eye.
            Text(
                text = shared,
                color = KeepItColors.TextMuted,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(
                        if (note.collaborators.isNotEmpty()) {
                            Modifier.clearAndSetSemantics { }
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}
