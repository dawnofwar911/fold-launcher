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

package app.lawnchair.hotseat

/**
 * Origami: what one Dock style's thumbnail in the Dock style picker draws, from the same layout the
 * inner screen's dock uses ([HomeDockStyle.inner]). Pure, so it is unit tested
 * (HomeDockPreviewSpecTest); the picker only draws it.
 *
 * [rows]: the ranks drawn, row by row (the first page, in reading order, as the dock wraps them).
 * [fullWidth]: the row spans the screen (Extended row); else it is centred at the dock's width.
 * [search]: where the search bar is drawn. [recents]: Split dock's recent-app slots after the
 * divider. [handle]: the tray's handle above the row. [pages]: page dots under the dock (1 = none).
 */
data class HomeDockPreviewSpec(
    val rows: List<List<Int>>,
    val fullWidth: Boolean,
    val search: Search,
    val recents: Int,
    val handle: Boolean,
    val pages: Int,
) {
    enum class Search { NONE, ABOVE, BELOW, ROW_START, CENTRE }

    /** The widest row, in icon slots. */
    val columns: Int get() = rows.maxOfOrNull { it.size } ?: 0

    companion object {
        /**
         * The thumbnail for [style] with the stored inner Dock [icons] / [rows] / [pages] and the
         * style's [options]. [searchShown]: the dock has a search bar (Dock › Search bar isn't
         * Off); [searchAbove]: it sits above the dock.
         */
        @JvmStatic
        fun of(
            style: HomeDockStyle.Style,
            icons: Int,
            rows: Int,
            pages: Int,
            options: HomeDockStyle.Options,
            searchShown: Boolean,
            searchAbove: Boolean,
        ): HomeDockPreviewSpec {
            val layout = HomeDockStyle.inner(style, icons, rows, pages, options)
            val drawn = (0 until layout.rows).map { r -> (0 until layout.icons).map { c -> r * layout.icons + c } }
            val search = when {
                layout.split -> if (searchShown) Search.CENTRE else Search.NONE
                !searchShown -> Search.NONE
                layout.isInlineRow -> Search.ROW_START
                searchAbove -> Search.ABOVE
                else -> Search.BELOW
            }
            return HomeDockPreviewSpec(
                rows = drawn,
                fullWidth = layout.fullWidth,
                search = search,
                recents = layout.splitRecents,
                handle = layout.hasTray,
                pages = layout.pages,
            )
        }
    }
}
