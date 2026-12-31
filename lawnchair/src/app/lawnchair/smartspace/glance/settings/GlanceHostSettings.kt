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

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.annotation.WorkerThread
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.glance.wide.GlanceHostSpace
import app.lawnchair.smartspace.glance.wide.GlanceWideBundles
import app.lawnchair.smartspace.glance.settings.GlanceSettingsContract as C
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.HostSize
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.Measured
import com.patrykmichalik.opto.core.setBlocking

/**
 * Origami: its side of glance-settings v1 (Origami owns WHERE and HOW BIG). Reads the host
 * settings for getHost's [C.KEY_HOST_SETTINGS] and for the Glance size sheet, the inner screen's
 * Glance as last measured, and applies a bigger size the user confirmed ([apply]): the same
 * settings Settings writes, so the usual reflow, its full copy and the Undo snackbar on home all
 * apply. Nothing here resizes on its own.
 */
object GlanceHostSettings {
    private const val TAG = "FoldGlance"

    /** The stored size settings (the user's values; they apply while Enhanced Glance is the source). */
    fun size(context: Context): HostSize {
        val p = PreferenceManager2.getInstance(context)
        return HostSize(
            rows = p.glanceHeight.firstCached(p).coerceIn(1, GlanceSettingsModel.MAX_ROWS),
            width = if (p.glanceWidth.firstCached(p) == C.WIDTH_FULL) C.WIDTH_FULL else C.WIDTH_NORMAL,
            placement = p.glancePlacement.firstCached(p).toString(),
        )
    }

    /** The inner screen's Glance as Origami last drew it (glance-wide surface), or null before it has. */
    fun measuredInner(): Measured? {
        val s = GlanceHostSpace.snapshot.value.surfaces.firstOrNull { it.surface == "inner" } ?: return null
        if (s.widthDp <= 0f || s.heightDp <= 0f) return null
        // A Glance across both panels of a Fold is over 600 dp, one panel under it
        val width = if (s.widthDp >= 600f) C.WIDTH_FULL else C.WIDTH_NORMAL
        return Measured(s.widthDp, s.heightDp, s.rows, s.cellHeightDp, width)
    }

    fun wideAllowed(context: Context): Boolean {
        val p = PreferenceManager2.getInstance(context)
        return p.glanceWideInner.firstCached(p)
    }

    /** Whether Origami is the default home app now (EG treats itself as hosted only then). */
    fun isDefaultHome(context: Context): Boolean = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName == context.packageName
    }.getOrDefault(false)

    /** getHost's [C.KEY_HOST_SETTINGS] Bundle. */
    fun bundle(context: Context): Bundle {
        val prefs = PreferenceManager.getInstance(context)
        val tree = GlanceSettingsModel.hostSettingsTree(
            size(context),
            plate = prefs.glanceBoldPlate.get(),
            plateFrosted = prefs.glanceBoldPlateFrosted.get(),
            wideAllowed = wideAllowed(context),
            isDefaultHome = isDefaultHome(context),
        )
        return GlanceWideBundles.bundle(tree)
    }

    /**
     * Sets the Glance to [to] (only ever after the user's tap: the size sheet, "Make Glance bigger"
     * or the confirmation for Enhanced Glance's request). The home layout reloads, items move out of
     * the way (GlanceReflow) and home offers Undo. Never shrinks or changes the placement.
     */
    @WorkerThread
    fun apply(context: Context, to: HostSize, why: String) {
        val from = size(context)
        val rows = to.rows.coerceIn(from.rows, GlanceSettingsModel.MAX_ROWS)
        val width = if (to.width == C.WIDTH_FULL || from.width == C.WIDTH_FULL) C.WIDTH_FULL else C.WIDTH_NORMAL
        if (rows == from.rows && width == from.width) return
        Log.i(TAG, "settings: make Glance bigger ($why): ${from.rows} rows ${from.width} -> $rows rows $width")
        val p = PreferenceManager2.getInstance(context)
        if (width != from.width) p.glanceWidth.setBlocking(width)
        if (rows != from.rows) p.glanceHeight.setBlocking(rows)
    }
}
