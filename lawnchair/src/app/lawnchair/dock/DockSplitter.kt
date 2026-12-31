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

import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Opens an app beside the one on screen (split view) or in a pop-up window: one way of
 * [DockSplitPlan] at a time, each followed by a settled window-list check ([DockSplitWatch]),
 * the next way only when the screen settled on "full screen" ([DockSplitSequence]), and nothing
 * more once the user has moved on ([onFrontChanged], [cancel]).
 *
 * Build 292 (Alex, 30 Dec 2026, "a bigger crash than just Origami"): SystemUI restarted at
 * 23:07:50 right after `dumpsys activity service SystemUIService WMShell splitscreen
 * moveToSideStage` ran while Hark and Spark were already split (SystemUI pid 6407 → 11026,
 * lock screen, gesture bar inset 0, both apps' tasks re-created). The WMShell command is a
 * SystemUI test hook; it is now a Developer option, off by default, and never runs while a split
 * is up. Default ways are public APIs only: LAUNCH_ADJACENT from the service, then the
 * accessibility split toggle when the system lists it. Also in 292: the check ran once after
 * a fixed 0.7–0.8 s, read the split animation (and every top | bottom split) as "full screen"
 * and fired the next two ways in the same millisecond, so a pop-up landed on a split that had
 * worked and One UI threw both away ("App does not support split screen").
 *
 * Build 307 (Alex, 31 Dec 2026, "somewhat works with Shizuku on"): launch adjacent from the
 * service opened the app full screen every time on One UI 8 (4 of 4), and One UI doesn't list
 * the accessibility split toggle (system actions 1–6, 8–10, 13, 16–22). WMShell's
 * moveToSideStage of the dropped app's own task split cleanly with no full-screen flash (Settings
 * | Spark, 1.4 s), with SystemUI's pid unchanged. So the WMShell way is Origami Dock › Split with
 * Shizuku, on by default, guarded by [DockWmShellGuard]. Also fixed from 307: Origami's own
 * Settings on screen read as "?" (no task to move), the first call waited 3 s for the shell
 * service and WMShell's help (now warmed when the dock opens), and a third app dropped on a
 * split did nothing at all (the split already on screen ended the request as "split").
 * Build 313 (Alex, 31 Dec 2026 03:54, "a lot of lag there and screens I know can be dragged aren't
 * working"): every drop on a split ended full screen (launch adjacent: Spotify, Settings), and
 * Samsung Settings' two panes ([0,0][857,2504] + [857,0][2256,2504], no divider) read as a split,
 * so a drop on Settings only tried launch adjacent (Glance full screen). Now panes of one app are
 * one window ([DockSplitCheck.appRects]); a drop on a split with Split with Shizuku puts the app
 * from the other half back beside the dropped one once One UI has made it the one full-screen app
 * (the rejoin, WMShell from full screen only; dropped in build 332); an empty window list mid-change
 * is waited out; every refusal is logged and toasted. Lag: the drop waited for a fresh task list
 * (`am stack list`, ~200 ms) before launching, so the list is read when the drag starts; Shizuku's
 * availability (three binder calls) is cached off the main thread; each shell call logs its time.
 * Build 316 (Alex, 31 Dec 2026 04:28, "Can we remove that flash?"): an app with no task opened
 * full screen for ~1.4 s before the split. Now it is started behind the app on screen first
 * ([DockNoTaskWay.BEHIND], public makeTaskLaunchBehind) and its new task moved into the side stage,
 * as for an app that has a task; only when One UI brings it to the front anyway (or its task
 * doesn't show up) does the old way run. Over both, Cover the split switch ([DockSplitCover])
 * draws the split preview until the split is on screen. Each way and its result is logged
 * ("no task: …"), with the session's tally ([DockNoTask.Memory]).
 * Build 332 (Alex, 31 Dec 2026 10:18: Spark beside Hark split, then Settings dropped on the right
 * "failed and caused a crash"; 10:20: "the second split must be honoured"): launch adjacent onto
 * the split made One UI close it (Settings full screen, two panes), and the rejoin (WMShell
 * moveToSideStage of Hark, which had been on that split 0.6 s before) restarted SystemUI, as in
 * build 292. Now a drop on a split replaces the asked half in place ([DockSplitMethod.SHELL_REPLACE]:
 * the dropped app's own task, never one that was on a split One UI just closed, [DockSplitMembers])
 * and nothing is launched over the split first; no rejoin. When it can't run, the split is left
 * as it was and a toast says why.
 * Every step, every reading that changed, and the result go to the log under OrigamiDock.
 */
class DockSplitter(private val host: Host) {

    interface Host {
        /**
         * Window types and bounds (C5), or empty when the window list is off. With [packages], also
         * the package of each app window (its root node; used once per request). Main thread.
         */
        fun windowBoxes(packages: Boolean = false): List<DockWindowBox>

        /** Origami Dock › use the window list is on (an empty list then means "between windows"). */
        fun windowListOn(): Boolean
        fun screenWidth(): Int
        fun screenHeight(): Int
        fun frontPackage(): String?
        fun startActivityFromService(intent: Intent, options: Bundle?)
        fun launchNormally(app: DockApp)

        /** The launcher intent of [pkg] (main profile), for the app the dock opened beside. */
        fun launchIntentFor(pkg: String): Intent?

        /** Origami Dock › Split with Shizuku is on and Shizuku is ready. */
        fun shellSplitAllowed(): Boolean

        /** Origami Dock › Split with Shizuku is on (Shizuku or not), for the toast's wording. */
        fun shellSplitOn(): Boolean

        /** The system lists the accessibility "toggle split screen" action (getSystemActions()). */
        fun toggleSplitListed(): Boolean

        /** performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN). */
        fun performToggleSplit(): Boolean
        fun popupAvailable(): Boolean

        /** Origami Dock › Cover the split switch is on. */
        fun coverOn(): Boolean

        /**
         * Shows the split preview over the whole screen ([DockSplitCover]): [keepPkg] on [side]'s
         * opposite half, [app] on [side]. [onShown] gets true once it is on screen. Main thread.
         */
        fun showCover(app: DockApp, keepPkg: String, side: DockSplitSide, onShown: (Boolean) -> Unit)

        /** Lifts the cover (fades it); nothing when it isn't up. Main thread. */
        fun liftCover(why: String)
        fun log(message: String)
        fun toast(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "OrigamiDockSplit") }

    /** Read-only shell calls run alongside the worker's (SystemUI's pid). Never WMShell. */
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "OrigamiDockShellRead") }

    @Volatile
    private var warming = false

    @Volatile
    private var generation = 0
    private var active: Request? = null

    private class Request(
        val app: DockApp,
        val side: DockSplitSide?,
        val onScreen: String?,
        val methods: List<DockSplitMethod>,
        val generation: Int,
    ) {
        val startedAt: Long = SystemClock.uptimeMillis()
        val splitWanted: Boolean get() = side != null
        val kind: String get() = if (splitWanted) "split" else "pop-up"

        /** The WMShell way opened the app full screen first: an adjacent launch would duplicate it. */
        var openedFullScreen = false

        /** The toggle's free half may show home or One UI's picker: not "moved on" while it does. */
        var homeAllowed = false

        /** A split was already up when the drop happened: this request replaces one of its sides. */
        var splitAtStart = false

        /** On a split: the app on the other half, which stays. */
        var keep: String? = null

        /** The task of [keep] that was on the split (from the task list read at drag start). */
        var keepTaskId: Int? = null

        /** The split cover went up for this request ([DockSplitCover]). */
        @Volatile
        var covered = false

        /** The no-task way that put the app in the side stage (for the log at the end). */
        @Volatile
        var noTaskWay: DockNoTaskWay? = null

        /** Why the last way didn't run (for the toast when nothing worked). */
        var refusal: String? = null

        /** Something was launched or moved for this request (a refusal before that leaves the screen as it was). */
        @Volatile
        var touched = false

        /** The app being opened came to the front at some point (window state event). */
        @Volatile
        var targetSeen = false
    }

    /** The WMShell way may run now: the setting, Shizuku, and no SystemUI restart this session. */
    private fun shellAllowed(): Boolean = host.shellSplitAllowed() && guard.disabledReason == null

    /** The task list read when a drag started, for the drop's first decision ([prefetch]). */
    private class CachedTasks(val at: Long, val front: String?, val tasks: List<DockTask>)

    @Volatile
    private var cachedTasks: CachedTasks? = null

    private fun shellState(): String = when {
        guard.disabledReason != null -> "split with Shizuku paused until Origami restarts (${guard.disabledReason})"
        !host.shellSplitOn() -> "split with Shizuku off (setting)"
        !DockShell.availableCached() -> "split with Shizuku on, but ${DockShell.state()}"
        else -> "split with Shizuku on"
    }

    /** Opens [app] on [side] of [onScreen] (the app in front when the drop or tap happened). */
    fun split(app: DockApp, side: DockSplitSide, onScreen: String?) {
        cancel("a new request")
        val boxes = host.windowBoxes(packages = true)
        val now = DockSplitCheck.result(boxes, host.screenWidth(), host.screenHeight())
        val splitUp = now == DockWindowsResult.SPLIT
        val toggle = host.toggleSplitListed()
        val methods = DockSplitPlan.forSplit(shellAllowed(), toggle, splitUp)
        val r = Request(app, side, onScreen, methods, ++generation)
        r.splitAtStart = splitUp
        if (splitUp) {
            r.keep = DockSplitCheck.packageOnSide(boxes, side.opposite, host.screenWidth(), host.screenHeight())
                ?: onScreen?.takeIf { it != app.pkg }
            if (r.keep == app.pkg) r.keep = null
            r.keepTaskId = r.keep?.let { k -> cachedTasks?.tasks?.firstOrNull { it.pkg == k && it.visible == true }?.id }
            cachedTasks?.tasks?.filter { it.visible == true && it.pkg !in OrigamiDock.ONE_UI_HOME }?.map { it.id }?.toSet()
                ?.takeIf { it.size == 2 }?.let { splitMembers.onSplit(it) }
        }
        active = r
        host.log(
            "split: ${app.pkg} to the ${side.name.lowercase()} of ${onScreen ?: "?"}; screen now $now (${DockSplitCheck.describe(boxes)}); " +
                "${shellState()}, toggle split ${if (toggle) "listed" else "not listed"}; " +
                (
                    if (splitUp) {
                        "split already up: replace the ${side.name.lowercase()} half in place " +
                            "(${if (methods.contains(DockSplitMethod.SHELL_REPLACE)) "WMShell moveToSideStage of ${app.pkg}'s own task, nothing launched over the split" else "no Shizuku: launch adjacent, One UI decides"}), " +
                            "keeping ${r.keep ?: "?"}${r.keepTaskId?.let { " (task $it)" } ?: ""} on the ${side.opposite.name.lowercase()}; "
                    } else {
                        ""
                    }
                    ) +
                "will try ${methods.joinToString(" → ") { it.name.lowercase() }}",
        )
        runAt(r, 0)
    }

    /**
     * A drag started: read the task list now (worker), so the drop knows at once whether the app
     * has a task of its own (build 313: the drop waited 220 ms for `am stack list` before the
     * launch). Only while the WMShell way may run.
     */
    fun prefetch(why: String) {
        if (!shellAllowed() || wmShellSplit == false) return
        val front = host.frontPackage()
        worker.execute {
            val t0 = SystemClock.uptimeMillis()
            val tasks = readTasks()
            if (tasks.isEmpty()) return@execute
            cachedTasks = CachedTasks(SystemClock.uptimeMillis(), front, tasks)
            host.log("split (Shizuku): task list ready ($why): ${tasks.size} tasks, ${DockTaskList.visibleCount(tasks)} visible, ${SystemClock.uptimeMillis() - t0} ms")
        }
    }

    /** The task list from [prefetch] when it is fresh and the app in front hasn't changed since; else null. */
    private fun cachedTaskList(): List<DockTask>? {
        val c = cachedTasks ?: return null
        val age = SystemClock.uptimeMillis() - c.at
        if (age > CACHE_MS || c.front != host.frontPackage()) return null
        host.log("split (Shizuku): using the task list from the drag (${age} ms old)")
        return c.tasks
    }

    /**
     * The dock opened: when the WMShell way may be used, start the shell service and read
     * WMShell's help now (build 307: the first drop waited 3.1 s for both), only while one
     * full-screen app is on screen.
     */
    fun warmUp() {
        if (!shellAllowed()) return
        DockShell.refreshAvailableAsync()
        DockShell.connect()
        probeOnce()
        if (wmShellSplit != null || warming) return
        if (read().first != DockWindowsResult.FULL_SCREEN) return
        warming = true
        worker.execute {
            try {
                if (wmShellSplit == null && pidBeforeCall("warm-up")) readHelp("warm-up")
            } finally {
                warming = false
            }
        }
    }

    /**
     * Once per process, read-only: what this phone offers for starting an app straight into a
     * split (build 316), for the debug report: Samsung's multi-window classes in Origami's own
     * process (looked up, never called) and whether the shell lists a multiwindow service
     * (`cmd -l`). Nothing here is used to split yet.
     */
    private fun probeOnce() {
        if (probed) return
        probed = true
        io.execute {
            val classes = SAMSUNG_CLASSES.map { c -> "${c.substringAfterLast('.')}=${if (runCatching { Class.forName(c) }.isSuccess) "yes" else "no"}" }
            val (code, out) = DockShell.exec(listOf("cmd", "-l"), 3000)
            val services = if (code == 0) {
                out.lineSequence().map { it.trim() }.filter { DockNoTask.interestingService(it) }.toList().joinToString(",").ifEmpty { "none" }
            } else {
                "unread (exit=$code)"
            }
            host.log(
                "split (Shizuku): launch probe: makeTaskLaunchBehind (public API) ${if (DockNoTask.behindApiPresent()) "present" else "missing"}; " +
                    "Samsung classes ${classes.joinToString()}; split/multiwindow shell services: $services",
            )
        }
    }

    /** Opens [app] in a pop-up window (menu "Open in pop-up view", drop on the pop-up target). */
    fun popup(app: DockApp) {
        cancel("a new request")
        val methods = DockSplitPlan.forPopup(DockShell.availableCached())
        val r = Request(app, null, host.frontPackage(), methods, ++generation)
        active = r
        val (now, boxes) = read()
        host.log("pop-up: ${app.pkg}; screen now $now (${DockSplitCheck.describe(boxes)}); ${DockShell.state()}; will try ${methods.joinToString(" → ") { it.name.lowercase() }}")
        runAt(r, 0)
    }

    /** Stops the request's remaining tries (the user moved on, the screen went off, the dock went away). */
    fun cancel(why: String) {
        val r = active ?: return
        active = null
        generation++
        host.log("${r.kind}: ${r.app.pkg}: remaining tries cancelled ($why) after ${SystemClock.uptimeMillis() - r.startedAt} ms")
        if (r.covered) main.post { host.liftCover("request cancelled: $why") }
    }

    /** The app in front changed: another app or Origami's home cancels the request. */
    fun onFrontChanged(pkg: String?, isApp: Boolean, isHome: Boolean) {
        cachedTasks = null
        val r = active ?: return
        if (pkg == r.app.pkg) r.targetSeen = true
        if (DockSplitSequence.movedOn(pkg, isApp, isHome && !r.homeAllowed, r.app.pkg, r.onScreen, r.keep)) cancel("moved on to ${pkg ?: "?"}")
    }

    private fun alive(r: Request): Boolean = r.generation == generation && active === r

    private fun read(): Pair<DockWindowsResult, List<DockWindowBox>> {
        val boxes = host.windowBoxes()
        return DockSplitCheck.result(boxes, host.screenWidth(), host.screenHeight()) to boxes
    }

    /** [read] from a worker thread: on the main thread, waiting at most 1 s. */
    private fun readFromWorker(): Pair<DockWindowsResult, List<DockWindowBox>> {
        val task = FutureTask { read() }
        main.post(task)
        return runCatching { task.get(1000, TimeUnit.MILLISECONDS) }.getOrDefault(DockWindowsResult.UNKNOWN to emptyList())
    }

    // ---- sequencing ----

    private fun runAt(r: Request, index: Int) {
        if (!alive(r)) return
        val method = r.methods[index]
        val (now, boxes) = read()
        val (stop, skip) = DockSplitSequence.beforeTry(method, index, now, r.splitAtStart)
        if (stop != null) {
            finish(r, stop.outcome, "before try ${index + 1}/${r.methods.size} the screen reads $now (${DockSplitCheck.describe(boxes)})")
            return
        }
        val skipReason = skip ?: if (method == DockSplitMethod.ADJACENT && r.openedFullScreen) "${r.app.pkg} was already opened by the step before" else null
        if (skipReason != null) {
            host.log("${r.kind} try ${index + 1}/${r.methods.size}: skip ${method.name.lowercase()}: $skipReason")
            r.refusal = "${method.name.lowercase()} skipped: $skipReason"
            proceed(r, index, DockWindowsResult.FULL_SCREEN, undecided = false)
            return
        }
        host.log("${r.kind} try ${index + 1}/${r.methods.size}: ${method.log}")
        when (method) {
            DockSplitMethod.SHELL_SPLIT -> worker.execute { shellSplit(r, index) }
            DockSplitMethod.SHELL_REPLACE -> worker.execute { shellReplace(r, index) }
            DockSplitMethod.ADJACENT -> adjacent(r, index)
            DockSplitMethod.A11Y_TOGGLE -> toggle(r, index)
            DockSplitMethod.SHELL_POPUP -> worker.execute { shellPopup(r, index) }
            DockSplitMethod.OPTIONS_POPUP -> optionsPopup(r, index)
        }
    }

    /** The way at [index] couldn't even start: the next way (one at a time). */
    private fun didNotStart(r: Request, index: Int, why: String) {
        main.post {
            if (!alive(r)) return@post
            host.log("${r.kind} (${r.methods[index].name.lowercase()}): didn't start: $why")
            r.refusal = "${r.methods[index].name.lowercase()}: $why"
            proceed(r, index, DockWindowsResult.FULL_SCREEN, undecided = false)
        }
    }

    private fun proceed(r: Request, index: Int, result: DockWindowsResult, undecided: Boolean) {
        when (val next = DockSplitSequence.afterCheck(r.methods, index, result, undecided)) {
            is DockSplitSequence.Next.Try -> runAt(r, next.index)
            is DockSplitSequence.Next.Stop -> finish(r, next.outcome, "after ${r.methods[index].name.lowercase()}")
        }
    }

    /** Polls the window list until it settles ([DockSplitWatch]), then moves on or stops. */
    private fun watch(r: Request, index: Int, method: DockSplitMethod, onSettled: ((DockWindowsResult) -> Boolean)? = null) {
        val watchStart = SystemClock.uptimeMillis()
        val fromSplit = r.splitAtStart && (method == DockSplitMethod.ADJACENT || method == DockSplitMethod.SHELL_REPLACE)
        // A replace reads which app is on each half (root nodes): the dropped app may not take focus
        val withPackages = method == DockSplitMethod.SHELL_REPLACE
        val watch = DockSplitWatch(watchStart, fromSplit = fromSplit, windowListOn = host.windowListOn())
        var lastLogged: String? = null
        val tick = object : Runnable {
            override fun run() {
                if (!alive(r)) return
                val boxes = host.windowBoxes(packages = withPackages)
                val result = DockSplitCheck.result(boxes, host.screenWidth(), host.screenHeight())
                val desc = DockSplitCheck.describe(boxes)
                val placed = if (withPackages && r.side != null) {
                    DockSplitReplace.verify(boxes, r.app.pkg, r.keep, r.side, host.screenWidth(), host.screenHeight())
                } else {
                    null
                }
                val now = SystemClock.uptimeMillis()
                val sig = "$result $desc"
                if (sig != lastLogged) {
                    lastLogged = sig
                    host.log("${r.kind} watch (${method.name.lowercase()}) +${now - watchStart} ms: $result, $desc")
                }
                if (r.covered && DockCoverRules.liftsOn(result)) host.liftCover("$result on screen +${now - watchStart} ms after the move")
                val shown = !r.splitAtStart || r.targetSeen || (placed != null && placed != DockSplitReplace.Verify.NOT_THERE)
                when (val v = watch.feed(result, desc, now, targetShown = shown)) {
                    DockSplitWatch.Verdict.Wait -> main.postDelayed(this, DockSplitWatch.POLL_MS)
                    is DockSplitWatch.Verdict.Done -> {
                        val orientation = DockSplitCheck.orientation(boxes, host.screenWidth(), host.screenHeight())
                        host.log(
                            "${r.kind} check (${method.name.lowercase()}): ${v.result}${if (v.result == DockWindowsResult.SPLIT && orientation != null) " ($orientation)" else ""}, " +
                                "$desc, ${r.app.pkg} ${if (r.targetSeen) "came to the front" else "not seen in front"}, " +
                                "settled ${v.ms} ms after the try, ${now - r.startedAt} ms after the request",
                        )
                        if (method == DockSplitMethod.SHELL_SPLIT || method == DockSplitMethod.SHELL_REPLACE) checkSystemUiAfter()
                        if (r.splitAtStart) {
                            if (v.result == DockWindowsResult.FULL_SCREEN) splitMembers.onClosed(SystemClock.uptimeMillis())
                            if (placed != null) host.log("${r.kind}: replace check: ${placed.name.lowercase()} (${r.app.pkg} on the ${r.side?.name?.lowercase()} half, ${r.keep ?: "?"} on the other)")
                            val outcome = DockSplitSequence.replaceOutcome(v.result, shown, undecided = false)
                            if (outcome == DockSplitOutcome.NOTHING_WORKED && index + 1 < r.methods.size) {
                                host.log("${r.kind}: One UI closed the split for ${r.app.pkg}; next: ${r.methods[index + 1].name.lowercase()} with ${r.keep ?: "?"}")
                                proceed(r, index, v.result, undecided = false)
                                return
                            }
                            finish(r, outcome, "after ${method.name.lowercase()} on a split that was up")
                            return
                        }
                        if (onSettled?.invoke(v.result) == true) return
                        proceed(r, index, v.result, undecided = false)
                    }
                    is DockSplitWatch.Verdict.Undecided -> {
                        host.log("${r.kind} check (${method.name.lowercase()}): still moving after ${v.ms} ms ($desc): trying nothing more")
                        if (method == DockSplitMethod.SHELL_SPLIT || method == DockSplitMethod.SHELL_REPLACE) checkSystemUiAfter()
                        proceed(r, index, v.last, undecided = true)
                    }
                }
            }
        }
        main.postDelayed(tick, DockSplitWatch.FIRST_READ_MS)
    }

    private fun finish(r: Request, outcome: DockSplitOutcome, detail: String) {
        if (!alive(r)) return
        active = null
        val ms = SystemClock.uptimeMillis() - r.startedAt
        val sideNote = r.side?.let { " (asked: ${it.name.lowercase()})" } ?: ""
        host.log(
            "${r.kind}: ${r.app.pkg}: ${outcome.name.lowercase()} $detail, $ms ms after the request$sideNote" +
                (r.noTaskWay?.let { " (no task: ${it.name.lowercase()}${if (r.covered) ", covered" else ""}; ${noTaskMemory.summary()})" } ?: if (r.covered) " (covered)" else ""),
        )
        if (r.covered) host.liftCover("request ended: ${outcome.name.lowercase()}")
        val why = r.refusal?.let { ": ${clip(it, 90)}" } ?: ""
        when {
            r.splitWanted && outcome == DockSplitOutcome.UNDECIDED ->
                host.toast("${r.app.label}: the screen was still changing, so the dock stopped there$why")
            outcome == DockSplitOutcome.UNCHECKED ->
                host.toast("${r.app.label}: the dock couldn't read the screen to check it (Origami Dock › window list)")
            r.splitWanted && r.splitAtStart && outcome == DockSplitOutcome.NOTHING_WORKED -> host.toast(
                when {
                    // Refused before anything ran: the split is untouched
                    r.methods.contains(DockSplitMethod.SHELL_REPLACE) && !r.touched ->
                        "${r.app.label} couldn't go into the split, so it was left as it was$why"
                    r.methods.contains(DockSplitMethod.SHELL_REPLACE) ->
                        "${r.app.label} opened full screen: One UI closed the split. Wait a few seconds, then drop the other app beside it"
                    guard.disabledReason != null -> "${r.app.label} opened full screen: One UI closed the split. Split with Shizuku is paused until Origami restarts"
                    !host.shellSplitOn() -> "${r.app.label} opened full screen: One UI closed the split. Turn on Split with Shizuku to keep both"
                    else -> "${r.app.label} opened full screen: One UI closed the split (Split with Shizuku needs Shizuku running)"
                },
            )
            r.splitWanted && r.splitAtStart && outcome == DockSplitOutcome.UNCHANGED ->
                host.toast("${r.app.label} didn't open in the split. Close one side, then drop it again")
            r.splitWanted && outcome == DockSplitOutcome.NOTHING_WORKED -> host.toast(
                when {
                    guard.disabledReason != null -> "${r.app.label} opened full screen. Split with Shizuku is paused until Origami restarts"
                    r.refusal != null && host.shellSplitOn() -> "${r.app.label} opened full screen$why"
                    !DockShell.availableCached() -> "${r.app.label} opened full screen. On this phone the dock splits only with Shizuku"
                    !host.shellSplitOn() -> "${r.app.label} opened full screen. Turn on Split with Shizuku in Origami Dock settings"
                    host.popupAvailable() -> "${r.app.label} didn't open in split view here. Long-press it for Open in pop-up view"
                    else -> "${r.app.label} didn't open in split view here"
                },
            )
            !r.splitWanted && (outcome == DockSplitOutcome.NOTHING_WORKED || outcome == DockSplitOutcome.SPLIT) ->
                host.toast("${r.app.label} couldn't open in a pop-up window")
            else -> Unit
        }
    }

    // ---- WMShell through Shizuku (Origami Dock › Split with Shizuku), guarded ----

    private fun shellSplit(r: Request, index: Int) {
        val side = r.side ?: DockSplitSide.RIGHT
        guard.disabledReason?.let { return didNotStart(r, index, it) }
        // WMShell's help (normally read when the dock opened) is itself a WMShell call: pid first.
        // The pid check before the move itself comes right before the move, so an app with no task
        // is launched at once (build 313: the drop waited for pidof and the task list first)
        if (wmShellSplit == null) {
            if (!waitForGap(r)) return
            if (!pidBeforeCall("split")) return didNotStart(r, index, guard.disabledReason ?: "SystemUI's pid couldn't be read: not calling WMShell blind")
            val ok = readHelp("split") ?: return didNotStart(r, index, guard.disabledReason ?: "dock shell not connected (${DockShell.state()})")
            if (!ok) return didNotStart(r, index, "WMShell on this phone has no splitscreen moveToSideStage command")
        }
        if (wmShellSplit != true) return didNotStart(r, index, "WMShell on this phone has no splitscreen moveToSideStage command")
        // The list read when the drag started, when it is fresh; but a move of an existing task
        // always uses a fresh one (a task id from before could be gone)
        var tasks = cachedTaskList() ?: readTasks()
        if (DockTaskList.taskOf(tasks, r.app.pkg) != null && tasks === cachedTasks?.tasks) tasks = readTasks()
        cachedTasks = null
        host.log("split (Shizuku): ${tasks.size} tasks: ${tasks.take(8).joinToString { "${it.id} ${it.pkg}${if (it.visible == true) " (visible)" else ""}" }}")
        // Never while two tasks are visible: that is the state SystemUI restarted in (build 292)
        if (DockTaskList.visibleCount(tasks) > 1) return didNotStart(r, index, "more than one task visible (split already up?): ${tasks.filter { it.visible == true }.joinToString { it.pkg }}")
        if (tasks.isEmpty()) return didNotStart(r, index, "the task list couldn't be read (am stack list)")
        val target = DockTaskList.taskOf(tasks, r.app.pkg)
        // Origami's own Settings (or any app the service didn't name) on screen: the one visible task
        val current = r.onScreen?.let { DockTaskList.taskOf(tasks, it) } ?: DockTaskList.onlyVisibleOther(tasks, r.app.pkg, OrigamiDock.ONE_UI_HOME)
        if (!alive(r)) return
        if (target != null && target.visible == true) return didNotStart(r, index, "${r.app.pkg} is the app on screen already")
        if (target != null) {
            // The app has a task: move it into the side stage on the asked side. WMShell puts the
            // full-screen app into the main stage itself, so nothing flashes full screen
            if (!waitForGap(r)) return
            if (!pidBeforeCall("split")) return didNotStart(r, index, guard.disabledReason ?: "SystemUI's pid couldn't be read: not calling WMShell blind")
            val now = readFromWorker()
            if (now.first != DockWindowsResult.FULL_SCREEN) return didNotStart(r, index, "the screen reads ${now.first} (${DockSplitCheck.describe(now.second)}), not one full-screen app")
            splitMembers.unsafe(target.id, SystemClock.uptimeMillis())?.let { return didNotStart(r, index, it) }
            current?.let { c -> splitMembers.unsafe(c.id, SystemClock.uptimeMillis())?.let { return didNotStart(r, index, it) } }
            move(r, index, target, side, "${r.app.pkg} to the ${side.name.lowercase()}, ${current?.pkg ?: "the app on screen"} stays")
            return
        }
        if (current == null) return didNotStart(r, index, "${r.app.pkg} has no task yet and no task was found for the app on screen (${r.onScreen ?: "?"})")
        // No task of its own yet (build 316, "Can we remove that flash?"): the cover first, then
        // launch behind and move its own task; only if that doesn't work, the old way (open it
        // full screen, then move the app that was on screen to the other side)
        val ways = DockNoTask.plan(r.app.user == Process.myUserHandle() && noTaskMemory.behindAllowed(r.app.pkg))
        host.log(
            "split (Shizuku): no task: ${r.app.pkg} has no task, ${current.pkg} (task ${current.id}) on screen; will try " +
                ways.joinToString(" → ") { it.name.lowercase() } + "; cover ${if (host.coverOn()) "on" else "off (setting)"}; ${noTaskMemory.summary()}",
        )
        coverFirst(r, current.pkg, side)
        if (!alive(r)) return
        r.openedFullScreen = true
        var launched = false
        if (DockNoTaskWay.BEHIND in ways) {
            when (behind(r, index, current, side)) {
                BehindEnd.MOVED, BehindEnd.STOPPED -> return
                BehindEnd.CAME_TO_FRONT -> launched = true
                BehindEnd.NOT_READY -> launched = false
            }
            if (!alive(r)) return
        }
        front(r, index, current, side, launch = !launched)
    }

    private enum class BehindEnd { MOVED, STOPPED, CAME_TO_FRONT, NOT_READY }

    /**
     * [DockNoTaskWay.BEHIND]: starts the app behind [current] and, once its new task is listed
     * and not visible with [current] the one visible task and one full-screen app, moves that
     * task into the side stage on [side] (the guarded move, as for an app with a task). Worker.
     */
    private fun behind(r: Request, index: Int, current: DockTask, side: DockSplitSide): BehindEnd {
        val intent = launchIntent(r.app).addFlags(DockNoTask.BEHIND_FLAGS)
        val t0 = SystemClock.uptimeMillis()
        try {
            val options = ActivityOptions.makeTaskLaunchBehind().toBundle()
            host.startActivityFromService(intent, options)
        } catch (t: Throwable) {
            host.log("split (Shizuku): no task: launch behind refused (${t.javaClass.simpleName}: ${t.message}); next: front")
            return BehindEnd.NOT_READY
        }
        host.log("split (Shizuku): no task: ${r.app.pkg} started behind ${current.pkg} (flags 0x${Integer.toHexString(intent.flags)}, makeTaskLaunchBehind)")
        val until = t0 + DockNoTask.BEHIND_WAIT_MS
        var lastWhy: String? = null
        var reads = 0
        while (alive(r)) {
            val tasks = readTasks()
            reads++
            val screen = readFromWorker()
            when (val v = DockNoTask.afterBehind(tasks, r.app.pkg, current, screen.first)) {
                is DockNoTask.Behind.Ready -> {
                    val ms = SystemClock.uptimeMillis() - t0
                    host.log("split (Shizuku): no task: behind: task ${v.task.id} of ${r.app.pkg} listed, not visible, ${current.pkg} the one visible task, screen ${screen.first} after $ms ms ($reads task reads)")
                    if (!waitForGap(r)) return BehindEnd.STOPPED
                    if (!pidBeforeCall("split (behind)")) {
                        didNotStart(r, index, guard.disabledReason ?: "SystemUI's pid couldn't be read: not calling WMShell blind")
                        return BehindEnd.STOPPED
                    }
                    val now = readFromWorker()
                    if (now.first != DockWindowsResult.FULL_SCREEN && now.first != DockWindowsResult.UNKNOWN) {
                        host.log("split (Shizuku): no task: behind: the screen reads ${now.first} right before the move (${DockSplitCheck.describe(now.second)}); next: front")
                        noTaskMemory.recordTimedOut(r.app.pkg)
                        return BehindEnd.NOT_READY
                    }
                    if (!alive(r)) return BehindEnd.STOPPED
                    splitMembers.unsafe(current.id, SystemClock.uptimeMillis())?.let {
                        didNotStart(r, index, it)
                        return BehindEnd.STOPPED
                    }
                    noTaskMemory.recordMoved()
                    r.noTaskWay = DockNoTaskWay.BEHIND
                    move(r, index, v.task, side, "started ${r.app.pkg} behind ${current.pkg}, its task to the ${side.name.lowercase()}")
                    return BehindEnd.MOVED
                }
                is DockNoTask.Behind.CameToFront -> {
                    noTaskMemory.recordCameToFront(r.app.pkg)
                    host.log(
                        "split (Shizuku): no task: behind: One UI brought ${r.app.pkg} (task ${v.task.id}) to the front anyway after " +
                            "${SystemClock.uptimeMillis() - t0} ms${if (r.covered) " (under the cover)" else ""}; next: front, without launching again",
                    )
                    return BehindEnd.CAME_TO_FRONT
                }
                is DockNoTask.Behind.Wait -> {
                    if (v.why != lastWhy) {
                        lastWhy = v.why
                        host.log("split (Shizuku): no task: behind +${SystemClock.uptimeMillis() - t0} ms: waiting: ${v.why}")
                    }
                }
            }
            if (SystemClock.uptimeMillis() >= until) break
            SystemClock.sleep(DockNoTask.BEHIND_POLL_MS)
        }
        if (!alive(r)) return BehindEnd.STOPPED
        noTaskMemory.recordTimedOut(r.app.pkg)
        host.log("split (Shizuku): no task: behind: not ready after ${SystemClock.uptimeMillis() - t0} ms (${lastWhy ?: "?"}); next: front")
        return BehindEnd.NOT_READY
    }

    /**
     * [DockNoTaskWay.FRONT] (build 313's way): open the app ([launch]; not when it already came to
     * the front), wait until it is the one full-screen app, then move [current] into the side
     * stage on the other side. Worker thread.
     */
    private fun front(r: Request, index: Int, current: DockTask, side: DockSplitSide, launch: Boolean) {
        if (launch) main.post { if (alive(r)) host.launchNormally(r.app) }
        r.noTaskWay = DockNoTaskWay.FRONT
        val until = SystemClock.uptimeMillis() + 2500
        var settled = false
        while (SystemClock.uptimeMillis() < until && alive(r)) {
            if (host.frontPackage() == r.app.pkg && readFromWorker().first == DockWindowsResult.FULL_SCREEN) {
                settled = true
                break
            }
            SystemClock.sleep(120)
        }
        if (!alive(r)) return
        if (!settled) return didNotStart(r, index, "${r.app.pkg} wasn't the one full-screen app within 2.5 s")
        // SystemUI's pid read alongside the task list (both shell calls, ~150–250 ms each)
        val pidRead = FutureTask { systemUiPid() }
        io.execute(pidRead)
        val after = readTasks()
        val visible = after.filter { it.visible == true }
        if (visible.size != 1 || visible[0].pkg != r.app.pkg) {
            return didNotStart(r, index, "after opening ${r.app.pkg} the visible tasks are ${visible.joinToString { "${it.id} ${it.pkg}" }.ifEmpty { "none" }}: not moving anything")
        }
        if (after.none { it.id == current.id }) return didNotStart(r, index, "the task of ${current.pkg} (${current.id}) is gone")
        val waited = guard.waitMs(SystemClock.uptimeMillis()) > 0
        if (!waitForGap(r)) return
        val pid = if (waited) null else runCatching { pidRead.get(2500, TimeUnit.MILLISECONDS) }.getOrNull()
        if (!pidBeforeCall("split", pid)) return didNotStart(r, index, guard.disabledReason ?: "SystemUI's pid couldn't be read")
        splitMembers.unsafe(current.id, SystemClock.uptimeMillis())?.let { return didNotStart(r, index, it) }
        move(r, index, current, side.opposite, "opened ${r.app.pkg} first, ${current.pkg} to the ${side.opposite.name.lowercase()}")
    }

    /**
     * Puts the split cover up and waits (at most [DockCoverRules.SHOWN_WAIT_MS]) for its first
     * frame, so nothing launched after it is seen full screen. Worker thread.
     */
    private fun coverFirst(r: Request, keepPkg: String, side: DockSplitSide) {
        if (!host.coverOn()) return
        val latch = CountDownLatch(1)
        val t0 = SystemClock.uptimeMillis()
        var shown = false
        main.post {
            if (!alive(r)) {
                latch.countDown()
                return@post
            }
            r.covered = true
            host.showCover(r.app, keepPkg, side) { ok ->
                shown = ok
                if (!ok) r.covered = false
                latch.countDown()
            }
        }
        val inTime = runCatching { latch.await(DockCoverRules.SHOWN_WAIT_MS + 200L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        host.log("split (Shizuku): no task: cover ${if (shown) "up" else "not up"}${if (inTime) "" else " (no first frame in time)"} after ${SystemClock.uptimeMillis() - t0} ms")
    }

    /**
     * [DockSplitMethod.SHELL_REPLACE]: a split is up; put the dropped app's own task into the
     * asked half with WMShell while the split stays up (the app on the other half stays). An app
     * with no task is started behind the split first. Every step is decided by
     * [DockSplitReplace] on a fresh task list and window reading; a refusal leaves the split as
     * it was. Same guard as [shellSplit]: SystemUI's pid before and after, calls 1.5 s apart.
     * Worker thread.
     */
    private fun shellReplace(r: Request, index: Int) {
        val side = r.side ?: return didNotStart(r, index, "no side asked")
        if (!shellAllowed()) return didNotStart(r, index, shellState())
        if (!waitForGap(r)) return
        if (wmShellSplit == null) {
            if (!pidBeforeCall("replace")) return didNotStart(r, index, guard.disabledReason ?: "SystemUI's pid couldn't be read: not calling WMShell blind")
            readHelp("replace") ?: return didNotStart(r, index, guard.disabledReason ?: "dock shell not connected (${DockShell.state()})")
        }
        if (wmShellSplit != true) return didNotStart(r, index, "WMShell on this phone has no splitscreen moveToSideStage command")
        val tasks = readTasks()
        val screen = readFromWorker()
        host.log(
            "split (Shizuku): replace: ${tasks.size} tasks, visible ${tasks.filter { it.visible == true }.joinToString { "${it.id} ${it.pkg}" }.ifEmpty { "none" }}; " +
                "${r.app.pkg} tasks ${tasks.filter { it.pkg == r.app.pkg }.joinToString { "${it.id}${if (it.visible == true) " (visible)" else ""}" }.ifEmpty { "none" }}; screen ${screen.first} (${DockSplitCheck.describe(screen.second)})",
        )
        if (!alive(r)) return
        when (val d = DockSplitReplace.decide(screen.first, tasks, r.app.pkg, r.keep, side, splitMembers, SystemClock.uptimeMillis(), OrigamiDock.ONE_UI_HOME)) {
            is DockSplitReplace.Decision.Refuse -> {
                host.log("split (Shizuku): replace: refused: ${d.why}; the split stays as it was")
                return didNotStart(r, index, d.why)
            }
            is DockSplitReplace.Decision.Move -> {
                splitMembers.onSplit(d.splitTasks.map { it.id }.toSet())
                host.log("split (Shizuku): replace: decision: move ${r.app.pkg}'s task ${d.task.id} into the ${side.name.lowercase()} half (split ${d.splitTasks.joinToString { "${it.id} ${it.pkg}" }})")
                guardedReplaceMove(r, index, d.task, side, "${r.app.pkg} into the ${side.name.lowercase()} half, ${r.keep ?: "the other app"} stays")
            }
            is DockSplitReplace.Decision.LaunchBehind -> {
                splitMembers.onSplit(d.splitTasks.map { it.id }.toSet())
                if (r.app.user != Process.myUserHandle() || !noTaskMemory.behindAllowed(r.app.pkg)) {
                    val why = if (r.app.user != Process.myUserHandle()) "${r.app.pkg} is in another profile" else "launch behind didn't work for ${r.app.pkg} this session"
                    host.log("split (Shizuku): replace: refused: ${r.app.pkg} has no task and $why (anything else would open it over the split and One UI would close it)")
                    return didNotStart(r, index, "${r.app.label} isn't open yet. Open it once, then drop it again")
                }
                host.log("split (Shizuku): replace: decision: ${r.app.pkg} has no task: start it behind the split, then move its task; ${noTaskMemory.summary()}")
                // No cover: the launch is behind the split, so nothing new is seen until the move
                behindSplit(r, index, d.splitTasks, side)
            }
        }
    }

    /** Starts [Request.app] behind the split, waits for its task, then moves it in ([shellReplace]). Worker. */
    private fun behindSplit(r: Request, index: Int, splitTasks: List<DockTask>, side: DockSplitSide) {
        val intent = launchIntent(r.app).addFlags(DockNoTask.BEHIND_FLAGS)
        val t0 = SystemClock.uptimeMillis()
        try {
            host.startActivityFromService(intent, ActivityOptions.makeTaskLaunchBehind().toBundle())
        } catch (t: Throwable) {
            host.log("split (Shizuku): replace: launch behind refused (${t.javaClass.simpleName}: ${t.message})")
            return didNotStart(r, index, "launch behind refused")
        }
        r.touched = true
        r.noTaskWay = DockNoTaskWay.BEHIND
        host.log("split (Shizuku): replace: ${r.app.pkg} started behind the split (flags 0x${Integer.toHexString(intent.flags)}, makeTaskLaunchBehind)")
        var lastWhy: String? = null
        while (alive(r)) {
            val tasks = readTasks()
            val screen = readFromWorker()
            when (val v = DockSplitReplace.afterBehind(tasks, r.app.pkg, splitTasks, screen.first)) {
                is DockSplitReplace.Behind.Ready -> {
                    host.log("split (Shizuku): replace: behind: task ${v.task.id} of ${r.app.pkg} listed, not visible, split still up after ${SystemClock.uptimeMillis() - t0} ms")
                    noTaskMemory.recordMoved()
                    guardedReplaceMove(r, index, v.task, side, "started ${r.app.pkg} behind the split, its task into the ${side.name.lowercase()} half")
                    return
                }
                is DockSplitReplace.Behind.SplitClosed -> {
                    noTaskMemory.recordCameToFront(r.app.pkg)
                    splitMembers.onClosed(SystemClock.uptimeMillis())
                    host.log("split (Shizuku): replace: behind: One UI brought ${r.app.pkg} to the front and closed the split after ${SystemClock.uptimeMillis() - t0} ms (screen ${screen.first}); no WMShell now (that state restarted SystemUI)")
                    main.post { finish(r, DockSplitOutcome.NOTHING_WORKED, "after launch behind on a split that was up: One UI closed the split") }
                    return
                }
                is DockSplitReplace.Behind.Wait -> if (v.why != lastWhy) {
                    lastWhy = v.why
                    host.log("split (Shizuku): replace: behind +${SystemClock.uptimeMillis() - t0} ms: waiting: ${v.why}")
                }
            }
            if (SystemClock.uptimeMillis() - t0 >= DockNoTask.BEHIND_WAIT_MS) break
            SystemClock.sleep(DockNoTask.BEHIND_POLL_MS)
        }
        if (!alive(r)) return
        noTaskMemory.recordTimedOut(r.app.pkg)
        host.log("split (Shizuku): replace: behind: not ready after ${SystemClock.uptimeMillis() - t0} ms (${lastWhy ?: "?"}); WMShell not called")
        main.post { finish(r, DockSplitOutcome.UNCHANGED, "after launch behind: ${r.app.pkg}'s task didn't show up behind the split") }
    }

    /** The guarded call for [shellReplace]: gap, pid, a last split reading, then [move]. Worker. */
    private fun guardedReplaceMove(r: Request, index: Int, task: DockTask, side: DockSplitSide, what: String) {
        if (!waitForGap(r)) return
        if (!pidBeforeCall("replace")) return didNotStart(r, index, guard.disabledReason ?: "SystemUI's pid couldn't be read: not calling WMShell blind")
        val now = readFromWorker()
        if (now.first != DockWindowsResult.SPLIT) {
            host.log("split (Shizuku): replace: the screen reads ${now.first} right before the move (${DockSplitCheck.describe(now.second)}): WMShell not called")
            return didNotStart(r, index, "the split changed right before the move")
        }
        splitMembers.unsafe(task.id, SystemClock.uptimeMillis())?.let { return didNotStart(r, index, it) }
        if (!alive(r)) return
        r.touched = true
        move(r, index, task, side, what)
    }

    /** moveToSideStage, its pid check and the watch. Worker thread. */
    private fun move(r: Request, index: Int, task: DockTask, side: DockSplitSide, what: String) {
        if (!alive(r)) return
        r.touched = true
        val (code, out) = DockShell.exec(DockShellCommands.moveToSideStage(task.id, side))
        val dumpPid = DockShellCommands.pidFromDump(out)
        val pidOk = guard.called(SystemClock.uptimeMillis(), dumpPid)
        host.log("split (Shizuku): moveToSideStage ${task.id} (${task.pkg}) ${side.wmShellPosition} [$what] -> exit=$code, SystemUI pid ${dumpPid ?: "?"}, ${clip(out.substringAfter("Client:", out), 120)}")
        if (!pidOk) {
            announceDisabled()
            main.post { finish(r, DockSplitOutcome.UNDECIDED, "stopped: ${guard.disabledReason}") }
            return
        }
        // SystemUI's pid again a second after the call, whatever the user does next (build 292's
        // restart came 0.7 s after it); the watch reads it once more when the split settled
        checkSystemUiAfter()
        if (code != 0 || DockShellCommands.moveLooksRefused(out)) return didNotStart(r, index, "moveToSideStage refused (exit=$code)")
        val method = r.methods[index]
        main.post { if (alive(r)) watch(r, index, method) }
    }

    /** Waits out [DockWmShellGuard.MIN_GAP_MS] since the last WMShell call. Worker thread. */
    private fun waitForGap(r: Request): Boolean {
        val wait = guard.waitMs(SystemClock.uptimeMillis())
        if (wait > 0) {
            host.log("split (Shizuku): waiting $wait ms (WMShell calls at least ${DockWmShellGuard.MIN_GAP_MS} ms apart)")
            SystemClock.sleep(wait)
        }
        return alive(r)
    }

    /** SystemUI's pid just before a WMShell call, through [guard]. Worker thread. */
    private fun pidBeforeCall(why: String, readJustNow: Int? = null): Boolean {
        if (guard.disabledReason != null) return false
        val pid = readJustNow ?: systemUiPid()
        val ok = guard.beforeCall(pid, SystemClock.uptimeMillis())
        if (pid == null) host.log("split (Shizuku): $why: couldn't read SystemUI's pid, WMShell not called")
        if (!ok && guard.disabledReason != null) announceDisabled()
        return ok
    }

    /** WMShell's help (once per process): null when it couldn't be read. Worker thread. */
    private fun readHelp(why: String): Boolean? {
        val (code, help) = DockShell.exec(DockShellCommands.wmShellHelp(), 4000)
        if (code == -1 && help.startsWith("dock shell not connected")) {
            host.log("split (Shizuku): $why: $help")
            return null
        }
        if (!guard.observed(DockShellCommands.pidFromDump(help))) {
            announceDisabled()
            return null
        }
        val ok = DockShellCommands.supportsMoveToSideStage(help)
        host.log(
            "split (Shizuku): $why: WMShell help exit=$code, ${help.length} chars, moveToSideStage ${if (ok) "listed" else "not listed"}, " +
                "SystemUI pid ${DockShellCommands.pidFromDump(help) ?: "?"}; ${DockShellCommands.helpSection(help)}",
        )
        if (code == 0) wmShellSplit = ok
        return ok
    }

    /** SystemUI's pid a moment after a WMShell split settled: a change turns the way off. */
    private fun checkSystemUiAfter() {
        worker.execute {
            SystemClock.sleep(DockWmShellGuard.AFTER_CHECK_MS)
            val pid = systemUiPid()
            if (guard.afterCall(pid)) {
                host.log("split (Shizuku): SystemUI pid $pid unchanged after the split")
            } else {
                announceDisabled()
            }
        }
    }

    private fun systemUiPid(): Int? {
        val t0 = SystemClock.uptimeMillis()
        val (code, out) = DockShell.exec(DockShellCommands.systemUiPid(), 2000)
        val ms = SystemClock.uptimeMillis() - t0
        if (ms > SLOW_SHELL_MS) host.log("split (Shizuku): pidof took $ms ms")
        DockShellCommands.parsePid(out)?.takeIf { code == 0 }?.let { return it }
        val (code2, out2) = DockShell.exec(DockShellCommands.processList(), 3000)
        return if (code2 == 0) DockShellCommands.pidFromPs(out2) else null
    }

    private fun announceDisabled() {
        val reason = guard.disabledReason ?: return
        if (announced) return
        announced = true
        host.log("split (Shizuku): turned off until Origami restarts: $reason")
        host.toast("Split with Shizuku paused until Origami restarts: SystemUI restarted")
    }

    private fun readTasks(): List<DockTask> {
        val t0 = SystemClock.uptimeMillis()
        val (code, out) = DockShell.exec(DockShellCommands.taskList())
        val ms = SystemClock.uptimeMillis() - t0
        if (ms > SLOW_SHELL_MS) host.log("split (Shizuku): am stack list took $ms ms")
        var tasks = if (code == 0) DockTaskList.parse(out) else emptyList()
        if (tasks.isEmpty()) {
            val (code2, out2) = DockShell.exec(DockShellCommands.taskListFallback(), 5000)
            host.log("split (Shizuku): am stack list gave no tasks (exit=$code), dumpsys activity activities exit=$code2")
            tasks = DockTaskList.parse(out2)
        }
        return tasks
    }

    // ---- LAUNCH_ADJACENT (public API) ----

    private fun adjacent(r: Request, index: Int) {
        if (r.app.user != Process.myUserHandle()) return didNotStart(r, index, "${r.app.pkg} is in another profile")
        val intent = launchIntent(r.app).addFlags(DockSplitPlan.ADJACENT_FLAGS)
        try {
            host.startActivityFromService(intent, null)
            r.touched = true
            host.log("split: ${r.app.pkg} started with flags 0x${Integer.toHexString(intent.flags)}")
        } catch (t: Throwable) {
            return didNotStart(r, index, "launch adjacent refused (${t.javaClass.simpleName}: ${t.message})")
        }
        // No setSideStagePosition swap for a left drop any more: it is a WMShell call while a split
        // is up, the state SystemUI restarted in (build 292)
        watch(r, index, DockSplitMethod.ADJACENT)
    }

    // ---- accessibility toggle split screen (public API, when listed) ----

    private fun toggle(r: Request, index: Int) {
        val front = host.frontPackage()
        // The app in front goes into split; the other one is launched adjacent into the free half
        val other = if (front == r.app.pkg) r.onScreen else r.app.pkg
        if (other == null || other == front) return didNotStart(r, index, "no second app to open beside ${front ?: "?"}")
        val otherIntent = if (other == r.app.pkg) {
            if (r.app.user != Process.myUserHandle()) return didNotStart(r, index, "${r.app.pkg} is in another profile")
            launchIntent(r.app)
        } else {
            host.launchIntentFor(other) ?: return didNotStart(r, index, "no launcher intent for $other")
        }
        r.homeAllowed = true
        val ok = runCatching { host.performToggleSplit() }.getOrDefault(false)
        host.log("split: toggle split screen with ${front ?: "?"} in front -> ${if (ok) "accepted" else "refused"}; then $other adjacent")
        if (!ok) {
            r.homeAllowed = false
            return didNotStart(r, index, "the system refused the toggle")
        }
        // Wait for the free half (split up, the picker or home in it), then fill it
        val deadline = SystemClock.uptimeMillis() + 2500
        val waitHalf = object : Runnable {
            override fun run() {
                if (!alive(r)) return
                val (now, boxes) = read()
                if (now == DockWindowsResult.SPLIT) {
                    host.log("split: toggle: split up (${DockSplitCheck.describe(boxes)}), launching $other adjacent")
                    try {
                        host.startActivityFromService(Intent(otherIntent).addFlags(DockSplitPlan.ADJACENT_FLAGS), null)
                    } catch (t: Throwable) {
                        r.homeAllowed = false
                        host.log("split: toggle: launch of $other refused (${t.javaClass.simpleName}); split stays with the picker")
                        finish(r, DockSplitOutcome.SPLIT, "by the toggle, second app not launched")
                        return
                    }
                    main.postDelayed({ r.homeAllowed = false }, 1500)
                    watch(r, index, DockSplitMethod.A11Y_TOGGLE)
                } else if (SystemClock.uptimeMillis() >= deadline) {
                    r.homeAllowed = false
                    host.log("split: toggle: no split after 2.5 s ($now, ${DockSplitCheck.describe(boxes)})")
                    proceed(r, index, if (now == DockWindowsResult.SETTLING) now else DockWindowsResult.FULL_SCREEN, undecided = now == DockWindowsResult.SETTLING)
                } else {
                    main.postDelayed(this, DockSplitWatch.POLL_MS)
                }
            }
        }
        main.postDelayed(waitHalf, DockSplitWatch.FIRST_READ_MS)
    }

    // ---- pop-up ----

    private fun shellPopup(r: Request, index: Int) {
        if (!alive(r)) return
        val flat = r.app.component.flattenToString()
        val (code, out) = DockShell.exec(DockShellCommands.startPopup(flat, r.app.user.hashCode()), 5000)
        val running = out.contains("brought to the front", ignoreCase = true)
        host.log(
            "pop-up (Shizuku): am start --windowingMode 5 $flat -> exit=$code ${clip(out, 200)}" +
                if (running) " (already running: One UI keeps the mode its task has)" else "",
        )
        if (code != 0 || out.contains("Error", ignoreCase = true) || out.contains("Exception")) return didNotStart(r, index, "am start refused")
        main.post { if (alive(r)) watch(r, index, DockSplitMethod.SHELL_POPUP) }
    }

    private fun optionsPopup(r: Request, index: Int) {
        if (r.app.user != Process.myUserHandle()) return didNotStart(r, index, "${r.app.pkg} is in another profile")
        val b = DockSplitPlan.popupBounds(host.screenWidth(), host.screenHeight(), r.side)
        val options = ActivityOptions.makeBasic().setLaunchBounds(Rect(b.left, b.top, b.right, b.bottom))
        val mode = try {
            ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType).invoke(options, 5)
            "windowing mode 5 set"
        } catch (t: Throwable) {
            "setLaunchWindowingMode unavailable (${t.javaClass.simpleName}), bounds only"
        }
        val intent = launchIntent(r.app).addFlags(DockSplitPlan.FLAG_NEW_TASK or DockSplitPlan.FLAG_MULTIPLE_TASK)
        try {
            host.startActivityFromService(intent, options.toBundle())
            host.log("pop-up: ${r.app.pkg} started with launch bounds [${b.left},${b.top}][${b.right},${b.bottom}], $mode")
        } catch (t: Throwable) {
            return didNotStart(r, index, "ActivityOptions launch refused (${t.javaClass.simpleName}: ${t.message})")
        }
        watch(r, index, DockSplitMethod.OPTIONS_POPUP)
    }

    private fun launchIntent(app: DockApp): Intent =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)

    companion object {
        /** One per process: a SystemUI restart turns the WMShell way off until Origami restarts. */
        val guard = DockWmShellGuard()

        /** The tasks on the last split the dock watched One UI close ([DockSplitMembers]). */
        val splitMembers = DockSplitMembers()

        /** What the launch behind did this session ([DockNoTask.Memory]). */
        val noTaskMemory = DockNoTask.Memory()

        /** WMShell's help, read once per process: whether its split command is there (null = not asked). */
        @Volatile
        private var wmShellSplit: Boolean? = null

        @Volatile
        private var announced = false

        @Volatile
        private var probed = false

        /** Samsung's multi-window classes, looked up by name only for the probe's log line. */
        private val SAMSUNG_CLASSES = listOf(
            "com.samsung.android.multiwindow.MultiWindowManager",
            "com.samsung.android.app.SemMultiWindowManager",
            "com.samsung.android.multiwindow.SemMultiWindowManager",
        )

        /** How long a task list read at drag start is used for the drop. */
        const val CACHE_MS = 5000L

        /** A shell call slower than this is logged with its time. */
        const val SLOW_SHELL_MS = 150L
    }

    private fun clip(s: String, n: Int): String {
        val one = s.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        return if (one.length <= n) one else one.substring(0, n) + "…"
    }
}
