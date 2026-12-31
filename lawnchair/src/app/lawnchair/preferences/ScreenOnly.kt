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

/**
 * Origami: settings that only mean something on one screen (the unfolded inner screen, or the
 * cover). They are never split by per-screen settings: one shared value ([ScreenScope.isPerScreen]
 * is false for them), so no "differs" dot and they never count in "N settings differ". Settings
 * shows them while editing their own screen and hides them while editing the other one.
 *
 * A key moved here from a per-screen key keeps the value set for its own screen
 * (PreferenceManager2 promotes "key__inner" to "key" once, see [promoteFrom]).
 */
object ScreenOnly {

    /** Inner-screen-only keys. */
    @JvmField
    val INNER: Set<String> = setOf(
        // glance-wide v1: "Wide layouts on the inner screen" (docs/contracts/glance-wide-v1.md)
        "glance_wide_inner",
        // The built-in Glance's width: one panel, or across both panels of the unfolded screen
        "glance_width",
    )

    /** Cover-screen-only keys. */
    @JvmField
    val COVER: Set<String> = emptySet()

    /** The screen [key] applies to, or null for a setting that applies to both. */
    @JvmStatic
    fun screenOf(key: String?): ScreenScope.Screen? = when (key) {
        null -> null
        in INNER -> ScreenScope.Screen.INNER
        in COVER -> ScreenScope.Screen.COVER
        else -> null
    }

    /** Whether Settings shows [key] while editing [editing]. */
    @JvmStatic
    fun shownWhileEditing(key: String, editing: ScreenScope.Screen): Boolean =
        screenOf(key)?.let { it == editing } ?: true

    /**
     * Whether Settings shows [key] in [state]: always while the screens share their settings (the
     * switch off), otherwise only while editing [key]'s own screen.
     */
    @JvmStatic
    fun shown(key: String, state: ScreenScope.UiState): Boolean =
        !state.enabled || shownWhileEditing(key, state.editing)

    /**
     * Which stored copy wins when a key becomes screen-only: the copy of its own screen when one
     * was set (the inner screen's "key__inner"), else the shared value. Null: keep the shared one.
     */
    @JvmStatic
    fun promoteFrom(key: String, hasInnerCopy: Boolean): String? =
        if (screenOf(key) == ScreenScope.Screen.INNER && hasInnerCopy) key + ScreenScope.INNER_SUFFIX else null
}
