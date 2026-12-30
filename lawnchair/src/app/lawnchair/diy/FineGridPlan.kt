package app.lawnchair.diy

import kotlin.math.roundToInt

/**
 * Origami: the decisions [FineGridDb] makes before it touches the favorites table. Pure (no
 * Android calls) so they are unit tested (fold/tests).
 *
 * The home screen layout is only rewritten (and backed up) when the precision it was written at
 * really differs from the grid in use, and the source of a grid size migration is only brought
 * down to whole cells when a migration really runs: going down to whole cells rounds sub-cell
 * positions and moves overlapping icons, so a needless x24 -> x1 -> x24 round trip loses the
 * layout the user built.
 */
object FineGridPlan {

    /**
     * Whether the source database must be brought down to whole cells before a grid size
     * migration: only when a migration will actually run ([migrationNeeded], the same test
     * Launcher3's migration starts with) and the rows are stored at a sub-cell precision.
     */
    @JvmStatic
    fun shouldPrepareForMigration(migrationNeeded: Boolean, storedMultiplier: Int?): Boolean =
        migrationNeeded && storedMultiplier != null && storedMultiplier != 1

    /** Whether the migrated database must be marked as whole cells (only after a real migration). */
    @JvmStatic
    fun shouldMarkWholeCells(migrationRan: Boolean): Boolean = migrationRan

    /**
     * Whether the desktop rows must be converted (and the layout backed up first): only when the
     * precision they were written at differs from the grid's and there is something to convert.
     */
    @JvmStatic
    fun needsConversion(from: Int, target: Int, itemCount: Int): Boolean =
        from != target && itemCount > 0

    /** Whether the stored multiplier must be written (it differs or is missing). */
    @JvmStatic
    fun needsMultiplierWrite(stored: Int?, target: Int): Boolean = stored != target

    /** A position or span written at multiplier [from], at multiplier [to]. */
    @JvmStatic
    fun scale(v: Int, from: Int, to: Int): Int =
        if (from == to) v else if (to % from == 0) v * (to / from) else (v.toFloat() * to / from).roundToInt()
}
