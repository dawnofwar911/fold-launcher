package app.lawnchair

import android.content.Context
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.InvariantDeviceProfile.INDEX_DEFAULT
import com.android.launcher3.InvariantDeviceProfile.INDEX_LANDSCAPE
import com.android.launcher3.InvariantDeviceProfile.INDEX_TWO_PANEL_LANDSCAPE
import com.android.launcher3.InvariantDeviceProfile.INDEX_TWO_PANEL_PORTRAIT
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.SafeCloseable
import javax.inject.Inject

@LauncherAppSingleton
class DeviceProfileOverrides @Inject constructor(
    @ApplicationContext private val context: Context,
) : SafeCloseable {
    private val prefs = PreferenceManager.getInstance(context)
    private val preferenceManager2 = PreferenceManager2.getInstance(context)

    private val predefinedGrids = InvariantDeviceProfile.parseAllGridOptions(context)
        .map { option ->
            val gridInfo = DBGridInfo(
                numHotseatColumns = option.numHotseatIcons,
                numRows = option.numRows,
                numColumns = option.numColumns,
            )
            gridInfo to option.name
        }

    fun getGridInfo() = DBGridInfo(prefs)

    fun getGridInfo(gridName: String) = predefinedGrids
        .first { it.second == gridName }
        .first

    fun getGridName(gridInfo: DBGridInfo): String {
        val match = predefinedGrids
            .firstOrNull { it.first.numRows >= gridInfo.numRows && it.first.numColumns >= gridInfo.numColumns }
            ?: predefinedGrids.last()
        return match.second
    }

    fun getCurrentGridName() = getGridName(getGridInfo())

    fun setCurrentGrid(gridName: String) {
        val gridInfo = getGridInfo(gridName)
        prefs.workspaceRows.set(gridInfo.numRows)
        prefs.workspaceColumns.set(gridInfo.numColumns)
        prefs.hotseatColumns.set(gridInfo.numHotseatColumns)
    }

    fun getOverrides(
        defaultGrid: InvariantDeviceProfile.GridOption,
        deviceType: Int,
        previewOverrides: PreviewOverrides? = null,
    ) = Options(
        prefs = prefs,
        prefs2 = preferenceManager2,
        defaultGrid = defaultGrid,
        deviceType = deviceType,
        previewOverrides = previewOverrides ?: PreviewOverrides(),
    )

    /**
     * Fold: the overrides with one screen's settings (separate settings for cover and inner
     * screen, see ScreenScope): [inner] for the two-panel indices the inner screen uses, else the
     * cover's for the phone indices. With separate settings off both are the same.
     */
    fun getOverridesFor(
        defaultGrid: InvariantDeviceProfile.GridOption,
        deviceType: Int,
        previewOverrides: PreviewOverrides?,
        inner: Boolean,
    ): Options = ScreenScope.building(if (inner) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER) {
        getOverrides(defaultGrid, deviceType, previewOverrides)
    }

    fun getTextFactors() = TextFactors(preferenceManager2)
    /**
     * Nothing to release: an app-wide singleton that only reads preferences. Was a TODO() that
     * threw NotImplementedError if the app component was ever closed (AI review item 8).
     */
    override fun close() = Unit

    data class DBGridInfo(
        val numHotseatColumns: Int,
        val numRows: Int,
        val numColumns: Int,
    ) {
        val dbFile get() = "launcher_${numRows}_${numColumns}_$numHotseatColumns.db"

        constructor(prefs: PreferenceManager) : this(
            numHotseatColumns = prefs.hotseatColumns.get(),
            numRows = prefs.workspaceRows.get(),
            numColumns = prefs.workspaceColumns.get(),
        )
    }

    /** Override for any other value that's not a DBGridInfo, extends this value when needed */
    data class PreviewOverrides(
        val foldableDatabaseHotseatIcons: Int? = null,
    )

    data class Options(
        val numAllAppsColumns: Int,
        val numFolderRows: Int,
        val numFolderColumns: Int,

        val iconSizeFactor: Float,
        val allAppsIconSizeFactor: Float,
        val allAppsIconTextSizeFactor: Float,

        val enableTaskbarOnPhone: Boolean,

        val numHotseatRows: Int = 1,
        val numDockPages: Int = 1,

        // Foldable overrides (-1 means don't override)
        val foldableShownHotseatIcons: Int = -1,
        val foldableDatabaseHotseatIcons: Int = -1,
        val foldableDatabaseAllAppsColumns: Int = -1,

        // Origami: Dock style on the inner screen (HomeDockStyle key), foldables only
        val foldHomeDockStyle: String? = null,
        // and its options (HomeDockStyle.Options: tray size, Rest at one row, inline search, recents)
        val foldHomeDockOptions: app.lawnchair.hotseat.HomeDockStyle.Options = app.lawnchair.hotseat.HomeDockStyle.Options.DEFAULT,

        // Origami: dock icons per row on the inner screen (ScreenPairs: its own key, or the one
        // value while "Same settings on both screens" is on); -1 = foldableDatabaseHotseatIcons
        val foldableInnerHotseatIcons: Int = -1,
    ) {
        constructor(
            prefs: PreferenceManager,
            prefs2: PreferenceManager2,
            defaultGrid: InvariantDeviceProfile.GridOption,
            deviceType: Int,
            previewOverrides: PreviewOverrides,
        ) : this(
            numAllAppsColumns = drawerCounts(prefs, prefs2, defaultGrid, deviceType).cover,
            numFolderRows = prefs.folderRows.get(defaultGrid),
            numFolderColumns = prefs2.folderColumns.firstCached(gridOption = defaultGrid),

            iconSizeFactor = prefs2.homeIconSizeFactor.firstCached(),
            allAppsIconSizeFactor = prefs2.drawerIconSizeFactor.firstCached(),
            allAppsIconTextSizeFactor =
            if (prefs2.showIconLabelsInDrawer.firstCached()) {
                prefs2.drawerIconLabelSizeFactor.firstCached()
            } else {
                0f
            },

            enableTaskbarOnPhone = prefs2.enableTaskbarOnPhone.firstCached(),

            numHotseatRows = prefs.hotseatRows.get().coerceIn(1, 2),
            numDockPages = prefs.dockPages.get().coerceIn(1, 5),

            // Origami: dock icons and drawer columns follow "Same settings on both screens"
            // (ScreenPairs, like One UI's Cover screen mirroring). The database's dock size never
            // shrinks for it: it stays at least the inner screen's own key, so no dock item is ever
            // past its end; items a screen can't show stay stored, hidden there (HomeDockStyle).
            foldableShownHotseatIcons = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                dockCounts(prefs, previewOverrides).cover
            } else {
                -1
            },
            foldableDatabaseHotseatIcons = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                maxOf(previewOverrides.foldableDatabaseHotseatIcons ?: prefs.hotseatColumnsUnfolded.get(), dockCounts(prefs, previewOverrides).inner)
            } else {
                -1
            },
            foldableDatabaseAllAppsColumns = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                drawerCounts(prefs, prefs2, defaultGrid, deviceType).inner
            } else {
                -1
            },
            foldableInnerHotseatIcons = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                dockCounts(prefs, previewOverrides).inner
            } else {
                -1
            },
            foldHomeDockStyle = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                prefs.foldHomeDockStyle.get()
            } else {
                null
            },
            foldHomeDockOptions = if (deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                app.lawnchair.hotseat.HomeDockStyleSettings.options(prefs)
            } else {
                app.lawnchair.hotseat.HomeDockStyle.Options.DEFAULT
            },
        )

        companion object {
            /** Dock icons each screen shows (ScreenPairs); the grid picker's preview passes its own inner count. */
            private fun dockCounts(prefs: PreferenceManager, previewOverrides: PreviewOverrides): app.lawnchair.preferences.scope.ScreenPairs.Counts {
                val previewInner = previewOverrides.foldableDatabaseHotseatIcons
                return app.lawnchair.preferences.scope.ScreenPairs.dockIcons(
                    separate = ScreenScope.isEnabled(),
                    cover = prefs.hotseatColumns.get(),
                    inner = previewInner ?: prefs.hotseatColumnsUnfolded.get(),
                    same = if (previewInner != null) -1 else prefs.foldDockIconsSame.get(),
                )
            }

            /** Drawer columns each screen shows (ScreenPairs); one value on a phone. */
            private fun drawerCounts(
                prefs: PreferenceManager,
                prefs2: PreferenceManager2,
                defaultGrid: InvariantDeviceProfile.GridOption,
                deviceType: Int,
            ): app.lawnchair.preferences.scope.ScreenPairs.Counts {
                val cover = prefs2.drawerColumns.firstCached(gridOption = defaultGrid)
                if (deviceType != InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                    return app.lawnchair.preferences.scope.ScreenPairs.Counts(cover, cover)
                }
                return app.lawnchair.preferences.scope.ScreenPairs.drawerColumns(
                    separate = ScreenScope.isEnabled(),
                    cover = cover,
                    inner = prefs2.drawerColumnsUnfolded.firstCached(gridOption = defaultGrid),
                    same = prefs.foldDrawerColumnsSame.get(),
                )
            }
        }

        /**
         * Fold: [inner] (the inner screen's settings, when separate settings for cover and inner
         * screen are on) sets the two-panel indices the inner screen uses; this sets the phone
         * indices (cover) and every single value (drawer and dock columns, database sizes).
         */
        fun applyUi(idp: InvariantDeviceProfile, inner: Options = this) {
            // apply grid size
            idp.numAllAppsColumns = numAllAppsColumns
            idp.numDatabaseAllAppsColumns = numAllAppsColumns
            // Fold: the folder grid set in Settings (Folders: columns / rows, the One UI preset's
            // fixed 4 columns) on every display size: the cover's on the phone indices, the inner
            // screen's on the two-panel ones (FoldFolderGrid; an inner value equal to the phone
            // default is no longer dropped).
            FoldFolderGrid.apply(
                rows = idp.numFolderRows,
                columns = idp.numFolderColumns,
                cover = intArrayOf(numFolderRows, numFolderColumns),
                inner = intArrayOf(inner.numFolderRows, inner.numFolderColumns),
                defaultIndex = INDEX_DEFAULT,
                landscapeIndex = INDEX_LANDSCAPE,
                twoPanelIndices = intArrayOf(INDEX_TWO_PANEL_PORTRAIT, INDEX_TWO_PANEL_LANDSCAPE),
            )

            // Foldable overrides for hotseat and allapps columns
            if (foldableShownHotseatIcons > 0) {
                idp.numShownHotseatIcons = foldableShownHotseatIcons
            }
            if (foldableDatabaseHotseatIcons > 0) {
                idp.numDatabaseHotseatIcons = foldableDatabaseHotseatIcons
            }
            if (foldableDatabaseAllAppsColumns > 0) {
                idp.numDatabaseAllAppsColumns = foldableDatabaseAllAppsColumns
            }

            // Ensure database can hold enough icons for multi-row / multi-page dock, on either
            // screen (Origami: the inner screen's own icons per row and Dock style, HomeDockStyle).
            // The database only grows with these, so an item is never past its end; items past
            // what a screen shows stay in it, hidden on that screen.
            val cover = app.lawnchair.hotseat.HomeDockStyle.Layout(
                idp.numShownHotseatIcons.coerceAtLeast(1),
                numHotseatRows,
                numDockPages,
                fullWidth = false,
            )
            val innerLayout = if (foldableDatabaseHotseatIcons > 0) {
                val innerIcons = if (foldableInnerHotseatIcons > 0) foldableInnerHotseatIcons else foldableDatabaseHotseatIcons
                app.lawnchair.hotseat.HomeDockStyle.inner(foldHomeDockStyle, innerIcons, numHotseatRows, numDockPages, foldHomeDockOptions)
            } else {
                null
            }
            idp.foldInnerHotseatIcons = innerLayout?.icons ?: -1
            val requiredSlots = app.lawnchair.hotseat.HomeDockStyle.databaseSlots(cover, innerLayout, idp.numDatabaseHotseatIcons)
            if (idp.numDatabaseHotseatIcons < requiredSlots) {
                idp.numDatabaseHotseatIcons = requiredSlots
            }

            // apply icon and text size
            idp.iconSize[INDEX_DEFAULT] *= iconSizeFactor
            idp.iconSize[INDEX_LANDSCAPE] *= iconSizeFactor
            idp.iconSize[INDEX_TWO_PANEL_PORTRAIT] *= inner.iconSizeFactor
            idp.iconSize[INDEX_TWO_PANEL_LANDSCAPE] *= inner.iconSizeFactor

            idp.allAppsIconSize[INDEX_DEFAULT] *= allAppsIconSizeFactor
            idp.allAppsIconSize[INDEX_LANDSCAPE] *= allAppsIconSizeFactor
            idp.allAppsIconSize[INDEX_TWO_PANEL_PORTRAIT] *= inner.allAppsIconSizeFactor
            idp.allAppsIconSize[INDEX_TWO_PANEL_LANDSCAPE] *= inner.allAppsIconSizeFactor

            idp.allAppsIconTextSize[INDEX_DEFAULT] *= allAppsIconTextSizeFactor
            idp.allAppsIconTextSize[INDEX_LANDSCAPE] *= allAppsIconTextSizeFactor
            idp.allAppsIconTextSize[INDEX_TWO_PANEL_PORTRAIT] *= inner.allAppsIconTextSizeFactor
            idp.allAppsIconTextSize[INDEX_TWO_PANEL_LANDSCAPE] *= inner.allAppsIconTextSizeFactor
        }
    }

    data class TextFactors(
        val iconTextSizeFactor: Float,
        val allAppsIconTextSizeFactor: Float,
        val iconFolderTextSizeFactor: Float,
    ) {
        constructor(
            prefs2: PreferenceManager2,
        ) : this(
            enableIconText = prefs2.showIconLabelsOnHomeScreen.firstCached(),
            iconTextSizeFactor = prefs2.homeIconLabelSizeFactor.firstCached(),
            enableIconTextFolder = prefs2.showIconLabelsOnHomeScreenFolder.firstCached(),
            iconFolderTextSizeFactor = prefs2.homeIconLabelFolderSizeFactor.firstCached(),
            enableAllAppsIconText = prefs2.showIconLabelsInDrawer.firstCached(),
            allAppsIconTextSizeFactor = prefs2.drawerIconLabelSizeFactor.firstCached(),
        )

        constructor(
            enableIconText: Boolean,
            iconTextSizeFactor: Float,
            enableIconTextFolder: Boolean,
            iconFolderTextSizeFactor: Float,
            enableAllAppsIconText: Boolean,
            allAppsIconTextSizeFactor: Float,
        ) : this(
            iconTextSizeFactor = if (enableIconText) iconTextSizeFactor else 0f,
            allAppsIconTextSizeFactor = if (enableAllAppsIconText) allAppsIconTextSizeFactor else 0f,
            iconFolderTextSizeFactor = if (enableIconTextFolder) iconFolderTextSizeFactor else 0f,
        )
    }

    companion object {
        @JvmField
        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getDPO)
    }
}
