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

package app.lawnchair.smartspace.glance.settings

/**
 * Origami settings B+ stage 3: the Glance size page's draft. Height and width are picked first and
 * shown as Now / After previews; nothing is saved (and nothing on home moves) until Apply. Pure, so
 * it is unit tested (`GlanceSizeDraftTest`).
 *
 * [storedRows] / [storedWidth] are what is saved now; [rows] / [width] what the page shows.
 */
data class GlanceSizeDraft(
    val storedRows: Int,
    val storedWidth: String,
    val rows: Int = storedRows,
    val width: String = storedWidth,
) {
    enum class Move { NONE, DOWN, UP, WIDTH_ONLY }

    /** Whether Apply has anything to save. */
    val changed: Boolean get() = rows != storedRows || width != storedWidth

    /** What Apply does to home: apps move down (taller), back up (shorter), or only the width changes. */
    val move: Move get() = when {
        rows > storedRows -> Move.DOWN
        rows < storedRows -> Move.UP
        width != storedWidth -> Move.WIDTH_ONLY
        else -> Move.NONE
    }

    /** The rows to save on Apply, or null when unchanged (never outside 1..[maxRows]). */
    fun rowsToSave(maxRows: Int = GlanceSettingsModel.MAX_ROWS): Int? =
        rows.coerceIn(1, maxRows).takeIf { it != storedRows }

    /** The width to save on Apply, or null when unchanged. */
    fun widthToSave(): String? = width.takeIf { it != storedWidth }

    /** Cancel: back to what is saved. */
    fun cancelled(): GlanceSizeDraft = copy(rows = storedRows, width = storedWidth)

    /** The saved values moved on (Apply landed, or another change): the draft keeps what the user picked. */
    fun withStored(rows: Int, width: String): GlanceSizeDraft = copy(storedRows = rows, storedWidth = width)

    companion object {
        /** A draft whose picked values follow the stored ones until the user picks ([pickedRows] / [pickedWidth] null). */
        fun of(storedRows: Int, storedWidth: String, pickedRows: Int?, pickedWidth: String?): GlanceSizeDraft =
            GlanceSizeDraft(storedRows, storedWidth, pickedRows ?: storedRows, pickedWidth ?: storedWidth)
    }
}
