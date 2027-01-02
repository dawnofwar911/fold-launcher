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

import app.lawnchair.ui.preferences.components.controls.SegmentedFit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DESIGN.md 4.3a: segment labels never ellipsise; OrigamiSegmentedRow falls back to a list choice. */
class SegmentedFitTest {

    private val chrome = SegmentedFit.BUTTON_CHROME_DP.toFloat()

    @Test fun shortLabelsFitOnTheCover() {
        // Cover card content ~347 dp, three buttons ~114 dp each
        assertTrue(SegmentedFit.labelsFit(listOf(60f, 40f, 45f), rowWidthPx = 347f, spacingPx = 2f, buttonChromePx = chrome))
    }

    @Test fun oneLongLabelFallsBack() {
        assertFalse(SegmentedFit.labelsFit(listOf(60f, 90f, 45f), rowWidthPx = 347f, spacingPx = 2f, buttonChromePx = chrome))
    }

    @Test fun roomForTheCheckOnEveryButton() {
        // A label that fits only without the check counts as too long: choosing it must not ellipsise
        val button = (300f - 2f) / 2
        assertFalse(SegmentedFit.labelsFit(listOf(button - chrome + 1f, 10f), rowWidthPx = 300f, spacingPx = 2f, buttonChromePx = chrome))
        assertTrue(SegmentedFit.labelsFit(listOf(button - chrome, 10f), rowWidthPx = 300f, spacingPx = 2f, buttonChromePx = chrome))
    }
}
