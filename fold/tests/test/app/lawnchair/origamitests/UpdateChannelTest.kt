package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.about.GitHubRelease
import app.lawnchair.ui.preferences.about.UpdateChannel
import app.lawnchair.ui.preferences.about.UpdateChannels
import app.lawnchair.ui.preferences.about.UpdateChannels.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The updater's update channel (Settings › System › Updates › Update channel): the stored
 * choice and its default, which releases count as stable, which one Stable offers, reading the
 * build number off a release, and that nothing older than the installed build is ever offered.
 */
class UpdateChannelTest {

    private fun apk(name: String) = GitHubRelease.GitHubAsset(
        name = name,
        browserDownloadUrl = "https://github.com/dawnofwar911/origami/releases/download/x/$name",
    )

    private fun release(
        tag: String,
        vararg assets: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        body: String? = null,
        target: String = "main",
    ) = GitHubRelease(
        tagName = tag,
        targetCommitish = target,
        body = body,
        draft = draft,
        prerelease = prerelease,
        assets = assets.map(::apk),
    )

    private val nightly = release("fold-nightly", "Origami-main-253-1acb462.apk", prerelease = true)

    @Test fun storedChoiceAndDefault() {
        // Fresh installs and installs that never chose (no stored value) are on Stable.
        assertEquals(UpdateChannel.STABLE, UpdateChannel.DEFAULT)
        assertEquals(UpdateChannel.STABLE, UpdateChannel.fromKey(null))
        assertEquals(UpdateChannel.STABLE, UpdateChannel.fromKey(""))
        assertEquals(UpdateChannel.STABLE, UpdateChannel.fromKey("beta"))
        assertEquals(UpdateChannel.STABLE, UpdateChannel.fromKey("stable"))
        assertEquals(UpdateChannel.NIGHTLY, UpdateChannel.fromKey("nightly"))
        assertEquals(UpdateChannel.NIGHTLY, UpdateChannel.fromKey(" Nightly "))
        // What is stored is the key, and it reads back as the same channel.
        UpdateChannel.entries.forEach { assertEquals(it, UpdateChannel.fromKey(it.key)) }
        println("tests: update channel default + keys 9 cases")
    }

    @Test fun whichReleasesAreStable() {
        assertTrue(UpdateChannels.isStable(release("v1.0.0", "Origami-main-260-abcdef1.apk")))
        assertTrue(UpdateChannels.isStable(release("v1.2.3-hotfix", "Origami-main-270-abcdef1.apk")))
        // The rolling nightly, pre-releases, drafts and tags not starting with "v" are not.
        assertFalse(UpdateChannels.isStable(nightly))
        assertFalse(UpdateChannels.isStable(release("fold-nightly", "Origami-main-253-1acb462.apk")))
        assertFalse(UpdateChannels.isStable(release("v1.1.0-rc1", "Origami-main-280-abcdef1.apk", prerelease = true)))
        assertFalse(UpdateChannels.isStable(release("v1.1.0", "Origami-main-281-abcdef1.apk", draft = true)))
        assertFalse(UpdateChannels.isStable(release("1.0.0", "Origami-main-260-abcdef1.apk")))
        assertFalse(UpdateChannels.isStable(release("release-1", "Origami-main-260-abcdef1.apk")))
        println("tests: stable release filter 8 cases")
    }

    @Test fun newestStableIsTheHighestBuild() {
        val releases = listOf(
            nightly,
            release("v1.2.0-rc1", "Origami-main-300-ccccccc.apk", prerelease = true),
            release("v1.1.0", "Origami-main-290-bbbbbbb.apk", draft = true),
            release("v1.0.1", "Origami-main-270-aaaaaaa.apk"),
            release("v1.0.0", "Origami-main-260-9999999.apk"),
            release("v0.9.0"), // no APK: skipped
        )
        val stable = UpdateChannels.newestStable(releases)!!
        assertEquals("v1.0.1", stable.tag)
        assertEquals(270, stable.build.build)
        assertEquals("aaaaaaa", stable.build.sha)
        // Out of date order, the higher build still wins.
        assertEquals("v1.0.1", UpdateChannels.newestStable(releases.reversed())!!.tag)
        // No stable release at all (only the nightly and pre-releases).
        assertNull(UpdateChannels.newestStable(listOf(nightly, releases[1], releases[2])))
        assertNull(UpdateChannels.newestStable(emptyList()))
        println("tests: newest stable 6 cases")
    }

    @Test fun buildNumberFromTheRelease() {
        // From the APK's name: <name>-<build>-<sha>.apk (build = the CI run number).
        val c = UpdateChannels.candidateOf(nightly)!!
        assertEquals(253, c.build.build)
        assertEquals("1acb462", c.build.sha)
        assertEquals("Origami-main-253-1acb462.apk", c.asset.name)
        assertEquals(152, UpdateChannels.parseAssetName("Origami-16-dev-152-a8d8a44.apk")!!.build)
        assertEquals(151, UpdateChannels.parseAssetName("FoldLauncher-16-dev-151-f70b574.apk")!!.build)
        assertEquals(260, UpdateChannels.parseAssetName("Origami-v1.0.0-260-ABCDEF1.apk")!!.build)
        assertNull(UpdateChannels.parseAssetName("Origami-1.0.0.apk"))
        assertNull(UpdateChannels.parseAssetName("EnhancedGlance-main-106-cb10d52.apk"))
        // An APK renamed for a release: from the notes ("Build N from <sha>").
        val renamed = UpdateChannels.candidateOf(
            release("v1.0.0", "Origami-1.0.0.apk", body = "Origami 1.0.0\n\nBuild 260 from 9f8e7d6. Install over any build."),
        )!!
        assertEquals(260, renamed.build.build)
        assertEquals("9f8e7d6", renamed.build.sha)
        // Neither: not offered.
        assertNull(UpdateChannels.candidateOf(release("v1.0.0", "Origami-1.0.0.apk", body = "First stable release")))
        assertNull(UpdateChannels.candidateOf(release("v1.0.0", "notes.txt", body = "Build 260 from 9f8e7d6")))
        println("tests: build number from release 11 cases")
    }

    private fun stable(tag: String, build: Int, sha: String) =
        UpdateChannels.candidateOf(release(tag, "Origami-main-$build-$sha.apk"))!!

    @Test fun stableNeverOffersADowngrade() {
        val v100 = stable("v1.0.0", 260, "aaaaaaa")
        // Installed nightly 280 is ahead of v1.0.0 (260): nothing offered, says so.
        assertEquals(
            Decision.AheadOfStable("v1.0.0", 260),
            UpdateChannels.decide(UpdateChannel.STABLE, v100, currentBuild = 280, currentSha = "1234567"),
        )
        // Installed v1.0.0 itself (same commit): up to date.
        assertEquals(Decision.UpToDate, UpdateChannels.decide(UpdateChannel.STABLE, v100, 260, "aaaaaaa"))
        // Installed an older build: v1.0.0 offered.
        val offer = UpdateChannels.decide(UpdateChannel.STABLE, v100, 250, "0000000")
        assertTrue(offer is Decision.Offer)
        assertEquals(260, (offer as Decision.Offer).candidate.build.build)
        // A stable with a higher build than the installed nightly is offered again.
        val v110 = stable("v1.1.0", 300, "bbbbbbb")
        assertTrue(UpdateChannels.decide(UpdateChannel.STABLE, v110, 280, "1234567") is Decision.Offer)
        println("tests: stable no-downgrade 5 cases")
    }

    @Test fun noStableReleaseYet() {
        assertEquals(
            Decision.NoStableRelease,
            UpdateChannels.decide(UpdateChannel.STABLE, null, 253, "1acb462", stableReleaseExists = false),
        )
        // A stable release exists but has no Origami APK: a failed check, not "no stable".
        assertEquals(
            Decision.NoApk,
            UpdateChannels.decide(UpdateChannel.STABLE, null, 253, "1acb462", stableReleaseExists = true),
        )
        // Nightly without an APK is a failed check too.
        assertEquals(Decision.NoApk, UpdateChannels.decide(UpdateChannel.NIGHTLY, null, 253, "1acb462"))
        println("tests: no stable release 3 cases")
    }

    @Test fun nightlyChannel() {
        val n = UpdateChannels.candidateOf(nightly)!!
        // Newer nightly offered; the same build is up to date.
        assertTrue(UpdateChannels.decide(UpdateChannel.NIGHTLY, n, 250, "0000000") is Decision.Offer)
        assertEquals(Decision.UpToDate, UpdateChannels.decide(UpdateChannel.NIGHTLY, n, 253, "1acb462"))
        assertEquals(Decision.UpToDate, UpdateChannels.decide(UpdateChannel.NIGHTLY, n, 253, "1acb4621234"))
        // A newer pull request build installed is never offered the older nightly, and Nightly
        // doesn't call that "ahead of stable".
        assertEquals(Decision.UpToDate, UpdateChannels.decide(UpdateChannel.NIGHTLY, n, 260, "fffffff"))
        // A local build (build 0) can't be ordered: any CI build is offered.
        assertTrue(UpdateChannels.decide(UpdateChannel.NIGHTLY, n, 0, "fffffff") is Decision.Offer)
        println("tests: nightly channel 5 cases")
    }

    @Test fun stableReleaseApkHasNoCommitInItsName() {
        // fold-release.yml names a stable APK Origami-<version>-<build>.apk (no commit).
        val id = UpdateChannels.parseAssetName("Origami-1.0.0-270.apk")!!
        assertEquals(270, id.build)
        assertEquals("", id.sha)
        assertEquals(301, UpdateChannels.parseAssetName("Origami-1.2.0-rc1-301.apk")!!.build)
        assertTrue(UpdateChannels.isOrigamiApk("Origami-1.0.0-270.apk"))
        // Nightly / PR names still parse the old way, commit included.
        assertEquals("6a2f580", UpdateChannels.parseAssetName("Origami-main-268-6a2f580.apk")!!.sha)
        assertEquals(242, UpdateChannels.parseAssetName("Origami-55-merge-242-215e701.apk")!!.build)
        // The release's target commit (fold-release.yml sets it to the tagged commit) stands in
        // for the missing commit, so the installed build of that commit is up to date.
        val full = "6a2f580b30a5990a0f7c9689785cdf2fe78f0738"
        val v100 = UpdateChannels.candidateOf(release("v1.0.0", "Origami-1.0.0-270.apk", target = full))!!
        assertEquals("v1.0.0", v100.tag)
        assertEquals(270, v100.build.build)
        assertEquals(full, v100.build.sha)
        assertEquals(Decision.UpToDate, UpdateChannels.decide(UpdateChannel.STABLE, v100, 270, "6a2f580"))
        // Target left as a branch name: no commit, ordered by build only (same build: up to date).
        val noSha = UpdateChannels.candidateOf(release("v1.0.0", "Origami-1.0.0-270.apk", target = "main"))!!
        assertEquals("", noSha.build.sha)
        assertEquals(Decision.UpToDate, UpdateChannels.decide(UpdateChannel.STABLE, noSha, 270, "6a2f580"))
        assertTrue(UpdateChannels.decide(UpdateChannel.STABLE, noSha, 268, "1234567") is Decision.Offer)
        assertEquals(Decision.AheadOfStable("v1.0.0", 270), UpdateChannels.decide(UpdateChannel.STABLE, noSha, 280, "1234567"))
        // newestStable picks it up among the others.
        val releases = listOf(nightly, release("v1.0.0", "Origami-1.0.0-270.apk", target = full), release("v0.9.0", "Origami-main-260-aaaaaaa.apk"))
        assertEquals("v1.0.0", UpdateChannels.newestStable(releases)!!.tag)
        println("tests: stable release APK name 15 cases")
    }
}
