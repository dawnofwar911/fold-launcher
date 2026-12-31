package app.lawnchair.blur

import kotlin.math.roundToInt

/**
 * Origami: the Glass & blur maximum opacity as numbers. Pure (no Android calls) so it is unit
 * tested (fold/tests). The setting is applied live (no launcher restart), so the same cap is
 * worked out again from each layer's own (uncapped) colour whenever it changes.
 */
object GlassOpacity {

    /** The setting (percent) as 0..1. */
    @JvmStatic
    fun fromPercent(percent: Int): Float = percent.coerceIn(0, 100) / 100f

    /** [alpha] (0..255) capped at [maxOpacity] (0..1). */
    @JvmStatic
    fun capAlpha(alpha: Int, maxOpacity: Float): Int =
        minOf(alpha.coerceIn(0, 255), (maxOpacity.coerceIn(0f, 1f) * 255).roundToInt())

    /** [color] (ARGB) with its alpha capped at [maxOpacity]. */
    @JvmStatic
    fun capColor(color: Int, maxOpacity: Float): Int {
        val alpha = (color ushr 24) and 0xFF
        return (capAlpha(alpha, maxOpacity) shl 24) or (color and 0x00FFFFFF)
    }

    /**
     * [color] capped at [maxOpacity] but never below [minOpacity]: for a surface that must stay
     * readable under glass (the inner-screen widget picker's rows and preview card), so a low
     * glass opacity can't turn it into a window onto the coloured blur behind it.
     */
    @JvmStatic
    fun capColorAtLeast(color: Int, maxOpacity: Float, minOpacity: Float): Int =
        capColor(color, maxOf(maxOpacity.coerceIn(0f, 1f), minOpacity.coerceIn(0f, 1f)))
}
