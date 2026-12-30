package app.lawnchair.theme.color

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.res.ResourcesCompat
import dev.kdrag0n.colorkt.Color
import dev.kdrag0n.monet.theme.ColorScheme

/**
 * The system's own Monet tonal palettes: android:color/system_{accent1,accent2,accent3,neutral1,
 * neutral2}_{0,10,50,100..1000}, read through [context]'s resources.
 *
 * Origami: read through the Context the UI is drawn in (an Activity or window context), never a
 * process-wide copy from the application context: on One UI, and on a Fold whose cover and inner
 * screens have different wallpapers, the application context's resources can lag or belong to the
 * other display. Equality is by the colour values, so re-reading an unchanged palette is a no-op
 * for everything keyed on the scheme. Same palettes and the same tone mapping
 * (toComposeColorScheme) as Enhanced Glance / Enhanced Feed's SystemColorScheme.kt.
 */
class SystemColorScheme private constructor(
    /** ARGB of every shade, palette by palette in [PALETTES] order, shade by shade in [SHADES] order. */
    val values: IntArray,
) : ColorScheme() {

    constructor(context: Context) : this(readValues(context))

    override val accent1 = swatch(0)
    override val accent2 = swatch(1)
    override val accent3 = swatch(2)

    override val neutral1 = swatch(3)
    override val neutral2 = swatch(4)

    private fun swatch(palette: Int): Map<Int, Color> = SHADES.withIndex().associate { (i, shade) ->
        shade to AndroidColor(values[palette * SHADES.size + i])
    }

    /** ARGB of one shade, e.g. `argb("accent1", 600)`. */
    fun argb(palette: String, shade: Int): Int = values[PALETTES.indexOf(palette) * SHADES.size + SHADES.indexOf(shade)]

    override fun equals(other: Any?) = other is SystemColorScheme && other.values.contentEquals(values)

    override fun hashCode() = values.contentHashCode()

    override fun toString() = "SystemColorScheme(accent1_600=${hex(argb("accent1", 600))}, " +
        "accent2_600=${hex(argb("accent2", 600))}, accent3_600=${hex(argb("accent3", 600))}, " +
        "neutral1_600=${hex(argb("neutral1", 600))}, neutral2_600=${hex(argb("neutral2", 600))})"

    companion object {
        /** In the order [values] holds them. Accent1..3 first, then neutral1..2. */
        val PALETTES = listOf("accent1", "accent2", "accent3", "neutral1", "neutral2")

        /** The shades each system palette defines. */
        val SHADES = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)

        /** A scheme from already-read values ([PALETTES] x [SHADES], in that order); for tests. */
        fun fromValues(values: IntArray): SystemColorScheme {
            require(values.size == PALETTES.size * SHADES.size) { "need ${PALETTES.size * SHADES.size} values" }
            return SystemColorScheme(values.copyOf())
        }

        private fun hex(argb: Int) = String.format("#%08X", argb)

        /** The palettes as [context]'s resources give them now, or null when any shade is missing (pre-S). */
        fun readOrNull(context: Context): SystemColorScheme? = try {
            SystemColorScheme(readValues(context))
        } catch (_: Exception) {
            null
        }

        @SuppressLint("DiscouragedApi")
        private fun readValues(context: Context): IntArray {
            val resources = context.resources
            val out = IntArray(PALETTES.size * SHADES.size)
            var i = 0
            for (palette in PALETTES) {
                for (shade in SHADES) {
                    val id = resources.getIdentifier("system_${palette}_$shade", "color", "android")
                    require(id != 0) { "android:color/system_${palette}_$shade missing" }
                    out[i++] = ResourcesCompat.getColor(resources, id, null)
                }
            }
            return out
        }
    }
}
