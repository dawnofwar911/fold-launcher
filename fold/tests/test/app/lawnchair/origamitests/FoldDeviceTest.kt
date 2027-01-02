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
 * Whether this device folds (FoldDevice, the one check every fold option asks): Launcher3's
 * multi-display type (a phone-sized and a tablet-sized state) or hardware FoldHardware has seen
 * fold (FoldHardwareTest: which signals); Developer options › Act as a
 * phone that doesn't fold turns a foldable into one screen, never the other way round. A device
 * that doesn't fold has one screen, named by its size. Which rows that hides: ScreenOnlyTest,
 * OrigamiSettingsIndexTest.
 */
class FoldDeviceTest {

    @After fun realDevice() {
        FoldDevice.testDevice = null
        FoldDevice.actNotFoldable = false
    }

    @Test fun aMultiDisplayDeviceOrSeenFoldingHardwareFolds() {
        data class Row(val type: Int, val hardwareSeen: Boolean, val act: Boolean, val folds: Boolean)
        val rows = listOf(
            Row(InvariantDeviceProfile.TYPE_MULTI_DISPLAY, false, false, true),
            Row(InvariantDeviceProfile.TYPE_MULTI_DISPLAY, false, true, false),
            Row(InvariantDeviceProfile.TYPE_PHONE, false, false, false),
            Row(InvariantDeviceProfile.TYPE_PHONE, false, true, false),
            Row(InvariantDeviceProfile.TYPE_TABLET, false, false, false),
            Row(InvariantDeviceProfile.TYPE_DESKTOP, false, false, false),
            // Fold8 (2 Jan 2027, phone description on Look › Fold animations): hardware seen folding
            // wins over a phone or tablet type, so a real foldable is never downgraded
            Row(InvariantDeviceProfile.TYPE_PHONE, true, false, true),
            Row(InvariantDeviceProfile.TYPE_TABLET, true, false, true),
            Row(InvariantDeviceProfile.TYPE_PHONE, true, true, false),
        )
        for (r in rows) {
            assertEquals(r.toString(), r.folds, FoldDevice.decide(r.type, r.hardwareSeen, r.act))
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
