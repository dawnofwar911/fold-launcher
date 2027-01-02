package app.lawnchair.origamitests

import app.lawnchair.layouts.HomeLayouts.COVER
import app.lawnchair.layouts.HomeLayouts.INNER
import app.lawnchair.layouts.LayoutEditRules
import app.lawnchair.layouts.LayoutEditRules.FoldDrag
import app.lawnchair.layouts.LayoutEditRules.SeparateStep
import app.lawnchair.layouts.LayoutEditRules.SeparateUndo
import app.lawnchair.layouts.LayoutEditRules.WidgetRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Separate home screens, editing per screen (separate-layouts plan, M4; `LayoutEditRules`):
 * the install queue stamps the screen in use when an app is queued and places it there when the
 * queue is flushed (a fold in between doesn't move it, an old entry goes to the cover); "Make
 * separate" is offered only for a widget both layouts share and never leaves a row without an
 * id; a fold or unfold during a drag never drops onto the other layout. With "Same home screen on
 * both screens" on every rule answers today's behaviour.
 */
class LayoutEditRulesTest {

    // ---- Install queue ----

    @Test fun stampIsTheScreenInUseOnlyWithSeparateLayouts() {
        assertEquals(INNER, LayoutEditRules.stampAtQueue(separateOn = true, onInnerScreen = true))
        assertEquals(COVER, LayoutEditRules.stampAtQueue(separateOn = true, onInnerScreen = false))
        assertEquals(COVER, LayoutEditRules.stampAtQueue(separateOn = false, onInnerScreen = true))
    }

    @Test fun flushUsesTheStampNotTheScreenAtFlushTime() {
        // Queued unfolded, launcher resumed on the cover: still the inner screen
        val stamp = LayoutEditRules.stampAtQueue(separateOn = true, onInnerScreen = true)
        assertEquals(INNER, LayoutEditRules.layoutAtFlush(stamp, separateOn = true))
        // Queued on the cover, flushed unfolded: still the cover
        assertEquals(COVER, LayoutEditRules.layoutAtFlush(COVER, separateOn = true))
    }

    @Test fun oldOrUnknownEntriesGoToTheCover() {
        assertEquals(COVER, LayoutEditRules.layoutAtFlush(null, separateOn = true))
        assertEquals(COVER, LayoutEditRules.layoutAtFlush(7, separateOn = true))
        assertEquals(COVER, LayoutEditRules.layoutAtFlush(-1, separateOn = true))
    }

    @Test fun sameHomeScreenPutsEveryEntryOnTheCoverAsBefore() {
        assertEquals(COVER, LayoutEditRules.layoutAtFlush(INNER, separateOn = false))
        assertEquals(COVER, LayoutEditRules.layoutAtFlush(null, separateOn = false))
    }

    @Test fun anIconOnlyBlocksAnInstallOnItsOwnScreen() {
        // Same home screen: any icon counts, as before
        assertTrue(LayoutEditRules.blocksInstall(separateOn = false, itemLayout = INNER, targetLayout = COVER))
        assertTrue(LayoutEditRules.blocksInstall(separateOn = false, itemLayout = COVER, targetLayout = COVER))
        // Separate: an icon on the cover doesn't stop one landing on the inner screen
        assertFalse(LayoutEditRules.blocksInstall(separateOn = true, itemLayout = COVER, targetLayout = INNER))
        assertTrue(LayoutEditRules.blocksInstall(separateOn = true, itemLayout = INNER, targetLayout = INNER))
    }

    // ---- Make separate ----

    private val rows = listOf(
        WidgetRow(1, COVER, 101), // linked (copied by the migration)
        WidgetRow(1001, INNER, 101),
        WidgetRow(2, COVER, 102), // cover only
        WidgetRow(1003, INNER, 103), // inner only
        WidgetRow(4, COVER, -100), // custom widget (built-in Glance)
        WidgetRow(1004, INNER, -100),
    )

    @Test fun linkedIdsAreThoseBothLayoutsUse() {
        assertEquals(setOf(101), LayoutEditRules.linkedWidgetIds(separateOn = true, rows))
        assertEquals(emptySet<Int>(), LayoutEditRules.linkedWidgetIds(separateOn = false, rows))
    }

    @Test fun makeSeparateIsOfferedOnlyForALinkedHomeWidget() {
        val linked = LayoutEditRules.linkedWidgetIds(true, rows)
        assertTrue(LayoutEditRules.offersMakeSeparate(true, 101, onDesktop = true, inStack = false, linkedIds = linked))
        assertFalse("already its own", LayoutEditRules.offersMakeSeparate(true, 102, true, false, linked))
        assertFalse("custom widget", LayoutEditRules.offersMakeSeparate(true, -100, true, false, linked))
        assertFalse("in a stack", LayoutEditRules.offersMakeSeparate(true, 101, true, true, linked))
        assertFalse("in the dock", LayoutEditRules.offersMakeSeparate(true, 101, false, false, linked))
        assertFalse("same home screen", LayoutEditRules.offersMakeSeparate(false, 101, true, false, linked))
    }

    @Test fun aRowNeverEndsWithoutAnId() {
        assertEquals(SeparateStep.BOUND, LayoutEditRules.separateStep(newId = 205, bound = true))
        assertEquals(SeparateStep.ASK_TO_BIND, LayoutEditRules.separateStep(newId = 205, bound = false))
        assertEquals(SeparateStep.KEEP_LINKED, LayoutEditRules.separateStep(newId = -1, bound = false))
        assertEquals(SeparateStep.KEEP_LINKED, LayoutEditRules.separateStep(newId = 0, bound = true))
    }

    @Test fun undoRecordRoundTrips() {
        val u = SeparateUndo(1001, INNER, 101, 0, 205, 1_767_225_600_000)
        assertEquals(u, SeparateUndo.decode(u.encode()))
        assertNull(SeparateUndo.decode(null))
        assertNull(SeparateUndo.decode("v0|1|2|3|4|5|6"))
        assertNull(SeparateUndo.decode("v1|x|2|3|4|5|6"))
        assertNull(SeparateUndo.decode("v1|1|2"))
    }

    @Test fun undoAppliesOnlyWhileTheRowHasTheNewIdAndTheOldOneIsAlive() {
        val u = SeparateUndo(1001, INNER, 101, 0, 205, 0)
        assertTrue(LayoutEditRules.undoApplies(u, currentAppWidgetId = 205, otherScreenStillUsesOld = true))
        assertFalse("row changed since", LayoutEditRules.undoApplies(u, 206, true))
        assertFalse("old widget gone on the other screen", LayoutEditRules.undoApplies(u, 205, false))
    }

    // ---- Fold or unfold mid-drag ----

    @Test fun foldMidDragCancelsBeforeTheOtherLayoutBinds() {
        assertEquals(FoldDrag.CANCEL_BEFORE_REBIND, LayoutEditRules.foldDuringDrag(true, true, COVER, INNER))
        assertEquals(FoldDrag.CANCEL_BEFORE_REBIND, LayoutEditRules.foldDuringDrag(true, true, INNER, COVER))
    }

    @Test fun sameHomeScreenLeavesItToTheRebindAsBefore() {
        assertEquals(FoldDrag.LEFT_TO_REBIND, LayoutEditRules.foldDuringDrag(false, true, COVER, COVER))
    }

    @Test fun noDragOrNoLayoutChangeDoesNothing() {
        assertEquals(FoldDrag.NONE, LayoutEditRules.foldDuringDrag(true, false, COVER, INNER))
        assertEquals(FoldDrag.NONE, LayoutEditRules.foldDuringDrag(false, false, COVER, INNER))
        // A rotation on the same screen: the drag carries on
        assertEquals(FoldDrag.NONE, LayoutEditRules.foldDuringDrag(true, true, INNER, INNER))
    }
}
