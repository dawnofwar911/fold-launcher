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

package app.lawnchair.shizuku

/**
 * When Settings shows its one quiet Shizuku line (pure, see ShizukuHintTest). Only where a
 * setting that is on needs Shizuku right now, never as a nag: Glass & blur while live wallpaper
 * capture is on, Origami Dock while the dock is on and Split with Shizuku is on.
 */
object ShizukuHint {

    enum class Kind {
        /** Nothing to say. */
        NONE,

        /** Shizuku isn't running (after a reboot, or its wireless-debugging session closed). */
        NOT_RUNNING,

        /** Shizuku runs but Origami doesn't hold its permission. */
        NO_PERMISSION,
    }

    @JvmStatic
    fun status(running: Boolean, permission: Boolean): Kind = when {
        !running -> Kind.NOT_RUNNING
        !permission -> Kind.NO_PERMISSION
        else -> Kind.NONE
    }

    /** Glass & blur: only while capture is on (off, the page explains capture itself). */
    @JvmStatic
    fun forGlass(captureOn: Boolean, running: Boolean, permission: Boolean): Kind =
        if (captureOn) status(running, permission) else Kind.NONE

    /** Origami Dock: only while the dock runs and splits with Shizuku. */
    @JvmStatic
    fun forDock(dockOn: Boolean, shellSplitOn: Boolean, running: Boolean, permission: Boolean): Kind =
        if (dockOn && shellSplitOn) status(running, permission) else Kind.NONE
}
