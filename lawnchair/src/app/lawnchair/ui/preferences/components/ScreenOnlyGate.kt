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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.layout.LocalOrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.OrigamiRowDecor
import com.android.launcher3.R

/**
 * Whether a setting used only on [screen] (null: both) is shown in Settings now ([ScreenOnly.applies]):
 * on a foldable always, on both screens (since 1 Jan 2027); on a device that doesn't fold only
 * when its one screen is [screen]'s size (FoldDevice).
 */
@Composable
fun rememberScreenOnlyApplies(screen: ScreenScope.Screen?): Boolean {
    if (screen == null) return true
    val ui by ScreenScope.uiState.collectAsState()
    return ScreenOnly.applies(screen, ui)
}

/**
 * The screen a screen-only row's grey hint names on the screen you're holding ([ScreenOnly.hintOn]):
 * [screen] while Settings is on the other screen, else null.
 */
@Composable
fun rememberScreenOnlyHint(screen: ScreenScope.Screen?): ScreenScope.Screen? {
    if (screen == null) return null
    val ui by ScreenScope.uiState.collectAsState()
    return ScreenOnly.hintOn(screen, ui)
}

/** "Inner screen" / "Cover screen": the grey hint on a row used on that screen only. */
@Composable
fun screenOnlyHintText(screen: ScreenScope.Screen): String = stringResource(
    if (screen == ScreenScope.Screen.INNER) R.string.origami_inner_screen else R.string.origami_cover_screen,
)

/**
 * Origami: the one way Settings shows a setting (or a whole page, [page]) used only on [screen]
 * ([ScreenOnly], docs/PER_SCREEN_SETTINGS.md). Alex (1 Jan 2027): screen-only settings are seen
 * and changed on both screens. On its own screen [content] is drawn as it is. On the other screen
 * it is drawn and editable too (a change writes the one value, exactly as on its screen), with a
 * quiet grey hint: a row's summary gets an "Inner screen" line ([OrigamiRowDecor.screenHint],
 * drawn by [app.lawnchair.ui.preferences.components.layout.PreferenceTemplate]); a whole page
 * opens with one grey subtitle, "Applies to the inner screen". No coloured tag, no dot.
 */
@Composable
fun ScreenOnlyGate(
    screen: ScreenScope.Screen?,
    page: Boolean = false,
    /** False for a row on a page that is itself for [screen] only: the page's subtitle says it once. */
    showHint: Boolean = true,
    content: @Composable () -> Unit,
) {
    val hint = rememberScreenOnlyHint(screen)
    if (screen == null || hint == null || !showHint) {
        content()
        return
    }
    if (page) {
        ScreenOnlyNote(
            stringResource(
                if (hint == ScreenScope.Screen.INNER) R.string.origami_screen_only_page_inner else R.string.origami_screen_only_page_cover,
            ),
        )
        content()
        return
    }
    val text = screenOnlyHintText(hint)
    val outer = LocalOrigamiRowDecor.current
    val decor = remember(outer, text) { outer?.withScreenHint(text) ?: OrigamiRowDecor(null, false, false, screenHint = text) }
    CompositionLocalProvider(LocalOrigamiRowDecor provides decor) { content() }
}

/**
 * One grey line, as One UI writes it: a page's note, or the subtitle of a page used on one
 * screen only while Settings is on the other ("Applies to the inner screen").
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
