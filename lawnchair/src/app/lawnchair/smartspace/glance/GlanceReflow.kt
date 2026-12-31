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

package app.lawnchair.smartspace.glance

/**
 * Origami: where the home screen's items go when the built-in Glance's size changes (height 1-3
 * rows, width normal / full across the inner screen), so they move out of its way. Pure rules, no
 * Android types (fold/tests, GlanceReflowTest); [GlancePlacementMigration] applies the plan to the
 * workspace database before the loader reads it.
 *
 * The rule (Alex, build 313): the page moves down as a whole, like inserting rows at the top.
 * - Every item on a page shifts down by the same amount, just enough to clear the Glance rows, so
 *   the page keeps its layout (columns, order, gaps). A page whose items already sit below the
 *   Glance doesn't move.
 * - Only the items pushed past the bottom row leave the page. They go to the top of the next page
 *   (in page order, just below that page's Glance rows), keeping their columns and their layout
 *   among themselves; that page then shifts down just enough to make room, and what it pushes past
 *   its bottom carries on the same way (cascading). After the last page, new pages at the end.
 * - When the Glance gets smaller, a page that was laid out right under it moves back up by the
 *   rows freed (only when the size alone changed), keeping its layout.
 * - An item off the grid (a broken row) comes back inside it: columns clamped, a row past the
 *   bottom carries to the next page like the rest. Nothing is ever deleted or resized.
 * - If an item can't fit even on an empty new page, the plan fails and nothing moves (the caller
 *   keeps the current Glance size).
 *
 * [verify] checks any plan's outcome against those rules; the caller writes nothing that fails it.
 */
object GlanceReflow {

    data class Item(val id: Int, val screen: Int, val x: Int, val y: Int, val spanX: Int, val spanY: Int)

    data class Move(
        val id: Int,
        val fromScreen: Int,
        val fromX: Int,
        val fromY: Int,
        val toScreen: Int,
        val toX: Int,
        val toY: Int,
        val why: String,
    ) {
        override fun toString() = "item $id $fromScreen:($fromX,$fromY) -> $toScreen:($toX,$toY) ($why)"
    }

    data class Plan(val ok: Boolean, val moves: List<Move>, val newScreens: List<Int>, val reason: String) {
        val moved: Int get() = moves.size

        /** Whether every move is a page moving back up (the Glance got smaller). */
        val onlyUp: Boolean get() = moves.isNotEmpty() && moves.all { it.why == WHY_UP }
    }

    const val WHY_DOWN = "shift down"
    const val WHY_UP = "shift up"
    const val WHY_NEXT = "onto the next page"
    const val WHY_NEW = "onto a new page"

    /** A safety cap: never more new pages than this from one reflow. */
    const val MAX_NEW_PAGES = 30

    /** An item travelling to the next page: its column and its row inside the travelling block. */
    private class Carried(val item: Item, val x: Int, val relY: Int)

    /**
     * @param columns / rows the grid (DIY fine grid: in sub-cells)
     * @param oldReserved the Glance rows each page was laid out for
     * @param newReserved the Glance rows each page needs now (also asked for new pages' ids)
     * @param allowShift whether a page may move back up when the Glance gets smaller (same
     *   placement, only the size changed). Moving down out of the Glance's way always happens.
     * @param firstNewScreen the first id a new page may take (the database's next screen id)
     * @param step pages move in whole rows of this many cells (DIY fine grid: its multiplier)
     */
    fun plan(
        items: List<Item>,
        columns: Int,
        rows: Int,
        oldReserved: (Int) -> Int,
        newReserved: (Int) -> Int,
        allowShift: Boolean,
        firstNewScreen: Int,
        step: Int = 1,
    ): Plan {
        val unit = step.coerceAtLeast(1)
        if (columns <= 0 || rows <= 0) return Plan(false, emptyList(), emptyList(), "no grid")
        // Never reserve the whole page
        fun reserved(screen: Int, f: (Int) -> Int) = f(screen).coerceIn(0, rows - 1)

        for (it in items) {
            if (it.spanX > columns || it.spanY > rows) {
                return Plan(false, emptyList(), emptyList(), "item ${it.id} (${it.spanX}x${it.spanY}) is bigger than the grid")
            }
        }

        val byScreen = items.groupBy { it.screen }
        val screens = byScreen.keys.sorted()
        val final = LinkedHashMap<Int, Triple<Int, Int, Int>>() // id -> (screen, x, y)
        val whyOf = HashMap<Int, String>()
        var carry = emptyList<Carried>()
        val newScreens = ArrayList<Int>()

        fun place(screen: Int, own: List<Item>, isNew: Boolean): Boolean {
            val res = reserved(screen, newReserved)
            val old = reserved(screen, oldReserved)
            // The travelling block from the page before, at the top just below this page's Glance
            val block = carry.map { c -> Triple(c, c.x, res + c.relY) }
            // Own items, columns brought inside the grid (a broken row), sorted in reading order
            val mine = own.map { it to it.x.coerceIn(0, columns - it.spanX) }
            val minY = mine.minOfOrNull { it.first.y } ?: res
            val k: Int = when {
                mine.isEmpty() -> 0
                block.isEmpty() && allowShift && res < old && minY >= old -> {
                    // Smaller Glance: back up by the rows freed, as far as the page allows
                    maxOf(res - old, res - minY).coerceAtMost(0)
                }
                else -> {
                    // Just enough to clear the Glance rows and the block from the page before
                    var shift = roundUp(maxOf(0, res - minY), unit)
                    val rects = block.map { (c, bx, by) -> intArrayOf(bx, by, c.item.spanX, c.item.spanY) }
                    while (rects.isNotEmpty() && mine.any { (it, x) -> rects.any { r -> hits(x, it.y + shift, it.spanX, it.spanY, r) } }) {
                        shift += unit
                    }
                    shift
                }
            }
            val next = ArrayList<Triple<Item, Int, Int>>() // item, x, y it would take (past the bottom)
            for ((c, bx, by) in block) {
                if (by + c.item.spanY > rows) {
                    next += Triple(c.item, bx, by)
                } else {
                    final[c.item.id] = Triple(screen, bx, by)
                    whyOf[c.item.id] = if (isNew) WHY_NEW else WHY_NEXT
                }
            }
            for ((it, x) in mine) {
                val y = it.y + k
                if (y < 0 || y + it.spanY > rows) {
                    next += Triple(it, x, y)
                } else {
                    final[it.id] = Triple(screen, x, y)
                    if (k != 0 || x != it.x) whyOf[it.id] = if (k < 0) WHY_UP else WHY_DOWN
                }
            }
            if (isNew && block.isNotEmpty() && next.size == block.size) return false // no progress
            // The block for the next page: the same columns, its rows counted from its top item
            val top = next.minOfOrNull { it.third } ?: 0
            carry = next.sortedWith(compareBy({ it.third }, { it.second }))
                .map { (it, x, y) -> Carried(it, x, (y - top).coerceAtLeast(0)) }
            return true
        }

        for (screen in screens) place(screen, byScreen.getValue(screen), isNew = false)

        var next = maxOf(firstNewScreen, (screens.maxOrNull() ?: -1) + 1)
        while (carry.isNotEmpty()) {
            if (newScreens.size >= MAX_NEW_PAGES) {
                return Plan(false, emptyList(), emptyList(), "more than $MAX_NEW_PAGES new pages")
            }
            val big = carry.firstOrNull { it.item.spanY > rows - reserved(next, newReserved) }
            if (big != null) {
                return Plan(false, emptyList(), emptyList(), "item ${big.item.id} (${big.item.spanX}x${big.item.spanY}) doesn't fit below the Glance on any page")
            }
            // Each travelling item starts its own block on an empty page when it has to
            if (!place(next, emptyList(), isNew = true)) {
                // The block is taller than a page: let its first item lead a block of its own
                carry = carry.mapIndexed { i, c -> Carried(c.item, c.x, if (i == 0) 0 else c.relY) }
                if (!place(next, emptyList(), isNew = true)) {
                    return Plan(false, emptyList(), emptyList(), "couldn't lay out the items carried to new pages")
                }
            }
            newScreens += next
            next++
        }

        val moves = ArrayList<Move>()
        for (it in items.sortedWith(compareBy({ it.screen }, { it.y }, { it.x }))) {
            val (s, x, y) = final[it.id] ?: return Plan(false, emptyList(), emptyList(), "item ${it.id} wasn't placed")
            if (s == it.screen && x == it.x && y == it.y) continue
            moves += Move(it.id, it.screen, it.x, it.y, s, x, y, whyOf[it.id] ?: if (s != it.screen) WHY_NEXT else WHY_DOWN)
        }
        val plan = Plan(true, moves, newScreens, if (moves.isEmpty()) "nothing in the way" else "${moves.size} moved")
        val problems = verify(items, plan, columns, rows) { reserved(it, newReserved) }
        if (problems.isNotEmpty()) return Plan(false, emptyList(), emptyList(), "plan failed its checks: ${problems.first()}")
        return plan
    }

    const val WHY_RECOVER = "back on the home screen"

    /**
     * Recovery on a load with no size change: an item off the grid, under the Glance rows or (when
     * the grid doesn't allow overlaps) on top of another item, which the loader would otherwise
     * drop, moves on its own to the first free spot on its page (whole rows of [step] cells), else
     * the next page with room, else a new page. Everything else stays exactly where it is.
     */
    fun recover(
        items: List<Item>,
        columns: Int,
        rows: Int,
        reserved: (Int) -> Int,
        allowOverlap: Boolean,
        firstNewScreen: Int,
        step: Int = 1,
    ): Plan {
        if (columns <= 0 || rows <= 0) return Plan(false, emptyList(), emptyList(), "no grid")
        val unit = step.coerceAtLeast(1)
        fun res(screen: Int) = reserved(screen).coerceIn(0, rows - 1)
        val loose = LinkedHashSet<Int>()
        for (it in items) {
            if (it.spanX > columns || it.spanY > rows) continue // can't be placed anywhere; left alone
            if (it.x < 0 || it.y < 0 || it.x + it.spanX > columns || it.y + it.spanY > rows || it.y < res(it.screen)) loose += it.id
        }
        val rects = HashMap<Int, MutableList<IntArray>>()
        for (it in items.sortedBy { it.id }) {
            if (it.id in loose) continue
            val page = rects.getOrPut(it.screen) { ArrayList() }
            if (!allowOverlap && page.any { r -> hits(it.x, it.y, it.spanX, it.spanY, r) }) {
                loose += it.id
                continue
            }
            page += intArrayOf(it.x, it.y, it.spanX, it.spanY)
        }
        if (loose.isEmpty()) return Plan(true, emptyList(), emptyList(), "nothing to recover")

        fun spot(screen: Int, w: Int, h: Int): IntArray? {
            val page = rects[screen].orEmpty()
            var y = roundUp(res(screen), unit)
            while (y + h <= rows) {
                var x = 0
                while (x + w <= columns) {
                    if (page.none { r -> hits(x, y, w, h, r) }) return intArrayOf(x, y)
                    x += unit
                }
                y += unit
            }
            return null
        }

        val byId = items.associateBy { it.id }
        val screens = items.map { it.screen }.distinct().sorted()
        val moves = ArrayList<Move>()
        val newScreens = ArrayList<Int>()
        var nextNew = maxOf(firstNewScreen, (screens.maxOrNull() ?: -1) + 1)
        for (id in loose.sorted()) {
            val it = byId.getValue(id)
            val order = listOf(it.screen) + screens.filter { s -> s > it.screen } + newScreens
            var placed: Pair<Int, IntArray>? = null
            for (s in order.distinct()) {
                val c = spot(s, it.spanX, it.spanY) ?: continue
                placed = s to c
                break
            }
            while (placed == null) {
                if (newScreens.size >= MAX_NEW_PAGES) return Plan(false, emptyList(), emptyList(), "more than $MAX_NEW_PAGES new pages")
                val s = nextNew++
                newScreens += s
                val c = spot(s, it.spanX, it.spanY)
                if (c == null) return Plan(false, emptyList(), emptyList(), "item $id doesn't fit below the Glance on an empty page")
                placed = s to c
            }
            val (s, c) = placed
            rects.getOrPut(s) { ArrayList() } += intArrayOf(c[0], c[1], it.spanX, it.spanY)
            moves += Move(id, it.screen, it.x, it.y, s, c[0], c[1], WHY_RECOVER)
        }
        val plan = Plan(true, moves, newScreens, "${moves.size} recovered")
        val problems = verify(items, plan, columns, rows) { res(it) }
        // Items too big for the grid are left alone (and reported by the loader as before)
        val real = problems.filterNot { p -> items.any { i -> (i.spanX > columns || i.spanY > rows) && p.startsWith("item ${i.id} ") } }
        if (real.isNotEmpty()) return Plan(false, emptyList(), emptyList(), "recovery failed its checks: ${real.first()}")
        return plan
    }

    /**
     * The problems with [plan]'s outcome for [items] (empty: it is safe to write): every item is
     * still there at its size, inside the grid, below its page's Glance rows, and on no other item
     * it wasn't already on before (DIY free canvas may already overlap; that is left alone).
     */
    fun verify(
        items: List<Item>,
        plan: Plan,
        columns: Int,
        rows: Int,
        allowedPairs: Set<Pair<Int, Int>> = emptySet(),
        reserved: (Int) -> Int,
    ): List<String> {
        val problems = ArrayList<String>()
        val out = items.associateBy { it.id }.toMutableMap()
        for (m in plan.moves) {
            val it = out[m.id]
            if (it == null) {
                problems += "move for unknown item ${m.id}"
                continue
            }
            out[m.id] = it.copy(screen = m.toScreen, x = m.toX, y = m.toY)
        }
        if (out.size != items.size) problems += "item count changed"
        val before = overlappingPairs(items)
        for (it in out.values) {
            if (it.x < 0 || it.y < 0 || it.x + it.spanX > columns || it.y + it.spanY > rows) problems += "item ${it.id} off the grid at ${it.screen}:(${it.x},${it.y})"
            if (it.y < reserved(it.screen)) problems += "item ${it.id} under the Glance at ${it.screen}:(${it.x},${it.y})"
        }
        for (pair in overlappingPairs(out.values.toList())) {
            if (pair !in before && pair !in allowedPairs) problems += "items ${pair.first} and ${pair.second} would overlap"
        }
        return problems
    }

    /**
     * The items the launcher's loader would drop from [items] (LoaderCursor.checkItemPlacement):
     * off the grid (deleted, always), or, when the grid doesn't allow overlaps ([allowOverlap] is
     * false: no DIY fine grid and no overlap setting), under the Glance rows or on another item.
     * Order-independent: of two overlapping items both are counted, as either may be read first.
     * A layout write may never add to this set ([GlancePlacementMigration] reads it back).
     */
    fun loaderDrops(items: List<Item>, columns: Int, rows: Int, allowOverlap: Boolean, reserved: (Int) -> Int): Set<Int> {
        val out = HashSet<Int>()
        for (it in items) {
            if (it.x < 0 || it.y < 0 || it.x + it.spanX > columns || it.y + it.spanY > rows) out += it.id
            else if (!allowOverlap && it.y < reserved(it.screen).coerceIn(0, rows)) out += it.id
        }
        if (!allowOverlap) overlappingPairs(items).forEach { (a, b) -> out += a; out += b }
        return out
    }

    /** One item the last reflow moved: where it was ([fromScreen] …) and where it went ([toScreen] …). */
    data class UndoMove(
        val id: Int,
        val fromScreen: Int,
        val fromX: Int,
        val fromY: Int,
        val toScreen: Int,
        val toX: Int,
        val toY: Int,
    )

    const val WHY_UNDO = "back where it was"
    const val WHY_UNDO_STAYS = "stays (its old spot is taken)"
    const val WHY_UNDO_FREE = "to a free spot (its old spot and its spot were taken)"

    /**
     * Undo of the last reflow, as a plan for [current] (the home screen now, laid out for the
     * Glance size the reflow came from, i.e. after the settings went back):
     * - only items still exactly where the reflow put them go back (the user's own moves since are
     *   kept); they all leave first, so a page that moved down as a whole goes back as a whole;
     * - each takes its old spot when it is inside the grid, below the Glance and not on anything
     *   it wasn't already on before the reflow (DIY free canvas overlaps the user made, such as a
     *   widget a few sub-cells over an icon, come back as they were, never new ones);
     * - one whose old spot is taken stays where it is when that is still clear, else takes the
     *   first free spot (in whole rows of [step]) on its page, a later page or a new page.
     * Checked with [verify]: nothing deleted, resized, off the grid, under the Glance or newly on
     * another item.
     */
    fun undoPlan(
        current: List<Item>,
        moves: List<UndoMove>,
        columns: Int,
        rows: Int,
        reserved: (Int) -> Int,
        firstNewScreen: Int,
        step: Int = 1,
    ): Plan {
        if (columns <= 0 || rows <= 0) return Plan(false, emptyList(), emptyList(), "no grid")
        val unit = step.coerceAtLeast(1)
        fun res(screen: Int) = reserved(screen).coerceIn(0, rows - 1)
        val byId = current.associateBy { it.id }
        val back = moves.filter { m ->
            val it = byId[m.id]
            it != null && it.screen == m.toScreen && it.x == m.toX && it.y == m.toY
        }
        if (back.isEmpty()) return Plan(true, emptyList(), emptyList(), "nothing to put back")
        val going = back.map { it.id }.toSet()
        // Overlaps the user had before the reflow (between items going back) may come back
        val original = current.map { c -> back.firstOrNull { it.id == c.id }?.let { m -> c.copy(screen = m.fromScreen, x = m.fromX, y = m.fromY) } ?: c }
        val allowed = overlappingPairs(original.filter { it.id in going }) + overlappingPairs(current)
        fun key(a: Int, b: Int) = if (a < b) a to b else b to a

        val placed = HashMap<Int, MutableList<Pair<Int, IntArray>>>() // screen -> (id, rect)
        current.filter { it.id !in going }.forEach { placed.getOrPut(it.screen) { ArrayList() } += it.id to intArrayOf(it.x, it.y, it.spanX, it.spanY) }
        fun clear(id: Int, s: Int, x: Int, y: Int, w: Int, h: Int, allowExisting: Boolean): Boolean {
            if (x < 0 || y < 0 || x + w > columns || y + h > rows || y < res(s)) return false
            return placed[s].orEmpty().none { (other, r) -> hits(x, y, w, h, r) && !(allowExisting && key(id, other) in allowed) }
        }
        val final = HashMap<Int, Triple<Int, Int, Int>>()
        val whyOf = HashMap<Int, String>()
        val stuck = ArrayList<Item>()
        for (m in back) {
            val it = byId.getValue(m.id)
            if (clear(it.id, m.fromScreen, m.fromX, m.fromY, it.spanX, it.spanY, allowExisting = true)) {
                placed.getOrPut(m.fromScreen) { ArrayList() } += it.id to intArrayOf(m.fromX, m.fromY, it.spanX, it.spanY)
                final[it.id] = Triple(m.fromScreen, m.fromX, m.fromY)
                whyOf[it.id] = WHY_UNDO
            } else {
                stuck += it
            }
        }
        val screens = current.map { it.screen }.distinct().sorted()
        val newScreens = ArrayList<Int>()
        var nextNew = maxOf(firstNewScreen, (screens.maxOrNull() ?: -1) + 1)
        fun spot(id: Int, s: Int, w: Int, h: Int): IntArray? {
            var y = roundUp(res(s), unit)
            while (y + h <= rows) {
                var x = 0
                while (x + w <= columns) {
                    if (clear(id, s, x, y, w, h, allowExisting = false)) return intArrayOf(x, y)
                    x += unit
                }
                y += unit
            }
            return null
        }
        for (it in stuck) {
            if (clear(it.id, it.screen, it.x, it.y, it.spanX, it.spanY, allowExisting = true)) {
                placed.getOrPut(it.screen) { ArrayList() } += it.id to intArrayOf(it.x, it.y, it.spanX, it.spanY)
                final[it.id] = Triple(it.screen, it.x, it.y)
                whyOf[it.id] = WHY_UNDO_STAYS
                continue
            }
            var target: Pair<Int, IntArray>? = null
            for (s in (listOf(it.screen) + screens.filter { s -> s > it.screen } + newScreens).distinct()) {
                val c = spot(it.id, s, it.spanX, it.spanY) ?: continue
                target = s to c
                break
            }
            while (target == null) {
                if (newScreens.size >= MAX_NEW_PAGES) return Plan(false, emptyList(), emptyList(), "more than $MAX_NEW_PAGES new pages")
                val s = nextNew++
                newScreens += s
                val c = spot(it.id, s, it.spanX, it.spanY) ?: return Plan(false, emptyList(), emptyList(), "item ${it.id} doesn't fit on an empty page")
                target = s to c
            }
            val (s, c) = target
            placed.getOrPut(s) { ArrayList() } += it.id to intArrayOf(c[0], c[1], it.spanX, it.spanY)
            final[it.id] = Triple(s, c[0], c[1])
            whyOf[it.id] = WHY_UNDO_FREE
        }
        val out = ArrayList<Move>()
        for (m in back) {
            val it = byId.getValue(m.id)
            val (s, x, y) = final.getValue(it.id)
            if (s == it.screen && x == it.x && y == it.y) continue
            out += Move(it.id, it.screen, it.x, it.y, s, x, y, whyOf.getValue(it.id))
        }
        val plan = Plan(true, out, newScreens, "${out.size} put back")
        val problems = verify(current, plan, columns, rows, allowed) { res(it) }
        if (problems.isNotEmpty()) return Plan(false, emptyList(), emptyList(), "undo failed its checks: ${problems.first()}")
        return plan
    }

    /** The pairs (smaller id first) of items on the same page that overlap. */
    fun overlappingPairs(items: List<Item>): Set<Pair<Int, Int>> {
        val out = HashSet<Pair<Int, Int>>()
        for ((_, page) in items.groupBy { it.screen }) {
            val sorted = page.sortedBy { it.id }
            for (i in sorted.indices) for (j in i + 1 until sorted.size) {
                val a = sorted[i]
                val b = sorted[j]
                if (a.x < b.x + b.spanX && b.x < a.x + a.spanX && a.y < b.y + b.spanY && b.y < a.y + a.spanY) out += a.id to b.id
            }
        }
        return out
    }

    private fun roundUp(v: Int, unit: Int): Int = if (v <= 0) v else ((v + unit - 1) / unit) * unit

    private fun hits(x: Int, y: Int, w: Int, h: Int, r: IntArray): Boolean =
        x < r[0] + r[2] && r[0] < x + w && y < r[1] + r[3] && r[1] < y + h
}
