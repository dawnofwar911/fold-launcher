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

package app.lawnchair.layouts

/**
 * Origami: which home items a bind shows, and the per-layout item sets kept ready so a fold binds
 * the other screen's layout from memory without sorting through the whole model on the main
 * thread (separate-layouts plan v2, M2 "bind per layout" and "Fold speed"; pure,
 * SeparateLayoutsBindTest).
 *
 * Rules:
 * - Separate off: every item is shown, as Launcher3 does (nothing filtered, nothing cached).
 * - Separate on: a bind shows only the items of the shown screen's layout. Folder and stack
 *   contents live in their folder's table, so they carry the same layout and go with it.
 * - UI callbacks from background tasks (items added, updated) reach only items of the shown
 *   layout; the hidden layout picks its changes up on its next bind from memory.
 * - A prepared set is used only while the model is exactly as it was when the set was made
 *   (same load [Key.version], same [Key.modification] count): any add, remove or update since
 *   makes it stale and the bind builds the set again (correct, only not preloaded).
 */
object LayoutBindSet {

    /** Whether an item of [itemLayout] is bound on a screen showing [shownLayout]. */
    @JvmStatic
    fun shows(separateOn: Boolean, shownLayout: Int, itemLayout: Int): Boolean =
        !separateOn || itemLayout == shownLayout

    /** The items of [items] a screen showing [shownLayout] binds (all of them while off). */
    @JvmStatic
    fun <T> select(items: Iterable<T>, separateOn: Boolean, shownLayout: Int, layoutOf: (T) -> Int): List<T> =
        if (!separateOn) items.toList() else items.filter { layoutOf(it) == shownLayout }

    /** The model state a prepared set was made from. */
    data class Key(val version: Int, val modification: Int, val layout: Int)

    /** A prepared set of one layout's items, and how long it took to make. */
    class Prepared<T>(val key: Key, val items: T, val tookMs: Long)

    /**
     * Keeps at most one prepared set per layout. Thread-safe: sets are made on the model thread
     * (after a bind, for the layout not shown) and read on the main thread by the fold's bind.
     */
    class Cache<T> {
        private val byLayout = HashMap<Int, Prepared<T>>()

        @Synchronized
        fun put(prepared: Prepared<T>) {
            byLayout[prepared.key.layout] = prepared
        }

        /** The set for [key]'s layout if it was made from exactly this model state, else null. */
        @Synchronized
        fun get(key: Key): Prepared<T>? = byLayout[key.layout]?.takeIf { it.key == key }

        /** Whether a fresh set for [key] is already there (nothing to prepare). */
        @Synchronized
        fun has(key: Key): Boolean = get(key) != null

        @Synchronized
        fun clear() = byLayout.clear()
    }

    /** What a bind used, for the "fold timing:" line. */
    @JvmStatic
    fun planNote(layout: Int, preloaded: Boolean, shown: Int, total: Int, tookMs: Long): String =
        HomeLayouts.name(layout) + " layout " + (if (preloaded) "preloaded" else "built $tookMs ms") +
            " ($shown of $total items)"

    /** The other layout: the one the next fold shows. */
    @JvmStatic
    fun otherLayout(layout: Int): Int = if (layout == HomeLayouts.INNER) HomeLayouts.COVER else HomeLayouts.INNER
}
