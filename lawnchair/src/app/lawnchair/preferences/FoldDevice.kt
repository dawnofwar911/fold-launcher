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

import android.content.res.Resources
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import app.lawnchair.preferences.ScreenScope.Screen
import com.android.launcher3.InvariantDeviceProfile

/**
 * Origami: whether this device folds (a cover and an inner screen), the one check every fold
 * option asks (docs/PER_SCREEN_SETTINGS.md, "Phones that don't fold"; DESIGN.md 4.7).
 *
 * A foldable is what Launcher3 calls [InvariantDeviceProfile.TYPE_MULTI_DISPLAY] (the default
 * display has both a phone-sized and a tablet-sized state, DisplayController), or hardware that
 * [app.lawnchair.util.FoldHardware] has ever seen fold (hinge feature or sensor, a foldable device
 * state, a folding feature, two panel sizes) - whatever Launcher3's type says now, so a real
 * foldable is never downgraded to a phone (2 Jan 2027: Look › Fold animations showed the phone
 * description on Alex's Fold8). A phone that doesn't fold, a tablet, a flip phone (its outside
 * screen never runs the launcher) and a desktop are not. Decisions are logged under "FoldDevice".
 *
 * On a device that doesn't fold everything is one screen ([oneScreen]):
 * - Settings hides every fold option (Same settings on both screens, the per-screen caption and
 *   sheet, Fold-aware layout, Compact rows on the cover screen, the inner screen's Dock style,
 *   Glance width on the inner screen, Unfold animation, the unfold developer rows, Force screen
 *   profile), and search leaves them out. Settings for the other size of screen are hidden too,
 *   and no row carries an "Inner screen" / "Cover screen" hint.
 * - Per-screen settings read the cover's (shared) values ([ScreenScope] is never separate).
 * - Stored values are never changed: a backup from a foldable keeps its inner copies.
 *
 * Developer options › Act as a phone that doesn't fold ([KEY_ACT_NOT_FOLDABLE]) makes a foldable
 * take this path, for testing; it only counts while Developer options is shown.
 */
object FoldDevice {

    /** Developer options › Act as a phone that doesn't fold (launcher SharedPreferences, shared). */
    const val KEY_ACT_NOT_FOLDABLE = "pref_debugActNotFoldable"

    /** [KEY_ACT_NOT_FOLDABLE] while Developer options is shown; kept by [ScreenScope] from the stored values. */
    @Volatile
    @JvmStatic
    var actNotFoldable: Boolean = false

    const val TAG = "FoldDevice"

    /**
     * The rule (pure): Launcher3's device type says it folds or the hardware has been seen to fold
     * ([hardwareSeen]), and the developer option isn't on.
     */
    @JvmStatic
    fun decide(deviceType: Int, hardwareSeen: Boolean, actNotFoldable: Boolean): Boolean =
        !actNotFoldable && (hardwareSeen || deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY)

    /**
     * [app.lawnchair.util.FoldHardware] has seen this hardware fold ([onHardwareFolds]; [ScreenScope]
     * asks at start, before Launcher3 has a device type). Never goes back to false.
     */
    @Volatile
    @JvmStatic
    var hardwareSeen: Boolean = false
        private set

    @Volatile private var lastType: Int? = null
    @Volatile private var lastFoldable: Boolean? = null
    private val listeners = CopyOnWriteArrayList<Runnable>()

    /**
     * Launcher3 has (re)worked out the device type ([InvariantDeviceProfile.deviceType], each
     * device profile): [addListener]s run when whether it folds changed since they last heard.
     */
    @JvmStatic
    fun onDeviceType(type: Int) {
        if (lastType != type) {
            lastType = type
            Log.d(TAG, "device type $type (multi-display ${type == InvariantDeviceProfile.TYPE_MULTI_DISPLAY}), hardware seen folding $hardwareSeen: foldable $isFoldable")
        }
        changed("device type $type")
    }

    /** The hardware folds ([app.lawnchair.util.FoldHardware]): from now on this device is a foldable. */
    @JvmStatic
    fun onHardwareFolds() {
        if (hardwareSeen) return
        hardwareSeen = true
        changed("hardware folds")
    }

    private fun changed(reason: String) {
        val was = lastFoldable
        val now = isFoldable
        lastFoldable = now
        if (was != null && was != now) {
            Log.d(TAG, "foldable $was -> $now ($reason)")
            listeners.forEach { runCatching { it.run() } }
        }
    }

    /** [listener] runs when whether this device folds changes ([onDeviceType]). */
    @JvmStatic
    fun addListener(listener: Runnable) {
        listeners.addIfAbsent(listener)
    }

    /** Whether the hardware folds, whatever the developer option says (that option's own row). */
    @JvmStatic
    val hardwareFolds: Boolean get() = testDevice?.foldable ?: decide(InvariantDeviceProfile.deviceType, hardwareSeen, actNotFoldable = false)

    /**
     * Tests only: the device to act as (whether it folds, and the size of its one screen when it
     * doesn't), instead of Launcher3's device type and the system's screen. Null: the real one.
     */
    data class TestDevice(val foldable: Boolean, val oneScreen: Screen = Screen.COVER)

    @Volatile
    @JvmStatic
    var testDevice: TestDevice? = null

    /** Whether this device folds (cover and inner screen). */
    @JvmStatic
    val isFoldable: Boolean get() = testDevice?.let { it.foldable && !actNotFoldable }
        ?: decide(InvariantDeviceProfile.deviceType, hardwareSeen, actNotFoldable).also {
            // What readers saw first, so a later change ([onDeviceType], [onHardwareFolds]) tells them
            if (lastFoldable == null) lastFoldable = it
        }

    /**
     * Settings that only mean something on a phone that folds, whatever the size of the screen:
     * hidden on every other device (their rows, and search), values kept. The rest of the
     * screen-only settings (Origami Dock, Wide layouts on the inner screen) work on any screen of
     * that size, so a tablet keeps them ([ScreenOnly.applies]).
     */
    @JvmField
    val FOLD_ONLY_KEYS: Set<String> = setOf(
        // Look › Unfold animation and Developer options › Unfold motion
        "pref_foldUnfoldAnimation", "pref_foldSlowUnfold", "pref_debugRestCheckToast",
        // App drawer › Fold-aware layout (panes either side of the hinge), Compact rows on the cover screen
        "fold_drawer_fold_aware", "fold_drawer_compact_cover",
        // Glance › Glance width on the inner screen (one half of the unfolded screen, or both)
        "glance_width",
        // Home screen › Dock › Dock style on the inner screen, and each style's options
        "pref_foldHomeDockStyle", "pref_foldHomeDockInlineSearch", "pref_foldHomeDockRestOneRow",
        "pref_foldHomeDockTrayApps", "pref_foldHomeDockTrayRecents", "pref_foldHomeDockTrayFolders",
        "pref_foldHomeDockSplitRecents",
    )

    /** Which size of screen a device that doesn't fold has: 600 dp and up is the inner screen's size. */
    @JvmStatic
    fun oneScreenOf(smallestWidthDp: Int): Screen = if (smallestWidthDp >= 600) Screen.INNER else Screen.COVER

    /**
     * The one screen of a device that doesn't fold (by its size), or null on a foldable: settings
     * used on one screen only show only when it is this one.
     */
    @JvmStatic
    fun oneScreen(): Screen? = when {
        isFoldable -> null
        else -> testDevice?.oneScreen
            ?: oneScreenOf(runCatching { Resources.getSystem().configuration.smallestScreenWidthDp }.getOrDefault(0))
    }
}
