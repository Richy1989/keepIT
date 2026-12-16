package org.hyperstarit.keepitapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import org.hyperstarit.keepitapp.AppContainer
import org.hyperstarit.keepitapp.data.SessionState
import org.hyperstarit.keepitapp.ui.auth.LoginScreen
import org.hyperstarit.keepitapp.ui.notes.EditorScreen
import org.hyperstarit.keepitapp.ui.notes.NotesScreen
import org.hyperstarit.keepitapp.ui.notifications.NotificationsScreen
import org.hyperstarit.keepitapp.ui.settings.AboutSettingsScreen
import org.hyperstarit.keepitapp.ui.settings.AccountSettingsScreen
import org.hyperstarit.keepitapp.ui.settings.ChangePasswordScreen
import org.hyperstarit.keepitapp.ui.settings.TwoFactorScreen
import org.hyperstarit.keepitapp.ui.settings.DataSettingsScreen
import org.hyperstarit.keepitapp.ui.settings.DeviceSettingsScreen
import org.hyperstarit.keepitapp.ui.settings.NotificationSettingsScreen
import org.hyperstarit.keepitapp.ui.settings.SettingsRoutes
import org.hyperstarit.keepitapp.ui.settings.TextSizeSettingsScreen
import org.hyperstarit.keepitapp.ui.settings.SettingsScreen

/** A navigation target requested from outside the app (the widget, a tray notification, a share). */
sealed interface Destination {
    /** New-note composer, optionally pre-filled from text shared in via ACTION_SEND. */
    data class Compose(val title: String? = null, val body: String? = null) : Destination
    data object Inbox : Destination
    data class Note(val id: String) : Destination
}

/**
 * Top of the compose tree: restores the session from the refresh cookie, keeps the realtime
 * connection in lockstep with the sign-in state, and switches between login and the main nav —
 * which standalone mode reaches directly, with no server behind it.
 */
@Composable
fun AppRoot(container: AppContainer, pendingDestination: MutableState<Destination?>) {
    val sessionState by container.session.state.collectAsState()

    // Local cache + outbox come off disk first, so an offline restore lands on real content. The
    // work itself is app-scoped — this composition may not outlive it (see AppContainer.bootstrap).
    LaunchedEffect(Unit) { container.bootstrap() }

    LaunchedEffect(sessionState) {
        when (val s = sessionState) {
            is SessionState.SignedIn -> {
                container.notesRepo.onSignedIn(s.user.id)
                // From disk; the realtime connection's onConnected fetches the current one.
                container.profileImage.show(s.user.id)
                container.realtime.start()
                container.syncEngine.kick()
            }
            is SessionState.SignedOut -> container.realtime.stop()
            // No server to hear from; the local store just needs to know it is the device's own.
            SessionState.Standalone -> {
                container.realtime.stop()
                container.notesRepo.onStandalone()
            }
            SessionState.Loading -> Unit
        }
    }

    // Returning to the foreground is a natural moment to push queued changes / pull fresh ones —
    // or, standalone, to catch up on reminders that came due while the app was away.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, sessionState) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            when (sessionState) {
                is SessionState.SignedIn -> container.syncEngine.kick()
                SessionState.Standalone -> container.onStandaloneResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when (sessionState) {
        SessionState.Loading -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }

        SessionState.SignedOut -> {
            // Nonzero only when a session expired with changes still queued (sign-out clears them).
            val unsynced by container.pendingChanges.collectAsState()
            LoginScreen(session = container.session, unsyncedChanges = unsynced)
        }

        is SessionState.SignedIn -> MainNav(container, pendingDestination)

        // A separate branch from SignedIn on purpose: connecting a server swaps one for the other,
        // and the fresh nav graph lands the user back on their (now uploading) notes.
        SessionState.Standalone -> MainNav(container, pendingDestination)
    }
}

@Composable
private fun MainNav(container: AppContainer, pendingDestination: MutableState<Destination?>) {
    val nav = rememberNavController()

    // Text shared in from another app waits here for its composer, under a number the route
    // carries — never in the route itself. A route is a URI: the text went into it URL-encoded, and
    // somewhere past 80 000 characters Navigation could no longer match it to the editor and the
    // app crashed. The composer autosaves straight away, so holding the text in memory until then
    // loses nothing a saved route would have kept.
    val sharedDrafts = remember { mutableStateMapOf<Int, Destination.Compose>() }
    var nextDraft by remember { mutableIntStateOf(0) }
    // A note just trashed from its editor, on its way to the notes list for an Undo there.
    var trashedNote by remember { mutableStateOf<String?>(null) }

    // Widget deep links / shared text: consume the pending destination once we're signed in.
    LaunchedEffect(pendingDestination.value) {
        when (val destination = pendingDestination.value) {
            is Destination.Compose -> {
                if (destination.title.isNullOrBlank() && destination.body.isNullOrBlank()) {
                    nav.navigate("editor")
                } else {
                    val draft = nextDraft++
                    sharedDrafts[draft] = destination
                    nav.navigate("editor?shared=$draft")
                }
            }
            Destination.Inbox -> nav.navigate("notifications")
            is Destination.Note -> nav.navigate("editor?noteId=${destination.id}")
            null -> Unit
        }
        pendingDestination.value = null
    }

    NavHost(navController = nav, startDestination = "notes") {
        composable("notes") {
            NotesScreen(
                container = container,
                onOpenNote = { nav.navigate("editor?noteId=$it") },
                onCompose = { nav.navigate("editor") },
                onOpenSettings = { nav.navigate(SettingsRoutes.MAIN) },
                onOpenNotifications = { nav.navigate("notifications") },
                trashedNote = trashedNote,
                onTrashedNoteShown = { trashedNote = null },
            )
        }
        composable(SettingsRoutes.MAIN) {
            SettingsScreen(container = container, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(it) })
        }
        composable(SettingsRoutes.ACCOUNT) {
            AccountSettingsScreen(
                container = container,
                onBack = { nav.popBackStack() },
                onChangePassword = { nav.navigate(SettingsRoutes.PASSWORD) },
                onTwoFactor = { nav.navigate(SettingsRoutes.TWO_FACTOR) },
            )
        }
        composable(SettingsRoutes.PASSWORD) {
            ChangePasswordScreen(container = container, onBack = { nav.popBackStack() })
        }
        composable(SettingsRoutes.TWO_FACTOR) {
            TwoFactorScreen(container = container, onBack = { nav.popBackStack() })
        }
        composable(SettingsRoutes.DEVICE) {
            DeviceSettingsScreen(
                container = container,
                onBack = { nav.popBackStack() },
                onConnectServer = { nav.navigate("connect") },
            )
        }
        composable(SettingsRoutes.NOTIFICATIONS) {
            NotificationSettingsScreen(onBack = { nav.popBackStack() })
        }
        composable(SettingsRoutes.DATA) {
            DataSettingsScreen(container = container, onBack = { nav.popBackStack() })
        }
        composable(SettingsRoutes.TEXT_SIZE) {
            TextSizeSettingsScreen(container = container, onBack = { nav.popBackStack() })
        }
        composable(SettingsRoutes.ABOUT) {
            AboutSettingsScreen(container = container, onBack = { nav.popBackStack() })
        }
        // Standalone → server: the sign-in form, handing this device's notes to the account.
        composable("connect") {
            LoginScreen(session = container.session, onCancelConnect = { nav.popBackStack() })
        }
        composable("notifications") {
            NotificationsScreen(container = container, onBack = { nav.popBackStack() })
        }
        composable(
            route = "editor?noteId={noteId}&shared={shared}",
            arguments = listOf(
                navArgument("noteId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                // Which of [sharedDrafts] seeds this composer; -1 for none.
                navArgument("shared") {
                    type = NavType.IntType
                    defaultValue = -1
                },
            ),
        ) { backStack ->
            val draftKey = backStack.arguments?.getInt("shared") ?: -1
            val draft = sharedDrafts[draftKey]
            EditorScreen(
                container = container,
                noteId = backStack.arguments?.getString("noteId"),
                initialTitle = draft?.title,
                initialBody = draft?.body,
                onDone = {
                    sharedDrafts.remove(draftKey)
                    nav.popBackStack()
                },
                onTrashed = { id ->
                    sharedDrafts.remove(draftKey)
                    trashedNote = id
                    nav.popBackStack()
                },
            )
        }
    }
}
