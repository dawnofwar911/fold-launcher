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
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.pageindicators.PaperPageDots
import com.android.launcher3.pageindicators.PageIndicatorDots
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Settings › Home screen › Grid › Page dots › "Folded-paper page dots" applies at once: every live
 * page indicator (workspace, folders, previews) redraws with the new look, no home restart.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36], shadows = [OrigamiShadowLauncherApps::class])
class PaperPageDotsLiveTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        PaperPageDots.watchPreference = false
        PaperPageDots.resetForTest()
    }

    @After
    fun tearDown() {
        PaperPageDots.resetForTest()
        PaperPageDots.watchPreference = true
    }

    @Test
    fun listenersHearEveryChangeUntilTheyLeave() {
        val heard = mutableListOf<Boolean>()
        val listener = PaperPageDots.Listener { heard += it }
        PaperPageDots.add(listener)

        PaperPageDots.publish(true)
        PaperPageDots.publish(false)
        assertEquals(listOf(true, false), heard)
        assertEquals(false, PaperPageDots.knownValue())

        PaperPageDots.unregister(listener)
        PaperPageDots.publish(true)
        assertEquals(listOf(true, false), heard)
    }

    @Test
    fun aNewIndicatorRegistersAndTakesTheCurrentValue() {
        PaperPageDots.publish(true)
        val dots = PageIndicatorDots(context)
        assertTrue(dots.isPaperDots)
        assertEquals(1, PaperPageDots.liveCount())
    }

    @Test
    fun everyLiveIndicatorFlipsStraightAway() {
        val workspace = PageIndicatorDots(context)
        val folder = PageIndicatorDots(context)
        val start = workspace.isPaperDots
        assertEquals(start, folder.isPaperDots)

        PaperPageDots.publish(!start)
        assertEquals(!start, workspace.isPaperDots)
        assertEquals(!start, folder.isPaperDots)

        PaperPageDots.publish(start)
        assertEquals(start, workspace.isPaperDots)
        assertEquals(start, folder.isPaperDots)
    }

    @Test
    fun aChangeFromAnotherThreadIsAppliedOnTheIndicatorsOwnThread() {
        val dots = PageIndicatorDots(context)
        val start = dots.isPaperDots

        val thread = Thread { PaperPageDots.publish(!start) }
        thread.start()
        thread.join()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(!start, dots.isPaperDots)
    }

    @Test
    fun unchangedValueLeavesTheIndicatorAlone() {
        val dots = PageIndicatorDots(context)
        val start = dots.isPaperDots
        PaperPageDots.publish(start)
        assertEquals(start, dots.isPaperDots)
        assertFalse(PaperPageDots.liveCount() == 0)
    }
}
