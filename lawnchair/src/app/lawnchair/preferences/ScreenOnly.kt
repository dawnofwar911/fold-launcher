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
import app.lawnchair.preferences.scope.SettingScopes

/**
 * Origami: settings that only mean something on one screen (docs/PER_SCREEN_SETTINGS.md,
 * "Settings for one screen only"). Pure logic, no Android, so it's unit tested.
 *
 * One rule for all of them:
 * - **One value.** A screen-only setting is never split per screen ([ScreenScope.isPerScreen] is
 *   false): it has no `__inner` copy, no differs dot, no place in "N settings differ" or the
 *   per-screen sheet, and Match / Copy never touch it.
 * - **Seen and changed on both screens** (Alex, 1 Jan 2027): its row (or whole page) is shown
 *   and editable on either screen, with a quiet grey hint on the other screen ("Inner screen" /
 *   "Applies to the inner screen", [hintOn]); settings search finds it on either screen. A change
 *   made there writes the one value, exactly as on its own screen. No coloured tag, no dot.
 *
 * A new screen-only setting: add its stored key to [INNER] / [COVER] (or a prefix to
 * [INNER_PREFIXES]), and pass `screenOnly = Screen.INNER` (or COVER) to its row's
 * `OrigamiAnchor` (its settings-search entry gets `shownWhen = OrigamiRowCondition.INNER_SCREEN`),
 * or set `screenOnly` on its `OrigamiPageId`; a row that isn't an `OrigamiAnchor` uses [shown].
 * Existing per-screen values are folded into the one value on the next start ([migration]).
 */
object ScreenOnly {

    /** Stored keys used only on the inner screen (the registry's [SettingScopes.INNER_ONLY]). */
    @JvmField
    val INNER: Set<String> = SettingScopes.INNER_ONLY

    /** Key prefixes (lower case) used only on the inner screen: the whole of Origami Dock. */
    @JvmField
    val INNER_PREFIXES: List<String> = SettingScopes.INNER_ONLY_PREFIXES

    /** Stored keys used only on the cover screen (the registry's [SettingScopes.COVER_ONLY]). */
    @JvmField
    val COVER: Set<String> = SettingScopes.COVER_ONLY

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
     * Whether a row for [screen] (null: both screens) is shown in Settings. On a foldable always
     * (Alex, 1 Jan 2027: "see and edit inner-only settings from the cover"): a screen-only row is
     * shown and editable on both screens, with a grey hint on the other one ([hintOn]). [enabled]
     * and [editing] are kept for callers.
     */
    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun applies(screen: Screen?, enabled: Boolean, editing: Screen): Boolean = true

    /**
     * The rule with the device (pure): on a foldable ([oneScreen] null) every row; on a device
     * that doesn't fold ([FoldDevice.oneScreen]: it has one screen, of that size) a row for both
     * screens or for that screen only, and never a [foldOnly] one ([FoldDevice.FOLD_ONLY_KEYS]).
     */
    @JvmStatic
    fun appliesOn(screen: Screen?, oneScreen: Screen?, foldOnly: Boolean = false): Boolean =
        oneScreen == null || (!foldOnly && (screen == null || screen == oneScreen))

    /** [applies] for Settings' [ui] state, on this device. */
    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun applies(screen: Screen?, ui: ScreenScope.UiState): Boolean = appliesOn(screen, FoldDevice.oneScreen())

    /** Whether Settings shows the setting stored as [key] while editing [editing], on this device. */
    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun shownWhileEditing(key: String, editing: Screen): Boolean = shownOn(key, FoldDevice.oneScreen())

    /** Whether Settings shows the setting stored as [key] in [state], on this device. */
    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun shown(key: String, state: ScreenScope.UiState): Boolean = shownOn(key, FoldDevice.oneScreen())

    /** [appliesOn] for the setting stored as [key] (pure). */
    @JvmStatic
    fun shownOn(key: String, oneScreen: Screen?): Boolean =
        appliesOn(screenOf(key), oneScreen, foldOnly = ScreenScope.baseKeyOf(key) in FoldDevice.FOLD_ONLY_KEYS)

    /**
     * The screen a row's grey hint names while Settings is on [editing]: [screen] when the row is
     * used on one screen only and that is the other screen ("Inner screen" on the cover, "Cover
     * screen" on the inner one), else null (no hint: a row for both screens, or on its own screen).
     * Never on a device that doesn't fold ([oneScreen] set): it has one screen.
     */
    @JvmStatic
    fun hintOn(screen: Screen?, editing: Screen, oneScreen: Screen? = null): Screen? =
        if (oneScreen == null && screen != null && screen != editing) screen else null

    /** [hintOn] for Settings' [ui] state, on this device. */
    @JvmStatic
    fun hintOn(screen: Screen?, ui: ScreenScope.UiState): Screen? = hintOn(screen, ui.editing, FoldDevice.oneScreen())

    /** [hintOn] for the setting stored as [key]. */
    @JvmStatic
    fun hintFor(key: String, ui: ScreenScope.UiState): Screen? = hintOn(screenOf(key), ui)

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
        // The Glance's plate was here (one value for both screens) until 31 Dec 2026: it is per
        // screen now (GlancePlateSplit), so its inner copies are kept
    )

    /**
     * [NOW_SHARED] keys that keep "on" from either screen (rather than the cover's value): a plate
     * the user turned on while editing the inner screen stays on.
     */
    @JvmField
    val NOW_SHARED_ANY_ON: Set<String> = emptySet()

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
