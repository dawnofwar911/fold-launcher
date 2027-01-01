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

import app.lawnchair.debug.VersionTaps
import app.lawnchair.debug.VersionTaps.Message
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.destinations.OrigamiRowCondition
import app.lawnchair.ui.preferences.destinations.OrigamiSettingsIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Developer options hidden by default (Alex, 1 Jan 2027): seven quick taps on the version in About
 * show it (one toast at a time, the count never behind), "enabled" once and "already enabled" once
 * per burst of taps, and while hidden Settings search finds neither the page nor its rows.
 */
class DeveloperOptionsTest {

    private fun burst(taps: VersionTaps, shown: Boolean, from: Long, n: Int, stepMs: Long = 200L) =
        (0 until n).map { taps.tap(from + it * stepMs, shown) }

    @Test fun sevenQuickTapsShowDeveloperOptions() {
        val taps = VersionTaps()
        assertEquals(
            listOf(null, null, Message.TapsLeft(4), Message.TapsLeft(3), Message.TapsLeft(2), Message.TapsLeft(1), Message.Enabled),
            burst(taps, shown = false, from = 1_000L, n = 7),
        )
    }

    @Test fun aSlowTapStartsTheCountAgain() {
        val taps = VersionTaps()
        burst(taps, shown = false, from = 1_000L, n = 5)
        assertNull(taps.tap(10_000L, shown = false))
        // Six more quick taps from there: that slow tap was the first of the seven
        assertEquals(Message.Enabled, burst(taps, shown = false, from = 10_200L, n = 6).last())
    }

    @Test fun tapsRightAfterEnablingSayNothing() {
        val taps = VersionTaps()
        burst(taps, shown = false, from = 0L, n = 7)
        // Still tapping: the shown flag is now on, the burst carries on quietly
        assertTrue(burst(taps, shown = true, from = 1_400L, n = 10).all { it == null })
    }

    @Test fun alreadyEnabledOncePerBurst() {
        val taps = VersionTaps()
        val messages = burst(taps, shown = true, from = 50_000L, n = 12)
        assertEquals(Message.AlreadyEnabled, messages.first())
        assertTrue(messages.drop(1).all { it == null })
        // A new burst later says it once again
        val later = burst(taps, shown = true, from = 60_000L, n = 5)
        assertEquals(listOf<Message?>(Message.AlreadyEnabled, null, null, null, null), later)
    }

    @Test fun noRepeatWhileTheMessageIsStillOnScreen() {
        val taps = VersionTaps()
        assertEquals(Message.AlreadyEnabled, taps.tap(0L, shown = true))
        // Slower than the tap gap but the toast is still up
        assertNull(taps.tap(1_800L, shown = true))
        assertEquals(Message.AlreadyEnabled, taps.tap(6_000L, shown = true))
    }

    @Test fun hiddenThenShownAgainCountsFromScratch() {
        val taps = VersionTaps(needed = 3)
        assertEquals(Message.Enabled, burst(taps, shown = false, from = 0L, n = 3).last())
        // Hidden again from its page, then a fresh burst later
        assertEquals(
            listOf(Message.TapsLeft(2), Message.TapsLeft(1), Message.Enabled),
            burst(taps, shown = false, from = 30_000L, n = 3),
        )
    }

    @Test fun onlyTheLastFourTapsGetAHint() {
        assertFalse(VersionTaps.hint(6))
        assertFalse(VersionTaps.hint(5))
        assertTrue(VersionTaps.hint(4))
        assertTrue(VersionTaps.hint(1))
        assertFalse(VersionTaps.hint(0))
    }

    private val developerPages = setOf(OrigamiPageId.ABOUT_DEVELOPER, OrigamiPageId.ABOUT_DEVELOPER_TOOLS)

    private fun holds(developer: Boolean) = OrigamiRowCondition.entries.associateWith {
        if (it == OrigamiRowCondition.DEVELOPER) developer else true
    }

    @Test fun hiddenDeveloperOptionsAreNotSearched() {
        val shown = OrigamiSettingsIndex.visible(OrigamiSettingsIndex.all, holds(developer = false))
        assertTrue(shown.none { it.page in developerPages })
        assertTrue(shown.none { it.shownWhen == OrigamiRowCondition.DEVELOPER })
        // The rest of About is still found (Share debug logs stays there)
        assertTrue(shown.any { it.page == OrigamiPageId.ABOUT && it.anchor == "share_logs" })
    }

    @Test fun shownDeveloperOptionsAreSearched() {
        val shown = OrigamiSettingsIndex.visible(OrigamiSettingsIndex.all, holds(developer = true))
        assertTrue(shown.any { it.page == OrigamiPageId.ABOUT_DEVELOPER && it.anchor == "log_tags" })
        assertTrue(shown.any { it.page == OrigamiPageId.ABOUT && it.anchor == "developer" })
        assertTrue(shown.any { it.page == OrigamiPageId.ABOUT_DEVELOPER && it.anchor.isEmpty() })
    }
}
