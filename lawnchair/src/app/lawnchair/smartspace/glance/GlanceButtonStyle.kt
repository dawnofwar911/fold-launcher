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

package app.lawnchair.smartspace.glance

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import app.lawnchair.smartspace.DoubleShadowTextView
import com.android.launcher3.R
import java.util.Locale

/**
 * Origami: what a phone timer button does, from Enhanced Glance's button `role` (EG 1 Jan 2027,
 * additive). Used only for a small icon and the accessibility text; the press is the same as any
 * other button's. Unknown or absent roles read as [OTHER] (no icon, the label is the description).
 */
object GlanceButtonRoles {
    const val STOP = "stop"
    const val PAUSE = "pause"
    const val RESUME = "resume"
    const val CANCEL = "cancel"
    const val RESET = "reset"
    const val ADD_TIME = "add_time"
    const val RESTART = "restart"
    const val OTHER = "other"

    val KNOWN = listOf(STOP, PAUSE, RESUME, CANCEL, RESET, ADD_TIME, RESTART, OTHER)

    /** A wire role to one of [KNOWN]: trimmed, case-insensitive; anything else is [OTHER]. */
    fun parse(raw: String?): String {
        val role = raw?.trim()?.lowercase(Locale.ROOT) ?: return OTHER
        return if (role in KNOWN) role else OTHER
    }

    /** The role's small Material icon, or null for [OTHER]. */
    @DrawableRes
    fun iconRes(role: String): Int? = when (role) {
        STOP -> R.drawable.glance_role_stop
        PAUSE -> R.drawable.glance_role_pause
        RESUME -> R.drawable.glance_role_resume
        CANCEL -> R.drawable.glance_role_cancel
        RESET -> R.drawable.glance_role_reset
        ADD_TIME -> R.drawable.glance_role_add_time
        RESTART -> R.drawable.glance_role_restart
        else -> null
    }

    /** What TalkBack reads: "Stop timer", "Add time to timer, +1:00"; the label for [OTHER]. */
    fun contentDescription(context: Context, button: GlanceButton): CharSequence = when (button.role) {
        STOP -> context.getString(R.string.glance_button_role_stop)
        PAUSE -> context.getString(R.string.glance_button_role_pause)
        RESUME -> context.getString(R.string.glance_button_role_resume)
        CANCEL -> context.getString(R.string.glance_button_role_cancel)
        RESET -> context.getString(R.string.glance_button_role_reset)
        ADD_TIME -> context.getString(R.string.glance_button_role_add_time, button.label)
        RESTART -> context.getString(R.string.glance_button_role_restart)
        else -> button.label
    }
}

/**
 * Origami: the look shared by the 1-row card's and the 2-row block's buttons. A [GlanceButton.primary]
 * button is a filled pill in the wallpaper's accent (peach on Alex's) with text that reads on it and
 * no text shadow; the others keep their quiet tonal (or, on a 1-row card with no primary, outlined)
 * pill. A timer role adds a small icon before the label, tinted like the text.
 */
internal object GlanceButtonStyle {
    /** The primary pill's fill: the accent the bold block's eyebrow uses. */
    fun primaryFill(context: Context, textColor: Int): Int = GlanceBoldView.accentFor(context, textColor)

    /** Text (and icon) on the primary fill: the accent's darkest or lightest tone. */
    fun onPrimary(context: Context, fill: Int): Int {
        val light = GlanceBoldView.isLight(fill)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                return context.getColor(if (light) android.R.color.system_accent1_900 else android.R.color.system_accent1_0)
            }
        }
        return if (light) Color.BLACK else Color.WHITE
    }

    fun pill(radius: Float, fill: Int, rippleBase: Int, strokeWidth: Int = 0, strokeColor: Int = Color.TRANSPARENT): RippleDrawable {
        val pill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(rippleBase, 0x33)), pill, mask)
    }

    /** The label and its accessibility text; the button rides on the view's tag for restyling. */
    fun bindContent(view: TextView, button: GlanceButton) {
        view.text = button.label
        view.contentDescription = GlanceButtonRoles.contentDescription(view.context, button)
        view.tag = button
    }

    /** The role's icon before the label, sized to [iconSize] and tinted [color]; none for OTHER. */
    fun applyIcon(view: TextView, button: GlanceButton, color: Int, iconSize: Int, iconGap: Int) {
        val drawable = GlanceButtonRoles.iconRes(button.role)
            ?.let { ContextCompat.getDrawable(view.context, it)?.mutate() }
            ?.apply {
                setBounds(0, 0, iconSize, iconSize)
                setTint(color)
            }
        view.setCompoundDrawablesRelative(drawable, null, null, null)
        view.compoundDrawablePadding = if (drawable != null) iconGap else 0
    }

    /** A filled pill's label has no shadow (it would muddy the fill); every other button keeps it. */
    fun shadow(view: TextView, on: Boolean) {
        (view as? DoubleShadowTextView)?.shadowEnabled = on
    }
}
