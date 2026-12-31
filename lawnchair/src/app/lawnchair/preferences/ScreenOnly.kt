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

package app.lawnchair.preferences

import app.lawnchair.preferences.ScreenScope.Screen

/**
 * Origami: settings that only mean something on one screen (docs/PER_SCREEN_SETTINGS.md,
 * "Settings for one screen only"). Pure logic, no Android, so it's unit tested.
 *
 * One rule for all of them:
 * - **One value.** A screen-only setting is never split per screen ([ScreenScope.isPerScreen] is
 *   false): it has no `__inner` copy, no differs dot, no place in "N settings differ" or the
 *   per-screen sheet, and Match / Copy never touch it.
 * - **Settings shows it for its screen.** With separate settings on, its row is shown only while
 *   Settings edits its screen (the pill, a peek, or the screen in use) and hidden while it edits
 *   the other one ([applies] / [shown]); settings search leaves it out then too. A whole page
 *   that is screen-only (Origami Dock, Look › Unfold animation) stays reachable: it shows an
 *   "Inner screen only" banner with an Edit inner screen button, and its rows dimmed and
 *   untouchable (`ScreenOnlyGate` in the settings UI). With separate settings off there is one
 *   set of settings and everything is shown as usual.
 *
 * A new screen-only setting: add its stored key to [INNER] / [COVER] (or a prefix to
 * [INNER_PREFIXES]), and pass `screenOnly = Screen.INNER` (or COVER) to its row's
 * `OrigamiAnchor` (its settings-search entry gets `shownWhen = OrigamiRowCondition.INNER_SCREEN`),
 * or set `screenOnly` on its `OrigamiPageId`; a row that isn't an `OrigamiAnchor` uses [shown].
 * Existing per-screen values are folded into the one value on the next start ([migration]).
 */
object ScreenOnly {

    /** Stored keys used only on the inner screen. */
    @JvmField
    val INNER: Set<String> = setOf(
        // Look › Unfold animation (Paper unfold plays as the inner screen comes on)
        "pref_foldUnfoldAnimation",
        // Developer options › Unfold motion: the slow unfold and the after-unfold rest check
        "pref_foldSlowUnfold",
        "pref_debugRestCheckToast",
        // Apps › Fold-aware layout: the drawer's two panes either side of the hinge
        "fold_drawer_fold_aware",
        // Glance & Feed › Wide layouts on the inner screen (glance-wide v1)
        "glance_wide_inner",
        // Glance & Feed › Glance width on the inner screen (Normal / Full width)
        "glance_width",
        // Home screen › Dock › Dock style (app.lawnchair.hotseat.HomeDockStyle)
        "pref_foldHomeDockStyle",
    )

    /** Key prefixes (lower case) used only on the inner screen: the whole of Origami Dock. */
    @JvmField
    val INNER_PREFIXES: List<String> = listOf("pref_origamidock")

    /** Stored keys used only on the cover screen. */
    @JvmField
    val COVER: Set<String> = setOf(
        // Apps › Compact rows on the cover screen
        "fold_drawer_compact_cover",
    )

    /** [INNER] and [COVER] by their first names (build b3c8de0). */
    @JvmField
    val INNER_KEYS: Set<String> = INNER

    @JvmField
    val COVER_KEYS: Set<String> = COVER

    /** The one screen [key] is used on, or null when it's used on both. */
    @JvmStatic
    fun screenOf(key: String?): Screen? {
        if (key.isNullOrEmpty()) return null
        val base = key.removeSuffix(ScreenScope.INNER_SUFFIX)
        if (base in INNER) return Screen.INNER
        if (base in COVER) return Screen.COVER
        val lower = base.lowercase()
        if (INNER_PREFIXES.any { lower.startsWith(it) }) return Screen.INNER
        return null
    }

    /** Whether [key] is used on one screen only (so it has one value, never split per screen). */
    @JvmStatic
    fun isScreenOnly(key: String?): Boolean = screenOf(key) != null

    /**
     * Whether a row for [screen] (null: both screens) is live in Settings: always with separate
     * settings off ([enabled] false), else only while Settings edits that screen ([editing]).
     */
    @JvmStatic
    fun applies(screen: Screen?, enabled: Boolean, editing: Screen): Boolean =
        screen == null || !enabled || editing == screen

    /** [applies] for Settings' [ui] state. */
    @JvmStatic
    fun applies(screen: Screen?, ui: ScreenScope.UiState): Boolean = applies(screen, ui.enabled, ui.editing)

    /** Whether Settings shows the setting stored as [key] while editing [editing] (any separate settings). */
    @JvmStatic
    fun shownWhileEditing(key: String, editing: Screen): Boolean = applies(screenOf(key), enabled = true, editing = editing)

    /**
     * Whether Settings shows the setting stored as [key] in [state]: always while the screens share
     * their settings (the switch off), otherwise only while editing [key]'s own screen.
     */
    @JvmStatic
    fun shown(key: String, state: ScreenScope.UiState): Boolean = applies(screenOf(key), state)

    /**
     * Which stored copy wins when [key] becomes screen-only: the inner screen's copy
     * ("key__inner") for an inner-only key that has one ([hasInnerCopy]), else null (keep the
     * key's own, shared value). [migration] applies this to every screen-only key.
     */
    @JvmStatic
    fun promoteFrom(key: String, hasInnerCopy: Boolean): String? =
        if (screenOf(key) == Screen.INNER && hasInnerCopy) key + ScreenScope.INNER_SUFFIX else null

    /**
     * Keys that were per-screen in earlier builds and are now one shared value (not screen-only):
     * the cover's (the key's own) value is kept, as with separate settings off, and the inner
     * screen's copy is dropped. Look's motion rows say "Look applies to both screens".
     */
    @JvmField
    val NOW_SHARED: Set<String> = setOf(
        "folder_animation_speed",
        "closing_app_overlay",
        // Glance & Feed › Glance size › Look: the Glance's plate is one value for both screens
        // (glance-settings v1: the size sheet shows both screens, tagged "Both screens")
        "pref_foldGlanceBoldPlate",
        "pref_foldGlanceBoldPlateFrosted",
    )

    /**
     * [NOW_SHARED] keys that keep "on" from either screen (rather than the cover's value): a plate
     * the user turned on while editing the inner screen stays on.
     */
    @JvmField
    val NOW_SHARED_ANY_ON: Set<String> = setOf("pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted")

    /** What [migration] changes in one store: values to write and keys to remove. */
    data class Plan(val put: Map<String, Any>, val remove: Set<String>) {
        val isEmpty: Boolean get() = put.isEmpty() && remove.isEmpty()
    }

    /**
     * Folds per-screen copies of screen-only (and [NOW_SHARED]) settings in one store's [values]
     * (both screens' keys) into their one value, taking it from the screen it applies to: an
     * inner-only setting takes the inner screen's value when separate settings were on
     * ([enabled]) and the inner screen had one (with them off the inner copy was never read); a
     * cover-only or now-shared one keeps the cover's (its own key). Every `__inner` copy of those
     * keys is removed. Running it again changes nothing.
     */
    @JvmStatic
    fun migration(values: Map<String, Any?>, enabled: Boolean): Plan {
        val put = LinkedHashMap<String, Any>()
        val remove = LinkedHashSet<String>()
        for ((stored, value) in values) {
            if (!stored.endsWith(ScreenScope.INNER_SUFFIX)) continue
            val base = stored.removeSuffix(ScreenScope.INNER_SUFFIX)
            val screen = screenOf(base)
            if (screen == null && base !in NOW_SHARED) continue
            remove += stored
            if (screen == Screen.INNER && enabled && value != null && values[base] != value) put[base] = value
            if (base in NOW_SHARED_ANY_ON && enabled && value == true && values[base] != true) put[base] = true
        }
        return Plan(put, remove)
    }

    /** Marks [compactCoverDecoupling] as done (contains "migrat": never per-screen). */
    const val KEY_COMPACT_COVER_MIGRATED = "fold_drawer_compact_cover_migrated"

    /**
     * "Compact rows on the cover screen" used to work only while "Fold-aware layout" (now inner
     * screen only) was on, on the cover. Now the two are separate, so where fold-aware was off on
     * the cover ([values]' `fold_drawer_fold_aware`, else [foldAwareDefault]) compact rows are
     * turned off, keeping the cover's drawer as it was. Once ([KEY_COMPACT_COVER_MIGRATED]); run
     * before [migration], which may replace fold-aware with the inner screen's value.
     */
    @JvmStatic
    fun compactCoverDecoupling(values: Map<String, Any?>, foldAwareDefault: Boolean): Map<String, Any> {
        if (values[KEY_COMPACT_COVER_MIGRATED] == true) return emptyMap()
        val coverFoldAware = values["fold_drawer_fold_aware"] as? Boolean ?: foldAwareDefault
        val out = LinkedHashMap<String, Any>()
        if (!coverFoldAware) out["fold_drawer_compact_cover"] = false
        out[KEY_COMPACT_COVER_MIGRATED] = true
        return out
    }
}
