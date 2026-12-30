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
 * Every step, every reading that changed, and the result go to the log under OrigamiDock.
 */
class DockSplitter(private val host: Host) {

    interface Host {
        /** Window types and bounds only (C5), or empty when the window list is off. Main thread. */
        fun windowBoxes(): List<DockWindowBox>
        fun screenWidth(): Int
        fun screenHeight(): Int
        fun frontPackage(): String?
        fun startActivityFromService(intent: Intent, options: Bundle?)
        fun launchNormally(app: DockApp)

        /** The launcher intent of [pkg] (main profile), for the app the dock opened beside. */
        fun launchIntentFor(pkg: String): Intent?

        /** Developer options › Split through WMShell (Shizuku) is on and Shizuku is ready. */
        fun shellSplitAllowed(): Boolean

        /** The system lists the accessibility "toggle split screen" action (getSystemActions()). */
        fun toggleSplitListed(): Boolean

        /** performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN). */
        fun performToggleSplit(): Boolean
        fun popupAvailable(): Boolean
        fun log(message: String)
        fun toast(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "OrigamiDockSplit") }

    /** WMShell's help, read once per process: whether its split command is there (null = not asked). */
    @Volatile
    private var wmShellSplit: Boolean? = null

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
    }

    /** Opens [app] on [side] of [onScreen] (the app in front when the drop or tap happened). */
    fun split(app: DockApp, side: DockSplitSide, onScreen: String?) {
        cancel("a new request")
        val methods = DockSplitPlan.forSplit(host.shellSplitAllowed(), host.toggleSplitListed())
        val r = Request(app, side, onScreen, methods, ++generation)
        active = r
        val (now, boxes) = read()
        host.log(
            "split: ${app.pkg} to the ${side.name.lowercase()} of ${onScreen ?: "?"}; screen now $now (${DockSplitCheck.describe(boxes)}); " +
                "${DockShell.state()}, WMShell way ${if (host.shellSplitAllowed()) "on (developer option)" else "off"}, " +
                "toggle split ${if (host.toggleSplitListed()) "listed" else "not listed"}; will try ${methods.joinToString(" → ") { it.name.lowercase() }}",
        )
        runAt(r, 0)
    }

    /** Opens [app] in a pop-up window (menu "Open in pop-up view", drop on the pop-up target). */
    fun popup(app: DockApp) {
        cancel("a new request")
        val methods = DockSplitPlan.forPopup(DockShell.available())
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
    }

    /** The app in front changed: another app or Origami's home cancels the request. */
    fun onFrontChanged(pkg: String?, isApp: Boolean, isHome: Boolean) {
        val r = active ?: return
        if (DockSplitSequence.movedOn(pkg, isApp, isHome && !r.homeAllowed, r.app.pkg, r.onScreen)) cancel("moved on to ${pkg ?: "?"}")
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
        val (stop, skip) = DockSplitSequence.beforeTry(method, index, now)
        if (stop != null) {
            finish(r, stop.outcome, "before try ${index + 1}/${r.methods.size} the screen reads $now (${DockSplitCheck.describe(boxes)})")
            return
        }
        val skipReason = skip ?: if (method == DockSplitMethod.ADJACENT && r.openedFullScreen) "${r.app.pkg} is already open full screen from the step before" else null
        if (skipReason != null) {
            host.log("${r.kind} try ${index + 1}/${r.methods.size}: skip ${method.name.lowercase()}: $skipReason")
            proceed(r, index, DockWindowsResult.FULL_SCREEN, undecided = false)
            return
        }
        host.log("${r.kind} try ${index + 1}/${r.methods.size}: ${method.log}")
        when (method) {
            DockSplitMethod.SHELL_SPLIT -> worker.execute { shellSplit(r, index) }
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
        val watch = DockSplitWatch(watchStart)
        var lastLogged: String? = null
        val tick = object : Runnable {
            override fun run() {
                if (!alive(r)) return
                val (result, boxes) = read()
                val desc = DockSplitCheck.describe(boxes)
                val now = SystemClock.uptimeMillis()
                val sig = "$result $desc"
                if (sig != lastLogged) {
                    lastLogged = sig
                    host.log("${r.kind} watch (${method.name.lowercase()}) +${now - watchStart} ms: $result, $desc")
                }
                when (val v = watch.feed(result, desc, now)) {
                    DockSplitWatch.Verdict.Wait -> main.postDelayed(this, DockSplitWatch.POLL_MS)
                    is DockSplitWatch.Verdict.Done -> {
                        val orientation = DockSplitCheck.orientation(boxes, host.screenWidth(), host.screenHeight())
                        host.log(
                            "${r.kind} check (${method.name.lowercase()}): ${v.result}${if (v.result == DockWindowsResult.SPLIT && orientation != null) " ($orientation)" else ""}, " +
                                "$desc, settled ${v.ms} ms after the try, ${now - r.startedAt} ms after the request",
                        )
                        if (onSettled?.invoke(v.result) == true) return
                        proceed(r, index, v.result, undecided = false)
                    }
                    is DockSplitWatch.Verdict.Undecided -> {
                        host.log("${r.kind} check (${method.name.lowercase()}): still moving after ${v.ms} ms ($desc): trying nothing more")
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
        host.log("${r.kind}: ${r.app.pkg}: ${outcome.name.lowercase()} $detail, $ms ms after the request$sideNote")
        when {
            r.splitWanted && outcome == DockSplitOutcome.NOTHING_WORKED -> host.toast(
                if (host.popupAvailable()) {
                    "${r.app.label} didn't open in split view here. Long-press it for Open in pop-up view"
                } else {
                    "${r.app.label} didn't open in split view here"
                },
            )
            !r.splitWanted && (outcome == DockSplitOutcome.NOTHING_WORKED || outcome == DockSplitOutcome.SPLIT) ->
                host.toast("${r.app.label} couldn't open in a pop-up window")
            else -> Unit
        }
    }

    // ---- WMShell through Shizuku (Developer options only) ----

    private fun shellSplit(r: Request, index: Int) {
        val side = r.side ?: DockSplitSide.RIGHT
        if (wmShellSplit == null) {
            val (code, help) = DockShell.exec(DockShellCommands.wmShellHelp(), 4000)
            val ok = DockShellCommands.supportsMoveToSideStage(help)
            host.log("split (Shizuku): WMShell help exit=$code, ${help.length} chars, moveToSideStage ${if (ok) "listed" else "not listed"}")
            if (code == -1 && help.startsWith("dock shell not connected")) return didNotStart(r, index, help)
            wmShellSplit = ok
        }
        if (wmShellSplit != true) return didNotStart(r, index, "WMShell on this phone has no splitscreen moveToSideStage command")
        val tasks = readTasks()
        host.log("split (Shizuku): ${tasks.size} tasks: ${tasks.take(8).joinToString { "${it.id} ${it.pkg}${if (it.visible == true) " (visible)" else ""}" }}")
        val target = DockTaskList.taskOf(tasks, r.app.pkg)
        val current = r.onScreen?.let { DockTaskList.taskOf(tasks, it) }
        // Never while two tasks are visible: that is the state SystemUI restarted in (build 292)
        if (tasks.count { it.visible == true } > 1) return didNotStart(r, index, "more than one task visible (split already up?)")
        if (!alive(r)) return
        if (target != null && target.visible != true) {
            val (code, out) = DockShell.exec(DockShellCommands.moveToSideStage(target.id, side))
            host.log("split (Shizuku): moveToSideStage ${target.id} (${r.app.pkg}) ${side.wmShellPosition} -> exit=$code ${clip(out, 160)}")
            if (code != 0 || DockShellCommands.moveLooksRefused(out)) return didNotStart(r, index, "moveToSideStage refused")
            main.post { watch(r, index, DockSplitMethod.SHELL_SPLIT) }
            return
        }
        if (current == null) return didNotStart(r, index, "no task found for the app on screen (${r.onScreen ?: "?"})")
        // No task of its own yet: open it, wait until it is the one full-screen app, then put the
        // app that was on screen into the side stage on the other side
        main.post { if (alive(r)) host.launchNormally(r.app) }
        r.openedFullScreen = true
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
        val (code, out) = DockShell.exec(DockShellCommands.moveToSideStage(current.id, side.opposite))
        host.log("split (Shizuku): opened ${r.app.pkg}, moveToSideStage ${current.id} (${current.pkg}) ${side.opposite.wmShellPosition} -> exit=$code ${clip(out, 160)}")
        if (code != 0 || DockShellCommands.moveLooksRefused(out)) return didNotStart(r, index, "moveToSideStage refused")
        main.post { watch(r, index, DockSplitMethod.SHELL_SPLIT) }
    }

    private fun readTasks(): List<DockTask> {
        val (code, out) = DockShell.exec(DockShellCommands.taskList())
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
            host.log("split: ${r.app.pkg} started with flags 0x${Integer.toHexString(intent.flags)}")
        } catch (t: Throwable) {
            return didNotStart(r, index, "launch adjacent refused (${t.javaClass.simpleName}: ${t.message})")
        }
        watch(r, index, DockSplitMethod.ADJACENT) { result ->
            if (result == DockWindowsResult.SPLIT && r.side == DockSplitSide.LEFT && host.shellSplitAllowed()) {
                // Adjacent opens on the right on One UI: swap the halves (developer option only)
                worker.execute {
                    val (code, out) = DockShell.exec(DockShellCommands.setSideStagePosition(DockSplitSide.LEFT))
                    host.log("split: left wanted, setSideStagePosition 0 -> exit=$code ${clip(out, 160)}")
                }
            }
            false
        }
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

    private fun clip(s: String, n: Int): String {
        val one = s.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        return if (one.length <= n) one else one.substring(0, n) + "…"
    }
}
