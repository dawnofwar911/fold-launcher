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

package app.lawnchair.layouts

/**
 * Origami: separate home screens for the cover and the inner screen, the storage rules (pure,
 * SeparateLayoutsStorageTest). Plan: docs/plans/SEPARATE_LAYOUTS.md, option C2, milestone M1.
 *
 * One database file, one model. Every home item belongs to a layout: [COVER] (table `favorites`,
 * Launcher3's own) or [INNER] (table [INNER_TABLE], same schema, our code only). With
 * "Same home screen on both screens" on (the default, and the only state before the switch is
 * shown) only `favorites` is read or written, exactly as before: these rules all answer "cover"
 * when the switch is off, whatever the inner table holds.
 */
object HomeLayouts {

    /** Item layout values ([com.android.launcher3.model.data.ItemInfo.layout]). */
    const val COVER = 0
    const val INNER = 1

    const val COVER_TABLE = "favorites"
    const val INNER_TABLE = "favorites_inner"

    /** The inner layout's page order (twin of Launcher3's workspace_screen_order). */
    const val INNER_SCREEN_ORDER_KEY = "workspace_screen_order_inner"
    const val COVER_SCREEN_ORDER_KEY = "workspace_screen_order"

    @JvmStatic
    fun tableOf(layout: Int): String = if (layout == INNER) INNER_TABLE else COVER_TABLE

    @JvmStatic
    fun name(layout: Int): String = if (layout == INNER) "inner" else "cover"

    /**
     * The tables the loader reads, in order. The inner table only with the switch on and the
     * table there; otherwise `favorites` alone, exactly as before (a `favorites_inner` left by a
     * later build, a restored backup or an earlier switch-on is never read while off).
     */
    @JvmStatic
    fun tablesToLoad(separateOn: Boolean, innerTableExists: Boolean): List<String> =
        if (separateOn && innerTableExists) listOf(COVER_TABLE, INNER_TABLE) else listOf(COVER_TABLE)

    /** The layout a row read from [table] belongs to. */
    @JvmStatic
    fun layoutOfTable(table: String): Int = if (table == INNER_TABLE) INNER else COVER

    /**
     * The table a write for an item of [itemLayout] goes to. With the switch off every write goes
     * to `favorites` (an item can't be inner then; if one were, writing it to `favorites` is what
     * the model shows). With the switch on, the item's own table.
     */
    @JvmStatic
    fun tableForWrite(itemLayout: Int, separateOn: Boolean): String =
        if (separateOn) tableOf(itemLayout) else COVER_TABLE

    /** The layout a new item takes: the screen in use's, with the switch on; else the cover. */
    @JvmStatic
    fun layoutForNewItem(separateOn: Boolean, onInnerScreen: Boolean): Int =
        if (separateOn && onInnerScreen) INNER else COVER

    /**
     * The tables whose ids are counted for a new item id. Ids stay unique across both tables
     * whenever the inner table exists (switch on or off), so a copy made later never collides.
     */
    @JvmStatic
    fun idTables(innerTableExists: Boolean): List<String> =
        if (innerTableExists) listOf(COVER_TABLE, INNER_TABLE) else listOf(COVER_TABLE)

    /** The next item id: one past the largest in any of the tables (0 when all are empty). */
    @JvmStatic
    fun nextMaxId(maxIds: List<Int>): Int = maxIds.maxOrNull()?.coerceAtLeast(0) ?: 0

    /**
     * The layout an item added to the database gets (separate layouts, M2): while off, the cover.
     * On: an item going into a folder or stack takes that container's layout ([containerLayout],
     * null when the container isn't a folder or stack in the model); anything else the layout of
     * the screen its writer works for ([writerLayout]: the shown screen's for the launcher's
     * writer, the cover for the model's own background writers until M4 stamps the install queue).
     */
    @JvmStatic
    fun layoutForAddedItem(separateOn: Boolean, writerLayout: Int, containerLayout: Int?): Int = when {
        !separateOn -> COVER
        containerLayout != null -> containerLayout
        else -> writerLayout
    }

    /** The table a new page id is counted in (each layout numbers its pages 0, 1, 2...). */
    @JvmStatic
    fun screenIdTable(layout: Int, separateOn: Boolean): String = tableForWrite(layout, separateOn)

    /** The page order key of [layout]. */
    @JvmStatic
    fun screenOrderKey(layout: Int, separateOn: Boolean): String =
        if (separateOn && layout == INNER) INNER_SCREEN_ORDER_KEY else COVER_SCREEN_ORDER_KEY

    /**
     * Whether `favorites` being recreated empty (Launcher3's createEmptyDB: a failed upgrade, a
     * downgrade it can't parse, a reset) takes the inner table with it: only when the whole file
     * is new. createEmptyDB never makes a new file, so the inner layout is always kept.
     */
    @JvmStatic
    fun dropInnerOnEmptyDb(wholeFileNew: Boolean): Boolean = wholeFileNew
}
