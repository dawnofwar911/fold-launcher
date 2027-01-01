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

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/***
 * A template used to create most preference-related components in the Preference UI.
 */
@Composable
fun PreferenceTemplate(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    enabled: Boolean = true,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    description: (@Composable () -> Unit)? = null,
    startWidget: (@Composable () -> Unit)? = null,
    endWidget: (@Composable () -> Unit)? = null,
    shapes: ListItemShapes = ListItemDefaults.shapes(),
    onClick: (() -> Unit)? = null,
    colors: ListItemColors = ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ),
    interactionSource: MutableInteractionSource? = null,
    // Origami: whether this row takes the icon of the Origami row around it (sliders and
    // segmented rows don't), and whether its title gets the differs dot appended (a title with
    // its own layout places it itself with OrigamiTitleDot)
    takesRowIcon: Boolean = true,
    appendsRowDot: Boolean = true,
    // Origami: whether [description] places the row's grey screen hint itself
    // (OrigamiScreenHintLine; a slider puts it above its track) rather than under it
    placesScreenHint: Boolean = false,
) {
    val claimed = claimOrigamiRowDecor(takesRowIcon && startWidget == null)
    val rowIcon = claimed.icon
    val rowDot = claimed.dot
    val toneColor = when (claimed.tone) {
        OrigamiRowDecor.Tone.ACTION -> MaterialTheme.colorScheme.primary
        OrigamiRowDecor.Tone.DANGER -> MaterialTheme.colorScheme.error
        else -> null
    }
    val titleContent = @Composable {
        CompositionLocalProvider(
            LocalOrigamiRowDecor provides null,
            LocalOrigamiTitleDot provides rowDot,
            LocalContentColor provides (toneColor ?: LocalContentColor.current),
        ) {
            ProvideTitleTextStyle {
                if (rowDot != null && appendsRowDot) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f, fill = false)) { title() }
                        OrigamiDifferDot(rowDot)
                    }
                } else {
                    title()
                }
            }
        }
    }

    // Origami: a screen-only row on the other screen ("Inner screen", ScreenOnlyGate) says so in
    // grey under its summary, or as its summary when it has none
    val screenHint = claimed.screenHint
    val descriptionContent: (@Composable () -> Unit)? = when {
        description != null -> {
            {
                CompositionLocalProvider(
                    LocalOrigamiRowDecor provides null,
                    LocalOrigamiScreenHint provides (if (placesScreenHint) screenHint else null),
                ) {
                    ProvideDescriptionTextStyle {
                        if (screenHint != null && !placesScreenHint) {
                            Column {
                                description()
                                Text(text = screenHint)
                            }
                        } else {
                            description()
                        }
                    }
                }
            }
        }
        screenHint != null -> {
            { ProvideDescriptionTextStyle { Text(text = screenHint) } }
        }
        else -> null
    }
    val startContent: (@Composable () -> Unit)? = when {
        startWidget != null -> {
            { CompositionLocalProvider(LocalOrigamiRowDecor provides null) { startWidget() } }
        }
        rowIcon != null -> {
            {
                Icon(
                    imageVector = rowIcon,
                    contentDescription = null,
                    tint = toneColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        else -> null
    }
    val endContent: (@Composable () -> Unit)? = endWidget?.let {
        { CompositionLocalProvider(LocalOrigamiRowDecor provides null) { it() } }
    }

    Column(modifier) {
        if (onClick == null) {
            SegmentedListItem(
                content = titleContent,
                shapes = shapes,
                modifier = contentModifier,
                enabled = enabled,
                leadingContent = startContent,
                trailingContent = endContent,
                supportingContent = descriptionContent,
                verticalAlignment = verticalAlignment,
                colors = colors,
            )
        } else {
            SegmentedListItem(
                onClick = onClick,
                content = titleContent,
                shapes = shapes,
                modifier = contentModifier,
                enabled = enabled,
                leadingContent = startContent,
                trailingContent = endContent,
                supportingContent = descriptionContent,
                verticalAlignment = verticalAlignment,
                colors = colors,
                interactionSource = interactionSource,
            )
        }
    }
}

@Composable
fun ProvideTitleTextStyle(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.titleMedium,
        content = content,
    )
}

@Composable
fun ProvideDescriptionTextStyle(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.bodyMedium,
        content = content,
    )
}
