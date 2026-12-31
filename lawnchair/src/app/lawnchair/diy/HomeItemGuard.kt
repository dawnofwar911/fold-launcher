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

package app.lawnchair.diy

/**
 * Origami: the home item-count guard (separate-layouts plan, M0; pure, HomeItemGuardTest).
 *
 * Alex's rule: never delete, shrink or move home items without a snapshot and Undo. Every bulk
 * write to a home table (fine-grid conversion, Glance reflow and its Undo, the pile-up recovery,
 * putting a backup or an import's Undo copy back) counts the table's rows by item type before it
 * writes and again before it commits ([HomeItemGuardDb]). When fewer rows of any type are left
 * than the batch may leave, it refuses: the transaction is rolled back, so nothing changes, and
 * one "home item guard: ... refused" line goes to the FoldHome log with the counts.
 *
 * What a batch may leave ([Expect]):
 * - [Expect.Same]: moves only (positions, pages, spans). Every type keeps its count.
 * - [Expect.NoLoss]: may add (a Glance widget, a page), never remove.
 * - [Expect.Exactly]: replaces the table with a copy of [Expect.Exactly.rows] rows (a backup put
 *   back); the copy must arrive whole.
 * - [Expect.Replace]: a deliberate replace with its own Undo copy taken first (Import layout).
 *   Never refused; the counts are logged so a loss can be traced.
 */
object HomeItemGuard {

    const val TAG = "FoldHome"

    /** One row's place: the desktop, the dock, or inside a folder / stack / app pair. */
    enum class Place { DESKTOP, DOCK, INSIDE, OTHER }

    /** Rows by item type and place. Types are Launcher3's ITEM_TYPE values. */
    data class Counts(val rows: Map<Pair<Int, Place>, Int>) {
        val total: Int get() = rows.values.sum()

        fun ofType(type: Int): Int = rows.entries.sumOf { (k, v) -> if (k.first == type) v else 0 }

        val types: Set<Int> get() = rows.keys.mapTo(sortedSetOf()) { it.first }

        /** "165 rows: app 118 (desktop 9, dock 5, inside 104), folder 11, widget 9". */
        fun summary(): String = buildString {
            append(total).append(" rows")
            val byType = types.map { t -> t to ofType(t) }
            if (byType.isNotEmpty()) {
                append(": ")
                append(byType.joinToString(", ") { (t, n) -> "${typeName(t)} $n" })
            }
        }

        companion object {
            @JvmField
            val EMPTY = Counts(emptyMap())

            /** Counts from (itemType, container) pairs, one per row. */
            @JvmStatic
            fun of(rows: Iterable<Pair<Int, Int>>): Counts {
                val m = linkedMapOf<Pair<Int, Place>, Int>()
                rows.forEach { (type, container) ->
                    val k = type to placeOf(container)
                    m[k] = (m[k] ?: 0) + 1
                }
                return Counts(m)
            }
        }
    }

    sealed class Expect {
        object Same : Expect() { override fun toString() = "moves only" }
        object NoLoss : Expect() { override fun toString() = "no loss" }
        data class Exactly(val rows: Int) : Expect() { override fun toString() = "exactly $rows rows" }
        object Replace : Expect() { override fun toString() = "replace (Undo copy taken first)" }
    }

    data class Verdict(val ok: Boolean, val line: String)

    /** Thrown inside a guarded transaction to roll it back. */
    class Refused(val verdict: Verdict) : RuntimeException(verdict.line)

    const val CONTAINER_DESKTOP = -100
    const val CONTAINER_HOTSEAT = -101

    @JvmStatic
    fun placeOf(container: Int): Place = when {
        container == CONTAINER_DESKTOP -> Place.DESKTOP
        container == CONTAINER_HOTSEAT -> Place.DOCK
        container >= 0 -> Place.INSIDE
        else -> Place.OTHER
    }

    @JvmStatic
    fun typeName(type: Int): String = when (type) {
        0 -> "app"
        1 -> "shortcut"
        2 -> "folder"
        4 -> "widget"
        5 -> "custom widget"
        6 -> "deep shortcut"
        10 -> "app pair"
        100 -> "widget stack"
        else -> "type $type"
    }

    /**
     * Whether a batch labelled [label] that found [before] may commit [after] under [expect].
     * The line names what went missing, for the log.
     */
    @JvmStatic
    fun check(label: String, table: String, before: Counts, after: Counts, expect: Expect): Verdict {
        val lost = (before.types + after.types).mapNotNull { t ->
            val b = before.ofType(t)
            val a = after.ofType(t)
            if (a < b) "${typeName(t)} $b -> $a" else null
        }
        val head = "home item guard: $label on $table ($expect)"
        return when (expect) {
            Expect.Same -> {
                val gained = (before.types + after.types).mapNotNull { t ->
                    val b = before.ofType(t)
                    val a = after.ofType(t)
                    if (a > b) "${typeName(t)} $b -> $a" else null
                }
                if (lost.isEmpty() && gained.isEmpty()) {
                    Verdict(true, "$head: ok, ${after.summary()}")
                } else {
                    Verdict(false, "$head: refused, rolled back, nothing changed: ${(lost + gained).joinToString(", ")} (before ${before.summary()})")
                }
            }
            Expect.NoLoss ->
                if (lost.isEmpty()) {
                    Verdict(true, "$head: ok, ${before.total} -> ${after.total} rows")
                } else {
                    Verdict(false, "$head: refused, rolled back, nothing changed: ${lost.joinToString(", ")} (before ${before.summary()})")
                }
            is Expect.Exactly ->
                if (after.total == expect.rows) {
                    Verdict(true, "$head: ok, ${after.summary()}")
                } else {
                    Verdict(false, "$head: refused, rolled back, nothing changed: ${after.total} rows written of ${expect.rows} (before ${before.summary()})")
                }
            Expect.Replace ->
                Verdict(true, "$head: ${before.summary()} -> ${after.summary()}" + if (lost.isEmpty()) "" else "; fewer: ${lost.joinToString(", ")}")
        }
    }
}
