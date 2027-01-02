package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.BuiltInGlanceWidgetPicker
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import org.junit.Assert.assertEquals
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

    @Test fun offeredOnlyWithTheBuiltInProviderOutsideMoveAnywhere() {
        // (provider, Move anywhere) -> offered. In Move anywhere the built-in Glance widget stands in for it.
        // SmartspaceMode.fromString maps "lawnchair" (MODE_BUILT_IN) and unknown values to the built-in provider.
        val cases = mutableListOf(Triple(builtIn, false, true), Triple("lawnchair", false, true), Triple(builtIn, true, false))
        for (other in others) {
            cases += Triple(other, false, false)
            cases += Triple(other, true, false)
        }
        for ((provider, moveAnywhere, offered) in cases) {
            assertEquals("$provider, move anywhere $moveAnywhere", offered, BuiltInGlanceWidgetPicker.offer(provider, moveAnywhere = moveAnywhere))
        }
    }
}
