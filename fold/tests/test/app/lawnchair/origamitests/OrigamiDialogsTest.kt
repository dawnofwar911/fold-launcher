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

package app.lawnchair.origamitests

import android.content.Context
import android.content.DialogInterface
import android.os.Looper
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.OrigamiColorScheme
import app.lawnchair.theme.toMaterialColorScheme
import app.lawnchair.ui.OrigamiDialogs
import com.google.android.material.checkbox.MaterialCheckBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Launcher-owned dialogs (folder Add apps / colour, Glance confirms, Pause app, promise prompts)
 * share [OrigamiDialogs]: Settings' palette, one accent on buttons and checkboxes, the Material 3
 * surface. Alex (1 Jan 2027) saw neon pink buttons and grey square checkboxes in "Add to <folder>".
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36])
class OrigamiDialogsTest {

    private val dark = OrigamiDialogs.Palette.of(OrigamiColorScheme(), dark = true)
    private val light = OrigamiDialogs.Palette.of(OrigamiColorScheme(), dark = false)

    @Test fun paletteIsSettingsMaterialRoles() {
        for ((palette, isDark) in listOf(dark to true, light to false)) {
            val m = OrigamiColorScheme().toMaterialColorScheme(isDark)
            assertEquals(m.primary.toArgb(), palette.accent)
            assertEquals(m.onPrimary.toArgb(), palette.onAccent)
            assertEquals(m.surfaceContainerHigh.toArgb(), palette.surface)
            assertEquals(m.onSurface.toArgb(), palette.onSurface)
            assertEquals(m.onSurfaceVariant.toArgb(), palette.onSurfaceVariant)
            assertEquals(isDark, palette.dark)
        }
    }

    @Test fun paletteChoiceFollowsSettings() {
        assertFalse(OrigamiDialogs.usesOrigamiPalette(ColorOption.SystemAccent))
        assertTrue(OrigamiDialogs.usesOrigamiPalette(ColorOption.Origami))
        assertTrue(OrigamiDialogs.usesOrigamiPalette(ColorOption.CustomColor(0xFFFF8800.toInt())))
        assertTrue(OrigamiDialogs.isDark("dark", systemDark = false))
        assertFalse(OrigamiDialogs.isDark("light", systemDark = true))
        assertTrue(OrigamiDialogs.isDark("system", systemDark = true))
        assertFalse(OrigamiDialogs.isDark(null, systemDark = false))
    }

    @Test fun checkBoxWearsTheAccent() {
        val context = OrigamiDialogs.context(ApplicationProvider.getApplicationContext<Context>(), dark)
        val box = OrigamiDialogs.checkBox(context, dark)
        assertTrue(box is MaterialCheckBox)
        val tint = box.buttonTintList!!
        assertEquals(dark.accent, tint.getColorForState(intArrayOf(android.R.attr.state_checked), 0))
        assertEquals(dark.onSurfaceVariant, tint.getColorForState(intArrayOf(), 0))
        assertEquals(dark.onAccent, (box as MaterialCheckBox).buttonIconTintList!!.defaultColor)
    }

    @Test fun shownDialogHasAccentButtonsAndRoundedSurface() {
        val context = OrigamiDialogs.context(ApplicationProvider.getApplicationContext<Context>(), dark)
        val dialog = OrigamiDialogs.builder(context, dark)
            .setTitle("Add to Security")
            .setMessage("Quiet grey message")
            .setPositiveButton("Add", null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.show()
        // The dialog is styled in its OnShowListener, which Dialog posts to the main looper.
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertEquals(dark.accent, dialog.getButton(DialogInterface.BUTTON_POSITIVE).currentTextColor)
            assertEquals(dark.accent, dialog.getButton(DialogInterface.BUTTON_NEGATIVE).currentTextColor)
            val message = dialog.findViewById<android.widget.TextView>(android.R.id.message)!!
            assertEquals(dark.onSurfaceVariant, message.currentTextColor)
        } finally {
            dialog.dismiss()
        }
        val bg = OrigamiDialogs.background(context, dark)
        assertEquals(dark.surface, bg.color!!.defaultColor)
        assertEquals(28f * context.resources.displayMetrics.density, bg.cornerRadius, 0.01f)
    }
}
