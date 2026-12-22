package com.mero.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.data.Release
import com.mero.data.UpdateState

/** The release an update bar is about, or null when there is nothing to show. */
fun UpdateState.barRelease(): Release? = when (this) {
    is UpdateState.Available -> release
    is UpdateState.Downloading -> release
    is UpdateState.Downloaded -> release
    else -> null
}

/**
 * A bar across the top of the whole app, as on the computer: the version and size, what state it is in, one
 * button, a way to read what is new, and a way to put it off. Mero fetches the update itself on Wi-Fi, so most of
 * the time the button says Install.
 */
@Composable
fun UpdateBar(
    state: UpdateState,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val release = state.barRelease() ?: return
    val scheme = MaterialTheme.colorScheme
    var reading by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().background(scheme.primaryContainer)) {
        Row(
            Modifier.fillMaxWidth().height(UPDATE_BAR_HEIGHT).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(24.dp), tint = scheme.onPrimaryContainer)
            Column(Modifier.weight(1f)) {
                Text(
                    release.versionName + (if (release.sizeBytes > 0) " • " + megabytes(release.sizeBytes) else ""),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onPrimaryContainer,
                )
                Text(
                    when (state) {
                        is UpdateState.Downloading -> "Downloading " + (state.fraction * 100).toInt() + "%"
                        is UpdateState.Downloaded -> "Ready to install"
                        else -> "Update available"
                    },
                    fontSize = 12.sp,
                    color = scheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
            }
            if (release.notes.isNotBlank()) {
                IconButton(onClick = { reading = true }) {
                    Icon(Icons.Rounded.Info, "What's new", tint = scheme.onPrimaryContainer)
                }
            }
            when (state) {
                is UpdateState.Downloading -> Unit
                is UpdateState.Downloaded -> Button(onClick = onInstall) { Text("Install") }
                else -> Button(onClick = onDownload) { Text("Download") }
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Not now", tint = scheme.onPrimaryContainer) }
        }
        if (state is UpdateState.Downloading) {
            LinearProgressIndicator(
                progress = { state.fraction },
                modifier = Modifier.fillMaxWidth(),
                color = scheme.onPrimaryContainer,
                trackColor = scheme.onPrimaryContainer.copy(alpha = 0.2f),
            )
        }
    }
    if (reading) {
        AlertDialog(
            onDismissRequest = { reading = false },
            title = { Text("Mero " + release.versionName) },
            text = { Text(release.notes.trim()) },
            confirmButton = { TextButton(onClick = { reading = false }) { Text("Close") } },
        )
    }
}

val UPDATE_BAR_HEIGHT = 56.dp

private fun megabytes(bytes: Long): String = Math.max(1L, Math.round(bytes / 1e6)).toString() + " MB"
