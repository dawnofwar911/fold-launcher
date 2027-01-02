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

package app.lawnchair.ui.preferences.destinations

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.GlanceReflowUndo
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import com.android.launcher3.R

/**
 * Origami: Glance & Feed › "Undo last Glance resize", the fallback to home's Undo snackbar while
 * the last resize's snapshot is kept ([GlanceReflowUndo.lastResize]). Hidden otherwise.
 */
@Composable
internal fun GlanceResizeUndoRow() {
    val context = LocalContext.current
    val version by GlanceReflowUndo.changes.collectAsState()
    val last = remember(version) { GlanceReflowUndo.lastResize(context) } ?: return
    val width = stringResource(if (last.beforeWidth == GlancePlacement.WIDTH_FULL) R.string.glance_width_full else R.string.glance_width_normal)
    ClickablePreference(
        label = stringResource(R.string.glance_resize_undo),
        subtitle = when (last.screens) {
            // Origami (1 Jan 2027): one screen's height was resized: say which, Undo puts only it back
            GlanceHeightSplit.Changed.COVER, GlanceHeightSplit.Changed.INNER -> stringResource(
                R.string.glance_resize_undo_description_screen,
                stringResource(R.string.glance_resize_size, last.beforeRows, width),
                stringResource(if (last.screens == GlanceHeightSplit.Changed.INNER) R.string.bplus_inner_screen else R.string.bplus_cover_screen),
            )
            else -> stringResource(R.string.glance_resize_undo_description, stringResource(R.string.glance_resize_size, last.beforeRows, width))
        },
        onClick = {
            GlanceReflowUndo.undo(context.applicationContext, "settings")
            Toast.makeText(context, R.string.glance_resize_undo_done, Toast.LENGTH_SHORT).show()
        },
    )
}

/** Settings redesign stage E: [GlanceResizeUndoRow] in its own card on Size and position, only while there is something to undo. */
@Composable
internal fun GlanceResizeUndoGroup() {
    val context = LocalContext.current
    val version by GlanceReflowUndo.changes.collectAsState()
    if (remember(version) { GlanceReflowUndo.lastResize(context) } == null) return
    PreferenceGroup { GlanceResizeUndoRow() }
}
