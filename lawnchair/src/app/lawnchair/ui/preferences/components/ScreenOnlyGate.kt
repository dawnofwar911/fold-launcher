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

package app.lawnchair.ui.preferences.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import com.android.launcher3.R

/**
 * Whether a setting used only on [screen] (null: both) is shown in Settings now: only on that
 * screen, the one you're holding ([ScreenOnly.applies], B+).
 */
@Composable
fun rememberScreenOnlyApplies(screen: ScreenScope.Screen?): Boolean {
    if (screen == null) return true
    val ui by ScreenScope.uiState.collectAsState()
    return ScreenOnly.applies(screen, ui)
}

/**
 * Origami: the one way Settings shows a setting (or a whole page, [page]) used only on [screen]
 * ([ScreenOnly], docs/PER_SCREEN_SETTINGS.md). On its screen [content] is drawn as it is. On the
 * other screen (B+, One UI style) a row is hidden (it folds away); a whole page shows one grey
 * line saying where its settings are, and nothing else: never dimmed rows or a switch that looks
 * off.
 */
@Composable
fun ScreenOnlyGate(
    screen: ScreenScope.Screen?,
    page: Boolean = false,
    content: @Composable () -> Unit,
) {
    val applies = rememberScreenOnlyApplies(screen)
    if (screen == null) {
        content()
        return
    }
    if (!page) {
        ExpandAndShrink(visible = applies) { content() }
        return
    }
    if (applies) {
        content()
        return
    }
    ScreenOnlyNote(
        stringResource(
            if (screen == ScreenScope.Screen.INNER) R.string.origami_screen_only_page_inner else R.string.origami_screen_only_page_cover,
        ),
    )
}

/**
 * One grey line, as One UI writes it: where the rest of a page's settings are ("More Dock settings
 * on the inner screen"), or where a whole page's are.
 */
@Composable
fun ScreenOnlyNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}
