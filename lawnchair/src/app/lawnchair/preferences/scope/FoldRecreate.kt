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

package app.lawnchair.preferences.scope

/**
 * Origami: the hidden launcher rebuild on a fold (ScreenScope.recreateHidden), the pure parts.
 * Pure Kotlin, unit tested (FoldRecreateTest).
 *
 * - [DATASTORE_KEYS]: the DataStore settings the launcher only reads when it is created. When one
 *   of them differs between the screens, a fold rebuilds the launcher (hidden). The launcher
 *   SharedPreferences add theirs at run time from their change listener. Only keys that can be
 *   per screen belong here: a shared key never differs between the screens, so listing one does
 *   nothing (the AI review of 31 Dec 2026 found nine such entries; they were removed). Keys moved
 *   to shared by the per-screen trim ([PerScreenTrim.MOVED]) stay, because they read per screen
 *   again until the trim has run and after Restore settings puts the backup from before it back.
 * - [decide]: at most one rebuild per [MIN_INTERVAL_MS]. A fold back inside that window used to be
 *   dropped, leaving the launcher with the other screen's create-only settings until the next
 *   fold; now it is deferred to the end of the window and done then if still needed ([needsCatchUp]).
 */
object FoldRecreate {

    /** At most one hidden rebuild in this long (a bounce, or a fold straight back). */
    const val MIN_INTERVAL_MS = 2000L

    /** Margin after the window before the deferred check runs. */
    const val DEFER_SLACK_MS = 50L

    @JvmField
    val DATASTORE_KEYS: Set<String> = setOf(
        "hotseat_bg_corner_radius", "app_drawer_bg_color", "all_apps_search_bar_background",
        "work_profile_tab_background_color", "work_profile_tab_container_background",
        "all_apps_show_scrollbar", "hide_app_drawer_search_bar",
        "show_suggested_apps_at_drawer_top", "fold_pixel_search", "workspace_text_color",
        "use_drawer_search_icon", "smartspace_max_count", "enable_wallpaper_depth_effect",
        "stroke_color",
    )

    /** What to do with a rebuild asked for at [now]. */
    sealed class Decision {
        /** Rebuild now. */
        object Now : Decision()

        /** A rebuild is already queued (Settings change, migration): it reads the screen in use. */
        object AlreadyQueued : Decision()

        /** Too soon after the last one: check again after [delayMs]. */
        data class Defer(val delayMs: Long) : Decision()
    }

    @JvmStatic
    fun decide(now: Long, lastRecreateAt: Long, reapplyPending: Boolean, intervalMs: Long = MIN_INTERVAL_MS): Decision {
        if (reapplyPending) return Decision.AlreadyQueued
        val since = now - lastRecreateAt
        if (lastRecreateAt <= 0L || since >= intervalMs || since < 0L) return Decision.Now
        return Decision.Defer(intervalMs - since + DEFER_SLACK_MS)
    }

    /**
     * After a deferred rebuild's wait: rebuild when the launcher in front was created for another
     * screen than the one in use ([builtFor] null = unknown, nothing to do) and a create-only
     * setting differs between the screens.
     */
    @JvmStatic
    fun <S> needsCatchUp(builtFor: S?, current: S, createOnlyDiffers: Boolean): Boolean =
        builtFor != null && builtFor != current && createOnlyDiffers
}
