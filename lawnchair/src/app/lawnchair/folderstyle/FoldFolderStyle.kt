package app.lawnchair.folderstyle

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import androidx.core.graphics.ColorUtils
import app.lawnchair.LawnchairApp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.icons.shape.IconShape
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.model.ModelWriter
import com.android.launcher3.model.data.FolderInfo
import com.patrykmichalik.opto.core.setBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Fold Launcher: how folders look, closed (the plate on the home screen) and open (the panel).
 *
 * Builds on Lawnchair's own folder settings (folder shape, colour, preview and background opacity,
 * columns and rows, labels, animation speed, Glass & blur), and adds what's needed to look like
 * Pixel or Samsung One UI: a mini-icon grid (2x2 or 3x3), mini-icon size and spacing, separate
 * plate and panel colours, blur per part, the folder's own label, panel corner radius, title on
 * top (large, bold, left) or at the bottom, header buttons (add apps, folder colour), opening
 * centred or next to the folder, and the icon size inside folders.
 *
 * Every default matches what the launcher did before, so nothing changes until a style is picked.
 * Stored in its own SharedPreferences; a per-folder colour is stored in that folder's
 * favorites.options column (see [folderColor]).
 */
object FoldFolderStyle {

    private const val PREFS = "fold_folder_style"

    const val PRESET_PIXEL = "pixel"
    const val PRESET_ONE_UI = "oneui"
    const val PRESET_LAWNCHAIR = "lawnchair"
    const val PRESET_CUSTOM = "custom"

    /** Mini-icons arranged like Pixel (2-4 icons around the centre). */
    const val PREVIEW_PIXEL = 0

    /** Mini-icons in a 2x2 grid, top-left first (One UI). */
    const val PREVIEW_GRID_2 = 2

    /** Mini-icons in a 3x3 grid. */
    const val PREVIEW_GRID_3 = 3

    const val TITLE_BOTTOM = "bottom"
    const val TITLE_TOP = "top"

    const val OPEN_ANCHORED = "anchored"
    const val OPEN_CENTERED = "centered"

    // Keys
    const val KEY_PRESET = "preset"
    const val KEY_SHAPE_FOLLOWS_ICON = "shape_follows_icon"
    const val KEY_PLATE_COLOR = "plate_color"
    const val KEY_PREVIEW_GRID = "preview_grid"
    const val KEY_MINI_ICON_SCALE = "mini_icon_scale"
    const val KEY_MINI_ICON_SPACING = "mini_icon_spacing"
    const val KEY_PLATE_BLUR = "plate_blur"
    const val KEY_SHOW_LABEL = "show_label"
    const val KEY_PANEL_COLOR = "panel_color"
    const val KEY_PANEL_RADIUS_DP = "panel_radius_dp"
    const val KEY_PANEL_BLUR = "panel_blur"
    const val KEY_TITLE_POSITION = "title_position"
    const val KEY_TITLE_SCALE = "title_scale"
    const val KEY_ICON_SCALE = "icon_scale"
    const val KEY_ADD_BUTTON = "header_add_button"
    const val KEY_COLOR_BUTTON = "header_color_button"
    const val KEY_OPEN_POSITION = "open_position"
    // Fold: open folder panel width (share of the home screen's width; 0 = automatic) and the
    // gaps between icons in dp (-1 = the grid's own)
    const val KEY_PANEL_WIDTH = "panel_width"
    const val KEY_ICON_SPACING_H = "icon_spacing_h_dp"
    const val KEY_ICON_SPACING_V = "icon_spacing_v_dp"
    // Fold: open folders shrink their column count to the number of apps (Pixel / upstream);
    // off keeps the configured columns for every folder (One UI)
    const val KEY_FIT_CONTENTS = "fit_to_contents"
    // Fold: the preset the style was last set from; kept when a later change makes it "Custom",
    // so One UI's look (dark plate, title, thin type) holds through small edits
    const val KEY_BASE_PRESET = "base_preset"
    // Fold: draw the open panel and closed plate as a solid tinted plate (One UI): the colour at
    // the set opacity with a light blur behind, never capped or frosted by Glass & blur / Liquid glass
    const val KEY_SOLID_PLATE = "solid_plate"
    // Fold: folder name size in sp (0 = the grid's folder label size times the name size setting)
    const val KEY_TITLE_SIZE_SP = "title_size_sp"
    // Fold: folder name weight (100-900; 0 = Launcher3's, bold when the name is on top)
    const val KEY_TITLE_WEIGHT = "title_weight"

    /** Fold: every key above (copied to the inner screen when separate settings are turned on). */
    @JvmField
    val ALL_KEYS: List<String> = listOf(
        KEY_PRESET, KEY_SHAPE_FOLLOWS_ICON, KEY_PLATE_COLOR, KEY_PREVIEW_GRID, KEY_MINI_ICON_SCALE,
        KEY_MINI_ICON_SPACING, KEY_PLATE_BLUR, KEY_SHOW_LABEL, KEY_PANEL_COLOR, KEY_PANEL_RADIUS_DP,
        KEY_PANEL_BLUR, KEY_TITLE_POSITION, KEY_TITLE_SCALE, KEY_ICON_SCALE, KEY_ADD_BUTTON,
        KEY_COLOR_BUTTON, KEY_OPEN_POSITION, KEY_PANEL_WIDTH, KEY_ICON_SPACING_H, KEY_ICON_SPACING_V,
        KEY_FIT_CONTENTS, KEY_BASE_PRESET, KEY_SOLID_PLATE, KEY_TITLE_SIZE_SP, KEY_TITLE_WEIGHT,
    )

    /** Set in a folder's options when it has its own colour; the RGB sits in bits 8-31. */
    const val FLAG_FOLD_COLOR = 0x00000040

    /** Colours offered for plates, panels and single folders (0 = follow the theme). */
    @JvmField
    val PALETTE = intArrayOf(
        0xFF1F1F1F.toInt(), // dark (One UI)
        0xFF3A3A3C.toInt(), // graphite
        0xFFF2F2F2.toInt(), // light
        0xFFFFFFFF.toInt(),
        0xFF000000.toInt(),
        0xFF3D6FD9.toInt(), // blue
        0xFF26A69A.toInt(), // teal
        0xFF4CAF50.toInt(), // green
        0xFFF9C74F.toInt(), // yellow
        0xFFF57C00.toInt(), // orange
        0xFFE53935.toInt(), // red
        0xFFEC407A.toInt(), // pink
        0xFF7E57C2.toInt(), // purple
    )

    private const val ONE_UI_DARK = 0xFF1F1F1F.toInt()

    /** One UI's open folder plate: dark charcoal, drawn at about 88% over a light blur. */
    const val ONE_UI_PANEL = 0xFF262626.toInt()

    /** One UI's open folder width: about 70% of the screen (measured from One UI 8 screenshots). */
    const val ONE_UI_PANEL_WIDTH = 0.70f

    /** Blur radius, in dp, behind a solid plate: a light blur, so the plate stays a plate. */
    const val SOLID_PLATE_BLUR_DP = 16

    /** Bumped on every change, so settings screens recompose. */
    private val versionFlow = MutableStateFlow(0)
    val version: StateFlow<Int> get() = versionFlow

    @Volatile
    private var sp: SharedPreferences? = null

    // Fold: values read from views while they draw (closed folder previews, the open animation)
    // are kept in memory, so a frame never takes SharedPreferences' lock; cleared on any change.
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private val cacheListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> cache.clear() }

    // Fold: separate settings for the cover and the inner screen: every Folder style value except
    // "shape follows icon" (the folder shape is shared, see ScreenScope) has an inner screen copy
    // in the same file; the cache is cleared when the screen in use changes.
    private val scopeListener = Runnable {
        cache.clear()
        versionFlow.value++
    }

    private fun prefs(context: Context? = null): SharedPreferences? {
        sp?.let { return it }
        val ctx = context?.applicationContext ?: runCatching { LawnchairApp.instance }.getOrNull() ?: return null
        app.lawnchair.preferences.ScreenScope.init(ctx)
        return app.lawnchair.preferences.ScopedSharedPreferences(rawPrefs(ctx)).also {
            it.registerOnSharedPreferenceChangeListener(cacheListener)
            app.lawnchair.preferences.ScreenScope.addListener(scopeListener)
            sp = it
        }
    }

    /** Fold: the Folder style file itself, with both screens' keys (backups, ScreenScope). */
    @JvmStatic
    fun rawPrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Fold: the file name, for backups. */
    const val PREFS_FILE = PREFS

    private inline fun <reified T : Any> cached(key: String, read: () -> T): T {
        // Fold: a DeviceProfile being built for the other screen reads that screen's value
        if (app.lawnchair.preferences.ScreenScope.isBuilding()) return read()
        val hit = cache[key]
        if (hit is T) return hit
        return read().also { cache[key] = it }
    }

    private fun bool(key: String, def: Boolean): Boolean = cached(key) { prefs()?.getBoolean(key, def) ?: def }
    private fun int(key: String, def: Int): Int = cached(key) { prefs()?.getInt(key, def) ?: def }
    private fun float(key: String, def: Float): Float = cached(key) { prefs()?.getFloat(key, def) ?: def }
    private fun string(key: String, def: String): String = cached(key) { prefs()?.getString(key, def) ?: def }

    // ---- Reads (cheap; safe from views) ----

    @JvmStatic fun preset(): String = string(KEY_PRESET, PRESET_LAWNCHAIR)

    /**
     * The preset the style comes from, even after a change made it "Custom". Before this was
     * stored, a custom style with the name on top and the 2x2 mini-icon grid counts as One UI.
     */
    @JvmStatic fun basePreset(): String = cached(KEY_BASE_PRESET) {
        val p = prefs()
        val stored = p?.getString(KEY_BASE_PRESET, null)
        when {
            stored != null -> stored
            preset() != PRESET_CUSTOM -> preset()
            p != null && p.getString(KEY_TITLE_POSITION, TITLE_BOTTOM) == TITLE_TOP &&
                p.getInt(KEY_PREVIEW_GRID, PREVIEW_PIXEL) == PREVIEW_GRID_2 -> PRESET_ONE_UI
            else -> PRESET_CUSTOM
        }
    }

    /** The style is One UI's (picked as the preset, or a custom style made from it). */
    @JvmStatic fun isOneUiLook(): Boolean = basePreset() == PRESET_ONE_UI

    /** Panel and plate are solid tinted plates (One UI), not frosted glass. On for One UI until set. */
    @JvmStatic fun solidPlate(): Boolean = cached(KEY_SOLID_PLATE) {
        val p = prefs()
        if (p != null && p.contains(KEY_SOLID_PLATE)) p.getBoolean(KEY_SOLID_PLATE, false) else isOneUiLook()
    }

    /** Folder name size in sp, or 0 for the grid's folder label size (times [titleScale]). */
    @JvmStatic fun titleSizeSp(): Float = cached(KEY_TITLE_SIZE_SP) {
        val p = prefs()
        when {
            p != null && p.contains(KEY_TITLE_SIZE_SP) -> p.getFloat(KEY_TITLE_SIZE_SP, 0f)
            isOneUiLook() -> 20f
            else -> 0f
        }
    }.coerceIn(0f, 40f)

    /** Folder name weight (100-900), or 0 for Launcher3's (bold when on top). One UI: regular (400). */
    @JvmStatic fun titleWeight(): Int = cached(KEY_TITLE_WEIGHT) {
        val p = prefs()
        when {
            p != null && p.contains(KEY_TITLE_WEIGHT) -> p.getInt(KEY_TITLE_WEIGHT, 0)
            isOneUiLook() -> 400
            else -> 0
        }
    }.let { if (it <= 0) 0 else it.coerceIn(100, 900) }

    /** Closed folder shape follows the app icon shape. Until set, it does when the folder shape is "system". */
    @JvmStatic fun shapeFollowsIcon(context: Context): Boolean {
        val p = prefs(context) ?: return false
        if (p.contains(KEY_SHAPE_FOLLOWS_ICON)) return p.getBoolean(KEY_SHAPE_FOLLOWS_ICON, false)
        return runCatching {
            PreferenceManager2.getInstance(context).folderShape.firstCached().toString() == "system"
        }.getOrDefault(false)
    }

    @JvmStatic fun plateColor(): Int = int(KEY_PLATE_COLOR, 0)
    @JvmStatic fun previewGrid(): Int = int(KEY_PREVIEW_GRID, PREVIEW_PIXEL)

    /** Mini-icons per side of the preview: 3 for a 3x3 grid, else 2. */
    @JvmStatic fun previewSide(): Int = if (previewGrid() == PREVIEW_GRID_3) 3 else 2

    /** Mini-icons shown in a closed folder: 4, or 9 for a 3x3 grid. */
    @JvmStatic fun maxPreviewItems(): Int = previewSide() * previewSide()

    @JvmStatic fun isGridPreview(): Boolean = previewGrid() != PREVIEW_PIXEL
    @JvmStatic fun miniIconScale(): Float = float(KEY_MINI_ICON_SCALE, 1f).coerceIn(0.5f, 1.5f)
    @JvmStatic fun miniIconSpacing(): Float = float(KEY_MINI_ICON_SPACING, 1f).coerceIn(0.3f, 2f)
    @JvmStatic fun plateBlur(): Boolean = bool(KEY_PLATE_BLUR, true)
    @JvmStatic fun showLabel(): Boolean = bool(KEY_SHOW_LABEL, true)
    @JvmStatic fun panelColor(): Int = int(KEY_PANEL_COLOR, 0)

    /** Open panel corner radius in dp, or -1 for the theme's. */
    @JvmStatic fun panelRadiusDp(): Int = int(KEY_PANEL_RADIUS_DP, -1)
    @JvmStatic fun panelBlur(): Boolean = bool(KEY_PANEL_BLUR, true)
    @JvmStatic fun titleOnTop(): Boolean = string(KEY_TITLE_POSITION, TITLE_BOTTOM) == TITLE_TOP
    @JvmStatic fun titleScale(): Float = float(KEY_TITLE_SCALE, 1f).coerceIn(0.7f, 2.2f)

    /** Size of the icons inside an open folder, relative to the grid's own. */
    @JvmStatic fun folderIconScale(): Float = float(KEY_ICON_SCALE, 1f).coerceIn(0.6f, 1.2f)
    @JvmStatic fun addButton(): Boolean = bool(KEY_ADD_BUTTON, false)
    @JvmStatic fun colorButton(): Boolean = bool(KEY_COLOR_BUTTON, false)
    /** Open folder width as a share of the home screen's width inside its padding; 0 = automatic. */
    @JvmStatic fun panelWidthFactor(): Float = cached(KEY_PANEL_WIDTH) {
        // Fold: until set, One UI's style uses its wide panel (92%), others the automatic width
        val p = prefs()
        when {
            p != null && p.contains(KEY_PANEL_WIDTH) -> p.getFloat(KEY_PANEL_WIDTH, 0f)
            isOneUiLook() -> ONE_UI_PANEL_WIDTH
            else -> 0f
        }
    }.let { if (it <= 0f) 0f else it.coerceIn(0.6f, 1f) }

    /** Gap between icons across, in dp; -1 = the grid's own. */
    @JvmStatic fun iconSpacingHDp(): Int = int(KEY_ICON_SPACING_H, -1).coerceAtMost(64)

    /** Gap between rows of icons, in dp; -1 = the grid's own. */
    @JvmStatic fun iconSpacingVDp(): Int = int(KEY_ICON_SPACING_V, -1).coerceAtMost(64)

    /**
     * Open folders size their grid to the apps in them (3 apps = 2x2, upstream / Pixel). Off: every
     * folder has the configured number of columns, filling the first row left to right, and the
     * panel keeps the same width (One UI). Until set it is off when the One UI preset or a panel
     * width is in use, else on.
     */
    @JvmStatic fun fitFolderToContents(): Boolean = cached(KEY_FIT_CONTENTS) {
        val p = prefs()
        when {
            p == null -> true
            p.contains(KEY_FIT_CONTENTS) -> p.getBoolean(KEY_FIT_CONTENTS, true)
            else -> !(isOneUiLook() || panelWidthFactor() > 0f)
        }
    }

    @JvmStatic fun openCentered(): Boolean = string(KEY_OPEN_POSITION, OPEN_ANCHORED) == OPEN_CENTERED

    // ---- Per-folder colour (favorites.options) ----

    /** This folder's own colour (opaque ARGB), or 0 when it has none. */
    @JvmStatic
    fun folderColor(info: FolderInfo?): Int {
        if (info == null || info.options and FLAG_FOLD_COLOR == 0) return 0
        return Color.BLACK or ((info.options ushr 8) and 0xFFFFFF)
    }

    /** Sets (or with 0 clears) [info]'s own colour and saves it. */
    @JvmStatic
    fun setFolderColor(info: FolderInfo, color: Int, writer: ModelWriter?) {
        val old = info.options
        val flags = info.options and 0xFF and FLAG_FOLD_COLOR.inv()
        info.options = if (color == 0) flags else flags or FLAG_FOLD_COLOR or ((color and 0xFFFFFF) shl 8)
        if (writer != null && old != info.options) writer.updateItemInDatabase(info)
    }

    // ---- Colours ----

    /**
     * The closed plate's colour for [info], with the plate opacity applied: the folder's own colour,
     * else the plate colour, else [themeColor] (Lawnchair's folder colour / theme, already with opacity).
     */
    @JvmStatic
    fun plateColorFor(info: FolderInfo?, themeColor: Int, opacity: Float): Int {
        val own = folderColor(info).takeIf { it != 0 } ?: plateColor().takeIf { it != 0 }
            ?: (if (isOneUiLook()) ONE_UI_DARK else 0) // Fold: One UI's plate is dark whatever the theme
        if (own == 0) return themeColor
        return ColorUtils.setAlphaComponent(own, (opacity.coerceIn(0f, 1f) * 255).toInt())
    }

    /** The open panel's fill for [info] (opacity is applied on the drawable): folder colour, panel colour, or [themeColor]. */
    @JvmStatic
    fun panelColorFor(info: FolderInfo?, themeColor: Int): Int {
        val own = ownPanelColor(info)
        return if (own == 0) themeColor else own
    }

    /**
     * The panel colour Folder style sets for [info] (its own, the panel colour, or One UI's dark
     * plate when the style is One UI's and the panel colour follows the theme), or 0 for the theme's.
     */
    @JvmStatic
    fun ownPanelColor(info: FolderInfo?): Int =
        folderColor(info).takeIf { it != 0 } ?: panelColor().takeIf { it != 0 }
            ?: if (isOneUiLook()) ONE_UI_PANEL else 0

    /**
     * A readable text colour over a panel of [fill] at [alpha] (0-255). Over a mostly see-through
     * panel the wallpaper decides, so [darkTextOnWallpaper] (the workspace's own choice) is used.
     */
    @JvmStatic
    fun readableTextColor(fill: Int, alpha: Int, darkTextOnWallpaper: Boolean): Int {
        val effectiveAlpha = alpha / 255f * (Color.alpha(fill) / 255f)
        val dark = if (effectiveAlpha >= 0.45f) {
            ColorUtils.calculateLuminance(fill or Color.BLACK) > 0.5
        } else {
            darkTextOnWallpaper
        }
        return if (dark) 0xDE000000.toInt() else Color.WHITE
    }

    // ---- Writes ----

    enum class Effect { VISUAL, GRID, SHAPE }

    fun setBoolean(context: Context, key: String, value: Boolean, effect: Effect = Effect.VISUAL, custom: Boolean = true) =
        edit(context, effect, custom) { putBoolean(key, value) }

    fun setInt(context: Context, key: String, value: Int, effect: Effect = Effect.VISUAL, custom: Boolean = true) =
        edit(context, effect, custom) { putInt(key, value) }

    fun setFloat(context: Context, key: String, value: Float, effect: Effect = Effect.VISUAL, custom: Boolean = true) =
        edit(context, effect, custom) { putFloat(key, value) }

    fun setString(context: Context, key: String, value: String, effect: Effect = Effect.VISUAL, custom: Boolean = true) =
        edit(context, effect, custom) { putString(key, value) }

    private fun edit(context: Context, effect: Effect, custom: Boolean, block: SharedPreferences.Editor.() -> Unit) {
        val p = prefs(context) ?: return
        val base = basePreset()
        p.edit().apply {
            block()
            if (custom) {
                putString(KEY_PRESET, PRESET_CUSTOM)
                if (!p.contains(KEY_BASE_PRESET)) putString(KEY_BASE_PRESET, base)
            }
        }.apply()
        cache.clear()
        versionFlow.value++
        applyEffect(context, effect)
    }

    /** Marks the style as custom (a Lawnchair folder setting was changed by hand). */
    fun markCustom(context: Context) {
        val p = prefs(context) ?: return
        val base = basePreset()
        p.edit().putString(KEY_PRESET, PRESET_CUSTOM).apply {
            if (!p.contains(KEY_BASE_PRESET)) putString(KEY_BASE_PRESET, base)
        }.apply()
        cache.clear()
        versionFlow.value++
    }

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingGrid = false
    private val applyRunnable = Runnable {
        val app = runCatching { LawnchairApp.instance }.getOrNull() ?: return@Runnable
        if (pendingGrid) {
            pendingGrid = false
            // Rebuilds the device profiles (folder icon size, preview grid) and rebinds.
            InvariantDeviceProfile.INSTANCE.get(app).onPreferencesChanged(app)
        }
        LawnchairLauncher.instance?.recreateIfNotScheduled()
    }

    private fun applyEffect(context: Context, effect: Effect) {
        when (effect) {
            Effect.SHAPE -> refreshShape(context)
            Effect.GRID -> pendingGrid = true
            Effect.VISUAL -> Unit
        }
        handler.removeCallbacks(applyRunnable)
        handler.postDelayed(applyRunnable, 350)
    }

    /**
     * Makes the theme manager re-read the folder shape. When it follows the icon shape, the folder
     * shape preference is set to the icon shape (so the change is seen, and it stays that shape if
     * the switch is turned off later).
     */
    private fun refreshShape(context: Context) {
        if (!shapeFollowsIcon(context)) return
        val prefs2 = PreferenceManager2.getInstance(context)
        runCatching { prefs2.folderShape.setBlocking(prefs2.iconShape.firstCached()) }
    }

    /** Sets the closed folder shape (and stops it following the icon shape). */
    fun setFolderShape(context: Context, shape: IconShape) {
        val base = basePreset()
        prefs(context)?.let { p ->
            p.edit().putBoolean(KEY_SHAPE_FOLLOWS_ICON, false).putString(KEY_PRESET, PRESET_CUSTOM).apply {
                if (!p.contains(KEY_BASE_PRESET)) putString(KEY_BASE_PRESET, base)
            }.apply()
        }
        cache.clear()
        runCatching { PreferenceManager2.getInstance(context).folderShape.setBlocking(shape) }
        versionFlow.value++
        applyEffect(context, Effect.VISUAL)
    }

    /** The folder shape to draw: the app icon shape when it follows it, else [folderShape]. */
    @JvmStatic
    fun effectiveFolderShape(context: Context, folderShape: IconShape, iconShape: IconShape): IconShape =
        if (shapeFollowsIcon(context)) iconShape else folderShape

    // ---- Presets ----

    /**
     * Sets every folder option for [preset] in one go. Columns and rows are Lawnchair's own grid
     * preferences, so the caller applies [Preset.columns] / [Preset.rows] (null = the grid's default).
     */
    fun applyPreset(context: Context, preset: String): Preset {
        val p = presetValues(preset)
        val prefs = prefs(context) ?: return p
        prefs.edit().apply {
            putString(KEY_PRESET, preset)
            putBoolean(KEY_SHAPE_FOLLOWS_ICON, p.shapeFollowsIcon)
            putInt(KEY_PLATE_COLOR, p.plateColor)
            putInt(KEY_PREVIEW_GRID, p.previewGrid)
            putFloat(KEY_MINI_ICON_SCALE, p.miniIconScale)
            putFloat(KEY_MINI_ICON_SPACING, p.miniIconSpacing)
            putBoolean(KEY_PLATE_BLUR, true)
            putBoolean(KEY_SHOW_LABEL, true)
            putInt(KEY_PANEL_COLOR, p.panelColor)
            putInt(KEY_PANEL_RADIUS_DP, p.panelRadiusDp)
            putBoolean(KEY_PANEL_BLUR, true)
            putString(KEY_TITLE_POSITION, p.titlePosition)
            putFloat(KEY_TITLE_SCALE, p.titleScale)
            putFloat(KEY_ICON_SCALE, 1f)
            putBoolean(KEY_ADD_BUTTON, p.headerButtons)
            putBoolean(KEY_COLOR_BUTTON, p.headerButtons)
            putString(KEY_OPEN_POSITION, OPEN_ANCHORED)
            putFloat(KEY_PANEL_WIDTH, p.panelWidth)
            putInt(KEY_ICON_SPACING_H, p.iconSpacingHDp)
            putInt(KEY_ICON_SPACING_V, p.iconSpacingVDp)
            putBoolean(KEY_FIT_CONTENTS, p.fitToContents)
            putString(KEY_BASE_PRESET, preset)
            putBoolean(KEY_SOLID_PLATE, p.solidPlate)
            putFloat(KEY_TITLE_SIZE_SP, p.titleSizeSp)
            putInt(KEY_TITLE_WEIGHT, p.titleWeight)
        }.apply()
        cache.clear()
        val prefs2 = PreferenceManager2.getInstance(context)
        runCatching {
            p.folderShape?.let { prefs2.folderShape.setBlocking(it) }
            prefs2.folderPreviewBackgroundOpacity.setBlocking(p.plateOpacity)
            prefs2.folderBackgroundOpacity.setBlocking(p.panelOpacity)
        }
        versionFlow.value++
        applyEffect(context, Effect.SHAPE)
        applyEffect(context, Effect.GRID)
        return p
    }

    data class Preset(
        val shapeFollowsIcon: Boolean,
        /** The folder shape to set, or null to keep it (when it follows the icon). */
        val folderShape: IconShape?,
        val plateColor: Int,
        val plateOpacity: Float,
        val previewGrid: Int,
        val miniIconScale: Float,
        val miniIconSpacing: Float,
        val panelColor: Int,
        val panelOpacity: Float,
        val panelRadiusDp: Int,
        val titlePosition: String,
        val titleScale: Float,
        val headerButtons: Boolean,
        val columns: Int?,
        val rows: Int?,
        /** Open folder width (share of the home screen's width); 0 = automatic. */
        val panelWidth: Float = 0f,
        /** Gaps between icons in dp; -1 = the grid's own. */
        val iconSpacingHDp: Int = -1,
        val iconSpacingVDp: Int = -1,
        /** Open folders shrink their columns to the apps in them (off = always the set columns). */
        val fitToContents: Boolean = true,
        /** Solid tinted panel and plate instead of frosted glass (One UI). */
        val solidPlate: Boolean = false,
        /** Folder name size in sp; 0 = the grid's folder label size times [titleScale]. */
        val titleSizeSp: Float = 0f,
        /** Folder name weight; 0 = Launcher3's. */
        val titleWeight: Int = 0,
    )

    fun presetValues(preset: String): Preset = when (preset) {
        PRESET_ONE_UI -> Preset(
            shapeFollowsIcon = false,
            folderShape = IconShape.Squircle,
            plateColor = ONE_UI_DARK,
            plateOpacity = 0.55f,
            previewGrid = PREVIEW_GRID_2,
            miniIconScale = 1f,
            miniIconSpacing = 1f,
            panelColor = ONE_UI_PANEL,
            panelOpacity = 0.88f,
            panelRadiusDp = 28,
            titlePosition = TITLE_TOP,
            // One UI's folder name: about 20sp, regular weight, left aligned, one line
            titleScale = 1f,
            titleSizeSp = 20f,
            titleWeight = 400,
            solidPlate = true,
            headerButtons = true,
            columns = 4,
            rows = 4,
            // One UI's open folder is about 70% of the screen, opens next to the folder, 4 columns
            // with 8dp between icons and 16dp between rows
            panelWidth = ONE_UI_PANEL_WIDTH,
            iconSpacingHDp = 8,
            iconSpacingVDp = 16,
            // One UI: every folder is 4 wide, a 3-app folder is one row of 3
            fitToContents = false,
        )
        PRESET_PIXEL -> Preset(
            shapeFollowsIcon = true,
            folderShape = null,
            plateColor = 0,
            plateOpacity = 1f,
            previewGrid = PREVIEW_PIXEL,
            miniIconScale = 1f,
            miniIconSpacing = 1f,
            panelColor = 0,
            panelOpacity = 1f,
            panelRadiusDp = -1,
            titlePosition = TITLE_BOTTOM,
            titleScale = 1f,
            headerButtons = false,
            columns = null,
            rows = null,
        )
        // Lawnchair: back to its own defaults.
        else -> Preset(
            shapeFollowsIcon = false,
            folderShape = runCatching { IconShape.fromString("system", LawnchairApp.instance) }.getOrNull(),
            plateColor = 0,
            plateOpacity = 1f,
            previewGrid = PREVIEW_PIXEL,
            miniIconScale = 1f,
            miniIconSpacing = 1f,
            panelColor = 0,
            panelOpacity = 1f,
            panelRadiusDp = -1,
            titlePosition = TITLE_BOTTOM,
            titleScale = 1f,
            headerButtons = false,
            columns = null,
            rows = null,
        )
    }
}
