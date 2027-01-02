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

package app.lawnchair.preferences

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.lawnchair.LawnchairLauncher
import app.lawnchair.blur.GLASS_STYLE_STANDARD
import app.lawnchair.font.FontCache
import app.lawnchair.util.getApkVersionComparison
import app.lawnchair.util.isGestureNavContractCompatible
import app.lawnchair.util.isOnePlusStock
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.InvariantDeviceProfile.INDEX_DEFAULT
import com.android.launcher3.LauncherAppState
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.model.DeviceGridState
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DisplayController
import com.android.launcher3.util.Executors
import com.android.launcher3.util.SafeCloseable
import com.android.quickstep.RecentsModel
import com.google.android.msdl.data.model.FeedbackLevel
import com.google.android.msdl.domain.MSDLPlayer
import javax.inject.Inject

@LauncherAppSingleton
class PreferenceManager @Inject constructor(
    @ApplicationContext private val context: Context,
) : BasePreferenceManager(context),
    SafeCloseable {
    private val idp get() = InvariantDeviceProfile.INSTANCE.get(context)
    private val dc get() = DisplayController.INSTANCE.get(context)
    private val mRecentsModel get() = RecentsModel.INSTANCE.get(context)
    private val las get() = LauncherAppState.INSTANCE.get(context)
    private val reloadIcons: () -> Unit = {
        mRecentsModel.onThemeChanged()
        Executors.MODEL_EXECUTOR.execute {
            // All of this is like refreshAndReloadLauncher in ModelInitializer
            LauncherIcons.clearPool(context)
            las.iconCache.clearMemoryCache()
            las.iconCache.updateIconParams(idp.fillResIconDpi, idp.iconBitmapSize)
            las.model.forceReload()
        }
    }
    private val reloadGrid: () -> Unit = { idp.onPreferencesChanged(context) }

    private val deviceType = dc.info.deviceType

    private val recreate = {
        LawnchairLauncher.instance?.recreateIfNotScheduled()
        Unit
    }

    // Fold: see ScreenScope (separate settings for cover and inner screen)
    override fun needsRecreate(listener: ChangeListener?): Boolean =
        listener != null && (listener === recreate || listener === reloadIcons)

    val iconPackPackage = StringPref("pref_iconPackPackage", "", reloadIcons)
    val themedIconPackPackage = StringPref("pref_themedIconPackPackage", "", reloadIcons)
    val allowRotation = BoolPref("pref_allowRotation", false)

    /** Enables motion-driven interactions that use the device's motion sensors. */
    val motionEnabled = BoolPref("pref_motionEnabled", false)

    /** Enables tilt-to-page gestures while rearranging home-screen items. */
    val panToMoveEnabled = BoolPref("pref_panToMoveEnabled", false)

    /** Controls how far a motion reading must move toward the gesture threshold. */
    val panToMoveSensitivity = FloatPref("pref_panToMoveSensitivity", 0.5f)
    val wrapAdaptiveIcons = BoolPref("prefs_wrapAdaptive", true)
    val transparentIconBackground = BoolPref("prefs_transparentIconBackground", false)
    val shadowBGIcons = BoolPref("pref_shadowBGIcons", true)
    val addIconToHome = BoolPref("pref_add_icon_to_home", true)

    private val isPhone: Boolean get() = deviceType == InvariantDeviceProfile.TYPE_PHONE
    private val isTablet: Boolean get() = deviceType == InvariantDeviceProfile.TYPE_TABLET
    private val isFoldable: Boolean get() = deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY
    private val isDesktop: Boolean get() = deviceType == InvariantDeviceProfile.TYPE_DESKTOP

    val calculatedGridSpec = when {
        // This grid configuration is perfect for Phone, tested against Pixel 7,
        // alternative dense configuration can be 5x5x7
        isPhone -> LayoutConfig(4, 4, 6)

        // This grid configuration is perfect for Tablet, tested against Pixel Tablet
        isTablet -> LayoutConfig(6, 6, 5)

        // This grid configuration is perfect for Foldable, tested against Pixel 10 Pro Fold
        // Note: Hotseat column is 4 when folded, unfolded uses hotseatColumns + 2 or higher number
        // defined in numExtendedHotseatIcons from device profile
        isFoldable -> LayoutConfig(4, 4, 6, 6)

        // This grid configuration is not tested against actual desktop devices,
        // but tablet configuration works perfectly when displayed via emulator
        isDesktop -> LayoutConfig(6, 6, 5)

        // This grid configuration is the fallback for all devices type, this shouldn't be possible
        else -> LayoutConfig(4, 4, 7)
    }

    val hotseatColumns = IntPref("pref_hotseatColumns", calculatedGridSpec.hotseatColumns, reloadGrid)
    val hotseatColumnsUnfolded = IntPref("pref_hotseatColumnsUnfolded", calculatedGridSpec.hotseatColumnsUnfolded, reloadGrid)
    // Origami: the one dock icon count while "Same settings on both screens" is on, used on both
    // screens (One UI's Cover screen mirroring); -1 until set: the two keys above are used.
    // Never the database's key (pref_hotseatColumns names it), see ScreenPairs.
    val foldDockIconsSame = IntPref("pref_foldDockIconsSame", -1, reloadGrid)

    // Origami: the one drawer column count while Same settings is on (-1 until set), ScreenPairs
    val foldDrawerColumnsSame = IntPref("pref_foldDrawerColumnsSame", -1, reloadGrid)
    val hotseatRows = IntPref("pref_hotseatRows", 1, reloadGrid)
    val dockPages = IntPref("pref_dockPages", 1, reloadGrid)

    // Origami: Dock style on the inner screen (app.lawnchair.hotseat.HomeDockStyle): standard,
    // extended (one full-width row), two_rows (two rows + pages). Inner screen only (ScreenOnly).
    val foldHomeDockStyle = StringPref("pref_foldHomeDockStyle", "standard", reloadGrid)

    // Origami: each Dock style's own options (inner screen only, HomeDockStyle.Options; their
    // defaults are what the style did before the option existed, docs/HOME_DOCK.md)
    val foldHomeDockInlineSearch = BoolPref("pref_foldHomeDockInlineSearch", false, reloadGrid)
    val foldHomeDockRestOneRow = BoolPref("pref_foldHomeDockRestOneRow", false, reloadGrid)
    val foldHomeDockTrayApps = IntPref("pref_foldHomeDockTrayApps", 10, reloadGrid)
    val foldHomeDockTrayRecents = BoolPref("pref_foldHomeDockTrayRecents", true)
    val foldHomeDockTrayFolders = BoolPref("pref_foldHomeDockTrayFolders", true)
    val foldHomeDockSplitRecents = IntPref("pref_foldHomeDockSplitRecents", 3, reloadGrid)
    val workspaceColumns = IntPref("pref_workspaceColumns", calculatedGridSpec.workspaceColumns)
    val workspaceRows = IntPref("pref_workspaceRows", calculatedGridSpec.workspaceRows)
    val workspaceIncreaseMaxGridSize = BoolPref("pref_workspace_increase_max_grid_size", false)

    // Fold: DIY fine grid. 1 = off; 2-4 = sub-cells per cell in each direction. Changing it
    // re-inits the grid; the loader converts the items (see app.lawnchair.diy.FineGridDb).
    val foldFineGrid = IntPref("pref_foldFineGrid", 1, reloadGrid)

    // Fold: the precision picked last, used when the fine grid is turned back on.
    val foldFineGridLast = IntPref("pref_foldFineGridLast", 4)

    // Fold: DIY Home - items over an app move aside while it opens (One UI 8 Home Up toggle)
    val foldDiyOverlapAnimation = BoolPref("pref_foldDiyOverlapAnimation", false)

    // Fold animations: unfold paper-crease reveal and folders that open like a sheet (on by default)
    val foldAnimations = BoolPref("pref_foldAnimations", true)

    // Origami: which unfold animation plays (app.lawnchair.foldmotion.UnfoldStyle id); more styles can be added
    val foldUnfoldAnimation = StringPref("pref_foldUnfoldAnimation", "paper")

    // Origami (debug): plays the unfold animation 5x slower, to screenshot it mid-way (Developer options)
    val foldSlowUnfold = BoolPref("pref_foldSlowUnfold", false)

    // Origami: Developer options (System > Advanced > Developer options). "debug" in the key keeps
    // each one shared by both screens (ScreenScope).
    // FoldLog tags left out of fold.log (stored as the ones turned off, so a new tag starts on)
    val debugFoldLogTagsOff = StringSetPref("pref_debugFoldLogTagsOff", emptySet())

    // fold.log keeps verbose lines too (off: debug and up)
    val debugFoldLogVerbose = BoolPref("pref_debugFoldLogVerbose", true)

    // After a crash, the "Bug reports" notification with Share and Copy (the report is saved either way)
    val debugCrashNotification = BoolPref("pref_debugCrashNotification", true)

    // A toast after each unfold: did every moving item land at rest (FoldMotion's rest check)
    val debugRestCheckToast = BoolPref("pref_debugRestCheckToast", false)

    // A toast with frames / janky / worst after an unfold or a feed swipe
    val debugFrameStatsToast = BoolPref("pref_debugFrameStatsToast", false)

    // Developer options › Act as a phone that doesn't fold: Settings and per-screen values take the
    // non-foldable path (FoldDevice); only while Developer options is shown
    val debugActNotFoldable = BoolPref("pref_debugActNotFoldable", false)

    // Origami Dock (work/dock-design/DESIGN.md §9): a dock over apps on the inner screen, drawn by
    // OrigamiDockService (app.lawnchair.dock). "pref_origamiDock" keys are shared by both screens
    // (ScreenScope); the service reads them straight from the shared preferences and listens for
    // changes, nothing polls.
    val origamiDockEnabled = BoolPref("pref_origamiDockEnabled", false)
    val origamiDockTrigger = StringPref("pref_origamiDockTrigger", "bottom")
    val origamiDockStripHeight = IntPref("pref_origamiDockStripHeight", 14)
    val origamiDockStripWidth = IntPref("pref_origamiDockStripWidth", 60)
    val origamiDockHandleHint = BoolPref("pref_origamiDockHandleHint", false)
    val origamiDockHoldToOpen = BoolPref("pref_origamiDockHoldToOpen", false)
    val origamiDockDebugStrip = BoolPref("pref_origamiDockDebugStrip", false)
    val origamiDockShellSplit = BoolPref("pref_origamiDockShellSplit", true)
    val origamiDockSplitCover = BoolPref("pref_origamiDockSplitCover", true)
    val origamiDockPinned = StringPref("pref_origamiDockPinned", "home")

    /** Pinned apps › Custom: the dock's own list (app.lawnchair.dock.DockCustomPins), the Home dock untouched. */
    val origamiDockCustomApps = StringPref("pref_origamiDockCustomApps", "")

    /** Saved app pairs (app.lawnchair.dock.DockPairs). */
    val origamiDockPairs = StringPref("pref_origamiDockPairs", "")
    val origamiDockRecents = IntPref("pref_origamiDockRecents", 3)
    val origamiDockDrawerButton = BoolPref("pref_origamiDockDrawerButton", true)
    val origamiDockAutoHide = IntPref("pref_origamiDockAutoHide", 4)
    val origamiDockHideKeyboard = BoolPref("pref_origamiDockHideKeyboard", true)
    val origamiDockKeyboardMode = StringPref("pref_origamiDockKeyboardMode", "handle")
    val origamiDockHideFullscreen = BoolPref("pref_origamiDockHideFullscreen", true)
    val origamiDockHaptics = BoolPref("pref_origamiDockHaptics", true)

    // The disclosure (board 07) agreed to: "<text version>@<yyyy-MM-dd>"; a new text version asks again
    val origamiDockConsent = StringPref("pref_origamiDockConsent", "")
    val folderRows = IdpIntPref("pref_folderRows", { numFolderRows[INDEX_DEFAULT] }, reloadGrid)

    val drawerOpacity = FloatPref("pref_drawerOpacity", .5f, recreate)
    val coloredBackgroundLightness = FloatPref("pref_coloredBackgroundLightness", 1F)
    val feedProvider = StringPref("pref_feedProvider", "")
    // Origami: "Trust any feed app" (Developer options, debug builds only). Release builds never
    // read it as on (FeedBridge) and clear it at start (OrigamiDevTools.enforceReleaseDefaults).
    val ignoreFeedWhitelist = BoolPref("pref_ignoreFeedWhitelist", false)
    val launcherTheme = StringPref("pref_launcherTheme", "system")
    val overrideWindowCornerRadius = BoolPref("pref_overrideWindowCornerRadius", false, recreate)
    val windowCornerRadius = IntPref("pref_windowCornerRadius", 80, recreate)
    val autoLaunchRoot = BoolPref("pref_autoLaunchRoot", false)
    val wallpaperScrolling = BoolPref("pref_wallpaperScrolling", true)
    val infiniteScrolling = BoolPref("pref_infiniteScrolling", false)
    val enableDebugMenu = BoolPref("pref_enableDebugMenu", false)
    val vibrationFeedbackLevel: IntPref = IntPref(
        "pref_vibrationFeedbackLevel",
        FeedbackLevel.DEFAULT.ordinal,
    ) {
        normalizeVibrationFeedbackLevel()
    }
    val customAppName = object : MutableMapPref<ComponentKey, String>("pref_appNameMap", reloadGrid) {
        override fun flattenKey(key: ComponentKey) = key.toString()
        override fun unflattenKey(key: String) = ComponentKey.fromString(key)!!
        override fun flattenValue(value: String) = value
        override fun unflattenValue(value: String) = value
    }

    val recentActionOrder = StringPref("pref_recentActionOrder", "0,1,2,3,4", recreate)

    private val fontCache = FontCache.INSTANCE.get(context)

    // Origami: fresh installs default to Origami Sans; existing installs keep the default they
    // had (OrigamiLook).
    private val origamiFonts = app.lawnchair.util.OrigamiLook.usesOrigamiDefaults(context)
    val fontWorkspace = FontPref("pref_workspaceFont", if (origamiFonts) fontCache.origamiText else fontCache.uiText, recreate)
    val fontHeading = FontPref("pref_fontHeading", if (origamiFonts) fontCache.origamiText else fontCache.uiRegular, recreate)
    val fontHeadingMedium = FontPref("pref_fontHeadingMedium", if (origamiFonts) fontCache.origamiTextMedium else fontCache.uiMedium, recreate)
    val fontBody = FontPref("pref_fontBody", if (origamiFonts) fontCache.origamiText else fontCache.uiText, recreate)
    val fontBodyMedium = FontPref("pref_fontBodyMedium", if (origamiFonts) fontCache.origamiTextMedium else fontCache.uiTextMedium, recreate)

    // TODO REMOVE
    val deviceSearch = BoolPref("device_search", false, recreate)
    val searchResultShortcuts = BoolPref("pref_searchResultShortcuts", false)
    val searchResultPeople = BoolPref("pref_searchResultPeople", false, recreate)
    val searchResultPixelTips = BoolPref("pref_searchResultPixelTips", false)
    val searchResultSettings = BoolPref("pref_searchResultSettings", false)
    // Fold: calculator and settings results are on by default in the fold build
    val searchResultCalculator = BoolPref("pref_searchResultCalculator", app.lawnchair.util.OrigamiBuild.isOrigami(context))

    val searchResultApps = BoolPref("pref_searchResultApps", true, recreate)
    val searchResultFilesToggle = BoolPref("pref_searchResultFiles", false, recreate)
    val searchResultAllFiles = BoolPref("pref_searchResultAllFiles", false, recreate)
    val searchResultAudio = BoolPref("pref_searchResultAudio", false, recreate)
    val searchResultVisualMedia = BoolPref("pref_searchResultVisualMedia", false, recreate)
    val searchResultStartPageSuggestion = BoolPref("pref_searchResultStartPageSuggestion", true, recreate)
    val searchResultSettingsEntry = BoolPref("pref_searchResultSettingsEntry", app.lawnchair.util.OrigamiBuild.isOrigami(context), recreate)
    val searchResulRecentSuggestion = BoolPref("pref_searchResultRecentSuggestion", false, recreate)

    val themedIcons = BoolPref("themed_icons", false, reloadIcons)
    val drawerThemedIcons = BoolPref("drawer_themed_icons", false, reloadIcons)

    val hotseatQsbCornerRadius = FloatPref("pref_hotseatQsbCornerRadius", 1F, recreate)
    val hotseatQsbAlpha = IntPref("pref_searchHotseatTranparency", 100, recreate)
    val hotseatQsbStrokeWidth = FloatPref("pref_searchStrokeWidth", 0F, recreate)
    val hotseatBG = BoolPref("pref_hotseatBG", false, recreate)
    val hotseatBGHorizontalInsetLeft = IntPref("pref_hotseatBGHRinsetLeft", 0, recreate)
    val hotseatBGVerticalInsetTop = IntPref("pref_hotseatBGVRinsetTop", 0, recreate)
    val hotseatBGHorizontalInsetRight = IntPref("pref_hotseatBGHRinsetRight", 0, recreate)
    val hotseatBGVerticalInsetBottom = IntPref("pref_hotseatBGVRinsetBottom", 0, recreate)

    val hotseatBGAlpha = IntPref("pref_hotseatBGTransparency", 100, recreate)

    val enableWallpaperBlur = BoolPref("pref_enableWallpaperBlur", false, recreate)
    val wallpaperBlur = IntPref("pref_wallpaperBlur", 25, recreate)
    val wallpaperBlurFactorThreshold = FloatPref("pref_wallpaperBlurFactor", 3.0F, recreate)

    // Glass & Blur (blur-engine). Everything is off unless the master switch is on.
    val glassBlurEnabled = BoolPref("pref_glassBlurEnabled", false, recreate)
    val glassBlurStyle = StringPref("pref_glassBlurStyle", GLASS_STYLE_STANDARD, recreate)
    val glassBlurRadius = IntPref("pref_glassBlurRadius", 24, recreate)
    // Origami: applied live (GlassLive), no launcher restart; so a different value on the cover
    // and the inner screen (separate settings) doesn't make a fold recreate the launcher.
    val glassMaxOpacity = IntPref("pref_glassMaxOpacity", 80)

    init {
        // Changes in Settings and the screen in use switching (separate settings) both land here
        glassMaxOpacity.addListener {
            runCatching { app.lawnchair.theme.blur.GlassLive.onMaxOpacityChanged(glassMaxOpacity.get()) }
        }
    }
    val glassTextureEnabled = BoolPref("pref_glassTextureEnabled", false, recreate)
    val glassTextureIntensity = IntPref("pref_glassTextureIntensity", 20, recreate)
    // Origami: film grain (as before) or Origami's paper grain. Only drawn when the texture is on.
    val glassTextureStyle = StringPref("pref_glassTextureStyle", app.lawnchair.blur.GLASS_TEXTURE_FILM, recreate)
    val glassSurfaceSheets = BoolPref("pref_glassSurfaceSheets", true, recreate)
    val glassSurfaceFolders = BoolPref("pref_glassSurfaceFolders", true, recreate)
    val glassSurfaceDock = BoolPref("pref_glassSurfaceDock", true, recreate)

    // Fold: a soft plate behind the 2-row At a Glance. Off by default: on a busy wallpaper even a
    // faint plate read as a box around Glance, so it is opt-in (At a Glance settings).
    // Applied live by each Glance card (BcSmartspaceCard listens), no launcher restart.
    val glanceBoldPlate = BoolPref("pref_foldGlanceBoldPlate", false)

    // Origami: the plate in the frosted glass of the wide layouts' small cards (Alex, build 313)
    val glanceBoldPlateFrosted = BoolPref("pref_foldGlanceBoldPlateFrosted", false)
    val glassSurfaceSearch = BoolPref("pref_glassSurfaceSearch", true, recreate)
    val glassSurfaceDrawer = BoolPref("pref_glassSurfaceDrawer", true, recreate)
    val glassSurfacePopups = BoolPref("pref_glassSurfacePopups", true, recreate)
    val glassSurfaceWidgets = BoolPref("pref_glassSurfaceWidgets", true, recreate)

    // Off by default: it blurs the home screen wallpaper all the time, not only behind a surface.
    val glassSurfaceWallpaper = BoolPref("pref_glassSurfaceWallpaper", false, recreate)

    // Copies a live wallpaper through Shizuku when the compositor can't blur; see LiveWallpaperCapture.
    val glassLiveWallpaperCapture = BoolPref("pref_glassLiveWallpaperCapture", false, recreate)

    // Frames per second of that capture; 0 follows the display. Read when the launcher resumes.
    val glassLiveWallpaperFps = IntPref("pref_glassLiveWallpaperFps", 0)

    val drawerList = BoolPref("pref_drawerList", true, recreate)
    val folderApps = BoolPref("pref_hideFolderApps", true, reloadGrid)
    val hideSingleAppFolders = BoolPref("pref_hideSingleAppFolders", true, reloadGrid)

    val recentsActionScreenshot = BoolPref("pref_recentsActionScreenshot", !isOnePlusStock)
    val recentsActionShare = BoolPref("pref_recentsActionShare", isOnePlusStock)
    val recentsActionLens = BoolPref("pref_recentsActionLens", true)
    val recentsActionClearAll = BoolPref("pref_clearAllAsAction", false)
    val recentsActionLocked = BoolPref("pref_lockedAsAction", false)
    val recentsTranslucentBackground = BoolPref("pref_recentsTranslucentBackground", true, recreate)
    val recentsTranslucentBackgroundAlpha = FloatPref("pref_recentTranslucentBackgroundAlpha", .5f, recreate)

    val hideVersionInfo = BoolPref("pref_hideVersionInfo", false)
    val pseudonymVersion = StringPref("pref_pseudonymVersion", "Bubble Tea")
    val enableGnc = BoolPref("pref_enableGnc", isGestureNavContractCompatible, recreate)
    val hasOpenedSettings = BoolPref("pref_hasOpenedSettings", false)

    val lawnchairMajorVersion = IntPref(
        "pref_lawnchairMajorVersion",
        context.getApkVersionComparison().first[0],
    )

    val forceIconMonochrome = BoolPref("pref_forceIconMonochrome", false)
    val prioritizeThemedIconSource = BoolPref("pref_prioritizeThemedIconSource", false, reloadIcons)

    override fun close() {
        TODO("Not yet implemented")
    }

    private fun normalizeVibrationFeedbackLevel() {
        val storedLevel = vibrationFeedbackLevel.get()
        val normalizedLevel = storedLevel.toFeedbackLevel().ordinal
        if (storedLevel != normalizedLevel) {
            vibrationFeedbackLevel.set(normalizedLevel)
        }
        MSDLPlayer.SYSTEM_FEEDBACK_LEVEL = FeedbackLevel.entries[normalizedLevel]
    }

    init {
        sp.registerOnSharedPreferenceChangeListener(this)
        migratePrefs(CURRENT_VERSION) { oldVersion ->
            if (oldVersion < 2) {
                val gridState = DeviceGridState(context).toProtoMessage()
                if (gridState.hotseatCount != -1) {
                    val colsAndRows = gridState.gridSize.split(",")
                    workspaceColumns.set(colsAndRows[0].toInt())
                    workspaceRows.set(colsAndRows[1].toInt())
                    hotseatColumns.set(gridState.hotseatCount)
                }
            }
        }
        normalizeVibrationFeedbackLevel()
    }

    companion object {
        private const val CURRENT_VERSION = 2

        @JvmField
        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getPreferenceManager)

        @JvmStatic
        fun getInstance(context: Context) = INSTANCE.get(context)!!
    }
}

private fun Int.toFeedbackLevel() = FeedbackLevel.entries.getOrNull(this) ?: FeedbackLevel.DEFAULT

@Composable
fun preferenceManager() = PreferenceManager.getInstance(LocalContext.current)

/**
 * Grid layout configuration for a device's workspace.
 *
 * @param hotseatColumns The amount of column the dock can contain
 * @param workspaceColumns The amount of column the home screen can contain
 * @param workspaceRows The amount of row the home screen can contain
 * @param hotseatColumnsUnfolded The amount of column the dock can contain when unfolded (foldables only)
 */
data class LayoutConfig(
    /**
     * Hotseat columns refer to the amount of column the dock can contain.
     * For foldables, this is the folded (closed) state.
     */
    val hotseatColumns: Int,

    /**
     * Workspace columns refer to the amount of column the home screen can contain.
     */
    val workspaceColumns: Int,

    /**
     * Workspace rows refer to the amount of row the home screen can contain.
     */
    val workspaceRows: Int,

    /**
     * Hotseat columns when the foldable is in unfolded (opened) state.
     * For non-foldable devices, this must be equals to [hotseatColumns].
     */
    val hotseatColumnsUnfolded: Int = hotseatColumns,
)
