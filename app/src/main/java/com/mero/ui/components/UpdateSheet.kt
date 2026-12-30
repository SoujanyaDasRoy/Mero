package com.mero.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.R
import com.mero.data.Release
import com.mero.data.UpdateState
import com.mero.data.release
import com.mero.data.releaseHighlights

/** Room the pill takes at the top of the app, its margins included. */
val UPDATE_PILL_HEIGHT = 60.dp

/**
 * One line at the top of the app about a waiting update, with the one thing to do about it. The rest of the pill opens
 * [UpdateSheet]. Mero fetches updates itself on Wi-Fi, so most of the time the button says Install.
 */
@Composable
fun UpdatePill(state: UpdateState, onOpen: () -> Unit, onDownload: () -> Unit, onInstall: () -> Unit, modifier: Modifier = Modifier) {
    val release = state.release() ?: return
    val scheme = MaterialTheme.colorScheme
    val name = "Mero " + release.versionName
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().height(UPDATE_PILL_HEIGHT - 8.dp)
            .clip(RoundedCornerShape(26.dp)).background(scheme.primaryContainer).prismEdge(RoundedCornerShape(26.dp))
            .clickable(onClickLabel = "What's new", onClick = onOpen).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(20.dp), tint = scheme.onPrimaryContainer)
        Text(
            when (state) {
                is UpdateState.Downloading -> "Downloading $name"
                is UpdateState.Downloaded -> "$name is ready"
                is UpdateState.Failed -> "$name didn't download"
                else -> "$name is out"
            },
            Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = scheme.onPrimaryContainer,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (state is UpdateState.Downloading) {
            Text(percent(state), Modifier.padding(end = 12.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = scheme.onPrimaryContainer)
        } else {
            Button(onClick = if (state is UpdateState.Downloaded) onInstall else onDownload, contentPadding = PaddingValues(horizontal = 18.dp)) {
                Text(if (state is UpdateState.Downloaded) "Install" else if (state is UpdateState.Failed) "Try again" else "Download")
            }
        }
    }
}

/** The waiting update: what is new in it, how it is coming along, and one button for the next step. */
@Composable
fun UpdateSheet(
    state: UpdateState,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onStartOver: () -> Unit,
    /** Puts this version off: its pill goes too. */
    onLater: () -> Unit,
    onClosed: () -> Unit,
) {
    val release = state.release() ?: return
    val scheme = MaterialTheme.colorScheme
    var tried by rememberSaveable { mutableStateOf(false) }
    MeroSheet(onClosed) { close ->
        val size = if (release.sizeBytes > 0) megabytes(release.sizeBytes) else null
        VersionHeader(
            "Mero " + release.versionName,
            when (state) {
                is UpdateState.Downloading -> "Downloading" + (size?.let { ", $it" } ?: "")
                is UpdateState.Downloaded -> listOfNotNull(size, "already downloaded").joinToString(", ").replaceFirstChar(Char::uppercase)
                is UpdateState.Failed -> state.message
                else -> size ?: "Out now"
            },
            failed = state is UpdateState.Failed,
        )
        Highlights(release)
        when (state) {
            is UpdateState.Downloading -> {
                val filled = scheme.primary.copy(alpha = 0.35f)
                Box(
                    Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp)).background(scheme.surfaceContainerHighest)
                        .drawBehind { drawRect(filled, size = this.size.copy(width = this.size.width * state.fraction)) },
                    contentAlignment = Alignment.Center,
                ) { Text(percent(state), fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            }
            is UpdateState.Downloaded -> BigButton("Install") { tried = true; onInstall() }
            is UpdateState.Failed -> BigButton("Try again", onDownload)
            else -> BigButton("Download", onDownload)
        }
        // A file that will not install must not be the only one on offer for ever.
        if (state is UpdateState.Downloaded && tried) {
            TextButton(onClick = onStartOver, Modifier.align(Alignment.CenterHorizontally)) { Text("Didn't install? Download it again") }
        }
        val coming = state is UpdateState.Downloading
        TextButton(onClick = { if (!coming) onLater(); close() }, Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (coming) "Hide" else "Later", color = scheme.onSurfaceVariant)
        }
        Text(
            "Your music, playlists and downloads stay as they are.",
            Modifier.fillMaxWidth().padding(top = 4.dp), fontSize = 13.sp, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

/** Shown once, the first time an update runs. */
@Composable
fun WhatsNewSheet(release: Release, onClosed: () -> Unit) = MeroSheet(onClosed) { close ->
    VersionHeader("Mero is up to date", "Version " + release.versionName)
    Highlights(release)
    BigButton("Done", close)
}

@Composable
private fun VersionHeader(title: String, line: String, failed: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(painterResource(R.drawable.mero_logo), null, Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(line, fontSize = 14.sp, color = if (failed) scheme.error else scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Highlights(release: Release) {
    val lines = remember(release.notes) { releaseHighlights(release.notes) }
    if (lines.isNotEmpty()) {
        Text("What's new", Modifier.padding(top = 22.dp, bottom = 6.dp), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        lines.forEach { line ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(line, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
    }
    Box(Modifier.height(20.dp))
}

/** The one main thing to do in a sheet. */
@Composable
fun BigButton(label: String, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().height(52.dp)) { Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }

/** Android can take a while to begin: "0%" would look stuck. */
private fun percent(state: UpdateState.Downloading) = if (state.fraction == 0f) "Starting…" else (state.fraction * 100).toInt().toString() + "%"

private fun megabytes(bytes: Long): String = Math.max(1L, Math.round(bytes / 1e6)).toString() + " MB"
