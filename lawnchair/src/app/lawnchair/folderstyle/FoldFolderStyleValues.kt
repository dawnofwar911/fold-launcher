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

package app.lawnchair.folderstyle

import app.lawnchair.preferences.ScreenEditState
import app.lawnchair.preferences.ScreenScope

/**
 * Origami: what Folder style reads on each screen, from the stored values alone (pure, no
 * Android, so it's unit tested), for Settings' "differs" dots. The same rules as
 * [FoldFolderStyle]'s getters: a key that isn't set reads as its default, and the defaults that
 * depend on the look (solid plate, name size and weight, panel width, fit to contents) follow the
 * preset the style comes from on that screen.
 *
 * The preset itself is a name for the values: a style made "Custom" by a change (and changed
 * back) looks the same as the preset it came from, so the preset differs between the screens only
 * when they name two different presets, or when one is Custom and the look itself differs.
 */
object FoldFolderStyleValues {

    /** The keys that only name or remember the look; what they mean is in the other keys. */
    private val LABEL_KEYS = setOf(FoldFolderStyle.KEY_PRESET, FoldFolderStyle.KEY_BASE_PRESET)

    /** Folder style's keys among [keys] whose value reads differently on the two screens. */
    fun differing(
        all: Map<String, Any?>,
        keys: Collection<String>,
        isPerScreen: (String) -> Boolean,
    ): Set<String> {
        val cover = screen(all, inner = false, keys, isPerScreen)
        val inner = screen(all, inner = true, keys, isPerScreen)
        val out = LinkedHashSet<String>()
        for (key in keys) {
            if (!isPerScreen(key) || key in LABEL_KEYS) continue
            if (!ScreenEditState.sameValue(effective(cover, key), effective(inner, key))) out += key
        }
        val coverPreset = effective(cover, FoldFolderStyle.KEY_PRESET)
        val innerPreset = effective(inner, FoldFolderStyle.KEY_PRESET)
        if (FoldFolderStyle.KEY_PRESET in keys && isPerScreen(FoldFolderStyle.KEY_PRESET) && coverPreset != innerPreset) {
            val eitherCustom = coverPreset == FoldFolderStyle.PRESET_CUSTOM || innerPreset == FoldFolderStyle.PRESET_CUSTOM
            if (!eitherCustom || out.isNotEmpty()) out += FoldFolderStyle.KEY_PRESET
        }
        return out
    }

    /** One screen's stored values by Folder style key (the inner screen's from its own keys). */
    fun screen(
        all: Map<String, Any?>,
        inner: Boolean,
        keys: Collection<String>,
        isPerScreen: (String) -> Boolean,
    ): Map<String, Any?> {
        val out = HashMap<String, Any?>()
        for (key in keys) {
            val stored = if (inner && isPerScreen(key)) key + ScreenScope.INNER_SUFFIX else key
            if (all.containsKey(stored)) out[key] = all[stored]
        }
        return out
    }

    /** [key]'s value as Folder style reads it from one screen's stored values [p]. */
    fun effective(p: Map<String, Any?>, key: String): Any? = when (key) {
        FoldFolderStyle.KEY_PRESET -> str(p, key) ?: FoldFolderStyle.PRESET_LAWNCHAIR
        FoldFolderStyle.KEY_BASE_PRESET -> basePreset(p)
        FoldFolderStyle.KEY_PLATE_COLOR -> int(p, key) ?: 0
        FoldFolderStyle.KEY_PREVIEW_GRID -> int(p, key) ?: FoldFolderStyle.PREVIEW_PIXEL
        FoldFolderStyle.KEY_MINI_ICON_SCALE -> (float(p, key) ?: 1f).coerceIn(0.5f, 1.5f)
        FoldFolderStyle.KEY_MINI_ICON_SPACING -> (float(p, key) ?: 1f).coerceIn(0.3f, 2f)
        FoldFolderStyle.KEY_PLATE_BLUR -> bool(p, key) ?: true
        FoldFolderStyle.KEY_SHOW_LABEL -> bool(p, key) ?: true
        FoldFolderStyle.KEY_PANEL_COLOR -> int(p, key) ?: 0
        FoldFolderStyle.KEY_PANEL_RADIUS_DP -> int(p, key) ?: -1
        FoldFolderStyle.KEY_PANEL_BLUR -> bool(p, key) ?: true
        FoldFolderStyle.KEY_TITLE_POSITION -> str(p, key) ?: FoldFolderStyle.TITLE_BOTTOM
        FoldFolderStyle.KEY_TITLE_SCALE -> (float(p, key) ?: 1f).coerceIn(0.7f, 2.2f)
        FoldFolderStyle.KEY_ICON_SCALE -> (float(p, key) ?: 1f).coerceIn(0.6f, 1.2f)
        FoldFolderStyle.KEY_ADD_BUTTON -> bool(p, key) ?: false
        FoldFolderStyle.KEY_COLOR_BUTTON -> bool(p, key) ?: false
        FoldFolderStyle.KEY_OPEN_POSITION -> str(p, key) ?: FoldFolderStyle.OPEN_ANCHORED
        FoldFolderStyle.KEY_ICON_SPACING_H, FoldFolderStyle.KEY_ICON_SPACING_V -> (int(p, key) ?: -1).coerceAtMost(64)
        FoldFolderStyle.KEY_SOLID_PLATE -> bool(p, key) ?: isOneUiLook(p)
        FoldFolderStyle.KEY_TITLE_SIZE_SP -> (float(p, key) ?: if (isOneUiLook(p)) 20f else 0f).coerceIn(0f, 40f)
        FoldFolderStyle.KEY_TITLE_WEIGHT -> (int(p, key) ?: if (isOneUiLook(p)) 400 else 0).let { if (it <= 0) 0 else it.coerceIn(100, 900) }
        FoldFolderStyle.KEY_PANEL_WIDTH -> panelWidth(p)
        FoldFolderStyle.KEY_FIT_CONTENTS -> bool(p, key) ?: !(isOneUiLook(p) || panelWidth(p) > 0f)
        else -> p[key]
    }

    private fun basePreset(p: Map<String, Any?>): String {
        str(p, FoldFolderStyle.KEY_BASE_PRESET)?.let { return it }
        val preset = str(p, FoldFolderStyle.KEY_PRESET) ?: FoldFolderStyle.PRESET_LAWNCHAIR
        return when {
            preset != FoldFolderStyle.PRESET_CUSTOM -> preset

            (str(p, FoldFolderStyle.KEY_TITLE_POSITION) ?: FoldFolderStyle.TITLE_BOTTOM) == FoldFolderStyle.TITLE_TOP &&
                (int(p, FoldFolderStyle.KEY_PREVIEW_GRID) ?: FoldFolderStyle.PREVIEW_PIXEL) == FoldFolderStyle.PREVIEW_GRID_2 ->
                FoldFolderStyle.PRESET_ONE_UI

            else -> FoldFolderStyle.PRESET_CUSTOM
        }
    }

    private fun isOneUiLook(p: Map<String, Any?>) = basePreset(p) == FoldFolderStyle.PRESET_ONE_UI

    private fun panelWidth(p: Map<String, Any?>): Float {
        val w = float(p, FoldFolderStyle.KEY_PANEL_WIDTH) ?: if (isOneUiLook(p)) FoldFolderStyle.ONE_UI_PANEL_WIDTH else 0f
        return if (w <= 0f) 0f else w.coerceIn(0.6f, 1f)
    }

    private fun str(p: Map<String, Any?>, key: String) = p[key] as? String
    private fun bool(p: Map<String, Any?>, key: String) = p[key] as? Boolean
    private fun int(p: Map<String, Any?>, key: String) = (p[key] as? Number)?.toInt()
    private fun float(p: Map<String, Any?>, key: String) = (p[key] as? Number)?.toFloat()
}
