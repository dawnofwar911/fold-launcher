package app.lawnchair.origamitests

import androidx.compose.ui.graphics.toArgb
import app.lawnchair.theme.color.SystemColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Accent System: the system palettes, shade = 1000 - 10 * tone, exactly as Enhanced Glance /
 * Enhanced Feed's SystemColorScheme.kt read them (SystemPalettes.shadeForTone), and equality by
 * value so a re-read of an unchanged palette changes nothing.
 */
class SystemColorSchemeTest {
    private val palettes = SystemColorScheme.PALETTES
    private val shades = SystemColorScheme.SHADES

    /** A distinct opaque colour per palette and shade. */
    private fun values(seed: Int = 0) = IntArray(palettes.size * shades.size) { i ->
        (0xFF000000.toInt()) or ((i * 0x030507 + seed) and 0xFFFFFF)
    }

    @Test fun tonesReadTheReferenceShades() {
        val v = values()
        val scheme = SystemColorScheme.fromValues(v)
        fun argb(palette: Int, shade: Int) = v[palette * shades.size + shades.indexOf(shade)]
        for (tone in listOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100)) {
            val shade = 1000 - 10 * tone
            if (shade !in shades) continue
            assertEquals("primary($tone)", argb(0, shade), scheme.primary(tone).toArgb())
            assertEquals("secondary($tone)", argb(1, shade), scheme.secondary(tone).toArgb())
            assertEquals("tertiary($tone)", argb(2, shade), scheme.tertiary(tone).toArgb())
            assertEquals("neutral($tone)", argb(3, shade), scheme.neutral(tone).toArgb())
            assertEquals("neutralVariant($tone)", argb(4, shade), scheme.neutralVariant(tone).toArgb())
        }
        assertEquals(argb(0, 600), scheme.argb("accent1", 600))
        assertEquals(argb(4, 50), scheme.argb("neutral2", 50))
        println("tests: system colour scheme tone mapping")
    }

    @Test fun equalByValue() {
        val a = SystemColorScheme.fromValues(values())
        val b = SystemColorScheme.fromValues(values())
        val c = SystemColorScheme.fromValues(values(seed = 1))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
        println("tests: system colour scheme equality")
    }
}
