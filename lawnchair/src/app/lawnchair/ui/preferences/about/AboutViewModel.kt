package app.lawnchair.ui.preferences.about

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AboutViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private val prefs: PreferenceManager = PreferenceManager.getInstance(application)
    private val prefs2: PreferenceManager2 = PreferenceManager2.getInstance(application)

    // Origami: the process-wide updater (shared with the daily check and its notification)
    private val nightlyBuildsRepository = NightlyBuildsRepository.getInstance(application)

    val uiState: StateFlow<AboutUiState>
        field = MutableStateFlow(AboutUiState())

    val updateState = nightlyBuildsRepository.updateState

    /** Origami: About shows "Check for updates" (fold build only). */
    val updatesSupported: Boolean = OrigamiUpdater.isSupported

    init {
        uiState.update {
            it.copy(
                versionName = if (prefs.hideVersionInfo.get()) {
                    prefs.pseudonymVersion.get() + " (pseudonym)"
                } else {
                    BuildConfig.VERSION_NAME
                },
                commitHash = BuildConfig.COMMIT_HASH,
                topLinks = topLinks(UpdateChannel.DEFAULT, null),
                bottomLinks = bottomLinks,
            )
        }

        // Origami: "Latest build" follows the update channel (Stable: newest stable release, Nightly: fold-nightly)
        viewModelScope.launch {
            combine(prefs2.updateChannel.get(), nightlyBuildsRepository.updateState) { channel, state ->
                channel to knownStableTag(state)
            }.distinctUntilChanged().collect { (channel, stableTag) ->
                uiState.update { it.copy(topLinks = topLinks(channel, stableTag)) }
            }
        }

        if (updatesSupported) {
            viewModelScope.launch {
                nightlyBuildsRepository.updateState.collect { state ->
                    uiState.update { it.copy(updateState = state) }
                }
            }
            // Opening About checks once when automatic checks are on (unless a download is under way)
            val state = nightlyBuildsRepository.updateState.value
            val idle = state is UpdateState.Hidden || state is UpdateState.UpToDate || state is UpdateState.Failed ||
                state is UpdateState.AheadOfStable || state is UpdateState.NoStableRelease
            if (idle && runCatching { prefs2.autoUpdaterNightly.firstCached() }.getOrDefault(false)) {
                nightlyBuildsRepository.checkForUpdate()
            }
        }
    }

    fun checkForUpdate() {
        nightlyBuildsRepository.checkForUpdate()
    }

    fun downloadUpdate() {
        nightlyBuildsRepository.downloadUpdate()
    }

    /** From the update notification: download if needed, then open the installer. */
    fun downloadAndInstall() {
        nightlyBuildsRepository.downloadAndInstall()
    }

    fun installUpdate(file: File, forceInstall: Boolean = false) {
        nightlyBuildsRepository.installUpdate(file, forceInstall)
    }

    fun resetToDownloaded(file: File) {
        nightlyBuildsRepository.resetToDownloaded(file)
    }

    fun onResumed() {
        nightlyBuildsRepository.onResumed()
    }

    companion object {
        // Origami: its own links. Lawnchair is credited and linked under Credits (About.kt).
        private fun topLinks(channel: UpdateChannel, stableTag: String?) = listOf(
            Link(
                iconResId = R.drawable.ic_github,
                labelResId = R.string.origami_source_code,
                url = OrigamiVersion.REPO_URL,
            ),
            Link(
                iconResId = R.drawable.ic_new_releases,
                labelResId = R.string.origami_latest_build,
                url = OrigamiVersion.latestBuildUrl(channel, stableTag),
            ),
        )

        /** The newest stable release's tag when the last check found one. */
        private fun knownStableTag(state: UpdateState): String? = when (state) {
            is UpdateState.Available -> state.tag.takeIf { state.channel == UpdateChannel.STABLE }
            is UpdateState.AheadOfStable -> state.stableTag
            else -> null
        }

        private val bottomLinks = emptyList<Link>()
    }
}
