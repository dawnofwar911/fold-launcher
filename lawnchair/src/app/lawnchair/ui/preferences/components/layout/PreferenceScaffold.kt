
/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.components.layout

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import app.lawnchair.preferences.PerScreenPageKeys

/**
 * @param perScreen whether this screen holds settings that can differ between the cover and the
 * inner screen; it then shows the Cover / Inner pill in the top bar's actions while Separate
 * settings is on, and "Editing Cover screen" / "Editing Inner screen" under the title while the
 * page peeks at the screen that isn't in use. The settings composed on the page are collected
 * ([PerScreenPageKeys]) for the pill's dot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreferenceScaffold(
    label: String,
    isExpandedScreen: Boolean,
    modifier: Modifier = Modifier,
    backArrowVisible: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = { BottomSpacer() },
    perScreen: Boolean = false,
    // Origami: a header of the page's own instead of the top app bar (the Settings home's crane)
    header: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = if (isExpandedScreen) TopAppBarDefaults.pinnedScrollBehavior() else TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        // Origami: only a collapsing top bar takes part in the page's scroll. With a header of the
        // page's own (the Settings home's crane) no app bar ever measures itself, so the collapse
        // behaviour's height limit stays at -Float.MAX_VALUE and it swallowed every upward drag:
        // the Settings home on the cover couldn't scroll (build 370, About Origami cut off)
        modifier = if (PreferenceScaffoldScroll.topBarTakesScroll(hasHeader = header != null)) {
            modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
        } else {
            modifier
        },
        topBar = {
            if (header != null) {
                header()
            } else {
                TopBar(
                    backArrowVisible = backArrowVisible,
                    label = label,
                    isExpandedScreen = isExpandedScreen,
                    // B+: no screen picker; Settings follows the screen you're holding
                    subtitle = null,
                    actions = { actions() },
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        bottomBar = bottomBar,
        content = content,
    )
}

/** Origami: whether a page's top bar collapses with its scroll (unit tested: PreferenceScaffoldScrollTest). */
object PreferenceScaffoldScroll {
    /**
     * Only the standard top bar ([TopBar]) collapses with the page: a page with a header of its
     * own has no app bar to collapse, so it must not hand its scroll to one (it would eat it).
     */
    fun topBarTakesScroll(hasHeader: Boolean): Boolean = !hasHeader
}
