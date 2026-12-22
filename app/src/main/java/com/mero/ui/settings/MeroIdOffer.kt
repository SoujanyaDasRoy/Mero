package com.mero.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.mero.MeroApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Step { OFFER, READY, APPROVE, LOGIN }

/**
 * Asks, once the app is up, whether to make a Mero ID: one tap, nothing typed. Turned down with "Not now", it
 * comes back after a week; Settings > Mero ID always has it. When it is made, the next step (Mero on a
 * computer) is offered right there, because that is what most people want it for.
 */
@Composable
fun MeroIdOffer() {
    val container = (LocalContext.current.applicationContext as MeroApplication).container
    val store = container.meroIdStore
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    // Not at the very first frame: a restored backup brings its own Mero ID a moment after the start.
    LaunchedEffect(Unit) {
        delay(2500)
        if (store.offerDue(System.currentTimeMillis())) step = Step.OFFER
    }

    when (step) {
        Step.OFFER -> AlertDialog(
            onDismissRequest = { if (!busy) { store.offeredAt = System.currentTimeMillis(); step = null } },
            title = { Text("Make your Mero ID") },
            text = {
                Text(
                    "It keeps your likes and playlists safe, and lets you listen on your computer or another phone. " +
                        "One tap: no email, no password. Everything is encrypted, and Mero works the same without it." +
                        (problem?.let { "\n\n$it" } ?: ""),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        problem = null
                        scope.launch {
                            container.meroId.turnOn().fold(onSuccess = { step = Step.READY }, onFailure = { problem = meroIdProblem(it) })
                            busy = false
                        }
                    },
                ) { Text(if (busy) "Making it…" else "Make my Mero ID") }
            },
            dismissButton = {
                Row {
                    TextButton(enabled = !busy, onClick = { step = Step.LOGIN }) { Text("I already have one") }
                    TextButton(enabled = !busy, onClick = { store.offeredAt = System.currentTimeMillis(); step = null }) { Text("Not now") }
                }
            },
        )
        Step.READY -> AlertDialog(
            onDismissRequest = { step = null },
            title = { Text("Your Mero ID is ready") },
            text = {
                Text(
                    "Your library is saved. To listen on a computer, install Mero for Windows and open it: it shows a code. " +
                        "Then tap Approve a computer here and enter that code.",
                )
            },
            confirmButton = { TextButton(onClick = { step = Step.APPROVE }) { Text("Approve a computer") } },
            dismissButton = { TextButton(onClick = { step = null }) { Text("Done") } },
        )
        Step.APPROVE -> ApproveLoginDialog(initialCode = "", qrKey = null, onDone = { step = null })
        Step.LOGIN -> LoginDialog(onDone = { step = null }, onMessage = { problem = it })
        null -> Unit
    }
}
