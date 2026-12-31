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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import com.android.launcher3.R

/** How much a row for the other screen is dimmed (Material's disabled content alpha). */
private const val OTHER_SCREEN_ALPHA = 0.38f

/**
 * Whether a setting used only on [screen] (null: both) is live in Settings now: with separate
 * settings off always, else only while Settings edits that screen ([ScreenOnly.applies]).
 */
@Composable
fun rememberScreenOnlyApplies(screen: ScreenScope.Screen?): Boolean {
    if (screen == null) return true
    val ui by ScreenScope.uiState.collectAsState()
    return ScreenOnly.applies(screen, ui)
}

/**
 * Origami: the one way Settings shows a setting (or a whole page, [page]) used only on [screen]
 * ([ScreenOnly], docs/PER_SCREEN_SETTINGS.md). While it applies ([rememberScreenOnlyApplies])
 * [content] is drawn as it is. While Settings edits the other screen a row is hidden (it folds
 * away); a page stays, with a banner at its top ("Inner screen only", what that means, and a
 * button that switches Settings to that screen) and its rows dimmed and untouchable (scrolling
 * still works).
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
    Column {
        ScreenOnlyBanner(screen)
        Box {
            // A Column, not a Box: a page's rows are several children, which a Box stacked on top
            // of each other (build 328: Origami Dock on the cover, rows drawn over one another)
            Column(
                modifier = Modifier
                    .alpha(OTHER_SCREEN_ALPHA)
                    .clearAndSetSemantics { },
            ) {
                content()
            }
            // On top of the rows: takes their touches (consuming nothing, so the page still scrolls)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent()
                        }
                    },
            )
        }
    }
}

@Composable
private fun screenOnlyLabel(screen: ScreenScope.Screen): String = stringResource(
    if (screen == ScreenScope.Screen.INNER) R.string.origami_screen_only_inner else R.string.origami_screen_only_cover,
)

@Composable
private fun EditScreenButton(screen: ScreenScope.Screen) {
    TextButton(onClick = { ScreenScope.setEditScreen(screen) }) {
        Text(
            stringResource(
                if (screen == ScreenScope.Screen.INNER) R.string.origami_screen_only_edit_inner else R.string.origami_screen_only_edit_cover,
            ),
        )
    }
}

/** Above a page for the other screen: what it's for, and a button to edit that screen's settings. */
@Composable
private fun ScreenOnlyBanner(screen: ScreenScope.Screen) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (screen == ScreenScope.Screen.INNER) openPhoneIcon else closedPhoneIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(text = screenOnlyLabel(screen), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = stringResource(
                    if (screen == ScreenScope.Screen.INNER) R.string.origami_screen_only_page_inner else R.string.origami_screen_only_page_cover,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp),
            )
            Box(modifier = Modifier.align(Alignment.End)) { EditScreenButton(screen) }
        }
    }
}
