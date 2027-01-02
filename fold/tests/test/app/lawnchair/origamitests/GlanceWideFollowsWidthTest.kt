package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.GlanceWideFollowsWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Settings redesign stage E (Alex, 31 Dec, Q2): Width "Full width" = Enhanced Glance's wide
 * layouts, so `glance_wide_inner` follows `glance_width`. The one-time migration (step 3) changes
 * only that key, never the Glance's size, placement or anything else.
 */
class GlanceWideFollowsWidthTest {

    /** Alex's Glance on build 352: every page, 3 rows, full width, wide layouts on. */
    private val alex: Map<String, Any?> = linkedMapOf(
        "glance_placement" to "everyPage",
        "glance_height_rows" to 3,
        "glance_width" to "full",
        "glance_wide_inner" to true,
        "pref_foldGlanceBoldPlate" to true,
        "pref_foldGlanceBoldPlateFrosted" to false,
    )

    private fun migrate(before: Map<String, Any?>): Map<String, Any?> {
        val t = GlanceWideFollowsWidth.target(before["glance_width"] as? String, before["glance_placement"] as? String, before["glance_wide_inner"] as? Boolean)
        return if (t == null) before else before + ("glance_wide_inner" to t)
    }

    @Test fun wideLayoutsFollowTheWidth() {
        // (width, placement, wide layouts stored) -> what the switch becomes (null: left alone)
        val cases = listOf(
            Triple("full", "everyPage", true) to null, // Alex's settings don't change
            Triple("full", "pinned", false) to true, // full width turns wide layouts on
            Triple("full", "pinned", null) to null, // default is on
            Triple("normal", "pinned", true) to false, // normal width turns them off
            Triple(null, null, null) to false, // both defaults
            Triple("normal", "everyPage", false) to null,
            Triple("normal", "free", true) to null, // Move anywhere keeps the stored switch
            Triple("full", "free", false) to null,
        )
        for ((input, expected) in cases) {
            val (width, placement, wide) = input
            assertEquals("$width/$placement/$wide", expected, GlanceWideFollowsWidth.target(width, placement, wide))
        }
        assertEquals(alex, migrate(alex))
    }

    @Test fun noOtherValueIsLost() {
        for (width in listOf("normal", "full", null)) for (placement in listOf("pinned", "everyPage", "free", null)) for (wide in listOf(true, false, null)) {
            val before = alex.toMutableMap().apply {
                if (width == null) remove("glance_width") else put("glance_width", width)
                if (placement == null) remove("glance_placement") else put("glance_placement", placement)
                if (wide == null) remove("glance_wide_inner") else put("glance_wide_inner", wide)
            }
            val after = migrate(before)
            // Only glance_wide_inner may change; every other key keeps exactly its value
            for ((k, v) in before) if (k != "glance_wide_inner") assertEquals("$width/$placement/$wide $k", v, after[k])
            assertEquals(before.keys - "glance_wide_inner", after.keys - "glance_wide_inner")
            // Idempotent: a second run changes nothing
            assertEquals(after, migrate(after))
        }
    }
}
