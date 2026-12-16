package org.hyperstarit.keepitapp.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.hyperstarit.keepitapp.AppContainer
import org.hyperstarit.keepitapp.data.TextSizePref
import org.hyperstarit.keepitapp.ui.theme.KeepItColors
import org.hyperstarit.keepitapp.ui.theme.NoteCardShape
import org.hyperstarit.keepitapp.ui.theme.noteSp
import org.hyperstarit.keepitapp.ui.theme.noteSwatch

/**
 * Settings → Text size: how large notes' own words are drawn, in the app and on the home-screen
 * widget, each chosen on its own (see [TextSizePref]). Both are this phone's, never synced.
 *
 * Each section shows a sample above its four choices, drawn at the sizes the real thing uses, so a
 * pick shows what it does before leaving the page. A pick applies at once — the notes, and the
 * widget, which `KeepItApplication` re-renders whenever its size changes — so there is nothing to save.
 */
@Composable
fun TextSizeSettingsScreen(container: AppContainer, onBack: () -> Unit) {
    val noteSize by container.appearance.noteTextSize.collectAsState()
    val widgetSize by container.appearance.widgetTextSize.collectAsState()

    SettingsPage(title = "Text size", onBack = onBack) {
        // Each section says what it sizes inside its own card, as a heading row in the style of the
        // main page's rows: the small-caps group label alone read as decoration, and the two cards
        // were easy to take for one setting.
        SettingsGroup {
            SettingsRow(
                icon = Icons.Outlined.Description,
                title = "Notes in the app",
                summary = "Note cards and the editor",
            )
            SettingsDivider()
            // The app's theme already provides the chosen scale, so noteSp draws the sample at it.
            NoteSample()
            SizeChoices(current = noteSize, onPick = container.appearance::setNoteTextSize)
        }
        SettingsGroup {
            SettingsRow(
                icon = Icons.Outlined.Widgets,
                title = "Home-screen widget",
                summary = "The keepIT widget's list of notes",
            )
            SettingsDivider()
            WidgetSample(scale = widgetSize.scale)
            SizeChoices(current = widgetSize, onPick = container.appearance::setWidgetTextSize)
        }
        Text(
            text = "Set on this phone only. Only the notes' own text changes size; the rest of the " +
                "app follows your phone's font size.",
            color = KeepItColors.TextFaint,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** A note card in miniature, with the card's own sizes (`NoteCard`): a title and two lines of body. */
@Composable
private fun NoteSample() {
    val swatch = noteSwatch("amber")
    Column(
        modifier = Modifier
            .padding(16.dp)
            .fillMaxWidth()
            .clip(NoteCardShape)
            .background(swatch.bg)
            .border(1.dp, swatch.border, NoteCardShape)
            .padding(14.dp),
    ) {
        Text(
            text = "Shopping",
            color = KeepItColors.Text,
            fontWeight = FontWeight.SemiBold,
            fontSize = noteSp(15),
            letterSpacing = (-0.15).sp,
        )
        Text(
            text = "Bread, oat milk and something for Sunday. Ask about the train times.",
            color = KeepItColors.Text.copy(alpha = 0.9f),
            fontSize = noteSp(13),
            lineHeight = noteSp(19),
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** One of the widget's note rows (`NoteRowText` in `KeepItWidget`), at the widget's [scale]. */
@Composable
private fun WidgetSample(scale: Float) {
    val swatch = noteSwatch("sky")
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .padding(16.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(swatch.bg)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = "Shopping",
            color = KeepItColors.Text,
            fontWeight = FontWeight.Medium,
            fontSize = (15 * scale).sp,
            maxLines = 1,
        )
        Text(
            text = "Bread, oat milk and something for Sunday",
            color = KeepItColors.TextMuted,
            fontSize = (14 * scale).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The four sizes as radio rows, each label drawn at the size it picks. */
@Composable
private fun SizeChoices(current: TextSizePref, onPick: (TextSizePref) -> Unit) {
    Column(modifier = Modifier.selectableGroup().padding(bottom = 8.dp)) {
        TextSizePref.entries.forEach { size ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = size == current, role = Role.RadioButton, onClick = { onPick(size) })
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp),
            ) {
                RadioButton(
                    selected = size == current,
                    onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = KeepItColors.AccentInk),
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                Text(
                    text = size.label,
                    color = KeepItColors.Text,
                    fontSize = (15 * size.scale).sp,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}
