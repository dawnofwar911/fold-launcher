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

/**
 * Build 316 (Alex, 31 Dec 2026 04:28, "Can we remove that flash?"): an app with no task of its
 * own, dropped on a half, opened full screen for ~1.4 s before WMShell's moveToSideStage put the
 * app that was on screen beside it. WMShell on One UI has no "launch into split" command (help:
 * moveToSideStage, setSideStagePosition, switchSplitPosition, exitSplitScreen), so the ways, in
 * the order tried:
 *
 * 1. [DockNoTaskWay.BEHIND]: start the app behind the one on screen (public
 *    ActivityOptions.makeTaskLaunchBehind with FLAG_ACTIVITY_NEW_DOCUMENT; AOSP ignores it for
 *    singleTask / singleInstance apps), wait until its new task is listed and not visible, then
 *    moveToSideStage that task: the same call as for an app that already has a task (build 307:
 *    split with no flash).
 * 2. [DockNoTaskWay.FRONT]: open it full screen, then move the app that was on screen (build 313).
 *
 * Over both, Origami Dock › Cover the split switch ([DockSplitCover]) draws the split preview
 * (both apps' icons on their halves) above everything from before the launch until the split is
 * on screen, so a full-screen frame is never seen even when One UI brings the app to the front.
 * Pure rules for OrigamiDockNoFlashTest.
 */
enum class DockNoTaskWay(val log: String) {
    BEHIND("launch behind (makeTaskLaunchBehind + NEW_DOCUMENT), then moveToSideStage of its new task"),
    FRONT("open full screen, then moveToSideStage of the app that was on screen"),
}

object DockNoTask {
    /** Intent.FLAG_ACTIVITY_NEW_DOCUMENT: launch behind is honoured only with it (ActivityStarter). */
    const val FLAG_NEW_DOCUMENT = 0x00080000
    const val BEHIND_FLAGS = DockSplitPlan.FLAG_NEW_TASK or FLAG_NEW_DOCUMENT

    /** How long the launched-behind task has to be listed and not visible. */
    const val BEHIND_WAIT_MS = 2500L
    /** Build 390: 160 ms between polls (each poll's list read takes ~110–130 ms on its own). */
    const val BEHIND_POLL_MS = 40L

    /** A `cmd -l` service name worth logging for the launch probe (multi-window, split, Samsung's window services). */
    fun interestingService(name: String): Boolean {
        val n = name.lowercase()
        return n.isNotEmpty() && (n.contains("multiwindow") || n.contains("multi_window") || n.contains("split") || n.contains("dexwindow") || n == "activity_task")
    }

    /** ActivityOptions.makeTaskLaunchBehind exists (public since API 21; a stripped ROM could lack it). */
    fun behindApiPresent(): Boolean = runCatching { android.app.ActivityOptions::class.java.getMethod("makeTaskLaunchBehind") }.isSuccess

    /**
     * The ways for an app with no task, in the order tried. From one full-screen app (build 386):
     * straight to [DockNoTaskWay.FRONT] under the cover; launch behind cost 2.5 s there in build
     * 385 and never moved anything. From a split ([fromSplit]): [DockNoTaskWay.BEHIND] when it
     * hasn't failed on this phone ([behindAllowed], [Memory]); else nothing (front would make One UI
     * close the split, and moving an app off a split One UI just closed restarted SystemUI).
     */
    fun plan(fromSplit: Boolean, behindAllowed: Boolean): List<DockNoTaskWay> = when {
        !fromSplit -> listOf(DockNoTaskWay.FRONT)
        behindAllowed -> listOf(DockNoTaskWay.BEHIND)
        else -> emptyList()
    }

    /** What a reading after the launch behind says. */
    sealed interface Behind {
        /** Not yet: why (for the log, once per change). */
        data class Wait(val why: String) : Behind

        /** Its task is listed and not visible, the app on screen is the one visible task, the screen one full-screen app. */
        data class Ready(val task: DockTask) : Behind

        /** One UI brought it to the front anyway (the app is the visible task, the one on screen isn't). */
        data class CameToFront(val task: DockTask) : Behind
    }

    /**
     * After the launch behind of [target] beside [current] (the task on screen): ready to move,
     * came to the front, or wait. [screen] is the window list's reading; with the window list off
     * (UNKNOWN) the task list alone decides, as for an app that already has a task.
     */
    fun afterBehind(tasks: List<DockTask>, target: String, current: DockTask, screen: DockWindowsResult): Behind {
        val mine = tasks.filter { it.pkg == target }
        if (mine.isEmpty()) return Behind.Wait(if (tasks.isEmpty()) "task list empty" else "no task for $target yet")
        val visible = tasks.filter { it.visible == true }
        val mineVisible = mine.firstOrNull { it.visible == true }
        if (mineVisible != null && visible.none { it.id == current.id }) return Behind.CameToFront(mineVisible)
        if (mineVisible != null) return Behind.Wait("$target task ${mineVisible.id} still visible behind ${current.pkg}")
        if (tasks.none { it.id == current.id }) return Behind.Wait("the task of ${current.pkg} (${current.id}) isn't listed")
        if (visible.size != 1 || visible[0].id != current.id) {
            return Behind.Wait("visible tasks ${visible.joinToString { "${it.id} ${it.pkg}" }.ifEmpty { "none" }}, not ${current.pkg} alone")
        }
        if (screen != DockWindowsResult.FULL_SCREEN && screen != DockWindowsResult.UNKNOWN) return Behind.Wait("the screen reads $screen")
        return Behind.Ready(mine.first())
    }

    /**
     * What the launch behind did, this session and on this phone. Build 385 refused it for the
     * whole session after one time-out per app, and after three for every app; but all four
     * time-outs there were apps whose task was below the cut task list, so they say nothing about
     * launch behind itself. Now: a refusal is for that one drop only; only attempts whose task list
     * was whole ([clean]) count against the phone, kept per system build ([Store]); after
     * [GIVE_UP] of those with no move ever, the phone skips it (until a system update).
     */
    class Memory(private var store: Store? = null) {
        /** Where the phone's counts live (SharedPreferences, keyed by the system build). */
        interface Store {
            /** moved, failed. */
            fun load(): Pair<Int, Int>
            fun save(moved: Int, failed: Int)
        }

        var moved = 0
            private set
        var cameToFront = 0
            private set
        var timedOut = 0
            private set
        var phoneMoved = 0
            private set
        var phoneFailed = 0
            private set

        init {
            store?.let { attach(it) }
        }

        @Synchronized
        fun attach(s: Store) {
            store = s
            val (m, f) = runCatching { s.load() }.getOrDefault(0 to 0)
            phoneMoved = m
            phoneFailed = f
        }

        @Synchronized
        fun behindAllowed(): Boolean = !(phoneMoved == 0 && phoneFailed >= GIVE_UP)

        @Synchronized
        fun recordMoved() {
            moved++
            phoneMoved++
            save()
        }

        @Synchronized
        fun recordCameToFront(clean: Boolean) {
            cameToFront++
            if (clean) {
                phoneFailed++
                save()
            }
        }

        @Synchronized
        fun recordTimedOut(clean: Boolean) {
            timedOut++
            if (clean) {
                phoneFailed++
                save()
            }
        }

        private fun save() {
            runCatching { store?.save(phoneMoved, phoneFailed) }
        }

        @Synchronized
        fun summary(): String =
            "launch behind this session: moved $moved, came to the front $cameToFront, timed out $timedOut; " +
                "on this phone: moved $phoneMoved, failed $phoneFailed" +
                (if (!behindAllowed()) " (off on this phone: never worked; tried again after a system update)" else "")

        companion object {
            const val GIVE_UP = 2
        }
    }

    /** [Memory.Store] in Origami's prefs, one entry per system build (Build.FINGERPRINT). */
    class PrefsStore(context: android.content.Context) : Memory.Store {
        private val sp = context.getSharedPreferences("origami_dock_device", android.content.Context.MODE_PRIVATE)
        private val key = "launch_behind_" + Integer.toHexString((android.os.Build.FINGERPRINT ?: "").hashCode())

        override fun load(): Pair<Int, Int> {
            val p = sp.getString(key, null)?.split(',') ?: return 0 to 0
            return (p.getOrNull(0)?.toIntOrNull() ?: 0) to (p.getOrNull(1)?.toIntOrNull() ?: 0)
        }

        override fun save(moved: Int, failed: Int) {
            sp.edit().putString(key, "$moved,$failed").apply()
        }
    }
}

/** When the split cover lifts ([DockSplitCover]): pure rules. */
object DockCoverRules {
    /** The cover never stays longer than this, whatever happens (a missed finish, a stuck watch). */
    const val MAX_MS = 8000L

    /** How long it waits once the split is read, so both halves have drawn before it fades. */
    const val LIFT_DELAY_MS = 140L
    const val FADE_IN_MS = 90L
    const val FADE_OUT_MS = 170L

    /** The split divider's gap on the Fold's inner screen (build 313 window bounds), px. */
    const val GAP_PX = 16

    /** How long the worker waits for the cover's first frame before launching anyway. */
    const val SHOWN_WAIT_MS = 400L

    /** A watch reading that lifts the cover: the split (or a pop-up) is on screen. */
    fun liftsOn(result: DockWindowsResult): Boolean = result == DockWindowsResult.SPLIT || result == DockWindowsResult.POPUP

    /** The two halves of the preview, left | right with the divider's gap in the middle (build 313: [0,0][1120,2504] + [1136,0][2256,2504]). */
    fun halves(screenW: Int, screenH: Int, gapPx: Int): Pair<DockRect, DockRect> {
        val g = gapPx.coerceIn(0, screenW / 4)
        val leftEnd = (screenW - g) / 2
        return DockRect(0, 0, leftEnd, screenH) to DockRect(leftEnd + g, 0, screenW, screenH)
    }
}
