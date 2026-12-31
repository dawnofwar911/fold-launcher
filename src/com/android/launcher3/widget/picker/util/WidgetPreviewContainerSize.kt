/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.launcher3.widget.picker.util

import com.android.launcher3.DeviceProfile
import com.android.launcher3.model.WidgetItem
import kotlin.math.abs

/** Size of a preview container in terms of the grid spans. */
data class WidgetPreviewContainerSize(@JvmField val spanX: Int, @JvmField val spanY: Int) {
    companion object {
        /**
         * Returns a template that can be used for presenting featured widgets in widget picker.
         **/
        fun pickTemplateForFeaturedWidgets(dp: DeviceProfile): List<WidgetPreviewContainerSize> =
            if (dp.deviceProperties.isTablet && !dp.deviceProperties.isTwoPanels) {
                TABLET_FEATURED_CONTAINER_SIZES.random()
            } else {
                HANDHELD_FEATURED_CONTAINER_SIZES.random()
            }

        /**
         * Returns the size of the preview container in which the given widget's preview should be
         * displayed (by scaling it if necessary).
         */
        fun forItem(item: WidgetItem, dp: DeviceProfile): WidgetPreviewContainerSize {
            val sizes =
                if (dp.deviceProperties.isTablet && !dp.deviceProperties.isTwoPanels) {
                    TABLET_WIDGET_PREVIEW_SIZES
                } else {
                    HANDHELD_WIDGET_PREVIEW_SIZES
                }
            // Origami: with the DIY fine grid on, item spans count sub-cells (x2-x4, or x24 for
            // Free) while the container templates are in whole cells. Matching the raw spans
            // picked a 4x3 *sub-cell* container (a few dp across), so every preview drew as a
            // dot. Match on the whole cells the user sees, then hand back sub-cell spans so
            // WidgetSizes#getWidgetSizePx (which works in sub-cells then) sizes it right.
            return forSpans(item.spanX, item.spanY, sizes, dp.inv.foldGridMultiplier)
        }

        /**
         * [forItem] on plain spans: [spanX] x [spanY] in grid units, [multiplier] sub-cells per
         * cell (1 = fine grid off). Pure, so it is unit tested (fold/tests).
         */
        @JvmStatic
        fun forSpans(
            spanX: Int,
            spanY: Int,
            sizes: List<WidgetPreviewContainerSize>,
            multiplier: Int,
        ): WidgetPreviewContainerSize {
            val m = multiplier.coerceAtLeast(1)
            if (m == 1) return forCellSpans(spanX, spanY, sizes)
            val shown = forCellSpans(displaySpan(spanX, m), displaySpan(spanY, m), sizes)
            return WidgetPreviewContainerSize(shown.spanX * m, shown.spanY * m)
        }

        /** A span in sub-cells as whole cells, rounded up (same as FineGrid.displaySpan). */
        private fun displaySpan(span: Int, m: Int): Int = ((span + m - 1) / m).coerceAtLeast(1)

        private fun forCellSpans(
            spanX: Int,
            spanY: Int,
            sizes: List<WidgetPreviewContainerSize>,
        ): WidgetPreviewContainerSize {
            for ((index, containerSize) in sizes.withIndex()) {
                if (containerSize.spanX == spanX && containerSize.spanY == spanY) {
                    return containerSize // Exact match!
                }
                if (containerSize.spanX <= spanX && containerSize.spanY <= spanY) {
                    return findClosestFittingContainer(
                        containerSizes = sizes,
                        startIndex = index,
                        spanX = spanX,
                        spanY = spanY,
                    )
                }
            }
            // Use largest container if no match found
            return sizes.elementAt(0)
        }

        private fun findClosestFittingContainer(
            containerSizes: List<WidgetPreviewContainerSize>,
            startIndex: Int,
            spanX: Int,
            spanY: Int,
        ): WidgetPreviewContainerSize {
            // Checks if it's a smaller container, but close enough to keep the down-scale minimal.
            fun hasAcceptableSize(currentIndex: Int): Boolean {
                val container = containerSizes[currentIndex]
                val isSmallerThanItem =
                    container.spanX <= spanX && container.spanY <= spanY
                val isCloseToItemSize =
                    (spanY - container.spanY <= 1) && (spanX - container.spanX <= 1)

                return isSmallerThanItem && isCloseToItemSize
            }

            var currentIndex = startIndex
            var match = containerSizes[currentIndex]
            val itemCellSizeRatio = spanX.toFloat() / spanY
            var lastCellSizeRatioDiff = Float.MAX_VALUE

            // Look for a smaller container (up to an acceptable extent) with closest cell size
            // ratio.
            while (currentIndex <= containerSizes.lastIndex && hasAcceptableSize(currentIndex)) {
                val current = containerSizes[currentIndex]
                val currentCellSizeRatio = current.spanX.toFloat() / current.spanY
                val currentCellSizeRatioDiff = abs(itemCellSizeRatio - currentCellSizeRatio)

                if (currentCellSizeRatioDiff < lastCellSizeRatioDiff) {
                    lastCellSizeRatioDiff = currentCellSizeRatioDiff
                    match = containerSizes[currentIndex]
                }
                currentIndex++
            }
            return match
        }
    }
}
