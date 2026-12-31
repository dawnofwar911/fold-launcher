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

package app.lawnchair.layouts

/**
 * Origami: who still uses a widget id, across the cover and inner home tables (pure,
 * SeparateLayoutsStorageTest). Separate-layouts plan, "Widgets" and "Risks".
 *
 * A widget copied to the inner layout keeps the cover's `appWidgetId` (linked: one widget, its
 * setup kept, shown on one screen at a time). So an id is in use while any row of either table
 * refers to it, and the widget host may forget it (deleteAppWidgetId, which loses the widget's
 * setup for good) only after the last row is gone. Every check here reduces to Launcher3's own
 * answer when there is no inner table: `inner` is null then, and only `favorites` counts.
 */
object WidgetIdRefs {

    /**
     * Whether the host may delete [appWidgetId] once the row [removingRowId] of [removingTable]
     * is gone: no other row in `favorites` ([coverRows]) or `favorites_inner` ([innerRows], null
     * when that table doesn't exist) refers to it. Rows are (row id, appWidgetId).
     *
     * With no inner table this is Launcher3's behaviour: the id goes with its row (other cover
     * rows aren't consulted, as Launcher3 doesn't).
     */
    @JvmStatic
    fun mayDeleteHostId(
        appWidgetId: Int,
        removingTable: String,
        removingRowId: Int,
        coverRows: List<Pair<Int, Int>>,
        innerRows: List<Pair<Int, Int>>?,
    ): Boolean {
        if (innerRows == null) return true
        fun others(table: String, rows: List<Pair<Int, Int>>) = rows.count { (rowId, wid) ->
            wid == appWidgetId && !(table == removingTable && rowId == removingRowId)
        }
        return others(HomeLayouts.COVER_TABLE, coverRows) + others(HomeLayouts.INNER_TABLE, innerRows) == 0
    }

    /**
     * The widget ids the ghost-widget clean-up (DatabaseHelper.removeGhostWidgets) keeps: those
     * of `favorites` and, when the table exists, `favorites_inner`. Without the inner ids, the
     * next load deletes every inner-only widget (the plan's "ghost clean-up" risk).
     */
    @JvmStatic
    fun validForGhostCleanup(cover: Collection<Int>, inner: Collection<Int>?): Set<Int> =
        if (inner == null) cover.toSet() else cover.toSet() + inner

    /**
     * System restore (RestoreDbTask.restoreAppWidgetIds) remaps each old id to a new one in
     * `favorites` and, before this, deleted the new id when no `favorites` row was remapped and
     * none still had the old id. With the inner table it must also remap there, and keep the
     * new id while either table uses it: deleting it kills an inner-only widget on the next
     * phone restore.
     */
    @JvmStatic
    fun deleteNewIdAfterRestore(
        coverRemapped: Int,
        coverStillHasOld: Boolean,
        innerRemapped: Int?,
        innerStillHasOld: Boolean?,
    ): Boolean {
        val coverUses = coverRemapped > 0 || coverStillHasOld
        if (innerRemapped == null) return !coverUses
        val innerUses = innerRemapped > 0 || innerStillHasOld == true
        return !coverUses && !innerUses
    }
}
