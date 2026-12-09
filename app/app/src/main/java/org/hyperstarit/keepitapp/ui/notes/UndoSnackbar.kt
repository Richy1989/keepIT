package org.hyperstarit.keepitapp.ui.notes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull

/** How long an Undo stays on offer: the web waits as long (`UNDO_MS` in `web/src/components/undoContext.ts`). */
const val UNDO_MILLIS = 5_000L

/**
 * An Undo offer as the snackbar host sees it: a message, the Undo action, and how long it stays,
 * which [UndoSnackbar] counts down. Shown Indefinite: [offerUndo]'s timeout takes it down.
 */
private class UndoVisuals(
    override val message: String,
    val timeoutMillis: Long,
) : SnackbarVisuals {
    override val actionLabel = "Undo"
    override val withDismissAction = false
    override val duration = SnackbarDuration.Indefinite
}

/**
 * Shows [message] with an Undo for [UNDO_MILLIS] and says whether Undo was tapped. Needs a
 * [KeepItSnackbarHost] on [this] state to get its own look.
 *
 * Material's snackbar knows only Short (4 s) and Long (10 s), so this one is shown Indefinite and
 * taken down by the timeout. The timeout is the one the system recommends for a control that
 * holds text, read from [accessibility] as [SnackbarHostState] would itself: someone who has asked
 * for more time to act gets it here too.
 */
suspend fun SnackbarHostState.offerUndo(message: String, accessibility: AccessibilityManager?): Boolean {
    val timeout = accessibility?.calculateRecommendedTimeoutMillis(
        UNDO_MILLIS,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: UNDO_MILLIS
    val result = withTimeoutOrNull(timeout) { showSnackbar(UndoVisuals(message, timeout)) }
    return result == SnackbarResult.ActionPerformed
}

/**
 * The snackbar host for a screen that offers Undo: an offer from [offerUndo] gets [UndoSnackbar],
 * anything else (a sync error, say) Material's plain snackbar.
 */
@Composable
fun KeepItSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        val visuals = data.visuals
        if (visuals is UndoVisuals) UndoSnackbar(data, visuals) else Snackbar(data)
    }
}

/**
 * An Undo offer, floating up from the bottom of the screen: a rounded card on the inverse
 * surface, the message, an Undo button with its U-turn arrow, and a line along the bottom edge
 * that runs out with the time left. A sideways swipe sends it away.
 */
@Composable
private fun UndoSnackbar(data: SnackbarData, visuals: UndoVisuals) {
    val colors = MaterialTheme.colorScheme
    // Rises from below on a spring, rather than the host's plain fade.
    val entered = remember { MutableTransitionState(false).apply { targetState = true } }
    val timeLeft = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        timeLeft.animateTo(0f, tween(visuals.timeoutMillis.toInt(), easing = LinearEasing))
    }
    val swipe = rememberSwipeToDismissBoxState()
    // Settled is where it rests; anywhere else, it has been swiped off.
    LaunchedEffect(swipe.currentValue) {
        if (swipe.currentValue != SwipeToDismissBoxValue.Settled) data.dismiss()
    }

    AnimatedVisibility(
        visibleState = entered,
        enter = slideInVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)) { it } +
            fadeIn(),
    ) {
        SwipeToDismissBox(state = swipe, backgroundContent = {}) {
            Surface(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp).fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = colors.inverseSurface,
                contentColor = colors.inverseOnSurface,
                shadowElevation = 8.dp,
            ) {
                Column {
                    Row(
                        modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            visuals.message,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(
                            onClick = { data.performAction() },
                            shape = CircleShape,
                            colors = ButtonDefaults.textButtonColors(
                                containerColor = colors.inversePrimary.copy(alpha = 0.16f),
                                contentColor = colors.inversePrimary,
                            ),
                            contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(visuals.actionLabel, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    // The time left, running out from the end towards the start.
                    Box(
                        Modifier
                            .fillMaxWidth(timeLeft.value)
                            .height(3.dp)
                            .background(colors.inversePrimary),
                    )
                }
            }
        }
    }
}
