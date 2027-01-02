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

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.lawnchair.ui.preferences.components.controls

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.ui.preferences.components.layout.LocalOrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken

/** Whether the choices fit as connected buttons: two or three, each short. */
fun fitsSegmented(labels: List<String>): Boolean = labels.size in 2..3 && labels.all { it.length <= 16 }

/**
 * A row with two or three choices as connected buttons (Material 3 expressive button group):
 * the label, then the buttons under it; the chosen one is filled with a check, as the mockups'
 * Theme, Folders › Opens and Dock › Search bar rows.
 */
@Composable
fun OrigamiSegmentedRow(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    enabledOptions: List<Boolean> = options.map { true },
    note: String? = null,
) {
    // DESIGN.md 4.3a: a segment label never ellipsises. Measured at this width and font scale
    // (cover screen, large text); when one wouldn't fit, the row is a list choice instead: the
    // title, the chosen value as its grey line, and a tap that opens the radio choice sheet.
    BoxWithConstraints(modifier = modifier) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelLarge
        val density = LocalDensity.current
        val fits = with(density) {
            SegmentedFit.labelsFit(
                labelWidthsPx = options.map { measurer.measure(it, style = style, maxLines = 1, softWrap = false).size.width.toFloat() },
                rowWidthPx = (maxWidth - SegmentedFit.ROW_PADDING_DP.dp * 2).toPx(),
                spacingPx = ButtonGroupDefaults.ConnectedSpaceBetween.toPx(),
                buttonChromePx = SegmentedFit.BUTTON_CHROME_DP.dp.toPx(),
            )
        }
        if (fits) {
            OrigamiSegmentedButtons(label, options, selected, onSelect, enabled, enabledOptions, note)
        } else {
            ListPreference(
                entries = options.mapIndexed { i, option ->
                    ListPreferenceEntry(value = i, enabled = enabledOptions.getOrElse(i) { true }) { option }
                },
                value = selected,
                onValueChange = { if (it != selected) onSelect(it) },
                label = label,
                enabled = enabled,
                allowSegmented = false,
            )
        }
    }
}

/** When [OrigamiSegmentedRow]'s labels fit as connected buttons (pure, for tests). */
object SegmentedFit {
    /** The row's start and end padding (ListItem). */
    const val ROW_PADDING_DP = 16

    /** Each button's own room around its label: 16 dp content padding each side + the 18 dp check and its 6 dp gap. */
    const val BUTTON_CHROME_DP = 16 + 16 + 18 + 6

    fun labelsFit(labelWidthsPx: List<Float>, rowWidthPx: Float, spacingPx: Float, buttonChromePx: Float): Boolean {
        if (labelWidthsPx.isEmpty()) return true
        val n = labelWidthsPx.size
        val button = (rowWidthPx - spacingPx * (n - 1)) / n
        // Room for the check on every button, so picking another choice never changes the answer
        return labelWidthsPx.all { it + buttonChromePx <= button }
    }
}

@Composable
private fun OrigamiSegmentedButtons(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    enabled: Boolean,
    enabledOptions: List<Boolean>,
    note: String?,
) {
    val msdl = MSDLPlayerWrapper.INSTANCE.get(LocalContext.current)
    val colors = MaterialTheme.colorScheme
    PreferenceTemplate(
        title = { Text(text = label) },
        enabled = enabled,
        takesRowIcon = false,
        description = {
            Column {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp),
                ) {
                    options.forEachIndexed { index, option ->
                        val checked = index == selected
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = {
                                if (!checked) {
                                    msdl.playToken(MSDLToken.TAP_LOW_EMPHASIS)
                                    onSelect(index)
                                }
                            },
                            enabled = enabled && enabledOptions.getOrElse(index) { true },
                            shapes = when (index) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            },
                            colors = ToggleButtonDefaults.colors(
                                containerColor = colors.surfaceContainerHighest,
                                contentColor = colors.onSurface,
                                checkedContainerColor = colors.primary,
                                checkedContentColor = colors.onPrimary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp),
                        ) {
                            if (checked) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = option,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (note != null) {
                    Text(text = note, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
                }
            }
        },
    )
}

/** One tile of an [OrigamiTilePicker]: its name and its little picture. */
class OrigamiTile(
    val label: String,
    val enabled: Boolean = true,
    val preview: @Composable (selected: Boolean) -> Unit,
)

/**
 * A row of thumbnail tiles (Folders › Style): the label, then the tiles side by side, the chosen
 * one in primaryContainer.
 */
@Composable
fun OrigamiTilePicker(
    label: String,
    tiles: List<OrigamiTile>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val msdl = MSDLPlayerWrapper.INSTANCE.get(LocalContext.current)
    val colors = MaterialTheme.colorScheme
    PreferenceTemplate(
        title = { Text(text = label) },
        modifier = modifier,
        takesRowIcon = false,
        description = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp),
            ) {
                tiles.forEachIndexed { index, tile ->
                    val isSelected = index == selected
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(90.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isSelected) colors.primaryContainer else colors.surfaceContainerHighest)
                            .selectable(
                                selected = isSelected,
                                enabled = tile.enabled,
                                role = Role.RadioButton,
                            ) {
                                if (!isSelected) {
                                    msdl.playToken(MSDLToken.TAP_LOW_EMPHASIS)
                                    onSelect(index)
                                }
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
                            tile.preview(isSelected)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = tile.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = when {
                                isSelected -> colors.onPrimaryContainer
                                tile.enabled -> colors.onSurfaceVariant
                                else -> colors.onSurfaceVariant.copy(alpha = 0.5f)
                            },
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        },
    )
}

/**
 * A row of colour swatches (Look › Accent colour): the label with the choice's name at the end,
 * then the swatches; the chosen one has a ring and a check.
 */
@Composable
fun OrigamiSwatchRow(
    label: String,
    summary: String?,
    swatches: List<Color>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    swatchDescription: (Int) -> String = { "" },
    // The row itself (outside the swatches): the full colour picker
    onClick: (() -> Unit)? = null,
) {
    val msdl = MSDLPlayerWrapper.INSTANCE.get(LocalContext.current)
    val colors = MaterialTheme.colorScheme
    PreferenceTemplate(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(text = label, modifier = Modifier.weight(1f))
                if (summary != null) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        modifier = modifier,
        takesRowIcon = false,
        appendsRowDot = false,
        onClick = onClick,
        description = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 4.dp),
            ) {
                swatches.forEachIndexed { index, swatch ->
                    val isSelected = index == selected
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(46.dp)
                            .then(
                                if (isSelected) {
                                    Modifier.border(BorderStroke(2.5.dp, colors.primary), CircleShape)
                                } else {
                                    Modifier
                                },
                            )
                            .padding(5.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .clickable(role = Role.RadioButton, onClickLabel = swatchDescription(index)) {
                                if (!isSelected) {
                                    msdl.playToken(MSDLToken.TAP_LOW_EMPHASIS)
                                    onSelect(index)
                                }
                            },
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = swatchDescription(index),
                                tint = if (swatch.luminance() > 0.4f) Color(0xFF1E1E1E) else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        },
    )
}

/** A radio row on a page of choices (Look › Unfold animation): the choice, its description. */
@Composable
fun OrigamiRadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
) {
    PreferenceTemplate(
        title = { Text(text = label) },
        modifier = modifier,
        enabled = enabled,
        description = description?.let { { Text(text = it) } },
        startWidget = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
        onClick = onClick,
    )
}

/**
 * Whether the Origami row around this one asked for its choices as connected buttons
 * ([app.lawnchair.ui.preferences.components.layout.OrigamiRowDecor.segmented]): ListPreference
 * and the Apps screen / Drawer style previews then draw an [OrigamiSegmentedRow].
 */
@Composable
internal fun wantsSegmented(): Boolean = LocalOrigamiRowDecor.current?.segmented == true
