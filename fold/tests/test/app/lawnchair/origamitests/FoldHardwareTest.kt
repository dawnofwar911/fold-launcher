package app.lawnchair.origamitests

import app.lawnchair.util.FoldHardware
import app.lawnchair.util.FoldHardware.DisplaySize
import app.lawnchair.util.FoldHardware.Signals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Whether the hardware folds (FoldHardware): any one signal says so, and once seen it is kept
 * (2 Jan 2027: Alex's Fold8 showed the phone description on Look › Fold animations, so the hinge
 * feature alone was not enough). How FoldDevice uses it: FoldDeviceTest.
 */
class FoldHardwareTest {

    @Test fun anyOneSignalSaysItFolds() {
        // signals -> reason (null: doesn't fold)
        val rows = listOf(
            Signals() to null,
            Signals(hingeFeature = true) to "hinge feature",
            Signals(hingeSensor = true) to "hinge sensor",
            Signals(foldableDeviceState = true) to "device state",
            // Seen before: kept, even when no signal answers now (never downgraded)
            Signals(remembered = "hinge sensor") to "seen before (hinge sensor)",
            Signals(remembered = "folding feature", hingeFeature = true) to "seen before (folding feature)",
        )
        for ((signals, reason) in rows) assertEquals(signals.toString(), reason, FoldHardware.reasonOf(signals))
    }

    @Test fun twoPanelSizesMeanItFolds() {
        val cover = DisplaySize(1080, 2520, 411) // Fold-style cover panel
        val inner = DisplaySize(2160, 1856, 706) // Fold-style inner panel (either way round)
        // sizes seen -> two panels
        val rows = listOf(
            listOf(cover) to false,
            listOf(cover, inner) to true,
            listOf(inner, cover) to true,
            // The same panel at another resolution or display size keeps its shape: not two panels
            listOf(cover, DisplaySize(1440, 3360, 411)) to false,
            listOf(DisplaySize(1200, 1920, 600), DisplaySize(1200, 1920, 533)) to false,
            // Two tablet-sized or two phone-sized states are not a cover and an inner screen
            listOf(inner, DisplaySize(1600, 2560, 800)) to false,
        )
        for ((sizes, folds) in rows) assertEquals(sizes.toString(), folds, FoldHardware.twoPanels(sizes))
    }
}
