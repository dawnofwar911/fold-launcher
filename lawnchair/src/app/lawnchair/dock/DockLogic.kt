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

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Origami Dock (work/dock-design/DESIGN.md): the pure rules, no Android types, so the unit tests
// (fold/tests: OrigamiDockTest) can check them. The service and its windows only apply them.

/** Where the trigger sits: the bottom strip (default) or a handle on one side edge (§5.1). */
enum class DockTrigger(val id: String) {
    BOTTOM("bottom"),
    LEFT("left"),
    RIGHT("right"),
    ;

    companion object {
        fun of(id: String?): DockTrigger = entries.firstOrNull { it.id == id } ?: BOTTOM
    }
}

/** A rectangle in screen pixels (left/top inclusive, right/bottom exclusive). */
data class DockRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
}

/** The geometry of §5: trigger strip / edge handle, dock slots and width, menu placement. */
object DockGeometry {
    // 14 dp × 60 % since build 282: 12 dp × 40 % (build 280) never got a finger down; 20 dp
    // (build 281) did, but sat over apps' bottom input bars (Hark's "Message Hark"). Taps on the
    // strip now pass through to the app ([DockTriggerGesture.Out.PassThrough]), and a swipe is
    // followed after it leaves the strip, so the strip can be thinner
    const val STRIP_HEIGHT_DEFAULT_DP = 14
    const val STRIP_HEIGHT_MIN_DP = 8
    const val STRIP_HEIGHT_MAX_DP = 32
    const val STRIP_WIDTH_DEFAULT_PERCENT = 60
    const val STRIP_WIDTH_MIN_PERCENT = 25
    const val STRIP_WIDTH_MAX_PERCENT = 80

    const val HANDLE_WIDTH_DP = 24
    const val HANDLE_HEIGHT_DP = 120
    const val HANDLE_CENTRE_FRACTION = 0.52f

    const val DOCK_HEIGHT_DP = 64
    const val DOCK_RADIUS_DP = 28
    const val DOCK_GAP_ABOVE_INSET_DP = 8
    const val ICON_DP = 44
    const val ICON_GAP_DP = 12
    const val SIDE_PADDING_DP = 12
    const val DIVIDER_WIDTH_DP = 1.5f
    const val DIVIDER_HEIGHT_DP = 36
    const val DIVIDER_GAP_DP = 12

    /** The dock never comes closer than this to a side of the screen (max width = W − 48). */
    const val SCREEN_MARGIN_DP = 24

    const val MENU_WIDTH_DP = 264
    const val MENU_EDGE_DP = 16
    const val MENU_CREASE_CLEAR_DP = 12
    const val MENU_ABOVE_ICON_DP = 10

    /** The strip height and width settings, clamped to their ranges. */
    fun clampHeightDp(dp: Int): Int = dp.coerceIn(STRIP_HEIGHT_MIN_DP, STRIP_HEIGHT_MAX_DP)
    fun clampWidthPercent(p: Int): Int = p.coerceIn(STRIP_WIDTH_MIN_PERCENT, STRIP_WIDTH_MAX_PERCENT)

    /**
     * The bottom strip: [widthPercent] of the screen, centred, [heightDp] tall, its bottom edge on
     * the top of the mandatory gesture inset (C1: read live, never hard-coded).
     */
    fun stripRect(screenW: Int, screenH: Int, density: Float, gestureInsetPx: Int, heightDp: Int, widthPercent: Int): DockRect {
        val w = (screenW * clampWidthPercent(widthPercent) / 100f).roundToInt()
        val h = (clampHeightDp(heightDp) * density).roundToInt()
        val left = (screenW - w) / 2
        val bottom = screenH - max(0, gestureInsetPx)
        return DockRect(left, bottom - h, left + w, bottom)
    }

    /** The edge handle: 24 × 120 dp on the chosen edge, its centre at 52 % of the height. */
    fun handleRect(trigger: DockTrigger, screenW: Int, screenH: Int, density: Float): DockRect {
        val w = (HANDLE_WIDTH_DP * density).roundToInt()
        val h = (HANDLE_HEIGHT_DP * density).roundToInt()
        val top = (screenH * HANDLE_CENTRE_FRACTION - h / 2f).roundToInt().coerceIn(0, max(0, screenH - h))
        val left = if (trigger == DockTrigger.RIGHT) screenW - w else 0
        return DockRect(left, top, left + w, top + h)
    }

    /** The trigger window's rectangle for [trigger]. */
    fun triggerRect(
        trigger: DockTrigger,
        screenW: Int,
        screenH: Int,
        density: Float,
        gestureInsetPx: Int,
        heightDp: Int,
        widthPercent: Int,
    ): DockRect = if (trigger == DockTrigger.BOTTOM) {
        stripRect(screenW, screenH, density, gestureInsetPx, heightDp, widthPercent)
    } else {
        handleRect(trigger, screenW, screenH, density)
    }

    /** Slot rule of §5.2: `floor((W − 48 − 2·12 − dividers·13.5 + 12) / 56)`. */
    fun slots(screenWidthDp: Float, dividers: Int): Int {
        val room = screenWidthDp - 2 * SCREEN_MARGIN_DP - 2 * SIDE_PADDING_DP -
            dividers * (DIVIDER_WIDTH_DP + DIVIDER_GAP_DP) + ICON_GAP_DP
        return max(0, floor(room / (ICON_DP + ICON_GAP_DP)).toInt())
    }

    /** The dock's width in dp for [groups] (each the number of slots in one group, empty ones left out). */
    fun dockWidthDp(groups: List<Int>): Float {
        val shown = groups.filter { it > 0 }
        if (shown.isEmpty()) return 2f * SIDE_PADDING_DP
        val icons = shown.sum()
        val dividers = shown.size - 1
        return 2f * SIDE_PADDING_DP + icons * ICON_DP + (icons - shown.size) * ICON_GAP_DP +
            dividers * (DIVIDER_WIDTH_DP + 2 * DIVIDER_GAP_DP)
    }

    /**
     * Where the menu's left edge goes (px): centred on the icon, clamped 16 dp from the screen
     * edges and, in portrait (crease vertical at half the width), moved wholly to the icon's side
     * of the crease with 12 dp clear (§5.3, §5.4). In landscape the crease is horizontal and the
     * dock never meets it, so only the edges clamp.
     */
    fun menuLeft(iconCentreX: Float, menuW: Int, screenW: Int, density: Float, portrait: Boolean): Int {
        val edge = MENU_EDGE_DP * density
        var left = iconCentreX - menuW / 2f
        left = left.coerceIn(edge, max(edge, screenW - edge - menuW))
        if (portrait) {
            val crease = screenW / 2f
            val clear = MENU_CREASE_CLEAR_DP * density
            if (left < crease && left + menuW > crease) {
                left = if (iconCentreX < crease) crease - clear - menuW else crease + clear
                left = left.coerceIn(edge, max(edge, screenW - edge - menuW))
            }
        }
        return left.roundToInt()
    }
}

/** What the dock holds: drawer button, pinned and recents that fit, and its width (§5.2). */
data class DockLayout(
    val drawerButton: Boolean,
    val pinned: Int,
    val recents: Int,
    /** Recents placeholder ("None yet", 2 slots) when Recents is on but empty. */
    val recentsPlaceholder: Boolean,
    /** Pinned apps left out because they don't fit (a settings note). */
    val pinnedDropped: Int,
    val widthDp: Float,
) {
    val slots: Int get() = (if (drawerButton) 1 else 0) + pinned + recents
    val dividers: Int get() = groups.count { it > 0 } - 1
    val groups: List<Int> get() = listOf(if (drawerButton) 1 else 0, pinned, if (recentsPlaceholder) PLACEHOLDER_SLOTS else recents)

    companion object {
        const val PLACEHOLDER_SLOTS = 2

        /**
         * Fits the dock on a screen [screenWidthDp] wide: recents shrink first, pinned never
         * scroll (the extra ones are dropped), the drawer button always fits.
         */
        fun fit(screenWidthDp: Float, drawerButton: Boolean, pinnedCount: Int, recentsSetting: Int, recentsAvailable: Int): DockLayout {
            val wantRecents = recentsSetting.coerceIn(0, 5)
            val recentsGroup = wantRecents > 0
            val groups = listOf(drawerButton, pinnedCount > 0, recentsGroup).count { it }
            val dividers = max(0, groups - 1)
            val slots = DockGeometry.slots(screenWidthDp, dividers)
            val drawer = if (drawerButton && slots > 0) 1 else 0
            val pinned = min(pinnedCount, max(0, slots - drawer))
            val roomForRecents = max(0, slots - drawer - pinned)
            val recents = min(min(wantRecents, recentsAvailable), roomForRecents)
            val placeholder = recentsGroup && recentsAvailable == 0 && roomForRecents >= PLACEHOLDER_SLOTS
            val shownGroups = listOf(drawer, pinned, if (placeholder) PLACEHOLDER_SLOTS else recents)
            return DockLayout(drawer == 1, pinned, recents, placeholder, pinnedCount - pinned, DockGeometry.dockWidthDp(shownGroups))
        }
    }
}

/** One app the service has seen come to the front: package name and when. Nothing else is kept. */
data class MruEntry(val pkg: String, val lastSeen: Long)

/** Recents (§5.2, C9, §10): Origami's own most-recently-used list, max 20, on device only. */
object DockRecents {
    const val MAX_ENTRIES = 20

    /** [pkg] came to the front at [now]: it moves to the head of the list. */
    fun record(list: List<MruEntry>, pkg: String, now: Long): List<MruEntry> {
        if (pkg.isBlank()) return list
        return (listOf(MruEntry(pkg, now)) + list.filter { it.pkg != pkg }).take(MAX_ENTRIES)
    }

    /** Merges Usage access's last 24 h of resumed apps into the list: newest first, one per package. */
    fun seed(list: List<MruEntry>, usage: List<MruEntry>): List<MruEntry> = (list + usage)
        .sortedByDescending { it.lastSeen }
        .distinctBy { it.pkg }
        .take(MAX_ENTRIES)

    /**
     * The recents the dock shows, newest first (newest nearest the divider): never the app on
     * screen, pinned apps or [excluded] packages (Origami, One UI Home, SystemUI, keyboards), and
     * only packages with a launcher activity ([launchable]).
     */
    fun visible(
        list: List<MruEntry>,
        current: String?,
        pinned: Set<String>,
        excluded: Set<String>,
        launchable: (String) -> Boolean,
        count: Int,
    ): List<String> {
        if (count <= 0) return emptyList()
        return list.asSequence()
            .map { it.pkg }
            .filter { it != current && it !in pinned && it !in excluded && launchable(it) }
            .distinct()
            .take(count)
            .toList()
    }

    /** Stored as "pkg|time" lines (package names and times only). */
    fun encode(list: List<MruEntry>): String = list.joinToString("\n") { "${it.pkg}|${it.lastSeen}" }

    fun decode(text: String?): List<MruEntry> = text.orEmpty().lineSequence().mapNotNull { line ->
        val i = line.lastIndexOf('|')
        if (i <= 0) return@mapNotNull null
        val time = line.substring(i + 1).toLongOrNull() ?: return@mapNotNull null
        MruEntry(line.substring(0, i), time)
    }.distinctBy { it.pkg }.take(MAX_ENTRIES).toList()
}

/** Why the trigger (and an open dock) is not shown right now (§5.5), in the order checked. */
enum class DockHideReason(val log: String) {
    DISABLED("dock turned off"),
    FOLDED("cover screen"),
    SCREEN_OFF("screen off"),
    KEYGUARD("lock screen"),
    TALKBACK("TalkBack (touch exploration)"),
    ORIGAMI_HOME("Origami home in front"),
    RECENTS("One UI recents"),
    SHADE("notification shade"),
    KEYBOARD("keyboard up"),
    PIP("picture-in-picture"),
    GAME("game in front"),
}

/** What is in front, as far as the service can tell from app-switch events. */
enum class DockForeground { APP, ORIGAMI_HOME, ORIGAMI_OTHER, SYSTEM_RECENTS, UNKNOWN }

/** Everything the hide rules look at, gathered by the service from events and the window list. */
data class DockSignals(
    val enabled: Boolean,
    val innerScreen: Boolean,
    val screenOn: Boolean = true,
    val keyguardLocked: Boolean = false,
    val touchExploration: Boolean = false,
    val foreground: DockForeground = DockForeground.UNKNOWN,
    val shadeOpen: Boolean = false,
    val keyboardUp: Boolean = false,
    val pipUp: Boolean = false,
    /** Settings › Hide over the keyboard: also whether the window list is read at all. */
    val useWindowList: Boolean = true,
    /** Settings › Hide in full-screen apps and games. */
    val hideInGames: Boolean = true,
    val foregroundIsGame: Boolean = false,
    /**
     * Settings › With the keyboard up: Side handle (default since build 282). The strip moves to a
     * handle on the side edge above the keyboard instead of hiding (Alex, build 281: "I can't bring
     * it up everywhere": in chat apps the keyboard is up most of the time).
     */
    val keyboardHandle: Boolean = false,
    /** The dock's own app drawer is open: its search field's keyboard never hides the dock. */
    val drawerOpen: Boolean = false,
)

object DockHideRules {
    /** How long the strip waits to come back after the keyboard closes (§5.5). */
    const val KEYBOARD_RETURN_MS = 300L

    /** The first rule that hides the trigger, or null when it shows. */
    fun reason(s: DockSignals): DockHideReason? = when {
        !s.enabled -> DockHideReason.DISABLED
        !s.innerScreen -> DockHideReason.FOLDED
        !s.screenOn -> DockHideReason.SCREEN_OFF
        s.keyguardLocked -> DockHideReason.KEYGUARD
        s.touchExploration -> DockHideReason.TALKBACK
        s.foreground == DockForeground.ORIGAMI_HOME -> DockHideReason.ORIGAMI_HOME
        s.foreground == DockForeground.SYSTEM_RECENTS -> DockHideReason.RECENTS
        s.shadeOpen -> DockHideReason.SHADE
        s.useWindowList && s.keyboardUp && !s.keyboardHandle && !s.drawerOpen -> DockHideReason.KEYBOARD
        s.useWindowList && s.pipUp -> DockHideReason.PIP
        s.hideInGames && s.foregroundIsGame && s.foreground == DockForeground.APP -> DockHideReason.GAME
        else -> null
    }

    /** Delay before showing again: the keyboard gets 300 ms, everything else is at once. */
    fun showDelayMs(previous: DockHideReason?, now: DockHideReason?): Long =
        if (now == null && previous == DockHideReason.KEYBOARD) KEYBOARD_RETURN_MS else 0L

    /** Inner screen: `smallestScreenWidthDp ≥ 600` (C12). */
    fun isInnerScreen(smallestScreenWidthDp: Int): Boolean = smallestScreenWidthDp >= 600

    /** A window that is the shade or the keyguard: a system window at least 80 % of the screen tall. */
    fun looksLikeShade(isSystemWindow: Boolean, windowHeight: Int, screenH: Int): Boolean =
        isSystemWindow && screenH > 0 && windowHeight >= screenH * 0.8f
}

/** Reveal gesture of §4.1, in dp and dp/s (travel and velocity measured toward the screen). */
object DockGesture {
    const val SLOP_DP = 8f
    const val HORIZONTAL_ABANDON_DP = 16f
    const val DIAGONAL_RATIO = 0.8f
    const val FULL_TRAVEL_DP = 40f
    const val COMMIT_PROGRESS = 0.4f
    const val FLING_DP_PER_S = 600f
    const val FLING_MIN_TRAVEL_DP = 8f
    const val RUBBER_BAND = 0.35f
    const val MAX_OVERSHOOT_DP = 24f
    const val CANCEL_BACK_DP = 8f
    const val TAP_MS = 300L

    /** A finger held still (under [HOLD_SLOP_DP]) on an edge handle this long opens the dock. */
    const val HOLD_MS = 400L

    /**
     * On the bottom strip a hold is off by default (apps use long-press there) and, when turned
     * on, takes 600 ms; a release before that replays as a long-press in the app.
     */
    const val HOLD_BOTTOM_MS = 600L
    const val HOLD_SLOP_DP = 8f

    /** Android's long-press timeout (ViewConfiguration's default); the view passes the real one. */
    const val LONG_PRESS_MS = 400L

    /** How long a hold takes to open the dock from [trigger]. */
    fun holdMs(trigger: DockTrigger): Long = if (trigger == DockTrigger.BOTTOM) HOLD_BOTTOM_MS else HOLD_MS

    /** Hold to open: always on an edge handle; on the bottom strip only when Settings turns it on. */
    fun holdToOpen(trigger: DockTrigger, setting: Boolean): Boolean = trigger != DockTrigger.BOTTOM || setting

    /** Dock swipe-down dismiss: 16 dp or 400 dp/s. */
    const val DISMISS_DP = 16f
    const val DISMISS_DP_PER_S = 400f

    enum class Decision { PENDING, REVEAL, ABANDON }

    /**
     * Whether a touch that started on the trigger is the reveal. [dxDp] / [dyDp] are the raw
     * screen movement (y down positive). Bottom strip: upward travel ≥ slop within 0.8 of
     * vertical; a horizontal-dominant move (|dx| > dy + 16 dp) abandons. Edge handle: the same
     * with inward travel.
     */
    fun recognise(trigger: DockTrigger, dxDp: Float, dyDp: Float): Decision {
        val along = travel(trigger, dxDp, dyDp)
        val across = if (trigger == DockTrigger.BOTTOM) abs(dxDp) else abs(dyDp)
        return when {
            along >= SLOP_DP && across <= DIAGONAL_RATIO * along -> Decision.REVEAL
            across > max(0f, along) + HORIZONTAL_ABANDON_DP -> Decision.ABANDON
            along <= -SLOP_DP -> Decision.ABANDON
            else -> Decision.PENDING
        }
    }

    /** Travel toward the screen: up for the strip, inward for an edge handle. */
    fun travel(trigger: DockTrigger, dxDp: Float, dyDp: Float): Float = when (trigger) {
        DockTrigger.BOTTOM -> -dyDp
        DockTrigger.LEFT -> dxDp
        DockTrigger.RIGHT -> -dxDp
    }

    /** p = travel / 40 dp, clamped 0–1. */
    fun progress(travelDp: Float): Float = (travelDp / FULL_TRAVEL_DP).coerceIn(0f, 1f)

    /** Rubber band beyond 40 dp: 0.35× the extra travel, never more than 24 dp. */
    fun overshootDp(travelDp: Float): Float =
        if (travelDp <= FULL_TRAVEL_DP) 0f else min(MAX_OVERSHOOT_DP, (travelDp - FULL_TRAVEL_DP) * RUBBER_BAND)

    fun alpha(p: Float): Float = smoothstep(0f, 0.6f, p)
    fun scale(p: Float): Float = 0.96f + 0.04f * p.coerceIn(0f, 1f)

    /** On release: p ≥ 0.4 (16 dp), or a fling of ≥ 600 dp/s with ≥ 8 dp of travel, opens the dock. */
    fun commits(travelDp: Float, velocityDpPerS: Float): Boolean =
        progress(travelDp) >= COMMIT_PROGRESS || (velocityDpPerS >= FLING_DP_PER_S && travelDp >= FLING_MIN_TRAVEL_DP)

    /** Moving back by 8 dp after the reveal started cancels it. */
    fun cancelsByMovingBack(maxTravelDp: Float, travelDp: Float): Boolean = maxTravelDp - travelDp >= CANCEL_BACK_DP

    /** The first time p reaches 0.4 during the follow (one haptic). */
    fun crossesCommit(previousTravelDp: Float, travelDp: Float): Boolean =
        progress(previousTravelDp) < COMMIT_PROGRESS && progress(travelDp) >= COMMIT_PROGRESS

    /** A swipe down on the open dock that dismisses it (dy down positive). */
    fun dismissesDown(dyDp: Float, velocityDpPerS: Float): Boolean = dyDp >= DISMISS_DP || (dyDp > 0f && velocityDpPerS >= DISMISS_DP_PER_S)

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

/** Auto-hide (§4.2): 2 s / 4 s / 8 s / Never (stored as seconds, 0 = never). */
object DockAutoHide {
    val CHOICES = listOf(2, 4, 8, 0)
    const val DEFAULT_SECONDS = 4

    fun delayMs(seconds: Int): Long? = if (seconds <= 0) null else seconds * 1000L

    fun index(seconds: Int): Int = CHOICES.indexOf(seconds).let { if (it < 0) CHOICES.indexOf(DEFAULT_SECONDS) else it }
}

/**
 * The trigger's touch as a state machine (§4.1), fed by [DockTriggerView] with positions in dp
 * (raw screen coordinates / density) and times in ms, so the unit tests can play gestures into it.
 * The window that took ACTION_DOWN keeps every later event of the gesture, also once the finger
 * has left the strip's 20 dp, so a reveal is followed from wherever the finger goes. Each answer
 * says what happened and, for a rejection or a cancel, why (the service logs it).
 *
 * - down: armed (nothing shows yet).
 * - move while armed: ≥ 8 dp toward the screen within 0.8 of straight starts the reveal; a
 *   sideways move (|across| > travel + 16 dp) or 8 dp away from the screen rejects it.
 * - still for [DockGesture.holdMs] while armed ([holdCheck], when [holdToOpen]): opens the dock.
 *   A hold needs no swipe, so One UI's home gesture can't take it.
 * - move while revealing: follows; moving back 8 dp cancels.
 * - up: revealing → open when [DockGesture.commits]; armed → passed through to the app as a tap or
 *   a long-press; after a rejected move → passed through as a stroke along the finger's path.
 * - cancel (another window took the gesture, such as One UI's home gesture): never opens.
 */
class DockTriggerGesture(
    var trigger: DockTrigger = DockTrigger.BOTTOM,
    var holdToOpen: Boolean = true,
    var longPressMs: Long = DockGesture.LONG_PRESS_MS,
) {
    /** What a touch that wasn't the dock's is replayed as in the app underneath. */
    enum class PassKind { TAP, LONG_PRESS, STROKE }

    enum class State { IDLE, ARMED, REVEALING, HELD, DONE }

    sealed interface Out {
        data object None : Out
        data object Down : Out
        data class RevealStart(val travelDp: Float) : Out
        data class Follow(val travelDp: Float) : Out
        data class End(val commit: Boolean, val travelDp: Float, val velocityDpPerS: Float, val why: String) : Out
        data class Hold(val heldMs: Long) : Out
        /**
         * Not a dock gesture: replay it in the app under the strip (tap pass-through). TAP / LONG_PRESS
         * at the down point for [durationMs]; STROKE along the finger's path (a sideways or downward
         * move, such as a horizontal scroll that started on the strip).
         */
        data class PassThrough(val kind: PassKind, val durationMs: Long) : Out
        data class Rejected(val why: String) : Out
    }

    var state: State = State.IDLE
        private set
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var maxTravel = 0f
    private var maxMoveDp = 0f
    private var rejected = false
    var lastTravel = 0f
        private set

    fun down(xDp: Float, yDp: Float, timeMs: Long): Out {
        downX = xDp
        downY = yDp
        downAt = timeMs
        maxTravel = 0f
        maxMoveDp = 0f
        lastTravel = 0f
        rejected = false
        state = State.ARMED
        return Out.Down
    }

    fun move(xDp: Float, yDp: Float, timeMs: Long): Out {
        val dx = xDp - downX
        val dy = yDp - downY
        val travel = DockGesture.travel(trigger, dx, dy)
        maxMoveDp = max(maxMoveDp, kotlin.math.hypot(dx, dy))
        val out = when (state) {
            State.ARMED -> when (DockGesture.recognise(trigger, dx, dy)) {
                DockGesture.Decision.REVEAL -> {
                    state = State.REVEALING
                    Out.RevealStart(travel)
                }
                DockGesture.Decision.ABANDON -> {
                    state = State.DONE
                    rejected = true
                    Out.Rejected(rejectReason(dx, dy, travel))
                }
                DockGesture.Decision.PENDING -> if (holdToOpen && heldLongEnough(timeMs)) hold(timeMs) else Out.None
            }
            State.REVEALING -> if (DockGesture.cancelsByMovingBack(maxTravel, travel)) {
                state = State.DONE
                Out.End(false, travel, 0f, "moved back ${"%.0f".format(maxTravel - travel)} dp after ${"%.0f".format(maxTravel)} dp")
            } else {
                Out.Follow(travel)
            }
            else -> Out.None
        }
        maxTravel = max(maxTravel, travel)
        lastTravel = travel
        return out
    }

    /** The view's timer, [DockGesture.HOLD_MS] after the down (a still finger sends no moves). */
    fun holdCheck(timeMs: Long): Out =
        if (state == State.ARMED && holdToOpen && heldLongEnough(timeMs)) hold(timeMs) else Out.None

    fun up(xDp: Float, yDp: Float, timeMs: Long, velocityDpPerS: Float): Out {
        val travel = DockGesture.travel(trigger, xDp - downX, yDp - downY)
        val out = when (state) {
            State.REVEALING -> {
                val commit = DockGesture.commits(travel, velocityDpPerS)
                val why = when {
                    DockGesture.progress(travel) >= DockGesture.COMMIT_PROGRESS -> "travel ${"%.0f".format(travel)} dp ≥ 16 dp"
                    commit -> "fling ${"%.0f".format(velocityDpPerS)} dp/s with ${"%.0f".format(travel)} dp"
                    else -> "short: ${"%.0f".format(travel)} dp < 16 dp and no fling (${"%.0f".format(velocityDpPerS)} dp/s, needs 600 with 8 dp)"
                }
                Out.End(commit, travel, velocityDpPerS, why)
            }
            State.ARMED -> passThroughOnRelease(timeMs - downAt)
            // A move that wasn't the reveal (sideways, down): the app gets it, along its path
            State.DONE -> if (rejected) Out.PassThrough(PassKind.STROKE, timeMs - downAt) else Out.None
            else -> Out.None
        }
        state = State.IDLE
        rejected = false
        return out
    }

    /**
     * A release while still armed: a tap, or a long-press when the finger stayed still for the
     * long-press timeout (hold to open off, or released before the bottom strip's 600 ms hold).
     */
    private fun passThroughOnRelease(durationMs: Long): Out {
        val still = maxMoveDp < DockGesture.HOLD_SLOP_DP
        return if (still && durationMs >= longPressMs) {
            Out.PassThrough(PassKind.LONG_PRESS, durationMs)
        } else {
            Out.PassThrough(PassKind.TAP, durationMs)
        }
    }

    fun cancel(): Out {
        val out = when (state) {
            State.REVEALING -> Out.End(false, lastTravel, 0f, "cancelled by the system after ${"%.0f".format(lastTravel)} dp (another window took the gesture, e.g. One UI's home gesture)")
            State.ARMED -> Out.Rejected("cancelled by the system before it moved 8 dp (another window took the gesture)")
            else -> Out.None
        }
        state = State.IDLE
        rejected = false
        return out
    }

    private fun heldLongEnough(timeMs: Long) = maxMoveDp < DockGesture.HOLD_SLOP_DP && timeMs - downAt >= DockGesture.holdMs(trigger)

    private fun hold(timeMs: Long): Out {
        state = State.HELD
        return Out.Hold(timeMs - downAt)
    }

    private fun rejectReason(dx: Float, dy: Float, travel: Float): String =
        if (travel <= -DockGesture.SLOP_DP) {
            "moved ${"%.0f".format(-travel)} dp away from the screen"
        } else {
            "sideways: ${"%.0f".format(if (trigger == DockTrigger.BOTTOM) abs(dx) else abs(dy))} dp across, ${"%.0f".format(travel)} dp toward the screen"
        }
}

/** App switches that are not an app: the feed's window over Origami home is still home. */
object DockForegroundRules {
    fun feedOverHome(pkg: String, feedPackage: String?, previous: DockForeground): Boolean =
        feedPackage != null && pkg == feedPackage && previous == DockForeground.ORIGAMI_HOME

    // AccessibilityWindowInfo.TYPE_* (the same ints, so the rule has no Android types)
    const val WINDOW_APPLICATION = 1
    const val WINDOW_INPUT_METHOD = 2
    const val WINDOW_SYSTEM = 3
    const val WINDOW_ACCESSIBILITY_OVERLAY = 4
    const val WINDOW_SPLIT_DIVIDER = 5

    /**
     * Whether a window-state change is an app coming to the front. The event's window type (from
     * the window list, by the event's window id) decides: an app window is; an overlay another app
     * draws (Dynamic Island apps such as com.pryshedko.mtisland, Samsung's screen recorder
     * toolbar com.samsung.android.app.smartcapture, another accessibility service) is not, so it
     * no longer becomes "the app on screen" (build 281 logs). Unknown type (window list off or not
     * in the list yet): counted, as before.
     */
    fun countsAsFront(windowType: Int?): Boolean = windowType == null || windowType == WINDOW_APPLICATION
}

/** With the keyboard up (Settings › With the keyboard up). */
enum class DockKeyboardMode(val id: String) {
    /** The strip moves to a side handle above the keyboard (default). */
    HANDLE("handle"),

    /** The strip hides until the keyboard closes (v1 behaviour). */
    HIDE("hide"),
    ;

    companion object {
        fun of(id: String?): DockKeyboardMode = entries.firstOrNull { it.id == id } ?: HANDLE
    }
}

/** Where the trigger goes while the keyboard is up, and the inset the dock then sits on. */
object DockKeyboardPlacement {
    const val HANDLE_HEIGHT_DP = 96

    /** The keyboard's top edge (px), or a guess when its window bounds look wrong (whole screen, empty). */
    fun keyboardTop(boundsTop: Int, boundsBottom: Int, screenH: Int): Int {
        val h = boundsBottom - boundsTop
        return if (boundsTop <= 0 || h <= 0 || boundsTop < screenH * 0.25f || boundsTop >= screenH) (screenH * 0.55f).toInt() else boundsTop
    }

    /**
     * The side handle above the keyboard: 24 × 96 dp on the right edge (left when the trigger is
     * on the left), centred between the status bar (40 dp) and 16 dp above the keyboard.
     */
    fun handleRect(trigger: DockTrigger, screenW: Int, density: Float, keyboardTop: Int): DockRect {
        val w = (DockGeometry.HANDLE_WIDTH_DP * density).roundToInt()
        val h = (HANDLE_HEIGHT_DP * density).roundToInt()
        val top0 = (40 * density).roundToInt()
        val bottom0 = keyboardTop - (16 * density).roundToInt()
        val top = ((top0 + bottom0) / 2 - h / 2).coerceIn(0, max(0, bottom0 - h).coerceAtLeast(0))
        val left = if (trigger == DockTrigger.LEFT) 0 else screenW - w
        return DockRect(left, top, left + w, top + h)
    }

    /** The trigger for the handle: an edge, never the bottom. */
    fun handleTrigger(trigger: DockTrigger): DockTrigger = if (trigger == DockTrigger.LEFT) DockTrigger.LEFT else DockTrigger.RIGHT

    /** The inset the dock sits above while the keyboard is up: the keyboard's height from the bottom. */
    fun dockInset(screenH: Int, keyboardTop: Int, gestureInsetPx: Int): Int = max(gestureInsetPx, screenH - keyboardTop)
}

/**
 * The gesture inset the strip sits on. Read live (C1); when it reads 0 (an immersive app hid the
 * bars and this window got no gesture inset) the last real reading is kept, so the strip stays
 * just above One UI's gesture zone, where a swipe up isn't taken by the system's gesture.
 */
object DockInsets {
    fun effective(readPx: Int, rememberedPx: Int): Int = if (readPx > 0) readPx else max(0, rememberedPx)
}

/** Tap pass-through (Alex, build 281: the strip swallowed taps on apps' bottom input bars). */
object DockPassThrough {
    const val MIN_TAP_MS = 40L
    const val MAX_STROKE_MS = 5000L
    const val LONG_PRESS_EXTRA_MS = 150L

    /** How long the replayed gesture lasts: the finger's own time, within what reads as that gesture. */
    fun replayMs(kind: DockTriggerGesture.PassKind, durationMs: Long, longPressMs: Long): Long = when (kind) {
        DockTriggerGesture.PassKind.TAP -> durationMs.coerceIn(MIN_TAP_MS, maxOf(MIN_TAP_MS, longPressMs - 100))
        DockTriggerGesture.PassKind.LONG_PRESS -> durationMs.coerceIn(longPressMs + LONG_PRESS_EXTRA_MS, 3000L)
        DockTriggerGesture.PassKind.STROKE -> durationMs.coerceIn(MIN_TAP_MS, MAX_STROKE_MS)
    }

    /** At most [max] points of a stroke's path, first and last kept, evenly picked between. */
    fun <T> thin(points: List<T>, max: Int = 40): List<T> {
        if (points.size <= max || max < 2) return points
        val step = (points.size - 1).toFloat() / (max - 1)
        return (0 until max).map { points[(it * step).roundToInt().coerceAtMost(points.size - 1)] }
    }
}
