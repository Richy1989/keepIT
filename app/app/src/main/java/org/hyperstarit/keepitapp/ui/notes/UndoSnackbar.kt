package org.hyperstarit.keepitapp.ui.notes

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.platform.AccessibilityManager
import kotlinx.coroutines.withTimeoutOrNull

/** How long an Undo stays on offer: the web waits as long (`UNDO_MS` in `web/src/components/undoContext.ts`). */
const val UNDO_MILLIS = 5_000L

/**
 * Shows [message] with an Undo for [UNDO_MILLIS] and says whether Undo was tapped.
 *
 * Material's snackbar knows only Short (4 s) and Long (10 s), so this one is shown Indefinite and
 * taken down by the timeout. The timeout is the one the system recommends for a control that
 * holds text, read from [accessibility] as [SnackbarHostState] would itself: someone who has asked
 * for more time to act gets it here too.
 */
suspend fun SnackbarHostState.offerUndo(message: String, accessibility: AccessibilityManager?): Boolean {
    val timeout = accessibility?.calculateRecommendedTimeoutMillis(
        UNDO_MILLIS,
        containsIcons = false,
        containsText = true,
        containsControls = true,
    ) ?: UNDO_MILLIS
    val result = withTimeoutOrNull(timeout) {
        showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Indefinite)
    }
    return result == SnackbarResult.ActionPerformed
}
