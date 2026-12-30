package com.mero.ui.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.ui.components.pane
import com.mero.data.ImportSource
import com.mero.data.importSourceOf

/** Where an import is: nothing yet, reading, finished (with what to open), or stopped with a reason. */
sealed interface ImportState {
    data object Idle : ImportState

    /** `total` is 0 while the playlist is still being read: the bar then has no end to point at. */
    data class Working(val text: String, val done: Int = 0, val total: Int = 0) : ImportState

    data class Done(
        val playlistId: String,
        val name: String,
        val added: Int,
        val capped: Boolean,
        val missing: List<String>,
    ) : ImportState

    data class Failed(val message: String) : ImportState
}

/**
 * Paste a playlist link, get a playlist of the same name.
 *
 * One field: the service is read from the link, so there is nothing to choose first. The button sits right under it
 * (the notes about each service come after, so they can never push it off the screen), progress is a real bar, and a
 * finished import offers to open what it made instead of leaving the person to go and look for it.
 */
@Composable
fun ImportScreen(
    url: String,
    onUrlChange: (String) -> Unit,
    state: ImportState,
    onImport: () -> Unit,
    onOpen: (String) -> Unit,
    onAnother: () -> Unit,
    onBack: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val source = importSourceOf(url)
    val working = state is ImportState.Working

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = contentPadding.calculateBottomPadding()),
    ) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text("Import playlist", fontSize = 18.sp, fontWeight = FontWeight.Medium)
        }

        if (state is ImportState.Done) {
            DoneCard(state, onOpen = { onOpen(state.playlistId) }, onAnother = onAnother)
            return@Column
        }

        Text(
            "Bring a playlist over",
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            fontSize = 22.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            "Paste a YouTube Music or Spotify link. Mero makes a new playlist with the same name.",
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = scheme.onSurfaceVariant,
        )

        LinkField(url, onUrlChange, enabled = !working, onGo = { if (source != null) onImport() })

        Text(
            when {
                source == ImportSource.SPOTIFY -> "Spotify playlist"
                source == ImportSource.YOUTUBE -> "YouTube Music playlist"
                url.isNotBlank() -> "That isn't a playlist link"
                else -> ""
            },
            Modifier.padding(horizontal = 20.dp).height(22.dp),
            fontSize = 13.sp,
            color = if (source != null) scheme.primary else scheme.error,
        )

        Button(
            onClick = onImport,
            enabled = source != null && !working,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(52.dp),
        ) { Text("Import playlist") }

        when (state) {
            is ImportState.Working -> {
                if (state.total > 0) {
                    LinearProgressIndicator(
                        progress = { state.done.toFloat() / state.total },
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth())
                }
                Text(state.text, Modifier.padding(horizontal = 20.dp), fontSize = 13.sp, color = scheme.onSurfaceVariant)
            }
            is ImportState.Failed -> Text(
                state.message,
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = scheme.error,
            )
            else -> Unit
        }

        if (source == ImportSource.SPOTIFY && !working) {
            Text(
                "The playlist has to be public, and Spotify shows only the first 100 songs of a longer one. " +
                    "Mero never gets Spotify's audio, only the names; each song is looked up on YouTube Music, " +
                    "so a few may not match, and the import tells you which.",
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DoneCard(done: ImportState.Done, onOpen: () -> Unit, onAnother: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var showMissing by remember { mutableStateOf(false) }
    Column(
        Modifier
            .padding(16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerHigh.pane())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.CheckCircle, null, Modifier.size(32.dp), tint = scheme.primary)
        Text(done.name, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        Text(
            if (done.added == 1) "1 song added" else "${done.added} songs added",
            fontSize = 14.sp,
            color = scheme.onSurfaceVariant,
        )
        if (done.capped) {
            Text(
                "Spotify shows only the first 100 songs of a playlist, so that is all there was to bring over.",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = scheme.onSurfaceVariant,
            )
        }
        if (done.missing.isNotEmpty()) {
            TextButton(onClick = { showMissing = !showMissing }) {
                Text(
                    (if (done.missing.size == 1) "1 song wasn't found" else "${done.missing.size} songs weren't found") +
                        if (showMissing) "  (hide)" else "  (show)",
                )
            }
            if (showMissing) {
                Text(done.missing.joinToString("\n"), fontSize = 13.sp, lineHeight = 19.sp, color = scheme.onSurfaceVariant)
            }
        }
        Button(onClick = onOpen, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Open playlist") }
        TextButton(onClick = onAnother, modifier = Modifier.fillMaxWidth()) { Text("Import another") }
    }
}

@Composable
private fun LinkField(value: String, onChange: (String) -> Unit, enabled: Boolean, onGo: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    // The placeholder overlays the field rather than sitting beside it: laid out as siblings it steals the width, and
    // the tap that should focus the field lands on a Text instead.
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.surfaceContainerHigh.pane())
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text("Playlist link", fontSize = 15.sp, color = scheme.onSurfaceVariant, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(color = scheme.onSurface, fontSize = 15.sp),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { onGo() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isEmpty()) {
            IconButton(onClick = { clipboard.getText()?.text?.let(onChange) }, enabled = enabled) {
                Icon(Icons.Rounded.ContentPaste, "Paste from the clipboard")
            }
        } else {
            IconButton(onClick = { onChange("") }, enabled = enabled) { Icon(Icons.Rounded.Close, "Clear") }
        }
    }
}
