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

package app.lawnchair.smartspace.glance

/**
 * Settings redesign stage E (Alex, 31 Dec, question 2): Glance › Width "Full width" also means
 * "Enhanced Glance may use its wide layouts", so the separate "Wide layouts on the inner screen"
 * switch is gone and `glance_wide_inner` follows `glance_width`: on with Full width, off with
 * Normal. With Move anywhere the Glance is sized with its handles and has no Width, so the stored
 * switch is left as it is. Pure, so it is unit tested (GlanceWideFollowsWidthTest).
 *
 * Written with every width change (PreferenceManager2.glanceWidth's onSet, and the size page's
 * Apply), and once by SettingsRedesignMigration (step 3, backup first).
 */
object GlanceWideFollowsWidth {

    /** `glance_wide_inner`'s default (PreferenceManager2), for a value never stored. */
    const val WIDE_DEFAULT = true

    /**
     * The value `glance_wide_inner` should take for [width] and [placement] (stored strings, null
     * = default), or null when [wide] (null = default) already matches or Move anywhere keeps it.
     */
    fun target(width: String?, placement: String?, wide: Boolean?): Boolean? {
        val where = GlancePlacement.fromString(placement ?: GlancePlacement.PINNED.toString())
        if (where == GlancePlacement.FREE) return null
        val want = (width ?: GlancePlacement.WIDTH_NORMAL) == GlancePlacement.WIDTH_FULL
        return want.takeIf { it != (wide ?: WIDE_DEFAULT) }
    }
}
