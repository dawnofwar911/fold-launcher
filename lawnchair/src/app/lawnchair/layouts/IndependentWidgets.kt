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
 * Origami: the widgets of "Copy cover home to inner screen" (separate layouts, 1 Jan 16:15): each
 * copied widget gets its own widget id, so the inner screen's copy is its own widget from the
 * start and nothing is linked to the cover. Pure, IndependentWidgetsTest / LayoutCopyTest.
 *
 * - A new id bound silently (Android allows it once Origami may create widgets): ready, or
 *   "Tap to set up" when the widget has its own set-up screen (never a chain of set-up screens).
 * - Not allowed yet: the row keeps the new id as "Tap to set up", and the copy asks Android's bind
 *   prompt **once** ([promptFor], the first such widget). Allowed there (with "always allow"), the
 *   rest are bound silently ([retryAfterPrompt]); declined, they stay "Tap to set up".
 * - No id (the host refused): the loader allocates one on the next load, as after a restore.
 */
object IndependentWidgets {

    // LauncherAppWidgetInfo restore flags (mirrored, so this stays pure)
    const val RESTORE_COMPLETED = 0
    const val FLAG_ID_NOT_VALID = 1
    const val FLAG_UI_NOT_READY = 4
    const val FLAG_ID_ALLOCATED = 16

    /** What happened to one copied widget. [rowId] is the inner row; [appWidgetId] <= 0: none. */
    data class Outcome(
        val rowId: Int,
        val appWidgetId: Int,
        val provider: String,
        val bound: Boolean,
        val needsConfigure: Boolean,
    ) {
        /** Waits on Android's bind permission (shown as "Tap to set up"). */
        val waitsOnPermission: Boolean get() = appWidgetId > 0 && !bound
    }

    /** The row's restore flags for its new id ([LayoutImporter]'s rule, the same placeholders). */
    @JvmStatic
    fun restoredFlags(appWidgetId: Int, bound: Boolean, needsConfigure: Boolean): Int = when {
        bound && needsConfigure -> FLAG_UI_NOT_READY
        bound -> RESTORE_COMPLETED
        appWidgetId > 0 -> FLAG_ID_NOT_VALID or FLAG_ID_ALLOCATED or FLAG_UI_NOT_READY
        else -> FLAG_ID_NOT_VALID
    }

    /** The one widget the bind prompt is shown for (the first waiting), or null: no prompt. */
    @JvmStatic
    fun promptFor(outcomes: List<Outcome>): Outcome? = outcomes.firstOrNull { it.waitsOnPermission }

    /**
     * After the prompt: which outcomes to try binding silently again ([allowed] = the prompt said
     * yes). Declined: none; the rows stay "Tap to set up", each asking when tapped.
     */
    @JvmStatic
    fun retryAfterPrompt(outcomes: List<Outcome>, allowed: Boolean): List<Outcome> =
        if (!allowed) emptyList() else outcomes.filter { it.waitsOnPermission }

    /**
     * Real widget ids ([TYPE_APPWIDGET] rows, id > 0) used by both the cover and the inner rows.
     * Empty after a copy; anything here means a copy is still linked and is rolled back.
     */
    @JvmStatic
    fun sharedIds(coverIds: Collection<Int>, innerIds: Collection<Int>): Set<Int> =
        coverIds.filter { it > 0 }.toSet().intersect(innerIds.filter { it > 0 }.toSet())

    /**
     * The new ids to give back to the widget host on Undo or roll-back: those the copy made that
     * no row of either table uses any more.
     */
    @JvmStatic
    fun idsToRelease(made: Collection<Int>, stillUsed: Collection<Int>): List<Int> =
        made.filter { it > 0 && it !in stillUsed }.distinct()
}
