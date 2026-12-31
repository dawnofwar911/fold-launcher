package app.lawnchair.dock

import kotlin.math.roundToInt

/**
 * Origami: the home screen dock's "Search bar width" (Dock › Search bar › Width), on its own,
 * independent of Dock icons and Dock width. One stored float per screen
 * (`fold_dock_search_width_factor`, per screen like every dock look setting):
 *
 * - [AUTO] (the default, never chosen in Settings): what each layout always did, so nothing moves
 *   on update: the home grid's width on one panel (the cover, and the inner screen when it shows
 *   one panel), the dock's width on two panels (the inner screen's two-page home).
 * - [MATCH_DOCK]: as wide as the dock icons.
 * - [MATCH_GRID]: from the outer edge of the first home column's icon to the last's, on two panels
 *   across both of them.
 * - [MIN_FACTOR]..[MAX_FACTOR] (Custom): that share of the width inside the home screen's side
 *   padding; 100% is the full width (on the inner screen, both panels and the gap between them).
 *
 * Pure so it is unit tested (DockSearchWidthTest); DeviceProfile does the measuring.
 */
object DockSearchWidth {
    const val AUTO = -3f
    const val MATCH_DOCK = -2f
    const val MATCH_GRID = -1f
    const val MIN_FACTOR = 0.4f
    const val MAX_FACTOR = 1f

    enum class Mode { DOCK, GRID, CUSTOM }

    /** What [stored] means on a layout with [twoPanels]; [AUTO] resolves per layout. */
    @JvmStatic
    fun mode(stored: Float, twoPanels: Boolean): Mode = when {
        stored.isNaN() || stored < -2.5f -> if (twoPanels) Mode.DOCK else Mode.GRID
        stored < -1.5f -> Mode.DOCK
        stored <= 0f -> Mode.GRID
        else -> Mode.CUSTOM
    }

    /** The Custom share [stored] stands for, kept inside the slider's range. */
    @JvmStatic
    fun factor(stored: Float): Float = stored.coerceIn(MIN_FACTOR, MAX_FACTOR)

    /**
     * The search bar's width in px, or -1 to keep it at the dock icons' width (Launcher3's own).
     * [availablePx]: the width inside the home screen's side padding (Custom's 100%);
     * [matchGridPx]: outer icon edge to outer icon edge across every panel.
     */
    @JvmStatic
    fun widthPx(stored: Float, twoPanels: Boolean, availablePx: Int, matchGridPx: Int): Int {
        if (availablePx <= 0) return -1
        return when (mode(stored, twoPanels)) {
            Mode.DOCK -> -1
            Mode.GRID -> if (matchGridPx > 0) minOf(availablePx, matchGridPx) else -1
            Mode.CUSTOM -> (availablePx * factor(stored)).roundToInt()
        }
    }

    /** The value Settings stores for a choice ([Mode.CUSTOM] keeps [currentCustom] or starts at [startCustom]). */
    @JvmStatic
    fun storedFor(mode: Mode, stored: Float, startCustom: Float): Float = when (mode) {
        Mode.DOCK -> MATCH_DOCK
        Mode.GRID -> MATCH_GRID
        Mode.CUSTOM -> if (stored > 0f) factor(stored) else factor(startCustom)
    }
}
