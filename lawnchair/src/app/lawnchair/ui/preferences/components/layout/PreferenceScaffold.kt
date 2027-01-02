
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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    // Origami: the page draws a header of its own at the top of its scrolling content instead of
    // the top app bar (the Settings home's crane, [PreferenceLayout] header)
    hasOwnHeader: Boolean = false,
    content: @Composable (PaddingValues) -> Unit,
) {
    // The scaffold's own colour (Scaffold's default), also behind the status bar on a page with
    // its own header, so the list scrolls away under an opaque strip and never under the clock
    val containerColor = MaterialTheme.colorScheme.background
    val scrollBehavior = if (isExpandedScreen) TopAppBarDefaults.pinnedScrollBehavior() else TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        // Origami: only a collapsing top bar takes part in the page's scroll. With a header of the
        // page's own (the Settings home's crane) no app bar ever measures itself, so the collapse
        // behaviour's height limit stays at -Float.MAX_VALUE and it swallowed every upward drag:
        // the Settings home on the cover couldn't scroll (build 370, About Origami cut off)
        modifier = if (PreferenceScaffoldScroll.topBarTakesScroll(hasHeader = hasOwnHeader)) {
            modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
        } else {
            modifier
        },
        containerColor = containerColor,
        topBar = {
            if (PreferenceScaffoldScroll.statusBarStripOnly(hasHeader = hasOwnHeader)) {
                // Origami: only an opaque strip the height of the status bar; the page's header
                // scrolls with its list (One UI), so nothing is ever drawn over the rows (build
                // 372: the transparent crane header sat over the list and rows slid under it)
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsTopHeight(TopAppBarDefaults.windowInsets)
                        .background(containerColor),
                )
            } else {
                TopBar(
                    backArrowVisible = backArrowVisible,
                    label = label,
                    isExpandedScreen = isExpandedScreen,
                    // B+: no screen picker; Settings follows the screen you're holding
                    subtitle = null,
                    actions = { actions() },
                    scrollBehavior = scrollBehavior,
                    pageBackground = containerColor,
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

    /**
     * A page with a header of its own keeps only an opaque status-bar strip as its top bar; the
     * header itself is the first item of the scrolling list, so it scrolls away with the rows and
     * never sits over them (build 372).
     */
    fun statusBarStripOnly(hasHeader: Boolean): Boolean = hasHeader

    /** Whether the page's own header is placed inside its scrolling content. */
    fun headerScrollsWithContent(hasHeader: Boolean): Boolean = hasHeader

    /**
     * The header's colour at rest and once the page has scrolled (DESIGN.md 4.1): both are the
     * page's background, single pane and both panes of the inner screen, status bar included.
     * It used to turn surfaceContainerHighest when scrolled, so the unfolded Fold's open page had
     * a different top from the list beside it (Alex, 2 Jan 2027).
     */
    fun headerColours(pageBackground: Color): Pair<Color, Color> = pageBackground to pageBackground
}
