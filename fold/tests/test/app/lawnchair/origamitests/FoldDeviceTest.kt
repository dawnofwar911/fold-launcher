package app.lawnchair.origamitests

import app.lawnchair.preferences.FoldDevice
import app.lawnchair.preferences.ScreenScope.Screen
import com.android.launcher3.InvariantDeviceProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether this device folds (FoldDevice, the one check every fold option asks): only Launcher3's
 * multi-display type (a phone-sized and a tablet-sized state) folds; Developer options › Act as a
 * phone that doesn't fold turns a foldable into one screen, never the other way round. A device
 * that doesn't fold has one screen, named by its size. Which rows that hides: ScreenOnlyTest,
 * OrigamiSettingsIndexTest.
 */
class FoldDeviceTest {

    @After fun realDevice() {
        FoldDevice.testDevice = null
        FoldDevice.actNotFoldable = false
    }

    @Test fun onlyAMultiDisplayDeviceFolds() {
        // device type, act as a phone that doesn't fold, folds
        val rows = listOf(
            Triple(InvariantDeviceProfile.TYPE_MULTI_DISPLAY, false, true),
            Triple(InvariantDeviceProfile.TYPE_MULTI_DISPLAY, true, false),
            Triple(InvariantDeviceProfile.TYPE_PHONE, false, false),
            Triple(InvariantDeviceProfile.TYPE_PHONE, true, false),
            Triple(InvariantDeviceProfile.TYPE_TABLET, false, false),
            Triple(InvariantDeviceProfile.TYPE_DESKTOP, false, false),
        )
        for ((type, act, folds) in rows) {
            assertEquals("type $type act $act", folds, FoldDevice.decide(type, act))
        }
    }

    @Test fun oneScreenIsNamedByItsSize() {
        assertEquals(Screen.COVER, FoldDevice.oneScreenOf(411))
        assertEquals(Screen.COVER, FoldDevice.oneScreenOf(599))
        assertEquals(Screen.INNER, FoldDevice.oneScreenOf(600))
        assertEquals(Screen.INNER, FoldDevice.oneScreenOf(859))
        // A foldable has two screens: none is "the one"
        FoldDevice.testDevice = FoldDevice.TestDevice(foldable = true)
        assertNull(FoldDevice.oneScreen())
        FoldDevice.testDevice = FoldDevice.TestDevice(foldable = false, oneScreen = Screen.INNER)
        assertEquals(Screen.INNER, FoldDevice.oneScreen())
    }

    @Test fun actingAsNotFoldableKeepsItsOwnRow() {
        FoldDevice.testDevice = FoldDevice.TestDevice(foldable = true)
        FoldDevice.actNotFoldable = true
        assertFalse(FoldDevice.isFoldable)
        assertEquals(Screen.COVER, FoldDevice.oneScreen())
        // The hardware still folds, so Developer options keeps the row that turns it off
        assertTrue(FoldDevice.hardwareFolds)
    }
}
