/*
 * Copyright (C) 2026 dawnofwar911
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

package app.lawnchair.foldmotion

/**
 * The home guard after a fold or unfold (pure, see HomeGuardTest). Alex reported a blank home
 * after unfolding on 29 Dec (a hidden rebuild never shown again, fixed in #43) and again on
 * 31 Dec, with nothing in the log to say why. Whatever hid it, home must never stay hidden more
 * than [CHECK_AFTER_MS] after the screen changes: [CHECK_AFTER_MS] after every fold change the
 * launcher showing home is looked at ([Snapshot]) and everything that can hide it is put back
 * ([Fix]), and one FoldHome "home guard" line says what was found, so the next report shows it.
 *
 * What it never does: hide anything, move, delete or resize a home item, or touch a view that
 * is legitimately see-through (all apps, overview, the -1 feed while its window is attached, an
 * unfold run that is playing).
 */
object HomeGuard {

    /** How long after a fold change home is looked at. */
    const val CHECK_AFTER_MS = 1500L

    /** An unfold run still playing at the check: looked at again this much later. */
    const val RUN_RECHECK_MS = 400L

    /** A run still playing this long after the fold is treated as stuck (it lasts under a second). */
    const val RUN_STUCK_MS = 4000L

    /** After a fix, home is looked at again this much later (logged, never fixed in a loop). */
    const val VERIFY_AFTER_MS = 500L

    /** Below this alpha a view counts as hidden (a fade can leave 0.999). */
    const val HIDDEN_ALPHA = 0.98f

    /** A drag layer shifted further than this (px) is off its rest. */
    const val OFFSET_PX = 2f

    /** What home looked like at the check (plain values gathered from the launcher). */
    data class Snapshot(
        /** Since the fold change (ms). */
        val sinceFoldMs: Long,
        /** "INNER" / "COVER", for the log. */
        val screen: String,
        /** The launcher is showing home (resumed, or started with its window shown). */
        val showingHome: Boolean,
        /** In the home state (not all apps, overview, a state transition). */
        val atRestState: Boolean,
        /** An unfold run is playing now (it moves views on purpose). */
        val runPlaying: Boolean,
        /** The window content (DecorView) alpha. */
        val decorAlpha: Float,
        /** The launcher's root view alpha and whether it is VISIBLE. */
        val rootAlpha: Float,
        val rootVisible: Boolean,
        /** The drag layer (everything on home): alpha and horizontal shift. */
        val dragLayerAlpha: Float,
        val dragLayerShiftPx: Float,
        /** The workspace (pages) and the dock: alpha and VISIBLE. */
        val workspaceAlpha: Float,
        val workspaceVisible: Boolean,
        val hotseatAlpha: Float,
        val hotseatVisible: Boolean,
        /** The -1 feed: the launcher's overlay progress (0 home, 1 feed) and whether its window is attached. */
        val overlayProgress: Float,
        val feedWindowAttached: Boolean,
        /** Hidden for a per-screen rebuild (ScreenScope's reveal gate), and for how long. */
        val hiddenForRebuild: Boolean,
        val hiddenForRebuildMs: Long,
        /** FoldMotion: home hidden while it waits to be posed, a pose held without a run, frames held. */
        val homeHiddenForPose: Boolean,
        val posedNotPlaying: Boolean,
        val framesHeld: Boolean,
        /** Launcher3 holds every frame until this launcher's first bind. */
        val firstBindPending: Boolean,
    )

    enum class Fix(val label: String) {
        REVEAL_REBUILD("rebuild reveal forced"),
        SHOW_WINDOW("window content shown"),
        SHOW_ROOT("root shown"),
        RELEASE_HOLDS("unfold holds let go (pose, hidden home, held frames)"),
        RESET_FEED("feed progress put back to home"),
        SHOW_DRAG_LAYER("home layer shown"),
        SHOW_WORKSPACE("pages shown"),
        SHOW_HOTSEAT("dock shown"),
        BIND_FROM_MEMORY("home bound again"),
    }

    /** [defer]: look again after this many ms instead (a run still playing); nothing fixed now. */
    data class Verdict(val problems: List<String>, val fixes: Set<Fix>, val defer: Long? = null) {
        val ok: Boolean get() = problems.isEmpty() && defer == null
    }

    private fun hidden(alpha: Float) = alpha < HIDDEN_ALPHA

    private fun f(v: Float) = "%.2f".format(java.util.Locale.US, v)

    @JvmStatic
    fun evaluate(s: Snapshot): Verdict {
        val problems = ArrayList<String>()
        val fixes = LinkedHashSet<Fix>()
        // Hidden for a rebuild: always shown again, home showing or not (the window keeps alpha 0)
        if (s.hiddenForRebuild) {
            problems += "hidden for a per-screen rebuild ${s.hiddenForRebuildMs} ms"
            fixes += Fix.REVEAL_REBUILD
        }
        if (hidden(s.decorAlpha)) {
            problems += "window content alpha ${f(s.decorAlpha)}"
            fixes += Fix.SHOW_WINDOW
        }
        if (!s.showingHome) {
            // Nothing on screen to judge; what hides the window is put back above
            return Verdict(problems, fixes)
        }
        if (hidden(s.rootAlpha) || !s.rootVisible) {
            problems += "root alpha ${f(s.rootAlpha)}${if (s.rootVisible) "" else ", not visible"}"
            fixes += Fix.SHOW_ROOT
        }
        if (s.runPlaying && s.sinceFoldMs < RUN_STUCK_MS) {
            // A run moves and fades on purpose; it ends by itself well before RUN_STUCK_MS
            return if (fixes.isEmpty()) Verdict(emptyList(), emptySet(), RUN_RECHECK_MS) else Verdict(problems, fixes)
        }
        val holdNames = ArrayList<String>()
        if (s.homeHiddenForPose) holdNames += "home hidden for the unfold pose"
        if (s.posedNotPlaying) holdNames += "pose held, no run"
        if (s.framesHeld) holdNames += "frames held for a rebind"
        if (s.runPlaying) holdNames += "unfold run still playing after ${s.sinceFoldMs} ms"
        if (holdNames.isNotEmpty()) {
            problems += holdNames.joinToString(", ")
            fixes += Fix.RELEASE_HOLDS
        }
        // The -1 feed's window is gone but home still sits where the feed was (shifted, faded)
        val feedStuck = s.overlayProgress > 0f && !s.feedWindowAttached
        if (feedStuck) {
            problems += "feed progress ${f(s.overlayProgress)} with no feed window"
            fixes += Fix.RESET_FEED
        }
        if (s.atRestState) {
            val feedShowing = s.overlayProgress > 0f && s.feedWindowAttached
            if (!feedShowing && !feedStuck && (hidden(s.dragLayerAlpha) || kotlin.math.abs(s.dragLayerShiftPx) > OFFSET_PX)) {
                problems += "home layer alpha ${f(s.dragLayerAlpha)}, shifted ${s.dragLayerShiftPx.toInt()} px"
                fixes += Fix.SHOW_DRAG_LAYER
            }
            if (hidden(s.workspaceAlpha) || !s.workspaceVisible) {
                problems += "pages alpha ${f(s.workspaceAlpha)}${if (s.workspaceVisible) "" else ", not visible"}"
                fixes += Fix.SHOW_WORKSPACE
            }
            if (hidden(s.hotseatAlpha) || !s.hotseatVisible) {
                problems += "dock alpha ${f(s.hotseatAlpha)}${if (s.hotseatVisible) "" else ", not visible"}"
                fixes += Fix.SHOW_HOTSEAT
            }
        }
        if (s.firstBindPending) {
            problems += "first bind still to come (nothing drawn)"
            fixes += Fix.BIND_FROM_MEMORY
        }
        return Verdict(problems, fixes)
    }

    /** The FoldHome line for a check. */
    @JvmStatic
    fun logLine(s: Snapshot, v: Verdict, fixed: List<String>): String {
        val head = "home guard (+${s.sinceFoldMs} ms after the fold to ${s.screen})"
        if (!s.showingHome && v.problems.isEmpty()) return "$head: ok (home not in front)"
        if (v.problems.isEmpty()) {
            return "$head: ok (window ${f(s.decorAlpha)}, home layer ${f(s.dragLayerAlpha)}, pages ${f(s.workspaceAlpha)}, dock ${f(s.hotseatAlpha)}" +
                (if (s.overlayProgress > 0f) ", feed ${f(s.overlayProgress)}" else "") + ")"
        }
        val fix = if (fixed.isEmpty()) "nothing fixed" else "fixed: ${fixed.joinToString("; ")}"
        return "$head: HOME WAS HIDDEN: ${v.problems.joinToString("; ")}; $fix"
    }
}
