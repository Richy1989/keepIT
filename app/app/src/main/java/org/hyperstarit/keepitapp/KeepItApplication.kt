package org.hyperstarit.keepitapp

import android.app.Application
import android.content.Context
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.hyperstarit.keepitapp.data.ApiClient
import org.hyperstarit.keepitapp.data.AppMode
import org.hyperstarit.keepitapp.data.Appearance
import org.hyperstarit.keepitapp.data.DocumentSaver
import org.hyperstarit.keepitapp.data.NotesRepository
import org.hyperstarit.keepitapp.data.ProfileImage
import org.hyperstarit.keepitapp.data.RealtimeClient
import org.hyperstarit.keepitapp.data.SessionRepository
import org.hyperstarit.keepitapp.data.ServerFeatures
import org.hyperstarit.keepitapp.data.SessionState
import org.hyperstarit.keepitapp.data.offline.ConnectivityMonitor
import org.hyperstarit.keepitapp.data.offline.LocalStore
import org.hyperstarit.keepitapp.data.offline.MediaStaging
import org.hyperstarit.keepitapp.data.offline.NoteTextRescue
import org.hyperstarit.keepitapp.data.offline.Outbox
import org.hyperstarit.keepitapp.data.portability.PortabilityRepository
import org.hyperstarit.keepitapp.data.offline.SyncEngine
import org.hyperstarit.keepitapp.data.offline.rescueFileName
import org.hyperstarit.keepitapp.notifications.AppNotifications
import org.hyperstarit.keepitapp.notifications.ReminderScheduler
import org.hyperstarit.keepitapp.notifications.ServerNotificationsWatcher
import org.hyperstarit.keepitapp.widget.KeepItWidget
import java.io.File

/**
 * Process-wide wiring — a hand-rolled container instead of a DI framework (deliberate for v1: a
 * handful of singletons doesn't justify Hilt). Repositories are app-scoped so their StateFlows
 * survive configuration changes; screens reach them via [appContainer].
 */
class KeepItApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Convenience accessor for composables/activities: `context.appContainer`. */
val Context.appContainer: AppContainer
    get() = (applicationContext as KeepItApplication).container

class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Server-backed or standalone; read by every path that would otherwise reach for the network. */
    val appMode = AppMode(context.applicationContext)

    /** The theme this device shows (Settings → Appearance); never synced, see [Appearance]. */
    val appearance = Appearance(context.applicationContext)

    val apiClient = ApiClient(context)
    val session = SessionRepository(apiClient, appMode)

    /** The signed-in user's profile picture, kept on disk so it shows offline too. */
    val profileImage = ProfileImage(File(context.filesDir, "offline/profile")) { userId ->
        apiClient.api.profileImage(userId)
    }

    /** What went wrong reading this phone's own data at start, for the notes screen to say once; null for nothing. */
    val storeProblem = MutableStateFlow<String?>(null)

    private val localStore = LocalStore(File(context.filesDir, "offline")) { fileName, content ->
        // Only what never reached the server is worth keeping: the rest is fetched again. In
        // standalone mode the queue is the record of everything, so there it is all of it.
        if (fileName == "outbox.json") {
            val saved = DocumentSaver.save(
                context.applicationContext,
                rescueFileName("keepIT unreadable changes", System.currentTimeMillis()).removeSuffix(".md") + ".json",
                content,
                "application/json",
            )
            storeProblem.value = "Some changes on this phone couldn't be read." +
                if (saved) " What was stored was saved to Documents/keepIT." else ""
        }
    }
    private val outbox = Outbox(localStore)
    private val mediaStaging = MediaStaging(context.applicationContext)
    val connectivity = ConnectivityMonitor(context.applicationContext)
    val notesRepo =
        NotesRepository(apiClient, context.applicationContext, localStore, outbox, appScope, mediaStaging) { appMode.isStandalone }
    /** What the connected server can do, by its version (see the class doc). */
    val serverFeatures = ServerFeatures(context.applicationContext, apiClient)

    val syncEngine = SyncEngine(
        apiClient, outbox, connectivity, appScope, notesRepo, mediaStaging,
        NoteTextRescue(context.applicationContext),
        serverFeatures,
        isStandalone = { appMode.isStandalone },
    )

    /** Export and import of the archive format, server-backed or standalone (see the class doc). */
    val portability = PortabilityRepository(
        context.applicationContext,
        apiClient,
        notesRepo,
        outbox,
        appMode,
        appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty(),
    )

    /** Serializes [bootstrap]: two activity creations in a row must not both restore the session. */
    private val bootstrapLock = Mutex()

    /** How many offline changes are still waiting to reach the server (notes screen strip). */
    val pendingChanges: StateFlow<Int> = outbox.pendingCount

    /** Local reminder alarms + native notifications, mirrored from the note cache. */
    val reminderScheduler = ReminderScheduler(context.applicationContext)

    /** Surfaces the server notification inbox (share invites …) as native notifications. */
    val notificationsWatcher = ServerNotificationsWatcher(context.applicationContext, apiClient, appScope)

    /**
     * SignalR pushes mean the server moved on — one sync replays anything queued and refetches.
     * `account` is the signed-in user (renamed on another device), which lives in the session.
     * `settings` is what the server pushes after a profile picture upload.
     */
    val realtime = RealtimeClient(apiClient, appScope) { resources ->
        if ("notes" in resources || "lists" in resources) syncEngine.kick()
        if ("notification" in resources) notificationsWatcher.kick()
        if ("account" in resources) appScope.launch { session.refreshUser() }
        if ("settings" in resources) appScope.launch { profileImage.refresh() }
    }

    init {
        AppNotifications.ensureChannels(context)
        notesRepo.syncEngine = syncEngine
        syncEngine.onUnauthorized = { session.sessionExpired() }
        connectivity.onOnline = { syncEngine.kick() }
        connectivity.start()
        realtime.onConnected = {
            // A new connection may be to a server that was just updated (an update restarts it).
            serverFeatures.invalidate()
            syncEngine.kick()
            // Anything that landed in the inbox while the socket was down was missed too, and so
            // was a rename or a new profile picture on another device. Connecting follows every
            // sign-in, so this is also where a signed-in session first fetches its picture.
            notificationsWatcher.kick()
            appScope.launch { session.refreshUser() }
            appScope.launch { profileImage.refresh() }
        }
        session.onLogout = {
            // Best-effort flush of queued changes while the session is still valid, then wipe.
            // (A no-op in standalone mode, where signing out erases the device instead.)
            syncEngine.sync()
            // Still set here: the session only leaves standalone mode after this callback.
            val erasing = appMode.isStandalone
            notesRepo.clearLocal()
            if (erasing) notesRepo.clearWidget()
            reminderScheduler.clear()
            notificationsWatcher.clear()
            profileImage.clear()
        }
        session.onAccountDeleted = {
            notesRepo.clearLocal()
            notesRepo.clearWidget()
            reminderScheduler.clear()
            notificationsWatcher.clear()
            profileImage.clear()
        }
        session.onLeavingStandalone = { notesRepo.prepareStandaloneUpload() }

        appearance.applyNightMode()
        // The widget draws in the chosen theme and at its own text size, so a new choice of either
        // re-renders it. (Under Auto it needs no help when the phone switches: the launcher picks
        // between its two palettes.)
        appScope.launch {
            combine(appearance.theme, appearance.widgetTextSize) { theme, size -> theme to size }.drop(1).collect {
                runCatching { KeepItWidget().updateAll(context.applicationContext) }
            }
        }

        // Keep the alarm snapshot in lockstep with the cache. drop(1) skips the StateFlow's initial
        // empty emission so an app start never wipes scheduled alarms before the disk cache loads.
        appScope.launch {
            notesRepo.allNotes.drop(1).collect { notes ->
                reminderScheduler.syncFrom(notes)
                // Standalone: no server marks reminders fired or advances them, so the device does
                // — after syncFrom, which has to post a due occurrence before it is moved past.
                if (appMode.isStandalone) notesRepo.settleReminders()
            }
        }
        // Cold start (e.g. after a force-stop) may owe due reminders even before any cache change.
        appScope.launch { reminderScheduler.deliverDue() }
    }

    /**
     * Brings the app up: the offline cache and outbox off disk, then the session from its refresh
     * cookie. Called when the UI composes, and safe to call again.
     *
     * Deliberately run on [appScope] rather than in the composition that asks for it. The session
     * is process-scoped state, and an activity recreation — a rotation, the system switching to
     * dark mode — used to cancel the restore half-way through and leave the app looking signed out.
     * An already-established session is left alone; an unresolved one is retried on the next open,
     * which is how a bootstrap that ran with no connectivity still comes good.
     */
    fun bootstrap() {
        appScope.launch {
            bootstrapLock.withLock {
                notesRepo.loadFromDisk()
                when (session.state.value) {
                    is SessionState.SignedIn, SessionState.Standalone -> Unit
                    else -> session.restore()
                }
            }
        }
    }

    /**
     * Standalone mode's stand-in for the refetch a server-backed app does on returning to the
     * foreground: reminders may have come due while it was away, and nothing else will move them
     * on. Delivery first, for the same reason as in the cache collector above.
     */
    fun onStandaloneResume() {
        appScope.launch {
            reminderScheduler.deliverDue()
            notesRepo.settleReminders()
        }
    }
}
