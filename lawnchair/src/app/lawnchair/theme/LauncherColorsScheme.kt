package app.lawnchair.theme

import android.os.Bundle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.lawnchair.theme.color.ColorOption
import dev.dawnofwar911.core.protocol.LauncherColors
import dev.kdrag0n.monet.theme.ColorScheme as MonetColorScheme

/**
 * Origami: the Material roles Origami's settings draw with ([toComposeColorScheme]) and the
 * "Use launcher's colours" payload (origami-core [LauncherColors], v1) built from the same roles,
 * so what Enhanced Glance / Enhanced Feed read is exactly what Origami shows.
 *
 * [roles] is the single source of the tone mapping: [toComposeColorScheme] is built from it, and
 * roles it leaves out (dark tertiaryContainer / onTertiaryContainer) keep Material 3's baseline
 * there and are left out of the payload too.
 */
object LauncherColorsScheme {

    /** The roles [toComposeColorScheme] sets, by [LauncherColors.ROLES] name, in that order. */
    fun roles(scheme: MonetColorScheme, isDark: Boolean): LinkedHashMap<String, Color> {
        val neutral4 = scheme.neutral(40).setLuminance(4f)
        val neutral6 = scheme.neutral(40).setLuminance(6f)
        val neutral12 = scheme.neutral(40).setLuminance(12f)
        val neutral17 = scheme.neutral(40).setLuminance(17f)
        val neutral22 = scheme.neutral(40).setLuminance(22f)
        val neutral24 = scheme.neutral(40).setLuminance(24f)
        val neutral87 = scheme.neutral(40).setLuminance(87f)
        val neutral92 = scheme.neutral(40).setLuminance(92f)
        val neutral94 = scheme.neutral(40).setLuminance(94f)
        val neutral96 = scheme.neutral(40).setLuminance(96f)
        val neutral98 = scheme.neutral(40).setLuminance(98f)
        val set = with(scheme) {
            if (isDark) {
                mapOf(
                    "primary" to primary(80),
                    "onPrimary" to primary(20),
                    "primaryContainer" to primary(30),
                    "onPrimaryContainer" to primary(90),
                    "inversePrimary" to primary(40),
                    "secondary" to secondary(80),
                    "onSecondary" to secondary(20),
                    "secondaryContainer" to secondary(30),
                    "onSecondaryContainer" to secondary(90),
                    "tertiary" to tertiary(80),
                    "onTertiary" to tertiary(20),
                    "background" to neutral6,
                    "onBackground" to neutral(90),
                    "surface" to neutral6,
                    "onSurface" to neutral(90),
                    "surfaceVariant" to neutralVariant(30),
                    "onSurfaceVariant" to neutralVariant(80),
                    "inverseSurface" to neutral(90),
                    "inverseOnSurface" to neutral(20),
                    "outline" to neutralVariant(60),
                    "outlineVariant" to neutralVariant(30),
                    "scrim" to neutral(0),
                    "surfaceBright" to neutral24,
                    "surfaceDim" to neutral6,
                    "surfaceContainerHighest" to neutral22,
                    "surfaceContainerHigh" to neutral17,
                    "surfaceContainer" to neutral12,
                    "surfaceContainerLow" to neutralVariant(10),
                    "surfaceContainerLowest" to neutral4,
                    "surfaceTint" to primary(80),
                )
            } else {
                mapOf(
                    "primary" to primary(40),
                    "onPrimary" to primary(100),
                    "primaryContainer" to primary(90),
                    "onPrimaryContainer" to primary(10),
                    "inversePrimary" to primary(80),
                    "secondary" to secondary(40),
                    "onSecondary" to secondary(100),
                    "secondaryContainer" to secondary(90),
                    "onSecondaryContainer" to secondary(10),
                    "tertiary" to tertiary(40),
                    "onTertiary" to tertiary(100),
                    "tertiaryContainer" to tertiary(90),
                    "onTertiaryContainer" to tertiary(10),
                    "background" to neutral94,
                    "onBackground" to neutralVariant(10),
                    "surface" to neutral94,
                    "onSurface" to neutralVariant(10),
                    "surfaceVariant" to neutralVariant(90),
                    "onSurfaceVariant" to neutralVariant(30),
                    "inverseSurface" to neutral(20),
                    "inverseOnSurface" to neutral(95),
                    "outline" to neutralVariant(50),
                    "outlineVariant" to neutralVariant(80),
                    "scrim" to neutral(0),
                    "surfaceBright" to neutral98,
                    "surfaceDim" to neutral87,
                    "surfaceContainerHighest" to neutral(90),
                    "surfaceContainerHigh" to neutral92,
                    "surfaceContainer" to neutral98,
                    "surfaceContainerLow" to neutral96,
                    "surfaceContainerLowest" to neutral(100),
                    "surfaceTint" to primary(40),
                )
            }
        }
        val out = LinkedHashMap<String, Color>()
        for (role in LauncherColors.ROLES) set[role]?.let { out[role] = it }
        return out
    }

    /**
     * [LauncherColors.KEY_SOURCE] for an accent option. System and Wallpaper map to their own
     * values; Origami's own colours (a custom colour, or the default Origami/Lawnchair blue the
     * README does not name) are [LauncherColors.SOURCE_CUSTOM].
     */
    fun sourceOf(accent: ColorOption): String = when (accent) {
        is ColorOption.SystemAccent -> LauncherColors.SOURCE_SYSTEM
        is ColorOption.WallpaperPrimary -> LauncherColors.SOURCE_WALLPAPER
        else -> LauncherColors.SOURCE_CUSTOM
    }

    /** Every colour key ("light.<role>" / "dark.<role>") with its ARGB, for the set roles only. */
    fun colorValues(scheme: MonetColorScheme): LinkedHashMap<String, Int> {
        val out = LinkedHashMap<String, Int>()
        roles(scheme, isDark = false).forEach { (role, c) -> out[LauncherColors.lightKey(role)] = c.toArgb() }
        roles(scheme, isDark = true).forEach { (role, c) -> out[LauncherColors.darkKey(role)] = c.toArgb() }
        return out
    }

    /** What a change is judged on: the source and every colour (not [LauncherColors.KEY_UPDATED_AT]). */
    fun signature(source: String, colors: Map<String, Int>): String =
        buildString {
            append(source)
            colors.forEach { (k, v) -> append(';').append(k).append('=').append(Integer.toHexString(v)) }
        }

    /** The getScheme payload as plain values ([toBundle] puts it in a Bundle). */
    fun payload(source: String, updatedAt: Long, colors: Map<String, Int>): LinkedHashMap<String, Any> {
        val out = LinkedHashMap<String, Any>()
        out[LauncherColors.KEY_VERSION] = LauncherColors.VERSION
        out[LauncherColors.KEY_UPDATED_AT] = updatedAt
        out[LauncherColors.KEY_SOURCE] = source
        out.putAll(colors)
        return out
    }

    fun toBundle(payload: Map<String, Any>): Bundle = Bundle(payload.size).apply {
        payload.forEach { (k, v) ->
            when (v) {
                is Int -> putInt(k, v)
                is Long -> putLong(k, v)
                is String -> putString(k, v)
            }
        }
    }
}
