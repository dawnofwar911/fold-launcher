package app.lawnchair.theme

import androidx.annotation.FloatRange
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.core.math.MathUtils
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Set the luminance(tone) of this color. Chroma may decrease because chroma has a different maximum
 * for any given hue and luminance.
 *
 * @param newLuminance 0 <= newLuminance <= 100; invalid values are corrected.
 */
internal fun Color.setLuminance(@FloatRange(from = 0.0, to = 100.0) newLuminance: Float): Color {
    if ((newLuminance < 0.0001) or (newLuminance > 99.9999)) {
        // aRGBFromLstar() from monet ColorUtil.java
        val y = 100 * labInvf((newLuminance + 16) / 116)
        val component = delinearized(y)
        return Color(
            /* red = */
            component,
            /* green = */
            component,
            /* blue = */
            component,
        )
    }

    val sLAB = this.convert(ColorSpaces.CieLab)
    return Color(
        /* luminance = */
        newLuminance,
        /* a = */
        sLAB.component2(),
        /* b = */
        sLAB.component3(),
        colorSpace = ColorSpaces.CieLab,
    )
        .convert(ColorSpaces.Srgb)
}

/** Helper method from monet ColorUtils.java */
private fun labInvf(ft: Float): Float {
    val e = 216f / 24389f
    val kappa = 24389f / 27f
    val ft3 = ft * ft * ft
    return if (ft3 > e) {
        ft3
    } else {
        (116 * ft - 16) / kappa
    }
}

/**
 * Helper method from monet ColorUtils.java
 *
 * Delinearizes an RGB component.
 *
 * @param rgbComponent 0.0 <= rgb_component <= 100.0, represents linear R/G/B channel
 * @return 0 <= output <= 255, color channel converted to regular RGB space
 */
private fun delinearized(rgbComponent: Float): Int {
    val normalized = rgbComponent / 100
    val delinearized =
        if (normalized <= 0.0031308) {
            normalized * 12.92
        } else {
            1.055 * normalized.toDouble().pow(1.0 / 2.4) - 0.055
        }
    return MathUtils.clamp((delinearized * 255.0).roundToInt(), 0, 255)
}

@Composable
fun dev.kdrag0n.monet.theme.ColorScheme.toComposeColorScheme(isDark: Boolean): ColorScheme = remember(this, isDark) {
    toMaterialColorScheme(isDark)
}

/**
 * Origami: the Material scheme for [isDark], built from [LauncherColorsScheme.roles] (the same
 * roles the "Use launcher's colours" provider publishes); a role it does not set keeps Material
 * 3's baseline.
 */
fun dev.kdrag0n.monet.theme.ColorScheme.toMaterialColorScheme(isDark: Boolean): ColorScheme {
    val r = LauncherColorsScheme.roles(this, isDark)
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = r["primary"] ?: base.primary,
        onPrimary = r["onPrimary"] ?: base.onPrimary,
        primaryContainer = r["primaryContainer"] ?: base.primaryContainer,
        onPrimaryContainer = r["onPrimaryContainer"] ?: base.onPrimaryContainer,
        inversePrimary = r["inversePrimary"] ?: base.inversePrimary,
        secondary = r["secondary"] ?: base.secondary,
        onSecondary = r["onSecondary"] ?: base.onSecondary,
        secondaryContainer = r["secondaryContainer"] ?: base.secondaryContainer,
        onSecondaryContainer = r["onSecondaryContainer"] ?: base.onSecondaryContainer,
        tertiary = r["tertiary"] ?: base.tertiary,
        onTertiary = r["onTertiary"] ?: base.onTertiary,
        tertiaryContainer = r["tertiaryContainer"] ?: base.tertiaryContainer,
        onTertiaryContainer = r["onTertiaryContainer"] ?: base.onTertiaryContainer,
        background = r["background"] ?: base.background,
        onBackground = r["onBackground"] ?: base.onBackground,
        surface = r["surface"] ?: base.surface,
        onSurface = r["onSurface"] ?: base.onSurface,
        surfaceVariant = r["surfaceVariant"] ?: base.surfaceVariant,
        onSurfaceVariant = r["onSurfaceVariant"] ?: base.onSurfaceVariant,
        surfaceTint = r["surfaceTint"] ?: base.surfaceTint,
        inverseSurface = r["inverseSurface"] ?: base.inverseSurface,
        inverseOnSurface = r["inverseOnSurface"] ?: base.inverseOnSurface,
        outline = r["outline"] ?: base.outline,
        outlineVariant = r["outlineVariant"] ?: base.outlineVariant,
        scrim = r["scrim"] ?: base.scrim,
        surfaceBright = r["surfaceBright"] ?: base.surfaceBright,
        surfaceDim = r["surfaceDim"] ?: base.surfaceDim,
        surfaceContainer = r["surfaceContainer"] ?: base.surfaceContainer,
        surfaceContainerHigh = r["surfaceContainerHigh"] ?: base.surfaceContainerHigh,
        surfaceContainerHighest = r["surfaceContainerHighest"] ?: base.surfaceContainerHighest,
        surfaceContainerLow = r["surfaceContainerLow"] ?: base.surfaceContainerLow,
        surfaceContainerLowest = r["surfaceContainerLowest"] ?: base.surfaceContainerLowest,
    )
}
