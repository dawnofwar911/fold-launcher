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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.lawnchair.ui.preferences.components.layout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipScope
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import kotlinx.coroutines.launch

/**
 * Origami: what an Origami settings row ([app.lawnchair.ui.preferences.destinations.OrigamiAnchor])
 * adds to the rows it wraps, as the settings mockups draw them (work/settings-design/v2):
 *
 * - [icon]: the outlined icon at the start of the row (24 dp, text at 56 dp). The first row in
 *   the anchor that takes an icon gets it; sliders and segmented rows never take one.
 * - [differs]: the persimmon dot after the title when one of the row's per-screen settings has
 *   a different value on the other screen. The first row in the anchor gets it; tapping it shows
 *   [tooltip] (the other screen's value, Match, Compare all).
 * - [segmented]: a list of two or three short choices is drawn as connected buttons in the row
 *   instead of opening a sheet.
 * - [screenHint]: "Inner screen" / "Cover screen", a grey line in the summary of a row used on
 *   that screen only while Settings is on the other screen (ScreenOnlyGate). The first row in the
 *   anchor gets it.
 *
 * Every [PreferenceTemplate] reads it, so Lawnchair's and Origami's controls take it without
 * new parameters; the rows nested inside a row's own slots never see it.
 */
@Stable
class OrigamiRowDecor(
    val icon: ImageVector?,
    val differs: Boolean,
    val segmented: Boolean,
    /** An action row (Create backup…) is primary-coloured, a destructive one error-coloured. */
    val tone: Tone = Tone.NORMAL,
    /** The grey "Inner screen" hint of a screen-only row on the other screen, or null. */
    val screenHint: String? = null,
) {
    enum class Tone { NORMAL, ACTION, DANGER }

    /**
     * The other screen's value and the Match / Compare all actions, for the dot's tooltip; its
     * argument hides the tooltip.
     */
    var tooltip: (@Composable TooltipScope.(dismiss: () -> Unit) -> Unit)? = null

    private var iconOwner: Any? = null
    private var dotOwner: Any? = null
    private var hintOwner: Any? = null

    /** This decor with [hint] as its screen hint (the tooltip carried over). */
    fun withScreenHint(hint: String): OrigamiRowDecor =
        OrigamiRowDecor(icon, differs, segmented, tone, hint).also { it.tooltip = tooltip }

    internal fun claimHint(token: Any): Boolean {
        if (screenHint == null) return false
        if (hintOwner == null) hintOwner = token
        return hintOwner === token
    }

    internal fun claimIcon(token: Any): Boolean {
        if (icon == null) return false
        if (iconOwner == null) iconOwner = token
        return iconOwner === token
    }

    internal fun claimDot(token: Any): Boolean {
        if (!differs) return false
        if (dotOwner == null) dotOwner = token
        return dotOwner === token
    }

    internal fun release(token: Any) {
        if (iconOwner === token) iconOwner = null
        if (dotOwner === token) dotOwner = null
        if (hintOwner === token) hintOwner = null
    }
}

val LocalOrigamiRowDecor = compositionLocalOf<OrigamiRowDecor?> { null }

/** The row's decor if this row shows the differs dot (set by [PreferenceTemplate] for its title). */
val LocalOrigamiTitleDot = compositionLocalOf<OrigamiRowDecor?> { null }

/** What one [PreferenceTemplate] takes from the [OrigamiRowDecor] around it. */
internal class ClaimedDecor(
    val icon: ImageVector?,
    val dot: OrigamiRowDecor?,
    val tone: OrigamiRowDecor.Tone = OrigamiRowDecor.Tone.NORMAL,
    /** The grey screen hint this row shows under its summary, or null. */
    val screenHint: String? = null,
)

@Composable
internal fun claimOrigamiRowDecor(takesIcon: Boolean): ClaimedDecor {
    val decor = LocalOrigamiRowDecor.current ?: return NoDecor
    val token = remember { Any() }
    DisposableEffect(decor, token) { onDispose { decor.release(token) } }
    val icon = if (takesIcon && decor.claimIcon(token)) decor.icon else null
    val dot = if (decor.claimDot(token)) decor else null
    val hint = if (decor.claimHint(token)) decor.screenHint else null
    return ClaimedDecor(icon, dot, if (icon != null) decor.tone else OrigamiRowDecor.Tone.NORMAL, hint)
}

private val NoDecor = ClaimedDecor(null, null)

/** Origami's differs dot: persimmon, lifted for the dark palette (#FFB59A), 9 dp. */
@Composable
fun origamiDotColor(): Color = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFFFB59A) else Color(0xFFE8643C)

/**
 * The differs dot after a row's title. With a [OrigamiRowDecor.tooltip] a tap shows it (the other
 * screen's value with Match and Compare all), anchored above the dot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrigamiDifferDot(decor: OrigamiRowDecor?, modifier: Modifier = Modifier) {
    val color = origamiDotColor()
    val tooltip = decor?.tooltip
    val description = stringResource(R.string.fold_per_screen_pill_differs)
    if (tooltip == null) {
        Box(
            modifier = modifier
                .padding(start = 8.dp)
                .size(9.dp)
                .clip(CircleShape)
                .background(color)
                .semantics { contentDescription = description },
        )
        return
    }
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { tooltip(this) { scope.launch { state.dismiss() } } },
        state = state,
        modifier = modifier,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { scope.launch { state.show() } }
                .semantics { contentDescription = description },
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

/**
 * The grey screen hint ("Inner screen") of the row being drawn, for a row whose summary has its own
 * layout (a slider places it above its track); null when there is none.
 */
val LocalOrigamiScreenHint = compositionLocalOf<String?> { null }

/** The screen hint a summary with its own layout places itself (sliders), as one grey line. */
@Composable
fun OrigamiScreenHintLine(modifier: Modifier = Modifier) {
    val hint = LocalOrigamiScreenHint.current ?: return
    Text(
        text = hint,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** The dot a title with its own layout places after its label (sliders, segmented rows). */
@Composable
fun OrigamiTitleDot(modifier: Modifier = Modifier) {
    val decor = LocalOrigamiTitleDot.current ?: return
    OrigamiDifferDot(decor, modifier)
}
