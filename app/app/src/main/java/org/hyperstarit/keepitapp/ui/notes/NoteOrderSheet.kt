package org.hyperstarit.keepitapp.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.hyperstarit.keepitapp.data.NoteOrders
import org.hyperstarit.keepitapp.ui.theme.KeepItColors

/**
 * Picks how the notes are ordered (issue #66): latest first, or the user's own arrangement, which
 * they make by long-pressing a note and dragging it. The choice is a server setting, so the web and
 * every other device show the same order; in standalone mode it is this device's.
 *
 * @param customSupported false when the server is older than 1.7 and keeps no custom order: the
 *   option is then shown switched off, saying why.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteOrderSheet(
    order: String,
    standalone: Boolean,
    customSupported: Boolean,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = KeepItColors.Surface) {
        Column(modifier = Modifier.padding(bottom = 24.dp).selectableGroup()) {
            SheetTitle("Sort notes")
            OrderOption(
                label = "Latest first",
                hint = "Recently edited notes on top",
                selected = order == NoteOrders.UPDATED,
                enabled = true,
                onClick = { onPick(NoteOrders.UPDATED) },
            )
            OrderOption(
                label = "Custom order",
                hint = if (customSupported) {
                    "Long-press a note and drag it where you want it, or across the line to pin or unpin it"
                } else {
                    "Needs keepIT server 1.7 or newer. Ask whoever runs your server to update it."
                },
                selected = order == NoteOrders.CUSTOM,
                enabled = customSupported,
                onClick = { onPick(NoteOrders.CUSTOM) },
            )
            HorizontalDivider(color = KeepItColors.BorderSubtle, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            Text(
                text = if (standalone) {
                    "Kept on this device, and sent to your account if you connect a server."
                } else {
                    "Saved to your account, so the web app shows the same order."
                },
                color = KeepItColors.TextFaint,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
    }
}

@Composable
private fun OrderOption(label: String, hint: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        // The row is the control; the button only shows its state.
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(selectedColor = KeepItColors.AccentInk),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = if (enabled) KeepItColors.Text else KeepItColors.TextFaint, fontSize = 16.sp)
            Text(hint, color = KeepItColors.TextMuted, fontSize = 13.sp)
        }
    }
}
