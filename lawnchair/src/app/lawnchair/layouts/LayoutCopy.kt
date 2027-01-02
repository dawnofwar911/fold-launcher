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

package app.lawnchair.layouts

/**
 * Origami: the inner screen's own layout, made from the cover's (separate-layouts plan v2; pure,
 * LayoutCopyTest). Two plans:
 *
 * - [freshStart] (turning separate home screens on, and Home screen › "Start inner screen fresh",
 *   since 1 Jan 16:15, like One UI): only the dock, copied as its own items (dock folders and app
 *   pairs with their contents). No pages; the Glance is added by the load as on any new layout.
 * - [plan] (Home screen › "Copy cover home to inner screen"): every row, as below.
 *
 * Both give fully independent items: new ids, and every real widget ([widgetsToRebind]) gets its
 * own new widget id outside this planner ([IndependentWidgets]); none is linked to the cover.
 *
 * Every row of `favorites` is copied once, with a new id:
 * - **Desktop pages are paired onto the wide grid**, the same pairs the inner screen shows today
 *   (Launcher3 pairs page id n with n + 1 for even n): page 2k keeps its cells on inner page k,
 *   page 2k + 1 moves right by the cover's column count ([coverColumns], already in DIY fine-grid
 *   sub-cells) onto the same inner page. So the inner screen looks exactly as before.
 * - **Dock rows** are copied as they are (their own rank and cell).
 * - **Folder, app pair and widget stack contents** (container = the parent's id) point at the
 *   parent's new id. A child whose parent isn't in the table keeps its container as it was.
 * - **Widgets** get a new appWidgetId each (since 1 Jan 16:15; M3's copy kept the cover's id, so
 *   both screens showed one linked widget). Launcher-drawn custom widgets (the Glance) keep theirs:
 *   they are not host ids.
 *
 * [check] then proves the copy: the same number of rows of each type and place, every desktop
 * row inside the wide grid, and no two inner items overlapping unless they overlapped on the
 * cover already (DIY free canvas allows overlaps).
 */
object LayoutCopy {

    const val CONTAINER_DESKTOP = -100
    const val CONTAINER_HOTSEAT = -101

    /** One home row, the columns the copy changes or checks. */
    data class Row(
        val id: Int,
        val container: Int,
        val screen: Int,
        val x: Int,
        val y: Int,
        val spanX: Int = 1,
        val spanY: Int = 1,
        val itemType: Int = 0,
    )

    // LauncherSettings.Favorites item types the plans care about
    const val TYPE_APPWIDGET = 4
    const val TYPE_CUSTOM_APPWIDGET = 5
    const val TYPE_WIDGET_STACK = 100

    /**
     * The copy: [rows] (new ids), [idMap] old id -> new id, the inner [screenOrder]. [source]: the
     * cover rows the plan copies (all of them for [plan], the dock for [freshStart]), which
     * [check] compares the written rows against.
     */
    class Plan(val rows: List<Row>, val idMap: Map<Int, Int>, val screenOrder: List<Int>, val source: List<Row> = emptyList())

    /**
     * The default inner view: the cover's dock copied as the inner screen's own dock (apps,
     * shortcuts, folders and app pairs with their contents, new ids), and one empty first page
     * (the Glance goes on it when it is on). Nothing else of the cover is copied.
     */
    @JvmStatic
    fun freshStart(cover: List<Row>, firstFreeId: Int): Plan {
        val widgetTypes = setOf(TYPE_APPWIDGET, TYPE_CUSTOM_APPWIDGET, TYPE_WIDGET_STACK)
        val keep = LinkedHashSet<Int>()
        cover.filter { it.container == CONTAINER_HOTSEAT && it.itemType !in widgetTypes }.forEach { keep += it.id }
        // what is inside them (a folder's apps, an app pair's two apps), however deep
        var grew = true
        while (grew) {
            grew = false
            cover.forEach { if (it.container >= 0 && it.container in keep && keep.add(it.id)) grew = true }
        }
        val picked = cover.filter { it.id in keep }
        val p = planRows(picked, 0, firstFreeId)
        return Plan(p.first, p.second, listOf(0), picked)
    }

    /** The ids (in [rows]) of the real widgets that need their own new widget id in a copy. */
    @JvmStatic
    fun widgetsToRebind(rows: List<Row>): List<Int> = rows.filter { it.itemType == TYPE_APPWIDGET }.map { it.id }

    /** The inner page a cover desktop page lands on. */
    @JvmStatic
    fun innerPage(coverScreen: Int): Int = if (coverScreen < 0) coverScreen else coverScreen / 2

    /** How far right a cover page's cells move on its inner page (0 for the left page of a pair). */
    @JvmStatic
    fun xOffset(coverScreen: Int, coverColumns: Int): Int =
        if (coverScreen >= 0 && coverScreen % 2 == 1) coverColumns else 0

    /**
     * Plans the copy of [cover] (every row of `favorites`, in table order). New ids start after
     * [firstFreeId] - 1 (one past the largest id in either table). [coverOrder]: the cover's page
     * order (workspace_screen_order); pages not in it follow in id order.
     */
    @JvmStatic
    fun plan(cover: List<Row>, coverColumns: Int, firstFreeId: Int, coverOrder: List<Int>): Plan {
        val p = planRows(cover, coverColumns, firstFreeId)
        return Plan(p.first, p.second, screenOrder(cover, coverOrder), cover)
    }

    private fun planRows(cover: List<Row>, coverColumns: Int, firstFreeId: Int): Pair<List<Row>, Map<Int, Int>> {
        var next = maxOf(firstFreeId, (cover.maxOfOrNull { it.id } ?: 0) + 1)
        val idMap = LinkedHashMap<Int, Int>()
        cover.forEach { idMap[it.id] = next++ }
        val rows = cover.map { r ->
            when {
                r.container == CONTAINER_DESKTOP -> r.copy(
                    id = idMap.getValue(r.id),
                    screen = innerPage(r.screen),
                    x = r.x + xOffset(r.screen, coverColumns),
                )
                r.container >= 0 -> r.copy(id = idMap.getValue(r.id), container = idMap[r.container] ?: r.container)
                else -> r.copy(id = idMap.getValue(r.id))
            }
        }
        return rows to idMap
    }

    /**
     * The inner page order: the cover's pages in their order, each pair once (the first time
     * either page of it comes up). Pages holding items but missing from [coverOrder] come after,
     * by id.
     */
    @JvmStatic
    fun screenOrder(cover: List<Row>, coverOrder: List<Int>): List<Int> {
        val used = cover.filter { it.container == CONTAINER_DESKTOP && it.screen >= 0 }.map { it.screen }.toSortedSet()
        val out = LinkedHashSet<Int>()
        coverOrder.filter { it >= 0 }.forEach { out += innerPage(it) }
        used.forEach { out += innerPage(it) }
        return out.toList()
    }

    /** What [check] found wrong (empty = the copy is exact). */
    @JvmStatic
    fun check(cover: List<Row>, inner: List<Row>, plan: Plan, coverColumns: Int, innerColumns: Int, innerRows: Int): List<String> {
        val problems = ArrayList<String>()
        fun key(r: Row) = r.itemType to when {
            r.container == CONTAINER_DESKTOP -> "desktop"
            r.container == CONTAINER_HOTSEAT -> "dock"
            r.container >= 0 -> "inside"
            else -> "other ${r.container}"
        }
        val before = cover.groupingBy(::key).eachCount()
        val after = inner.groupingBy(::key).eachCount()
        if (before != after) problems += "counts differ: cover $before, inner $after"
        val byId = inner.associateBy { it.id }
        val expected = plan.rows.associateBy { it.id }
        expected.values.forEach { e ->
            val n = byId[e.id]
            if (n == null) {
                problems += "item ${e.id} missing"
            } else if (n != e) {
                problems += "item ${e.id} isn't where the copy put it"
            }
        }
        inner.filter { it.container == CONTAINER_DESKTOP }.forEach {
            // rows already off the cover's grid stay as they were (the cover keeps them too)
            val source = cover.firstOrNull { c -> plan.idMap[c.id] == it.id }
            val wasInside = source == null || (source.x + source.spanX <= coverColumns && source.y + source.spanY <= innerRows)
            if (wasInside && (it.x < 0 || it.y < 0 || it.x + it.spanX > innerColumns || it.y + it.spanY > innerRows)) {
                problems += "item ${it.id} off the wide grid"
            }
        }
        val newOverlaps = overlaps(inner) - overlaps(cover).mapTo(HashSet()) { (a, b) ->
            (plan.idMap[a] ?: a) to (plan.idMap[b] ?: b)
        }
        newOverlaps.firstOrNull()?.let { problems += "items ${it.first} and ${it.second} overlap" }
        return problems
    }

    /** Pairs of desktop items (smaller id first) on the same page whose cells overlap. */
    @JvmStatic
    fun overlaps(rows: List<Row>): Set<Pair<Int, Int>> {
        val out = HashSet<Pair<Int, Int>>()
        rows.filter { it.container == CONTAINER_DESKTOP }.groupBy { it.screen }.values.forEach { page ->
            for (i in page.indices) for (j in i + 1 until page.size) {
                val a = page[i]
                val b = page[j]
                if (a.x < b.x + b.spanX && b.x < a.x + a.spanX && a.y < b.y + b.spanY && b.y < a.y + a.spanY) {
                    out += minOf(a.id, b.id) to maxOf(a.id, b.id)
                }
            }
        }
        return out
    }
}
