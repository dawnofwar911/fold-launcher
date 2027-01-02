/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.backup.preview

/**
 * Origami: what the backup and restore previews draw, built from a layout's own database rows
 * (the backup's, the copy an Undo puts back, or the current home), never from a screenshot.
 *
 * Both screens are drawn, each at its own grid: the cover as one page, the inner screen as the
 * pair of pages it shows side by side (shared layout), or as its own wide page when the layout
 * has a separate inner home (separate layouts, [build] with `inner`). Pure, so it is unit tested
 * (HomePreviewTest).
 */

/** One row of a launcher layout table: only what the preview draws. */
class PreviewRow(
    val id: Int,
    val container: Int,
    val itemType: Int,
    val screen: Int,
    val cellX: Int,
    val cellY: Int,
    val spanX: Int,
    val spanY: Int,
    val rank: Int,
    /** Icon to draw: [HomePreviewKeys] ("c:" component, "p:" package, "b:" a stored icon). */
    val iconKey: String?,
)

enum class PreviewKind { APP, FOLDER, WIDGET }

/** One thing on a page, in whole cells (a DIY fine grid's sub-cells divided out). */
class PreviewItem(
    val kind: PreviewKind,
    val x: Float,
    val y: Float,
    val spanX: Float,
    val spanY: Float,
    val iconKey: String?,
    /** A folder's first icons (up to four), in folder order. */
    val folderKeys: List<String?> = emptyList(),
)

/** One screen as the preview draws it. */
class PreviewScreen(
    val columns: Int,
    val rows: Int,
    /** The pages shown side by side: 1 (cover, or a wide inner home) or 2 (inner, shared layout). */
    val panels: List<List<PreviewItem>>,
    /** The dock by rank; null = an empty place. */
    val dock: List<PreviewItem?>,
    /** How many pages (or page pairs) this screen scrolls through; dots when more than one. */
    val pageCount: Int,
) {
    val iconKeys: Set<String>
        get() {
            val out = HashSet<String>()
            (panels.flatten() + dock.filterNotNull()).forEach { item ->
                item.iconKey?.let { out += it }
                item.folderKeys.forEach { k -> if (k != null) out += k }
            }
            return out
        }
}

/** Both screens; [blobs] are icons stored in the layout itself ("b:" keys). */
class HomePreview(
    val cover: PreviewScreen,
    val inner: PreviewScreen,
    val blobs: Map<String, ByteArray> = emptyMap(),
) {
    val iconKeys: Set<String> get() = cover.iconKeys + inner.iconKeys
}

/** The grid a layout's rows were written for. */
data class PreviewGrid(
    val columns: Int,
    val rows: Int,
    /** Dock places on the cover / the inner screen (see ScreenPairs.dockIcons). */
    val coverDock: Int,
    val innerDock: Int,
    /** The DIY fine grid's sub-cells per cell the rows were written at (1 = whole cells). */
    val multiplier: Int = 1,
)

/** The separate inner home (separate layouts): its own rows and grid, shown as one wide page. */
class PreviewInner(val rows: List<PreviewRow>, val columns: Int, val gridRows: Int, val multiplier: Int = 1)

/**
 * Separate layouts (M3): when a layout has its own inner home, and that home's grid. Pure, so it
 * is unit tested.
 */
object SeparatePreviewSpec {

    /** Separate layouts' settings file (SeparateLayouts.PREFS + ".xml") and its keys. */
    const val PREFS_XML = "origami_separate_layouts.xml"
    const val KEY_ON = "separate_layouts_on"
    const val KEY_INNER_COLUMNS = "inner_columns"
    const val KEY_INNER_ROWS = "inner_rows"

    /**
     * The inner home's grid (logical columns, rows), or null to draw the shared rows on the inner
     * screen as its pair of pages: separate layouts must have been on ([separateOn]) and the
     * database must hold the inner table. A backup from before separate layouts has neither.
     * Stored 0 = derived (WideHome: twice the cover's columns, the cover's rows).
     */
    @JvmStatic
    fun innerGrid(
        separateOn: Boolean,
        innerTableExists: Boolean,
        coverColumns: Int,
        coverRows: Int,
        storedInnerColumns: Int,
        storedInnerRows: Int,
    ): IntArray? {
        if (!separateOn || !innerTableExists) return null
        return app.lawnchair.layouts.WideHome.homeGrid(true, coverColumns, coverRows, storedInnerColumns, storedInnerRows)
    }

    /**
     * The inner home "Copy cover home to inner screen" ([copy]) or a fresh start (the default
     * inner view: the dock only) would give, from the cover's [rows] written for [coverColumns]
     * (in the rows' own cells, DIY sub-cells included): the same plan the write uses
     * ([app.lawnchair.layouts.LayoutCopy]), drawn before anything changes.
     */
    @JvmStatic
    fun innerAfter(rows: List<PreviewRow>, copy: Boolean, coverColumns: Int): List<PreviewRow> {
        val src = rows.map {
            app.lawnchair.layouts.LayoutCopy.Row(it.id, it.container, it.screen, it.cellX, it.cellY, it.spanX, it.spanY, it.itemType)
        }
        val first = (rows.maxOfOrNull { it.id } ?: 0) + 1
        val plan = if (copy) {
            app.lawnchair.layouts.LayoutCopy.plan(src, coverColumns, first, emptyList())
        } else {
            app.lawnchair.layouts.LayoutCopy.freshStart(src, first)
        }
        val byId = rows.associateBy { it.id }
        return plan.source.mapIndexed { i, s ->
            val r = plan.rows[i]
            val old = byId.getValue(s.id)
            PreviewRow(r.id, r.container, r.itemType, r.screen, r.x, r.y, r.spanX, r.spanY, old.rank, old.iconKey)
        }
    }

    /** [innerGrid] from a backup's separate-layouts settings as read ([prefs]: key to value). */
    @JvmStatic
    fun innerGridFromPrefs(prefs: Map<String, String>, innerTableExists: Boolean, coverColumns: Int, coverRows: Int): IntArray? =
        innerGrid(
            separateOn = prefs[KEY_ON] == "true",
            innerTableExists = innerTableExists,
            coverColumns = coverColumns,
            coverRows = coverRows,
            storedInnerColumns = prefs[KEY_INNER_COLUMNS]?.toIntOrNull() ?: 0,
            storedInnerRows = prefs[KEY_INNER_ROWS]?.toIntOrNull() ?: 0,
        )
}

object HomePreviewBuilder {

    const val CONTAINER_DESKTOP = -100
    const val CONTAINER_HOTSEAT = -101
    const val FIRST_SCREEN = 0

    // LauncherSettings.Favorites item types
    private const val TYPE_APPLICATION = 0
    private const val TYPE_SHORTCUT = 1
    private const val TYPE_FOLDER = 2
    private const val TYPE_DEEP_SHORTCUT = 6
    private const val TYPE_APP_PAIR = 10

    private const val FOLDER_ICONS = 4

    /**
     * Both screens from one layout's [rows] written for [grid]. Shared layout ([inner] null): the
     * same rows on each screen's grid, the cover showing the first page and the inner screen the
     * first pair of pages. Separate layouts: the inner screen draws [inner] on its own grid.
     */
    @JvmStatic
    fun build(rows: List<PreviewRow>, grid: PreviewGrid, inner: PreviewInner? = null, blobs: Map<String, ByteArray> = emptyMap()): HomePreview {
        val cover = screen(rows, grid.columns, grid.rows, grid.multiplier, panels = 1, dockSize = grid.coverDock)
        val innerScreen = if (inner != null) {
            screen(inner.rows, inner.columns, inner.gridRows, inner.multiplier, panels = 1, dockSize = grid.innerDock)
        } else {
            screen(rows, grid.columns, grid.rows, grid.multiplier, panels = 2, dockSize = grid.innerDock)
        }
        return HomePreview(cover, innerScreen, blobs)
    }

    /** One screen: [panels] pages side by side from the first, and [dockSize] dock places. */
    @JvmStatic
    fun screen(rows: List<PreviewRow>, columns: Int, gridRows: Int, multiplier: Int, panels: Int, dockSize: Int): PreviewScreen {
        val m = multiplier.coerceAtLeast(1).toFloat()
        val cols = columns.coerceAtLeast(1)
        val rowCount = gridRows.coerceAtLeast(1)
        val byContainer = rows.filter { it.container >= 0 }.groupBy { it.container }
        val desktop = rows.filter { it.container == CONTAINER_DESKTOP }
        val screens = desktop.map { it.screen }.filter { it >= 0 }.distinct().sorted()
        val first = when {
            screens.isEmpty() || FIRST_SCREEN in screens -> FIRST_SCREEN
            else -> screens.first()
        }
        // Two panels show an even page and the one after it (Launcher3's pairs)
        val start = if (panels > 1) first - Math.floorMod(first, panels) else first
        val shown = (0 until panels.coerceAtLeast(1)).map { start + it }
        val pageCount = if (panels > 1) screens.map { Math.floorDiv(it, panels) }.distinct().size else screens.size
        val panelItems = shown.map { id ->
            desktop.filter { it.screen == id }
                .sortedBy { it.id }
                .mapNotNull { row -> item(row, byContainer, m, cols, rowCount) }
        }
        val dock = arrayOfNulls<PreviewItem>(dockSize.coerceAtLeast(0))
        rows.filter { it.container == CONTAINER_HOTSEAT }.sortedBy { it.id }.forEach { row ->
            val rank = row.screen
            if (rank !in dock.indices || dock[rank] != null) return@forEach
            dock[rank] = item(row, byContainer, 1f, Int.MAX_VALUE, Int.MAX_VALUE, inDock = true)
        }
        return PreviewScreen(cols, rowCount, panelItems, dock.toList(), pageCount.coerceAtLeast(1))
    }

    @JvmStatic
    fun kindOf(itemType: Int): PreviewKind = when (itemType) {
        TYPE_APPLICATION, TYPE_SHORTCUT, TYPE_DEEP_SHORTCUT -> PreviewKind.APP
        TYPE_FOLDER, TYPE_APP_PAIR -> PreviewKind.FOLDER
        else -> PreviewKind.WIDGET // widgets, widget stacks, custom widgets, a search bar
    }

    private fun item(
        row: PreviewRow,
        byContainer: Map<Int, List<PreviewRow>>,
        m: Float,
        columns: Int,
        rows: Int,
        inDock: Boolean = false,
    ): PreviewItem? {
        val kind = kindOf(row.itemType)
        if (inDock) {
            // The dock only holds icons and folders
            if (kind == PreviewKind.WIDGET) return null
            return PreviewItem(kind, row.screen.toFloat(), 0f, 1f, 1f, row.iconKey, folderKeys(kind, row, byContainer))
        }
        val x = row.cellX / m
        val y = row.cellY / m
        if (x < 0f || y < 0f || x >= columns || y >= rows) return null
        val spanX = (row.spanX.coerceAtLeast(1) / m).coerceAtMost(columns - x)
        val spanY = (row.spanY.coerceAtLeast(1) / m).coerceAtMost(rows - y)
        // An icon is one cell, whatever its span says
        val w = if (kind == PreviewKind.WIDGET) spanX else minOf(spanX, 1f).coerceAtLeast(1f / m)
        val h = if (kind == PreviewKind.WIDGET) spanY else minOf(spanY, 1f).coerceAtLeast(1f / m)
        return PreviewItem(kind, x, y, w, h, row.iconKey, folderKeys(kind, row, byContainer))
    }

    private fun folderKeys(kind: PreviewKind, row: PreviewRow, byContainer: Map<Int, List<PreviewRow>>): List<String?> =
        if (kind != PreviewKind.FOLDER) {
            emptyList()
        } else {
            byContainer[row.id].orEmpty().sortedWith(compareBy({ it.rank }, { it.id })).take(FOLDER_ICONS).map { it.iconKey }
        }
}

/** Icon keys: which icon a row draws. */
object HomePreviewKeys {
    const val COMPONENT = "c:"
    const val PACKAGE = "p:"
    const val BLOB = "b:"

    @JvmStatic
    fun component(flattened: String) = COMPONENT + flattened

    @JvmStatic
    fun pkg(packageName: String) = PACKAGE + packageName

    /** The package a key names ("c:pkg/cls" or "p:pkg"), or null. */
    @JvmStatic
    fun packageOf(key: String?): String? = when {
        key == null -> null
        key.startsWith(COMPONENT) -> key.removePrefix(COMPONENT).substringBefore('/').takeIf { it.isNotEmpty() }
        key.startsWith(PACKAGE) -> key.removePrefix(PACKAGE).takeIf { it.isNotEmpty() }
        else -> null
    }

    /** A widget's key from its provider ("pkg/cls"): the app's icon. */
    @JvmStatic
    fun ofProvider(provider: String?): String? =
        provider?.substringBefore('/')?.trim()?.takeIf { it.isNotEmpty() }?.let { pkg(it) }

    private val COMPONENT_IN_URI = Regex("component=([^;]+)")
    private val PACKAGE_IN_URI = Regex("(?:^|;)package=([^;]+)")
    private val SHORTCUT_PACKAGE = Regex("[;#]S\\.?package=([^;]+)|shortcut_package=([^;]+)")

    /**
     * The key for a row's launch intent (Intent.toUri form), without Android: its component, else
     * its package. Nova and Launcher3 both store this form.
     */
    @JvmStatic
    fun ofIntentUri(uri: String?): String? {
        if (uri.isNullOrBlank()) return null
        COMPONENT_IN_URI.find(uri)?.groupValues?.get(1)?.let { comp ->
            val c = comp.trim()
            if (c.contains('/')) {
                val pkg = c.substringBefore('/')
                val cls = c.substringAfter('/')
                val full = if (cls.startsWith(".")) pkg + cls else cls
                return component("$pkg/$full")
            }
        }
        PACKAGE_IN_URI.find(uri)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return pkg(it) }
        SHORTCUT_PACKAGE.find(uri)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { return pkg(it.trim()) }
        return null
    }
}
