package org.hyperstarit.keepitapp.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * The user's note text size ([org.hyperstarit.keepitapp.data.TextSizePref.scale]), provided by
 * [KeepITAppTheme]. Static: it changes only when picked in Settings, and then everything under it
 * should redraw anyway.
 *
 * Outside the app's theme (Glance, previews of the widget) it is 1 — the widget has a size of its
 * own and passes it explicitly.
 */
val LocalNoteTextScale = staticCompositionLocalOf { 1f }

/**
 * A size for a note's **own words** — its title, body and checklist items — scaled by the user's
 * note text size. Line heights go through it too, or larger text would overlap its neighbours.
 *
 * Scaling the `sp` value, not the density, is deliberate: the phone's font size, and Android 14's
 * nonlinear curve that grows a 26sp title less than 14sp body text, still apply on top.
 *
 * Not for the app's controls, labels or dates: those keep their size whatever is picked.
 */
@Composable
@ReadOnlyComposable
fun noteSp(base: Float): TextUnit = (base * LocalNoteTextScale.current).sp

/** [noteSp] for a whole-number size, which is most of them. */
@Composable
@ReadOnlyComposable
fun noteSp(base: Int): TextUnit = noteSp(base.toFloat())
