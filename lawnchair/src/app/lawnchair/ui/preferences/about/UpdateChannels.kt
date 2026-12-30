package app.lawnchair.ui.preferences.about

/**
 * Origami: which releases the in-app updater offers (Settings › System › Updates › Update channel).
 *
 * - [UpdateChannel.STABLE] (the default, also for installs that never chose): the newest GitHub
 *   release of dawnofwar911/origami that is neither a draft nor a pre-release and whose tag
 *   starts with "v" (v1.0.0, v1.1.0, ...).
 * - [UpdateChannel.NIGHTLY]: the rolling "fold-nightly" pre-release, rebuilt on every push to main.
 *
 * Builds are ordered by their build number: the CI run number of the Origami build workflow,
 * which is in the APK's name (Origami-main-253-1acb462.apk is build 253 of commit 1acb462) and in
 * the app as BuildConfig.BUILD_NUMBER. A stable release (fold-release.yml) carries no commit in
 * its name: Origami-1.0.0-270.apk is version 1.0.0, build 270 (the build number of the nightly
 * of the tagged commit, so it orders with the nightlies); its commit is the release's target. The Android versionCode can't order them: it stays at
 * Lawnchair's fixed value so every build installs over the last one.
 *
 * Nothing older than the installed build is ever offered. On Stable with a newer nightly
 * installed the updater says so ([Decision.AheadOfStable]) and offers nothing until a stable
 * release with a higher build number is out.
 *
 * Pure logic (no Android), so the JVM unit tests (fold/tests) cover it.
 */
enum class UpdateChannel(val key: String) {
    STABLE("stable"),
    NIGHTLY("nightly"),
    ;

    override fun toString() = key

    companion object {
        /** Fresh installs and installs with no stored choice. */
        val DEFAULT = STABLE

        fun fromKey(key: String?): UpdateChannel =
            entries.firstOrNull { it.key == key?.trim()?.lowercase() } ?: DEFAULT
    }
}

object UpdateChannels {
    const val NIGHTLY_TAG = "fold-nightly"

    // Origami-main-253-1acb462.apk, Origami-16-dev-152-a8d8a44.apk, older FoldLauncher-16-dev-151-f70b574.apk
    private val ASSET_RE = Regex("""^(?:Origami|FoldLauncher)-.*-(\d+)-([0-9a-fA-F]{7,40})\.apk$""")

    // A stable release (fold-release.yml): Origami-1.0.0-270.apk, Origami-1.2.0-rc1-301.apk.
    // The version starts with digits and a dot, which no branch name ("main", "55-merge") does.
    private val STABLE_ASSET_RE = Regex("""^Origami-(\d+\.\d+(?:\.\d+)*(?:-[0-9A-Za-z.]+)?)-(\d+)\.apk$""")

    // The fold workflow's release notes: "Build 253 from 1acb462. ..."
    private val BODY_RE = Regex("""\bBuild #?(\d+)(?: from ([0-9a-fA-F]{7,40}))?""")

    private val HEX_RE = Regex("""^[0-9a-fA-F]{7,40}$""")

    data class BuildId(val build: Int, val sha: String)

    /** One release the updater could offer: the APK asset and the build it carries. */
    data class Candidate(
        val tag: String,
        val build: BuildId,
        val asset: GitHubRelease.GitHubAsset,
    )

    sealed interface Decision {
        data class Offer(val candidate: Candidate) : Decision

        data object UpToDate : Decision

        /** Stable channel, the installed build is newer than the newest stable release. */
        data class AheadOfStable(val stableTag: String, val stableBuild: Int) : Decision

        /** Stable channel, no stable release published yet. */
        data object NoStableRelease : Decision

        /** The release exists but carries no Origami APK the updater can read. */
        data object NoApk : Decision
    }

    fun isOrigamiApk(name: String) = STABLE_ASSET_RE.matches(name) || ASSET_RE.matches(name)

    /** The build in an APK's name; a stable release's name has no commit (sha ""). */
    fun parseAssetName(name: String): BuildId? {
        STABLE_ASSET_RE.matchEntire(name)?.let { stable ->
            val build = stable.groupValues[2].toIntOrNull() ?: return null
            return BuildId(build, "")
        }
        val match = ASSET_RE.matchEntire(name) ?: return null
        val build = match.groupValues[1].toIntOrNull() ?: return null
        return BuildId(build, match.groupValues[2].lowercase())
    }

    /** A published stable release: not a draft, not a pre-release, tag v<something>. */
    fun isStable(release: GitHubRelease): Boolean =
        !release.draft && !release.prerelease && release.tagName.startsWith("v") && release.tagName != NIGHTLY_TAG

    /**
     * The release's Origami APK and its build: from the APK's name, else (an APK renamed for a
     * release, such as Origami-1.0.0.apk) from the release notes' "Build N from <sha>", with the
     * commit from the notes or the release's target commit.
     */
    fun candidateOf(release: GitHubRelease): Candidate? {
        val target = release.targetCommitish.takeIf { HEX_RE.matches(it) }?.lowercase() ?: ""
        release.assets.firstOrNull { isOrigamiApk(it.name) }?.let { asset ->
            val id = parseAssetName(asset.name) ?: return@let
            // A stable APK name has no commit: the release's target commit stands in for it
            return Candidate(release.tagName, if (id.sha.isEmpty()) id.copy(sha = target) else id, asset)
        }
        val apk = release.assets.firstOrNull {
            it.name.endsWith(".apk", ignoreCase = true) &&
                (it.name.startsWith("Origami", ignoreCase = true) || it.name.startsWith("FoldLauncher", ignoreCase = true))
        } ?: return null
        val match = BODY_RE.find(release.body.orEmpty()) ?: return null
        val build = match.groupValues[1].toIntOrNull() ?: return null
        val sha = match.groupValues[2].takeIf { HEX_RE.matches(it) }?.lowercase() ?: target
        return Candidate(release.tagName, BuildId(build, sha), apk)
    }

    /** The newest stable release with an Origami APK (highest build number), or null. */
    fun newestStable(releases: List<GitHubRelease>): Candidate? =
        releases.asSequence()
            .filter(::isStable)
            .mapNotNull(::candidateOf)
            .maxByOrNull { it.build.build }

    fun sameCommit(latestSha: String, currentSha: String): Boolean {
        if (latestSha.isEmpty() || currentSha.isEmpty()) return false
        val a = latestSha.lowercase()
        val b = currentSha.lowercase()
        return a.startsWith(b) || b.startsWith(a)
    }

    /**
     * Newer only when it's a different commit and, for a CI build, a later run of the same
     * workflow (pull request builds share the run numbers, so a newer PR build installed
     * isn't offered an older nightly). A local build (build 0) can't be ordered, so any CI
     * build is offered to it.
     */
    fun isNewer(latestBuild: Int, latestSha: String, currentBuild: Int, currentSha: String): Boolean {
        if (sameCommit(latestSha, currentSha)) return false
        return currentBuild == 0 || latestBuild > currentBuild
    }

    /**
     * What the updater shows for [channel].
     * @param candidate Nightly: fold-nightly's APK (null: the release has none). Stable: [newestStable].
     * @param stableReleaseExists Stable: whether any stable release is published (with or without an APK).
     */
    fun decide(
        channel: UpdateChannel,
        candidate: Candidate?,
        currentBuild: Int,
        currentSha: String,
        stableReleaseExists: Boolean = candidate != null,
    ): Decision {
        if (candidate == null) {
            return if (channel == UpdateChannel.STABLE && !stableReleaseExists) Decision.NoStableRelease else Decision.NoApk
        }
        val latest = candidate.build
        if (isNewer(latest.build, latest.sha, currentBuild, currentSha)) return Decision.Offer(candidate)
        if (channel == UpdateChannel.STABLE && currentBuild > latest.build && !sameCommit(latest.sha, currentSha)) {
            return Decision.AheadOfStable(candidate.tag, latest.build)
        }
        return Decision.UpToDate
    }
}
