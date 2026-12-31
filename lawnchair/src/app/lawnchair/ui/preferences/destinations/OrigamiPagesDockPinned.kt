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

import android.os.Process
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.lawnchair.dock.DockCustomPins
import app.lawnchair.dock.DockPairs
import app.lawnchair.dock.DockPinnedMode
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.ui.preferences.components.AppItem
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.reorderable.ReorderableDragHandle
import app.lawnchair.ui.preferences.components.reorderable.ReorderablePreferenceGroup
import app.lawnchair.util.appsState
import com.android.launcher3.R

// ---- Origami Dock stage 1: Pinned apps › Custom, and App pairs ----

/** The Pinned apps choice row's extra: with Custom, the row that opens the list's page. */
@Composable
internal fun OrigamiDockCustomPinnedRow() {
    val prefs = preferenceManager()
    if (DockPinnedMode.of(prefs.origamiDockPinned.getAdapter().state.value) != DockPinnedMode.CUSTOM) return
    val list = DockCustomPins.decode(prefs.origamiDockCustomApps.getAdapter().state.value)
    OrigamiNavRow(
        OrigamiPageId.DOCK_PINNED,
        subtitle = if (list.isEmpty()) stringResource(R.string.origami_dock_pinned_none) else list.size.toString(),
    )
}

/**
 * Settings › Origami Dock › Choose pinned apps: the Custom list in dock order (drag the handle
 * to reorder, × removes), then every other app to add. Its own pref
 * (`pref_origamiDockCustomApps`); the Home dock is never read or written here.
 */
@Composable
internal fun OrigamiDockPinnedPage() {
    val prefs = preferenceManager()
    val adapter = prefs.origamiDockCustomApps.getAdapter()
    val list = DockCustomPins.decode(adapter.state.value)
    val apps by appsState()
    val me = remember { Process.myUserHandle() }
    val byComponent = remember(apps) {
        apps.filter { it.key.user == me }.associateBy { it.key.componentName.flattenToString() }
    }
    val shown = list.filter { it in byComponent }
    if (shown.isEmpty()) {
        PreferenceGroup {
            PreferenceTemplate(title = { Text(stringResource(R.string.origami_dock_pinned_none)) })
        }
    } else {
        ReorderablePreferenceGroup(
            label = null,
            items = shown,
            defaultList = shown,
            showReset = false,
            onOrderChange = { adapter.onChange(DockCustomPins.encode(it)) },
        ) { component, _, _ ->
            val app = byComponent[component] ?: return@ReorderablePreferenceGroup
            AppItem(
                label = app.label,
                icon = app.icon,
                onClick = {},
                widget = { ReorderableDragHandle(scope = this) },
                endWidget = {
                    IconButton(onClick = { adapter.onChange(DockCustomPins.encode(DockCustomPins.remove(list, component))) }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.origami_dock_pinned_remove, app.label))
                    }
                },
            )
        }
    }
    val full = list.size >= DockCustomPins.MAX
    PreferenceGroup(heading = stringResource(R.string.origami_dock_pinned_add)) {
        if (full) {
            PreferenceTemplate(title = { Text(stringResource(R.string.origami_dock_pinned_full)) })
        } else {
            apps.filter { it.key.user == me && it.key.componentName.flattenToString() !in list }.forEach { app ->
                AppItem(app = app, onClick = {
                    adapter.onChange(DockCustomPins.encode(DockCustomPins.add(list, app.key.componentName.flattenToString())))
                })
            }
        }
    }
}

/** Origami Dock › App pairs: the saved pairs, each with Remove; a quiet line when there are none. */
@Composable
internal fun OrigamiDockPairsGroup() {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val adapter = prefs.origamiDockPairs.getAdapter()
    val pairs = DockPairs.decode(adapter.state.value)
    val pm = context.packageManager
    fun label(pkg: String): String = runCatching {
        @Suppress("DEPRECATION")
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
    PreferenceGroup(heading = stringResource(R.string.origami_dock_pairs)) {
        if (pairs.isEmpty()) {
            OrigamiAnchor("dock_pairs", icon = Icons.Outlined.VerticalSplit) {
                PreferenceTemplate(
                    title = { Text(stringResource(R.string.origami_dock_pairs)) },
                    description = { Text(stringResource(R.string.origami_dock_pairs_none)) },
                )
            }
        } else {
            pairs.forEachIndexed { i, pair ->
                OrigamiAnchor(if (i == 0) "dock_pairs" else "dock_pair_$i", icon = Icons.Outlined.VerticalSplit) {
                    PreferenceTemplate(
                        title = { Text(stringResource(R.string.origami_dock_pair_title, label(pair.left), label(pair.right))) },
                        endWidget = {
                            IconButton(onClick = { adapter.onChange(DockPairs.encode(DockPairs.remove(pairs, pair.id))) }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.origami_dock_remove_pair))
                            }
                        },
                    )
                }
            }
        }
    }
}
