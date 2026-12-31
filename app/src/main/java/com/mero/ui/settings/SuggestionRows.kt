package com.mero.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mero.MeroApplication
import com.mero.data.HomeRepository
import com.mero.ui.components.MeroChip
import com.mero.ui.components.PreferenceRow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** What Mero suggests from: the languages on Home, and friends who share what they play. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SuggestionRows() {
    val container = (LocalContext.current.applicationContext as MeroApplication).container
    val home = container.homeRepository
    val languages by home.languages.collectAsStateWithLifecycle()
    PreferenceRow(null, "Languages you listen to", if (languages.isEmpty()) "Pick some and Home shows only those. None picked shows all." else "Home shows music in these languages")
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HomeRepository.LANGUAGES.keys.forEach { name ->
            val on = name in languages
            MeroChip(name, on, { home.setLanguages(if (on) languages - name else languages + name) })
        }
    }

    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(container.tasteSharing.on) }
    var said by remember { mutableStateOf<String?>(null) }
    val label = "Help suggest songs to friends"
    PreferenceRow(null, label, "You get songs from friends who turn this on too. Your most played songs are kept on Mero's site for it, and friends never see whose they are. Turning it off deletes them.") {
        Switch(
            checked = sharing,
            onCheckedChange = {
                sharing = it
                said = null
                // Not tied to this screen: leaving it must not stop the deleting.
                scope.launch {
                    said = container.appScope.async { container.tasteSharing.set(it) }.await()
                    sharing = container.tasteSharing.on
                }
            },
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
    said?.let { Text(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
}
