package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.BuiltInGlanceWidgetPicker
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alex, 1 Jan 2027: Origami's inherited "At a Glance" widget only draws the built-in Glance, so
 * the widget picker (and the long-press Widgets list of Origami's icon) offers it only while the
 * built-in Glance is the provider. Placed widgets are never touched (picker filter only).
 */
class BuiltInGlanceWidgetPickerTest {

    private val builtIn = GlanceSourceMigration.MODE_BUILT_IN
    private val others = listOf(
        GlanceSourceMigration.MODE_ENHANCED_GLANCE, "google", "google_search", "smartspacer",
    )

    @Test fun offeredWithTheBuiltInProvider() {
        assertTrue(BuiltInGlanceWidgetPicker.offer(builtIn, moveAnywhere = false))
    }

    @Test fun hiddenWithEnhancedGlanceOrAnyOtherProvider() {
        others.forEach { assertFalse(it, BuiltInGlanceWidgetPicker.offer(it, moveAnywhere = false)) }
    }

    @Test fun hiddenInMoveAnywhereWhateverTheProvider() {
        // The built-in Glance widget stands in for it there
        assertFalse(BuiltInGlanceWidgetPicker.offer(builtIn, moveAnywhere = true))
        others.forEach { assertFalse(it, BuiltInGlanceWidgetPicker.offer(it, moveAnywhere = true)) }
    }

    @Test fun builtInModeIsLawnchairsStoredValue() {
        // SmartspaceMode.fromString maps "lawnchair" (and unknown values) to the built-in provider
        assertTrue(BuiltInGlanceWidgetPicker.offer("lawnchair", moveAnywhere = false))
    }
}
