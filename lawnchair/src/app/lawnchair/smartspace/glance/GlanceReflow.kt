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
 * Safety (the rules every plan keeps):
 * - nothing is ever deleted or resized: an item keeps its span, a folder stays a folder;
 * - nothing ends up in a reserved Glance row or off the grid, and no two moved items overlap;
 * - a page whose Glance rows only grew (or shrank) and still has room shifts as a whole, keeping
 *   its layout ("shift down" / "shift up");
 * - otherwise only the items in the way move: straight down in their column, else the first free
 *   cell on their page, else onto the next page with room (carried page by page, in reading order,
 *   ahead of later pages' own items), else onto new pages at the end;
 * - if an item can't fit even on an empty new page, the plan fails and nothing moves (the caller
 *   keeps the current Glance size).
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
    }

    /**
     * @param columns / rows the grid (DIY fine grid: in sub-cells)
     * @param oldReserved the Glance rows each page was laid out for
     * @param newReserved the Glance rows each page needs now (also asked for new pages' ids)
     * @param allowShift whether a page may shift as a whole (same placement, only the size changed)
     * @param firstNewScreen the first id a new page may take (the database's next screen id)
     */
    fun plan(
        items: List<Item>,
        columns: Int,
        rows: Int,
        oldReserved: (Int) -> Int,
        newReserved: (Int) -> Int,
        allowShift: Boolean,
        firstNewScreen: Int,
    ): Plan {
        if (columns <= 0 || rows <= 0) return Plan(false, emptyList(), emptyList(), "no grid")
        val moves = ArrayList<Move>()
        val carry = ArrayList<Item>()
        val byScreen = items.groupBy { it.screen }
        val screens = byScreen.keys.sorted()
        // Never reserve the whole page
        fun reserved(screen: Int, f: (Int) -> Int) = f(screen).coerceIn(0, rows - 1)

        for (screen in screens) {
            val page = byScreen.getValue(screen).sortedWith(compareBy({ it.y }, { it.x }))
            val res = reserved(screen, newReserved)
            val old = reserved(screen, oldReserved)
            val d = res - old
            val grid = Grid(columns, rows)
            grid.mark(0, 0, columns, res)

            val canShift = allowShift && d != 0 && page.isNotEmpty() && page.all { it.y >= old } &&
                page.all { it.y + d >= res && it.y + it.spanY + d <= rows }
            if (canShift) {
                // Keep the page's layout: everything moves by the change in Glance rows
                for (item in page) {
                    grid.mark(item.x, item.y + d, item.spanX, item.spanY)
                    moves += Move(item.id, screen, item.x, item.y, screen, item.x, item.y + d, if (d > 0) "shift down" else "shift up")
                }
            } else {
                val blocked = page.filter { it.y < res }
                (page - blocked.toSet()).forEach { grid.mark(it.x, it.y, it.spanX, it.spanY) }
                for (b in blocked) {
                    if (b.spanX > columns || b.spanY > rows) {
                        return Plan(false, emptyList(), emptyList(), "item ${b.id} is bigger than the grid")
                    }
                    if (b.x + b.spanX <= columns && grid.vacant(b.x, res, b.spanX, b.spanY)) {
                        grid.mark(b.x, res, b.spanX, b.spanY)
                        moves += Move(b.id, screen, b.x, b.y, screen, b.x, res, "below the Glance")
                        continue
                    }
                    val cell = grid.firstVacant(b.spanX, b.spanY)
                    if (cell != null) {
                        grid.mark(cell[0], cell[1], b.spanX, b.spanY)
                        moves += Move(b.id, screen, b.x, b.y, screen, cell[0], cell[1], "free cell on its page")
                    } else {
                        carry += b
                    }
                }
            }
            // Items carried from earlier pages take this page's free cells, in order
            placeCarried(carry, grid, screen, moves)
        }

        // Still carrying: new pages at the end
        val newScreens = ArrayList<Int>()
        var next = maxOf(firstNewScreen, (screens.maxOrNull() ?: -1) + 1)
        while (carry.isNotEmpty()) {
            val grid = Grid(columns, rows)
            grid.mark(0, 0, columns, reserved(next, newReserved))
            val before = carry.size
            placeCarried(carry, grid, next, moves)
            if (carry.size == before) {
                val big = carry.first()
                return Plan(false, emptyList(), emptyList(), "item ${big.id} (${big.spanX}x${big.spanY}) doesn't fit below the Glance on any page")
            }
            newScreens += next
            next++
        }
        return Plan(true, moves, newScreens, if (moves.isEmpty()) "nothing in the way" else "${moves.size} moved")
    }

    private fun placeCarried(carry: MutableList<Item>, grid: Grid, screen: Int, moves: MutableList<Move>) {
        val iterator = carry.iterator()
        while (iterator.hasNext()) {
            val c = iterator.next()
            val cell = grid.firstVacant(c.spanX, c.spanY) ?: continue
            grid.mark(cell[0], cell[1], c.spanX, c.spanY)
            moves += Move(c.id, c.screen, c.x, c.y, screen, cell[0], cell[1], "next page with room")
            iterator.remove()
        }
    }

    /** Which cells are taken. */
    private class Grid(val columns: Int, val rows: Int) {
        private val cells = BooleanArray(columns * rows)

        fun mark(x: Int, y: Int, w: Int, h: Int) {
            for (j in maxOf(0, y) until minOf(rows, y + h)) for (i in maxOf(0, x) until minOf(columns, x + w)) {
                cells[j * columns + i] = true
            }
        }

        fun vacant(x: Int, y: Int, w: Int, h: Int): Boolean {
            if (x < 0 || y < 0 || x + w > columns || y + h > rows) return false
            for (j in y until y + h) for (i in x until x + w) if (cells[j * columns + i]) return false
            return true
        }

        /** The first free spot in reading order (top to bottom, left to right). */
        fun firstVacant(w: Int, h: Int): IntArray? {
            for (y in 0..rows - h) for (x in 0..columns - w) if (vacant(x, y, w, h)) return intArrayOf(x, y)
            return null
        }
    }
}
