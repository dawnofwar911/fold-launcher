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
import kotlin.math.max
import kotlin.math.min

// Origami Dock stage 1 (Alex, 31 Dec 2026): custom pinned list, app pairs, drop preview, running
// dots, haptics, the keyboard fix. Pure logic only (no Android types), unit-tested in
// OrigamiDockStage1Test. docs/ORIGAMI_DOCK.md says how each is used.

/** Settings › Origami Dock › Pinned apps: the Home dock's apps, or a list of its own. */
enum class DockPinnedMode(val id: String) {
    HOME("home"),
    CUSTOM("custom"),
    ;

    companion object {
        fun of(id: String?): DockPinnedMode = entries.firstOrNull { it.id == id } ?: HOME
    }
}

/**
 * The Custom pinned list (pref `pref_origamiDockCustomApps`): flattened component names (main
 * profile), one per line, in dock order. Its own pref: switching between Home dock and Custom
 * never touches the Home dock (the hotseat) or this list.
 */
object DockCustomPins {
    const val MAX = 12

    fun decode(raw: String?): List<String> =
        raw.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() && '/' in it }.distinct().take(MAX).toList()

    fun encode(list: List<String>): String = list.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX).joinToString("\n")

    /** Adds [component] at the end (nothing when it's there already or the list is full). */
    fun add(list: List<String>, component: String): List<String> =
        if (component in list || list.size >= MAX || '/' !in component) list else list + component

    fun remove(list: List<String>, component: String): List<String> = list.filter { it != component }

    /** Moves the item at [from] to [to] (indices clamped). */
    fun move(list: List<String>, from: Int, to: Int): List<String> {
        if (from !in list.indices) return list
        val out = list.toMutableList()
        val item = out.removeAt(from)
        out.add(to.coerceIn(0, out.size), item)
        return out
    }

    /** The pinned apps the dock shows: the Home dock's, or the Custom list resolved against [launchable]. */
    fun <T> resolve(mode: DockPinnedMode, home: List<T>, custom: List<String>, launchable: Map<String, T>): List<T> = when (mode) {
        DockPinnedMode.HOME -> home
        DockPinnedMode.CUSTOM -> custom.mapNotNull { launchable[it] }
    }
}

/** An app pair: two packages and the halves they open on. */
data class DockPair(val left: String, val right: String) {
    val id: String get() = "$left|$right"
    fun contains(pkg: String): Boolean = pkg == left || pkg == right
}

/** Saved pairs (pref `pref_origamiDockPairs`): "left|right" lines, newest last. */
object DockPairs {
    const val MAX = 4

    fun decode(raw: String?): List<DockPair> = raw.orEmpty().lineSequence().mapNotNull { line ->
        val parts = line.trim().split('|')
        if (parts.size != 2) return@mapNotNull null
        val (l, r) = parts[0].trim() to parts[1].trim()
        if (l.isEmpty() || r.isEmpty() || l == r) null else DockPair(l, r)
    }.distinctBy { setOf(it.left, it.right) }.toList().takeLast(MAX)

    fun encode(pairs: List<DockPair>): String = pairs.joinToString("\n") { it.id }

    /**
     * Saves [pair]: the same two apps saved again (either way round) replace the old one with the
     * new halves; the oldest goes when there are already [MAX]. Null when it can't be a pair.
     */
    fun add(pairs: List<DockPair>, pair: DockPair): List<DockPair>? {
        if (pair.left.isBlank() || pair.right.isBlank() || pair.left == pair.right) return null
        val rest = pairs.filter { setOf(it.left, it.right) != setOf(pair.left, pair.right) }
        return (rest + pair).takeLast(MAX)
    }

    fun remove(pairs: List<DockPair>, id: String): List<DockPair> = pairs.filter { it.id != id }

    /** The pair on screen now: both halves of a split, or null when [left]/[right] isn't known. */
    fun fromSplit(left: String?, right: String?, excluded: Set<String>): DockPair? {
        if (left.isNullOrBlank() || right.isNullOrBlank() || left == right) return null
        if (left in excluded || right in excluded) return null
        return DockPair(left, right)
    }
}

/** How tapping a pair opens it, given the app in front (the existing split route does the work). */
object DockPairOpen {
    sealed class Step {
        /** The split route opens [pkg] on [side] beside [beside], which is on screen. */
        data class Split(val pkg: String, val side: DockSplitSide, val beside: String) : Step()

        /** [first] opens full screen; once it's in front, [then] follows. */
        data class LaunchThenSplit(val first: String, val then: Split) : Step()

        /** Already on screen as saved. */
        object AlreadyOpen : Step()
    }

    /** How long the pair waits for the first app to come to the front before giving up. */
    const val FIRST_APP_TIMEOUT_MS = 4000L

    /** After the first app is in front: a moment for its window to settle before the split. */
    const val SETTLE_MS = 350L

    fun plan(pair: DockPair, front: String?, splitLeft: String? = null, splitRight: String? = null): Step = when {
        splitLeft == pair.left && splitRight == pair.right -> Step.AlreadyOpen
        // Half of it is on screen as a split: replace the other half in place (the split route)
        splitLeft == pair.left -> Step.Split(pair.right, DockSplitSide.RIGHT, pair.left)
        splitRight == pair.right -> Step.Split(pair.left, DockSplitSide.LEFT, pair.right)
        front == pair.left -> Step.Split(pair.right, DockSplitSide.RIGHT, pair.left)
        front == pair.right -> Step.Split(pair.left, DockSplitSide.LEFT, pair.right)
        else -> Step.LaunchThenSplit(pair.left, Step.Split(pair.right, DockSplitSide.RIGHT, pair.left))
    }
}

/** The dot under a dock icon: nothing, running (has a task), or on screen. */
enum class DockRunState { NONE, RUNNING, ON_SCREEN }

object DockRunning {
    /**
     * From the task list ([tasks], may be empty without Shizuku) and the packages visible on
     * screen ([onScreen], from the window list): on screen wins, then running. Home and recents
     * providers never count.
     */
    fun states(packages: Collection<String>, tasks: List<DockTask>, onScreen: Set<String>, homes: Set<String>): Map<String, DockRunState> {
        val running = tasks.asSequence().filter { it.pkg !in homes && !DockTaskList.looksLikeHome(it.activity) }.map { it.pkg }.toSet()
        val visible = onScreen + tasks.filter { it.visible == true && it.pkg !in homes }.map { it.pkg }
        return packages.associateWith { p ->
            when {
                p in visible -> DockRunState.ON_SCREEN
                p in running -> DockRunState.RUNNING
                else -> DockRunState.NONE
            }
        }
    }

    /** A pair's dot: on screen when both halves are, running when either runs. */
    fun pairState(pair: DockPair, states: Map<String, DockRunState>): DockRunState {
        val l = states[pair.left] ?: DockRunState.NONE
        val r = states[pair.right] ?: DockRunState.NONE
        return when {
            l == DockRunState.ON_SCREEN && r == DockRunState.ON_SCREEN -> DockRunState.ON_SCREEN
            l != DockRunState.NONE || r != DockRunState.NONE -> DockRunState.RUNNING
            else -> DockRunState.NONE
        }
    }

    /** Dot alpha: on screen bright, running dim (one accent, no colours). */
    fun alpha(state: DockRunState): Float = when (state) {
        DockRunState.ON_SCREEN -> 1f
        DockRunState.RUNNING -> 0.45f
        DockRunState.NONE -> 0f
    }
}

/** Haptics: Origami Dock › Haptics and Android's own Touch feedback (Settings.System). */
object DockHaptics {
    /**
     * Whether to play one: the dock's switch and the system's touch feedback setting
     * (HAPTIC_FEEDBACK_ENABLED; null = unreadable, counted as on, as the framework does).
     */
    fun allowed(dockSwitch: Boolean, systemSetting: Int?): Boolean = dockSwitch && systemSetting != 0

    /** A drag gives a tick when it crosses into a half (left or right), not on every target change. */
    fun crossesIntoHalf(previous: DockDropTarget, now: DockDropTarget): Boolean =
        now != previous && (now == DockDropTarget.LEFT || now == DockDropTarget.RIGHT)

    /** The reveal ticks once: when it opens, unless the follow's commit point already did. */
    fun revealTick(alreadyTicked: Boolean): Boolean = !alreadyTicked
}

/**
 * Where the dock sits with the keyboard (build 394 bug, video 18148: after the drawer opened and
 * the app's keyboard closed, the dock stayed where the keyboard's top had been). The dock's
 * inset is worked out from the keyboard as it is now, every time it changes, and the dock moves
 * there; with the keyboard gone it drops back to the gesture bar.
 */
object DockImeFollow {
    /** Movement smaller than this (px) is left alone (rounding between window list reads). */
    const val MIN_MOVE_PX = 2

    /**
     * The inset the dock sits on: above the keyboard while one is up and the side handle is on
     * (With the keyboard up › Side handle) and the drawer's own search isn't the keyboard's
     * owner; else the gesture inset.
     */
    fun inset(keyboardUp: Boolean, keyboardTop: Int, screenH: Int, gestureInsetPx: Int, handleMode: Boolean, drawerOpen: Boolean): Int =
        if (!keyboardUp || keyboardTop <= 0 || !handleMode || drawerOpen) {
            max(0, gestureInsetPx)
        } else {
            DockKeyboardPlacement.dockInset(screenH, keyboardTop, gestureInsetPx)
        }

    /**
     * Live inset during the keyboard's own animation (WindowInsetsAnimation, when the window gets
     * IME insets at all): the keyboard's current height, never below the gesture inset.
     */
    fun liveInset(imeBottomPx: Int, gestureInsetPx: Int, handleMode: Boolean, drawerOpen: Boolean): Int =
        if (!handleMode || drawerOpen) max(0, gestureInsetPx) else max(gestureInsetPx, imeBottomPx)

    /** Whether the window must move from [currentY] to [targetY]. */
    fun needsMove(currentY: Int, targetY: Int): Boolean = abs(currentY - targetY) >= MIN_MOVE_PX

    /** The dock window's y for [insetPx] (its height [windowH]). */
    fun windowY(screenH: Int, insetPx: Int, windowH: Int): Int = screenH - insetPx - windowH
}

/**
 * The drop preview (One UI drag-to-split): the half the app will land in gets a soft highlight
 * with the app's icon large in its middle.
 */
object DockDropPreview {
    const val ICON_DP = 96f

    /** The highlighted area: the whole half of the screen for a split target, the target itself otherwise. */
    fun area(target: DockDropTarget, zones: DockDropZones, screenW: Int, screenH: Int, insetPx: Int): DockRect? = when (target) {
        DockDropTarget.LEFT -> DockRect(0, 0, screenW / 2, screenH - max(0, insetPx))
        DockDropTarget.RIGHT -> DockRect(screenW / 2, 0, screenW, screenH - max(0, insetPx))
        DockDropTarget.FULL_SCREEN, DockDropTarget.POPUP -> zones.rectOf(target)
        DockDropTarget.CANCEL -> null
    }

    /** The big icon's size (px): 96 dp, never more than 40 % of the area's smaller side. */
    fun iconPx(area: DockRect, density: Float): Int = min((ICON_DP * density).toInt(), (min(area.width, area.height) * 0.4f).toInt()).coerceAtLeast(0)
}
