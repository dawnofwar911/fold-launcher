package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.about.GitHubCommit
import app.lawnchair.ui.preferences.about.GitHubRelease
import app.lawnchair.ui.preferences.about.UpdateChannels
import app.lawnchair.ui.preferences.about.UpdateNotes
import app.lawnchair.ui.preferences.about.UpdateNotes.Block
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Updates sheet's readable list ([UpdateNotes]): release notes on the Stable channel (the
 * CHANGELOG section as simple markdown, without the app line or the build marker) and one entry
 * per merged pull request on the Nightly channel (main's first-parent line only).
 */
class UpdateNotesTest {

    // ---- Release notes ----

    private val egBody = """
        Enhanced Glance 1.1.1.

        ### Changed
        - **Developer options are hidden until you ask for them**, as in Enhanced Feed: tap About &
          troubleshooting › **Version** seven times quickly.

        ### Fixed
        - **Formula 1 results never linger**: see [the docs](https://example.com/docs) and `kind:media`.
          - Between seasons, a 404 is no data.
        - Nightly version name.

        <!-- build: 230 sha: ea0d44b -->
    """.trimIndent()

    @Test fun releaseNotesAsBlocks() {
        val blocks = UpdateNotes.releaseNotes(egBody)
        assertEquals(
            listOf(
                Block.Heading("Changed"),
                Block.Bullet(
                    "**Developer options are hidden until you ask for them**, as in Enhanced Feed: tap About & " +
                        "troubleshooting › **Version** seven times quickly.",
                ),
                Block.Heading("Fixed"),
                Block.Bullet("**Formula 1 results never linger**: see the docs and kind:media."),
                Block.Bullet("Between seasons, a 404 is no data.", level = 1),
                Block.Bullet("Nightly version name."),
            ),
            blocks,
        )
        // The app line and the hidden build marker are gone
        assertTrue(blocks.none { it.text.contains("Enhanced Glance 1.1.1") || it.text.contains("build:") })
        println("tests: release notes blocks 6")
    }

    @Test fun releaseNotesDropBuildLinesAndEmptyNotes() {
        // Origami's stable workflow's default notes: one line, nothing left
        assertEquals(
            emptyList<Block>(),
            UpdateNotes.releaseNotes("Origami 1.0.0. Build 270. Download the APK on your phone and install it over any earlier Origami build."),
        )
        // The nightly's notes line
        assertEquals(emptyList<Block>(), UpdateNotes.releaseNotes("Build 500 from e39dea8. Download the APK on your phone."))
        assertEquals(emptyList<Block>(), UpdateNotes.releaseNotes(null))
        assertEquals(emptyList<Block>(), UpdateNotes.releaseNotes("No notes"))
        // A paragraph that wraps joins into one; CRLF bodies read the same
        assertEquals(
            listOf(Block.Heading("New"), Block.Paragraph("The dock splits apps across the fold.")),
            UpdateNotes.releaseNotes("Origami 1.1.0.\r\n\r\n## New\r\nThe dock splits apps\r\nacross the fold.\r\n<!-- build: 300 sha: abcdef1 -->"),
        )
        // A first line that isn't the app line stays
        assertEquals(listOf(Block.Paragraph("Fixed a 2.5 s delay.")), UpdateNotes.releaseNotes("Fixed a 2.5 s delay."))
        println("tests: release notes stripping 6 cases")
    }

    @Test fun boldSpansAndInlineMarkdown() {
        assertEquals(
            listOf(UpdateNotes.Span("Tap ", false), UpdateNotes.Span("Version", true), UpdateNotes.Span(" seven times", false)),
            UpdateNotes.spans("Tap **Version** seven times"),
        )
        // An unclosed marker stays as text
        assertEquals(listOf(UpdateNotes.Span("a ** b", false)), UpdateNotes.spans("a ** b"))
        assertEquals("the docs, https://x.y and code", UpdateNotes.inline("[the docs](https://e.com), <https://x.y> and `code`"))
        assertEquals("a picture", UpdateNotes.inline("![a picture](p.png)"))
        println("tests: spans + inline 4 cases")
    }

    private fun apk(name: String) = GitHubRelease.GitHubAsset(name, "https://github.com/dawnofwar911/origami/releases/download/x/$name")

    private fun stable(tag: String, build: Int, body: String?) = GitHubRelease(
        tagName = tag,
        targetCommitish = "abcdef1",
        body = body,
        assets = listOf(apk("Origami-${tag.removePrefix("v")}-$build.apk")),
    )

    @Test fun stableReleasesBetweenInstalledAndOffered() {
        val releases = listOf(
            GitHubRelease("fold-nightly", "main", prerelease = true, assets = listOf(apk("Origami-main-330-1234567.apk"))),
            stable("v1.2.0", 320, "Origami 1.2.0.\n\n- Two"),
            stable("v1.1.0", 300, "Origami 1.1.0.\n\n- One"),
            stable("v1.0.0", 270, "Origami 1.0.0.\n\n- First"),
        )
        val target = UpdateChannels.newestStable(releases)!!
        val fromOneZero = UpdateNotes.stableReleases(releases, installedBuild = 270, target = target)
        assertEquals(listOf("1.2.0", "1.1.0"), fromOneZero.map { it.version })
        assertEquals(listOf(Block.Bullet("Two")), fromOneZero[0].notes)
        // A nightly installed between them (build 305) sees only the newer release
        assertEquals(listOf("1.2.0"), UpdateNotes.stableReleases(releases, 305, target).map { it.version })
        // A local build (0) sees the offered release only
        assertEquals(listOf("1.2.0"), UpdateNotes.stableReleases(releases, 0, target).map { it.version })
        println("tests: stable releases range 3 cases")
    }

    // ---- Nightly: merged PRs ----

    private fun commit(sha: String, message: String, vararg parents: String, date: String = "2027-01-01T12:00:00Z") = GitHubCommit(
        sha = sha,
        commit = GitHubCommit.CommitDetails(message, GitHubCommit.CommitAuthor("dawnofwar911", date)),
        parents = parents.map { GitHubCommit.Parent(it) },
    )

    @Test fun parseMergeMessages() {
        val gh = UpdateNotes.parseMessage("Merge pull request #104 from dawnofwar911/fold/update-flow\n\nUpdates: one page for updates")
        assertEquals(UpdateNotes.Parsed("Updates: one page for updates", 104, "dawnofwar911/fold/update-flow"), gh)
        // No body: the branch name
        assertEquals("fold/update-flow", UpdateNotes.parseMessage("Merge pull request #104 from dawnofwar911/fold/update-flow").title)
        val api = UpdateNotes.parseMessage("Merge Developer options hidden by default (#116) into main\n\nDeveloper options hidden by default (7 taps on Version)")
        assertEquals("Developer options hidden by default (7 taps on Version)", api.title)
        assertEquals(116, api.number)
        assertEquals("Widgets fix", UpdateNotes.parseMessage("Merge Widgets fix (#114) into main").title)
        val squash = UpdateNotes.parseMessage("Dock: split across the fold (#120)\n\n- details")
        assertEquals(UpdateNotes.Parsed("Dock: split across the fold", 120, null), squash)
        val direct = UpdateNotes.parseMessage("Fix compile: missing import\n\nbody")
        assertEquals(UpdateNotes.Parsed("Fix compile: missing import", null, null), direct)
        assertTrue(UpdateNotes.parseMessage("Merge remote-tracking branch 'origin/main' into fold/system-option-c\n\n# Conflicts:").sync)
        assertTrue(UpdateNotes.parseMessage("Merge origin/main into fold/drawer-preview (#109; CHANGELOG both entries)").sync)
        assertTrue(UpdateNotes.parseMessage("Merge branch 'main' into fold/x").sync)
        assertFalse(api.sync)
        println("tests: merge message parsing 10 cases")
    }

    @Test fun releaseBumpsAreHidden() {
        assertTrue(UpdateNotes.isReleaseBump(UpdateNotes.parseMessage("Merge pull request #54 from dawnofwar911/release-1.1.1\n\nRelease 1.1.1")))
        assertTrue(UpdateNotes.isReleaseBump(UpdateNotes.parseMessage("Merge Release v1.2.0 (#130) into main")))
        assertTrue(UpdateNotes.isReleaseBump(UpdateNotes.parseMessage("Bump version to 1.2.0")))
        assertFalse(UpdateNotes.isReleaseBump(UpdateNotes.parseMessage("Merge pull request #12 from dawnofwar911/fold/releases-page\n\nRelease notes in the Updates sheet")))
        println("tests: release bump filter 4 cases")
    }

    /** main: m3 (merge #3) <- d2 (direct) <- m1 (merge #1) <- base; branch commits hang off the second parents. */
    private val history = listOf(
        // compare's order: oldest first
        commit("b1aaaaa0", "Branch work one", "base000"),
        commit("s1aaaaa0", "Merge remote-tracking branch 'origin/main' into fold/one", "b1aaaaa0", "base000"),
        commit("m1aaaaa0", "Merge pull request #1 from dawnofwar911/fold/one\n\nFirst feature", "base000", "s1aaaaa0"),
        commit("d2aaaaa0", "Direct fix on main\n\ndetails", "m1aaaaa0"),
        commit("b3aaaaa0", "Branch work three", "d2aaaaa0"),
        commit("b3bbbbb0", "More branch work three", "b3aaaaa0"),
        commit("r4aaaaa0", "Release 1.1.1", "d2aaaaa0"),
        commit("m4aaaaa0", "Merge pull request #4 from dawnofwar911/release-1.1.1\n\nRelease 1.1.1", "d2aaaaa0", "r4aaaaa0"),
        commit("m3aaaaa0", "Merge Third feature (#3) into main\n\nThird feature, readable", "m4aaaaa0", "b3bbbbb0"),
    ).mapIndexed { i, c -> c.copy(commit = c.commit.copy(author = c.commit.author.copy(date = "2027-01-01T12:0$i:00Z"))) }

    @Test fun nightlyOneEntryPerMergedPr() {
        val entries = UpdateNotes.nightlyEntries(history, headSha = "m3aaaaa", stopSha = "base000")
        assertEquals(listOf("Third feature, readable", "Direct fix on main", "First feature"), entries.map { it.title })
        assertEquals(listOf(3, null, 1), entries.map { it.number })
        assertEquals("m3aaaaa", entries[0].shortSha)
        // Newest-first order (the commits list API) reads the same
        assertEquals(entries, UpdateNotes.nightlyEntries(history.reversed(), "m3aaaaa0", "base000"))
        // Stops at the installed build's commit
        assertEquals(listOf("Third feature, readable"), UpdateNotes.nightlyEntries(history.reversed(), "m3aaaaa0", "d2aaaaa").map { it.title })
        // Head unknown: the newest commit nothing points at stands in (m3)
        assertEquals(entries, UpdateNotes.nightlyEntries(history, headSha = "", stopSha = ""))
        println("tests: nightly entries 5 cases")
    }

    @Test fun nightlyWithoutParentsListsMergedPrsOnly() {
        val flat = history.map { it.copy(parents = emptyList()) }
        val entries = UpdateNotes.nightlyEntries(flat, "m3aaaaa0")
        // Release bump hidden, branch and direct commits can't be told apart so are left out
        assertEquals(listOf(3, 1), entries.map { it.number })
        assertEquals(emptyList<UpdateNotes.Change>(), UpdateNotes.nightlyEntries(emptyList(), "x"))
        println("tests: nightly without parents 2 cases")
    }

    @Test fun subtitleAndLinks() {
        val pr = UpdateNotes.Change("Title", 116, "e39dea8aaaaaaa", "2027-01-01T12:00:00Z")
        assertEquals("#116 · e39dea8 · 3h", UpdateNotes.subtitle(pr, "3h", showCommit = true))
        assertEquals("#116 · 3h", UpdateNotes.subtitle(pr, "3h", showCommit = false))
        val direct = pr.copy(number = null)
        assertEquals("e39dea8 · 3h", UpdateNotes.subtitle(direct, "3h", showCommit = true))
        val repo = "https://github.com/dawnofwar911/origami"
        assertEquals("$repo/pull/116", UpdateNotes.changeUrl(repo, pr))
        assertEquals("$repo/commit/e39dea8aaaaaaa", UpdateNotes.changeUrl(repo, direct))
        assertNull(direct.number)
        println("tests: subtitle + links 6 cases")
    }
}
