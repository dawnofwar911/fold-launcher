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

package app.lawnchair.ui.preferences.destinations

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.Preferences
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.folderstyle.FoldFolderStyleValues
import app.lawnchair.gestures.config.GestureHandlerConfig
import app.lawnchair.hotseat.HotseatMode
import app.lawnchair.predictions.PredictionMode
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenEditState
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.glance.app.EgGlanceGating
import app.lawnchair.smartspace.glance.app.EgGlanceState
import app.lawnchair.smartspace.model.SmartspaceMode
import app.lawnchair.util.kotlinxJson
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Origami: which settings differ between the cover and the inner screen, as Settings shows them:
 * the count in the caption, the dots on rows (and on the rows that lead to them), the dot's
 * tooltip with the other screen's value, and the per-screen sheet's list with both values and
 * Match. Only while "Separate settings for each screen" is on.
 *
 * A setting is a stored key the Settings pages give a control to ([OrigamiSettingsKeys]), plus
 * the two settings that are always kept per fold state as a pair of keys ([PAIRS]: dock icons and
 * drawer columns), counted under the cover's key.
 */
internal object OrigamiDiffers {

    /** Cover key -> inner key of the settings kept per fold state in two keys of their own. */
    val PAIRS: Map<String, String> = mapOf(
        "pref_hotseatColumns" to "pref_hotseatColumnsUnfolded",
        "drawer_columns" to "drawer_columns_unfolded",
    )

    /**
     * The settings (stored keys) whose values read differently on the two screens now; [dataStore]:
     * the DataStore's stored values to compare (the latest the caller has; the cached ones when
     * null). A setting set back to the other screen's value no longer differs, whether or not the
     * screen keeps a key of its own for it.
     */
    fun differing(context: Context, dataStore: Preferences? = null): Set<String> {
        if (!ScreenScope.isSeparate()) return emptySet()
        val out = ScreenScope.differingKeys(dataStore).filterTo(LinkedHashSet()) { it in OrigamiSettingsKeys.byKey }
        // Enhanced Glance hosting settings are hidden (upstream value used) while it isn't the source
        if (!EgGlanceState.isActive(context)) out.removeAll(EgGlanceGating.EG_ONLY_KEYS)
        if (isFoldableDevice) {
            // Their inner copy does nothing on the two-panel home (SettingScopes.NO_EFFECT_ON_INNER)
            out.removeAll(app.lawnchair.preferences.scope.SettingScopes.NO_EFFECT_ON_INNER)
            for (cover in PAIRS.keys) {
                val coverValue = valueOf(context, cover, ScreenScope.Screen.COVER)
                val innerValue = valueOf(context, cover, ScreenScope.Screen.INNER)
                if (!ScreenEditState.sameValue(coverValue, innerValue)) out += cover
            }
        }
        return out
    }

    /** Whether [key] is always kept per fold state (a pair), whatever the switch says. */
    fun isPair(key: String): Boolean = key in PAIRS

    /** [key]'s value on [screen] (null when unset there and its default isn't known). */
    fun valueOf(context: Context, key: String, screen: ScreenScope.Screen): Any? {
        if (key in PAIRS) {
            val idp = InvariantDeviceProfile.INSTANCE.get(context)
            return when (key) {
                "pref_hotseatColumns" -> {
                    val prefs = PreferenceManager.getInstance(context)
                    if (screen == ScreenScope.Screen.COVER) prefs.hotseatColumns.get() else prefs.hotseatColumnsUnfolded.get()
                }

                else -> {
                    val prefs2 = PreferenceManager2.getInstance(context)
                    val pref = if (screen == ScreenScope.Screen.COVER) prefs2.drawerColumns else prefs2.drawerColumnsUnfolded
                    runCatching { pref.firstCached(gridOption = idp.closestProfile) }.getOrNull()
                }
            }
        }
        val stored = ScreenScope.keyFor(key, screen)
        val launcher = LauncherPrefs.getPrefs(context).all
        if (launcher.containsKey(stored)) return launcher[stored]
        val prefs = PreferenceManager.getInstance(context)
        // IdpIntPref has no single default (the grid's own); its stored -1 stands for it
        prefs.prefsMap[key]?.let { pref -> return runCatching { pref.defaultValue }.getOrElse { pref.storedDefault() } }
        if (key in FoldFolderStyle.ALL_KEYS) {
            // What Folder style reads there, the look's defaults included (as the dots compare it)
            val values = FoldFolderStyleValues.screen(
                FoldFolderStyle.rawPrefs(context).all,
                inner = screen == ScreenScope.Screen.INNER,
                keys = FoldFolderStyle.ALL_KEYS,
                isPerScreen = ScreenScope::isPerScreen,
            )
            return FoldFolderStyleValues.effective(values, key)
        }
        val prefs2 = PreferenceManager2.getInstance(context)
        val raw = prefs2.getRawCachedPreferences().asMap()
        return raw.entries.firstOrNull { it.key.name == stored }?.value ?: prefs2.defaultsByKeyName[key]
    }

    /** How [key]'s [value] reads ("90%", "On", "Notifications", "Default"). */
    fun format(context: Context, key: String, value: Any?): String {
        val row = OrigamiSettingsKeys.byKey[key]
        val kind = row?.kind ?: OrigamiSettingsKeys.Kind.TEXT
        val unit = row?.unit.orEmpty()
        // A choice stored by its id ("lawnchair", "google_search") reads as its own option label
        // ("Origami", "Google search bar"), never the id prettified (build 385: "Cover Lawnchair")
        modeLabel(key, value)?.let { return context.getString(it) }
        return when (value) {
            null -> context.getString(R.string.origami_value_default)

            is Boolean -> context.getString(if (value) R.string.origami_on else R.string.origami_off)

            is Float -> {
                // Search bar width: its choices are below 0 (Automatic, Dock, Home grid)
                if (key == "fold_dock_search_width_factor" && value <= 0f) {
                    return context.getString(
                        when {
                            value < -2.5f -> R.string.origami_value_auto
                            value < -1.5f -> R.string.fold_dock_search_width_dock
                            else -> R.string.fold_dock_search_width_grid
                        },
                    )
                }
                val percent = kind == OrigamiSettingsKeys.Kind.PERCENT || "factor" in key || "scale" in key
                when {
                    percent -> context.getString(R.string.n_percent, (value * 100).roundToInt())
                    abs(value - value.roundToInt()) < 0.001f -> withUnit(value.roundToInt().toString(), unit)
                    else -> withUnit(String.format(Locale.getDefault(), "%.1f", value), unit)
                }
            }

            is Int -> when {
                kind == OrigamiSettingsKeys.Kind.COLOR && value == 0 -> context.getString(R.string.origami_value_default)

                kind == OrigamiSettingsKeys.Kind.COLOR -> String.format(Locale.ROOT, "#%06X", value and 0xFFFFFF)

                // -1: worked out from the grid or the look (Folder style's spacing and corners)
                value == -1 -> context.getString(R.string.origami_value_auto)

                else -> withUnit(value.toString(), unit)
            }

            is Long -> withUnit(value.toString(), unit)

            is String -> when (kind) {
                OrigamiSettingsKeys.Kind.GESTURE ->
                    runCatching { kotlinxJson.decodeFromString(GestureHandlerConfig.serializer(), value).getLabel(context) }
                        .getOrElse { pretty(value) }

                OrigamiSettingsKeys.Kind.FOLDER_PRESET -> context.getString(
                    when (value) {
                        FoldFolderStyle.PRESET_PIXEL -> R.string.fold_folder_preset_pixel
                        FoldFolderStyle.PRESET_ONE_UI -> R.string.fold_folder_preset_oneui
                        FoldFolderStyle.PRESET_LAWNCHAIR -> R.string.fold_folder_preset_lawnchair
                        else -> R.string.fold_folder_preset_custom
                    },
                )

                OrigamiSettingsKeys.Kind.COLOR -> when {
                    value == "default" -> context.getString(R.string.origami_value_default)
                    value.startsWith("custom") -> context.getString(R.string.origami_value_custom)
                    else -> pretty(value)
                }

                else -> pretty(value)
            }

            is Set<*> -> value.size.toString()

            // A DataStore preference's typed default (an enum, a colour option)
            is Enum<*> -> pretty(value.name)

            else -> pretty(value.toString())
        }
    }

    /**
     * The option label of a mode setting whose stored id is upstream's (the "lawnchair" id is
     * Origami's own option: its label is overridden to "Origami" in fold/res). Ids stay as stored.
     */
    internal fun modeLabel(key: String, value: Any?): Int? = when (value) {
        is HotseatMode -> value.nameResourceId
        is SmartspaceMode -> value.nameResourceId
        is PredictionMode -> value.nameResourceId
        is String -> when (key) {
            "hotseat_mode" -> HotseatMode.fromString(value).nameResourceId
            "smartspace_mode" -> SmartspaceMode.fromString(value).nameResourceId
            "prediction_mode" -> PredictionMode.fromString(value).nameResourceId
            else -> null
        }
        else -> null
    }

    private fun withUnit(number: String, unit: String) = if (unit.isEmpty()) number else "$number $unit"

    /** "anchored" -> "Anchored", "system_accent" -> "System accent". */
    private fun pretty(value: String): String {
        val words = value.substringAfterLast('.').replace('_', ' ').replace('-', ' ').trim()
        if (words.isEmpty()) return value
        return words.lowercase(Locale.getDefault()).replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }

    /** [key]'s value on the screen being edited and on the other one, formatted. */
    fun values(context: Context, key: String, editing: ScreenScope.Screen): Pair<String, String> {
        val other = if (editing == ScreenScope.Screen.COVER) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER
        return format(context, key, valueOf(context, key, editing)) to format(context, key, valueOf(context, key, other))
    }

    /**
     * Match: [keys] take the value they have on [from] on the other screen too. Pairs are set
     * through their preferences; the rest is copied by [ScreenScope.copyKeys].
     */
    fun match(context: Context, scope: CoroutineScope, keys: Collection<String>, from: ScreenScope.Screen) {
        val app = context.applicationContext
        val (pairs, rest) = keys.partition { it in PAIRS }
        for (cover in pairs) {
            val value = valueOf(app, cover, from) as? Int ?: continue
            when (cover) {
                "pref_hotseatColumns" -> {
                    val prefs = PreferenceManager.getInstance(app)
                    // The inner screen's dock never has fewer icons than the cover's
                    if (from == ScreenScope.Screen.COVER) {
                        prefs.hotseatColumnsUnfolded.set(value)
                    } else {
                        prefs.hotseatColumns.set(value)
                    }
                }

                else -> scope.launch {
                    val prefs2 = PreferenceManager2.getInstance(app)
                    val grid = InvariantDeviceProfile.INSTANCE.get(app).closestProfile
                    val target = if (from == ScreenScope.Screen.COVER) prefs2.drawerColumnsUnfolded else prefs2.drawerColumns
                    target.set(value, grid)
                }
            }
        }
        if (rest.isNotEmpty()) {
            ScreenScope.copyKeys(app, rest, from) { ok ->
                if (!ok) Toast.makeText(app, R.string.origami_per_screen_copy_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** The settings that differ between the screens now, kept up to date as settings change. */
internal val LocalOrigamiDiffering = compositionLocalOf<State<Set<String>>?> { null }

/**
 * Follows every store a setting lives in (launcher SharedPreferences, Folder style, the
 * DataStore) and the per-screen switch, and gives the settings that differ between the screens.
 */
@Composable
internal fun rememberOrigamiDiffering(): State<Set<String>> {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> version++ }
        val launcherPrefs = LauncherPrefs.getPrefs(context)
        val folderPrefs = FoldFolderStyle.rawPrefs(context)
        launcherPrefs.registerOnSharedPreferenceChangeListener(listener)
        folderPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            launcherPrefs.unregisterOnSharedPreferenceChangeListener(listener)
            folderPrefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val raw = remember(context) { PreferenceManager2.getInstance(context).rawPreferencesFlow() }.collectAsState(initial = null)
    val ui = ScreenScope.uiState.collectAsState()
    return remember(context) {
        derivedStateOf {
            // Read so the set is worked out again whenever one of them changes
            version
            ui.value.enabled
            // The DataStore's values as they just changed: PreferenceManager2's cached copy is
            // updated by a collector of its own, which may run after this one, so comparing the
            // cached copy could keep the dot of a setting just set back to the other screen's
            OrigamiDiffers.differing(context, raw.value)
        }
    }
}

/** The differing settings from the page's [LocalOrigamiDiffering], or worked out here. */
@Composable
internal fun origamiDiffering(): Set<String> {
    val provided = LocalOrigamiDiffering.current
    if (provided != null) return provided.value
    return rememberOrigamiDiffering().value
}
