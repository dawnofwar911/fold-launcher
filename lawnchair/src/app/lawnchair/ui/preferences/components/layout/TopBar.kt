/*
 * Copyright 2021, Lawnchair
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

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.launcher3.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TopBar(
    backArrowVisible: Boolean,
    label: String,
    isExpandedScreen: Boolean,
    modifier: Modifier = Modifier,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    // Origami: the page's own background; the header wears it at rest and when scrolled
    pageBackground: Color = MaterialTheme.colorScheme.background,
    subtitle: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val buttonPadding = 4.dp

    // Origami: the large title on both screens (the inner screen's detail pane too, as the mockups)
    LargeTopAppBar(
        modifier = modifier,
        title = {
            Column {
                Text(
                    text = label,
                    fontWeight = FontWeight.Normal,
                )
                // Fold: "Editing Cover screen" while a per-screen page peeks at the other screen
                subtitle?.invoke()
            }
        },
        actions = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = buttonPadding),
            ) {
                actions()
            }
        },
        navigationIcon = {
            if (backArrowVisible) {
                Box(modifier = Modifier.padding(horizontal = buttonPadding)) {
                    // Origami: a tonal round back button, as in Enhanced Glance / Feed
                    FilledTonalIconButton(
                        onClick = { backDispatcher?.onBackPressed() },
                        shapes = IconButtonDefaults.shapes(),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            }
        },
        scrollBehavior = scrollBehavior,
        // Origami (DESIGN.md 4.1): the header never changes colour on scroll. It keeps the page's
        // background, status bar area included, so on the unfolded inner screen the open page's
        // top matches the list pane beside it (was surfaceContainerHighest once scrolled)
        colors = PreferenceScaffoldScroll.headerColours(pageBackground).let { (rest, scrolled) ->
            TopAppBarDefaults.topAppBarColors().copy(
                containerColor = rest,
                scrolledContainerColor = scrolled,
            )
        },
    )
}
