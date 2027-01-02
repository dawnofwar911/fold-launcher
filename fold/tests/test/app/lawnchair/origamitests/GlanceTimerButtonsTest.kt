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
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.smartspace.glance.GlanceButton
import app.lawnchair.smartspace.glance.GlanceButtonRoles
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Enhanced Glance timer action buttons (EG 1 Jan 2027, glance-nightly 235, additive): a button's
 * `primary` (absent = false) and `role` (stop / pause / resume / cancel / reset / add_time /
 * restart / other; absent or unknown = other) are read into GlanceButton, for the filled primary
 * pill, the role icon and the accessibility text.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36], shadows = [OrigamiShadowLauncherApps::class])
class GlanceTimerButtonsTest {

    private fun button(id: String, label: String, configure: Bundle.() -> Unit = {}) = Bundle().apply {
        putString("id", id)
        putString("label", label)
        putBoolean("house", true)
        configure()
    }

    private fun feed(vararg buttons: Bundle): List<GlanceButton> {
        val target = Bundle().apply {
            putString("id", "timer")
            putInt("rank", 0)
            putBundle("headerAction", Bundle().apply { putString("title", "Timer") })
            putParcelableArrayList("glanceButtons", arrayListOf(*buttons))
        }
        val feed = Bundle().apply {
            putInt("version", 2)
            putLong("generation", 7L)
            putParcelableArrayList("targets", arrayListOf(target))
        }
        val parsed = EnhancedGlanceAppCards.parse(feed, javaClass.classLoader!!) { _, _, _ -> }
        assertEquals(1, parsed.targets.size)
        return parsed.targets.single().glanceButtons
    }
    @Test fun ringingTimerStopIsPrimaryWithItsRole() {
        val buttons = feed(
            button("button.timer.stop", "Stop") {
                putBoolean("primary", true)
                putString("role", "stop")
            },
            button("button.timer.add_time", "+1:00") { putString("role", "add_time") },
        )
        assertEquals(2, buttons.size)
        val (stop, add) = buttons
        assertTrue(stop.primary)
        assertEquals(GlanceButtonRoles.STOP, stop.role)
        assertEquals("button.timer.stop", stop.appButton?.id)
        assertEquals("timer", stop.appButton?.targetId)
        assertFalse(add.primary)
        assertEquals(GlanceButtonRoles.ADD_TIME, add.role)
    }

    @Test fun absentKeysReadAsNotPrimaryAndOther() {
        val (plain) = feed(button("button.media.pause", "Pause"))
        assertFalse(plain.primary)
        assertEquals(GlanceButtonRoles.OTHER, plain.role)
    }

    @Test fun everyRoleParses() {
        // the Enhanced Glance wire keys (launcher API: a button's "primary" and "role")
        assertEquals("primary", EnhancedGlanceAppCards.KEY_PRIMARY)
        assertEquals("role", EnhancedGlanceAppCards.KEY_ROLE)
        val roles = listOf("stop", "pause", "resume", "cancel", "reset", "add_time", "restart", "other")
        for (role in roles) {
            val (b) = feed(button("button.timer.$role", role) { putString("role", role) })
            assertEquals(role, b.role)
        }
    }

    @Test fun unknownOrOddRolesAreLenient() {
        assertEquals(GlanceButtonRoles.OTHER, GlanceButtonRoles.parse(null))
        assertEquals(GlanceButtonRoles.OTHER, GlanceButtonRoles.parse(""))
        assertEquals(GlanceButtonRoles.OTHER, GlanceButtonRoles.parse("snooze"))
        assertEquals(GlanceButtonRoles.STOP, GlanceButtonRoles.parse(" STOP "))
        assertEquals(GlanceButtonRoles.ADD_TIME, GlanceButtonRoles.parse("Add_Time"))
        val (b) = feed(button("button.timer.other", "Lap") { putString("role", "lap") })
        assertEquals(GlanceButtonRoles.OTHER, b.role)
    }

    @Test fun wrongTypesReadAsAbsent() {
        val (b) = feed(
            button("button.timer.stop", "Stop") {
                putString("primary", "yes")
                putInt("role", 3)
            },
        )
        assertFalse(b.primary)
        assertEquals(GlanceButtonRoles.OTHER, b.role)
    }

    @Test fun iconForEveryRoleButOther() {
        for (role in GlanceButtonRoles.KNOWN) {
            if (role == GlanceButtonRoles.OTHER) {
                assertNull(GlanceButtonRoles.iconRes(role))
            } else {
                assertNotNull(role, GlanceButtonRoles.iconRes(role))
            }
        }
    }

    @Test fun accessibilityTextFollowsTheRole() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun cd(label: String, role: String) =
            GlanceButtonRoles.contentDescription(context, GlanceButton(label = label, url = null, confirm = false, role = role)).toString()
        assertEquals("Stop timer", cd("Stop", GlanceButtonRoles.STOP))
        assertEquals("Pause timer", cd("Pause", GlanceButtonRoles.PAUSE))
        assertEquals("Resume timer", cd("Resume", GlanceButtonRoles.RESUME))
        assertEquals("Add time to timer, +1:00", cd("+1:00", GlanceButtonRoles.ADD_TIME))
        // Not a timer button: the label, as before
        assertEquals("Disarm", cd("Disarm", GlanceButtonRoles.OTHER))
    }

    @Test fun defaultsKeepOldButtonsAsTheyWere() {
        val b = GlanceButton(label = "Open", url = "https://example.com", confirm = false)
        assertFalse(b.primary)
        assertEquals(GlanceButtonRoles.OTHER, b.role)
    }
}
