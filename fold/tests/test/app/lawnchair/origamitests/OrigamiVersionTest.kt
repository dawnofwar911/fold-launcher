package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.about.OrigamiVersion
import app.lawnchair.ui.preferences.about.OrigamiVersion.Build
import app.lawnchair.ui.preferences.about.UpdateChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How Origami names the installed build: a stable release (fold-release.yml, versionName = the
 * tag without "v") shows only its version, never a commit hash; nightlies, pull request and local
 * builds keep their build number and commit. And "Latest build" follows the update channel.
 */
class OrigamiVersionTest {

    private val stable = Build(versionName = "1.0.0", buildNumber = 270, commit = "6a2f580", isStable = true)
    private val nightly = Build(versionName = "0.1.0-6a2f580", buildNumber = 268, commit = "6a2f580", isStable = false)
    private val local = Build(versionName = "0.1.0-6a2f580", buildNumber = 0, commit = "6a2f580", isStable = false)

    @Test fun stableShowsOnlyItsVersion() {
        assertEquals("1.0.0", OrigamiVersion.display(stable))
        assertEquals("1.0.0 (build 270)", OrigamiVersion.debugLine(stable))
        assertFalse(OrigamiVersion.showsCommit(stable))
        assertEquals("v1.0.0", OrigamiVersion.stableTag(stable))
        // No commit hash anywhere a stable build names itself.
        listOf(OrigamiVersion.display(stable), OrigamiVersion.debugLine(stable), OrigamiVersion.versionLink(stable))
            .forEach { assertFalse("hash in '$it'", it.contains(stable.commit)) }
        // Long-press on the version opens the release, not a commit.
        assertEquals("https://github.com/dawnofwar911/origami/releases/tag/v1.0.0", OrigamiVersion.versionLink(stable))
        // A pre-release style version keeps its suffix.
        assertEquals("1.2.0-rc1", OrigamiVersion.display(stable.copy(versionName = "1.2.0-rc1")))
        println("tests: stable version display 8 cases")
    }

    @Test fun nightlyKeepsBuildAndCommit() {
        assertEquals("0.1.0-6a2f580 (268)", OrigamiVersion.display(nightly))
        assertEquals("0.1.0-6a2f580 (local)", OrigamiVersion.display(local))
        assertTrue(OrigamiVersion.showsCommit(nightly))
        assertTrue(OrigamiVersion.debugLine(nightly).contains("commit=6a2f580"))
        assertTrue(OrigamiVersion.debugLine(nightly).contains("build=268"))
        assertNull(OrigamiVersion.stableTag(nightly))
        assertEquals("https://github.com/dawnofwar911/origami/commit/6a2f580", OrigamiVersion.versionLink(nightly))
        println("tests: nightly version display 7 cases")
    }

    @Test fun latestBuildLinkFollowsTheChannel() {
        assertEquals("https://github.com/dawnofwar911/origami/releases/tag/fold-nightly", OrigamiVersion.latestBuildUrl(UpdateChannel.NIGHTLY))
        assertEquals("https://github.com/dawnofwar911/origami/releases/tag/fold-nightly", OrigamiVersion.latestBuildUrl(UpdateChannel.NIGHTLY, "v1.0.0"))
        // Stable: the newest stable release the updater found, else GitHub's latest (non-pre-)release.
        assertEquals("https://github.com/dawnofwar911/origami/releases/tag/v1.1.0", OrigamiVersion.latestBuildUrl(UpdateChannel.STABLE, "v1.1.0"))
        assertEquals("https://github.com/dawnofwar911/origami/releases/latest", OrigamiVersion.latestBuildUrl(UpdateChannel.STABLE))
        assertEquals("https://github.com/dawnofwar911/origami/releases/latest", OrigamiVersion.latestBuildUrl(UpdateChannel.STABLE, "fold-nightly"))
        assertEquals("https://github.com/dawnofwar911/origami/releases/latest", OrigamiVersion.latestBuildUrl(UpdateChannel.STABLE, ""))
        println("tests: latest build link 6 cases")
    }

    @Test fun offeredStableNamesItsVersion() {
        assertEquals("1.1.0", OrigamiVersion.stableOfferVersion(UpdateChannel.STABLE, "v1.1.0"))
        assertNull(OrigamiVersion.stableOfferVersion(UpdateChannel.NIGHTLY, "fold-nightly"))
        assertNull(OrigamiVersion.stableOfferVersion(UpdateChannel.STABLE, ""))
        assertEquals("1.0.0", OrigamiVersion.stripV("v1.0.0"))
        assertEquals("1.0.0", OrigamiVersion.stripV("1.0.0"))
        assertEquals("vnext", OrigamiVersion.stripV("vnext"))
        println("tests: stable offer label 6 cases")
    }
}
