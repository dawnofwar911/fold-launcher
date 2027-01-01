package app.lawnchair.ui.preferences.about

/**
 * Origami: how the installed build names itself in the app, and where "Latest build" points.
 *
 * - A stable release (built by .github/workflows/fold-release.yml from a v* tag, so
 *   BuildConfig.IS_STABLE_RELEASE is true and versionName is the tag without "v") shows only its
 *   version: "Version 1.0.0", "Installed: 1.0.0". No commit hash anywhere in the app.
 * - Every other build (fold-nightly, pull request builds, local builds) keeps the build number and
 *   commit: "0.1.0-6a2f580 (268)".
 *
 * Pure logic (no Android), so the JVM unit tests (fold/tests) cover it; [current] reads BuildConfig.
 */
object OrigamiVersion {
    const val REPO_URL = "https://github.com/dawnofwar911/origami"
    const val NIGHTLY_URL = "$REPO_URL/releases/tag/${UpdateChannels.NIGHTLY_TAG}"

    /** GitHub's newest non-draft, non-pre-release release (fold-nightly is a pre-release, so never this). */
    const val LATEST_STABLE_URL = "$REPO_URL/releases/latest"

    data class Build(
        /** BuildConfig.VERSION_NAME: "1.0.0" on a stable release, "0.1.0-<sha>" otherwise. */
        val versionName: String,
        /** BuildConfig.BUILD_NUMBER: the CI build number, 0 for a local build. */
        val buildNumber: Int,
        /** BuildConfig.COMMIT_HASH. Never shown on a stable release. */
        val commit: String,
        /** BuildConfig.IS_STABLE_RELEASE. */
        val isStable: Boolean,
    )

    /** Screenshot tests only: a fixed build, so pages that show the version read the same each run. */
    @Volatile
    var currentForTests: Build? = null

    val current: Build
        get() = currentForTests ?: Build(
            versionName = com.android.launcher3.BuildConfig.VERSION_NAME,
            buildNumber = com.android.launcher3.BuildConfig.BUILD_NUMBER,
            commit = com.android.launcher3.BuildConfig.COMMIT_HASH,
            isStable = com.android.launcher3.BuildConfig.IS_STABLE_RELEASE,
        )

    /** The release's own version without a leading "v" ("v1.0.0" -> "1.0.0"). */
    fun stripV(tag: String): String = if (tag.length > 1 && (tag[0] == 'v' || tag[0] == 'V') && tag[1].isDigit()) tag.substring(1) else tag

    /**
     * The installed build's version text (About: "Version %s", Installed: %s).
     * Stable: "1.0.0". Nightly / PR: "0.1.0-6a2f580 (268)", local build "0.1.0-6a2f580 (local)".
     */
    fun display(build: Build): String =
        if (build.isStable) {
            stripV(build.versionName)
        } else {
            "${build.versionName} (${if (build.buildNumber > 0) build.buildNumber else "local"})"
        }

    /** A short line for the debug log header / shared report. Stable: "1.0.0 (build 270)", no commit. */
    fun debugLine(build: Build): String =
        if (build.isStable) {
            "${stripV(build.versionName)} (build ${build.buildNumber})"
        } else {
            "${build.versionName} build=${build.buildNumber} commit=${build.commit}"
        }

    /** Whether commit hashes may be shown (the changelog's commit lines, debug lines). */
    fun showsCommit(build: Build): Boolean = !build.isStable

    /** The tag a stable build was released from ("v1.0.0"), or null for any other build. */
    fun stableTag(build: Build): String? = if (build.isStable) "v${stripV(build.versionName)}" else null

    /**
     * Long-press on the About version: a stable build opens its release page, any other build
     * opens its commit.
     */
    fun versionLink(build: Build): String =
        stableTag(build)?.let { "$REPO_URL/releases/tag/$it" }
            ?: "$REPO_URL/commit/${build.commit}"

    /**
     * "Latest build" follows the update channel: Stable opens the newest stable release (its tag
     * when the updater already knows it, else GitHub's latest release), Nightly opens fold-nightly.
     */
    fun latestBuildUrl(channel: UpdateChannel, knownStableTag: String? = null): String = when (channel) {
        UpdateChannel.NIGHTLY -> NIGHTLY_URL
        UpdateChannel.STABLE ->
            knownStableTag?.takeIf { it.startsWith("v") && it != UpdateChannels.NIGHTLY_TAG }
                ?.let { "$REPO_URL/releases/tag/$it" }
                ?: LATEST_STABLE_URL
    }

    /**
     * The version an offered stable release names itself by ("v1.1.0" -> "1.1.0"), shown without a
     * build number or commit; null for a nightly offer (shown as "build 281").
     */
    fun stableOfferVersion(channel: UpdateChannel, tag: String): String? =
        if (channel == UpdateChannel.STABLE && tag.startsWith("v") && tag != UpdateChannels.NIGHTLY_TAG) stripV(tag) else null
}
