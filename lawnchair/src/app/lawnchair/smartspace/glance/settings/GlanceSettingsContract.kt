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

package app.lawnchair.smartspace.glance.settings

/**
 * Origami: glance-settings v1 (docs/contracts/glance-settings-v1.md), the names both apps use to
 * show the At a Glance settings together. Mirrors origami-core's `GlanceSettings` (core PR, not
 * tagged yet): Origami keeps its own copy until its core pin moves past it, so nothing here needs
 * a new core release. Every name is additive to glance-wide v1; nothing in v1 changes meaning.
 *
 * Two directions, both over ContentResolver.call (no binder: either app's settings run while the
 * Glance isn't bound):
 * - Enhanced Glance -> Origami: EG's provider at `<EG package>.glancesettings` answers
 *   [METHOD_GET_SETTINGS] (a typed schema of the options that decide its layout, with their
 *   values and, per option, the Glance size it needs) and [METHOD_SET_SETTING]. Origami renders
 *   them natively on its At a Glance page while it hosts EG.
 * - Origami -> Enhanced Glance: Origami's existing `glancehost` provider adds [KEY_HOST_SETTINGS]
 *   to its getHost reply (and answers [METHOD_GET_HOST_SETTINGS]): the host-owned values (rows,
 *   width, placement, plate) with the screen each applies to, so EG shows them read-only with a
 *   "Change in Origami" link ([ACTION_OPEN_GLANCE_SETTINGS]) and asks for a bigger Glance with
 *   [ACTION_REQUEST_GLANCE_SIZE] (Origami always asks the user first; Undo applies).
 */
object GlanceSettingsContract {
    const val CONTRACT = "glance-settings"
    const val VERSION = 1

    // ---- Enhanced Glance's provider (EG -> Origami) ----
    /** Appended to Enhanced Glance's package: `content://<package>.glancesettings`. */
    const val AUTHORITY_SUFFIX = ".glancesettings"
    const val METHOD_GET_SETTINGS = "getSettings"
    const val METHOD_SET_SETTING = "setSetting"

    /** Explicit broadcast from EG to the host package when a value in the schema changed. */
    const val ACTION_SETTINGS_CHANGED = "dev.dawnofwar911.enhancedglance.action.GLANCE_SETTINGS_CHANGED"

    /** Opens Enhanced Glance's own settings at [EXTRA_SECTION] (a schema section id or a link target). */
    const val ACTION_OPEN_EG_SETTINGS = "dev.dawnofwar911.enhancedglance.action.OPEN_GLANCE_SETTINGS"

    const val KEY_VERSION = "version"
    const val KEY_CONTRACT = "contract"
    const val KEY_CONTRACT_VERSION = "contractVersion"
    const val KEY_HOST = "host"
    const val KEY_REVISION = "revision"
    const val KEY_SECTIONS = "sections"

    // section
    const val KEY_ID = "id"
    const val KEY_TITLE = "title"
    const val KEY_SUMMARY = "summary"
    const val KEY_ITEMS = "items"

    // item
    const val KEY_KEY = "key"
    const val KEY_TYPE = "type"
    const val KEY_VALUE = "value"
    const val KEY_ENABLED = "enabled"
    const val KEY_SCREEN = "screen"
    const val KEY_OPTIONS = "options"
    const val KEY_TARGET = "target"
    const val KEY_REQUIRES = "requires"
    const val KEY_FALLBACK = "fallback"

    const val TYPE_CHOICE = "choice"
    const val TYPE_SWITCH = "switch"
    const val TYPE_LINK = "link"
    const val TYPE_INFO = "info"

    // requires
    const val KEY_MIN_WIDTH_DP = "minWidthDp"
    const val KEY_MIN_HEIGHT_DP = "minHeightDp"
    const val KEY_SURFACE = "surface"

    // setSetting reply
    const val KEY_OK = "ok"
    const val KEY_ERROR = "error"
    const val ERROR_UNKNOWN_KEY = "unknown_key"
    const val ERROR_BAD_VALUE = "bad_value"
    const val ERROR_NOT_ALLOWED = "not_allowed"

    // ---- Origami's host settings (Origami -> EG), additive to glancehost getHost ----
    const val METHOD_GET_HOST_SETTINGS = "getHostSettings"
    /** Top-level getHost key: the glance-settings version Origami speaks (absent on older Origami). */
    const val KEY_SETTINGS_VERSION = "settingsVersion"
    const val KEY_HOST_SETTINGS = "hostSettings"
    const val KEY_ROWS = "rows"
    const val KEY_MAX_ROWS = "maxRows"
    const val KEY_WIDTH = "width"
    const val KEY_PLACEMENT = "placement"
    const val KEY_PLATE = "plate"
    const val KEY_PLATE_FROSTED = "plateFrosted"
    const val KEY_WIDE_ALLOWED = "wideAllowed"
    const val KEY_CAN_RESIZE = "canResize"
    const val KEY_IS_HOME = "isDefaultHome"
    /** Bundle: host setting key -> [SCREEN_BOTH] / [SCREEN_INNER] / [SCREEN_COVER]. */
    const val KEY_SCREENS = "screens"

    const val SCREEN_BOTH = "both"
    const val SCREEN_INNER = "inner"
    const val SCREEN_COVER = "cover"

    const val WIDTH_NORMAL = "normal"
    const val WIDTH_FULL = "full"

    /**
     * Opens Origami's settings at [EXTRA_SECTION]: [SECTION_SIZE], [SECTION_LOOK], [SECTION_PLACEMENT],
     * [SECTION_LAYOUT] (At a Glance) or [SECTION_GLASS] (Look › Glass & blur). Unknown: Glance & Feed.
     */
    const val ACTION_OPEN_GLANCE_SETTINGS = "dev.dawnofwar911.origami.action.OPEN_GLANCE_SETTINGS"

    /**
     * Asks Origami for a bigger Glance. Extras: [KEY_MIN_WIDTH_DP] / [KEY_MIN_HEIGHT_DP] (floats,
     * what the layout needs) and/or [KEY_ROWS] / [KEY_WIDTH] (a size the caller worked out), and
     * [EXTRA_REASON] (the layout's name, shown to the user). Origami shows a confirmation; only a
     * tap on it changes the size. Result: RESULT_OK with [KEY_ROWS] / [KEY_WIDTH] applied, else
     * RESULT_CANCELED (declined, already big enough, or can't fit).
     */
    const val ACTION_REQUEST_GLANCE_SIZE = "dev.dawnofwar911.origami.action.REQUEST_GLANCE_SIZE"
    const val EXTRA_SECTION = "section"
    const val EXTRA_REASON = "reason"

    const val SECTION_SIZE = "size"
    const val SECTION_LOOK = "look"
    const val SECTION_PLACEMENT = "placement"
    const val SECTION_LAYOUT = "layout"

    /**
     * Look › Glass & blur (origami-core v0.6.0 `GlanceSettings.SECTION_GLASS`): Enhanced Feed's
     * "Glass and texture · Set in Origami" row. Sent only when the overlay extras carry
     * `GlassKeys.KEY_SETTINGS_LINK` (FeedGlassExtras).
     */
    const val SECTION_GLASS = dev.dawnofwar911.core.protocol.GlanceSettings.SECTION_GLASS
}
