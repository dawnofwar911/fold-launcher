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

package app.lawnchair.dock

import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Origami Dock v2 (work/dock-design/DESIGN.md §4.4, §6.2, §6.3): split, pop-up, drag targets and
// the dock's own app drawer, as pure rules (no Android types) for OrigamiDockSplitTest.

/** The half of the screen an app is split into. Ints are WMShell's SPLIT_POSITION_* values. */
enum class DockSplitSide(val wmShellPosition: Int) {
    LEFT(0),
    RIGHT(1),
    ;

    val opposite: DockSplitSide get() = if (this == LEFT) RIGHT else LEFT
}

/** Where a dragged icon was dropped (§4.4). */
enum class DockDropTarget { FULL_SCREEN, LEFT, RIGHT, POPUP, CANCEL }

/**
 * The drag targets of board 04, in screen px. Portrait and landscape both split left | right on
 * the Fold's inner screen; the "hinge" is the middle of the width.
 */
data class DockDropZones(
    val full: DockRect,
    val left: DockRect,
    val right: DockRect,
    val popup: DockRect?,
    /** At or below this y (the dock and the bottom 96 dp) a drop cancels. */
    val cancelTop: Int,
) {
    /** The target under the finger: pop-up first (it sits over the inner edges of both halves). */
    fun hitTest(x: Float, y: Float): DockDropTarget = when {
        y >= cancelTop -> DockDropTarget.CANCEL
        popup != null && popup.contains(x, y) -> DockDropTarget.POPUP
        full.contains(x, y) -> DockDropTarget.FULL_SCREEN
        right.contains(x, y) -> DockDropTarget.RIGHT
        left.contains(x, y) -> DockDropTarget.LEFT
        // Between targets (the 6 dp each side of the hinge, the gap under the band): the nearer half
        y > full.bottom -> if (x >= (left.right + right.left) / 2f) DockDropTarget.RIGHT else DockDropTarget.LEFT
        else -> DockDropTarget.FULL_SCREEN
    }

    fun rectOf(target: DockDropTarget): DockRect? = when (target) {
        DockDropTarget.FULL_SCREEN -> full
        DockDropTarget.LEFT -> left
        DockDropTarget.RIGHT -> right
        DockDropTarget.POPUP -> popup
        DockDropTarget.CANCEL -> null
    }

    companion object {
        const val MARGIN_DP = 12
        const val HINGE_GAP_DP = 6
        const val BAND_TOP_DP = 44
        const val BAND_BOTTOM_DP = 104
        const val HALVES_TOP_DP = 114
        const val HALVES_ABOVE_DOCK_DP = 16
        const val POPUP_W_DP = 184
        const val POPUP_H_DP = 112
        const val POPUP_ABOVE_DOCK_DP = 110
        const val CANCEL_BOTTOM_DP = 96

        fun of(screenW: Int, screenH: Int, density: Float, dockTop: Int, popupAvailable: Boolean): DockDropZones {
            fun px(dp: Number) = (dp.toFloat() * density).roundToInt()
            val hinge = screenW / 2
            val bottom = max(px(HALVES_TOP_DP + 40), dockTop - px(HALVES_ABOVE_DOCK_DP))
            val full = DockRect(px(MARGIN_DP), px(BAND_TOP_DP), screenW - px(MARGIN_DP), px(BAND_BOTTOM_DP))
            val left = DockRect(px(MARGIN_DP), px(HALVES_TOP_DP), hinge - px(HINGE_GAP_DP), bottom)
            val right = DockRect(hinge + px(HINGE_GAP_DP), px(HALVES_TOP_DP), screenW - px(MARGIN_DP), bottom)
            val popup = if (popupAvailable) {
                val w = px(POPUP_W_DP)
                val h = px(POPUP_H_DP)
                val b = max(px(HALVES_TOP_DP) + h, dockTop - px(POPUP_ABOVE_DOCK_DP))
                DockRect(hinge - w / 2, b - h, hinge - w / 2 + w, b)
            } else {
                null
            }
            val cancelTop = min(dockTop, screenH - px(CANCEL_BOTTOM_DP))
            return DockDropZones(full, left, right, popup, cancelTop)
        }
    }
}

/**
 * What the window list says the screen is (window types and bounds only, C5).
 * SETTLING: windows that are neither one full screen, a tiled split nor a pop-up over them: an
 * animation in flight (build 292: a check 2 s after moveToSideStage saw a half window still
 * sliding in, [27,61][1093,2443], and called it full screen; the split settled a moment later).
 */
enum class DockWindowsResult { SPLIT, POPUP, FULL_SCREEN, SETTLING, UNKNOWN }

/**
 * One window from the window list: its type (DockForegroundRules.WINDOW_*) and bounds, and the
 * package drawing it when the reader asked for it ([pkg] null otherwise).
 */
data class DockWindowBox(val type: Int, val rect: DockRect, val pkg: String? = null)

object DockSplitCheck {
    /** A window this close to an edge (fraction of the screen) touches it. */
    private const val EDGE = 0.03f

    /**
     * SPLIT: two app windows tile the screen, left | right **or** top | bottom (One UI splits the
     * Fold's inner screen top | bottom when it is taller than wide; build 292 saw
     * [0,0][2256,1244] + [0,1260][2256,2504] and called it full screen), or the divider window is
     * listed and every big app window is a half. POPUP: a small app window (under 85 % both ways)
     * over full-screen or split windows. FULL_SCREEN: the big app windows all cover the screen.
     * SETTLING: anything else (windows mid-animation). UNKNOWN: no app windows (window list off).
     */
    fun result(windows: List<DockWindowBox>, screenW: Int, screenH: Int): DockWindowsResult {
        if (screenW <= 0 || screenH <= 0) return DockWindowsResult.UNKNOWN
        val divider = windows.any { it.type == DockForegroundRules.WINDOW_SPLIT_DIVIDER }
        val apps = appRects(windows, divider)
        if (apps.isEmpty()) return if (divider) DockWindowsResult.SETTLING else DockWindowsResult.UNKNOWN
        val small = apps.filter { isSmall(it, screenW, screenH) }
        val big = apps - small.toSet()
        val split = tiledPair(big, screenW, screenH) != null ||
            (divider && big.isNotEmpty() && big.all { halfOf(it, screenW, screenH) != null })
        if (split) return if (small.isNotEmpty() && big.size <= 2) DockWindowsResult.POPUP else DockWindowsResult.SPLIT
        val allFull = big.isNotEmpty() && big.all { isFull(it, screenW, screenH) }
        return when {
            allFull && small.isNotEmpty() -> DockWindowsResult.POPUP
            allFull && !divider -> DockWindowsResult.FULL_SCREEN
            big.isEmpty() -> DockWindowsResult.POPUP // only pop-ups (the app behind may be home or not listed)
            else -> DockWindowsResult.SETTLING
        }
    }

    /** The way the screen is split ("left | right" / "top | bottom"), or null when it isn't tiled. */
    fun orientation(windows: List<DockWindowBox>, screenW: Int, screenH: Int): String? {
        val divider = windows.any { it.type == DockForegroundRules.WINDOW_SPLIT_DIVIDER }
        val apps = appRects(windows, divider).filterNot { isSmall(it, screenW, screenH) }
        tiledPair(apps, screenW, screenH)?.let { return it }
        return apps.firstNotNullOfOrNull { halfOf(it, screenW, screenH) }
    }

    /**
     * The app windows' bounds, with one app's own panes counted as one window (build 313, 03:53:22:
     * Samsung Settings on the inner screen draws its list and its page as two windows,
     * [0,0][857,2504] + [857,0][2256,2504], no divider; the dock read that as a split and only tried
     * launch adjacent, which opened Glance full screen). Two panes are one app when they are the same
     * package, or when nothing divides them: no divider window and no gap (a real split leaves the
     * divider's 16 px between its halves, [0,0][1120,2504] + [1136,0][2256,2504]).
     */
    fun appRects(windows: List<DockWindowBox>, divider: Boolean): List<DockRect> {
        val apps = windows.filter { it.type == DockForegroundRules.WINDOW_APPLICATION && it.rect.width > 0 && it.rect.height > 0 }.toMutableList()
        var merged = true
        while (merged && apps.size > 1) {
            merged = false
            loop@ for (i in apps.indices) for (j in i + 1 until apps.size) {
                val a = apps[i]
                val b = apps[j]
                if (!panesOfOneApp(a, b, divider)) continue
                val u = DockRect(min(a.rect.left, b.rect.left), min(a.rect.top, b.rect.top), max(a.rect.right, b.rect.right), max(a.rect.bottom, b.rect.bottom))
                apps.removeAt(j)
                apps[i] = DockWindowBox(a.type, u, a.pkg ?: b.pkg)
                merged = true
                break@loop
            }
        }
        return apps.map { it.rect }
    }

    /** [a] and [b] sit edge to edge (side by side or stacked, the same span) and belong to one app. */
    fun panesOfOneApp(a: DockWindowBox, b: DockWindowBox, divider: Boolean): Boolean {
        val ra = a.rect
        val rb = b.rect
        val sideBySide = abs(ra.top - rb.top) <= FLUSH_PX && abs(ra.bottom - rb.bottom) <= FLUSH_PX &&
            (abs(ra.right - rb.left) <= FLUSH_PX || abs(rb.right - ra.left) <= FLUSH_PX)
        val stacked = abs(ra.left - rb.left) <= FLUSH_PX && abs(ra.right - rb.right) <= FLUSH_PX &&
            (abs(ra.bottom - rb.top) <= FLUSH_PX || abs(rb.bottom - ra.top) <= FLUSH_PX)
        if (!sideBySide && !stacked) return false
        val samePkg = a.pkg != null && a.pkg == b.pkg
        val otherPkg = a.pkg != null && b.pkg != null && a.pkg != b.pkg
        return samePkg || (!divider && !otherPkg)
    }

    /** Panes closer than this (px) touch: a split's halves are the divider's width apart. */
    const val FLUSH_PX = 3

    fun isFull(r: DockRect, w: Int, h: Int): Boolean = r.width >= w * 0.95f && r.height >= h * 0.9f

    fun isSmall(r: DockRect, w: Int, h: Int): Boolean = r.width < w * 0.85f && r.height < h * 0.85f

    /** "left | right" or "top | bottom" when [r] is one half of a split (spans the screen one way, 30–70 % the other, on an edge). */
    fun halfOf(r: DockRect, w: Int, h: Int): String? {
        val ex = w * EDGE
        val ey = h * EDGE
        if (r.height >= h * 0.9f && r.width in (w * 0.3f).toInt()..(w * 0.7f).toInt() && (r.left <= ex || r.right >= w - ex)) return "left | right"
        if (r.width >= w * 0.9f && r.height in (h * 0.3f).toInt()..(h * 0.7f).toInt() && (r.top <= ey || r.bottom >= h - ey)) return "top | bottom"
        return null
    }

    /** Two halves of the same kind on opposite edges that don't overlap (by more than 1 % of the smaller). */
    private fun tiledPair(apps: List<DockRect>, w: Int, h: Int): String? {
        for (i in apps.indices) for (j in i + 1 until apps.size) {
            val a = apps[i]
            val b = apps[j]
            val ka = halfOf(a, w, h) ?: continue
            if (ka != halfOf(b, w, h)) continue
            val ix = max(0, min(a.right, b.right) - max(a.left, b.left))
            val iy = max(0, min(a.bottom, b.bottom) - max(a.top, b.top))
            val smaller = min(a.width.toLong() * a.height, b.width.toLong() * b.height)
            if (ix.toLong() * iy > smaller / 100) continue
            val opposite = if (ka == "left | right") {
                (a.left <= w * EDGE && b.right >= w - w * EDGE) || (b.left <= w * EDGE && a.right >= w - w * EDGE)
            } else {
                (a.top <= h * EDGE && b.bottom >= h - h * EDGE) || (b.top <= h * EDGE && a.bottom >= h - h * EDGE)
            }
            if (opposite) return ka
        }
        return null
    }

    /** The log's short description of the app windows: "2 app windows [0,0][1122,2504] [1134,0][2256,2504], divider". */
    fun describe(windows: List<DockWindowBox>): String {
        val apps = windows.filter { it.type == DockForegroundRules.WINDOW_APPLICATION }
        val divider = windows.any { it.type == DockForegroundRules.WINDOW_SPLIT_DIVIDER }
        val merged = appRects(windows, divider).size
        return "${apps.size} app window${if (apps.size == 1) "" else "s"}" +
            apps.joinToString("") { " [${it.rect.left},${it.rect.top}][${it.rect.right},${it.rect.bottom}]${it.pkg?.let { p -> " $p" } ?: ""}" } +
            (if (divider) ", divider" else "") +
            if (merged in 1 until apps.count { it.rect.width > 0 && it.rect.height > 0 }) ", panes of one app counted as one window" else ""
    }

    /**
     * The package on the [side] half of a split (the app a drop on the other half keeps), from
     * windows read with their packages; null when it isn't known.
     */
    fun packageOnSide(windows: List<DockWindowBox>, side: DockSplitSide, screenW: Int, screenH: Int): String? {
        val apps = windows.filter { it.type == DockForegroundRules.WINDOW_APPLICATION && it.pkg != null && !isSmall(it.rect, screenW, screenH) }
        val vertical = apps.any { halfOf(it.rect, screenW, screenH) == "top | bottom" }
        return apps.firstOrNull {
            val c = if (vertical) (it.rect.top + it.rect.bottom) / 2f < screenH / 2f else (it.rect.left + it.rect.right) / 2f < screenW / 2f
            // top counts as the left / first side, as WMShell's SPLIT_POSITION_TOP_OR_LEFT
            if (side == DockSplitSide.LEFT) c else !c
        }?.pkg
    }
}

/**
 * Waits for the windows to settle after one try (build 292 checked once at a fixed 0.7–0.8 s and
 * read animations as "full screen", then fired the next way on top of a split that was working).
 * Fed a reading every [POLL_MS]; answers when a result held for two readings in a row:
 * SPLIT / POPUP at once, FULL_SCREEN only once [FULL_SCREEN_AFTER_MS] have passed since the try
 * (an app takes ~0.5–0.7 s to come up, so the screen reads "full screen" before anything has
 * happened) and it held [FULL_SCREEN_HOLD_MS]. Still settling at [DEADLINE_MS]: undecided, and
 * the caller tries nothing more (never stack launches on a screen it can't read).
 */
class DockSplitWatch(
    private val startedAt: Long,
    /**
     * A split was up before the try: the screen going full screen with the dropped app in front is
     * itself the answer (One UI closed the split), no need to wait [FULL_SCREEN_AFTER_MS].
     */
    private val fromSplit: Boolean = false,
    /**
     * The window list is on: no app windows at all is a moment between two windows (build 313,
     * 03:53:11: "0 app windows" for 0.4 s while Settings replaced the split), not "can't read".
     */
    private val windowListOn: Boolean = false,
) {
    sealed interface Verdict {
        data object Wait : Verdict
        data class Done(val result: DockWindowsResult, val ms: Long) : Verdict
        data class Undecided(val last: DockWindowsResult, val ms: Long) : Verdict
    }

    private var last: DockWindowsResult? = null
    private var lastSignature: String? = null
    private var since = 0L

    /**
     * [targetShown]: whether the app being opened has come to the front. A split that was already
     * up before the try (a third app dropped on a split, build 307) reads SPLIT at once; it only
     * counts once the app came up in it, else the watch runs to its deadline.
     */
    fun feed(result: DockWindowsResult, signature: String, now: Long, targetShown: Boolean = true): Verdict {
        val ms = now - startedAt
        if (result != last || signature != lastSignature) {
            last = result
            lastSignature = signature
            since = now
            return if (ms >= DEADLINE_MS) verdictAtDeadline(result, ms) else Verdict.Wait
        }
        val held = now - since
        val done = when (result) {
            DockWindowsResult.SPLIT, DockWindowsResult.POPUP -> targetShown && held >= POLL_MS / 2
            DockWindowsResult.FULL_SCREEN -> if (fromSplit) {
                targetShown && held >= FROM_SPLIT_HOLD_MS
            } else {
                ms >= FULL_SCREEN_AFTER_MS && held >= FULL_SCREEN_HOLD_MS
            }
            DockWindowsResult.UNKNOWN -> !windowListOn || held >= UNKNOWN_HOLD_MS
            DockWindowsResult.SETTLING -> false
        }
        if (done) return Verdict.Done(result, ms)
        return if (ms >= DEADLINE_MS) verdictAtDeadline(result, ms) else Verdict.Wait
    }

    private fun verdictAtDeadline(result: DockWindowsResult, ms: Long): Verdict = when (result) {
        DockWindowsResult.SETTLING -> Verdict.Undecided(result, ms)
        else -> Verdict.Done(result, ms)
    }

    companion object {
        /** Build 390: was 400 ms; the readings decide nothing earlier than they did (see [feed]). */
        const val FIRST_READ_MS = 200L
        const val POLL_MS = 200L
        const val FULL_SCREEN_AFTER_MS = 1800L
        const val FULL_SCREEN_HOLD_MS = 600L
        const val DEADLINE_MS = 4500L
        const val FROM_SPLIT_HOLD_MS = 400L
        const val UNKNOWN_HOLD_MS = 1000L
    }
}

/** The ways the dock can try to open an app beside the one on screen, in the order tried. */
enum class DockSplitMethod(val log: String) {
    /**
     * WMShell's own split command through Shizuku (`dumpsys activity service SystemUIService
     * WMShell splitscreen moveToSideStage`). Build 292 ran it while two apps were already split
     * and SystemUI restarted (pid 6407 → 11026, lock screen, gesture bar gone) at 23:07:50 on
     * 30 Dec 2026; build 307 showed it is the only way that splits from full screen on One UI
     * (launch adjacent opened full screen 4 times out of 4). So: Origami Dock › Split with
     * Shizuku, on by default, only from one full-screen app (a split that is up goes through
     * [SHELL_REPLACE]), one call at a time at least [DockWmShellGuard.MIN_GAP_MS] apart, SystemUI's
     * pid read before and after; a SystemUI restart turns it off until Origami restarts. Build 332
     * re-read of the 292 restart: the split was not up at the call; Messages had opened full
     * screen over it and the task moved (Hark) had been on that split 1.4 s before
     * ([DockSplitMembers]).
     */
    SHELL_SPLIT("Shizuku: WMShell splitscreen moveToSideStage"),

    /**
     * A drop on a split that is up and settled (build 332, Alex 31 Dec 2026 10:18: "the second
     * split must be honoured"): WMShell moveToSideStage of the dropped app's own task, which is not
     * in the split, on the asked side while the split stays up. AOSP's StageCoordinator.moveToStage
     * puts the task into the stage at that position and evicts the task that was there, so the app
     * on the other half stays. Never a task that was on a split One UI just closed
     * ([DockSplitMembers]): both SystemUI restarts (build 292 23:07:49 Hark, build 332 10:18:11
     * Hark) moved such a task 1–2 s after One UI had closed the split. No task yet: started behind
     * first ([DockSplitReplace.afterBehind]). Never a launch adjacent first (One UI closes the split
     * for it, 4 drops of 4 in builds 313 and 332), and no rejoin afterwards.
     */
    SHELL_REPLACE("Shizuku: replace one half of the split (WMShell moveToSideStage of the dropped app's own task, split stays up)"),

    /** startActivity with FLAG_ACTIVITY_LAUNCH_ADJACENT | NEW_TASK | MULTIPLE_TASK from the service (public API). */
    ADJACENT("launch adjacent (LAUNCH_ADJACENT | NEW_TASK | MULTIPLE_TASK)"),

    /**
     * The accessibility "toggle split screen" system action (public API, only when the system
     * lists it in getSystemActions()), then the other app launched adjacent into the free half.
     * Never while a split is up (it would close it).
     */
    A11Y_TOGGLE("accessibility toggle split screen, then launch adjacent"),

    /** am start --windowingMode 5 through Shizuku: a pop-up (freeform) window. */
    SHELL_POPUP("Shizuku: am start --windowingMode 5 (pop-up)"),

    /** ActivityOptions.setLaunchBounds + the hidden setLaunchWindowingMode(5) by reflection. */
    OPTIONS_POPUP("ActivityOptions launch bounds + windowing mode 5 (pop-up, reflection)"),
}

object DockSplitPlan {
    /**
     * What to try for "open beside", one at a time with a settled check after each: the
     * WMShell command only with its developer option on (and Shizuku), then the plain adjacent
     * launch, then the accessibility split toggle when the system offers it. No pop-up fallback
     * (build 292: the pop-up fired on top of a split that had worked and One UI threw it away,
     * "App does not support split screen"); pop-up stays its own menu row and drop target.
     */
    fun forSplit(shellSplit: Boolean, toggleListed: Boolean, splitUp: Boolean = false): List<DockSplitMethod> = buildList {
        // A split is up. With Split with Shizuku: replace the asked half in place (SHELL_REPLACE) and
        // nothing else: a launch adjacent makes One UI close the split (builds 313 and 332, 4 of 4),
        // and moving the kept app back afterwards restarted SystemUI (build 332 10:18:11). When the
        // replace can't run, the split stays as it was and the user is told why.
        // Without Shizuku: the plain adjacent launch, the only public way (One UI decides).
        // Never the toggle (it would close the split).
        if (splitUp) {
            add(if (shellSplit) DockSplitMethod.SHELL_REPLACE else DockSplitMethod.ADJACENT)
            return@buildList
        }
        if (shellSplit) add(DockSplitMethod.SHELL_SPLIT)
        add(DockSplitMethod.ADJACENT)
        if (toggleListed) add(DockSplitMethod.A11Y_TOGGLE)
    }

    fun forPopup(shizuku: Boolean): List<DockSplitMethod> =
        if (shizuku) listOf(DockSplitMethod.SHELL_POPUP, DockSplitMethod.OPTIONS_POPUP) else listOf(DockSplitMethod.OPTIONS_POPUP)

    /** Intent flags for the adjacent launch (Intent.FLAG_* values). */
    const val FLAG_NEW_TASK = 0x10000000
    const val FLAG_MULTIPLE_TASK = 0x08000000
    const val FLAG_LAUNCH_ADJACENT = 0x00001000
    const val ADJACENT_FLAGS = FLAG_NEW_TASK or FLAG_MULTIPLE_TASK or FLAG_LAUNCH_ADJACENT

    /** AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN. */
    const val GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN = 7

    /** A pop-up's bounds: 60 % × 62 % of the screen on the chosen half's side of centre (§6.3). */
    fun popupBounds(screenW: Int, screenH: Int, side: DockSplitSide?): DockRect {
        val w = (screenW * 0.6f).roundToInt()
        val h = (screenH * 0.62f).roundToInt()
        val left = when (side) {
            DockSplitSide.LEFT -> screenW / 20
            DockSplitSide.RIGHT -> screenW - screenW / 20 - w
            null -> (screenW - w) / 2
        }
        val top = (screenH - h) / 3
        return DockRect(left, top, left + w, top + h)
    }
}

/** How a split or pop-up request ended. */
enum class DockSplitOutcome {
    SPLIT,
    POPUP,
    NOTHING_WORKED,
    UNDECIDED,
    UNCHECKED,
    CANCELLED,

    /** A third app dropped on a split: the split stayed as it was and the app never came up in it. */
    UNCHANGED,
}

/**
 * The try sequence as pure rules: which way runs next after a settled check, and when one is
 * skipped. One way at a time; the next only after the screen settled on "full screen" (nothing
 * happened); anything else on screen ends the request.
 */
object DockSplitSequence {
    sealed interface Next {
        data class Try(val index: Int) : Next
        data class Stop(val outcome: DockSplitOutcome) : Next
    }

    /** After the try at [index] settled on [result] (or stayed undecided). */
    fun afterCheck(methods: List<DockSplitMethod>, index: Int, result: DockWindowsResult, undecided: Boolean): Next = when {
        undecided -> Next.Stop(DockSplitOutcome.UNDECIDED)
        result == DockWindowsResult.SPLIT -> Next.Stop(DockSplitOutcome.SPLIT)
        result == DockWindowsResult.POPUP -> Next.Stop(DockSplitOutcome.POPUP)
        result == DockWindowsResult.UNKNOWN -> Next.Stop(DockSplitOutcome.UNCHECKED)
        result == DockWindowsResult.SETTLING -> Next.Stop(DockSplitOutcome.UNDECIDED)
        index + 1 < methods.size -> Next.Try(index + 1)
        else -> Next.Stop(DockSplitOutcome.NOTHING_WORKED)
    }

    /**
     * Before the try at [index]: [now] is a fresh reading. A later way never runs on top of a
     * split or pop-up that showed up late; the WMShell command never runs while split is up
     * (the build 292 SystemUI restart) and the toggle never does either (it would close it).
     * Returns a Stop, a reason to skip this way (then the caller moves on), or null to go ahead.
     */
    fun beforeTry(method: DockSplitMethod, index: Int, now: DockWindowsResult, splitAtStart: Boolean = false): Pair<Next.Stop?, String?> {
        // A split that was up before the request is not a result (build 307: "split before try 2/2"
        // ended a drop on Settings | Spark before anything was launched)
        if (index > 0 && !(splitAtStart && now == DockWindowsResult.SPLIT)) {
            if (now == DockWindowsResult.SPLIT) return Next.Stop(DockSplitOutcome.SPLIT) to null
            if (now == DockWindowsResult.POPUP) return Next.Stop(DockSplitOutcome.POPUP) to null
            if (now == DockWindowsResult.SETTLING) return Next.Stop(DockSplitOutcome.UNDECIDED) to null
        }
        val skip = when (method) {
            DockSplitMethod.SHELL_SPLIT ->
                if (now != DockWindowsResult.FULL_SCREEN) "the screen reads $now, not one full-screen app" else null
            DockSplitMethod.SHELL_REPLACE ->
                if (now != DockWindowsResult.SPLIT) "the screen reads $now, not a settled split" else null
            DockSplitMethod.A11Y_TOGGLE -> if (now == DockWindowsResult.SPLIT || now == DockWindowsResult.SETTLING) "split view is already up (the toggle would close it)" else null
            else -> null
        }
        return null to skip
    }

    /**
     * How a drop on a split that was already up ended: SPLIT only when the dropped app came up
     * (front) and the screen is still split; still split without it is UNCHANGED; full screen is
     * NOTHING_WORKED (One UI closed the split or opened the app over it).
     */
    fun replaceOutcome(result: DockWindowsResult, targetSeen: Boolean, undecided: Boolean): DockSplitOutcome = when {
        undecided || result == DockWindowsResult.SETTLING -> DockSplitOutcome.UNDECIDED
        result == DockWindowsResult.SPLIT -> if (targetSeen) DockSplitOutcome.SPLIT else DockSplitOutcome.UNCHANGED
        result == DockWindowsResult.POPUP -> DockSplitOutcome.POPUP
        result == DockWindowsResult.UNKNOWN -> DockSplitOutcome.UNCHECKED
        else -> DockSplitOutcome.NOTHING_WORKED
    }

    /**
     * Whether the user has moved on from the request: another app came to the front (not the app
     * being opened or the one it was opened beside), or Origami's home. One UI's recents and app
     * picker (the toggle's) and SystemUI don't count.
     */
    fun movedOn(front: String?, frontIsApp: Boolean, frontIsHome: Boolean, target: String, onScreen: String?, keep: String? = null): Boolean = when {
        frontIsHome -> true
        !frontIsApp -> false
        front == null -> false
        // the app kept on the other half of a split coming to the front is not moving on
        else -> front != target && front != onScreen && front != keep
    }
}

/** The shell commands run through Shizuku, and how their output is read. */
object DockShellCommands {
    val SYSTEMUI_SHELL = listOf("dumpsys", "activity", "service", "SystemUIService", "WMShell")

    fun wmShellHelp(): List<String> = SYSTEMUI_SHELL + "help"

    fun moveToSideStage(taskId: Int, side: DockSplitSide): List<String> =
        SYSTEMUI_SHELL + listOf("splitscreen", "moveToSideStage", taskId.toString(), side.wmShellPosition.toString())

    /** SystemUI's pid (`pidof`): read before and after every WMShell call ([DockWmShellGuard]). */
    fun systemUiPid(): List<String> = listOf("pidof", SYSTEM_UI_PACKAGE)

    const val SYSTEM_UI_PACKAGE = "com.android.systemui"

    /** The first number `pidof` printed, or null. */
    fun parsePid(output: String): Int? = output.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()?.takeIf { it > 0 }

    /** `ps -A -o PID,NAME`, when `pidof` isn't there. */
    fun processList(): List<String> = listOf("ps", "-A", "-o", "PID,NAME")

    /** SystemUI's pid from [processList]'s output: the line whose name is exactly com.android.systemui. */
    fun pidFromPs(output: String): Int? = output.lineSequence()
        .map { it.trim().split(Regex("\\s+")) }
        .firstOrNull { it.size >= 2 && it[1] == SYSTEM_UI_PACKAGE }
        ?.get(0)?.toIntOrNull()

    /** The pid in a SystemUIService dump's header ("SERVICE com.android.systemui/.SystemUIService f28b847 pid=11026 user=0"). */
    fun pidFromDump(output: String): Int? = Regex("SystemUIService\\s+\\S+\\s+pid=(\\d+)").find(output)?.groupValues?.get(1)?.toIntOrNull()

    /** WMShell's help from its "splitscreen" part on, one line, at most [max] chars (for the log). */
    fun helpSection(help: String, name: String = "splitscreen", max: Int = 700): String {
        val at = help.indexOf(name)
        if (at < 0) return "(no $name section)"
        val one = help.substring(at).replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        return if (one.length <= max) one else one.substring(0, max) + "…"
    }

    fun startPopup(flatComponent: String, userId: Int): List<String> =
        listOf("am", "start", "--windowingMode", "5", "--user", userId.toString(), "-n", flatComponent)

    fun taskList(): List<String> = listOf("am", "stack", "list")
    fun taskListFallback(): List<String> = listOf("dumpsys", "activity", "activities")

    /**
     * Recents (`dumpsys activity recents`, "* Recent #0: Task{… #9667 type=standard A=…}"): only to
     * explain an app [taskList] doesn't list. A task that is in recents but not running isn't
     * moved (WMShell's moveToSideStage throws for a task id it doesn't know, inside SystemUI).
     */
    fun recentTasks(): List<String> = listOf("dumpsys", "activity", "recents")

    /** What the dock's shell service appends to an output it cut (DockShellService.TRUNCATED_MARK). */
    const val TRUNCATED_MARK = "[dock shell: output truncated at "

    fun isTruncated(output: String): Boolean = output.contains(TRUNCATED_MARK)

    /** Whether WMShell's help lists the split command (Samsung may have its own split instead). */
    fun supportsMoveToSideStage(help: String): Boolean = help.contains("moveToSideStage", ignoreCase = true)

    /** WMShell answers an unknown command with its help or an error line; a known one prints nothing. */
    fun moveLooksRefused(output: String): Boolean {
        val o = output.lowercase(Locale.ROOT)
        return o.contains("unknown") || o.contains("error") || o.contains("exception") || o.contains("not found") ||
            o.contains("usage:") || o.contains("invalid")
    }

    /** "exit=0\n<output>" from DockShellService, split into the exit code and the text. */
    fun parseResult(raw: String?): Pair<Int, String> {
        if (raw == null) return -1 to ""
        val nl = raw.indexOf('\n')
        val head = if (nl < 0) raw else raw.substring(0, nl)
        val code = head.removePrefix("exit=").trim().toIntOrNull() ?: -1
        return code to (if (nl < 0) "" else raw.substring(nl + 1))
    }
}

/**
 * Keeps the WMShell split command safe (build 292 restarted SystemUI with it; build 307 needs it,
 * since nothing else splits from full screen on One UI): one call at a time at least
 * [MIN_GAP_MS] apart, SystemUI's pid read before and after each call, and the way turned off
 * for the rest of the session (until Origami's process restarts) once SystemUI restarted
 * within [ATTRIBUTE_MS] of one of our calls, or showed up with another pid in a call's own dump.
 * Pure rules (times in uptime ms) for OrigamiDockSplitShizukuTest.
 */
class DockWmShellGuard {
    /** Why the way is off for this session, or null while it may run. */
    @Volatile
    var disabledReason: String? = null
        private set

    private var lastPid: Int? = null
    private var lastCallAt: Long? = null

    /** How long to wait before the next call may run (0 = now). */
    @Synchronized
    fun waitMs(now: Long): Long = lastCallAt?.let { maxOf(0L, it + MIN_GAP_MS - now) } ?: 0L

    /**
     * A fresh SystemUI pid just before a call. False (and the way turned off) when SystemUI has a
     * new pid soon after our last call, or the pid can't be read at all: never call blind.
     */
    @Synchronized
    fun beforeCall(pid: Int?, now: Long): Boolean {
        if (disabledReason != null) return false
        if (pid == null) return false
        val last = lastPid
        val at = lastCallAt
        if (last != null && pid != last && at != null && now - at <= ATTRIBUTE_MS) {
            disable("SystemUI restarted (pid $last → $pid) ${(now - at) / 1000} s after a WMShell split")
            return false
        }
        lastPid = pid
        return true
    }

    /** A call ran at [now]; [dumpPid] is the pid in its own output, if it printed one. */
    @Synchronized
    fun called(now: Long, dumpPid: Int?): Boolean {
        lastCallAt = now
        val last = lastPid
        if (dumpPid != null && last != null && dumpPid != last) {
            disable("SystemUI had another pid during the WMShell call (pid $last → $dumpPid)")
            return false
        }
        if (dumpPid != null) lastPid = dumpPid
        return disabledReason == null
    }

    /** A read-only WMShell call (its help) printed [dumpPid]: false (way off) when SystemUI's pid changed. */
    @Synchronized
    fun observed(dumpPid: Int?): Boolean {
        val last = lastPid
        if (dumpPid != null && last != null && dumpPid != last) {
            disable("SystemUI had another pid in WMShell's help (pid $last → $dumpPid)")
            return false
        }
        if (dumpPid != null) lastPid = dumpPid
        return disabledReason == null
    }

    /** SystemUI's pid read a moment after a call settled: false (way off) when it changed or is gone. */
    @Synchronized
    fun afterCall(pid: Int?): Boolean {
        val last = lastPid
        if (last != null && pid != last) {
            disable(if (pid == null) "SystemUI not running after a WMShell split (pid $last gone)" else "SystemUI restarted (pid $last → $pid) after a WMShell split")
            return false
        }
        return disabledReason == null
    }

    @Synchronized
    fun disable(reason: String) {
        if (disabledReason == null) disabledReason = reason
    }

    companion object {
        const val MIN_GAP_MS = 1500L
        const val ATTRIBUTE_MS = 60_000L

        /** How long after a split settled the second pid reading is taken. */
        const val AFTER_CHECK_MS = 1000L
    }
}

/** A task from the shell's task list: its id, the package it belongs to and whether it's visible. */
data class DockTask(val id: Int, val pkg: String, val visible: Boolean?, val activity: String? = null)

/**
 * One read of the task list: the tasks, which command gave them, how big the output was and
 * whether the shell service cut it. Build 385: `am stack list` was cut at 16 KB on One UI, which
 * is 20 root tasks (every read said 18–20 tasks), so an app whose task was further down (Spark's
 * task 9538, which turned up visible after the split; Settings 9667 and Messages 9673 once
 * another app had taken their half and sent them to the back) read as "has no task".
 */
data class DockTaskRead(val tasks: List<DockTask>, val source: String, val bytes: Int, val truncated: Boolean) {
    /** For the log: "24 tasks (am stack list, 19 KB, whole)". */
    fun describe(): String = "${tasks.size} tasks ($source, ${(bytes + 512) / 1024} KB, ${if (truncated) "CUT: tasks further down are missing" else "whole"})"

    companion object {
        fun of(output: String, source: String): DockTaskRead =
            DockTaskRead(DockTaskList.parse(output), source, output.length, DockShellCommands.isTruncated(output))
    }
}

object DockTaskList {
    // am stack list: "  taskId=123: com.android.chrome/org.chromium.chrome.browser.ChromeTabbedActivity bounds=[...] userId=0 visible=true ..."
    private val stackLine = Regex("""taskId=(\d+):\s*([A-Za-z0-9_.]+)/(\S*)(.*)""")

    // dumpsys activity activities: "* Task{e3f1a2 #123 type=standard A=10171:com.android.chrome U=0 visible=true mode=fullscreen ...}"
    private val taskLine = Regex("""Task\{\S+ #(\d+) type=(\w+) (?:A|I)=(?:\d+:)?([A-Za-z0-9_.]+)(.*)""")
    private val visibleField = Regex("""visible=(true|false)""")

    /** Every task found in either format, first occurrence of an id kept, in the order listed (top first). */
    fun parse(output: String): List<DockTask> {
        val out = LinkedHashMap<Int, DockTask>()
        output.lineSequence().forEach { line ->
            stackLine.find(line)?.let { m ->
                val id = m.groupValues[1].toInt()
                val vis = visibleField.find(m.groupValues[4])?.groupValues?.get(1)?.toBooleanStrictOrNull()
                out.putIfAbsent(id, DockTask(id, m.groupValues[2], vis, m.groupValues[3].takeIf { it.isNotEmpty() }))
                return@forEach
            }
            taskLine.find(line)?.let { m ->
                if (m.groupValues[2] != "standard") return@forEach
                val id = m.groupValues[1].toInt()
                val vis = visibleField.find(m.groupValues[4])?.groupValues?.get(1)?.toBooleanStrictOrNull()
                out.putIfAbsent(id, DockTask(id, m.groupValues[3], vis))
            }
        }
        return out.values.toList()
    }

    /**
     * The app on screen when the service doesn't know it (build 307: Origami's own Settings was on
     * screen, "to the right of ?", "no task found for the app on screen"): the one visible task
     * that isn't [target] or a home / recents package. Null when there isn't exactly one.
     */
    fun onlyVisibleOther(tasks: List<DockTask>, target: String, homes: Set<String>): DockTask? =
        tasks.filter { it.visible == true && it.pkg != target && it.pkg !in homes }.singleOrNull()

    fun visibleCount(tasks: List<DockTask>): Int = tasks.count { it.visible == true }

    /**
     * The task of [keep] to put back beside the dropped app (build 316's rejoin, no longer run): the one that was on
     * the split ([wasOnSplit], from the task list read at drag start) while it is still there and
     * not on screen; else the most recent task of [keep] that isn't on screen and isn't a home
     * screen (Origami's own package has its home task beside Settings).
     */
    fun keepTask(tasks: List<DockTask>, keep: String, wasOnSplit: Int?): DockTask? {
        wasOnSplit?.let { id -> tasks.firstOrNull { it.id == id && it.pkg == keep && it.visible != true }?.let { return it } }
        return tasks.firstOrNull { it.pkg == keep && it.visible != true && !looksLikeHome(it.activity) }
    }

    /** A launcher activity ("…Launcher", Origami's LauncherEntryActivity). */
    fun looksLikeHome(activity: String?): Boolean =
        activity != null && (activity.endsWith("Launcher") || activity.endsWith("LauncherEntryActivity") || activity.endsWith(".LauncherActivity"))

    /**
     * Why [pkg] has no task in [read], for the log: where (if anywhere) recents has it. [recents]
     * is `dumpsys activity recents` parsed, or null when it couldn't be read.
     */
    fun explainMissing(pkg: String, read: DockTaskRead, recents: List<DockTask>?): String {
        val inList = "not in ${read.describe()}"
        if (recents == null) return "$inList; recents unread"
        val mine = recents.filter { it.pkg == pkg }
        return if (mine.isEmpty()) {
            "$inList; not in recents either (${recents.size} recent tasks): no task at all"
        } else {
            "$inList; recents has ${mine.joinToString { "task ${it.id}${if (it.visible == true) " (visible)" else ""}" }}" +
                if (read.truncated) " (the list was cut)" else " (in recents, not running: not moved)"
        }
    }

    /** The task of [pkg]: a visible one first, else the first listed (the most recent). */
    fun taskOf(tasks: List<DockTask>, pkg: String): DockTask? {
        val mine = tasks.filter { it.pkg == pkg }
        return mine.firstOrNull { it.visible == true } ?: mine.firstOrNull()
    }
}

/** The dock's own app drawer (Alex, build 281): A–Z grid with search, in a panel above the dock. */
object DockDrawerLogic {
    const val CELL_DP = 88
    const val MIN_COLUMNS = 3
    const val MAX_COLUMNS = 8
    const val PANEL_MAX_WIDTH_DP = 760
    const val PANEL_GAP_ABOVE_DOCK_DP = 12
    const val PANEL_TOP_DP = 56
    const val PANEL_MAX_HEIGHT_FRACTION = 0.62f

    /** A row of the grid: a letter header spanning the row, or the app at [index] of the list. */
    sealed interface Row {
        data class Header(val letter: String) : Row
        data class App(val index: Int) : Row
    }

    /** "#" for anything that doesn't start with a letter A–Z (accents folded: "Écran" is E). */
    fun letterOf(label: String): String {
        val c = fold(label.trim()).firstOrNull()?.uppercaseChar() ?: return "#"
        return if (c in 'A'..'Z') c.toString() else "#"
    }

    /** Labels sorted the way the drawer shows them: "#" last, then A–Z by the locale's collation. */
    fun sortedIndices(labels: List<String>, locale: Locale = Locale.getDefault()): List<Int> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
        return labels.indices.sortedWith { a, b ->
            val la = letterOf(labels[a])
            val lb = letterOf(labels[b])
            when {
                la == "#" && lb != "#" -> 1
                la != "#" && lb == "#" -> -1
                else -> collator.compare(labels[a].trim(), labels[b].trim())
            }
        }
    }

    /**
     * The apps matching [query]: empty query = every app; otherwise labels that contain it
     * (case and accents ignored), those starting with it or with a word starting with it first.
     */
    fun filter(labels: List<String>, order: List<Int>, query: String): List<Int> {
        val q = fold(query.trim()).lowercase(Locale.ROOT)
        if (q.isEmpty()) return order
        val starts = mutableListOf<Int>()
        val words = mutableListOf<Int>()
        val contains = mutableListOf<Int>()
        for (i in order) {
            val l = fold(labels[i]).lowercase(Locale.ROOT)
            when {
                l.startsWith(q) -> starts += i
                l.split(' ', '-', '_', '.').any { it.startsWith(q) } -> words += i
                l.contains(q) -> contains += i
            }
        }
        return starts + words + contains
    }

    /** Grid rows with a letter header before each letter's apps; no headers while searching. */
    fun rows(labels: List<String>, shown: List<Int>, searching: Boolean): List<Row> {
        if (searching) return shown.map { Row.App(it) }
        val out = mutableListOf<Row>()
        var last: String? = null
        for (i in shown) {
            val letter = letterOf(labels[i])
            if (letter != last) {
                out += Row.Header(letter)
                last = letter
            }
            out += Row.App(i)
        }
        return out
    }

    fun columns(panelWidthDp: Float): Int = floor((panelWidthDp - 24f) / CELL_DP).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)

    /**
     * The drawer panel in screen px: centred, at least the dock's width and 70 % of the screen,
     * never wider than 760 dp or the screen less 24 dp each side; at most 62 % of the screen
     * tall, never above 56 dp from the top, its bottom 12 dp above the dock.
     */
    fun panelRect(screenW: Int, screenH: Int, density: Float, dockTop: Int, dockWidthPx: Int): DockRect {
        fun px(dp: Number) = (dp.toFloat() * density).roundToInt()
        val maxW = min(screenW - 2 * px(DockGeometry.SCREEN_MARGIN_DP), px(PANEL_MAX_WIDTH_DP))
        val w = max(dockWidthPx, (screenW * 0.7f).roundToInt()).coerceAtMost(maxW)
        val bottom = dockTop - px(PANEL_GAP_ABOVE_DOCK_DP)
        val top = max(px(PANEL_TOP_DP), bottom - (screenH * PANEL_MAX_HEIGHT_FRACTION).roundToInt()).coerceAtMost(max(0, bottom - px(160)))
        val left = (screenW - w) / 2
        return DockRect(left, max(0, top), left + w, bottom)
    }

    private fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
}

/** Drag from the dock or its drawer (§4.1 T2.1): when a touch on an icon becomes a drag. */
object DockDragRules {
    const val SLOP_AFTER_LONG_PRESS_DP = 8f
    const val QUICK_PULL_DP = 24f

    /** After a long-press (menu open), a move of 8 dp starts the drag and folds the menu away. */
    fun startsAfterLongPress(dxDp: Float, dyDp: Float): Boolean = kotlin.math.hypot(dxDp, dyDp) >= SLOP_AFTER_LONG_PRESS_DP

    /** Without a long-press: a quick pull up of 24 dp, mostly vertical, starts the drag. */
    fun startsByQuickPull(dxDp: Float, dyDp: Float): Boolean = -dyDp >= QUICK_PULL_DP && kotlin.math.abs(dxDp) <= -dyDp

    /** What a drop on [target] does with the app on screen: split side, or null for no split. */
    fun sideOf(target: DockDropTarget): DockSplitSide? = when (target) {
        DockDropTarget.LEFT -> DockSplitSide.LEFT
        DockDropTarget.RIGHT -> DockSplitSide.RIGHT
        else -> null
    }
}

/**
 * The tasks that were on a split the dock watched One UI close, and when (build 332): a WMShell
 * move of one of them within [SETTLE_MS] is refused. Evidence: SystemUI restarted both times a
 * task was moved 1–2 s after One UI closed the split it was on (build 292 23:07:49, Hark 8419
 * after Messages opened over Hark | Spark; build 332 10:18:11, Hark 9499 after Settings opened
 * over Hark | Spark); moving a task 37 s after its split closed was fine (build 313 03:53:00,
 * Spark). Pure rules, times in uptime ms.
 */
class DockSplitMembers {
    private var members: Set<Int> = emptySet()
    private var closedAt: Long? = null

    /** A split is up with these tasks on it. */
    @Synchronized
    fun onSplit(taskIds: Set<Int>) {
        if (taskIds.isEmpty()) return
        members = taskIds
        closedAt = null
    }

    /** The dock saw that split close (One UI opened an app full screen over it). */
    @Synchronized
    fun onClosed(now: Long) {
        if (members.isNotEmpty() && closedAt == null) closedAt = now
    }

    /** Why moving [taskId] now is unsafe, or null when it may be moved. */
    @Synchronized
    fun unsafe(taskId: Int, now: Long): String? {
        val at = closedAt ?: return null
        if (taskId !in members) return null
        val ago = now - at
        if (ago >= SETTLE_MS) return null
        return "task $taskId was on the split One UI closed ${ago} ms ago (moving it then restarted SystemUI in builds 292 and 332); wait ${(SETTLE_MS - ago + 999) / 1000} s"
    }

    companion object {
        const val SETTLE_MS = 15_000L
    }
}

/**
 * Replacing one half of a split that is up ([DockSplitMethod.SHELL_REPLACE], build 332), as pure
 * rules for OrigamiDockSplitReplaceTest. [decide] runs on a fresh task list and window reading
 * right before the call; every refusal leaves the split as it was.
 */
object DockSplitReplace {
    sealed interface Decision {
        /** moveToSideStage([task], [side]). */
        data class Move(val task: DockTask, val side: DockSplitSide, val splitTasks: List<DockTask>) : Decision

        /** The app has no task: start it behind the split first, then [afterBehind]. */
        data class LaunchBehind(val splitTasks: List<DockTask>) : Decision

        data class Refuse(val why: String) : Decision
    }

    /**
     * [screen]: the window list's reading now; [tasks]: a fresh `am stack list`; [target]: the
     * dropped app; [keep]: the app on the other half (null when unknown); [homes]: home packages.
     */
    fun decide(
        screen: DockWindowsResult,
        tasks: List<DockTask>,
        target: String,
        keep: String?,
        side: DockSplitSide,
        members: DockSplitMembers,
        now: Long,
        homes: Set<String>,
    ): Decision {
        if (screen != DockWindowsResult.SPLIT) return Decision.Refuse("the screen reads $screen, not a settled split")
        if (tasks.isEmpty()) return Decision.Refuse("the task list couldn't be read")
        val visible = tasks.filter { it.visible == true && it.pkg !in homes }
        if (visible.size != 2) {
            return Decision.Refuse("${visible.size} tasks visible (${visible.joinToString { "${it.id} ${it.pkg}" }.ifEmpty { "none" }}), not the two halves of one split")
        }
        if (keep != null && visible.none { it.pkg == keep }) return Decision.Refuse("$keep isn't on the split any more")
        if (visible.any { it.pkg == target }) return Decision.Refuse("$target is already on the split")
        val mine = tasks.filter { it.pkg == target && it.visible != true && !DockTaskList.looksLikeHome(it.activity) }
        val task = mine.firstOrNull() ?: return Decision.LaunchBehind(visible)
        members.unsafe(task.id, now)?.let { return Decision.Refuse(it) }
        visible.firstNotNullOfOrNull { members.unsafe(it.id, now) }?.let { return Decision.Refuse(it) }
        return Decision.Move(task, side, visible)
    }

    /** What a reading after starting the app behind a split says. */
    sealed interface Behind {
        data class Wait(val why: String) : Behind

        /** Its task is listed and not visible, both halves still visible, the screen still split. */
        data class Ready(val task: DockTask) : Behind

        /** One UI brought it to the front (it is visible, a half isn't): the split is gone. */
        data class SplitClosed(val task: DockTask?) : Behind
    }

    fun afterBehind(tasks: List<DockTask>, target: String, splitTasks: List<DockTask>, screen: DockWindowsResult): Behind {
        val mine = tasks.filter { it.pkg == target }
        val visibleIds = tasks.filter { it.visible == true }.map { it.id }.toSet()
        val mineVisible = mine.firstOrNull { it.visible == true }
        val halvesUp = splitTasks.all { it.id in visibleIds }
        if (tasks.isNotEmpty() && (screen == DockWindowsResult.FULL_SCREEN || (mineVisible != null && !halvesUp))) return Behind.SplitClosed(mineVisible)
        if (mine.isEmpty()) return Behind.Wait(if (tasks.isEmpty()) "task list empty" else "no task for $target yet")
        if (mineVisible != null) return Behind.Wait("$target task ${mineVisible.id} visible")
        if (!halvesUp) return Behind.Wait("the split's tasks aren't both visible")
        if (screen != DockWindowsResult.SPLIT) return Behind.Wait("the screen reads $screen")
        return Behind.Ready(mine.first())
    }

    /** After the move settled: the dropped app on the asked half and the kept app on the other. */
    enum class Verify { BOTH, TARGET_ONLY, NOT_THERE }

    fun verify(boxes: List<DockWindowBox>, target: String, keep: String?, side: DockSplitSide, screenW: Int, screenH: Int): Verify {
        val onSide = DockSplitCheck.packageOnSide(boxes, side, screenW, screenH)
        if (onSide != target) return Verify.NOT_THERE
        val other = DockSplitCheck.packageOnSide(boxes, side.opposite, screenW, screenH)
        return if (keep == null || other == keep) Verify.BOTH else Verify.TARGET_ONLY
    }
}
