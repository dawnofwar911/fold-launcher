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

package app.lawnchair.allapps

import app.lawnchair.util.OrigamiLookRules
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Origami: the layout maths of App drawer's preview (Settings › App drawer), in the screen's own
 * dp. The preview card scales the result down to its width, so a 6-column inner screen reads
 * smaller than a 4-column cover, as on the phone. Pure Kotlin, unit tested (DrawerPreviewSpecTest).
 *
 * It follows the drawer's rules, not its exact pixels (the real grid comes from the device
 * profile's specs): row height × Row height × compact rows on the cover ([FoldDrawerLayout]
 * .COVER_COMPACT_ROW_FACTOR), icons × Icon size, labels × Label size with one or two lines, and on
 * the inner screen with Fold-aware layout the two panes either side of the hinge, moved apart as
 * the drawer does ([OrigamiLookRules.hingeGutterInsets]).
 */
object DrawerPreviewSpec {

    /** Rows of apps the preview shows. */
    const val ROWS = 3

    /** App drawer columns' range (its slider). */
    const val MIN_COLUMNS = 3
    const val MAX_COLUMNS = 10

    /** Tiles the preview can show at most (its widest grid, all rows). */
    const val MAX_TILES = MAX_COLUMNS * ROWS

    /** The Galaxy Z Fold8 Ultra's screens (Origami's debug log), for the screen you aren't holding. */
    const val COVER_WIDTH_DP = 411f
    const val INNER_WIDTH_DP = 859f

    /** A screen's drawer at 100 %: icon, label, row height and side margin (dp; label in sp). */
    data class Base(
        val iconDp: Float,
        val labelSp: Float,
        val cellHeightDp: Float,
        val sidePaddingDp: Float,
    )

    /** Launcher3's multi-display grid: cover (phone) and inner (two panels, portrait) sizes. */
    @JvmField val COVER_BASE = Base(iconDp = 56f, labelSp = 14f, cellHeightDp = 104f, sidePaddingDp = 16f)

    @JvmField val INNER_BASE = Base(iconDp = 57f, labelSp = 12f, cellHeightDp = 104f, sidePaddingDp = 24f)

    /** Space under the status bar, the search bar's height, and its gap to the first row (dp). */
    const val TOP_PADDING_DP = 12f
    const val SEARCH_HEIGHT_DP = 48f
    const val SEARCH_GAP_DP = 12f

    /** Gap between an icon and its label (dp), and a label line's height per sp. */
    const val LABEL_GAP_DP = 6f
    const val LINE_HEIGHT = 1.25f

    /** What the preview draws: each value as the page stores it for the screen you're editing. */
    data class Input(
        val screenWidthDp: Float,
        val inner: Boolean,
        val foldable: Boolean = true,
        val columns: Int,
        val rowHeight: Float = 1f,
        val iconSize: Float = 1f,
        val labels: Boolean = true,
        val labelSize: Float = 1f,
        val twoLineLabels: Boolean = false,
        val compactCover: Boolean = false,
        val foldAware: Boolean = false,
        val searchBar: Boolean = true,
        val rows: Int = ROWS,
        val base: Base = if (inner) INNER_BASE else COVER_BASE,
    )

    data class Layout(
        val widthDp: Float,
        val heightDp: Float,
        val columns: Int,
        val rows: Int,
        val cellWidthDp: Float,
        val cellHeightDp: Float,
        val iconDp: Float,
        /** 0 when labels are off. */
        val labelSp: Float,
        val labelLines: Int,
        /** Each column's icon centre from the left edge (dp), the hinge split included. */
        val columnCentresDp: List<Float>,
        /** Two panes either side of the hinge (inner screen, Fold-aware layout, even columns). */
        val twoPanes: Boolean,
        /** The hinge's x (dp) when [twoPanes], else null. */
        val hingeXDp: Float?,
        val searchBar: Boolean,
        val searchTopDp: Float,
        val searchHeightDp: Float,
        /** Top of the first row of apps (dp). */
        val gridTopDp: Float,
        /** Top of an icon within its row (dp), so icon and label sit centred in the row. */
        val iconTopInCellDp: Float,
    )

    /**
     * The drawer columns shown on a screen, as App drawer columns stores them (ScreenPairs): with
     * Same settings on both screens on, the one value ([same], -1 = not set yet, the screen's
     * own key then); off, the cover's or the inner screen's own count.
     */
    @JvmStatic
    fun columns(perScreen: Boolean, inner: Boolean, cover: Int, innerColumns: Int, same: Int): Int {
        val own = if (inner) innerColumns else cover
        val value = if (!perScreen && same > 0) same else own
        return value.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
    }

    /** Whether the grid splits into two panes: inner screen of a foldable, the setting on, even columns (≥ 4). */
    @JvmStatic
    fun twoPanes(input: Input): Boolean =
        input.inner && input.foldable && input.foldAware && input.columns >= 4 && input.columns % 2 == 0

    /** The row height factor: Row height, times compact rows on a foldable's cover. */
    @JvmStatic
    fun rowFactor(input: Input): Float {
        val compact = !input.inner && input.foldable && input.compactCover
        return input.rowHeight * (if (compact) FoldDrawerLayout.COVER_COMPACT_ROW_FACTOR else 1f)
    }

    @JvmStatic
    fun layout(input: Input): Layout {
        val width = max(input.screenWidthDp, 1f)
        val columns = input.columns.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        val rows = input.rows.coerceAtLeast(1)
        val base = input.base
        val side = base.sidePaddingDp
        val cellWidth = max(width - 2 * side, 1f) / columns

        val labelSp = if (input.labels) base.labelSp * input.labelSize else 0f
        val labelLines = if (!input.labels) 0 else if (input.twoLineLabels) 2 else 1
        val labelHeight = labelSp * LINE_HEIGHT * labelLines
        // Two-line labels add a line of text to the row, as the drawer does
        val extraLine = if (input.labels && input.twoLineLabels) labelSp * LINE_HEIGHT else 0f
        val cellHeight = base.cellHeightDp * rowFactor(input) + extraLine
        // The icon never grows past its column or its row (with its label)
        val gap = if (input.labels) LABEL_GAP_DP else 0f
        val icon = min(
            base.iconDp * input.iconSize,
            min(cellWidth * 0.92f, max(cellHeight - gap - labelHeight, 8f)),
        )
        val content = icon + gap + labelHeight
        val iconTop = max(0f, (cellHeight - content) / 2f)

        val split = twoPanes(input.copy(columns = columns))
        val gutter = FoldDrawerLayout.HINGE_GUTTER_DP.roundToInt()
        val centres = (0 until columns).map { column ->
            val start = side + column * cellWidth
            val centre = start + cellWidth / 2f
            if (!split) {
                centre
            } else {
                // The drawer's decoration insets a column's item: its centre moves by half the
                // difference of the two insets
                val insets = OrigamiLookRules.hingeGutterInsets(column, columns, gutter)
                centre + (insets[0] - insets[1]) / 2f
            }
        }

        val searchTop = TOP_PADDING_DP
        val gridTop = if (input.searchBar) searchTop + SEARCH_HEIGHT_DP + SEARCH_GAP_DP else TOP_PADDING_DP
        return Layout(
            widthDp = width,
            heightDp = gridTop + rows * cellHeight,
            columns = columns,
            rows = rows,
            cellWidthDp = cellWidth,
            cellHeightDp = cellHeight,
            iconDp = icon,
            labelSp = labelSp,
            labelLines = labelLines,
            columnCentresDp = centres,
            twoPanes = split,
            hingeXDp = if (split) width / 2f else null,
            searchBar = input.searchBar,
            searchTopDp = searchTop,
            searchHeightDp = SEARCH_HEIGHT_DP,
            gridTopDp = gridTop,
            iconTopInCellDp = iconTop,
        )
    }

    /** How far apart the two panes' middle columns move (dp), as the drawer moves them. */
    @JvmStatic
    fun hingeGapDp(layout: Layout): Float {
        if (!layout.twoPanes) return 0f
        val half = layout.columns / 2
        return (layout.columnCentresDp[half] - layout.columnCentresDp[half - 1]) - layout.cellWidthDp
    }
}
