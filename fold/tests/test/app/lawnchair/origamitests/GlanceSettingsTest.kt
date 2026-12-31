package app.lawnchair.origamitests

import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.smartspace.glance.settings.GlanceSettingsContract as C
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.Fit
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.HostSize
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.Measured
import app.lawnchair.smartspace.glance.wide.GlanceTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * glance-settings v1 (docs/contracts/glance-settings-v1.md): Enhanced Glance's settings schema as
 * Origami reads it, who owns each Glance setting and its screen tag, and whether a wide layout
 * fits the Glance's size, with the smallest bigger size Origami offers ("Make Glance bigger",
 * only ever on the user's tap).
 */
class GlanceSettingsTest {

    private fun layoutItem(value: String = "dashboard") = mapOf(
        C.KEY_KEY to "glance_wide_layout", C.KEY_TYPE to C.TYPE_CHOICE, C.KEY_TITLE to "Wide layout",
        C.KEY_SCREEN to C.SCREEN_INNER, C.KEY_VALUE to value,
        C.KEY_OPTIONS to listOf(
            mapOf(C.KEY_VALUE to "card", C.KEY_TITLE to "Wide card", C.KEY_REQUIRES to mapOf(C.KEY_MIN_WIDTH_DP to 600f)),
            mapOf(C.KEY_VALUE to "tiles", C.KEY_TITLE to "Card + tiles", C.KEY_REQUIRES to mapOf(C.KEY_MIN_WIDTH_DP to 600)),
            mapOf(
                C.KEY_VALUE to "dashboard", C.KEY_TITLE to "Dashboard", C.KEY_FALLBACK to "tiles",
                C.KEY_REQUIRES to mapOf(C.KEY_MIN_WIDTH_DP to 600.0, C.KEY_MIN_HEIGHT_DP to 250f),
            ),
        ),
    )

    private fun schemaTree(vararg items: Map<String, Any?>) = mapOf(
        C.KEY_VERSION to 1, C.KEY_CONTRACT to C.CONTRACT, C.KEY_CONTRACT_VERSION to 1, C.KEY_REVISION to 4L,
        C.KEY_SECTIONS to listOf(mapOf(C.KEY_ID to "layout", C.KEY_TITLE to "Layout", C.KEY_ITEMS to items.toList())),
    )

    // Alex's Fold, build 313: inner Glance full width, 2 rows, ~830 x 195 dp, cell ~118 dp
    private val measured2 = Measured(widthDp = 828f, heightDp = 195f, rows = 2, cellHeightDp = 118f, width = C.WIDTH_FULL)
    private val full2 = HostSize(2, C.WIDTH_FULL, "pinned")
    private val normal2 = HostSize(2, C.WIDTH_NORMAL, "pinned")

    @Test fun parsesTheSchema() {
        val s = GlanceSettingsModel.parse(
            schemaTree(
                layoutItem(),
                mapOf(C.KEY_KEY to "glance_wide_pinned", C.KEY_TYPE to C.TYPE_SWITCH, C.KEY_TITLE to "Pinned cards first", C.KEY_VALUE to true),
                mapOf(C.KEY_KEY to "cards", C.KEY_TYPE to C.TYPE_LINK, C.KEY_TITLE to "Cards and order"),
            ),
        )
        assertNotNull(s)
        s!!
        assertEquals(4L, s.revision)
        val layout = s.item("glance_wide_layout")!!
        assertEquals("dashboard", layout.selected?.value)
        assertEquals(C.SCREEN_INNER, layout.screen)
        assertEquals(250f, layout.selected?.requires?.minHeightDp)
        // numbers of any type
        assertEquals(600f, layout.options[1].requires?.minWidthDp)
        assertEquals(true, s.item("glance_wide_pinned")!!.value)
        assertEquals(C.SCREEN_BOTH, s.item("glance_wide_pinned")!!.screen)
        // a link without a target opens its own key
        assertEquals("cards", s.item("cards")!!.target)
    }

    @Test fun rejectsOtherVersionsAndSkipsJunk() {
        assertNull(GlanceSettingsModel.parse(null))
        assertNull(GlanceSettingsModel.parse(schemaTree(layoutItem()) + (C.KEY_VERSION to 2)))
        assertNull(GlanceSettingsModel.parse(schemaTree(layoutItem()) + (C.KEY_CONTRACT to "glance-wide")))
        // nothing usable: no schema at all
        assertNull(GlanceSettingsModel.parse(schemaTree(mapOf(C.KEY_KEY to "x", C.KEY_TYPE to "slider", C.KEY_TITLE to "X"))))
        val s = GlanceSettingsModel.parse(
            schemaTree(
                layoutItem(),
                mapOf(C.KEY_KEY to "x", C.KEY_TYPE to "slider", C.KEY_TITLE to "Unknown type"),
                mapOf(C.KEY_KEY to "y", C.KEY_TYPE to C.TYPE_SWITCH, C.KEY_TITLE to "Not a boolean", C.KEY_VALUE to "yes"),
                mapOf(C.KEY_KEY to "z", C.KEY_TYPE to C.TYPE_CHOICE, C.KEY_TITLE to "No options"),
                mapOf(C.KEY_TYPE to C.TYPE_INFO, C.KEY_TITLE to "No key"),
                mapOf(C.KEY_KEY to "t", C.KEY_TYPE to C.TYPE_INFO, C.KEY_TITLE to "x".repeat(200), C.KEY_SCREEN to "moon"),
            ),
        )!!
        val items = s.sections.single().items
        assertEquals(listOf("glance_wide_layout", "t"), items.map { it.key })
        assertEquals(GlanceSettingsModel.MAX_TEXT, items[1].title.length)
        assertEquals(C.SCREEN_BOTH, items[1].screen)
        // a stored value that isn't an option reads as the first
        assertEquals("card", GlanceSettingsModel.parse(schemaTree(layoutItem("hexagon")))!!.item("glance_wide_layout")!!.value)
    }

    @Test fun dashboardAtTwoRowsNeedsThreeRows() {
        val item = GlanceSettingsModel.parse(schemaTree(layoutItem()))!!.item("glance_wide_layout")!!
        val dashboard = item.selected!!
        val fit = GlanceSettingsModel.fit(dashboard, full2, measured2, wideAllowed = true)
        assertTrue(fit is Fit.NeedsBigger)
        fit as Fit.NeedsBigger
        assertEquals(3, fit.to.rows)
        assertEquals(C.WIDTH_FULL, fit.to.width)
        assertTrue(fit.rowsChange)
        assertFalse(fit.widthChange)
        // the silent fallback the video showed, said out loud: Dashboard is drawn as Card + tiles
        assertEquals("tiles", GlanceSettingsModel.shownNow(item, full2, measured2, true)?.value)
        // at 3 rows it fits and is drawn as chosen
        assertEquals(Fit.Fits, GlanceSettingsModel.fit(dashboard, full2.copy(rows = 3), measured2, true))
        assertEquals("dashboard", GlanceSettingsModel.shownNow(item, full2.copy(rows = 3), measured2, true)?.value)
    }

    @Test fun normalWidthNeedsFullWidthFirst() {
        val item = GlanceSettingsModel.parse(schemaTree(layoutItem("tiles")))!!.item("glance_wide_layout")!!
        val m = measured2.copy(widthDp = 400f, width = C.WIDTH_NORMAL)
        val fit = GlanceSettingsModel.fit(item.selected!!, normal2, m, true) as Fit.NeedsBigger
        assertEquals(normal2.copy(width = C.WIDTH_FULL), fit.to)
        // Dashboard at normal width, 2 rows: both
        val d = GlanceSettingsModel.fit(item.options[2], normal2, m, true) as Fit.NeedsBigger
        assertEquals(HostSize(3, C.WIDTH_FULL, "pinned"), d.to)
        // nothing drawn wide at normal width (no fallback for tiles)
        assertNull(GlanceSettingsModel.shownNow(item, normal2, m, true))
    }

    @Test fun unmeasuredEstimatesMatchTheFold() {
        val dashboard = GlanceSettingsModel.parse(schemaTree(layoutItem()))!!.item("glance_wide_layout")!!.selected!!
        val fit = GlanceSettingsModel.fit(dashboard, HostSize(1, C.WIDTH_NORMAL, "pinned"), null, true) as Fit.NeedsBigger
        assertEquals(HostSize(3, C.WIDTH_FULL, "pinned"), fit.to)
    }

    @Test fun wideOffAndMoveAnywhereAndTooBig() {
        val item = GlanceSettingsModel.parse(schemaTree(layoutItem()))!!.item("glance_wide_layout")!!
        assertEquals(Fit.WideOff, GlanceSettingsModel.fit(item.selected!!, full2, measured2, wideAllowed = false))
        assertEquals(Fit.CantFit(GlanceSettingsModel.WHY_FREE), GlanceSettingsModel.fit(item.selected!!, full2.copy(placement = "free"), measured2, true))
        val huge = item.selected!!.copy(requires = GlanceSettingsModel.Requires(600f, 900f, C.SCREEN_INNER))
        assertEquals(Fit.CantFit(GlanceSettingsModel.WHY_TOO_BIG), GlanceSettingsModel.fit(huge, full2, measured2, true))
        // an option with no requirement always fits
        assertEquals(Fit.Fits, GlanceSettingsModel.fit(item.selected!!.copy(requires = null), HostSize(1, C.WIDTH_NORMAL, "free"), null, false))
    }

    @Test fun requestsOnlyGrowAndNeverMoveAnywhere() {
        // from min sizes
        assertEquals(full2.copy(rows = 3), GlanceSettingsModel.requested(full2, measured2, 600f, 250f, null, null))
        // already big enough: nothing
        assertNull(GlanceSettingsModel.requested(full2.copy(rows = 3), measured2, 600f, 250f, null, null))
        // explicit, never smaller on either axis
        assertEquals(full2.copy(rows = 3), GlanceSettingsModel.requested(full2, measured2, null, null, 3, C.WIDTH_NORMAL))
        assertNull(GlanceSettingsModel.requested(full2.copy(rows = 3), measured2, null, null, 1, null))
        assertEquals(3, GlanceSettingsModel.requested(full2, measured2, null, null, 9, null)!!.rows)
        // can't fit, or Move anywhere: nothing offered
        assertNull(GlanceSettingsModel.requested(full2, measured2, 600f, 900f, null, null))
        assertNull(GlanceSettingsModel.requested(full2.copy(placement = "free"), measured2, 600f, 250f, null, null))
    }

    @Test fun ownershipAndTags() {
        val byKey = GlanceSettingsModel.HOST_SETTINGS.associateBy { it.key }
        assertEquals(C.SCREEN_BOTH, byKey.getValue(C.KEY_ROWS).screen)
        assertEquals(C.SCREEN_INNER, byKey.getValue(C.KEY_WIDTH).screen)
        assertEquals(C.SCREEN_INNER, byKey.getValue(C.KEY_WIDE_ALLOWED).screen)
        assertEquals(C.SCREEN_BOTH, byKey.getValue(C.KEY_PLATE).screen)
        assertTrue(GlanceSettingsModel.HOST_SETTINGS.all { it.owner == GlanceSettingsModel.Owner.ORIGAMI })
        // inner-only tags agree with ScreenOnly (one value, inner screen)
        GlanceSettingsModel.HOST_SETTINGS.forEach {
            assertEquals(it.pref, it.screen == C.SCREEN_INNER, ScreenOnly.screenOf(it.pref) == app.lawnchair.preferences.ScreenScope.Screen.INNER)
        }
        val tree = GlanceSettingsModel.hostSettingsTree(full2, plate = true, plateFrosted = false, wideAllowed = true, isDefaultHome = true)
        assertEquals(2, tree[C.KEY_ROWS])
        assertEquals(3, tree[C.KEY_MAX_ROWS])
        assertEquals(true, tree[C.KEY_CAN_RESIZE])
        assertEquals(C.SCREEN_INNER, (tree[C.KEY_SCREENS] as Map<*, *>)[C.KEY_WIDTH])
    }

    @Test fun plateBecomesSharedKeepingAnOnScreen() {
        // The plate was per screen: now one value, on if either screen had it on
        val plan = ScreenOnly.migration(
            mapOf("pref_foldGlanceBoldPlate" to false, "pref_foldGlanceBoldPlate__inner" to true),
            enabled = true,
        )
        assertEquals(true, plan.put["pref_foldGlanceBoldPlate"])
        assertTrue("pref_foldGlanceBoldPlate__inner" in plan.remove)
        // off on the inner screen and on the cover stays on
        val plan2 = ScreenOnly.migration(
            mapOf("pref_foldGlanceBoldPlateFrosted" to true, "pref_foldGlanceBoldPlateFrosted__inner" to false),
            enabled = true,
        )
        assertFalse("pref_foldGlanceBoldPlateFrosted" in plan2.put)
        assertTrue("pref_foldGlanceBoldPlateFrosted__inner" in plan2.remove)
        assertTrue(ScreenOnly.migration(plan2.put, true).isEmpty)
    }

    // ---- build 328: the schema as it really arrives, nested Bundles (GlanceTree) ----

    /** Stands in for android.os.Bundle: GlanceTree reads it through nodeOf, as GlanceWideBundles does. */
    private class FakeBundle(val entries: Map<String, Any?>)

    private fun asBundles(v: Any?): Any? = when (v) {
        is Map<*, *> -> FakeBundle(v.entries.associate { (k, x) -> k as String to asBundles(x) })
        is List<*> -> ArrayList(v.map { asBundles(it) })
        else -> v
    }

    private fun read(root: Any, cut: MutableList<String> = mutableListOf()) =
        GlanceTree.toTree(root, nodeOf = { (it as? FakeBundle)?.entries }, onTooDeep = { cut += it })

    @Test fun schemaOptionsSurviveTheBundleTree() {
        // Enhanced Glance 199's reply: layout section with Wide layout + Tiles show choices and a link
        val tiles = mapOf(
            C.KEY_KEY to "glance_wide_tiles", C.KEY_TYPE to C.TYPE_CHOICE, C.KEY_TITLE to "Tiles show", C.KEY_VALUE to "next",
            C.KEY_OPTIONS to listOf(mapOf(C.KEY_VALUE to "next", C.KEY_TITLE to "Next cards"), mapOf(C.KEY_VALUE to "pinned", C.KEY_TITLE to "Pinned")),
        )
        val pinned = mapOf(C.KEY_KEY to "glance_wide_pinned", C.KEY_TYPE to C.TYPE_LINK, C.KEY_TITLE to "Pinned cards", C.KEY_TARGET to "pinned")
        val cut = mutableListOf<String>()
        val tree = read(asBundles(schemaTree(layoutItem("card"), tiles, pinned))!!, cut)
        assertTrue("nothing cut for depth: $cut", cut.isEmpty())
        val s = GlanceSettingsModel.parse(tree)!!
        // Build 328 cut the tree at 6 levels: options came through empty, so both choices were
        // dropped and only "Pinned cards" was drawn
        val layout = s.item("glance_wide_layout")
        assertNotNull("Wide layout choice kept", layout)
        assertEquals(listOf("card", "tiles", "dashboard"), layout!!.options.map { it.value })
        assertEquals(250f, layout.options[2].requires?.minHeightDp)
        assertEquals("tiles", layout.options[2].fallback)
        assertEquals(listOf("next", "pinned"), s.item("glance_wide_tiles")!!.options.map { it.value })
        assertEquals("pinned", s.item("glance_wide_pinned")!!.target)
        assertTrue(GlanceTree.MAX_DEPTH >= 9)
    }

    @Test fun treeCutsOnlyWhatIsTooDeep() {
        var deep: Any? = mapOf("leaf" to 1)
        repeat(GlanceTree.MAX_DEPTH + 4) { deep = mapOf("next" to deep) }
        val cut = mutableListOf<String>()
        val tree = read(asBundles(mapOf("top" to 7, "deep" to deep))!!, cut)
        assertEquals(7, tree!!["top"])
        assertEquals(1, cut.size)
        // not a node: read as null
        assertNull(GlanceTree.toTree("plain", nodeOf = { null }))
    }
}
