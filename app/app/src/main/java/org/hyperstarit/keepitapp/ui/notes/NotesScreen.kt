package org.hyperstarit.keepitapp.ui.notes

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridItemScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SyncProblem as SyncProblemIcon
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete as DeleteOutline
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star as StarOutline
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.launch
import org.hyperstarit.keepitapp.AppContainer
import org.hyperstarit.keepitapp.data.ListDto
import org.hyperstarit.keepitapp.data.NoteDto
import org.hyperstarit.keepitapp.data.NoteOrders
import org.hyperstarit.keepitapp.data.NoteStateDto
import org.hyperstarit.keepitapp.data.NotesFilter
import org.hyperstarit.keepitapp.data.NotesLayout
import org.hyperstarit.keepitapp.data.NotesView
import org.hyperstarit.keepitapp.data.ServerFeatures
import org.hyperstarit.keepitapp.data.ServerVersions
import org.hyperstarit.keepitapp.data.SessionState
import org.hyperstarit.keepitapp.data.UserDto
import org.hyperstarit.keepitapp.data.shareSubject
import org.hyperstarit.keepitapp.data.shareText
import org.hyperstarit.keepitapp.data.offline.SyncProblem
import org.hyperstarit.keepitapp.data.offline.SyncStatus
import org.hyperstarit.keepitapp.data.offline.followsNoteOrder
import org.hyperstarit.keepitapp.data.offline.membershipOf
import org.hyperstarit.keepitapp.ui.auth.UnsyncedSignOutDialog
import org.hyperstarit.keepitapp.ui.markdown.HighlightMarks
import org.hyperstarit.keepitapp.ui.settings.ProfilePicture
import org.hyperstarit.keepitapp.ui.theme.KeepItColors
import org.hyperstarit.keepitapp.ui.theme.NoteCardShape
import org.hyperstarit.keepitapp.ui.theme.accentButtonColors
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyStaggeredGridState

/**
 * The phone twin of the web HomePage: a drawer with Notes/Archive/Trash + the user's lists (with
 * counts), a topbar with search, and a single-column note list split into Pinned/Others in the
 * active view. Realtime keeps it live; pull-to-refresh (and the topbar refresh action) is a
 * manual resync. The drawer ends in the signed-in account and Sign out, pinned below its
 * scrolling nav.
 *
 * In standalone mode there is nothing to sync with or sign out of: refresh, sign-out, the sync
 * strip and the server inbox all go, and the drawer says where the notes live.
 *
 * Long-pressing a card starts a multi-select, Android's usual way: taps then select, the top bar
 * becomes the selection's actions (pin, color, lists, trash, archive; restore or delete forever in
 * the trash), and Back or the close button ends it. Every action ends it too, and the ones that
 * move notes out of sight offer an Undo. All of it goes through the repository as the single-note
 * ops would, so it works offline and in standalone mode alike.
 *
 * A note trashed from its editor comes back here as [trashedNote], to be offered an Undo on the
 * list it left; [onTrashedNoteShown] takes it back, so the offer is made once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(
    container: AppContainer,
    onOpenNote: (String) -> Unit,
    onCompose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotifications: () -> Unit,
    trashedNote: String? = null,
    onTrashedNoteShown: () -> Unit = {},
) {
    val repo = container.notesRepo
    val scope = rememberCoroutineScope()
    // One player for the whole list: scrolling a card away must not cut off the recording it is
    // playing, and two cards must never talk over each other. See CardAudioPlayer.
    val cardAudio = remember { CardAudioPlayer(scope) }
    DisposableEffect(Unit) { onDispose { cardAudio.release() } }

    val notes by repo.notes.collectAsState()
    // Every note, not just the current view's: whether any reminder is pending (see NotificationsOffBanner).
    val allNotes by repo.allNotes.collectAsState()
    val lists by repo.lists.collectAsState()
    val filter by repo.filter.collectAsState()
    val loading by repo.loading.collectAsState()
    val isOnline by container.connectivity.isOnline.collectAsState()
    val syncProblem by container.connectivity.problem.collectAsState()
    val pending by container.pendingChanges.collectAsState()
    val syncStatus by container.syncEngine.status.collectAsState()
    val standalone by container.appMode.standalone.collectAsState()
    val pendingMedia by repo.pendingMediaByNote.collectAsState()
    val notesLayout by container.appearance.notesLayout.collectAsState()
    val noteOrder by repo.noteOrder.collectAsState()
    val serverVersion by container.serverFeatures.version.collectAsState()
    // The custom order is this device's own in standalone mode; with a server it needs 1.7, and
    // stays out of sight while the server's version is unknown (never synced with it yet).
    val orderSupported: Boolean? = if (standalone) true else ServerVersions.atLeast(serverVersion, ServerFeatures.NOTE_ORDER)
    var orderSheetOpen by remember { mutableStateOf(false) }
    // While a note is being dragged: the grid's notes in the order the drag has made so far, and
    // the note being dragged. Null otherwise, when the grid shows the repository's order.
    var arranged by remember { mutableStateOf<List<NoteDto>?>(null) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    val session by container.session.state.collectAsState()
    val profilePicture by container.profileImage.file.collectAsState()
    val unread by container.notificationsWatcher.unread.collectAsState()
    // Set once Sign out is tapped, so a second tap can't start a second sign-out.
    var signingOut by remember { mutableStateOf(false) }
    // Changes still queued make Sign out ask first: it tries one last sync, then wipes the queue
    // whether or not that got through.
    var confirmSignOut by remember { mutableStateOf(false) }
    fun signOut() {
        if (signingOut) return
        signingOut = true
        scope.launch { container.session.logout() }
    }

    var search by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    // Changes that permanently failed to sync (e.g. the note was deleted elsewhere) surface once.
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        container.syncEngine.syncErrors.collect { snackbarHostState.showSnackbar(it) }
    }
    val storeProblem by container.storeProblem.collectAsState()
    LaunchedEffect(storeProblem) {
        val message = storeProblem ?: return@LaunchedEffect
        // Until it is dismissed: it is said once, and someone has to act on it.
        snackbarHostState.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Indefinite)
        container.storeProblem.value = null
    }
    // A change the server fails on every time, while the question whether to go on without it is up.
    var skipTarget by remember { mutableStateOf<SyncProblem.StuckChange?>(null) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(trashedNote) {
        val id = trashedNote ?: return@LaunchedEffect
        // In the screen's scope, not this effect's: taking the note back changes the key, which
        // would cancel the offer while it is still showing.
        scope.launch {
            // Under the id it goes by by then: a note made offline gets the server's when it syncs.
            if (snackbarHostState.offerUndo("Note moved to trash", accessibility)) {
                repo.setState(repo.resolve(id), NoteStateDto(isTrashed = false))
            }
        }
        onTrashedNoteShown()
    }

    // List management — offline-first like notes; a change the server later refuses surfaces
    // through syncErrors above. The dialog being shown, if any.
    var newListOpen by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<ListDto?>(null) }
    var deleteTarget by remember { mutableStateOf<ListDto?>(null) }
    // "Delete all" in the trash: the notes it was pressed for, while the confirmation is up.
    var emptyTrashTarget by remember { mutableStateOf<List<NoteDto>?>(null) }

    // Multi-select: the selected notes' ids, saved so a rotation keeps the selection. The sheets
    // act on it live; [selectionEdited] records whether one changed anything, since closing a
    // sheet that did ends the selection and closing one that didn't leaves it be.
    val context = LocalContext.current
    var selectedIds by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf(emptySet<String>()) }
    var colorSheetOpen by remember { mutableStateOf(false) }
    var listsSheetOpen by remember { mutableStateOf(false) }
    // The name typed into the lists sheet when "Create" was tapped; null while no new list is asked for.
    var newListForSelection by remember { mutableStateOf<String?>(null) }
    var selectionEdited by remember { mutableStateOf(false) }
    // "Delete forever" on a selection in the trash, while its confirmation is up.
    var purgeTarget by remember { mutableStateOf<List<NoteDto>?>(null) }

    fun applyFilter(newFilter: NotesFilter) {
        scope.launch {
            repo.setFilter(newFilter)
            drawerState.close()
        }
    }

    val q = search.trim().lowercase()
    val visible = if (q.isEmpty()) notes else notes.filter { it.matchesSearch(q) }
    val showSections = filter.view == NotesView.ACTIVE && q.isEmpty()
    // Dragging arranges the custom order, so only where the grid shows it: not while searching,
    // and not in reminders or the trash, which keep orders of their own.
    val canArrange = noteOrder == NoteOrders.CUSTOM && followsNoteOrder(filter.view) && q.isEmpty() && orderSupported == true
    val shown = arranged?.takeIf { canArrange } ?: visible
    val pinned = if (showSections) shown.filter { it.isPinned } else emptyList()
    val others = if (showSections) shown.filter { !it.isPinned } else shown
    // Where both groups have a label, dragging a note across the line pins or unpins it. While one
    // is dragged and the group it could join is empty, strips stand in for that group: true for
    // "drop here to pin", false for "drop here to unpin", null for none.
    val dragged = draggingId?.let { id -> shown.firstOrNull { it.id == id } }
    val dropZone: Boolean? = when {
        !showSections || dragged == null -> null
        !dragged.isPinned && pinned.isEmpty() -> true
        dragged.isPinned && others.isEmpty() -> false
        else -> null
    }

    val selectedNotes = visible.filter { it.id in selectedIds }
    val selecting = selectedNotes.isNotEmpty()
    // A selected note can leave the list under the selection (trashed on another device, or
    // searched out of view), and one created offline changes id when it syncs. The selection keeps
    // to what is on screen, under the ids the notes go by now.
    val visibleIds = visible.mapTo(HashSet()) { it.id }
    LaunchedEffect(visibleIds) {
        val kept = selectedIds.mapTo(HashSet(), repo::resolve).filterTo(HashSet()) { it in visibleIds }
        if (kept != selectedIds) selectedIds = kept
    }

    fun toggleSelected(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun clearSelection() {
        selectedIds = emptySet()
    }

    // Back leaves the selection before it leaves the screen.
    BackHandler(enabled = selecting) { clearSelection() }

    /**
     * Applies [state] to the notes in [changed] and ends the selection. With a [message], a
     * snackbar offers to put back [undo] — on exactly those notes, not the ones that were already
     * that way.
     */
    fun changeSelection(changed: List<String>, state: NoteStateDto, message: String? = null, undo: NoteStateDto? = null) {
        clearSelection()
        if (changed.isEmpty()) return
        scope.launch {
            repo.setStateOf(changed, state)
            if (message == null || undo == null) return@launch
            if (snackbarHostState.offerUndo(message, accessibility)) repo.setStateOf(changed, undo)
        }
    }

    fun endSheet() {
        if (selectionEdited) clearSelection()
        selectionEdited = false
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // A swipe from the edge mid-selection would change the view out from under it.
        gesturesEnabled = !selecting,
        drawerContent = {
            // Given the drawer state, the sheet handles Back itself: an open drawer closes (following
            // a predictive back gesture) instead of Back falling through and finishing the activity.
            ModalDrawerSheet(drawerState = drawerState, drawerContainerColor = KeepItColors.Surface) {
                // The nav scrolls on its own so a long run of lists never pushes the account
                // footer off the bottom of the sheet.
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(
                        text = "keepIT",
                        color = KeepItColors.AccentInk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 22.sp,
                        modifier = Modifier.padding(
                            start = 24.dp,
                            end = 24.dp,
                            top = 20.dp,
                            bottom = if (standalone) 2.dp else 20.dp,
                        ),
                    )
                    if (standalone) {
                        Text(
                            text = "Standalone — notes stay on this device",
                            color = KeepItColors.TextFaint,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                        )
                    }
                    NavigationDrawerItem(
                        icon = { DrawerIcon(Icons.Outlined.StickyNote2) },
                        label = { Text("Notes") },
                        selected = filter.view == NotesView.ACTIVE && filter.listIds.isEmpty(),
                        onClick = { applyFilter(NotesFilter(NotesView.ACTIVE)) },
                    )
                    NavigationDrawerItem(
                        icon = { DrawerIcon(Icons.Outlined.Alarm) },
                        label = { Text("Reminders") },
                        selected = filter.view == NotesView.REMINDERS,
                        onClick = { applyFilter(NotesFilter(NotesView.REMINDERS)) },
                    )
                    NavigationDrawerItem(
                        icon = { DrawerIcon(Icons.Outlined.Archive) },
                        label = { Text("Archive") },
                        selected = filter.view == NotesView.ARCHIVED,
                        onClick = { applyFilter(NotesFilter(NotesView.ARCHIVED)) },
                    )
                    NavigationDrawerItem(
                        icon = { DrawerIcon(Icons.Outlined.DeleteOutline) },
                        label = { Text("Trash") },
                        selected = filter.view == NotesView.TRASHED,
                        onClick = { applyFilter(NotesFilter(NotesView.TRASHED)) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = KeepItColors.BorderSubtle,
                    )
                    Text(
                        text = "LISTS",
                        color = KeepItColors.TextFaint,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                    lists.forEach { list ->
                        val selected = filter.view == NotesView.ACTIVE && list.id in filter.listIds
                        var listMenuOpen by remember(list.id) { mutableStateOf(false) }
                        NavigationDrawerItem(
                            icon = { ListGlyph(list.icon) },
                            label = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(list.name, modifier = Modifier.weight(1f))
                                    Text("${list.noteCount}", color = KeepItColors.TextFaint)
                                }
                            },
                            badge = {
                                Box {
                                    IconButton(onClick = { listMenuOpen = true }) {
                                        Icon(
                                            Icons.Filled.MoreVert,
                                            contentDescription = "List options",
                                            tint = KeepItColors.TextFaint,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = listMenuOpen,
                                        onDismissRequest = { listMenuOpen = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Edit") },
                                            onClick = { listMenuOpen = false; editTarget = list },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete") },
                                            onClick = { listMenuOpen = false; deleteTarget = list },
                                        )
                                    }
                                }
                            },
                            selected = selected,
                            onClick = {
                                val ids = if (selected) filter.listIds - list.id else filter.listIds + list.id
                                applyFilter(NotesFilter(NotesView.ACTIVE, ids))
                            },
                        )
                    }
                    NavigationDrawerItem(
                        icon = { DrawerIcon(Icons.Filled.Add) },
                        label = { Text("New list", color = KeepItColors.TextMuted) },
                        selected = false,
                        onClick = { newListOpen = true },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = KeepItColors.BorderSubtle,
                    )
                    // The inbox is the server's (share invites, server-fired reminders); standalone
                    // reminders post straight to the system tray instead.
                    if (!standalone) {
                        NavigationDrawerItem(
                            icon = { DrawerIcon(Icons.Outlined.Notifications) },
                            label = { Text("Notifications") },
                            badge = { if (unread > 0) UnreadBadge(unread) },
                            selected = false,
                            onClick = {
                                scope.launch { drawerState.close() }
                                onOpenNotifications()
                            },
                        )
                    }
                }
                val openSettings: () -> Unit = {
                    scope.launch { drawerState.close() }
                    onOpenSettings()
                }
                // Standalone has no account to leave: its "sign out" erases the device, and that
                // lives behind a confirmation in Settings instead. With no account line to carry the
                // gear, Settings is a row of its own, pinned below the scrolling nav all the same.
                if (standalone) {
                    HorizontalDivider(color = KeepItColors.BorderSubtle)
                    NavigationDrawerItem(
                        icon = { DrawerIcon(Icons.Outlined.Settings) },
                        label = { Text("Settings") },
                        selected = false,
                        onClick = openSettings,
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .padding(top = 8.dp, bottom = 12.dp),
                    )
                } else {
                    DrawerAccountFooter(
                        user = (session as? SessionState.SignedIn)?.user,
                        picture = profilePicture,
                        onOpenSettings = openSettings,
                        onSignOut = { if (pending > 0) confirmSignOut = true else signOut() },
                    )
                }
            }
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { KeepItSnackbarHost(snackbarHostState) },
            topBar = {
                Column {
                    if (selecting) SelectionTopBar(
                        notes = selectedNotes,
                        view = filter.view,
                        allSelected = selectedNotes.size == visible.size,
                        onClear = ::clearSelection,
                        onSelectAll = { selectedIds = visibleIds },
                        onPin = {
                            val pin = selectedNotes.any { !it.isPinned }
                            changeSelection(
                                selectedNotes.filter { it.isPinned != pin }.map { it.id },
                                NoteStateDto(isPinned = pin),
                            )
                        },
                        onColor = { colorSheetOpen = true },
                        onLists = { listsSheetOpen = true },
                        onShare = { shareNotes(context, selectedNotes) },
                        onArchive = {
                            val archive = selectedNotes.any { !it.isArchived }
                            val changed = selectedNotes.filter { it.isArchived != archive }.map { it.id }
                            changeSelection(
                                changed,
                                NoteStateDto(isArchived = archive),
                                message = "${notesLabel(changed.size)} ${if (archive) "archived" else "unarchived"}",
                                undo = NoteStateDto(isArchived = !archive),
                            )
                        },
                        onTrash = {
                            val changed = selectedNotes.map { it.id }
                            changeSelection(
                                changed,
                                NoteStateDto(isTrashed = true),
                                message = "${notesLabel(changed.size)} moved to trash",
                                undo = NoteStateDto(isTrashed = false),
                            )
                        },
                        onRestore = {
                            val changed = selectedNotes.map { it.id }
                            changeSelection(
                                changed,
                                NoteStateDto(isTrashed = false),
                                message = "${notesLabel(changed.size)} restored",
                                undo = NoteStateDto(isTrashed = true),
                            )
                        },
                        onDeleteForever = { purgeTarget = selectedNotes },
                    ) else TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            titleContentColor = KeepItColors.Text,
                        ),
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Filled.Menu, contentDescription = "Menu", tint = KeepItColors.TextMuted)
                            }
                        },
                        title = {
                            Text(
                                text = titleFor(filter, lists.size),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 20.sp,
                            )
                        },
                        actions = {
                            // How the notes are ordered: only where an order applies, and only once
                            // it is known whether the server can keep a custom one.
                            if (followsNoteOrder(filter.view) && orderSupported != null) {
                                val custom = noteOrder == NoteOrders.CUSTOM
                                IconButton(onClick = { orderSheetOpen = true }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = if (custom) "Sort: custom order" else "Sort: latest first",
                                        tint = if (custom) KeepItColors.AccentInk else KeepItColors.TextMuted,
                                    )
                                }
                            }
                            // Shows the layout a tap switches to, as Keep's does.
                            val grid = notesLayout == NotesLayout.Grid
                            IconButton(
                                onClick = {
                                    container.appearance.setNotesLayout(if (grid) NotesLayout.List else NotesLayout.Grid)
                                },
                            ) {
                                Icon(
                                    imageVector = if (grid) Icons.Outlined.ViewAgenda else Icons.Outlined.GridView,
                                    contentDescription = if (grid) "Show as a list" else "Show as a grid",
                                    tint = KeepItColors.TextMuted,
                                )
                            }
                            IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) search = "" }) {
                                Icon(Icons.Filled.Search, contentDescription = "Search", tint = KeepItColors.TextMuted)
                            }
                            // Standalone has nothing to refresh from.
                            if (!standalone) {
                                IconButton(onClick = { scope.launch { repo.refreshAll() } }) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = KeepItColors.TextMuted)
                                }
                                // The inbox is the server's, as in the drawer.
                                InboxBell(unread = unread, onClick = onOpenNotifications)
                            }
                        },
                    )
                    if (searchOpen) {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            placeholder = { Text("Search notes…") },
                            singleLine = true,
                            trailingIcon = {
                                if (search.isNotEmpty()) {
                                    IconButton(onClick = { search = "" }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "Clear", tint = KeepItColors.TextMuted)
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    // Standalone changes are never "waiting to sync" — they are simply saved.
                    if (!standalone) {
                        SyncStatusStrip(
                            isOnline = isOnline,
                            problem = syncProblem,
                            pending = pending,
                            syncStatus = syncStatus,
                            onSkip = { skipTarget = it },
                        )
                    }
                    NotificationsOffBanner(notes = allNotes)
                }
            },
            floatingActionButton = {
                AnimatedVisibility(visible = !selecting, enter = scaleIn(), exit = scaleOut()) {
                    FloatingActionButton(
                        onClick = onCompose,
                        containerColor = KeepItColors.Accent,
                        contentColor = androidx.compose.ui.graphics.Color.Black,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "New note")
                    }
                }
            },
        ) { padding ->
            // A tap opens a note, or while selecting picks it; a long press starts the selection. In
            // the custom order the drag handle around the card owns the long press instead.
            val card: @Composable (NoteDto) -> Unit = { note ->
                NoteCard(
                    note = note,
                    repo = repo,
                    audio = cardAudio,
                    pendingMedia = pendingMedia[note.id].orEmpty(),
                    selected = note.id in selectedIds,
                    selecting = selecting,
                    lists = lists,
                    // A list chip shows that list alone, as picking it in the drawer does.
                    onOpenList = { listId -> applyFilter(NotesFilter(NotesView.ACTIVE, setOf(listId))) },
                    onClick = { if (selecting) toggleSelected(note.id) else onOpenNote(note.id) },
                    onLongClick = if (canArrange) null else ({ toggleSelected(note.id) }),
                )
            }

            val gridState = rememberLazyStaggeredGridState()
            // Swaps two notes while one is dragged over the other. Where the groups have labels,
            // the dragged note takes the group of the one it passes (or of the empty group's strip),
            // so it shows pinned or unpinned while still in the hand. Elsewhere (the archive) a
            // pinned note and an unpinned one never trade places, as the sort would put them back.
            val reorderState = rememberReorderableLazyStaggeredGridState(gridState) { from, to ->
                val list = arranged ?: return@rememberReorderableLazyStaggeredGridState
                val a = list.indexOfFirst { it.id == noteIdOfKey(from.key) }
                if (a < 0) return@rememberReorderableLazyStaggeredGridState
                val zonePinned = dropZoneOfKey(to.key)
                if (zonePinned != null) {
                    arranged = list.toMutableList().apply { add(0, removeAt(a).copy(isPinned = zonePinned)) }
                    return@rememberReorderableLazyStaggeredGridState
                }
                val b = list.indexOfFirst { it.id == noteIdOfKey(to.key) }
                if (b < 0) return@rememberReorderableLazyStaggeredGridState
                val pin = list[b].isPinned
                if (list[a].isPinned != pin && !showSections) return@rememberReorderableLazyStaggeredGridState
                arranged = list.toMutableList().apply { add(b, removeAt(a).copy(isPinned = pin)) }
            }
            // A strip for each column: Reorderable moves a note onto an item once the note covers
            // that item's centre, which one strip across the whole grid would put between columns.
            val lanes by remember { derivedStateOf { (gridState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.lane } ?: 0) + 1 } }
            // The strips appear above the notes as a drag starts; at the top of the grid, show it
            // rather than keep the first note in place, which would leave them just out of view.
            LaunchedEffect(dropZone) {
                if (dropZone == true && gridState.firstVisibleItemIndex <= 1) gridState.scrollToItem(0)
            }

            /**
             * The drag ended: sends the move if the note changed places, pinning or unpinning it
             * first if it changed groups. One that didn't move was a long press, which selects, as
             * it does in the other orders.
             */
            fun finishArranging() {
                val id = draggingId
                val list = arranged
                draggingId = null
                if (id == null || list == null) {
                    arranged = null
                    return
                }
                // Gone already if a sync took it away mid-drag (deleted on another device).
                val moved = list.firstOrNull { it.id == id } ?: run {
                    arranged = null
                    return
                }
                val crossed = visible.firstOrNull { it.id == id }?.let { it.isPinned != moved.isPinned } == true
                val group = list.filter { it.isPinned == moved.isPinned }
                val before = visible.filter { it.isPinned == moved.isPinned }.map { it.id }
                if (!crossed && group.map { it.id } == before) {
                    arranged = null
                    toggleSelected(id)
                    return
                }
                val at = group.indexOfFirst { it.id == id }
                scope.launch {
                    if (crossed) repo.setState(id, NoteStateDto(isPinned = moved.isPinned))
                    repo.moveNote(id, afterId = group.getOrNull(at - 1)?.id, beforeId = group.getOrNull(at + 1)?.id)
                    // The cache has the new order now, so the grid can go back to reading it.
                    arranged = null
                }
            }

            /**
             * A note in the grid: in the custom order one that can be picked up and dragged, with
             * "Move earlier" and "Move later" for TalkBack, which can't drag, and past the line
             * between the groups "Move to pinned" (the first of the others) and "Move to others"
             * (the last of the pinned).
             */
            val gridCard: @Composable LazyStaggeredGridItemScope.(NoteDto, String) -> Unit = { note, key ->
                if (!canArrange) {
                    card(note)
                } else {
                    ReorderableItem(reorderState, key = key) { dragging ->
                        val group = shown.filter { it.isPinned == note.isPinned }
                        val at = group.indexOfFirst { it.id == note.id }
                        val lift by animateFloatAsState(if (dragging) 1.04f else 1f, label = "lift")
                        Box(
                            modifier = Modifier
                                .longPressDraggableHandle(
                                    onDragStarted = {
                                        draggingId = note.id
                                        arranged = visible
                                    },
                                    onDragStopped = { finishArranging() },
                                )
                                .graphicsLayer {
                                    scaleX = lift
                                    scaleY = lift
                                    shadowElevation = if (dragging) 16.dp.toPx() else 0f
                                    shape = NoteCardShape
                                }
                                .semantics {
                                    customActions = listOfNotNull(
                                        group.getOrNull(at - 1)?.let { prev ->
                                            CustomAccessibilityAction("Move earlier") {
                                                scope.launch { repo.moveNote(note.id, group.getOrNull(at - 2)?.id, prev.id) }
                                                true
                                            }
                                        },
                                        group.getOrNull(at + 1)?.let { next ->
                                            CustomAccessibilityAction("Move later") {
                                                scope.launch { repo.moveNote(note.id, next.id, group.getOrNull(at + 2)?.id) }
                                                true
                                            }
                                        },
                                        if (showSections && !note.isPinned && at == 0) {
                                            CustomAccessibilityAction("Move to pinned") {
                                                scope.launch {
                                                    repo.setState(note.id, NoteStateDto(isPinned = true))
                                                    repo.moveNote(note.id, afterId = pinned.lastOrNull()?.id, beforeId = null)
                                                }
                                                true
                                            }
                                        } else null,
                                        if (showSections && note.isPinned && at == group.lastIndex) {
                                            CustomAccessibilityAction("Move to others") {
                                                scope.launch {
                                                    repo.setState(note.id, NoteStateDto(isPinned = false))
                                                    repo.moveNote(note.id, afterId = null, beforeId = others.firstOrNull()?.id)
                                                }
                                                true
                                            }
                                        } else null,
                                    )
                                },
                        ) {
                            card(note)
                        }
                    }
                }
            }
            val content: @Composable BoxScope.() -> Unit = {
                when {
                    (loading || syncStatus == SyncStatus.SYNCING) && notes.isEmpty() -> CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = KeepItColors.AccentInk,
                    )

                    // Empty states get a scrollable box so the pull gesture still works.
                    visible.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = when {
                                q.isNotEmpty() -> "No notes match your search."
                                !standalone && !isOnline && notes.isEmpty() ->
                                    syncProblem?.let { "${it.message}. Your notes appear once the app can sync." }
                                        ?: "You're offline — your notes appear once you've connected."
                                else -> emptyCopy(filter.view)
                            },
                            color = KeepItColors.TextMuted,
                            modifier = Modifier.padding(32.dp),
                        )
                    }

                    // The grid is two columns on a phone, as the web's masonry grid; a wider screen
                    // fits more. Staggered, so each card keeps its own height and a short one never
                    // leaves a hole beside a tall one. The list is the same grid with one column.
                    // The labels and "Delete all" span the full width.
                    else -> LazyVerticalStaggeredGrid(
                        state = gridState,
                        columns = if (notesLayout == NotesLayout.Grid) {
                            StaggeredGridCells.Adaptive(minSize = 160.dp)
                        } else {
                            StaggeredGridCells.Fixed(1)
                        },
                        verticalItemSpacing = 12.dp,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp,
                        ),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (dropZone == true) {
                            items(lanes, key = { "$DROP_TO_PIN$it" }) { lane ->
                                ReorderableItem(reorderState, key = "$DROP_TO_PIN$lane") { DropStrip("Drop here to pin") }
                            }
                        }
                        // One key per note whichever group it is in, so a note dragged across the
                        // line stays the one being dragged.
                        if (pinned.isNotEmpty()) {
                            item(key = "label-pinned", span = StaggeredGridItemSpan.FullLine) {
                                SectionLabel("PINNED", pinned.size)
                            }
                            items(pinned, key = { it.id }) { note -> gridCard(note, note.id) }
                            item(key = "label-others", span = StaggeredGridItemSpan.FullLine) {
                                SectionLabel("OTHERS", others.size)
                            }
                        }
                        items(others, key = { it.id }) { note -> gridCard(note, note.id) }
                        if (dropZone == false) {
                            items(lanes, key = { "$DROP_TO_UNPIN$it" }) { lane ->
                                ReorderableItem(reorderState, key = "$DROP_TO_UNPIN$lane") { DropStrip("Drop here to unpin") }
                            }
                        }
                        // Below the last note, as on the web, rather than in the top bar: that is
                        // full already, and emptying the trash is rare enough to earn a scroll.
                        // Hidden while searching, where "all" would be ambiguous, and while
                        // selecting, where the bar already offers to delete what is chosen.
                        if (filter.view == NotesView.TRASHED && q.isEmpty() && !selecting) {
                            item(key = "delete-all", span = StaggeredGridItemSpan.FullLine) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OutlinedButton(onClick = { emptyTrashTarget = visible }) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("Delete all", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (standalone) {
                // Nothing to pull from.
                Box(modifier = Modifier.padding(padding).fillMaxSize(), content = content)
            } else {
                val pullState = rememberPullToRefreshState()
                var refreshing by remember { mutableStateOf(false) }
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        scope.launch {
                            refreshing = true
                            repo.refreshAll()
                            refreshing = false
                        }
                    },
                    state = pullState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullState,
                            isRefreshing = refreshing,
                            modifier = Modifier.align(Alignment.TopCenter),
                            color = KeepItColors.AccentInk,
                        )
                    },
                    modifier = Modifier.padding(padding).fillMaxSize(),
                    content = content,
                )
            }
        }
    }

    if (orderSheetOpen) {
        NoteOrderSheet(
            order = noteOrder,
            standalone = standalone,
            customSupported = orderSupported == true,
            onPick = { order ->
                orderSheetOpen = false
                scope.launch { repo.setNoteOrder(order) }
            },
            onDismiss = { orderSheetOpen = false },
        )
    }

    // ---- list management dialogs (create / edit / delete-confirm) ----

    if (newListOpen) {
        NewListDialog(
            onCreate = { name, icon ->
                newListOpen = false
                scope.launch { repo.createList(name, icon = icon) }
            },
            onDismiss = { newListOpen = false },
        )
    }

    editTarget?.let { target ->
        ListDialog(
            title = "Edit list",
            confirmLabel = "Save",
            initialName = target.name,
            initialIcon = target.icon,
            onConfirm = { name, icon ->
                editTarget = null
                // Only what changed is queued; "" is how the server is told to remove an icon.
                scope.launch {
                    repo.editList(
                        target.id,
                        name = name.takeIf { it != target.name },
                        icon = if (icon == target.icon) null else icon ?: "",
                    )
                }
            },
            onDismiss = { editTarget = null },
        )
    }

    skipTarget?.let { stuck ->
        SkipStuckDialog(
            problem = stuck,
            onDismiss = { skipTarget = null },
            onSkip = {
                skipTarget = null
                scope.launch { container.syncEngine.skipStuck(stuck) }
            },
        )
    }

    emptyTrashTarget?.let { target ->
        DeleteForeverDialog(
            notes = target,
            everything = true,
            onConfirm = {
                emptyTrashTarget = null
                scope.launch { repo.emptyTrash(target.map { it.id }) }
            },
            onDismiss = { emptyTrashTarget = null },
        )
    }

    // ---- multi-select: delete-forever confirmation, color and list sheets ----

    purgeTarget?.let { target ->
        DeleteForeverDialog(
            notes = target,
            everything = false,
            onConfirm = {
                purgeTarget = null
                clearSelection()
                // The same op as "Delete all": the user's own notes are deleted, and they leave
                // the ones shared with them, which a plain delete would be refused.
                scope.launch { repo.emptyTrash(target.map { it.id }) }
            },
            onDismiss = { purgeTarget = null },
        )
    }

    if (colorSheetOpen && selecting) {
        // A color is the note's content, so a view-only note keeps its own.
        val editable = selectedNotes.filter { it.canEdit }
        val colors = editable.map { it.color }.distinct()
        val viewOnly = selectedNotes.size - editable.size
        NoteColorSheet(
            selected = colors.singleOrNull(),
            mixed = colors.size > 1,
            footnote = when (viewOnly) {
                0 -> null
                1 -> "One of these notes is view-only and keeps its color."
                else -> "$viewOnly of these notes are view-only and keep their color."
            },
            onPick = { color ->
                selectionEdited = true
                val ids = selectedIds
                scope.launch { repo.recolor(ids, color) }
            },
            onDismiss = {
                colorSheetOpen = false
                endSheet()
            },
        )
    }

    if (listsSheetOpen && selecting) {
        ListsSheet(
            lists = lists,
            membership = { listId -> membershipOf(selectedNotes, listId) },
            onToggle = { listId, member ->
                selectionEdited = true
                val ids = selectedIds
                scope.launch { repo.setListMembership(ids, listId, member) }
            },
            onNewList = { name -> newListForSelection = name },
            onDismiss = {
                listsSheetOpen = false
                endSheet()
            },
        )
    }

    newListForSelection?.let { initialName ->
        NewListDialog(
            initialName = initialName,
            onCreate = { name, icon ->
                newListForSelection = null
                selectionEdited = true
                val ids = selectedIds
                // Filed under the list's temp id; the outbox replays its create first.
                scope.launch { repo.setListMembership(ids, repo.createList(name, icon = icon), member = true) }
            },
            onDismiss = { newListForSelection = null },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = KeepItColors.Surface,
            title = { Text("Delete \"${target.name}\"?") },
            text = {
                Text(
                    "The list goes away; the notes filed in it are kept.",
                    color = KeepItColors.TextMuted,
                )
            },
            confirmButton = {
                Button(colors = accentButtonColors(), onClick = {
                    deleteTarget = null
                    scope.launch { repo.deleteList(target.id) }
                }) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel", color = KeepItColors.TextMuted)
                }
            },
        )
    }

    if (confirmSignOut) {
        UnsyncedSignOutDialog(
            pending = pending,
            onConfirm = {
                confirmSignOut = false
                signOut()
            },
            onDismiss = { confirmSignOut = false },
        )
    }
}

/**
 * Confirms deleting trashed notes for good: [everything] in the trash ("Delete all"), or the ones
 * selected there. Notes shared with the user can't be deleted by them, only left, so the copy says
 * what happens to those.
 */
@Composable
private fun DeleteForeverDialog(
    notes: List<NoteDto>,
    everything: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sharedWithMe = notes.count { !it.isOwner }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KeepItColors.Surface,
        title = {
            Text(
                when {
                    notes.size == 1 -> "Delete the note forever?"
                    everything -> "Delete all ${notes.size} notes forever?"
                    else -> "Delete ${notes.size} notes forever?"
                },
            )
        },
        text = {
            Text(
                text = "This can't be undone." + if (sharedWithMe == 0) "" else
                    " Notes others shared with you are only removed from your notes. Their owners keep them.",
                color = KeepItColors.TextMuted,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) {
                Text(if (everything) "Delete all" else "Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = KeepItColors.TextMuted)
            }
        },
    )
}

/**
 * The top bar while notes are selected — Android's contextual action bar: a way out, how many, and
 * what can be done to all of them at once. In the trash that is restore and delete forever.
 * Elsewhere pin, color, lists and trash sit in the bar and archive in its menu, the rarest of them
 * on a phone-width bar. Pin and archive go Keep's way: if any selected note isn't pinned, the
 * action pins them all, and only when every one is pinned does it unpin.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    notes: List<NoteDto>,
    view: NotesView,
    allSelected: Boolean,
    onClear: () -> Unit,
    onSelectAll: () -> Unit,
    onPin: () -> Unit,
    onColor: () -> Unit,
    onLists: () -> Unit,
    onShare: () -> Unit,
    onArchive: () -> Unit,
    onTrash: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = KeepItColors.Elevated,
            titleContentColor = KeepItColors.Text,
        ),
        navigationIcon = {
            IconButton(onClick = onClear) {
                Icon(Icons.Filled.Close, contentDescription = "Clear selection", tint = KeepItColors.TextMuted)
            }
        },
        title = {
            Text(text = "${notes.size}", fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
        },
        actions = {
            if (view == NotesView.TRASHED) {
                IconButton(onClick = onRestore) {
                    Icon(Icons.Filled.RestoreFromTrash, contentDescription = "Restore", tint = KeepItColors.TextMuted)
                }
                IconButton(onClick = onDeleteForever) {
                    Icon(Icons.Filled.DeleteForever, contentDescription = "Delete forever", tint = KeepItColors.TextMuted)
                }
            } else {
                val unpin = notes.all { it.isPinned }
                IconButton(onClick = onPin) {
                    Icon(
                        imageVector = if (unpin) Icons.Filled.Star else Icons.Outlined.StarOutline,
                        contentDescription = if (unpin) "Unpin" else "Pin",
                        tint = if (unpin) KeepItColors.AccentInk else KeepItColors.TextMuted,
                    )
                }
                // Disabled rather than hidden when every selected note is view-only: the bar keeps
                // its shape, and a color is the one action here a viewer can't take.
                IconButton(onClick = onColor, enabled = notes.any { it.canEdit }) {
                    Icon(
                        Icons.Filled.Palette,
                        contentDescription = "Background color",
                        tint = if (notes.any { it.canEdit }) KeepItColors.TextMuted else KeepItColors.TextFaint,
                    )
                }
                IconButton(onClick = onLists) {
                    Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = "Lists", tint = KeepItColors.TextMuted)
                }
                // Disabled when every selected note is empty: there would be nothing to send.
                val shareable = shareText(notes).isNotBlank()
                IconButton(onClick = onShare, enabled = shareable) {
                    Icon(
                        Icons.Filled.Share,
                        contentDescription = "Share",
                        tint = if (shareable) KeepItColors.TextMuted else KeepItColors.TextFaint,
                    )
                }
                IconButton(onClick = onTrash) {
                    Icon(Icons.Filled.Delete, contentDescription = "Move to trash", tint = KeepItColors.TextMuted)
                }
            }
            val archive = view != NotesView.TRASHED
            if (archive || !allSelected) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = KeepItColors.TextMuted)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (archive) {
                            DropdownMenuItem(
                                text = { Text(if (notes.all { it.isArchived }) "Unarchive" else "Archive") },
                                onClick = { menuOpen = false; onArchive() },
                            )
                        }
                        if (!allSelected) {
                            DropdownMenuItem(
                                text = { Text("Select all") },
                                onClick = { menuOpen = false; onSelectAll() },
                            )
                        }
                    }
                }
            }
        },
    )
}

/**
 * Hands the selected notes' content to the OS share sheet (WhatsApp, email, …) as plain text
 * ([shareText]). Not to be confused with [ShareSheet], which shares a note with another keepIT user.
 * The selection stays, so backing out of the chooser loses nothing.
 */
private fun shareNotes(context: Context, notes: List<NoteDto>) {
    val text = shareText(notes)
    if (text.isBlank()) return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        shareSubject(notes)?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
    }
    context.startActivity(
        Intent.createChooser(send, if (notes.size == 1) "Share note" else "Share notes")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

/**
 * The top bar's way into the inbox, the web's bell: it carries the [unread] count, so a
 * notification swiped away in the tray, or never shown there with notifications off, is still
 * seen. Opening the inbox reads it (see NotificationsScreen), which clears the count.
 */
@Composable
private fun InboxBell(unread: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        BadgedBox(badge = { if (unread > 0) UnreadBadge(unread) }) {
            Icon(
                Icons.Outlined.Notifications,
                contentDescription = if (unread > 0) "Notifications, $unread unread" else "Notifications",
                tint = KeepItColors.TextMuted,
            )
        }
    }
}

/** The unread count on an accent fill, which carries black; past nine it reads "9+", as on the web. */
@Composable
private fun UnreadBadge(unread: Int) {
    Badge(containerColor = KeepItColors.Accent, contentColor = Color.Black) {
        Text(if (unread > 9) "9+" else "$unread")
    }
}

/**
 * A drawer row's leading icon: the fixed views, Notifications and "New list" carry one, so they
 * line up on the same icon column as the lists' glyphs. Untinted, so the item colours it and a
 * selected view's icon follows its label.
 */
@Composable
private fun DrawerIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
}

/**
 * The foot of the drawer, below the scrolling nav: who is signed in — the web account menu's
 * header, with the same avatar: their profile [picture], else their initial — with the Settings
 * gear at the end of that line, so Settings stays in reach however many lists scroll above it,
 * and Sign out. Sign out is inset and tinted with
 * the error colour so it reads as an action, not one more place to go. [user] is null only in
 * the moment the session is changing; the account line (and its gear) waits for it, Sign out doesn't.
 */
@Composable
private fun DrawerAccountFooter(
    user: UserDto?,
    picture: File?,
    onOpenSettings: () -> Unit,
    onSignOut: () -> Unit,
) {
    HorizontalDivider(color = KeepItColors.BorderSubtle)
    if (user != null) {
        val name = user.displayName?.takeIf { it.isNotBlank() }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            // 22dp puts the avatar's centre on the Sign out icon's (12dp inset + 16dp + 12dp).
            // The gear's 48dp touch target supplies most of the end inset.
            modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(36.dp).clip(CircleShape).background(KeepItColors.Elevated),
            ) {
                Text(
                    text = (name ?: user.email).take(1).uppercase().ifEmpty { "?" },
                    color = KeepItColors.TextMuted,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
                ProfilePicture(picture)
            }
            Column(modifier = Modifier.weight(1f).padding(start = 14.dp)) {
                Text(
                    text = name ?: "Account",
                    color = KeepItColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = user.email,
                    color = KeepItColors.TextFaint,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = KeepItColors.TextMuted)
            }
        }
    }
    val danger = MaterialTheme.colorScheme.error
    NavigationDrawerItem(
        icon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null) },
        label = { Text("Sign out", fontWeight = FontWeight.Medium) },
        selected = false,
        onClick = onSignOut,
        colors = NavigationDrawerItemDefaults.colors(
            unselectedContainerColor = danger.copy(alpha = 0.12f),
            unselectedIconColor = danger,
            unselectedTextColor = danger,
        ),
        modifier = Modifier
            .padding(NavigationDrawerItemDefaults.ItemPadding)
            .padding(top = 8.dp, bottom = 12.dp),
    )
}

/**
 * One slim line under the top bar, shown only when something is worth saying: offline (with the
 * count of changes waiting), or an active replay. Silent whenever the app is online and in sync.
 *
 * Offline while the phone has a network carries a [problem], and the line is that instead: "Can't
 * find keepit.example.com on this network" sends someone to their phone's DNS, where "Offline"
 * sent them to a server that was fine. A change that holds the others up can be skipped from here
 * ([onSkip]).
 */
@Composable
private fun SyncStatusStrip(
    isOnline: Boolean,
    problem: SyncProblem?,
    pending: Int,
    syncStatus: SyncStatus,
    onSkip: (SyncProblem.StuckChange) -> Unit,
) {
    val changes = if (pending == 1) "1 change" else "$pending changes"
    val text = when {
        syncStatus == SyncStatus.SYNCING && pending > 0 -> "Syncing $changes…"
        !isOnline && problem != null && pending > 0 -> "${problem.message} — $changes waiting"
        !isOnline && problem != null -> problem.message
        !isOnline && pending > 0 -> "Offline — $changes will sync when you're back"
        !isOnline -> "Offline — changes will sync when you're back"
        pending > 0 -> "Waiting to sync $changes"
        else -> return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(KeepItColors.Surface)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = when {
                isOnline -> Icons.Filled.CloudUpload
                problem != null -> Icons.Filled.SyncProblemIcon
                else -> Icons.Filled.CloudOff
            },
            contentDescription = null,
            tint = KeepItColors.TextFaint,
            modifier = Modifier.padding(end = 8.dp).size(14.dp),
        )
        Text(text = text, color = KeepItColors.TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
        if (problem is SyncProblem.StuckChange && !isOnline) {
            TextButton(onClick = { onSkip(problem) }) {
                Text("Skip it", color = KeepItColors.AccentInk, fontSize = 12.sp)
            }
        }
    }
}

/** Asks before going on without a change the server can't save. */
@Composable
private fun SkipStuckDialog(problem: SyncProblem.StuckChange, onDismiss: () -> Unit, onSkip: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KeepItColors.Surface,
        title = { Text("Skip this change?") },
        text = {
            Text(
                text = "The server fails on ${problem.what} every time (HTTP ${problem.code}), and your other " +
                    "changes wait behind it. Skipping gives this one up and syncs the rest. A note's text is " +
                    "saved to Documents/keepIT first, an image to Pictures/keepIT.",
                color = KeepItColors.TextMuted,
            )
        },
        confirmButton = { TextButton(onClick = onSkip) { Text("Skip", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep trying", color = KeepItColors.TextMuted) } },
    )
}

/** The note id a grid item's key stands for: a note is keyed by its id; labels and strips stand for none (no note has their key). */
private fun noteIdOfKey(key: Any): String? = key as? String

/** The key prefixes of the strips (one per column) that stand in for an empty group while a note is dragged. */
private const val DROP_TO_PIN = "drop-to-pin-"
private const val DROP_TO_UNPIN = "drop-to-unpin-"

/** Whether a grid item's key is a strip that pins (true) or unpins (false) a note dropped on it. */
private fun dropZoneOfKey(key: Any): Boolean? = when {
    key !is String -> null
    key.startsWith(DROP_TO_PIN) -> true
    key.startsWith(DROP_TO_UNPIN) -> false
    else -> null
}

/**
 * Where a dragged note can join a group that has no notes yet: a dashed outline the width of a
 * column, one in each. The note joins as soon as it covers one, as it would pass a note of that
 * group, and the strips give way to the group's label.
 */
@Composable
private fun DropStrip(text: String) {
    val outline = KeepItColors.AccentInk
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .drawBehind {
                drawRoundRect(
                    color = outline,
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())),
                    ),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = KeepItColors.TextMuted, fontSize = 14.sp)
    }
}

@Composable
private fun SectionLabel(text: String, count: Int) {
    // "PINNED  4": the count in regular weight, so the word stays the label.
    Text(
        text = androidx.compose.ui.text.buildAnnotatedString {
            append(text)
            append("  ")
            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Normal))
            append(count.toString())
            pop()
        },
        color = KeepItColors.TextFaint,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
    )
}

private fun titleFor(filter: NotesFilter, listCount: Int): String = when {
    filter.view == NotesView.ARCHIVED -> "Archive"
    filter.view == NotesView.TRASHED -> "Trash"
    filter.view == NotesView.REMINDERS -> "Reminders"
    filter.listIds.isNotEmpty() -> "Filtered"
    else -> "keepIT"
}

private fun emptyCopy(view: NotesView): String = when (view) {
    NotesView.ACTIVE -> "Notes you add appear here."
    NotesView.ARCHIVED -> "No archived notes."
    NotesView.TRASHED -> "Trash is empty."
    NotesView.REMINDERS -> "No notes with reminders."
}

/** Saves the selection across a rotation: a Bundle holds a list of strings, not a set. */
private val IdSetSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

/** "Note" or "3 notes", to start the snackbar that follows a multi-select action. */
private fun notesLabel(count: Int): String = if (count == 1) "Note" else "$count notes"

/** Client-side search over title, body, and checklist items — same rule as the web grid. */
private fun NoteDto.matchesSearch(q: String): Boolean =
    (title ?: "").lowercase().contains(q) ||
        // The text as read: "mark" should find the word, not every highlight.
        HighlightMarks.withoutTags(body ?: "").lowercase().contains(q) ||
        checklistItems.any { it.text.lowercase().contains(q) }
