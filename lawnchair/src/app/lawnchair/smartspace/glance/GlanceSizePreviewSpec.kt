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

package app.lawnchair.smartspace.glance

import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel

/**
 * Origami: the layout of the live preview at the top of Glance & Feed › Size and position
 * (settings audit v3, approved 2 Jan 2027): the top of home on the screen being edited, drawn at
 * that screen's own size in dp (the page scales it to fit). The Glance [Input.glanceRows] tall at
 * the top, one page wide on the inner screen or across both with [Input.fullWidth], and the apps
 * that sit around it: one row under it, and on the inner screen's other page the apps from the
 * top when the Glance is one page wide.
 */
object GlanceSizePreviewSpec {

    const val COVER_WIDTH_DP = 411f
    const val INNER_WIDTH_DP = 859f

    /** Space at the preview's sides and above the Glance, in dp. */
    const val SIDE_DP = 12f
    const val TOP_DP = 10f
    const val BOTTOM_DP = 6f

    /** A cell's height for its width when the screen's own grid can't be read. */
    const val CELL_ASPECT = 1.2f

    /** An app icon's size in its cell. */
    const val ICON_FRACTION = 0.56f

    data class Input(
        val screenWidthDp: Float,
        val inner: Boolean,
        val fullWidth: Boolean,
        val glanceRows: Int,
        /** Home's columns on one page. */
        val columns: Int,
        /** The screen's own cell height, when it is the screen in hand. */
        val cellHeightDp: Float? = null,
    )

    /** An app in the preview: its column (across both pages) and row. */
    data class Cell(val column: Int, val row: Int)

    data class Layout(
        val widthDp: Float,
        val heightDp: Float,
        val glanceLeftDp: Float,
        val glanceTopDp: Float,
        val glanceWidthDp: Float,
        val glanceHeightDp: Float,
        val cellWidthDp: Float,
        val cellHeightDp: Float,
        val iconDp: Float,
        /** Columns across the preview (both pages on the inner screen). */
        val columns: Int,
        val glanceRows: Int,
        val apps: List<Cell>,
        /** The fold on the inner screen: where the pages meet, else null. */
        val hingeXDp: Float?,
    ) {
        fun cellLeftDp(column: Int): Float = SIDE_DP + column * cellWidthDp
        fun cellTopDp(row: Int): Float = glanceTopDp + row * cellHeightDp
    }

    fun layout(input: Input): Layout {
        val rows = input.glanceRows.coerceIn(1, GlanceSettingsModel.MAX_ROWS)
        val pages = if (input.inner) 2 else 1
        val perPage = input.columns.coerceIn(2, 10)
        val columns = perPage * pages
        val width = input.screenWidthDp.coerceAtLeast(200f)
        val gridWidth = width - 2 * SIDE_DP
        val cellWidth = gridWidth / columns
        val cellHeight = input.cellHeightDp?.takeIf { it > 0f } ?: (cellWidth * CELL_ASPECT)
        val onePage = input.inner && !input.fullWidth
        val glanceWidth = if (onePage) gridWidth / 2f else gridWidth
        val apps = buildList {
            // One row of apps under the Glance, across the screen
            for (c in 0 until columns) add(Cell(c, rows))
            // The inner screen's other page: its apps start at the top beside a one-page Glance
            if (onePage) {
                for (r in 0 until rows) for (c in perPage until columns) add(Cell(c, r))
            }
        }.sortedWith(compareBy({ it.row }, { it.column }))
        return Layout(
            widthDp = width,
            heightDp = TOP_DP + (rows + 1) * cellHeight + BOTTOM_DP,
            glanceLeftDp = SIDE_DP,
            glanceTopDp = TOP_DP,
            glanceWidthDp = glanceWidth,
            glanceHeightDp = rows * cellHeight,
            cellWidthDp = cellWidth,
            cellHeightDp = cellHeight,
            iconDp = minOf(cellWidth, cellHeight) * ICON_FRACTION,
            columns = columns,
            glanceRows = rows,
            apps = apps,
            hingeXDp = if (input.inner) width / 2f else null,
        )
    }
}
