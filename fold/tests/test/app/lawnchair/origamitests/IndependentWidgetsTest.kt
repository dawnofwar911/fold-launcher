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

import app.lawnchair.layouts.IndependentWidgets
import app.lawnchair.layouts.IndependentWidgets.Outcome
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Copy cover home to inner screen" (1 Jan 16:15): each copied widget gets its own id, bound
 * silently where Android allows, one bind prompt for the whole copy, "Tap to set up" for the rest.
 */
class IndependentWidgetsTest {

    @Test fun flagsMatchLauncher3() {
        assertEquals(LauncherAppWidgetInfo.RESTORE_COMPLETED, IndependentWidgets.RESTORE_COMPLETED)
        assertEquals(LauncherAppWidgetInfo.FLAG_ID_NOT_VALID, IndependentWidgets.FLAG_ID_NOT_VALID)
        assertEquals(LauncherAppWidgetInfo.FLAG_UI_NOT_READY, IndependentWidgets.FLAG_UI_NOT_READY)
        assertEquals(LauncherAppWidgetInfo.FLAG_ID_ALLOCATED, IndependentWidgets.FLAG_ID_ALLOCATED)
    }

    @Test fun restoredFlagsPerOutcome() {
        // bound, no set-up screen: ready
        assertEquals(0, IndependentWidgets.restoredFlags(12, bound = true, needsConfigure = false))
        // bound, with its own set-up: "Tap to set up" (no chain of set-up screens)
        assertEquals(LauncherAppWidgetInfo.FLAG_UI_NOT_READY, IndependentWidgets.restoredFlags(12, bound = true, needsConfigure = true))
        // id made, not allowed yet: "Tap to set up", asks for the bind with this id
        val waiting = IndependentWidgets.restoredFlags(12, bound = false, needsConfigure = false)
        assertTrue(waiting and LauncherAppWidgetInfo.FLAG_ID_NOT_VALID != 0)
        assertTrue(waiting and LauncherAppWidgetInfo.FLAG_ID_ALLOCATED != 0)
        // no id: the loader makes one, as after a restore
        assertEquals(LauncherAppWidgetInfo.FLAG_ID_NOT_VALID, IndependentWidgets.restoredFlags(-1, bound = false, needsConfigure = false))
    }

    private val outcomes = listOf(
        Outcome(10, 101, "a/.W", bound = true, needsConfigure = false),
        Outcome(11, 102, "b/.W", bound = false, needsConfigure = false),
        Outcome(12, 103, "c/.W", bound = false, needsConfigure = true),
        Outcome(13, -1, "gone/.W", bound = false, needsConfigure = false),
    )

    @Test fun onePromptForTheWholeCopy() {
        assertEquals(11, IndependentWidgets.promptFor(outcomes)?.rowId)
        assertNull(IndependentWidgets.promptFor(outcomes.filter { it.bound }))
        assertNull(IndependentWidgets.promptFor(emptyList()))
    }

    @Test fun allowedBindsTheRestDeclinedLeavesThem() {
        assertEquals(listOf(11, 12), IndependentWidgets.retryAfterPrompt(outcomes, allowed = true).map { it.rowId })
        assertTrue(IndependentWidgets.retryAfterPrompt(outcomes, allowed = false).isEmpty())
    }

    @Test fun sharedIdsAndRelease() {
        assertTrue(IndependentWidgets.sharedIds(listOf(1, 2, -5), listOf(3, 4, -5)).isEmpty()) // custom ids don't count
        assertEquals(setOf(2), IndependentWidgets.sharedIds(listOf(1, 2), listOf(2, 3)))
        assertEquals(listOf(101, 103), IndependentWidgets.idsToRelease(listOf(101, 102, 103, -1, 101), listOf(102, 7)))
    }
}
