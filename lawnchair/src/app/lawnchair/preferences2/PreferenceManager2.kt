/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.preferences2

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.lawnchair.animation.FolderAnimationSpeed
import app.lawnchair.data.Converters
import app.lawnchair.font.FontCache
import app.lawnchair.gestures.config.GestureHandlerConfig
import app.lawnchair.gestures.handlers.SleepMode
import app.lawnchair.gestures.type.GestureType
import app.lawnchair.hotseat.HotseatMode
import app.lawnchair.icons.CustomAdaptiveIconDrawable
import app.lawnchair.icons.shape.IconShape
import app.lawnchair.icons.shape.IconShapeManager
import app.lawnchair.predictions.PredictionMode
import app.lawnchair.preferences.PreferenceManager as LawnchairPreferenceManager
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.SettingsBPlusMigration
import app.lawnchair.qsb.providers.QsbSearchProvider
import app.lawnchair.search.algorithms.LawnchairSearchAlgorithm
import app.lawnchair.search.algorithms.engine.provider.web.WebSearchProvider
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.model.SmartspaceCalendar
import app.lawnchair.smartspace.model.SmartspaceMode
import app.lawnchair.smartspace.model.SmartspaceTimeFormat
import app.lawnchair.theme.color.ColorMode
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.ColorStyle
import app.lawnchair.ui.popup.LauncherOptionsPopup
import app.lawnchair.ui.popup.toOptionOrderString
import app.lawnchair.ui.preferences.components.HiddenAppsInSearch
import app.lawnchair.ui.preferences.data.liveinfo.LiveInformationManager
import app.lawnchair.util.OrigamiLook
import app.lawnchair.util.kotlinxJson
import app.lawnchair.views.overlay.FullScreenOverlayMode
import com.android.launcher3.BuildConfig
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.InvariantDeviceProfile.INDEX_DEFAULT
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherPrefs.Companion.ENABLE_TWOLINE_ALLAPPS_TOGGLE
import com.android.launcher3.R
import com.android.launcher3.Workspace
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.graphics.ThemeManager as L3ThemeManager
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DynamicResource
import com.android.launcher3.util.SafeCloseable
import com.patrykmichalik.opto.core.PreferenceManager
import com.patrykmichalik.opto.core.firstBlocking
import com.patrykmichalik.opto.core.setBlocking
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

@LauncherAppSingleton
class PreferenceManager2 @Inject constructor(
    @ApplicationContext private val context: Context,
) : PreferenceManager,
    SafeCloseable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val resourceProvider = DynamicResource.provider(context)
    private var liveInformationManager: LiveInformationManager =
        LiveInformationManager.getInstance(context)

    private fun idpPreference(
        key: Preferences.Key<Int>,
        defaultSelector: InvariantDeviceProfile.GridOption.() -> Int,
        onSet: (Int) -> Unit = {},
    ): IdpPreference = IdpPreference(
        key = key,
        defaultSelector = defaultSelector,
        preferencesDataStore = preferencesDataStore,
        onSet = onSet,
    )

    // Fold: the DataStore itself, and the view every preference uses: the cover and the inner
    // screen each get their own values when "Separate settings for cover and inner screen" is
    // on (see ScreenScope); with it off the view is the DataStore as it is.
    private val rawDataStore: DataStore<Preferences> = context.preferencesDataStore.also {
        ScreenScope.init(context)
    }

    override val preferencesDataStore: DataStore<Preferences> = ScopedPreferencesDataStore(rawDataStore)

    // Fold: the stored values; getCachedPreferences gives the current screen's view of them.
    // Settings used on one screen only are folded into their one value first (ScreenOnly).
    @Volatile
    private var cachedPreferences: Preferences = runBlocking {
        runCatching { migrateScreenOnly() }.onFailure { Log.e("FoldScreenScope", "screen-only migration failed", it) }
        rawDataStore.data.first()
    }

    /**
     * Fold: settings used on one screen only ([ScreenOnly]) keep one value: per-screen copies are
     * folded into it from the screen it applies to, and (once) compact cover rows stop depending
     * on the now inner-only fold-aware layout ([ScreenOnly.compactCoverDecoupling]).
     */
    private suspend fun migrateScreenOnly() {
        val before = rawDataStore.data.first().asMap().entries.associate { it.key.name to it.value }
        val needsDecoupling = before[ScreenOnly.KEY_COMPACT_COVER_MIGRATED] != true
        val plan = ScreenOnly.migration(before, ScreenScope.isEnabled())
        if (plan.isEmpty && !needsDecoupling) return
        val foldAwareDefault = OrigamiLook.usesOrigamiDefaults(context)
        rawDataStore.edit { prefs ->
            val byName = prefs.asMap().entries.associate { it.key.name to it }
            with(ScreenScope) {
                // Before the fold-aware value can become the inner screen's
                val values = byName.mapValues { it.value.value }
                for ((name, value) in ScreenOnly.compactCoverDecoupling(values, foldAwareDefault)) {
                    byName[name]?.let { prefs.remove(it.key) }
                    prefs.putRaw(name, value)
                }
                for (name in plan.remove) byName[name]?.let { prefs.remove(it.key) }
                for ((name, value) in plan.put) {
                    byName[name]?.let { prefs.remove(it.key) }
                    prefs.putRaw(name, value)
                }
            }
        }
        if (!plan.isEmpty) Log.d("FoldScreenScope", "screen-only settings: one value for ${plan.remove.map(ScreenScope::baseKeyOf)}")
    }

    fun getCachedPreferences(): Preferences = ScreenScope.viewOf(cachedPreferences)

    /** Fold: the stored values with both screens' keys (see [ScreenScope]). */
    fun getRawCachedPreferences(): Preferences = cachedPreferences

    /** Fold: the stored values with both screens' keys, as they change (the Settings pill's dot). */
    fun rawPreferencesFlow(): Flow<Preferences> = rawDataStore.data

    /**
     * Fold: copies every per-screen value to the inner screen's key, and removes the inner key of
     * each per-screen value that isn't set (so it reads as the default there too).
     */
    internal suspend fun copyCoverToInner() {
        rawDataStore.edit { prefs ->
            val snapshot = prefs.asMap().toMap()
            for (key in snapshot.keys) {
                val name = key.name
                if (name.endsWith(ScreenScope.INNER_SUFFIX) && ScreenScope.isPerScreen(ScreenScope.baseKeyOf(name))) {
                    prefs.remove(key)
                }
            }
            with(ScreenScope) {
                for ((key, value) in snapshot) {
                    if (ScreenScope.isPerScreen(key.name)) prefs.putRaw(key.name + ScreenScope.INNER_SUFFIX, value)
                }
            }
        }
    }

    /**
     * Origami: each preference's stored key name -> its default value (typed, as the preference
     * reads it), for Settings' per-screen sheet to show a setting that isn't set on a screen.
     */
    internal val defaultsByKeyName: Map<String, Any?> by lazy {
        javaClass.declaredFields.mapNotNull { field ->
            runCatching {
                field.isAccessible = true
                val pref = field.get(this) as? com.patrykmichalik.opto.domain.Preference<*, *, *>
                val name = (pref?.key as? Preferences.Key<*>)?.name
                if (pref == null || name == null) null else name to pref.defaultValue
            }.getOrNull()
        }.toMap()
    }

    /**
     * Origami: each preference's stored key name -> its default in the form it is stored (what
     * the DataStore holds when it is set to the default: an enum's or option's saved string), for
     * Settings to tell whether a setting reads differently on the two screens. A default whose
     * stored form can't be told is left out.
     */
    internal val storedDefaultsByKeyName: Map<String, Any> by lazy {
        javaClass.declaredFields.mapNotNull { field ->
            runCatching {
                field.isAccessible = true
                val pref = field.get(this) as? com.patrykmichalik.opto.domain.Preference<*, *, *>
                val name = (pref?.key as? Preferences.Key<*>)?.name ?: return@runCatching null
                val default = pref.defaultValue
                // opto's Preference.save (the preference's own conversion), else a plain value as is
                val save = pref.javaClass.methods.firstOrNull { it.name == "save" && it.parameterCount == 1 }
                val stored = runCatching { save?.invoke(pref, default) }.getOrNull() ?: when (default) {
                    is Boolean, is Int, is Long, is Float, is Double, is String, is Set<*> -> default
                    else -> null
                }
                stored?.let { name to it }
            }.getOrNull()
        }.toMap()
    }

    /**
     * Origami: copies the per-screen values among [names] from one screen to the other (Settings'
     * Match): to the inner screen's keys when [coverToInner], else to the cover's. A value that
     * isn't set on the source is removed on the other screen, so it reads as the default there too.
     */
    internal suspend fun copyKeys(names: Collection<String>, coverToInner: Boolean) {
        rawDataStore.edit { prefs ->
            val byName = prefs.asMap().entries.associate { it.key.name to it }
            with(ScreenScope) {
                for (name in names) {
                    if (!ScreenScope.isPerScreen(name)) continue
                    val inner = name + ScreenScope.INNER_SUFFIX
                    val source = if (coverToInner) name else inner
                    val target = if (coverToInner) inner else name
                    val value = byName[source]?.value
                    if (value == null) {
                        byName[target]?.let { prefs.remove(it.key) }
                    } else {
                        prefs.putRaw(target, value)
                    }
                }
            }
        }
    }

    /** Origami: the inner screen's values become the cover's (Settings' per-screen sheet). */
    internal suspend fun copyInnerToCover() {
        rawDataStore.edit { prefs ->
            val snapshot = prefs.asMap().toMap()
            for (key in snapshot.keys) {
                val name = key.name
                if (!name.endsWith(ScreenScope.INNER_SUFFIX) && ScreenScope.isPerScreen(name)) prefs.remove(key)
            }
            with(ScreenScope) {
                for ((key, value) in snapshot) {
                    val name = key.name
                    if (name.endsWith(ScreenScope.INNER_SUFFIX) && ScreenScope.isPerScreen(ScreenScope.baseKeyOf(name))) {
                        prefs.putRaw(ScreenScope.baseKeyOf(name), value)
                    }
                }
            }
        }
    }

    /**
     * Runs [block] on the main thread once the cache has every value written so far. A preference's
     * onSet runs right after its DataStore write, but the cache is updated by its own collector,
     * which may not have run yet: refresh it from the DataStore, which already has the new value.
     * If the collector stores a newer value while the read is suspended, that value is kept.
     */
    internal fun withFreshCache(block: () -> Unit) {
        scope.launch {
            val cacheBeforeRead = cachedPreferences
            val freshPreferences = rawDataStore.data.first()
            if (cachedPreferences === cacheBeforeRead) cachedPreferences = freshPreferences
            block()
        }
    }

    private val reloadHelper = ReloadHelper(context)

    /**
     * Origami: reloads home from the DB (Glance placement re-applied) and recreates the launcher,
     * as a Glance placement change does. For EgGlanceState when Enhanced Glance stops or starts
     * being the Glance source.
     */
    fun reloadWorkspace() = reloadHelper.reloadWorkspace()

    val darkStatusBar = preference(
        key = booleanPreferencesKey(name = "dark_status_bar"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_dark_status_bar),
    )

    val hotseatMode = preference(
        key = stringPreferencesKey("hotseat_mode"),
        defaultValue = HotseatMode.fromString(context.getString(R.string.config_default_hotseat_mode)),
        parse = { HotseatMode.fromString(it) },
        save = { it.toString() },
    )

    // Origami: fresh installs default to the folded-corner Origami shape; existing installs keep
    // the default they had (OrigamiLook).
    val iconShape = preference(
        key = stringPreferencesKey(name = "icon_shape"),
        defaultValue = if (OrigamiLook.usesOrigamiDefaults(context)) {
            IconShape.Origami
        } else {
            IconShape.fromString(
                value = context.getString(R.string.config_default_icon_shape),
                context = context,
            ) ?: IconShape.Circle
        },
        parse = {
            IconShape.fromString(value = it, context = context)
                ?: IconShapeManager.getSystemIconShape(context)
        },
        save = { it.toString() },
        onSet = {
            reloadHelper.reloadIcons()
        },
    )

    val folderShape = preference(
        key = stringPreferencesKey(name = "folder_shape"),
        defaultValue = IconShape.fromString(
            value = context.getString(R.string.config_default_folder_shape),
            context = context,
        ) ?: IconShape.Circle,
        parse = {
            IconShape.fromString(value = it, context = context)
                ?: IconShapeManager.getSystemIconShape(context)
        },
        save = { it.toString() },
        onSet = {
            reloadHelper.reloadIcons()
        },
    )

    val folderAnimationSpeed = preference(
        key = stringPreferencesKey(name = "folder_animation_speed"),
        defaultValue = FolderAnimationSpeed.NORMAL,
        parse = { FolderAnimationSpeed.fromString(it) ?: FolderAnimationSpeed.NORMAL },
        save = { it.toString() },
    )

    val customIconShape = preference(
        key = stringPreferencesKey(name = "custom_icon_shape"),
        defaultValue = null,
        parse = {
            IconShape.CustomCornerBased.fromStringOrNull(value = it)
                ?: IconShape.CustomCornerBased(
                    IconShapeManager.getSystemIconShape(context).findNearestShape(),
                )
        },
        save = { it.toString() },
        onSet = { it?.let(iconShape::setBlocking) },
    )

    val customFolderShape = preference(
        key = stringPreferencesKey(name = "custom_folder_shape"),
        defaultValue = null,
        parse = {
            IconShape.CustomCornerBased.fromStringOrNull(value = it)
                ?: IconShape.CustomCornerBased(
                    IconShapeManager.getSystemIconShape(context).findNearestShape(),
                )
        },
        save = { it.toString() },
        onSet = { it?.let(folderShape::setBlocking) },
    )

    val alwaysReloadIcons = preference(
        key = booleanPreferencesKey(name = "always_reload_icons"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_always_reload_icons),
    )

    val colorStyle = preference(
        key = stringPreferencesKey("color_style"),
        defaultValue = ColorStyle.fromString("tonal_spot"),
        parse = ColorStyle::fromString,
        save = ColorStyle::toString,
        onSet = { reloadHelper.restart() },
    )

    val strokeColorStyle = preference(
        key = stringPreferencesKey(name = "stroke_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.restart() },
        defaultValue = ColorOption.fromString(context.getString(R.string.config_default_accent_color)),
    )

    val hotseatBackgroundColor = preference(
        key = stringPreferencesKey(name = "hotseat_bg_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.reloadGrid() },
        defaultValue = ColorOption.fromString(context.getString(R.string.config_default_hotseat_bg_color)),
    )

    val hotseatBackgroundCornerRadius = preference(
        key = floatPreferencesKey(name = "hotseat_bg_corner_radius"),
        defaultValue = context.resources.getDimension(R.dimen.bg_round_rect_radius) /
            context.resources.displayMetrics.density, // This should hopefully match corner of all devices
        onSet = { reloadHelper.recreate() },
    )

    val appDrawerBackgroundColor = preference(
        key = stringPreferencesKey(name = "app_drawer_bg_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.recreate() },
        defaultValue = ColorOption.fromString(context.getString(R.string.config_default_app_drawer_bg_color)),
    )

    val appDrawerSearchBarBackground = preference(
        key = booleanPreferencesKey(name = "all_apps_search_bar_background"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_search_bar_background),
        onSet = { reloadHelper.recreate() },
    )

    val workProfileTabBackgroundColor = preference(
        key = stringPreferencesKey(name = "work_profile_tab_background_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.recreate() },
        defaultValue = ColorOption.SystemAccent,
    )

    val workProfileTabContainerBackground = preference(
        key = booleanPreferencesKey(name = "work_profile_tab_container_background"),
        defaultValue = true,
        onSet = { reloadHelper.recreate() },
    )

    val notificationDotColor = preference(
        key = stringPreferencesKey(name = "notification_dot_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.reloadGrid() },
        defaultValue = ColorOption.fromString(context.getString(R.string.config_default_notification_dot_color)),
    )

    val notificationDotTextColor = preference(
        key = stringPreferencesKey(name = "notification_dot_text_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.reloadGrid() },
        defaultValue = ColorOption.fromString(context.getString(R.string.config_default_notification_dot_text_color)),
    )

    val folderColor = preference(
        key = stringPreferencesKey(name = "folder_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.reloadGrid() },
        defaultValue = ColorOption.fromString(context.getString(R.string.config_default_folder_color)),
    )

    val showNotificationCount = preference(
        key = booleanPreferencesKey(name = "show_notification_count"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_notification_count),
        onSet = { reloadHelper.reloadGrid() },
    )

    val themedHotseatQsb = preference(
        key = booleanPreferencesKey(name = "themed_hotseat_qsb"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_themed_hotseat_qsb),
    )

    val isHotseatEnabled = preference(
        key = booleanPreferencesKey(name = "pref_show_hotseat"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_hotseat),
    )

    val hotseatQsbProvider = preference(
        key = stringPreferencesKey(name = "dock_search_bar_provider"),
        defaultValue = getRemoteDefault("dock_search_bar_provider")?.let {
            QsbSearchProvider.fromId(it)
        } ?: QsbSearchProvider.resolveDefault(context),
        parse = { QsbSearchProvider.fromId(it) },
        save = { it.id },
    )

    val hotseatQsbForceWebsite = preference(
        key = booleanPreferencesKey(name = "dock_search_bar_force_website"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_dock_search_bar_force_website),
    )

    // Origami: fresh installs default to the Origami palette; existing installs keep the default
    // they had (OrigamiLook).
    val accentColor = preference(
        key = stringPreferencesKey(name = "accent_color"),
        parse = ColorOption::fromString,
        save = ColorOption::toString,
        onSet = { reloadHelper.recreate() },
        defaultValue = if (OrigamiLook.usesOrigamiDefaults(context)) {
            ColorOption.Origami
        } else {
            ColorOption.fromString(context.getString(R.string.config_default_accent_color))
        },
    )

    val hiddenApps = preference(
        key = stringSetPreferencesKey(name = "hidden_apps"),
        defaultValue = setOf(),
    )

    val roundedWidgets = preference(
        key = booleanPreferencesKey(name = "rounded_widgets"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_rounded_widgets),
        onSet = { reloadHelper.reloadGrid() },
    )

    val allowWidgetOverlap = preference(
        key = booleanPreferencesKey(name = "allow_widget_overlap"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_allow_widget_overlap),
        onSet = { reloadHelper.reloadGrid() },
    )

    val forceWidgetResize = preference(
        key = booleanPreferencesKey(name = "force_widget_resize"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_force_widget_resize),
    )

    val widgetUnlimitedSize = preference(
        key = booleanPreferencesKey(name = "widget_unlimited_size"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_widget_unlimited_size),
    )

    val showStatusBar = preference(
        key = booleanPreferencesKey(name = "show_status_bar"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_status_bar),
    )

    val statusBarClock = preference(
        key = booleanPreferencesKey(name = "status_bar_clock"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_dynamic_hide_status_bar_clock),
        onSet = { reloadHelper.reloadGrid() },
    )

    val rememberPosition = preference(
        key = booleanPreferencesKey(name = "all_apps_remember_position"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_remember_position),
        onSet = { reloadHelper.reloadGrid() },
    )

    val showScrollbar = preference(
        key = booleanPreferencesKey(name = "all_apps_show_scrollbar"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_scrollbar),
        onSet = { reloadHelper.recreate() },
    )

    val showTopShadow = preference(
        key = booleanPreferencesKey(name = "show_top_shadow"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_top_shadow),
    )

    val lockHomeScreen = preference(
        key = booleanPreferencesKey(name = "lock_home_screen"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_lock_home_screen),
    )

    val defaultHomePage = preference(
        key = intPreferencesKey(name = "default_home_page"),
        defaultValue = Workspace.DEFAULT_PAGE,
    )

    val alwaysUseDefaultHomePage = preference(
        key = booleanPreferencesKey(name = "always_use_default_home_page"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_always_use_default_home_page),
    )

    val legacyPopupOptionsMigrated = preference(
        key = booleanPreferencesKey(name = "legacy_popup_options_migrated"),
        defaultValue = false,
    )

    val enableGlobalPrediction = preference(
        key = booleanPreferencesKey(name = "enable_global_prediction"),
        defaultValue = true,
    )

    val predictionMode = preference(
        key = stringPreferencesKey(name = "prediction_mode"),
        defaultValue = PredictionMode.fromString(context.getString(R.string.config_default_prediction_mode)),
        parse = { PredictionMode.fromString(it) },
        save = { it.toString() },
    )

    val lawnchairPredictorUseWeightedUsageStats = preference(
        key = booleanPreferencesKey(name = "lawnchair_prediction_use_weighted_usage"),
        defaultValue = false,
    )

    val launcherPopupOrder = preference(
        key = stringPreferencesKey(name = "launcher_popup_order"),
        defaultValue = LauncherOptionsPopup.DEFAULT_ORDER.toOptionOrderString(),
        onSet = { reloadHelper.reloadGrid() },
    )

    val lockHomeScreenButtonOnPopUp = preference(
        key = booleanPreferencesKey(name = "lock_home_screen_on_popup"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_lock_home_screen_on_popup),
        onSet = { reloadHelper.reloadGrid() },
    )

    val editHomeScreenButtonOnPopUp = preference(
        key = booleanPreferencesKey(name = "edit_home_screen_on_popup"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_edit_home_screen_on_popup),
        onSet = { reloadHelper.reloadGrid() },
    )

    val showSystemSettingsEntryOnPopUp = preference(
        key = booleanPreferencesKey(name = "show_system_settings_entry_on_popup"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_system_settings_entry_on_popup),
        onSet = { reloadHelper.reloadGrid() },
    )

    val hideAppDrawerSearchBar = preference(
        key = booleanPreferencesKey(name = "hide_app_drawer_search_bar"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_hide_app_drawer_search_bar),
        onSet = { reloadHelper.recreate() },
    )

    val appDrawerHapticFeedback = preference(
        key = booleanPreferencesKey(name = "app_drawer_haptic_feedback"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_app_drawer_haptic_feedback),
    )

    val hiddenAppsInSearch = preference(
        key = stringPreferencesKey(name = "hidden_apps_in_search"),
        defaultValue = HiddenAppsInSearch.NEVER,
        onSet = { reloadHelper.recreate() },
    )

    val hidePrivateSpaceInSearch = preference(
        key = booleanPreferencesKey(name = "hide_private_space_in_search"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_hide_private_space_in_search),
    )

    val searchAlgorithm = preference(
        key = stringPreferencesKey(name = "search_algorithm"),
        defaultValue = LawnchairSearchAlgorithm.LOCAL_SEARCH,
        onSet = { reloadHelper.recreate() },
    )

    val showSuggestedAppsInDrawer = preference(
        key = booleanPreferencesKey(name = "show_suggested_apps_at_drawer_top"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_suggested_apps_at_drawer_top),
        onSet = { reloadHelper.recreate() },
    )

    val enableFontSelection = preference(
        key = booleanPreferencesKey(name = "enable_font_selection"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_enable_font_selection),
        onSet = { newValue ->
            if (!newValue) {
                val fontCache = FontCache.INSTANCE.get(context)
                LawnchairPreferenceManager.getInstance(context).fontWorkspace.set(newValue = fontCache.uiText)
            }
        },
    )

    val autoShowKeyboardInDrawer = preference(
        key = booleanPreferencesKey(name = "auto_show_keyboard_in_drawer"),
        // Fold: Pixel's "Always show keyboard" is on by default in the fold build
        defaultValue = context.resources.getBoolean(R.bool.config_default_auto_show_keyboard_in_drawer) ||
            app.lawnchair.util.OrigamiBuild.isOrigami(context),
    )

    // Fold: Pixel-style drawer search (result order, Enter behaviour, Google intents, named
    // system settings). On by default in the fold build.
    val foldPixelSearch = preference(
        key = booleanPreferencesKey(name = "fold_pixel_search"),
        defaultValue = app.lawnchair.util.OrigamiBuild.isOrigami(context),
        onSet = { reloadHelper.recreate() },
    )

    // Fold: tapping the dock search bar opens the drawer search with the keyboard up instead of
    // the search provider's app. Long-press keeps "Open Google app".
    val dockSearchOpensDrawer = preference(
        key = booleanPreferencesKey(name = "fold_dock_search_opens_drawer"),
        defaultValue = app.lawnchair.util.OrigamiBuild.isOrigami(context),
    )

    // Origami: fold-aware app drawer. On the inner screen the app grid splits into two panes
    // either side of the hinge, under the search bar; on the cover the drawer can use compact
    // rows. On by default for fresh installs only (OrigamiLook).
    val foldAwareDrawer = preference(
        key = booleanPreferencesKey(name = "fold_drawer_fold_aware"),
        defaultValue = OrigamiLook.usesOrigamiDefaults(context),
        onSet = { reloadHelper.reloadGrid() },
    )

    val foldDrawerCompactCover = preference(
        key = booleanPreferencesKey(name = "fold_drawer_compact_cover"),
        defaultValue = true,
        onSet = { reloadHelper.reloadGrid() },
    )

    // Origami: page indicator dots drawn as folded paper (diamonds, and a pointed strip for the
    // current page). On by default for fresh installs only (OrigamiLook). Applies live: every
    // page indicator follows it (PaperPageDots), no launcher recreate.
    val foldPaperPageDots = preference(
        key = booleanPreferencesKey(name = "fold_paper_page_dots"),
        defaultValue = OrigamiLook.usesOrigamiDefaults(context),
    )

    val workspaceTextColor = preference(
        key = stringPreferencesKey(name = "workspace_text_color"),
        defaultValue = ColorMode.AUTO,
        parse = { ColorMode.fromString(it) ?: ColorMode.AUTO },
        save = { it.toString() },
        onSet = { reloadHelper.recreate() },
    )

    val homeIconSizeFactor = preference(
        key = floatPreferencesKey(name = "home_icon_size_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_home_icon_size_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val folderPreviewBackgroundOpacity = preference(
        key = floatPreferencesKey(name = "folder_preview_background_opacity"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_folder_preview_background_opacity),
        onSet = { reloadHelper.reloadGrid() },
    )

    val folderBackgroundOpacity = preference(
        key = floatPreferencesKey(name = "folder_background_opacity"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_folder_background_opacity),
        onSet = { reloadHelper.reloadGrid() },
    )

    val showIconLabelsOnHomeScreen = preference(
        key = booleanPreferencesKey(name = "show_icon_labels_on_home_screen"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_icon_labels_on_home_screen),
        onSet = { reloadHelper.reloadGrid() },
    )

    val showIconLabelsOnHomeScreenFolder = preference(
        key = booleanPreferencesKey(name = "show_icon_labels_on_home_screen_folder"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_icon_labels_on_home_screen),
        onSet = { reloadHelper.reloadGrid() },
    )

    val drawerIconSizeFactor = preference(
        key = floatPreferencesKey(name = "drawer_icon_size_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_drawer_icon_size_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val showIconLabelsInDrawer = preference(
        key = booleanPreferencesKey(name = "show_icon_labels_in_drawer"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_icon_labels_in_drawer),
        onSet = { reloadHelper.reloadGrid() },
    )

    val homeIconLabelSizeFactor = preference(
        key = floatPreferencesKey(name = "home_icon_label_size_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_home_icon_label_size_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val homeIconLabelFolderSizeFactor = preference(
        key = floatPreferencesKey(name = "home_icon_label_folder_size_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_home_icon_label_folder_size_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val pageIndicatorHeightFactor = preference(
        key = floatPreferencesKey(name = "page_indicator_height_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.page_indicator_height_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val drawerIconLabelSizeFactor = preference(
        key = floatPreferencesKey(name = "drawer_icon_label_size_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_drawer_icon_label_size_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val drawerCellHeightFactor = preference(
        key = floatPreferencesKey(name = "drawer_cell_height_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_drawer_cell_height_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val drawerLeftRightMarginFactor = preference(
        key = floatPreferencesKey(name = "drawer_left_right_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_drawer_left_right_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val hotseatBottomFactor = preference(
        key = floatPreferencesKey(name = "hotseat_bottom_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_hotseat_bottom_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val workspacePaddingHorizontalFactor = preference(
        key = floatPreferencesKey(name = "workspace_padding_horizontal"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_workspace_padding_horizontal),
        onSet = { reloadHelper.reloadGrid() },
    )

    val workspacePaddingVerticalFactor = preference(
        key = floatPreferencesKey(name = "workspace_padding_vertical"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_workspace_padding_vertical),
        onSet = { reloadHelper.reloadGrid() },
    )

    val widgetPaddingFactor = preference(
        key = floatPreferencesKey(name = "widget_padding_factor"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_widget_padding_factor),
        onSet = { reloadHelper.reloadGrid() },
    )

    val drawerPaddingTopFactor = preference(
        key = floatPreferencesKey(name = "drawer_padding_top"),
        defaultValue = resourceProvider.getFloat(R.dimen.config_default_drawer_padding_top),
        onSet = { reloadHelper.reloadGrid() },
    )

    val enableFuzzySearch = preference(
        key = booleanPreferencesKey(name = "enable_fuzzy_search"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_enable_fuzzy_search),
    )

    val closingAppOverlay = preference(
        key = stringPreferencesKey(name = "closing_app_overlay"),
        defaultValue = FullScreenOverlayMode.fromValue(context.resources.getString(R.string.config_default_overlay)),
        parse = { FullScreenOverlayMode.fromValue(it) },
        save = { it.value },
        onSet = { reloadHelper.reloadGrid() },
    )

    val matchHotseatQsbStyle = preference(
        key = booleanPreferencesKey(name = "use_drawer_search_icon"),
        defaultValue = false,
        onSet = { reloadHelper.recreate() },
    )

    val webSuggestionProvider = preference(
        key = stringPreferencesKey(name = "web_suggestion_provider"),
        defaultValue = WebSearchProvider.fromString(
            getRemoteDefault("web_suggestion_provider")
                ?: context.resources.getString(R.string.config_default_web_suggestion_provider),
        ),
        parse = { WebSearchProvider.fromString(it) },
        save = { it.toString() },
        onSet = { reloadHelper.recreate() },
    )

    val webSuggestionProviderUrl = preference(
        key = stringPreferencesKey(name = "web_suggestion_provider_url"),
        defaultValue = "",
    )

    val webSuggestionProviderSuggestionsUrl = preference(
        key = stringPreferencesKey(name = "web_suggestions_provider_suggestions_url"),
        defaultValue = "",
    )

    val webSuggestionProviderName = preference(
        key = stringPreferencesKey(name = "web_suggestion_provider_name"),
        defaultValue = context.resources.getString(R.string.custom),
    )

    val maxAppSearchResultCount = preference(
        key = intPreferencesKey(name = "max_search_result_count"),
        defaultValue = resourceProvider.getInt(R.dimen.config_default_search_max_result_count),
    )

    val maxWebSuggestionResultCount = preference(
        key = intPreferencesKey(name = "max_suggestion_result_count"),
        defaultValue = resourceProvider.getInt(R.dimen.config_default_suggestion_max_result_count),
    )

    val maxFileResultCount = preference(
        key = intPreferencesKey(name = "max_files_result_count"),
        defaultValue = resourceProvider.getInt(R.dimen.config_default_files_max_result_count),
    )

    val maxPeopleResultCount = preference(
        key = intPreferencesKey(name = "max_people_result_count"),
        defaultValue = resourceProvider.getInt(R.dimen.config_default_people_max_result_count),
    )

    val maxWebSuggestionDelay = preference(
        key = intPreferencesKey(name = "max_web_suggestion_delay"),
        defaultValue = resourceProvider.getInt(R.dimen.config_default_max_web_suggestion_delay),
    )

    val maxSettingsEntryResultCount = preference(
        key = intPreferencesKey(name = "max_settings_entry_result_count"),
        defaultValue = resourceProvider.getInt(R.dimen.config_default_settings_entry_max_result_count),
    )

    val maxRecentResultCount = preference(
        key = intPreferencesKey(name = "max_recent_result_count"),
        defaultValue = resourceProvider.getInt(R.dimen.config_default_recent_max_result_count),
    )

    val enableSmartspace = preference(
        key = booleanPreferencesKey(name = "enable_smartspace"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_enable_smartspace),
        // Fold: reload from the DB too, so the Glance widget/row 0 follow the switch
        onSet = { reloadHelper.reloadWorkspace() },
    )

    val twoLineAllApps = preference(
        key = booleanPreferencesKey(name = "two_line_all_apps"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_enable_two_line_allapps),
        onSet = { value ->
            LauncherPrefs.get(context).put(ENABLE_TWOLINE_ALLAPPS_TOGGLE, value)
        },
    )

    val enableFeed = preference(
        key = booleanPreferencesKey(name = "enable_feed"),
        // Origami: the -1 feed stays on by default (kept when the built-in feed was removed, so
        // phones that never touched the switch keep their -1 screen with Enhanced Feed)
        defaultValue = context.resources.getBoolean(R.bool.config_default_enable_feed) ||
            app.lawnchair.util.OrigamiBuild.isOrigami(context),
    )

    val showComponentNames = preference(
        key = booleanPreferencesKey(name = "show_component_names"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_show_component_names),
    )

    val drawerColumns = idpPreference(
        key = intPreferencesKey(name = "drawer_columns"),
        defaultSelector = { numAllAppsColumns },
        onSet = { reloadHelper.reloadGrid() },
    )

    val drawerColumnsUnfolded = idpPreference(
        key = intPreferencesKey(name = "drawer_columns_unfolded"),
        defaultSelector = { numAllAppsColumns + 2 },
        onSet = { reloadHelper.reloadGrid() },
    )

    val folderColumns = idpPreference(
        key = intPreferencesKey(name = "folder_columns"),
        defaultSelector = { numFolderColumns[INDEX_DEFAULT] },
        onSet = { reloadHelper.reloadGrid() },
    )

    val additionalFonts = preference(
        key = stringPreferencesKey(name = "additional_fonts"),
        defaultValue = "",
    )

    val enableTaskbarOnPhone = preference(
        key = booleanPreferencesKey("enable_taskbar_on_phone"),
        defaultValue = false,
        onSet = {
            reloadHelper.reloadGrid()
            reloadHelper.reloadTaskbar()
            reloadHelper.recreate()
        },
    )

    val smartspaceMode = preference(
        key = stringPreferencesKey("smartspace_mode"),
        defaultValue = SmartspaceMode.fromString(context.getString(R.string.config_default_smartspace_mode)),
        parse = { SmartspaceMode.fromString(it) },
        save = { it.toString() },
        onSet = { reloadHelper.recreate() },
    )

    val smartspaceAagWidget = preference(
        key = booleanPreferencesKey("enable_smartspace_aag_widget"),
        defaultValue = true,
    )

    val smartspaceBatteryStatus = preference(
        key = booleanPreferencesKey("enable_smartspace_battery_status"),
        defaultValue = true,
    )

    val smartspaceTorch = preference(
        key = booleanPreferencesKey("enable_smartspace_torch"),
        defaultValue = true,
    )

    val smartspaceNowPlaying = preference(
        key = booleanPreferencesKey("enable_smartspace_now_playing"),
        defaultValue = true,
    )

    // Fold: where At a Glance sits on the home screen (top of first page, a widget, every page)
    val glancePlacement = preference(
        key = stringPreferencesKey("glance_placement"),
        defaultValue = GlancePlacement.PINNED,
        parse = { GlancePlacement.fromString(it) },
        save = { it.toString() },
        onSet = {
            reloadHelper.reloadWorkspace()
            // Back from Move anywhere: wide layouts follow Width again (stage E)
            syncGlanceWide()
        },
    )

    // Fold: how many grid rows At a Glance takes (1, or 2 like One UI/Pixel's large Glance)
    // Origami (1 Jan 2027): per screen with "Same settings on both screens" off (GlanceHeightSplit);
    // read a given screen's with GlancePlacement.storedRowsOn, write it with GlanceHeights.write
    val glanceHeight = preference(
        key = intPreferencesKey("glance_height_rows"),
        defaultValue = 1,
        onSet = { reloadHelper.reloadWorkspace() },
    )

    // Origami: glance-wide v1. On the unfolded inner screen At a Glance follows Enhanced Glance's
    // wide layout (Wide card / Card + tiles / Dashboard, chosen in Enhanced Glance); off draws the
    // usual card. Only used while Enhanced Glance is the provider (docs/contracts/glance-wide-v1.md).
    // Inner screen only (ScreenOnly): one value, never split per screen.
    val glanceWideInner = preference(
        key = booleanPreferencesKey("glance_wide_inner"),
        defaultValue = true,
    )

    // Origami: the built-in Glance's width (top of the first page / every page, Enhanced Glance
    // only): "normal" one panel, "full" across both panels of the unfolded inner screen (the
    // second page's Glance rows are kept free for it, also on the cover). Inner screen only.
    val glanceWidth = preference(
        key = stringPreferencesKey("glance_width"),
        defaultValue = app.lawnchair.smartspace.glance.GlancePlacement.WIDTH_NORMAL,
        onSet = {
            reloadHelper.reloadWorkspace()
            // Settings redesign stage E: wide layouts follow Width (Full width = wide layouts)
            syncGlanceWide()
        },
    )

    /**
     * Settings redesign stage E: `glance_wide_inner` follows `glance_width` (and placement) after
     * any width write: Settings' Apply, Enhanced Glance's request, Undo, a restore
     * ([app.lawnchair.smartspace.glance.GlanceWideFollowsWidth]). Read from the DataStore itself.
     */
    private fun syncGlanceWide() {
        scope.launch {
            runCatching {
                val raw = rawDataStore.data.first().asMap().entries.associate { it.key.name to it.value }
                app.lawnchair.smartspace.glance.GlanceWideFollowsWidth.target(
                    raw["glance_width"] as? String,
                    raw["glance_placement"] as? String,
                    raw["glance_wide_inner"] as? Boolean,
                )?.let { wide ->
                    android.util.Log.i("FoldGlance", "settings: wide layouts follow width -> $wide")
                    glanceWideInner.set(wide)
                }
            }
        }
    }

    // Fold: the dock's search bar below the dock icons (Pixel) or above them (One UI)
    val dockSearchAboveDock = preference(
        key = booleanPreferencesKey("dock_search_above_dock"),
        defaultValue = false,
        onSet = { reloadHelper.reloadGrid() },
    )

    // Fold: dock width as a share of the home grid's width; 100% puts the dock icons on the
    // workspace columns (when the dock has as many icons as the grid has columns)
    val dockWidthFactor = preference(
        key = floatPreferencesKey("fold_dock_width_factor"),
        defaultValue = 1f,
        onSet = { reloadHelper.reloadGrid() },
    )

    // Fold: dock search bar width (per screen), see app.lawnchair.dock.DockSearchWidth: above 0 a
    // share of the width inside the home screen's side padding (Custom), -1 the home grid, -2 the
    // dock icons' width, -3 (default) what each layout always had (grid on one panel, dock on two)
    val dockSearchWidthFactor = preference(
        key = floatPreferencesKey("fold_dock_search_width_factor"),
        defaultValue = app.lawnchair.dock.DockSearchWidth.AUTO,
        onSet = { reloadHelper.reloadGrid() },
    )

    val smartspaceOnboarding = preference(
        key = booleanPreferencesKey("enable_smartspace_onboarding"),
        defaultValue = true,
    )

    val smartspaceShowDate = preference(
        key = booleanPreferencesKey("smartspace_show_date"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_smartspace_show_date),
    )

    val smartspaceShowTime = preference(
        key = booleanPreferencesKey("smartspace_show_time"),
        defaultValue = context.resources.getBoolean(R.bool.config_default_smartspace_show_time),
    )

    val smartspaceTimeFormat = preference(
        key = stringPreferencesKey("smartspace_time_format"),
        defaultValue = SmartspaceTimeFormat.fromString(context.getString(R.string.config_default_smartspace_time_format)),
        parse = { SmartspaceTimeFormat.fromString(it) },
        save = { it.toString() },
    )

    val smartspaceCalendar = preference(
        key = stringPreferencesKey(name = "smartspace_calendar"),
        defaultValue = SmartspaceCalendar.fromString(context.getString(R.string.config_default_smart_space_calendar)),
        parse = { SmartspaceCalendar.fromString(it) },
        save = { it.toString() },
    )

    val smartspacerMaxCount = preference(
        key = intPreferencesKey(name = "smartspace_max_count"),
        defaultValue = 5,
        onSet = { reloadHelper.recreate() },
    )

    val wallpaperDepthEffect = preference(
        key = booleanPreferencesKey(name = "enable_wallpaper_depth_effect"),
        defaultValue = true,
        onSet = { reloadHelper.recreate() },
    )

    val deckLayout = preference(
        key = booleanPreferencesKey(name = "enable_lawn_deck"),
        defaultValue = false,
        onSet = { reloadHelper.reloadIcons() },
    )

    val showDeckLayout = preference(
        key = booleanPreferencesKey(name = "show_deck_layout"),
        defaultValue = false,
    )

    val enableLabelInDock = preference(
        key = booleanPreferencesKey(name = "enable_label_dock"),
        defaultValue = false,
    )

    val doubleTapGestureHandler = serializablePreference<GestureHandlerConfig>(
        key = stringPreferencesKey("double_tap_gesture_handler"),
        defaultValue = GestureHandlerConfig.Sleep,
    )

    val sleepMode = preference(
        key = stringPreferencesKey(name = "sleep_mode"),
        defaultValue = SleepMode.AUTO,
        parse = { SleepMode.fromString(it) ?: SleepMode.AUTO },
        save = { it.toString() },
    )

    val swipeUpGestureHandler = serializablePreference<GestureHandlerConfig>(
        key = stringPreferencesKey("swipe_up_gesture_handler"),
        defaultValue = GestureHandlerConfig.OpenAppDrawer,
    )

    /** Swipe down gesture handler
     *
     * Important: It is imperative swipe down gesture handler only passed over to or handled by the native touch controller at [com.android.launcher3.uioverrides.touchcontrollers.StatusBarTouchController]
     *
     * This is needed for ease of touch slop implementation and smooth notifications panel pulling for rooted device via SystemUI Proxy.
     * */
    val swipeDownGestureHandler = serializablePreference<GestureHandlerConfig>(
        key = stringPreferencesKey("swipe_down_gesture_handler"),
        defaultValue = GestureHandlerConfig.OpenNotifications,
    )

    val twoFingerSwipeUpGestureHandler = serializablePreference<GestureHandlerConfig>(
        key = stringPreferencesKey("two_finger_swipe_up_gesture_handler"),
        defaultValue = GestureHandlerConfig.NoOp,
    )

    val twoFingerSwipeDownGestureHandler = serializablePreference<GestureHandlerConfig>(
        key = stringPreferencesKey("two_finger_swipe_down_gesture_handler"),
        defaultValue = GestureHandlerConfig.OpenQuickSettings,
    )

    val homePressGestureHandler = serializablePreference<GestureHandlerConfig>(
        key = stringPreferencesKey("home_press_gesture_handler"),
        defaultValue = GestureHandlerConfig.NoOp,
    )

    val backPressGestureHandler = serializablePreference<GestureHandlerConfig>(
        key = stringPreferencesKey("back_press_gesture_handler"),
        defaultValue = GestureHandlerConfig.NoOp,
    )

    val autoUpdaterNightly = preference(
        key = booleanPreferencesKey(name = "enable_nightly_auto_updater"),
        defaultValue = if (BuildConfig.APPLICATION_ID.contains("nightly")) {
            context.resources.getBoolean(R.bool.config_default_enable_nightly_auto_updater)
        } else if (BuildConfig.APPLICATION_ID == "dev.dawnofwar911.foldlauncher") {
            // Origami: daily update check on by default (Settings > General > Updates)
            true
        } else {
            false
        },
    )

    // Origami: which releases the updater offers. Stable (v* releases) for fresh installs and
    // for installs that never chose; switching checks the new channel straight away.
    val updateChannel = preference(
        key = stringPreferencesKey(name = "pref_updateChannel"),
        defaultValue = app.lawnchair.ui.preferences.about.UpdateChannel.DEFAULT,
        parse = { app.lawnchair.ui.preferences.about.UpdateChannel.fromKey(it) },
        save = { it.key },
        onSet = { channel ->
            app.lawnchair.ui.preferences.about.OrigamiUpdater.onChannelChanged(context, channel)
        },
    )

    private inline fun <reified T> serializablePreference(
        key: Preferences.Key<String>,
        defaultValue: T,
    ) = preference(
        key = key,
        defaultValue = defaultValue,
        parse = { value ->
            runCatching { kotlinxJson.decodeFromString<T>(value) }.getOrDefault(defaultValue)
        },
        save = kotlinxJson::encodeToString,
    )

    init {
        rawDataStore.data
            .onEach { cachedPreferences = it }
            .launchIn(scope)

        initializeIconShape(iconShape.firstCached(this))
        iconShape.get()
            .drop(1)
            .distinctUntilChanged()
            .onEach { shape ->
                initializeIconShape(shape)
                L3ThemeManager.INSTANCE.get(context)
                LauncherAppState.getInstance(context).model.reloadIfActive()
            }
            .launchIn(scope)

        hotseatMode.get()
            .drop(1)
            .distinctUntilChanged()
            .onEach { reloadHelper.restart() }
            .launchIn(scope)

        isHotseatEnabled.get()
            .drop(1)
            .distinctUntilChanged()
            .onEach {
                reloadHelper.recreate()
                reloadHelper.reloadGrid()
            }
            .launchIn(scope)

        hotseatQsbProvider.get()
            .drop(1)
            .distinctUntilChanged()
            .onEach { reloadHelper.recreate() }
            .launchIn(scope)

        enableLabelInDock.get()
            .drop(1)
            .distinctUntilChanged()
            .onEach { reloadHelper.reloadGrid() }
            .launchIn(scope)

        // Origami settings B+: back up every settings store, then the master switch from the old
        // "Separate settings" one (SettingsBPlusMigration; never throws, off the main thread)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            SettingsBPlusMigration.run(context, rawDataStore, storedDefaultsByKeyName)
            // Settings redesign: a backup before its one-time steps (SettingsRedesignMigration)
            app.lawnchair.preferences.SettingsRedesignMigration.runBackup(context, rawDataStore)
            // Per-screen trim: one value for the settings no longer split (backup first; PerScreenTrimMigration)
            app.lawnchair.preferences.PerScreenTrimMigration.run(context, rawDataStore, storedDefaultsByKeyName)
            // Glance backdrop per screen: both screens keep today's value (backup first; GlancePlateSplitMigration)
            app.lawnchair.preferences.GlancePlateSplitMigration.run(context)
            // Glance height per screen: both screens keep today's height (backup first; GlanceHeightSplitMigration)
            app.lawnchair.preferences.GlanceHeightSplitMigration.run(context, rawDataStore)
            // Origami Dock stage 1: "Taskbar on the phone" removed and kept off (backup first; TaskbarOffMigration)
            app.lawnchair.preferences.TaskbarOffMigration.run(context, rawDataStore)
        }
    }

    /**
     * Origami settings B+: stores [value] under the stored key [name] as it is (null removes it),
     * for a split row's other screen ([ScreenScope.keyFor]); the screen in use isn't touched.
     */
    suspend fun writeRawValue(name: String, value: Any?) {
        rawDataStore.edit { prefs ->
            prefs.remove(stringPreferencesKey(name))
            if (value != null) with(ScreenScope) { prefs.putRaw(name, value) }
        }
    }

    /** Origami settings B+: Developer options › Restore settings from before B+. */
    suspend fun restoreSettingsFromBeforeBPlus(): String = SettingsBPlusMigration.restoreLatest(context, rawDataStore)

    suspend fun setGestureForApp(
        key: ComponentKey,
        gestureType: GestureType,
        gesture: GestureHandlerConfig,
    ) {
        val cmp = Converters().fromComponentKey(key)
        val key = stringPreferencesKey("$cmp:${gestureType.name}")
        preferencesDataStore.edit { prefs ->
            prefs[key] = kotlinxJson.encodeToString(gesture)
        }
    }

    fun getGestureForApp(key: ComponentKey, gestureType: GestureType): Flow<GestureHandlerConfig> {
        val cmp = Converters().fromComponentKey(key)
        val key = stringPreferencesKey("$cmp:${gestureType.name}")
        return preferencesDataStore.data.map { prefs ->
            prefs[key]?.let {
                runCatching { kotlinxJson.decodeFromString<GestureHandlerConfig>(it) }
                    .getOrDefault(GestureHandlerConfig.NoOp)
            } ?: GestureHandlerConfig.NoOp
        }
    }

    fun getGestureForAppCached(key: ComponentKey, gestureType: GestureType): GestureHandlerConfig {
        val cmp = Converters().fromComponentKey(key)
        val key = stringPreferencesKey("$cmp:${gestureType.name}")
        val prefs = getCachedPreferences()
        return prefs[key]?.let {
            runCatching { kotlinxJson.decodeFromString<GestureHandlerConfig>(it) }
                .getOrDefault(GestureHandlerConfig.NoOp)
        } ?: GestureHandlerConfig.NoOp
    }

    private fun initializeIconShape(shape: IconShape) {
        CustomAdaptiveIconDrawable.sInitialized = true
        CustomAdaptiveIconDrawable.sMaskId = shape.getHashString()
        CustomAdaptiveIconDrawable.sMask = shape.getMaskPath()
    }

    /**
     * Origami: removes stored values by key name, whatever their type and whether or not Origami
     * still has a setting for them (the removed built-in Glance's, see LegacyGlanceFeedCleanup).
     */
    suspend fun removeRawKeys(names: Set<String>) {
        if (names.isEmpty()) return
        rawDataStore.edit { prefs -> names.forEach { prefs.remove(stringPreferencesKey(it)) } }
    }

    override fun close() {
        scope.cancel()
    }

    // Origami: no remote defaults (Lawnchair's live information is never fetched or read)
    @Suppress("UNUSED_PARAMETER")
    private fun getRemoteDefault(key: String): String? = null

    companion object {
        private val Context.preferencesDataStore by preferencesDataStore(
            name = "preferences",
            produceMigrations = { listOf(SharedPreferencesMigration(context = it).produceMigration()) },
        )

        @JvmField
        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getPreferenceManager2)

        @JvmStatic
        fun getInstance(context: Context) = INSTANCE.get(context)!!

        private const val TAG = "PreferenceManager2"
    }
}

@Composable
fun preferenceManager2() = PreferenceManager2.getInstance(LocalContext.current)
