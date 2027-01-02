package app.lawnchair.origamitests

import app.lawnchair.layouts.HomeLayouts
import app.lawnchair.layouts.HomeLayouts.COVER
import app.lawnchair.layouts.HomeLayouts.COVER_TABLE
import app.lawnchair.layouts.HomeLayouts.INNER
import app.lawnchair.layouts.HomeLayouts.INNER_TABLE
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.layouts.WidgetIdRefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Separate home screens, storage (separate-layouts plan, M1; `HomeLayouts`, `WidgetIdRefs`):
 * with "Same home screen on both screens" on (the only state in M1: the switch can't be turned
 * on yet), the loader reads only `favorites` even when `favorites_inner` exists, every write goes
 * to `favorites`, and nothing about widget ids changes without an inner table. With the switch on
 * (M2 onwards) both layouts are read, writes go to the item's own table, ids stay unique across
 * both, pages are numbered per layout, and a widget id is deleted only once no row of either table
 * uses it (linked widgets), including after a system restore and in the ghost-widget clean-up.
 */
class SeparateLayoutsStorageTest {

    /** Alex's cover layout with an inner copy: new ids, the same widget ids (linked). */
    private val cover = LayoutFixtures.load("alex-cover-5x7").items
    private val idOffset = 1000
    private val inner = cover.map { r ->
        r.copy(id = r.id + idOffset, container = if (r.container >= 0) r.container + idOffset else r.container)
    }
    private val widgets = cover.filter { it.itemType == LayoutFixtures.APPWIDGET }

    private fun rows(list: List<LayoutFixtures.Row>) =
        list.filter { it.itemType == LayoutFixtures.APPWIDGET }.map { it.id to it.appWidgetId }

    // ---- The switch: available from M3, off unless turned on (SeparateLayoutsWideBindTest) ----

    @Test fun theSwitchIsAvailableFromM3AndCountsOnlyOnAFoldable() {
        assertTrue("M3 adds the migration and the Settings row", SeparateLayouts.AVAILABLE)
        // A phone that doesn't fold (or a foldable acting as one, FoldDevice, 2 Jan 2027) is one
        // screen with the cover's home, whatever a backup from a foldable stored
        for ((stored, foldable, on) in listOf(
            Triple(true, true, true),
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(false, false, false),
        )) {
            assertEquals("stored $stored, foldable $foldable", on, SeparateLayouts.effectiveOn(stored, foldable))
        }
    }

    @Test fun loaderIgnoresTheInnerTableWhenOff() {
        assertEquals(listOf(COVER_TABLE), HomeLayouts.tablesToLoad(separateOn = false, innerTableExists = true))
        assertEquals(listOf(COVER_TABLE), HomeLayouts.tablesToLoad(separateOn = false, innerTableExists = false))
        assertEquals(listOf(COVER_TABLE), HomeLayouts.tablesToLoad(separateOn = true, innerTableExists = false))
        assertEquals(listOf(COVER_TABLE, INNER_TABLE), HomeLayouts.tablesToLoad(separateOn = true, innerTableExists = true))
    }

    @Test fun everyWriteGoesToFavoritesWhenOff() {
        for (layout in listOf(COVER, INNER)) assertEquals(COVER_TABLE, HomeLayouts.tableForWrite(layout, separateOn = false))
        assertEquals(COVER_TABLE, HomeLayouts.tableForWrite(COVER, separateOn = true))
        assertEquals(INNER_TABLE, HomeLayouts.tableForWrite(INNER, separateOn = true))
        for (table in listOf(COVER_TABLE, INNER_TABLE)) {
            assertEquals(table, HomeLayouts.tableOf(HomeLayouts.layoutOfTable(table)))
        }
    }

    @Test fun newItemsTakeTheScreenInUseOnlyWhenOn() {
        assertEquals(COVER, HomeLayouts.layoutForNewItem(separateOn = false, onInnerScreen = true))
        assertEquals(COVER, HomeLayouts.layoutForNewItem(separateOn = true, onInnerScreen = false))
        assertEquals(INNER, HomeLayouts.layoutForNewItem(separateOn = true, onInnerScreen = true))
    }

    @Test fun pagesAreNumberedPerLayout() {
        assertEquals(COVER_TABLE, HomeLayouts.screenIdTable(INNER, separateOn = false))
        assertEquals(INNER_TABLE, HomeLayouts.screenIdTable(INNER, separateOn = true))
        assertEquals("workspace_screen_order", HomeLayouts.screenOrderKey(INNER, separateOn = false))
        assertEquals("workspace_screen_order_inner", HomeLayouts.screenOrderKey(INNER, separateOn = true))
        assertEquals("workspace_screen_order", HomeLayouts.screenOrderKey(COVER, separateOn = true))
    }

    @Test fun idsStayUniqueAcrossBothTables() {
        assertEquals(listOf(COVER_TABLE), HomeLayouts.idTables(innerTableExists = false))
        assertEquals(listOf(COVER_TABLE, INNER_TABLE), HomeLayouts.idTables(innerTableExists = true))
        val coverMax = cover.maxOf { it.id }
        val innerMax = inner.maxOf { it.id }
        // Without the inner table, Launcher3's own answer
        assertEquals(coverMax, HomeLayouts.nextMaxId(listOf(coverMax)))
        assertEquals(innerMax, HomeLayouts.nextMaxId(listOf(coverMax, innerMax)))
        assertEquals(0, HomeLayouts.nextMaxId(listOf(0, 0)))
        assertTrue((cover.map { it.id } + inner.map { it.id }).let { it.size == it.toSet().size })
    }

    @Test fun favoritesRecreatedEmptyKeepsTheInnerLayout() {
        assertFalse(HomeLayouts.dropInnerOnEmptyDb(wholeFileNew = false))
        assertTrue(HomeLayouts.dropInnerOnEmptyDb(wholeFileNew = true))
    }

    // ---- Widget ids: the delete guards ----

    @Test fun withoutAnInnerTableAWidgetIdGoesWithItsRow() {
        val w = widgets.first()
        assertTrue(WidgetIdRefs.mayDeleteHostId(w.appWidgetId, COVER_TABLE, w.id, rows(cover), null))
    }

    @Test fun aLinkedWidgetDeletedOnOneScreenKeepsTheOtherScreensWidget() {
        val w = widgets.first()
        val innerRow = inner.single { it.appWidgetId == w.appWidgetId }
        // Removed on the cover: the inner screen still uses the id
        assertFalse(WidgetIdRefs.mayDeleteHostId(w.appWidgetId, COVER_TABLE, w.id, rows(cover), rows(inner)))
        // Removed on the inner screen: the cover still uses it
        assertFalse(WidgetIdRefs.mayDeleteHostId(w.appWidgetId, INNER_TABLE, innerRow.id, rows(cover), rows(inner)))
        // Then removed on the other one as well: now it goes
        assertTrue(WidgetIdRefs.mayDeleteHostId(w.appWidgetId, INNER_TABLE, innerRow.id, rows(cover - w), rows(inner)))
    }

    @Test fun anUnlinkedWidgetGoesWithItsOwnRow() {
        // "Make separate": the inner row has its own id
        val w = widgets.first()
        val own = inner.map { if (it.appWidgetId == w.appWidgetId) it.copy(appWidgetId = 5000) else it }
        val ownRow = own.single { it.appWidgetId == 5000 }
        assertTrue(WidgetIdRefs.mayDeleteHostId(5000, INNER_TABLE, ownRow.id, rows(cover), rows(own)))
        assertTrue(WidgetIdRefs.mayDeleteHostId(w.appWidgetId, COVER_TABLE, w.id, rows(cover), rows(own)))
    }

    @Test fun aStackMemberRemovedOnOneScreenKeepsTheOther() {
        val stack = LayoutFixtures.load("alex-cover-5x7-widget-stack").items
        val stackId = stack.single { it.itemType == LayoutFixtures.WIDGET_STACK }.id
        val member = stack.first { it.container == stackId }
        val innerStack = stack.map { it.copy(id = it.id + idOffset, container = if (it.container >= 0) it.container + idOffset else it.container) }
        assertFalse(WidgetIdRefs.mayDeleteHostId(member.appWidgetId, COVER_TABLE, member.id, rows(stack), rows(innerStack)))
    }

    /**
     * The model side of PackageUpdatedTask OP_REMOVE / OP_UNAVAILABLE and SessionFailureTask
     * (both through deleteAndBindComponentsRemoved, rows removed one by one through ModelWriter):
     * a linked widget's two rows both go, and the id is deleted once, after the last row.
     */
    @Test fun anUninstallRemovesBothLinkedRowsAndDeletesTheIdOnce() {
        for (w in widgets) {
            val removing = listOf(COVER_TABLE to w.id, INNER_TABLE to inner.single { it.appWidgetId == w.appWidgetId }.id)
            for (order in listOf(removing, removing.reversed())) {
                var c = rows(cover)
                var i = rows(inner)
                var deletes = 0
                for ((table, rowId) in order) {
                    if (WidgetIdRefs.mayDeleteHostId(w.appWidgetId, table, rowId, c, i)) deletes++
                    if (table == COVER_TABLE) c = c.filterNot { it.first == rowId } else i = i.filterNot { it.first == rowId }
                }
                assertEquals("widget ${w.appWidgetId} in order $order", 1, deletes)
                assertTrue(c.none { it.second == w.appWidgetId } && i.none { it.second == w.appWidgetId })
            }
        }
    }

    @Test fun ghostCleanUpKeepsTheInnerLayoutsWidgets() {
        val coverIds = widgets.map { it.appWidgetId }
        assertEquals(coverIds.toSet(), WidgetIdRefs.validForGhostCleanup(coverIds, null))
        val innerOnly = coverIds + 5000
        val valid = WidgetIdRefs.validForGhostCleanup(coverIds, innerOnly)
        assertTrue(5000 in valid)
        assertTrue(valid.containsAll(coverIds))
    }

    @Test fun systemRestoreKeepsANewIdTheInnerLayoutUses() {
        // No inner table: Launcher3's rule (delete only when nothing was remapped and no row has the old id)
        assertTrue(WidgetIdRefs.deleteNewIdAfterRestore(0, false, null, null))
        assertFalse(WidgetIdRefs.deleteNewIdAfterRestore(1, false, null, null))
        assertFalse(WidgetIdRefs.deleteNewIdAfterRestore(0, true, null, null))
        // An inner-only widget: nothing in favorites, remapped in favorites_inner -> kept
        assertFalse(WidgetIdRefs.deleteNewIdAfterRestore(0, false, 1, false))
        // The inner row still has the old id (not flagged restored) -> kept
        assertFalse(WidgetIdRefs.deleteNewIdAfterRestore(0, false, 0, true))
        // Neither table uses it -> deleted
        assertTrue(WidgetIdRefs.deleteNewIdAfterRestore(0, false, 0, false))
    }
}
