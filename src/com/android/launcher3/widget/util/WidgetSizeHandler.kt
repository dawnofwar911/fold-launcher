/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.launcher3.widget.util

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetManager.OPTION_APPWIDGET_SIZES
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import app.lawnchair.foldmotion.WidgetContent
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.util.Executors
import javax.inject.Inject

/** Helper class for handling widget updates */
open class WidgetSizeHandler @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * Updates the widget size range if it is not currently the same. This makes two binder calls,
     * one for getting the existing options, [AppWidgetManager.getAppWidgetOptions] and if it
     * doesn't match the expected value, another call to update it,
     * [AppWidgetManager.updateAppWidgetOptions].
     *
     * Note that updating the options is a costly call as it wakes up the provider process and
     * causes a full widget update, hence two binder calls are preferable over unnecessarily
     * updating the widget options.
     */
    open fun updateSizeRangesAsync(
        widgetId: Int,
        info: AppWidgetProviderInfo,
        spanX: Int,
        spanY: Int,
    ) {
        Executors.UI_HELPER_EXECUTOR.execute {
            try {
                val widgetManager = AppWidgetManager.getInstance(context)
                val sizeOptions = WidgetSizes.getWidgetSizeOptions(context, info.provider, spanX, spanY) ?: return@execute
                val foldLine = foldRaiseToMinimum(sizeOptions, info, widgetId, spanX, spanY)

                val currentOptions = widgetManager.getAppWidgetOptions(widgetId)

                if (
                    sizeOptions.getWidgetSizeList() !=
                        currentOptions?.getWidgetSizeList()
                ) {
                    widgetManager.updateAppWidgetOptions(widgetId, sizeOptions)
                    if (foldLine != null) Log.i(WidgetContent.TAG, "$foldLine; sent")
                }
            } catch (e: Exception) {
                // LC-Note: Ignore widget options update errors (e.g., invalid or stale widget id)
                Log.w("LC-WidgetSizeHandler", "Ignore widget options update errors", e)
            }
        }
    }

    /**
     * Fold (1 Jan 2027, Health widget on the cover): sizes below the provider's minimum (a DIY
     * resize past it) are sent as its minimum; the launcher lays the widget out at that size and
     * scales it to fit its cells (ShortcutAndWidgetContainer). Logs what was sent.
     */
    private fun foldRaiseToMinimum(options: Bundle, info: AppWidgetProviderInfo, widgetId: Int, spanX: Int, spanY: Int): String? {
        val density = context.resources.displayMetrics.density
        val minW = WidgetContent.providerMinPx(
            info.minWidth, info.minResizeWidth,
            (info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0,
        ) / density
        val minH = WidgetContent.providerMinPx(
            info.minHeight, info.minResizeHeight,
            (info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0,
        ) / density
        val sizes = options.getWidgetSizeList() ?: return null
        val raised = WidgetContent.atLeastMinimum(sizes, minW, minH)
        if (raised != sizes) {
            options.putParcelableArrayList(OPTION_APPWIDGET_SIZES, raised)
            options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, raised.minOf { it.width }.toInt())
            options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, raised.minOf { it.height }.toInt())
            options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, raised.maxOf { it.width }.toInt())
            options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, raised.maxOf { it.height }.toInt())
        }
        return WidgetContent.line(
                WidgetContent.name(widgetId, info.provider),
                "sizes for ${spanX}x$spanY cells: " + raised.joinToString { "${it.width.toInt()}x${it.height.toInt()} dp" } +
                    " (one per screen profile; provider minimum ${minW.toInt()}x${minH.toInt()} dp" +
                (if (raised != sizes) ", raised from " + sizes.joinToString { "${it.width.toInt()}x${it.height.toInt()}" } else "") + ")",
        )
    }

    companion object {

        fun Bundle.getWidgetSizeList() = getParcelableArrayList<SizeF>(OPTION_APPWIDGET_SIZES)
    }
}
