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

package app.lawnchair.ui.preferences.components.layout

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Origami: a settings page drawn inside an Origami page instead of on its own. While set,
 * [PreferenceLayout] and [TwoTabPreferenceLayout] draw only their content (no top bar, no
 * scrolling of their own), and [PreferenceGroup] draws only the groups the Origami page takes
 * from that page, by heading. The settings (and their keys) are the page's own; only where they
 * are shown changes.
 *
 * @param include headings to draw (null: every group not excluded)
 * @param exclude headings to leave out
 * @param untitled whether groups without a heading are drawn
 */
class PreferenceEmbed(
    val include: Set<String>? = null,
    val exclude: Set<String> = emptySet(),
    val untitled: Boolean = true,
) {
    fun shows(heading: String?): Boolean = when {
        heading == null -> untitled
        heading in exclude -> false
        else -> include?.contains(heading) ?: true
    }
}

/** Null while a page is shown on its own. */
val LocalPreferenceEmbed = compositionLocalOf<PreferenceEmbed?> { null }

/**
 * Origami: the title of one section of an Origami page (above the groups it holds), a step
 * above a group heading.
 */
@Composable
fun EmbeddedSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 2.dp)
            .semantics { heading() },
    )
}
