/*
 * Copyright (c) 2027 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.about

/**
 * Origami: what the Updates sheet ([ChangesDialog], Settings › About & troubleshooting › Updates ›
 * Download and install) lists, readable rather than raw commits.
 *
 * - Stable channel: the GitHub release notes of every stable release newer than the installed build
 *   up to the offered one, newest first ([stableReleases]). A release's notes are its CHANGELOG
 *   section; the leading "Origami 1.1.0." line and the hidden `<!-- build: … -->` marker are
 *   dropped and the rest is read as simple markdown ([releaseNotes]: headings, bullets, paragraphs;
 *   bold kept, links and code as plain text).
 * - Nightly channel: one entry per pull request merged into main, titled with the PR's title, and
 *   one per commit made straight on main (its first line) ([nightlyEntries]). Only main's own
 *   commits count (its first-parent line), so a PR's branch commits and the "merge main into the
 *   branch" commits are left out; release-bump PRs ("Release 1.1.1") too.
 *
 * Pure logic, no Android calls (UpdateNotesTest in fold/tests).
 */
object UpdateNotes {

    // ---- Stable: release notes ----

    /** One block of release notes. [text] keeps `**bold**` markers; [spans] splits them. */
    sealed interface Block {
        val text: String

        data class Heading(override val text: String) : Block

        /** A bullet; [level] 0 at the margin, 1 for a bullet indented under another. */
        data class Bullet(override val text: String, val level: Int = 0) : Block

        data class Paragraph(override val text: String) : Block
    }

    /** One stable release for the sheet: "1.1.0" and its notes (empty: the release has none). */
    data class Release(val version: String, val tag: String, val build: Int, val notes: List<Block>)

    // "Origami 1.1.0.", "Enhanced Glance 1.1.1.", "Origami 1.0.0. Build 270. Download the APK …"
    private val APP_LINE_RE = Regex("""^[A-Z][\w ]*? v?\d+\.\d+(?:\.\d+)*(?:-[0-9A-Za-z.]+)?\.(?:\s.*)?$""")

    // The fold workflow's "Build 253 from 1acb462. …" and the stable workflow's "Build 270."
    private val BUILD_LINE_RE = Regex("""^Build #?\d+(?: from [0-9a-fA-F]{7,40})?\.?(?:\s.*)?$""")

    private val COMMENT_RE = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val HEADING_RE = Regex("""^#{1,6}\s+(.*?)\s*#*\s*$""")
    private val BULLET_RE = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val NUMBERED_RE = Regex("""^(\s*)\d+[.)]\s+(.*)$""")
    private val IMAGE_RE = Regex("""!\[([^\]]*)]\([^)]*\)""")
    private val LINK_RE = Regex("""\[([^\]]+)]\([^)]*\)""")
    private val AUTOLINK_RE = Regex("""<(https?://[^>]+)>""")
    private val CODE_RE = Regex("""`([^`]+)`""")

    /**
     * A release body as blocks: HTML comments (the build marker) and the leading app-and-version
     * line dropped, "Build N from sha" lines dropped, "No notes" is none. Continuation lines
     * (wrapped bullets and paragraphs) join their block.
     */
    fun releaseNotes(body: String?): List<Block> {
        val lines = COMMENT_RE.replace(body.orEmpty().replace("\r\n", "\n"), "").lines().toMutableList()
        // The first non-blank line naming the app and version ("Origami 1.1.0.") goes
        val first = lines.indexOfFirst { it.isNotBlank() }
        if (first >= 0 && APP_LINE_RE.matches(lines[first].trim())) lines[first] = ""

        val blocks = ArrayList<Block>()
        var open: Block? = null
        fun close() {
            open?.let { blocks += it }
            open = null
        }
        for (raw in lines) {
            val line = raw.trimEnd()
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                close()
                continue
            }
            if (BUILD_LINE_RE.matches(trimmed) || trimmed.equals("No notes", ignoreCase = true) ||
                trimmed.equals("No notes.", ignoreCase = true)
            ) {
                close()
                continue
            }
            if (trimmed.all { it == '-' || it == '*' || it == '_' } && trimmed.length >= 3) {
                // A rule (---)
                close()
                continue
            }
            val heading = HEADING_RE.matchEntire(trimmed)
            if (heading != null) {
                close()
                val text = inline(heading.groupValues[1])
                if (text.isNotEmpty()) blocks += Block.Heading(text)
                continue
            }
            val bullet = BULLET_RE.matchEntire(line) ?: NUMBERED_RE.matchEntire(line)
            if (bullet != null) {
                close()
                val indent = bullet.groupValues[1].replace("\t", "    ").length
                open = Block.Bullet(inline(bullet.groupValues[2]), if (indent >= 2) 1 else 0)
                continue
            }
            // A continuation of the open bullet or paragraph, else a new paragraph
            open = when (val o = open) {
                is Block.Bullet -> o.copy(text = joinText(o.text, inline(trimmed)))
                is Block.Paragraph -> o.copy(text = joinText(o.text, inline(trimmed)))
                else -> Block.Paragraph(inline(trimmed))
            }
        }
        close()
        return blocks.filter { it.text.isNotBlank() }
    }

    private fun joinText(a: String, b: String) = if (a.isEmpty()) b else "$a $b"

    /** Links and images as their text, autolinks as the address, inline code as plain text. */
    fun inline(text: String): String {
        var t = IMAGE_RE.replace(text) { it.groupValues[1] }
        t = LINK_RE.replace(t) { it.groupValues[1] }
        t = AUTOLINK_RE.replace(t) { it.groupValues[1] }
        t = CODE_RE.replace(t) { it.groupValues[1] }
        return t.trim()
    }

    /** A piece of a block's text, bold or not. */
    data class Span(val text: String, val bold: Boolean)

    /** [text] split at its `**bold**` (or `__bold__`) markers; an unclosed marker stays as text. */
    fun spans(text: String): List<Span> {
        val out = ArrayList<Span>()
        var i = 0
        val plain = StringBuilder()
        while (i < text.length) {
            val marker = when {
                text.startsWith("**", i) -> "**"
                text.startsWith("__", i) -> "__"
                else -> null
            }
            if (marker != null) {
                val end = text.indexOf(marker, i + 2)
                if (end > i + 2) {
                    if (plain.isNotEmpty()) {
                        out += Span(plain.toString(), false)
                        plain.clear()
                    }
                    out += Span(text.substring(i + 2, end), true)
                    i = end + 2
                    continue
                }
            }
            plain.append(text[i])
            i++
        }
        if (plain.isNotEmpty()) out += Span(plain.toString(), false)
        return out
    }

    /**
     * The stable releases the sheet lists: every stable release with an Origami APK whose build is
     * newer than [installedBuild] and no newer than the offered [target], newest first. A local
     * build (build 0) can't be ordered, so it lists the offered release only.
     */
    fun stableReleases(
        releases: List<GitHubRelease>,
        installedBuild: Int,
        target: UpdateChannels.Candidate,
    ): List<Release> {
        val picked = releases.asSequence()
            .filter(UpdateChannels::isStable)
            .mapNotNull { r -> UpdateChannels.candidateOf(r)?.let { r to it } }
            .filter { (_, c) ->
                c.build.build <= target.build.build &&
                    (if (installedBuild > 0) c.build.build > installedBuild else c.tag == target.tag)
            }
            .sortedByDescending { (_, c) -> c.build.build }
            .map { (r, c) -> Release(OrigamiVersion.stripV(r.tagName), r.tagName, c.build.build, releaseNotes(r.body)) }
            .toList()
        if (picked.isNotEmpty()) return picked
        // The offered release itself, whatever the build numbers say
        val offered = releases.firstOrNull { it.tagName == target.tag } ?: return emptyList()
        return listOf(Release(OrigamiVersion.stripV(offered.tagName), offered.tagName, target.build.build, releaseNotes(offered.body)))
    }

    // ---- Nightly: merged pull requests ----

    /** One line in the nightly list: a merged PR ([number]) or a commit made straight on main. */
    data class Change(
        val title: String,
        /** The PR number, null for a commit made straight on main. */
        val number: Int?,
        val sha: String,
        /** ISO date of the commit, for the age ("3h"). */
        val date: String,
    ) {
        val shortSha: String get() = sha.take(7)
    }

    /** What a commit message says about itself. */
    data class Parsed(
        val title: String,
        val number: Int?,
        val branch: String?,
        /** A merge of main (or another branch) into a branch: never listed. */
        val sync: Boolean = false,
    )

    // GitHub's merge button: "Merge pull request #12 from dawnofwar911/fold/topic" + blank + PR title
    private val GH_MERGE_RE = Regex("""^Merge pull request #(\d+) from (\S+)""")

    // The API merge Origami uses: "Merge Developer options hidden by default (#116) into main" + blank + PR title
    private val API_MERGE_RE = Regex("""^Merge (.+?) \(#(\d+)\) into (\S+)$""")

    // Squash merge: "Title (#12)"
    private val SQUASH_RE = Regex("""^(.+?) \(#(\d+)\)$""")

    private val SYNC_RE = Regex(
        """^Merge (?:remote-tracking )?branch '[^']+'(?: of \S+)?(?: into \S+)?$|^Merge (?:origin/)?main into \S+|^Merge (?:origin/)?\S+ into (?!main$)\S+""",
    )

    // "Release 1.1.1", "Release v1.2.0", "Bump version to 1.2.0", "Prepare release 1.1.0"
    private val RELEASE_TITLE_RE = Regex(
        """^(?:Release|Bump (?:the )?version(?: to)?|Prepare release|Version)\s+v?\d+\.\d+(?:\.\d+)*\S*$""",
        RegexOption.IGNORE_CASE,
    )
    private val RELEASE_BRANCH_RE = Regex("""(?:^|/)release[-/_]v?\d+\.\d+""", RegexOption.IGNORE_CASE)

    fun parseMessage(message: String): Parsed {
        val subject = message.substringBefore('\n').trim()
        val body = message.substringAfter('\n', "").lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        GH_MERGE_RE.find(subject)?.let { m ->
            val branch = m.groupValues[2]
            val title = body.ifEmpty { branch.substringAfter('/') }
            return Parsed(title.take(MAX_TITLE), m.groupValues[1].toIntOrNull(), branch)
        }
        API_MERGE_RE.matchEntire(subject)?.let { m ->
            val title = body.ifEmpty { m.groupValues[1] }
            return Parsed(title.take(MAX_TITLE), m.groupValues[2].toIntOrNull(), null)
        }
        if (SYNC_RE.containsMatchIn(subject)) return Parsed(subject.take(MAX_TITLE), null, null, sync = true)
        SQUASH_RE.matchEntire(subject)?.let { m ->
            return Parsed(m.groupValues[1].take(MAX_TITLE), m.groupValues[2].toIntOrNull(), null)
        }
        return Parsed(subject.take(MAX_TITLE), null, null)
    }

    /** A PR that only bumps the version for a release ("Release 1.1.1", branch release-1.1.1). */
    fun isReleaseBump(parsed: Parsed): Boolean =
        RELEASE_TITLE_RE.matches(parsed.title.trim()) || parsed.branch?.let { RELEASE_BRANCH_RE.containsMatchIn(it) } == true

    /**
     * The nightly list, newest first: main's own commits from [headSha] back along the first parent
     * until [stopSha] (the installed build's commit; "" to walk as far as [commits] reach), each a
     * merged PR or a direct commit, branch commits, sync merges and release bumps left out.
     *
     * [commits] is GitHub's answer in any order (compare: oldest first; commits list: newest first).
     * When [headSha] isn't among them, the newest commit that has no child in the list stands in;
     * when GitHub sent no parents at all, only commits whose message names a merged PR are listed.
     */
    fun nightlyEntries(commits: List<GitHubCommit>, headSha: String, stopSha: String = "", max: Int = MAX_ENTRIES): List<Change> {
        if (commits.isEmpty()) return emptyList()
        val bySha = commits.associateBy { it.sha.lowercase() }
        fun find(sha: String): GitHubCommit? {
            if (sha.isEmpty()) return null
            val s = sha.lowercase()
            return bySha[s] ?: commits.firstOrNull { it.sha.lowercase().startsWith(s) || s.startsWith(it.sha.lowercase()) }
        }
        fun isStop(sha: String) = stopSha.isNotEmpty() && UpdateChannels.sameCommit(sha, stopSha)

        val line: List<GitHubCommit> = if (commits.none { it.parents.isNotEmpty() }) {
            // No parents to walk: only what names a merged PR
            commits.sortedByDescending { it.commit.author.date }.takeWhile { !isStop(it.sha) }.filter { parseMessage(it.commit.message).number != null }
        } else {
            val head = find(headSha) ?: run {
                val children = commits.flatMap { c -> c.parents.map { it.sha.lowercase() } }.toSet()
                commits.filter { it.sha.lowercase() !in children }.maxByOrNull { it.commit.author.date }
            } ?: return emptyList()
            val walked = ArrayList<GitHubCommit>()
            val seen = HashSet<String>()
            var c: GitHubCommit? = head
            while (c != null && !isStop(c.sha) && seen.add(c.sha.lowercase())) {
                walked += c
                c = c.parents.firstOrNull()?.let { bySha[it.sha.lowercase()] }
            }
            walked
        }
        return line.asSequence()
            .map { it to parseMessage(it.commit.message) }
            .filterNot { (_, p) -> p.sync || isReleaseBump(p) || p.title.isBlank() }
            .map { (c, p) -> Change(p.title, p.number, c.sha, c.commit.author.date) }
            .take(max)
            .toList()
    }

    /** Where tapping an entry goes: the PR, else the commit. */
    fun changeUrl(repoUrl: String, change: Change): String =
        change.number?.let { "$repoUrl/pull/$it" } ?: "$repoUrl/commit/${change.sha}"

    /** The grey line under a nightly entry: "#116 · e39dea8 · 3h" (no commit on a stable install). */
    fun subtitle(change: Change, age: String, showCommit: Boolean): String =
        listOfNotNull(
            change.number?.let { "#$it" },
            change.shortSha.takeIf { showCommit && it.isNotEmpty() },
            age.takeIf { it.isNotEmpty() },
        ).joinToString(" · ")

    const val MAX_ENTRIES = 50
    private const val MAX_TITLE = 120
}
