package app.lawnchair.ui.preferences.about

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.lawnchair.util.getApkVersionComparison
import com.android.launcher3.BuildConfig
import com.android.launcher3.Utilities
import java.io.File
import java.io.IOException
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.outputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Origami: the in-app updater. Checks the rolling "fold-nightly" release of
 * dawnofwar911/fold-launcher (public, read without a token) for a newer Origami build, downloads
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

    fun checkForUpdate(withChangelog: Boolean = true) {
        coroutineScope.launch {
            runCheck(withChangelog)
        }
    }

    /**
     * Checks once and returns the result. Safe to call from any coroutine; concurrent calls wait
     * for each other. A download in progress or a finished download is kept, not replaced.
     */
    suspend fun runCheck(withChangelog: Boolean): UpdateState = checkMutex.withLock {
        val before = updateState.value
        if (before is UpdateState.Downloading || before is UpdateState.Downloaded) return before
        updateState.update { UpdateState.Checking }
        val result = try {
            val release = api.getOrigamiNightly()
            val asset = release.assets.firstOrNull { isOrigamiApk(it.name) }
            val latest = asset?.let { parseAssetName(it.name) }
            if (asset == null || latest == null) {
                Log.w(TAG, "fold-nightly has no Origami APK: ${release.assets.map { it.name }}")
                UpdateState.Failed
            } else {
                val currentBuild = currentBuildNumber()
                val currentSha = BuildConfig.COMMIT_HASH
                val newer = isNewer(latest.build, latest.sha, currentBuild, currentSha)
                Log.i(
                    TAG,
                    "check: installed build=$currentBuild sha=$currentSha, latest build=${latest.build} " +
                        "sha=${latest.sha} asset=${asset.name} -> ${if (newer) "update" else "up to date"}",
                )
                if (newer) {
                    UpdateState.Available(
                        name = asset.name,
                        url = asset.browserDownloadUrl,
                        changelogState = if (withChangelog) {
                            getCommitsSinceCurrentVersion(currentSha)?.let {
                                ChangelogState(
                                    commits = it,
                                    currentBuildNumber = currentBuild,
                                    latestBuildNumber = latest.build,
                                )
                            }
                        } else {
                            null
                        },
                        expectedSha256 = asset.sha256Hash,
                        buildNumber = latest.build,
                        commit = latest.sha,
                    )
                } else {
                    UpdateState.UpToDate
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "check failed: offline or network error (${e.message})")
            UpdateState.Failed
        } catch (e: Exception) {
            // HttpException (403 rate limit, 404), JSON changes, anything else
            Log.w(TAG, "check failed: ${e.javaClass.simpleName}: ${e.message}")
            UpdateState.Failed
        }
        updateState.update { result }
        result
    }

    fun downloadUpdate() {
        val currentState = updateState.value
        if (currentState !is UpdateState.Available) return
        coroutineScope.launch { download(currentState) }
    }

    /**
     * From the update notification: check if needed, download, then open the installer.
     */
    fun downloadAndInstall() {
        coroutineScope.launch {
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
        if (file == null) {
            installWhenDownloaded = false
            updateState.update { UpdateState.Failed }
            return
        }
        Log.i(TAG, "downloaded ${available.name} (build ${available.buildNumber})")
        updateState.update { UpdateState.Downloaded(file) }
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

    private suspend fun getCommitsSinceCurrentVersion(currentCommitHash: String): List<GitHubCommit>? {
        return try {
            val commits = api.getRepositoryCommits(ORIGAMI_OWNER, ORIGAMI_REPO, ORIGAMI_BRANCH)
            val currentIndex = commits.indexOfFirst { it.sha.startsWith(currentCommitHash) }
            if (currentIndex > 0) {
                commits.take(currentIndex)
            } else {
                // Installed from a pull request build (its merge commit isn't on 16-dev) or too old
                commits.take(MAX_FALLBACK_COMMITS)
            }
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

    data class BuildId(val build: Int, val sha: String)

    companion object {
        const val TAG = "FoldUpdate"

        private const val ORIGAMI_OWNER = "dawnofwar911"
        private const val ORIGAMI_REPO = "fold-launcher"
        private const val ORIGAMI_BRANCH = "16-dev"

        // Origami-16-dev-152-a8d8a44.apk (older builds: FoldLauncher-16-dev-151-f70b574.apk)
        private val ASSET_RE = Regex("""^(?:Origami|FoldLauncher)-.*-(\d+)-([0-9a-fA-F]{7,40})\.apk$""")

        @Volatile
        private var instance: NightlyBuildsRepository? = null

        fun getInstance(context: Context): NightlyBuildsRepository =
            instance ?: synchronized(this) {
                instance ?: NightlyBuildsRepository(
                    applicationContext = context.applicationContext,
                    api = gitHubApiRetrofit.create(GitHubService::class.java),
                ).also { instance = it }
            }

        fun isOrigamiApk(name: String) = ASSET_RE.matches(name)

        fun parseAssetName(name: String): BuildId? {
            val match = ASSET_RE.matchEntire(name) ?: return null
            val build = match.groupValues[1].toIntOrNull() ?: return null
            return BuildId(build, match.groupValues[2].lowercase())
        }

        /** The CI run number in "16.Dev.(#152)"; 0 for a local build ("16.Dev.(a8d8a44)"). */
        fun currentBuildNumber(): Int = BuildConfig.VERSION_DISPLAY_NAME
            .substringAfterLast("#", "")
            .removeSuffix(")")
            .toIntOrNull() ?: 0

        /**
         * Newer only when it's a different commit and, for a CI build, a later run of the same
         * workflow (pull request builds share the run numbers, so a newer PR build installed
         * isn't offered an older nightly).
         */
        fun isNewer(latestBuild: Int, latestSha: String, currentBuild: Int, currentSha: String): Boolean {
            val sameCommit = currentSha.isNotEmpty() &&
                (latestSha.startsWith(currentSha.lowercase()) || currentSha.lowercase().startsWith(latestSha))
            if (sameCommit) return false
            return currentBuild == 0 || latestBuild > currentBuild
        }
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

private const val MAX_FALLBACK_COMMITS = 30
