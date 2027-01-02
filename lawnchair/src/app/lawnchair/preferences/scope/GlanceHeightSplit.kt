/*
 * Copyright (C) 2027 dawnofwar911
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
 * Origami (Alex, 1 Jan 2027): the built-in At a Glance height (Glance & Feed › Glance size ›
 * Height, `glance_height_rows`) is kept per screen, like the backdrop ([GlancePlateSplit]). Pure
 * Kotlin, unit tested (GlanceHeightSplitTest). docs/PER_SCREEN_SETTINGS.md "Glance height per screen".
 *
 * - With "Same settings on both screens" on, one value for both screens, as before.
 * - Off, the cover reads `glance_height_rows`, the inner screen `glance_height_rows__inner`.
 *
 * A one-time step (GlanceHeightSplitMigration) writes a backup ([BACKUP_NOTE]) and then copies the
 * one value both screens read until now to the inner screen's copy ([plan]), so nothing moves on
 * either screen; until then the key still reads shared ([SettingScopes.heightSplitPending]).
 *
 * Which height a home layout keeps free is [layoutRows].
 */
object GlanceHeightSplit {

    const val KEY = "glance_height_rows"

    /** Launcher SharedPreferences: [DONE] once the inner copy is seeded. */
    const val KEY_DONE = "fold_glance_height_split_migrated"

    const val DONE = 1

    /** The note of the backup written first (Restore settings with it seeds both screens again). */
    const val BACKUP_NOTE = "before Glance height per screen"

    @JvmField
    val KEYS: Set<String> = setOf(KEY)

    /**
     * The DataStore edit that gives the inner screen the height both screens read until now
     * ([values]: the DataStore, both screens' keys). Unset stays the default on both (a stale
     * inner copy is removed). Running it again changes nothing.
     */
    @JvmStatic
    fun plan(values: Map<String, Any?>): PerScreenTrim.StoreEdit = GlancePlateSplit.seedInner(KEYS, values)

    @JvmStatic
    fun isSplitBackup(note: String?): Boolean = note == BACKUP_NOTE

    /**
     * The Glance height a home layout keeps free at the top (before the grid's own limit), from
     * each screen's height ([cover] / [inner]):
     *
     * - Separate home screens ("Same home screen on both screens" off): each layout is only shown
     *   on its own screen, so the cover layout keeps the cover's height and the inner layout the
     *   inner screen's.
     * - One home screen for both: the same items are shown on both screens, so the layout keeps
     *   the larger of the two free. Each screen still draws its Glance at its own height; the one
     *   with the smaller Glance has the difference as empty rows under it. Nothing can then sit
     *   under the Glance on either screen, and folding never moves an item (positions are shared,
     *   so "per-screen rows" would need different positions per screen, which one layout can't hold).
     */
    @JvmStatic
    fun layoutRows(separateLayouts: Boolean, innerLayout: Boolean, cover: Int, inner: Int): Int = when {
        !separateLayouts -> maxOf(cover, inner)
        innerLayout -> inner
        else -> cover
    }

    /** The stored key a screen's height is read from and written to. */
    @JvmStatic
    fun storedKey(innerScreen: Boolean, separateSettings: Boolean): String =
        if (innerScreen && separateSettings && SettingScopes.isPerScreen(KEY)) KEY + SettingScopes.INNER_SUFFIX else KEY

    /** A screen's stored height in [values] (the DataStore), [default] when unset. */
    @JvmStatic
    fun storedRows(values: Map<String, Any?>, innerScreen: Boolean, separateSettings: Boolean, default: Int = 1): Int =
        (values[storedKey(innerScreen, separateSettings)] as? Int) ?: default

    /** Each screen's Glance height setting. */
    data class Heights(val cover: Int, val inner: Int)

    /** A layout's snapshot: each screen's heights before and after the resize it records. */
    data class Resize(val before: Heights, val after: Heights)

    /**
     * Undo of the last resize: the height to put back on each screen, or null to leave it, from
     * the snapshots the resize left ([cover]: the cover's or the one shared layout's, [inner]: the
     * inner layout's). Only a screen whose height that resize changed goes back (the cover's from
     * the cover snapshot first, the inner screen's from the inner snapshot first), so undoing one
     * screen's resize never touches the other screen, even after the other screen changed since.
     * A snapshot from before heights were per screen holds one height for both.
     */
    @JvmStatic
    fun undoHeights(cover: Resize?, inner: Resize?): Pair<Int?, Int?> {
        val c = listOfNotNull(cover, inner).firstOrNull { it.before.cover != it.after.cover }?.before?.cover
        val i = listOfNotNull(inner, cover).firstOrNull { it.before.inner != it.after.inner }?.before?.inner
        return c to i
    }

    /** The screens the resize in [cover] / [inner] changed ([Changed.NONE]: only the width). */
    @JvmStatic
    fun changedBy(cover: Resize?, inner: Resize?): Changed {
        val all = listOfNotNull(cover, inner)
        val c = all.any { it.before.cover != it.after.cover }
        val i = all.any { it.before.inner != it.after.inner }
        return when {
            c && i -> Changed.BOTH
            c -> Changed.COVER
            i -> Changed.INNER
            else -> Changed.NONE
        }
    }

    /**
     * Whether a layout's kept snapshot belongs to the same resize as one being recorded now
     * ([resize]: the load that reflowed): a resize of one screen after another only undoes itself.
     * A snapshot without a mark (older builds) never does.
     */
    @JvmStatic
    fun sameResize(kept: Long, resize: Long): Boolean = kept > 0L && kept == resize

    /** The screens whose height a resize changed (for Undo and its wording). */
    enum class Changed { NONE, COVER, INNER, BOTH }

    @JvmStatic
    fun changed(beforeCover: Int, beforeInner: Int, afterCover: Int, afterInner: Int): Changed {
        val c = beforeCover != afterCover
        val i = beforeInner != afterInner
        return when {
            c && i -> Changed.BOTH
            c -> Changed.COVER
            i -> Changed.INNER
            else -> Changed.NONE
        }
    }
}
