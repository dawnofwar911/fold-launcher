/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.ui

import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import android.view.ContextThemeWrapper
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.theme.LauncherColorsScheme
import app.lawnchair.theme.ThemeProvider
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.OrigamiColorScheme
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.kdrag0n.monet.theme.ColorScheme as MonetColorScheme

/**
 * Origami: the one look for every dialog the launcher opens itself from the home screen (folder
 * "Add apps" and colour, Glance button confirms, Pause app, the promise / update prompts), so none
 * falls back to the platform or dynamic-colour default (the neon pink buttons and grey square
 * checkboxes Alex saw on 1 Jan 2027). It is the Settings look: the same palette Settings draws with
 * (the Origami palette for every accent but System, which shows the screen's own system palette),
 * Material 3's dialog surface (surface container high, 28 dp corners), the single accent on the
 * buttons and checkboxes, onSurface titles and quiet grey (onSurfaceVariant) secondary text.
 *
 * System dialogs Origami does not own (app info, uninstall, widget bind) are left alone.
 */
object OrigamiDialogs {

    /** The colours a dialog draws with, as ARGB ints. */
    data class Palette(
        val dark: Boolean,
        val accent: Int,
        val onAccent: Int,
        val surface: Int,
        val onSurface: Int,
        val onSurfaceVariant: Int,
        val outline: Int,
    ) {
        /** Checkbox box: the accent when ticked, the quiet grey outline when not. */
        val checkTint: ColorStateList
            get() = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, onSurfaceVariant),
            )

        /** The accent's pressed wash for text buttons (Material's 12 %). */
        val ripple: Int get() = ColorUtils.setAlphaComponent(accent, 0x1F)

        companion object {
            /** The palette from a scheme's Material roles, the same roles Settings' Compose theme uses. */
            fun of(scheme: MonetColorScheme, dark: Boolean): Palette {
                val r = LauncherColorsScheme.roles(scheme, dark)
                fun role(name: String, fallback: Int) = r[name]?.toArgb() ?: fallback
                return Palette(
                    dark = dark,
                    accent = role("primary", if (dark) 0xFFD0BCFF.toInt() else 0xFF6750A4.toInt()),
                    onAccent = role("onPrimary", if (dark) 0xFF381E72.toInt() else Color.WHITE),
                    surface = role("surfaceContainerHigh", if (dark) 0xFF2B2930.toInt() else 0xFFECE6F0.toInt()),
                    onSurface = role("onSurface", if (dark) 0xFFE6E0E9.toInt() else 0xFF1D1B20.toInt()),
                    onSurfaceVariant = role("onSurfaceVariant", if (dark) 0xFFCAC4D0.toInt() else 0xFF49454F.toInt()),
                    outline = role("outline", if (dark) 0xFF938F99.toInt() else 0xFF79747E.toInt()),
                )
            }
        }
    }

    /** Settings shows the Origami palette unless the accent is System (LawnchairTheme(origami = true)). */
    @JvmStatic
    fun usesOrigamiPalette(accent: ColorOption): Boolean = accent !is ColorOption.SystemAccent

    /** Dark as Settings decides it: the theme setting, else the screen's night mode. */
    @JvmStatic
    fun isDark(themeChoice: String?, systemDark: Boolean): Boolean = when (themeChoice) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }

    private val origamiScheme by lazy { OrigamiColorScheme() }

    /** The palette Settings would draw with on the screen [context] is on. */
    @JvmStatic
    fun palette(context: Context): Palette {
        val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = isDark(
            runCatching { PreferenceManager.getInstance(context).launcherTheme.get() }.getOrNull(),
            systemDark,
        )
        val scheme = runCatching {
            val accent = PreferenceManager2.getInstance(context).accentColor.firstCached()
            if (usesOrigamiPalette(accent)) {
                origamiScheme
            } else {
                ThemeProvider.INSTANCE.get(context).colorSchemeFor(context)
            }
        }.getOrElse { origamiScheme }
        return Palette.of(scheme, dark)
    }

    /**
     * A Material 3 (not dynamic-colour) dialog context in the Settings light/dark, so views built
     * for a dialog (lists, rows) get Material 3 widgets and text appearances.
     */
    @JvmStatic
    @JvmOverloads
    fun context(context: Context, palette: Palette = palette(context)): Context = ContextThemeWrapper(
        context,
        if (palette.dark) {
            com.google.android.material.R.style.Theme_Material3_Dark
        } else {
            com.google.android.material.R.style.Theme_Material3_Light
        },
    )

    /** The dialog builder every launcher-owned dialog uses; its dialog is styled when shown. */
    @JvmStatic
    @JvmOverloads
    fun builder(context: Context, palette: Palette = palette(context)): MaterialAlertDialogBuilder =
        Builder(context(context, palette), palette)

    /** A checkbox for a dialog row, in the dialog's accent. */
    @JvmStatic
    fun checkBox(context: Context, palette: Palette): CheckBox = MaterialCheckBox(context).apply {
        tint(this, palette)
    }

    /** Tints a dialog checkbox: accent box when ticked, quiet grey outline when not, onAccent tick. */
    @JvmStatic
    fun tint(checkBox: CheckBox, palette: Palette) {
        checkBox.buttonTintList = palette.checkTint
        (checkBox as? MaterialCheckBox)?.buttonIconTintList = ColorStateList.valueOf(palette.onAccent)
    }

    /** Applies [palette] to a shown dialog's title, message and buttons. */
    @JvmStatic
    fun style(dialog: AlertDialog, palette: Palette) {
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(palette.onSurface)
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(palette.onSurfaceVariant)
        for (which in intArrayOf(
            DialogInterface.BUTTON_POSITIVE,
            DialogInterface.BUTTON_NEGATIVE,
            DialogInterface.BUTTON_NEUTRAL,
        )) {
            dialog.getButton(which)?.let { styleButton(it, palette) }
        }
    }

    @JvmStatic
    fun styleButton(button: Button, palette: Palette) {
        button.setTextColor(palette.accent)
        (button as? MaterialButton)?.rippleColor = ColorStateList.valueOf(palette.ripple)
    }

    /** The rounded Material 3 dialog surface (28 dp, surface container high). */
    @JvmStatic
    fun background(context: Context, palette: Palette): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 28f * context.resources.displayMetrics.density
        setColor(palette.surface)
    }

    private class Builder(context: Context, private val palette: Palette) : MaterialAlertDialogBuilder(context) {
        init {
            setBackground(background(context, palette))
        }

        override fun create(): AlertDialog {
            val dialog = super.create()
            dialog.setOnShowListener { style(dialog, palette) }
            return dialog
        }
    }
}
