package app.lawnchair.ui.preferences.about

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.util.getApkVersionComparison
import com.android.launcher3.BuildConfig
import com.android.launcher3.Utilities
import java.io.File
import java.io.IOException
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.outputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Origami: the in-app updater. Checks dawnofwar911/origami's releases (public, read without a
 * token) on the chosen update channel ([UpdateChannel]: the newest stable v* release, or the
 * rolling "fold-nightly" pre-release; see [UpdateChannels]) for a newer Origami build, downloads
 * the APK and hands it to the system installer. The APK is signed with the same CI key, so it
 * installs over this one in place.
 *
 * One instance per process ([getInstance]) so About, the daily check and the notification share
 * one state. Every failure (offline, rate limited, bad asset) ends in [UpdateState.Failed] and a
 * log line under [TAG]; nothing throws out of here.
 */
class NightlyBuildsRepository(
    val applicationContext: Context,
    val api: GitHubService,
) {
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checkMutex = Mutex()

    val updateState: StateFlow<UpdateState>
        field = MutableStateFlow<UpdateState>(UpdateState.Hidden)

    /** Install as soon as the download finishes (started from the update notification). */
    @Volatile
    private var installWhenDownloaded = false

    /** An install waiting for the "install unknown apps" permission. */
    @Volatile
    private var pendingInstall: File? = null

    /** The download under way, stopped when the update channel is switched. */
    @Volatile
    private var downloadJob: Job? = null

    /** The last Updates sheet notes per channel, so the sheet opens instantly the next time. */
    private val notesCache = UpdateNotesSheet.Cache()

    fun checkForUpdate(withChangelog: Boolean = true) {
        coroutineScope.launch {
            runCheck(withChangelog)
        }
    }

    /**
     * The update channel was switched: forget an update found (or downloaded) on the other
     * channel (a download under way is stopped) and check the new one now.
     */
    fun onChannelChanged(channel: UpdateChannel) {
        coroutineScope.launch {
            // A download from the other channel is stopped and its file dropped
            downloadJob?.cancelAndJoin()
            downloadJob = null
            val state = updateState.value
            if (state is UpdateState.Downloaded) {
                runCatching { state.file.delete() }
            }
            installWhenDownloaded = false
            updateState.update { UpdateState.Hidden }
            Log.i(TAG, "channel -> $channel: checking")
            runCheck(withChangelog = true, channelOverride = channel)
        }
    }

    private suspend fun currentChannel(): UpdateChannel =
        runCatching { PreferenceManager2.getInstance(applicationContext).updateChannel.get().first() }
            .getOrDefault(UpdateChannel.DEFAULT)

    /**
     * Checks once and returns the result. Safe to call from any coroutine; concurrent calls wait
     * for each other. A download in progress or a finished download is kept, not replaced.
     */
    suspend fun runCheck(withChangelog: Boolean, channelOverride: UpdateChannel? = null): UpdateState = checkMutex.withLock {
        val before = updateState.value
        if (before is UpdateState.Downloading || before is UpdateState.Downloaded) return before
        updateState.update { UpdateState.Checking }
        val result = try {
            val channel = channelOverride ?: currentChannel()
            val currentBuild = currentBuildNumber()
            val currentSha = BuildConfig.COMMIT_HASH
            val candidate: UpdateChannels.Candidate?
            val stableExists: Boolean
            var stableReleases: List<GitHubRelease> = emptyList()
            if (channel == UpdateChannel.NIGHTLY) {
                val release = api.getOrigamiNightly()
                candidate = UpdateChannels.candidateOf(release)
                stableExists = false
                if (candidate == null) Log.w(TAG, "fold-nightly has no Origami APK: ${release.assets.map { it.name }}")
            } else {
                val releases = api.getOrigamiReleases()
                stableReleases = releases
                candidate = UpdateChannels.newestStable(releases)
                stableExists = releases.any(UpdateChannels::isStable)
                if (candidate == null && stableExists) {
                    Log.w(TAG, "no stable release has an Origami APK: ${releases.filter(UpdateChannels::isStable).map { it.tagName }}")
                }
            }
            val decision = UpdateChannels.decide(channel, candidate, currentBuild, currentSha, stableExists)
            Log.i(
                TAG,
                "check ($channel): installed build=$currentBuild sha=$currentSha, latest " +
                    "${candidate?.let { "${it.tag} build=${it.build.build} sha=${it.build.sha} asset=${it.asset.name}" } ?: "none"}" +
                    " -> ${decision.javaClass.simpleName}",
            )
            when (decision) {
                is UpdateChannels.Decision.Offer -> {
                    val latest = decision.candidate
                    UpdateState.Available(
                        name = latest.asset.name,
                        url = latest.asset.browserDownloadUrl,
                        changelogState = if (withChangelog) {
                            val version = OrigamiVersion.stableOfferVersion(channel, latest.tag).orEmpty()
                            if (channel == UpdateChannel.STABLE) {
                                // The release notes of each stable release since the installed build
                                ChangelogState(
                                    releases = UpdateNotes.stableReleases(stableReleases, currentBuild, latest),
                                    stable = true,
                                    currentBuildNumber = currentBuild,
                                    latestBuildNumber = latest.build.build,
                                    latestVersion = version,
                                )
                            } else {
                                getChangesSinceCurrentVersion(currentSha, latest.build.sha)?.let {
                                    ChangelogState(
                                        changes = it,
                                        currentBuildNumber = currentBuild,
                                        latestBuildNumber = latest.build.build,
                                        latestVersion = version,
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        expectedSha256 = latest.asset.sha256Hash,
                        buildNumber = latest.build.build,
                        commit = latest.build.sha,
                        channel = channel,
                        tag = latest.tag,
                    )
                }
                UpdateChannels.Decision.UpToDate -> UpdateState.UpToDate
                is UpdateChannels.Decision.AheadOfStable -> UpdateState.AheadOfStable(decision.stableTag, decision.stableBuild)
                UpdateChannels.Decision.NoStableRelease -> UpdateState.NoStableRelease
                UpdateChannels.Decision.NoApk -> UpdateState.Failed
            }
        } catch (e: IOException) {
            Log.w(TAG, "check failed: offline or network error (${e.message})")
            UpdateState.Failed
        } catch (e: Exception) {
            // HttpException (403 rate limit, 404), JSON changes, anything else
            Log.w(TAG, "check failed: ${e.javaClass.simpleName}: ${e.message}")
            UpdateState.Failed
        }
        // The notes the check fetched open the sheet instantly later
        (result as? UpdateState.Available)?.changelogState?.let { notesCache.put(notesKey(result), it) }
        updateState.update { result }
        result
    }

    private fun notesKey(offer: UpdateState.Available) = UpdateNotesSheet.Key(
        channel = offer.channel,
        fromBuild = currentBuildNumber(),
        fromSha = BuildConfig.COMMIT_HASH,
        toTag = offer.tag,
        toBuild = offer.buildNumber,
        toSha = offer.commit,
    )

    /**
     * The Updates sheet's notes for [offer], loaded BEFORE the sheet opens (the tapped row shows
     * progress meanwhile), so the sheet opens once at its full height: the check's own notes, the
     * cached ones, or a fetch of at most [UpdateNotesSheet.FETCH_TIMEOUT_MS] (the daily check
     * fetches none); then this channel's last notes, or none (the sheet's offline line).
     */
    suspend fun notesForSheet(offer: UpdateState.Available): UpdateNotesSheet.Outcome {
        val outcome = UpdateNotesSheet.load(notesKey(offer), notesCache, known = offer.changelogState) {
            fetchNotes(offer)
        }
        Log.i(TAG, "sheet notes (${offer.channel}, build ${offer.buildNumber}): ${outcome.javaClass.simpleName}")
        val notes = outcome.notes
        if (outcome is UpdateNotesSheet.Outcome.Fresh && offer.changelogState == null && notes != null) {
            updateState.update { if (it == offer) offer.copy(changelogState = notes) else it }
        }
        return outcome
    }

    /** The notes between the installed build and [offer], from GitHub; null when it can't answer. */
    private suspend fun fetchNotes(offer: UpdateState.Available): ChangelogState? = withContext(Dispatchers.IO) {
        val currentBuild = currentBuildNumber()
        val version = OrigamiVersion.stableOfferVersion(offer.channel, offer.tag).orEmpty()
        if (offer.channel == UpdateChannel.STABLE) {
            val releases = api.getOrigamiReleases()
            val latest = releases.firstOrNull { it.tagName == offer.tag }?.let(UpdateChannels::candidateOf)
                ?: return@withContext null
            ChangelogState(
                releases = UpdateNotes.stableReleases(releases, currentBuild, latest),
                stable = true,
                currentBuildNumber = currentBuild,
                latestBuildNumber = latest.build.build,
                latestVersion = version,
            )
        } else {
            getChangesSinceCurrentVersion(BuildConfig.COMMIT_HASH, offer.commit)?.let {
                ChangelogState(
                    changes = it,
                    currentBuildNumber = currentBuild,
                    latestBuildNumber = offer.buildNumber,
                    latestVersion = version,
                )
            }
        }
    }

    fun downloadUpdate() {
        val currentState = updateState.value
        if (currentState !is UpdateState.Available) return
        downloadJob = coroutineScope.launch { download(currentState) }
    }

    /**
     * From the update notification: check if needed, download, then open the installer.
     */
    fun downloadAndInstall() {
        downloadJob = coroutineScope.launch {
            try {
                when (val state = updateState.value) {
                    is UpdateState.Downloaded -> installOnMain(state.file)
                    is UpdateState.Downloading -> {
                        installWhenDownloaded = true
                    }
                    else -> {
                        val available = (state as? UpdateState.Available)
                            ?: (runCheck(withChangelog = false) as? UpdateState.Available)
                        if (available == null) {
                            Log.i(TAG, "download+install: no update to install")
                            return@launch
                        }
                        installWhenDownloaded = true
                        download(available)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "download+install failed", e)
                updateState.update { UpdateState.Failed }
            }
        }
    }

    private suspend fun download(available: UpdateState.Available) {
        updateState.update { UpdateState.Downloading(0f) }
        val file = try {
            downloadApk(available.url, available.expectedSha256) { progress ->
                updateState.update { UpdateState.Downloading(progress) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "download failed", e)
            null
        }
        if (!currentCoroutineContext().isActive) {
            Log.i(TAG, "download of ${available.name} stopped (update channel switched)")
            return
        }
        if (file == null) {
            installWhenDownloaded = false
            updateState.update { UpdateState.Failed }
            return
        }
        Log.i(TAG, "downloaded ${available.name} (build ${available.buildNumber})")
        updateState.update { UpdateState.Downloaded(file, available) }
        if (installWhenDownloaded) {
            installWhenDownloaded = false
            installOnMain(file)
        }
    }

    private suspend fun installOnMain(file: File) {
        withContext(Dispatchers.Main) { installUpdate(file) }
    }

    fun installUpdate(file: File, forceInstall: Boolean = false) {
        try {
            if (!file.exists()) {
                Log.w(TAG, "install: downloaded APK is gone")
                updateState.update { UpdateState.Hidden }
                return
            }
            if (!forceInstall && applicationContext.isApkMajorVersionNewer(file)) {
                updateState.update { UpdateState.MajorUpdate(file) }
                return
            }
            if (!applicationContext.hasInstallPermission()) {
                // The system asks to allow installs from Origami; About retries on return.
                Log.i(TAG, "install: asking for the install unknown apps permission")
                pendingInstall = file
                applicationContext.requestInstallPermission()
                return
            }
            pendingInstall = null
            val uri = FileProvider.getUriForFile(
                applicationContext,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            Log.i(TAG, "install: opening the system installer")
            applicationContext.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "install failed", e)
            updateState.update { UpdateState.Failed }
        }
    }

    /** Called when About comes back to the front: finishes an install that waited for permission. */
    fun onResumed() {
        val file = pendingInstall ?: return
        if (applicationContext.hasInstallPermission()) {
            installUpdate(file, forceInstall = true)
        }
    }

    fun resetToDownloaded(file: File) {
        updateState.update { UpdateState.Downloaded(file) }
    }

    /**
     * Nightly: one entry per pull request merged into main (and per direct commit on main) between
     * the installed build and the offered one ([UpdateNotes.nightlyEntries]), from GitHub's compare
     * API, else main's newest commits; null when GitHub can't answer (offline, rate limited), which
     * the sheet says.
     */
    private suspend fun getChangesSinceCurrentVersion(
        currentCommitHash: String,
        latestSha: String,
    ): List<UpdateNotes.Change>? {
        return try {
            if (latestSha.isNotEmpty() && currentCommitHash.isNotEmpty()) {
                val compare = runCatching {
                    api.compareCommits(ORIGAMI_OWNER, ORIGAMI_REPO, currentCommitHash, latestSha)
                }.getOrNull()
                if (compare != null && compare.commits.isNotEmpty()) {
                    return UpdateNotes.nightlyEntries(compare.commits, latestSha, currentCommitHash)
                }
            }
            // Installed from a build GitHub can't compare (a local build) or compare failed:
            // main's newest commits, down to the installed one when it's among them
            val commits = api.getRepositoryCommits(ORIGAMI_OWNER, ORIGAMI_REPO, ORIGAMI_BRANCH)
            UpdateNotes.nightlyEntries(commits, latestSha.ifEmpty { commits.firstOrNull()?.sha.orEmpty() }, currentCommitHash)
        } catch (e: Exception) {
            Log.w(TAG, "changelog unavailable: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private suspend fun downloadApk(url: String, expectedSha256: String?, onProgress: (Float) -> Unit): File? {
        return try {
            val cacheDir = applicationContext.cacheDir
            val apkDirPath = cacheDir.toPath().resolve("updates").createDirectories()
            val apkFilePath = apkDirPath.resolve("Origami-update.apk").apply { deleteIfExists() }

            val responseBody = api.downloadFile(url)
            val totalBytes = responseBody.contentLength().toFloat()

            val messageDigest = java.security.MessageDigest.getInstance("SHA-256")

            responseBody.byteStream().use { input ->
                apkFilePath.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var bytesDownloaded = 0L
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, bytesRead)
                        messageDigest.update(buffer, 0, bytesRead)
                        bytesDownloaded += bytesRead
                        if (totalBytes > 0) onProgress((bytesDownloaded / totalBytes).coerceIn(0f, 1f))
                    }
                }
            }
            if (expectedSha256 != null) {
                val computedHash = messageDigest.digest().joinToString("") { "%02x".format(it) }
                if (!computedHash.equals(expectedSha256, ignoreCase = true)) {
                    Log.e(TAG, "SHA256 verification failed. Expected: $expectedSha256, Got: $computedHash")
                    apkFilePath.deleteIfExists()
                    return null
                }
                Log.d(TAG, "SHA256 verification passed: $computedHash")
            }

            apkFilePath.toFile()
        } catch (e: Exception) {
            Log.w(TAG, "APK download failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    companion object {
        const val TAG = "FoldUpdate"

        private const val ORIGAMI_OWNER = "dawnofwar911"
        private const val ORIGAMI_REPO = "origami"
        private const val ORIGAMI_BRANCH = "main"

        @Volatile
        private var instance: NightlyBuildsRepository? = null

        fun getInstance(context: Context): NightlyBuildsRepository =
            instance ?: synchronized(this) {
                instance ?: NightlyBuildsRepository(
                    applicationContext = context.applicationContext,
                    api = gitHubApiRetrofit.create(GitHubService::class.java),
                ).also { instance = it }
            }

        /** The CI run number this build came from (GITHUB_RUN_NUMBER); 0 for a local build. */
        fun currentBuildNumber(): Int = BuildConfig.BUILD_NUMBER
    }
}

private fun Context.hasInstallPermission(): Boolean {
    return if (Utilities.ATLEAST_O) {
        packageManager.canRequestPackageInstalls()
    } else {
        true
    }
}

private fun Context.requestInstallPermission() {
    if (Utilities.ATLEAST_O) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:$packageName".toUri(),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }
}

/**
 * Checks if the downloaded APK file has a higher Major (AA) version than the currently
 * installed build.
 */
private fun Context.isApkMajorVersionNewer(apkFile: File): Boolean {
    val (currentParsed, apkParsed) = getApkVersionComparison(apkFile) ?: return false

    val apkMajor = apkParsed[0]
    val currentMajor = currentParsed[0]

    Log.d(NightlyBuildsRepository.TAG, "Current Major: $currentMajor, APK Major: $apkMajor")

    return apkMajor > currentMajor
}

