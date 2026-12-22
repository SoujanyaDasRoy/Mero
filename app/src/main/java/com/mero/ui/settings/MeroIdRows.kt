package com.mero.ui.settings

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.MeroApplication
import com.mero.data.sync.Locked
import com.mero.data.sync.LoggedOut
import com.mero.data.sync.Me
import com.mero.data.sync.MeroIdStore
import com.mero.data.sync.SyncCrypto
import com.mero.data.sync.UsernameTaken
import com.mero.data.sync.WrongPin
import com.mero.ui.components.PreferenceRow
import kotlinx.coroutines.launch

/** What went wrong, in words for the person rather than the exception's. */
internal fun meroIdProblem(e: Throwable): String = when (e) {
    is WrongPin -> if (e.left != null) "Wrong username or password. ${e.left} tries left before a lock." else "Wrong username, password or code."
    is Locked -> "Too many wrong tries. Try again " + DateUtils.getRelativeTimeSpanString(e.retryAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) + "."
    is com.mero.data.sync.UnknownCode -> "No Mero ID has that recovery code. Check it and try again."
    is UsernameTaken -> "That username is taken. Pick another."
    is LoggedOut -> "This phone isn't logged in to a Mero ID."
    is com.mero.data.sync.Gone -> "That code has expired or was already used."
    else -> "Couldn't reach Mero's share site. Try again."
}

/** Asks for the phone's screen lock before [onOk]; with no lock set there is nothing to ask. */
@Composable
internal fun rememberScreenLock(): (String, () -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) pending?.invoke()
        pending = null
    }
    return { reason, onOk ->
        val intent = context.getSystemService(KeyguardManager::class.java)
            ?.takeIf { it.isDeviceSecure }?.createConfirmDeviceCredentialIntent("Mero ID", reason)
        if (intent == null) {
            onOk()
        } else {
            pending = onOk
            launcher.launch(intent)
        }
    }
}

/** Settings > Mero ID: what is synced, the username and password, the recovery code, other devices. */
@Composable
internal fun MeroIdRows() {
    val context = LocalContext.current
    val container = (context.applicationContext as MeroApplication).container
    val store = container.meroIdStore
    val scope = rememberCoroutineScope()
    val lock = rememberScreenLock()
    var tick by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val state = tick.let { store.state }
    val username = tick.let { store.account()?.username }
    val chevron = @Composable { Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    val now = System.currentTimeMillis()

    PreferenceRow(
        Icons.Rounded.Sync,
        "Sync your library",
        when (state) {
            MeroIdStore.State.ON -> store.lastError
                ?.let { "$it · tap to retry" }
                ?: if (store.lastSynced > 0) "Synced " + DateUtils.getRelativeTimeSpanString(store.lastSynced, now, DateUtils.MINUTE_IN_MILLIS) +
                    ". Likes, playlists and listening taste follow you to other devices, encrypted"
                else "Starting…"
            MeroIdStore.State.OFF -> "Off. Nothing is copied from this phone"
            MeroIdStore.State.NEVER -> "No Mero ID yet. Tap to make yours: one tap, nothing to type"
        },
        onClick = {
            scope.launch {
                when (state) {
                    MeroIdStore.State.ON -> container.librarySync.sync()
                    else -> container.meroId.turnOn().onFailure { message = meroIdProblem(it) }
                }
                tick++
            }
        },
    ) {
        Switch(
            checked = state == MeroIdStore.State.ON,
            onCheckedChange = { on ->
                if (on) {
                    scope.launch {
                        container.meroId.turnOn().onFailure { message = meroIdProblem(it) }
                        tick++
                    }
                } else {
                    dialog = "off"
                }
            },
        )
    }
    if (state == MeroIdStore.State.ON) {
        PreferenceRow(
            Icons.Rounded.Person,
            "Username and password",
            username?.let { "$it · tap to change" } ?: "Not chosen yet. Friends find you by it, and it logs you in on any device",
            onClick = { dialog = "creds" },
            trailing = chevron,
        )
        PreferenceRow(
            Icons.Rounded.Key,
            "Recovery code",
            "Gets you back in if you forget your password. It's also saved inside Mero's backups",
            onClick = { lock("Show the recovery code") { dialog = "recovery" } },
            trailing = chevron,
        )
        PreferenceRow(Icons.Rounded.Devices, "Devices", "Where this Mero ID is logged in", onClick = { dialog = "devices" }, trailing = chevron)
        PreferenceRow(
            Icons.Rounded.Lock,
            "Approve a login",
            "Let Mero on a computer in. Scanning its QR does this too",
            onClick = { dialog = "approve" },
            trailing = chevron,
        )
    }
    PreferenceRow(
        Icons.Rounded.Person,
        "Log in to another Mero ID",
        "Join the Mero ID of another phone or computer. What's here is merged in, not replaced",
        onClick = { dialog = "login" },
        trailing = chevron,
    )

    when (dialog) {
        "off" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Turn sync off?") },
            text = {
                Text(
                    "This deletes your synced library from Mero's server and logs out every device that uses it. " +
                        "Nothing on this phone is removed. You can turn it on again any time.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    scope.launch {
                        container.meroId.turnOff().onFailure { message = meroIdProblem(it) }
                        tick++
                    }
                }) { Text("Turn off and delete") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        "creds" -> CredentialsDialog(username, onDone = { dialog = null; tick++ }, onMessage = { message = it })
        "recovery" -> RecoveryDialog(container.meroId.recoveryCode().orEmpty(), onDone = { dialog = null })
        "devices" -> DevicesDialog(onDone = { dialog = null })
        "login" -> LoginDialog(onDone = { dialog = null; tick++ }, onMessage = { message = it })
        "approve" -> ApproveLoginDialog(initialCode = "", qrKey = null, onDone = { dialog = null })
    }
    message?.let {
        AlertDialog(
            onDismissRequest = { message = null },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun CredentialsDialog(current: String?, onDone: () -> Unit, onMessage: (String) -> Unit) {
    val container = (LocalContext.current.applicationContext as MeroApplication).container
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(current.orEmpty()) }
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val nameOk = Regex("[a-z0-9_.]{3,20}").matches(name.trim().lowercase())
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Username and password") },
        text = {
            Column {
                Text(
                    "Friends find you by your username. With your password you can log in on a computer or another phone " +
                        "when this one isn't handy. No email, no phone number. Mero keeps only a scrambled form of the password.",
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Username") }, supportingText = { Text("3–20 letters, numbers, _ or .") })
                OutlinedTextField(
                    pin, { pin = it }, singleLine = true, label = { Text("Password") }, supportingText = { Text("8 or more characters") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                OutlinedTextField(
                    again, { again = it }, singleLine = true, label = { Text("Again") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && nameOk && pin.length >= 8 && pin == again && pin.lowercase() != name.trim().lowercase(),
                onClick = {
                    busy = true
                    scope.launch {
                        container.meroId.setCredentials(name, pin).fold(
                            onSuccess = { onMessage("Done. Log in with $name and your password on another device."); onDone() },
                            onFailure = { onMessage(meroIdProblem(it)); busy = false },
                        )
                    }
                },
            ) { Text(if (busy) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDone) { Text("Cancel") } },
    )
}

@Composable
private fun RecoveryDialog(code: String, onDone: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Recovery code") },
        text = {
            Column {
                Text(
                    "Anyone with this code can read your synced library. Keep it private. It lets you log in on a " +
                        "new device and choose a new password if you forget yours.",
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                Text(code.chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = 18.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Mero recovery code", code))
            }) { Text("Copy") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Close") } },
    )
}

@Composable
private fun DevicesDialog(onDone: () -> Unit) {
    val container = (LocalContext.current.applicationContext as MeroApplication).container
    val scope = rememberCoroutineScope()
    var me by remember { mutableStateOf<Result<Me>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { me = container.meroId.me() }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Devices") },
        text = {
            val r = me
            when {
                r == null -> Text("Loading…")
                r.isFailure -> Text(meroIdProblem(r.exceptionOrNull()!!))
                else -> Column {
                    r.getOrThrow().sessions.forEach { s ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name + if (s.current) " (this phone)" else "")
                                Text(
                                    "Last used " + DateUtils.getRelativeTimeSpanString(s.seen, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!s.current) {
                                TextButton(onClick = { scope.launch { container.meroId.logOutDevice(s.id); reload++ } }) { Text("Log out") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (me?.getOrNull()?.sessions?.size ?: 0 > 1) {
                TextButton(onClick = { scope.launch { container.meroId.logOutOthers(); reload++ } }) { Text("Log out everywhere else") }
            }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Close") } },
    )
}

@Composable
internal fun LoginDialog(onDone: () -> Unit, onMessage: (String) -> Unit) {
    val container = (LocalContext.current.applicationContext as MeroApplication).container
    val scope = rememberCoroutineScope()
    var byCode by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    // Forgot password: with the recovery code, a new password can be set in the same step.
    var fresh by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Log in to another Mero ID") },
        text = {
            Column {
                Text(
                    "This phone's library is merged into that Mero ID, and this phone's own Mero ID is deleted. " +
                        "Nothing on this phone is removed.",
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                if (!byCode) {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Username") })
                    OutlinedTextField(
                        secret, { secret = it }, singleLine = true, label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    TextButton(onClick = { byCode = true; secret = "" }) { Text("Forgot your password? Use the recovery code") }
                } else {
                    Text(
                        "Still signed in on another device? Change the password there, no old one needed. Or use your recovery code:",
                        fontSize = 13.sp,
                    )
                    OutlinedTextField(secret, { secret = it }, singleLine = true, label = { Text("Recovery code (24 characters)") })
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Username (to set a new password)") })
                    OutlinedTextField(
                        fresh, { fresh = it }, singleLine = true, label = { Text("New password (optional)") },
                        supportingText = { Text("8 or more characters") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    TextButton(onClick = { byCode = false; secret = "" }) { Text("Use username and password") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && secret.isNotBlank() && (byCode || name.isNotBlank()) &&
                    (!byCode || fresh.isEmpty() || (fresh.length >= 8 && name.isNotBlank())),
                onClick = {
                    busy = true
                    scope.launch {
                        var r = if (byCode) container.meroId.logInWithRecoveryCode(secret) else container.meroId.logIn(name, secret)
                        if (byCode && r.isSuccess && fresh.isNotEmpty()) r = container.meroId.setCredentials(name, fresh)
                        r.fold(
                            onSuccess = { onMessage("Logged in. Your library is merged."); onDone() },
                            onFailure = { onMessage(meroIdProblem(it)); busy = false },
                        )
                    }
                },
            ) { Text(if (busy) "Logging in…" else "Log in") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDone) { Text("Cancel") } },
    )
}

/**
 * "Log in *this PC* to your Mero ID?" A computer shows a code (and a QR carrying its key); this phone checks the
 * request, asks for the screen lock, and seals the recovery code to the computer's key.
 */
@Composable
fun ApproveLoginDialog(initialCode: String, qrKey: String?, onDone: () -> Unit) {
    val container = (LocalContext.current.applicationContext as MeroApplication).container
    val scope = rememberCoroutineScope()
    val lock = rememberScreenLock()
    var code by remember { mutableStateOf(initialCode) }
    var request by remember { mutableStateOf<Pair<String, String>?>(null) } // device name, public key from the site
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }

    fun look(c: String) {
        busy = true
        scope.launch {
            container.meroId.loginRequest(c).fold(
                onSuccess = { (name, pub) ->
                    // The QR carries the key itself: if the site shows another one, it is not that computer's.
                    if (qrKey != null && qrKey != pub) problem = "This request doesn't match the QR. Don't approve it." else request = name to pub
                },
                onFailure = { problem = meroIdProblem(it) },
            )
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (initialCode.isNotBlank()) look(initialCode) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text(if (done) "Logged in" else "Approve a login") },
        text = {
            Column {
                val r = request
                when {
                    done -> Text("The computer is logged in to your Mero ID.")
                    problem != null -> Text(problem!!)
                    r == null -> {
                        Text("Enter the code your computer shows.", fontSize = 13.sp)
                        OutlinedTextField(code, { code = it.trim() }, singleLine = true, label = { Text("Code") })
                    }
                    else -> {
                        Text("Log in \"${r.first}\" to your Mero ID?", fontSize = 16.sp)
                        Spacer(Modifier.height(8.dp))
                        if (qrKey == null) {
                            Text("Does the computer show ${SyncCrypto.check(r.second)}?", fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                        }
                        Text("Only approve a computer you are sitting at. It will be able to read your whole library.", fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {
            val r = request
            when {
                done || problem != null -> TextButton(onClick = onDone) { Text("OK") }
                r == null -> TextButton(enabled = !busy && code.length == 8, onClick = { look(code) }) { Text("Next") }
                else -> TextButton(
                    enabled = !busy,
                    onClick = {
                        lock("Log in ${r.first}") {
                            busy = true
                            scope.launch {
                                container.meroId.approve(code, r.second).fold(onSuccess = { done = true }, onFailure = { problem = meroIdProblem(it) })
                                busy = false
                            }
                        }
                    },
                ) { Text(if (qrKey == null) "Yes, approve" else "Approve") }
            }
        },
        dismissButton = { if (!done && problem == null) TextButton(enabled = !busy, onClick = onDone) { Text("Cancel") } },
    )
}
