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

/**
 * Opens an app beside the one on screen (split view) or in a pop-up window, trying each way of
 * [DockSplitPlan] in turn and checking the window list after each (§6.2: "did it split?").
 *
 * Build 281: a plain FLAG_ACTIVITY_LAUNCH_ADJACENT from the service opened Hark full screen
 * ("split check: 1 app windows 600 ms after the launch"). The adjacent flag needs a split root to
 * launch into; from a service there is no source activity, and an app that already has a task in
 * the background is just brought to the front in the mode it had. So:
 * 1. With Shizuku (Alex has it for live wallpaper glass): WMShell's own `splitscreen
 *    moveToSideStage <task> <side>`, run as the shell user. The app's task goes into the side
 *    stage and the app on screen becomes the other half. An app with no task yet is opened
 *    first, then the app that was on screen is moved to the other side.
 * 2. LAUNCH_ADJACENT | NEW_TASK | MULTIPLE_TASK (a new task, so it isn't the old full-screen one).
 * 3. No split: a pop-up window, through Shizuku (am start --windowingMode 5) or ActivityOptions
 *    launch bounds with the hidden windowing mode set by reflection, so both apps are on screen.
 * Every step and its result go to the log under OrigamiDock.
 */
class DockSplitter(private val host: Host) {

    interface Host {
        /** Window types and bounds only (C5), or empty when the window list is off. */
        fun windowBoxes(): List<DockWindowBox>
        fun screenWidth(): Int
        fun screenHeight(): Int
        fun frontPackage(): String?
        fun startActivityFromService(intent: Intent, options: Bundle?)
        fun launchNormally(app: DockApp)
        fun log(message: String)
        fun toast(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "OrigamiDockSplit") }

    /** WMShell's help, read once: whether its split command is there (null = not asked yet). */
    @Volatile
    private var wmShellSplit: Boolean? = null
    private var generation = 0

    /** Opens [app] on [side] of [onScreen] (the app in front when the drop or tap happened). */
    fun split(app: DockApp, side: DockSplitSide, onScreen: String?) {
        val methods = DockSplitPlan.forSplit(DockShell.available(), popupFallback = true)
        host.log(
            "split: ${app.pkg} to the ${side.name.lowercase()} of ${onScreen ?: "?"}; ${DockShell.state()}; " +
                "will try ${methods.joinToString(" → ") { it.name.lowercase() }}",
        )
        attemptAt(app, side, onScreen, methods, 0, Attempt(SystemClock.uptimeMillis(), ++generation))
    }

    /** Opens [app] in a pop-up window (menu "Open in pop-up view", drop on the pop-up target). */
    fun popup(app: DockApp) {
        val methods = DockSplitPlan.forPopup(DockShell.available())
        host.log("pop-up: ${app.pkg}; ${DockShell.state()}; will try ${methods.joinToString(" → ") { it.name.lowercase() }}")
        attemptAt(app, null, host.frontPackage(), methods, 0, Attempt(SystemClock.uptimeMillis(), ++generation))
    }

    private class Attempt(val startedAt: Long, val generation: Int) {
        /** The app was already opened full screen by an earlier step (an adjacent launch would duplicate it). */
        var openedFullScreen = false
    }

    private fun attemptAt(app: DockApp, side: DockSplitSide?, onScreen: String?, methods: List<DockSplitMethod>, index: Int, attempt: Attempt) {
        if (attempt.generation != generation) return
        if (index >= methods.size) {
            host.log("${if (side != null) "split" else "pop-up"}: ${app.pkg}: nothing worked after ${SystemClock.uptimeMillis() - attempt.startedAt} ms")
            host.toast(
                if (side != null) {
                    "${app.label} couldn't open in split view here"
                } else {
                    "${app.label} couldn't open in a pop-up window"
                },
            )
            return
        }
        val method = methods[index]
        val next = { attemptAt(app, side, onScreen, methods, index + 1, attempt) }
        host.log("${if (side != null) "split" else "pop-up"} try ${index + 1}/${methods.size}: ${method.log}")
        when (method) {
            DockSplitMethod.SHELL_SPLIT -> worker.execute { shellSplit(app, side ?: DockSplitSide.RIGHT, onScreen, attempt, next) }
            DockSplitMethod.ADJACENT -> {
                if (attempt.openedFullScreen) {
                    host.log("split: skip launch adjacent: ${app.pkg} is already open full screen from the step before")
                    next()
                } else {
                    adjacent(app, side ?: DockSplitSide.RIGHT, attempt, next)
                }
            }
            DockSplitMethod.SHELL_POPUP -> worker.execute { shellPopup(app, side, attempt, next) }
            DockSplitMethod.OPTIONS_POPUP -> optionsPopup(app, side, attempt, next)
        }
    }

    // ---- 1. WMShell through Shizuku ----

    private fun shellSplit(app: DockApp, side: DockSplitSide, onScreen: String?, attempt: Attempt, next: () -> Unit) {
        val fail: (String) -> Unit = { why ->
            host.log("split (Shizuku): $why")
            main.post { next() }
        }
        if (wmShellSplit == null) {
            val (code, help) = DockShell.exec(DockShellCommands.wmShellHelp(), 4000)
            val ok = DockShellCommands.supportsMoveToSideStage(help)
            host.log("split (Shizuku): WMShell help exit=$code, ${help.length} chars, moveToSideStage ${if (ok) "listed" else "not listed"}: ${clip(help, 400)}")
            if (code == -1 && help.startsWith("dock shell not connected")) return fail(help)
            wmShellSplit = ok
        }
        if (wmShellSplit != true) return fail("WMShell on this phone has no splitscreen moveToSideStage command")
        val tasks = readTasks()
        host.log("split (Shizuku): ${tasks.size} tasks: ${tasks.take(8).joinToString { "${it.id} ${it.pkg}${if (it.visible == true) " (visible)" else ""}" }}")
        val target = DockTaskList.taskOf(tasks, app.pkg)
        val current = onScreen?.let { DockTaskList.taskOf(tasks, it) }
        if (target != null && target.visible != true) {
            // The app has a task in the background: it goes into the side stage, the app on screen
            // (the top task) becomes the main stage
            val (code, out) = DockShell.exec(DockShellCommands.moveToSideStage(target.id, side))
            host.log("split (Shizuku): moveToSideStage ${target.id} (${app.pkg}) ${side.wmShellPosition} -> exit=$code ${clip(out, 300)}")
            if (code != 0 || DockShellCommands.moveLooksRefused(out)) return fail("moveToSideStage refused")
            main.post { verify(app, side, attempt, DockSplitMethod.SHELL_SPLIT, 700L, splitWanted = true, next = next) }
            return
        }
        if (current == null) return fail("no task found for the app on screen (${onScreen ?: "?"}), can't pair with it")
        // No task of its own yet (or it's the visible one): open it, then put the app that was on
        // screen into the side stage on the other side
        main.post { host.launchNormally(app) }
        attempt.openedFullScreen = true
        val until = SystemClock.uptimeMillis() + 2000
        while (SystemClock.uptimeMillis() < until && host.frontPackage() != app.pkg) SystemClock.sleep(80)
        if (host.frontPackage() != app.pkg) return fail("${app.pkg} didn't come to the front within 2 s")
        SystemClock.sleep(250)
        val (code, out) = DockShell.exec(DockShellCommands.moveToSideStage(current.id, side.opposite))
        host.log("split (Shizuku): opened ${app.pkg}, moveToSideStage ${current.id} (${current.pkg}) ${side.opposite.wmShellPosition} -> exit=$code ${clip(out, 300)}")
        if (code != 0 || DockShellCommands.moveLooksRefused(out)) return fail("moveToSideStage refused")
        main.post { verify(app, side, attempt, DockSplitMethod.SHELL_SPLIT, 700L, splitWanted = true, next = next) }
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

    // ---- 2. LAUNCH_ADJACENT ----

    private fun adjacent(app: DockApp, side: DockSplitSide, attempt: Attempt, next: () -> Unit) {
        if (app.user != Process.myUserHandle()) {
            host.log("split: launch adjacent skipped: ${app.pkg} is in another profile")
            next()
            return
        }
        val intent = launchIntent(app).addFlags(DockSplitPlan.ADJACENT_FLAGS)
        try {
            host.startActivityFromService(intent, null)
            host.log("split: ${app.pkg} started with flags 0x${Integer.toHexString(intent.flags)}")
        } catch (t: Throwable) {
            host.log("split: launch adjacent refused (${t.javaClass.simpleName}: ${t.message})")
            next()
            return
        }
        main.postDelayed({
            if (attempt.generation != generation) return@postDelayed
            val result = DockSplitCheck.result(host.windowBoxes(), host.screenWidth(), host.screenHeight())
            if (result == DockWindowsResult.SPLIT && side == DockSplitSide.LEFT && DockShell.available()) {
                // Adjacent opens on the right on One UI: swap the halves through WMShell
                worker.execute {
                    val (code, out) = DockShell.exec(DockShellCommands.setSideStagePosition(DockSplitSide.LEFT))
                    host.log("split: left wanted, setSideStagePosition 0 -> exit=$code ${clip(out, 200)}")
                }
            }
            if (result != DockWindowsResult.SPLIT && result != DockWindowsResult.UNKNOWN) attempt.openedFullScreen = true
            verify(app, side, attempt, DockSplitMethod.ADJACENT, 0L, splitWanted = true, next = next)
        }, 800L)
    }

    // ---- 3. Pop-up ----

    private fun shellPopup(app: DockApp, side: DockSplitSide?, attempt: Attempt, next: () -> Unit) {
        val flat = app.component.flattenToString()
        val (code, out) = DockShell.exec(DockShellCommands.startPopup(flat, app.user.hashCode()), 5000)
        host.log("pop-up (Shizuku): am start --windowingMode 5 $flat -> exit=$code ${clip(out, 300)}")
        if (code != 0 || out.contains("Error", ignoreCase = true) || out.contains("Exception")) {
            main.post { next() }
            return
        }
        main.post { verify(app, side, attempt, DockSplitMethod.SHELL_POPUP, 800L, splitWanted = false, next = next) }
    }

    private fun optionsPopup(app: DockApp, side: DockSplitSide?, attempt: Attempt, next: () -> Unit) {
        if (app.user != Process.myUserHandle()) {
            host.log("pop-up: ActivityOptions skipped: ${app.pkg} is in another profile")
            next()
            return
        }
        val b = DockSplitPlan.popupBounds(host.screenWidth(), host.screenHeight(), side)
        val options = ActivityOptions.makeBasic().setLaunchBounds(Rect(b.left, b.top, b.right, b.bottom))
        val mode = try {
            ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType).invoke(options, 5)
            "windowing mode 5 set"
        } catch (t: Throwable) {
            "setLaunchWindowingMode unavailable (${t.javaClass.simpleName}), bounds only"
        }
        val intent = launchIntent(app).addFlags(DockSplitPlan.FLAG_NEW_TASK or DockSplitPlan.FLAG_MULTIPLE_TASK)
        try {
            host.startActivityFromService(intent, options.toBundle())
            host.log("pop-up: ${app.pkg} started with launch bounds [${b.left},${b.top}][${b.right},${b.bottom}], $mode")
        } catch (t: Throwable) {
            host.log("pop-up: ActivityOptions launch refused (${t.javaClass.simpleName}: ${t.message})")
            next()
            return
        }
        attempt.openedFullScreen = true
        verify(app, side, attempt, DockSplitMethod.OPTIONS_POPUP, 800L, splitWanted = false, next = next)
    }

    // ---- check ----

    private fun verify(app: DockApp, side: DockSplitSide?, attempt: Attempt, method: DockSplitMethod, delayMs: Long, splitWanted: Boolean, next: () -> Unit) {
        main.postDelayed({
            if (attempt.generation != generation) return@postDelayed
            val boxes = host.windowBoxes()
            val result = DockSplitCheck.result(boxes, host.screenWidth(), host.screenHeight())
            val ms = SystemClock.uptimeMillis() - attempt.startedAt
            host.log("${if (splitWanted) "split" else "pop-up"} check (${method.name.lowercase()}): $result, ${DockSplitCheck.describe(boxes)}, $ms ms after the request")
            val ok = when (result) {
                DockWindowsResult.SPLIT -> true
                DockWindowsResult.POPUP -> true
                DockWindowsResult.UNKNOWN -> true // window list off: can't tell, don't stack more launches
                DockWindowsResult.FULL_SCREEN -> false
            }
            if (ok) {
                val what = when (result) {
                    DockWindowsResult.SPLIT -> "split view"
                    DockWindowsResult.POPUP -> "a pop-up window"
                    else -> "unchecked (window list off)"
                }
                host.log("${app.pkg}: opened in $what by ${method.name.lowercase()}${if (side != null) " (asked: ${side.name.lowercase()})" else ""}")
                if (splitWanted && result == DockWindowsResult.POPUP) host.toast("Split view didn't open here, so ${app.label} opened in a pop-up window")
            } else {
                next()
            }
        }, delayMs)
    }

    private fun launchIntent(app: DockApp): Intent =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)

    private fun clip(s: String, n: Int): String {
        val one = s.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        return if (one.length <= n) one else one.substring(0, n) + "…"
    }
}
