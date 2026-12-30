package app.lawnchair.origamitests

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.toArgb
import app.lawnchair.theme.LauncherColorsScheme
import app.lawnchair.theme.color.SystemColorScheme
import app.lawnchair.theme.toMaterialColorScheme
import dev.dawnofwar911.core.protocol.LauncherColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "Use launcher's colours" getScheme payload (origami-core LauncherColors v1): version,
 * updatedAt, source and an Int ARGB at light.<role> / dark.<role> for exactly the roles
 * toComposeColorScheme sets, with the same values Origami's settings draw with.
 */
class LauncherColorsSchemeTest {
    private val palettes = SystemColorScheme.PALETTES
    private val shades = SystemColorScheme.SHADES

    private fun scheme(seed: Int = 0) = SystemColorScheme.fromValues(
        IntArray(palettes.size * shades.size) { i -> (0xFF000000.toInt()) or ((i * 0x0B0703 + seed) and 0xFFFFFF) },
    )

    @Test fun payloadHoldsVersionTimeSourceAndSetRoles() {
        val s = scheme()
        val colors = LauncherColorsScheme.colorValues(s)
        val p = LauncherColorsScheme.payload(LauncherColors.SOURCE_SYSTEM, 1_700_000_000_000L, colors)

        assertEquals(LauncherColors.VERSION, p[LauncherColors.KEY_VERSION])
        assertTrue(p[LauncherColors.KEY_VERSION] is Int)
        assertEquals(1_700_000_000_000L, p[LauncherColors.KEY_UPDATED_AT])
        assertTrue(p[LauncherColors.KEY_UPDATED_AT] is Long)
        assertEquals("system", p[LauncherColors.KEY_SOURCE])

        // Light sets every role; dark leaves tertiaryContainer / onTertiaryContainer to Material's baseline.
        for (role in LauncherColors.ROLES) {
            assertTrue("light.$role", p[LauncherColors.lightKey(role)] is Int)
        }
        val darkUnset = setOf("tertiaryContainer", "onTertiaryContainer")
        for (role in LauncherColors.ROLES) {
            assertEquals("dark.$role", role !in darkUnset, p.containsKey(LauncherColors.darkKey(role)))
        }
        assertEquals(3 + LauncherColors.ROLES.size * 2 - darkUnset.size, p.size)
        // Nothing outside the contract.
        val allowed = setOf(LauncherColors.KEY_VERSION, LauncherColors.KEY_UPDATED_AT, LauncherColors.KEY_SOURCE) +
            LauncherColors.ROLES.flatMap { listOf(LauncherColors.lightKey(it), LauncherColors.darkKey(it)) }
        assertTrue(allowed.containsAll(p.keys))
        println("tests: launcher colours payload keys")
    }

    @Test fun valuesAreWhatSettingsDrawWith() {
        val s = scheme()
        val p = LauncherColorsScheme.colorValues(s)
        val light = s.toMaterialColorScheme(isDark = false)
        val dark = s.toMaterialColorScheme(isDark = true)
        assertEquals(s.primary(40).toArgb(), p["light.primary"])
        assertEquals(light.primary.toArgb(), p["light.primary"])
        assertEquals(light.surfaceContainerLowest.toArgb(), p["light.surfaceContainerLowest"])
        assertEquals(light.tertiaryContainer.toArgb(), p["light.tertiaryContainer"])
        assertEquals(s.primary(80).toArgb(), p["dark.primary"])
        assertEquals(dark.primary.toArgb(), p["dark.primary"])
        assertEquals(dark.surface.toArgb(), p["dark.surface"])
        assertEquals(dark.surfaceContainerLow.toArgb(), p["dark.surfaceContainerLow"])
        assertEquals(s.neutralVariant(10).toArgb(), p["dark.surfaceContainerLow"])
        // A role the launcher doesn't set stays Material 3's baseline there.
        assertEquals(darkColorScheme().tertiaryContainer, dark.tertiaryContainer)
        println("tests: launcher colours match the settings scheme")
    }

    @Test fun signatureChangesOnlyWithColoursOrSource() {
        val a = LauncherColorsScheme.colorValues(scheme())
        val b = LauncherColorsScheme.colorValues(scheme())
        val c = LauncherColorsScheme.colorValues(scheme(seed = 0x10))
        assertEquals(LauncherColorsScheme.signature("system", a), LauncherColorsScheme.signature("system", b))
        assertNotEquals(LauncherColorsScheme.signature("system", a), LauncherColorsScheme.signature("system", c))
        assertNotEquals(LauncherColorsScheme.signature("system", a), LauncherColorsScheme.signature("custom", a))
        assertFalse(LauncherColorsScheme.signature("system", a).contains(LauncherColors.KEY_UPDATED_AT))
        println("tests: launcher colours change detection")
    }
}
