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

import android.graphics.Rect
import app.lawnchair.theme.blur.GlassDrawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Alex, 1 Jan 2027 (video): a folder finished opening and then its background switched to a
 * more see-through look a moment later, because the content blur (the icons behind, blurred) was
 * turned off for the open animation and back on at its end. It is now frozen instead: recorded
 * once over an area that covers the panel at rest and where it starts, and moved with the folder.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36], shadows = [OrigamiShadowLauncherApps::class])
class FolderFrozenBackdropTest {

    private val panel = Rect(0, 0, 800, 1000)
    private val pad = 40

    /** What a frame shows, in untranslated host coordinates, for a folder moved by (dx, dy). */
    private fun need(dx: Int, dy: Int) = Rect(panel).apply {
        offset(dx, dy)
        inset(-pad, -pad)
    }

    @Test fun openRecordsOnceForTheWholeFlight() {
        // The folder starts 300 px right and 900 px down (its icon in the dock) and flies to rest
        val start = need(300, 900)
        val area = Rect()
        GlassDrawable.frozenBackdropArea(area, panel, start, pad, false, null)
        // Every frame on the way, rest included, is inside the one recording: no re-record
        for (step in 0..10) {
            val f = step / 10f
            val frame = need((300 * (1 - f)).toInt(), (900 * (1 - f)).toInt())
            assertTrue("frame $step", area.contains(frame))
        }
        // At rest it covers exactly what the live content blur draws (panel plus its margin)
        assertTrue(area.contains(need(0, 0)))
    }

    @Test fun closeGrowsSoItDoesNotRecordEveryFrame() {
        val area = Rect()
        GlassDrawable.frozenBackdropArea(area, panel, need(0, 0), pad, false, null)
        assertEquals(Rect(-pad, -pad, 800 + pad, 1000 + pad), area)
        // The folder moved 60 px towards its icon: past the first area, so it grows by half the
        // panel on every side and the next frames fit
        val moved = need(60, 60)
        GlassDrawable.frozenBackdropArea(area, panel, moved, pad, true, null)
        assertTrue(area.contains(need(400, 400)))
    }

    @Test fun neverPastTheDragLayer() {
        val limit = Rect(-100, -200, 980, 2320)
        val area = Rect()
        GlassDrawable.frozenBackdropArea(area, panel, need(0, 0), pad, true, limit)
        assertEquals(Rect(-100 - pad, -200 - pad, 980 + pad, 1000 + pad + 500), area)
    }
}
