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

package app.lawnchair.foldmotion

import androidx.annotation.StringRes
import com.android.launcher3.R

/**
 * Origami: the unfold animation styles (Settings > Look > Motion > Unfold animation, stored by
 * [id] in pref_foldUnfoldAnimation). Add a style here, give it a label, and play it from
 * FoldMotion.tryPlay; the settings row lists every entry.
 */
enum class UnfoldStyle(val id: String, @StringRes val label: Int, @StringRes val description: Int) {
    PAPER("paper", R.string.fold_unfold_style_paper, R.string.fold_unfold_style_paper_description),
    OFF("off", R.string.fold_unfold_style_off, R.string.fold_unfold_style_off_description),
    ;

    companion object {
        val DEFAULT = PAPER

        fun fromId(id: String?): UnfoldStyle = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}
