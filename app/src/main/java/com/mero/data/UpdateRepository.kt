package com.mero.data

import android.app.DownloadManager
import android.app.PendingIntent
import android.app.NotificationManager
import android.app.NotificationChannel
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates, because the alternative was a group chat message saying
 * "new build, go to the GitHub page, find the right file, download it".
 *
 * Mero is not on Play, so nothing tells anyone a new version exists. That is
 * survivable for one person and hopeless for ten: the friend who reported a
 * bug has no way of knowing it was fixed a month ago. This asks GitHub what
 * the latest release is and, when it is newer than what is installed, offers
 * to fetch and install it.
 *
 * Anonymous, like everything else here — GitHub's release endpoint needs no
 * token for a public repository, and its 60 requests an hour per address is
 * far more than one check per launch.
 */
class UpdateRepository(
    private val context: Context,
    private val settings: SettingsStore,
) {

    private var lastCheckAt = 0L

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** What is running right now, read from the package rather than BuildConfig. */
    val installedVersion: String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { "0" }

    /**
     * Set when the version now running is one this app downloaded, so the UI
     * can say so once. Read and cleared by whoever shows it.
     */
    var justInstalled: String? = null
        private set

    fun consumeJustInstalled(): String? = justInstalled.also { justInstalled = null }

    /** What is new in the version now running; null when GitHub can't say (no connection, or a newer one is out). */
    suspend fun installedRelease(): Release? = withContext(Dispatchers.IO) {
        runCatchingCancellable { fetchLatest() }.getOrNull()?.takeIf { it.versionName == installedVersion }
    }

    init {
        settleLastDownload()
    }

    /**
     * Works out what happened to the last APK this app downloaded.
     *
     * A download used to be forgotten the moment the process died: the file sat
     * in Downloads, the card went back to offering a fresh download of the same
     * bytes, and nothing anywhere said whether the install had worked. The
     * answer is knowable without asking anyone — compare what was downloaded
     * with what is now running.
     *
     * Installed: delete the file and say so. Still pending: offer the file we
     * already have rather than fetching it twice. Gone from disk: forget it.
     */
    private fun settleLastDownload() {
        val version = settings.string(SettingsStore.UPDATE_FILE_VERSION, "")
        if (version.isBlank()) return
        val id = settings.long(SettingsStore.UPDATE_DOWNLOAD_ID, -1L)

        if (!isNewer(version, installedVersion)) {
            // It is running. Nothing left to install, and no reason to keep a
            // hundred megabytes in Downloads.
            justInstalled = version
            removeDownload(id)
            forgetDownload()
            return
        }

        val uri = runCatching {
            context.getSystemService(DownloadManager::class.java)?.getUriForDownloadedFile(id)
        }.getOrNull()
        if (uri == null || !canRead(uri)) {
            // Still coming down (the app was closed mid-way): keep the record, download() picks it back up.
            val manager = context.getSystemService(DownloadManager::class.java)
            if (manager == null || poll(manager, id) !is Progress.Running) forgetDownload()
            return
        }
        _state.value = UpdateState.Downloaded(
            release = Release(version, "", "", settings.long(SettingsStore.UPDATE_FILE_SIZE, 0L)),
            uri = uri,
        )
    }

    private fun canRead(uri: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(uri)?.use { true } ?: false
    }.getOrDefault(false)

    private fun removeDownload(id: Long) {
        if (id <= 0) return
        runCatching { context.getSystemService(DownloadManager::class.java)?.remove(id) }
    }

    private fun forgetDownload() {
        settings.putString(SettingsStore.UPDATE_FILE_VERSION, "")
        settings.putLong(SettingsStore.UPDATE_DOWNLOAD_ID, -1L)
        settings.putLong(SettingsStore.UPDATE_FILE_SIZE, 0L)
    }

    /** Throws away a half-finished or unusable download. */
    private fun discardDownload() {
        removeDownload(settings.long(SettingsStore.UPDATE_DOWNLOAD_ID, -1L))
        forgetDownload()
    }

    /** For a file that will not install: throws it away and fetches the version again. */
    suspend fun startOver(release: Release) {
        discardDownload()
        download(release)
    }

    /**
     * @param manual true when a person tapped "Check for updates". A silent
     *   launch check has no business announcing that it found nothing.
     */
    suspend fun check(manual: Boolean = false) {
        if (_state.value is UpdateState.Downloading) return
        // Mero checks every time it comes to the front, but not more than twice an hour: opening and closing it
        // ten times is one question to GitHub, not ten.
        if (!manual && System.currentTimeMillis() - lastCheckAt < CHECK_EVERY_MS) return
        val before = _state.value
        lastCheckAt = System.currentTimeMillis()
        // An update already on offer stays on screen while GitHub is asked again, and if it can't be reached.
        if (before.release() == null) _state.value = UpdateState.Checking
        val result = withContext(Dispatchers.IO) { runCatchingCancellable { fetchLatest() } }
        if (_state.value is UpdateState.Downloading) return // begun meanwhile
        _state.value = result.fold(
            onSuccess = { release ->
                if (release != null && isNewer(release.versionName, installedVersion)) {
                    announce(release)
                }
                when {
                    release == null ->
                        if (manual) UpdateState.Failed("No releases published yet") else UpdateState.Idle
                    isNewer(release.versionName, installedVersion) -> {
                        // Already on disk from a previous run? Offer that
                        // rather than fetching the same hundred megabytes.
                        val held = _state.value as? UpdateState.Downloaded
                        if (held != null && held.release.versionName == release.versionName) {
                            held.copy(release = release)
                        } else {
                            UpdateState.Available(release)
                        }
                    }
                    manual -> UpdateState.UpToDate
                    else -> UpdateState.Idle
                }
            },
            onFailure = { error ->
                when {
                    before.release() != null -> _state.value
                    manual -> UpdateState.Failed(error.message ?: "Couldn't reach GitHub")
                    else -> UpdateState.Idle
                }
            },
        )
    }

    /** Wi-Fi (or any network the phone's owner is not paying per byte for). */
    private fun onUnmetered(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.let { !it.isActiveNetworkMetered } == true

    /**
     * Fetches a new version on its own, but only over an unmetered connection: a hundred megabytes of
     * someone's mobile data is not Mero's to spend. Does nothing unless [check] just found one waiting.
     * When it lands, says so outside the app, so the only thing left for the person is to tap Install.
     */
    suspend fun fetchInBackground() {
        val available = _state.value as? UpdateState.Available ?: return
        if (!onUnmetered()) return
        download(available.release, wifiOnly = true)
        (_state.value as? UpdateState.Downloaded)?.let { announce(available.release, ready = true) }
    }

    /** Hands the APK to Android's downloader, then polls it for progress. */
    suspend fun download(wanted: Release, wifiOnly: Boolean = false) {
        if (_state.value is UpdateState.Downloading) return
        val manager = context.getSystemService(DownloadManager::class.java)
        if (manager == null) {
            _state.value = UpdateState.Failed("This phone has no download manager.", wanted)
            return
        }
        _state.value = UpdateState.Downloading(wanted, 0f)
        // One found on disk at startup knows its version but not where it came from.
        val release = if (wanted.apkUrl.isNotBlank()) wanted else {
            withContext(Dispatchers.IO) { runCatchingCancellable { fetchLatest() } }.getOrNull() ?: run {
                _state.value = UpdateState.Failed("Couldn't reach GitHub.", wanted)
                return
            }
        }

        // Into the phone's own Downloads folder, not Mero's private one.
        // Installing straight from the card is the intended path, but if
        // anything goes wrong there — a permission declined, an OEM installer
        // being difficult — the file has to be somewhere a person can find it
        // in Files and tap. Android/data/com.mero/files is not that place.
        val fileName = "mero-" + release.versionName + ".apk"
        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("Mero " + release.versionName)
            .setDescription("Downloading update")
            .setMimeType(APK_MIME)
            .apply { if (wifiOnly) setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI) }
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)

        // The app was closed while this very version was coming down: carry on with that one.
        val earlier = settings.long(SettingsStore.UPDATE_DOWNLOAD_ID, -1L)
        val resumable = earlier > 0 &&
            settings.string(SettingsStore.UPDATE_FILE_VERSION, "") == release.versionName &&
            withContext(Dispatchers.IO) { poll(manager, earlier) } is Progress.Running
        val id = if (resumable) earlier else runCatching { manager.enqueue(request) }.getOrElse {
            _state.value = UpdateState.Failed(it.message ?: "Couldn't start the download.", release)
            return
        }
        // Written before the download finishes, so a process death mid-way
        // still leaves something to clean up rather than an orphan file.
        settings.putString(SettingsStore.UPDATE_FILE_VERSION, release.versionName)
        settings.putLong(SettingsStore.UPDATE_DOWNLOAD_ID, id)
        settings.putLong(SettingsStore.UPDATE_FILE_SIZE, release.sizeBytes)

        while (true) {
            val progress = withContext(Dispatchers.IO) { poll(manager, id) }
            when (progress) {
                null -> {
                    forgetDownload()
                    _state.value = UpdateState.Failed("The download was cancelled.", release)
                    return
                }
                is Progress.Running -> _state.value = UpdateState.Downloading(release, progress.fraction)
                is Progress.Done -> {
                    _state.value = UpdateState.Downloaded(release, progress.uri)
                    return
                }
                is Progress.Failed -> {
                    // A failed download leaves a partial file that will never
                    // install; forget it so the next attempt starts clean.
                    discardDownload()
                    _state.value = UpdateState.Failed(progress.reason, release)
                    return
                }
            }
            delay(POLL_MS)
        }
    }

    /**
     * Opens the system installer. Android refuses this for an app that has not
     * been allowed to install packages, so the first stop is that permission
     * screen — asking outright is clearer than an installer that silently
     * never appears.
     */
    fun install(uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permission = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(permission) }
            return
        }
        val installer = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(installer) }
            .onFailure { _state.value = UpdateState.Failed("Couldn't open the installer.", _state.value.release()) }
    }

    /**
     * Tells someone once, outside the app.
     *
     * The banner on Home only works for someone who opens Mero, and the people
     * most in need of an update are the ones who have not opened it in a
     * month. Said once per version: a notification that returns every launch
     * is one people learn to swipe away without reading.
     */
    private fun announce(release: Release, ready: Boolean = false) {
        if (!settings.boolean("toggle_" + SettingsStore.NOTE_UPDATES, true)) return
        if (!ready && settings.string(SettingsStore.UPDATE_NOTIFIED_VERSION, "") == release.versionName) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(
                    UPDATE_CHANNEL,
                    "Updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = "Tells you when a new version of Mero is out" },
            )
            // Straight to the update's sheet, not the front of the app with something to find.
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent()
                    .setClassName(context, "com.mero.MainActivity")
                    .putExtra(EXTRA_OPEN_UPDATE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val headline = updateHeadline(release.notes)
            val notification = Notification.Builder(context, UPDATE_CHANNEL)
                .setSmallIcon(com.mero.R.drawable.ic_stat_mero)
                .setContentTitle("Mero " + release.versionName + (if (ready) " is ready to install" else " is here 🎉"))
                .setContentText(
                    if (ready) "Already downloaded. Tap to install." else headline ?: "Tap to update. Your music and playlists stay as they are.",
                )
                .setStyle(
                    Notification.BigTextStyle().bigText(
                        (headline?.let { it + "\n\n" } ?: "") +
                            (if (ready) "It downloaded on Wi-Fi. Tap Install, and your music, playlists and downloads stay as they are."
                            else "Tap Update to get it. Your music, playlists and downloads stay as they are."),
                    ),
                )
                .addAction(
                    Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(context, android.R.drawable.stat_sys_download),
                        if (ready) "Install" else "Update",
                        open,
                    ).build(),
                )
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            manager.notify(UPDATE_NOTIFICATION_ID, notification)
            settings.putString(SettingsStore.UPDATE_NOTIFIED_VERSION, release.versionName)
        }
    }

    private fun fetchLatest(): Release? {
        val connection = (URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection).apply {
            // GitHub rejects a request without one, with a 403 that reads like
            // a rate limit and is not.
            setRequestProperty("User-Agent", "Mero")
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 10_000
            readTimeout = 10_000
        }
        try {
            if (connection.responseCode == 404) return null
            if (connection.responseCode !in 200..299) {
                error("GitHub returned HTTP " + connection.responseCode)
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return parseRelease(body, Build.SUPPORTED_ABIS.orEmpty().toList())
        } finally {
            connection.disconnect()
        }
    }

    private fun poll(manager: DownloadManager, id: Long): Progress? {
        val cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return null
        cursor.use {
            if (!it.moveToFirst()) return null
            val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            return when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val uri = manager.getUriForDownloadedFile(id)
                    if (uri == null) {
                        Progress.Failed("The download finished but the file is missing.")
                    } else {
                        Progress.Done(uri)
                    }
                }

                DownloadManager.STATUS_FAILED ->
                    Progress.Failed(downloadProblem(it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))))

                else -> {
                    val soFar =
                        it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total =
                        it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    Progress.Running(if (total > 0) (soFar.toFloat() / total).coerceIn(0f, 1f) else 0f)
                }
            }
        }
    }

    private sealed interface Progress {
        data class Running(val fraction: Float) : Progress
        data class Done(val uri: Uri) : Progress
        data class Failed(val reason: String) : Progress
    }

    private companion object {
        const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/SoujanyaDasRoy/Mero/releases/latest"
        const val APK_MIME = "application/vnd.android.package-archive"
        const val POLL_MS = 400L
        const val UPDATE_CHANNEL = "mero-updates"
        const val UPDATE_NOTIFICATION_ID = 4201
    }
}

/** Where the repository lives, so the UI can link to it. */
const val MERO_SOURCE_URL = "https://github.com/SoujanyaDasRoy/Mero"

data class Release(
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val fraction: Float) : UpdateState
    data class Downloaded(
        val release: Release,
        val uri: Uri,
    ) : UpdateState
    /** [release] when it was that version's download that failed: it is still on offer, to try again. */
    data class Failed(val message: String, val release: Release? = null) : UpdateState
}

/** The update on offer, whatever state it is in; null when there is none. */
fun UpdateState.release(): Release? = when (this) {
    is UpdateState.Available -> release
    is UpdateState.Downloading -> release
    is UpdateState.Downloaded -> release
    is UpdateState.Failed -> release
    else -> null
}

/* ---- The parts worth testing, kept free of Android ---- */

@Serializable
private data class GithubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val assets: List<GithubAsset> = emptyList(),
)

@Serializable
private data class GithubAsset(
    val name: String = "",
    val size: Long = 0,
    @SerialName("browser_download_url") val url: String = "",
)

private val updateJson = Json { ignoreUnknownKeys = true }

/**
 * Turns GitHub's release JSON into the one asset this phone should install.
 *
 * Mero ships a split APK per architecture, so the right file depends on the
 * device: handing an arm64 phone the x86 build produces an install failure
 * with no useful explanation. [abis] comes from `Build.SUPPORTED_ABIS`, most
 * preferred first.
 */
fun parseRelease(body: String, abis: List<String>): Release? {
    val release = runCatching { updateJson.decodeFromString<GithubRelease>(body) }.getOrNull()
        ?: return null
    if (release.draft) return null
    val apks = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    if (apks.isEmpty()) return null

    // Matched on a whole name segment before falling back to a loose contains:
    // "x86" is a substring of "x86_64", so a 32-bit device could otherwise be
    // handed the 64-bit build by nothing more than asset ordering.
    val asset = abis.firstNotNullOfOrNull { abi -> apks.firstOrNull { it.name.hasAbiSegment(abi) } }
        ?: abis.firstNotNullOfOrNull { abi -> apks.firstOrNull { it.name.contains(abi, true) } }
        ?: apks.firstOrNull { it.name.contains("universal", true) }
        ?: apks.first()

    // The installer is about to be handed whatever this points at. GitHub
    // serves release assets from github.com and redirects to its own storage;
    // anything else in this field is not a Mero release.
    if (!isGithubAsset(asset.url)) return null

    val version = release.tagName.removePrefix("v").trim()
    return Release(
        versionName = version.ifBlank { release.name.trim() },
        notes = release.body.trim(),
        apkUrl = asset.url,
        sizeBytes = asset.size,
    )
}

internal fun isGithubAsset(url: String): Boolean {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.host == "github.com"
}

/**
 * True when [candidate] is a later version than [installed].
 *
 * Compared number by number rather than as text, because "1.10.0" sorts before
 * "1.9.0" as a string — which would strand everyone on the older build the
 * first time a minor version reaches double digits.
 */
fun isNewer(candidate: String, installed: String): Boolean {
    val left = versionParts(candidate)
    val right = versionParts(installed)
    if (left.isEmpty()) return false
    for (index in 0 until maxOf(left.size, right.size)) {
        val a = left.getOrElse(index) { 0 }
        val b = right.getOrElse(index) { 0 }
        if (a != b) return a > b
    }
    return false
}

/**
 * True when [abi] appears in the filename as a whole part of it.
 *
 * Split on "-" and "." only, never "_": "x86_64" is one ABI name, and breaking
 * it apart would make an x86_64 filename look like it contains "x86". Some ABI
 * names contain a hyphen themselves ("arm64-v8a"), which the delimited
 * contains-checks cover.
 */
private fun String.hasAbiSegment(abi: String): Boolean =
    split('-', '.').any { it.equals(abi, ignoreCase = true) } ||
        contains("-$abi-", ignoreCase = true) ||
        contains("-$abi.", ignoreCase = true)

private fun versionParts(version: String): List<Int> =
    version.trim().removePrefix("v")
        .takeWhile { it.isDigit() || it == '.' }
        .split(".")
        .mapNotNull { it.toIntOrNull() }

/**
 * The first real line of the release notes, as plain words for a
 * notification: markdown bold, links and headings removed, and cut short
 * before it runs past what a notification shows.
 */
internal fun updateHeadline(notes: String): String? {
    val line = notes.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("---") }
        ?: return null
    val plain = plainWords(line)
    if (plain.isEmpty()) return null
    return if (plain.length <= 140) plain else plain.take(137).trimEnd() + "…"
}

private fun plainWords(markdown: String): String = markdown
    .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
    .replace("**", "")
    .replace("`", "")
    .trim()

/**
 * The release notes as a short list: each bullet's bold lead (or the whole bullet, without one), in plain words.
 * Notes with no list give their headline.
 */
fun releaseHighlights(notes: String): List<String> {
    val bullets = mutableListOf<String>()
    var inBullet = false
    for (line in notes.lineSequence().map(String::trim)) {
        when {
            line.startsWith("- ") || line.startsWith("* ") -> { bullets += line.drop(2); inBullet = true }
            line.isEmpty() || line.startsWith("#") -> inBullet = false
            inBullet -> bullets[bullets.lastIndex] += " $line"
        }
    }
    val lead = Regex("""^\*\*(.+?)\*\*""")
    return bullets.map { b -> lead.find(b)?.let { plainWords(it.groupValues[1]).trimEnd('.') } ?: plainWords(b) }
        .filter(String::isNotEmpty)
        .ifEmpty { listOfNotNull(updateHeadline(notes)) }
}

/** Why Android's downloader gave up, in words. [reason] is DownloadManager's, or an HTTP status. */
internal fun downloadProblem(reason: Int): String = when (reason) {
    DownloadManager.ERROR_INSUFFICIENT_SPACE -> "There isn't enough space on this phone."
    DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_CANNOT_RESUME -> "The connection dropped."
    else -> "The download didn't finish."
}

/**
 * Checks for a new Mero twice a day with the app closed. Without it the
 * notification only ever came from opening Mero — which is exactly what the
 * people who most need an update are not doing. Announces once per version
 * (UpdateRepository.announce); otherwise silent.
 */
class UpdateCheckWorker(context: Context, params: androidx.work.WorkerParameters) :
    androidx.work.CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val updates = (applicationContext as com.mero.MeroApplication).container.updateRepository
        updates.check()
        updates.fetchInBackground()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            runCatching {
                androidx.work.WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    "update-check",
                    androidx.work.ExistingPeriodicWorkPolicy.KEEP,
                    androidx.work.PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, java.util.concurrent.TimeUnit.HOURS)
                        .setConstraints(
                            androidx.work.Constraints.Builder()
                                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                                .build(),
                        )
                        .build(),
                )
            }.onFailure { android.util.Log.w("MeroUpdates", "could not schedule update checks", it) }
        }
    }
}

private const val CHECK_EVERY_MS = 30 * 60 * 1000L

/** Set on the update notification's intent: open the update's sheet. */
const val EXTRA_OPEN_UPDATE = "com.mero.OPEN_UPDATE"
