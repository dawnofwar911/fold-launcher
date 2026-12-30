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

/** What the window list says happened after a split or pop-up launch (window types and bounds only). */
enum class DockWindowsResult { SPLIT, POPUP, FULL_SCREEN, UNKNOWN }

/** One window from the window list: its type (DockForegroundRules.WINDOW_*) and bounds. */
data class DockWindowBox(val type: Int, val rect: DockRect)

object DockSplitCheck {
    /**
     * SPLIT: One UI's split divider window is there, or two app windows sit side by side (each
     * under 85 % of the width, overlapping by less than a quarter). POPUP: an app window smaller
     * than 80 % of the screen in both directions that isn't half of a split. FULL_SCREEN: one app
     * window covering the screen. UNKNOWN: no app windows (window list off or not read).
     */
    fun result(windows: List<DockWindowBox>, screenW: Int, screenH: Int): DockWindowsResult {
        val apps = windows.filter { it.type == DockForegroundRules.WINDOW_APPLICATION && it.rect.width > 0 && it.rect.height > 0 }
        if (windows.any { it.type == DockForegroundRules.WINDOW_SPLIT_DIVIDER }) return DockWindowsResult.SPLIT
        if (apps.isEmpty()) return DockWindowsResult.UNKNOWN
        val narrow = apps.filter { it.rect.width < screenW * 0.85f && it.rect.height >= screenH * 0.5f }
        for (i in narrow.indices) for (j in i + 1 until narrow.size) {
            val a = narrow[i].rect
            val b = narrow[j].rect
            val overlap = max(0, min(a.right, b.right) - max(a.left, b.left))
            if (overlap < min(a.width, b.width) / 4) return DockWindowsResult.SPLIT
        }
        if (apps.any { it.rect.width < screenW * 0.8f && it.rect.height < screenH * 0.8f }) return DockWindowsResult.POPUP
        return DockWindowsResult.FULL_SCREEN
    }

    /** The log's short description of the app windows: "2 app windows [0,0][1122,2504] [1134,0][2256,2504], divider". */
    fun describe(windows: List<DockWindowBox>): String {
        val apps = windows.filter { it.type == DockForegroundRules.WINDOW_APPLICATION }
        val divider = windows.any { it.type == DockForegroundRules.WINDOW_SPLIT_DIVIDER }
        return "${apps.size} app window${if (apps.size == 1) "" else "s"}" +
            apps.joinToString("") { " [${it.rect.left},${it.rect.top}][${it.rect.right},${it.rect.bottom}]" } +
            if (divider) ", divider" else ""
    }
}

/** The ways the dock can try to open an app beside the one on screen, in the order tried. */
enum class DockSplitMethod(val log: String) {
    /** WMShell's own split command through Shizuku (the shell user): moveToSideStage. */
    SHELL_SPLIT("Shizuku: WMShell splitscreen moveToSideStage"),

    /** startActivity with FLAG_ACTIVITY_LAUNCH_ADJACENT | NEW_TASK | MULTIPLE_TASK from the service. */
    ADJACENT("launch adjacent (LAUNCH_ADJACENT | NEW_TASK | MULTIPLE_TASK)"),

    /** am start --windowingMode 5 through Shizuku: a pop-up (freeform) window. */
    SHELL_POPUP("Shizuku: am start --windowingMode 5 (pop-up)"),

    /** ActivityOptions.setLaunchBounds + the hidden setLaunchWindowingMode(5) by reflection. */
    OPTIONS_POPUP("ActivityOptions launch bounds + windowing mode 5 (pop-up, reflection)"),
}

object DockSplitPlan {
    /**
     * What to try for "open beside": split first (through Shizuku when it is there, since a
     * service-started LAUNCH_ADJACENT opened full screen on One UI 8 in build 281), then the plain
     * adjacent launch, and when no split appears, a pop-up window so the two apps are still both
     * on screen ([popupFallback]).
     */
    fun forSplit(shizuku: Boolean, popupFallback: Boolean): List<DockSplitMethod> = buildList {
        if (shizuku) add(DockSplitMethod.SHELL_SPLIT)
        add(DockSplitMethod.ADJACENT)
        if (popupFallback) add(if (shizuku) DockSplitMethod.SHELL_POPUP else DockSplitMethod.OPTIONS_POPUP)
    }

    fun forPopup(shizuku: Boolean): List<DockSplitMethod> =
        if (shizuku) listOf(DockSplitMethod.SHELL_POPUP, DockSplitMethod.OPTIONS_POPUP) else listOf(DockSplitMethod.OPTIONS_POPUP)

    /** Intent flags for the adjacent launch (Intent.FLAG_* values). */
    const val FLAG_NEW_TASK = 0x10000000
    const val FLAG_MULTIPLE_TASK = 0x08000000
    const val FLAG_LAUNCH_ADJACENT = 0x00001000
    const val ADJACENT_FLAGS = FLAG_NEW_TASK or FLAG_MULTIPLE_TASK or FLAG_LAUNCH_ADJACENT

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

/** The shell commands run through Shizuku, and how their output is read. */
object DockShellCommands {
    val SYSTEMUI_SHELL = listOf("dumpsys", "activity", "service", "SystemUIService", "WMShell")

    fun wmShellHelp(): List<String> = SYSTEMUI_SHELL + "help"

    fun moveToSideStage(taskId: Int, side: DockSplitSide): List<String> =
        SYSTEMUI_SHELL + listOf("splitscreen", "moveToSideStage", taskId.toString(), side.wmShellPosition.toString())

    /** Moves the side stage (the app just opened beside) to [side]: the "swap" for a left drop. */
    fun setSideStagePosition(side: DockSplitSide): List<String> =
        SYSTEMUI_SHELL + listOf("splitscreen", "setSideStagePosition", side.wmShellPosition.toString())

    fun startPopup(flatComponent: String, userId: Int): List<String> =
        listOf("am", "start", "--windowingMode", "5", "--user", userId.toString(), "-n", flatComponent)

    fun taskList(): List<String> = listOf("am", "stack", "list")
    fun taskListFallback(): List<String> = listOf("dumpsys", "activity", "activities")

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

/** A task from the shell's task list: its id, the package it belongs to and whether it's visible. */
data class DockTask(val id: Int, val pkg: String, val visible: Boolean?)

object DockTaskList {
    // am stack list: "  taskId=123: com.android.chrome/org.chromium.chrome.browser.ChromeTabbedActivity bounds=[...] userId=0 visible=true ..."
    private val stackLine = Regex("""taskId=(\d+):\s*([A-Za-z0-9_.]+)/\S*(.*)""")

    // dumpsys activity activities: "* Task{e3f1a2 #123 type=standard A=10171:com.android.chrome U=0 visible=true mode=fullscreen ...}"
    private val taskLine = Regex("""Task\{\S+ #(\d+) type=(\w+) (?:A|I)=(?:\d+:)?([A-Za-z0-9_.]+)(.*)""")
    private val visibleField = Regex("""visible=(true|false)""")

    /** Every task found in either format, first occurrence of an id kept, in the order listed (top first). */
    fun parse(output: String): List<DockTask> {
        val out = LinkedHashMap<Int, DockTask>()
        output.lineSequence().forEach { line ->
            stackLine.find(line)?.let { m ->
                val id = m.groupValues[1].toInt()
                val vis = visibleField.find(m.groupValues[3])?.groupValues?.get(1)?.toBooleanStrictOrNull()
                out.putIfAbsent(id, DockTask(id, m.groupValues[2], vis))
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
