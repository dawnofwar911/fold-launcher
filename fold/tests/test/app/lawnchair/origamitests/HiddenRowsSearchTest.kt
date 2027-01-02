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

import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.destinations.OrigamiRowCondition
import app.lawnchair.ui.preferences.destinations.OrigamiSettingsIndex
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DESIGN.md 4.7 / drift D12: rows that are hidden (not greyed) while they don't apply aren't
 * offered by Settings search either, and come back when they apply.
 */
class HiddenRowsSearchTest {

    /** Every condition holds except [off] (none when null). */
    private fun found(off: OrigamiRowCondition?, page: OrigamiPageId, anchor: String) =
        OrigamiSettingsIndex.visible(OrigamiSettingsIndex.all, OrigamiRowCondition.entries.associateWith { it != off })
            .any { it.page == page && it.anchor == anchor }

    private fun check(condition: OrigamiRowCondition, page: OrigamiPageId, anchor: String) {
        assertFalse("$anchor found while $condition is off", found(condition, page, anchor))
        assertTrue("$anchor not found while everything applies", found(null, page, anchor))
    }

    @Test fun dockKeyboardModeOnlyWhileHideOverTheKeyboardIsOn() =
        check(OrigamiRowCondition.DOCK_HIDE_KEYBOARD, OrigamiPageId.DOCK, "dock_keyboard_mode")

    @Test fun addNewAppsOnlyWhileTheLayoutIsUnlocked() =
        check(OrigamiRowCondition.HOME_UNLOCKED, OrigamiPageId.HOME, "add_to_home")

    // Blocked by something not on their own page: shown with a grey reason and a fix, so found
    @Test fun theFeedRowIsAlwaysFound() {
        assertTrue(found(OrigamiRowCondition.FEED_ON, OrigamiPageId.GLANCE, "feed"))
    }

    @Test fun forceScreenProfileIsAlwaysFoundWithDeveloperOptions() {
        assertTrue(found(OrigamiRowCondition.FOLDABLE, OrigamiPageId.ABOUT_DEVELOPER, "force_profile"))
    }
}
