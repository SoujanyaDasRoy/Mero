package com.mero.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.data.SongOrder

/** How a list of songs is sorted, above it, with the menu that changes it. */
@Composable
fun SortButton(
    order: SongOrder,
    onOrder: (SongOrder) -> Unit,
    modifier: Modifier = Modifier,
    choices: List<SongOrder> = SongOrder.added,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(onClick = { open = true }) {
            Icon(Icons.Rounded.SwapVert, "Sort", Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(order.label)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(choice.label)
                            choice.detail?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    },
                    leadingIcon = {
                        if (choice == order) Icon(Icons.Rounded.Check, "Selected") else Spacer(Modifier.size(24.dp))
                    },
                    onClick = { open = false; onOrder(choice) },
                )
            }
        }
    }
}
