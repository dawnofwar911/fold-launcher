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

import android.util.Log
import android.view.View
import app.lawnchair.preferences.ScreenScope
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.dragndrop.DragLayer
import com.android.launcher3.uioverrides.QuickstepLauncher
import com.android.quickstep.util.ScalingWorkspaceRevealAnim
import com.google.android.libraries.launcherclient.LauncherClient

/**
 * The home guard on a launcher ([HomeGuard] decides; this gathers and puts things back). Main
 * thread, from FoldMotion, [HomeGuard.CHECK_AFTER_MS] after a fold change. Only alpha,
 * visibility, the drag layer's feed shift and Origami's own holds are touched; home items never.
 */
internal object HomeGuardCheck {

    private const val TAG = "FoldHome"

    /** What [launcher] (null: none alive) looks like now. */
    fun snapshot(
        launcher: Launcher?,
        sinceFoldMs: Long,
        screen: String,
        showingHome: Boolean,
        runPlaying: Boolean,
        posedNotPlaying: Boolean,
        homeHiddenForPose: Boolean,
        framesHeld: Boolean,
    ): HomeGuard.Snapshot {
        val decor = runCatching { launcher?.window?.peekDecorView() }.getOrNull()
        val root = runCatching { launcher?.rootView }.getOrNull()
        val drag = runCatching { launcher?.dragLayer }.getOrNull()
        val ws = runCatching { launcher?.workspace }.getOrNull()
        val hs = runCatching { launcher?.hotseat }.getOrNull()
        val atRest = launcher != null && runCatching {
            launcher.isInState(LauncherState.NORMAL) &&
                !launcher.stateManager.isInTransition &&
                AbstractFloatingView.getTopOpenView(launcher) == null
        }.getOrDefault(false)
        return HomeGuard.Snapshot(
            sinceFoldMs = sinceFoldMs,
            screen = screen,
            showingHome = launcher != null && showingHome,
            atRestState = atRest,
            runPlaying = runPlaying,
            decorAlpha = decor?.alpha ?: 1f,
            rootAlpha = root?.alpha ?: 1f,
            rootVisible = root == null || root.visibility == View.VISIBLE,
            dragLayerAlpha = drag?.alpha ?: 1f,
            dragLayerShiftPx = drag?.translationX ?: 0f,
            workspaceAlpha = ws?.alpha ?: 1f,
            workspaceVisible = ws == null || ws.visibility == View.VISIBLE,
            hotseatAlpha = hs?.alpha ?: 1f,
            hotseatVisible = hs == null || hs.visibility == View.VISIBLE,
            overlayProgress = runCatching { ws?.foldOverlayProgress() }.getOrNull() ?: 0f,
            feedWindowAttached = runCatching { LauncherClient.foldIsWindowAttached() }.getOrDefault(false),
            hiddenForRebuild = ScreenScope.isHiddenForRebuild(),
            hiddenForRebuildMs = ScreenScope.hiddenForRebuildMs(),
            homeHiddenForPose = homeHiddenForPose,
            posedNotPlaying = posedNotPlaying,
            framesHeld = framesHeld,
            firstBindPending = launcher != null && runCatching { launcher.foldIsWaitingForFirstBind() }.getOrDefault(false),
        )
    }

    /** Puts back what [fixes] names; what was done, for the log. [releaseHolds] lets go FoldMotion's holds. */
    fun fix(launcher: Launcher?, fixes: Set<HomeGuard.Fix>, releaseHolds: () -> List<String>): List<String> {
        val done = ArrayList<String>()
        for (fix in fixes) {
            runCatching {
                when (fix) {
                    HomeGuard.Fix.REVEAL_REBUILD -> {
                        ScreenScope.reveal("home guard")
                        done += fix.label
                    }
                    HomeGuard.Fix.SHOW_WINDOW -> {
                        launcher?.window?.peekDecorView()?.alpha = 1f
                        done += fix.label
                    }
                    HomeGuard.Fix.SHOW_ROOT -> {
                        launcher?.rootView?.let {
                            it.alpha = 1f
                            it.visibility = View.VISIBLE
                        }
                        done += fix.label
                    }
                    HomeGuard.Fix.RELEASE_HOLDS -> {
                        val let = releaseHolds()
                        done += fix.label + if (let.isEmpty()) "" else " (${let.joinToString(", ")})"
                    }
                    HomeGuard.Fix.RESET_FEED -> {
                        launcher?.workspace?.onOverlayScrollChanged(0f)
                        done += fix.label
                    }
                    HomeGuard.Fix.SHOW_DRAG_LAYER -> {
                        launcher?.dragLayer?.let {
                            it.getAlphaProperty(DragLayer.ALPHA_INDEX_OVERLAY).setValue(1f)
                            it.getAlphaProperty(DragLayer.ALPHA_INDEX_LOADER).setValue(1f)
                            it.translationX = 0f
                        }
                        done += fix.label
                    }
                    HomeGuard.Fix.SHOW_WORKSPACE, HomeGuard.Fix.SHOW_HOTSEAT -> {
                        // Launcher3's own fix for an app-close reveal cut short (alpha 0 left on
                        // the pages and dock), then the home state applied again
                        if (launcher is QuickstepLauncher) {
                            ScalingWorkspaceRevealAnim.ensureHomeContentVisible(launcher)
                        }
                        launcher?.workspace?.let { if (it.alpha < HomeGuard.HIDDEN_ALPHA) it.alpha = 1f }
                        launcher?.hotseat?.let { if (it.alpha < HomeGuard.HIDDEN_ALPHA) it.alpha = 1f }
                        if (fix.label !in done) done += fix.label
                    }
                    HomeGuard.Fix.BIND_FROM_MEMORY -> {
                        launcher?.model?.rebindForDeviceProfileChange("home guard: first bind missing")
                        done += fix.label
                    }
                }
            }.onFailure { Log.w(TAG, "home guard: ${fix.label} failed", it) }
        }
        return done
    }
}
