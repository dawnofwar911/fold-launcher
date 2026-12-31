package app.lawnchair.origamitests

import app.lawnchair.widgetpicker.IconParams
import app.lawnchair.widgetpicker.PickerListState
import app.lawnchair.widgetpicker.PickerOpenTimeline
import app.lawnchair.widgetpicker.PreviewQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 292 (Alex, 30 Dec): "opening the widgets page seems extra laggy", and after a fold the
 * picker said "Widgets and shortcuts aren't available" while the widget list was still loading.
 */
class WidgetPickerLoadTest {

    // --- the icon database is only wiped for a new icon size or dpi ---

    @Test fun aGridChangeThatKeepsTheIconSizeKeepsTheIconDatabase() {
        // 23:16 log: "numSearchContainerColumns 5 -> 4" wiped it and every app's icon was drawn again
        val before = IconParams(dpi = 480, sizePx = 154)
        assertFalse(IconParams.needsIconDbReset(before, IconParams(480, 154)))
    }

    @Test fun aNewIconSizeOrDpiWipesIt() {
        val before = IconParams(480, 154)
        assertTrue(IconParams.needsIconDbReset(before, IconParams(480, 168)))
        assertTrue(IconParams.needsIconDbReset(before, IconParams(560, 154)))
        assertTrue(IconParams.needsIconDbReset(null, IconParams(480, 154)))
    }

    // --- loading, not "none available", until the widget list has arrived ---

    @Test fun anEmptyListBeforeTheWidgetsArriveIsLoading() {
        assertEquals(PickerListState.LOADING, PickerListState.of(widgetsBound = false, hasEntries = false))
    }

    @Test fun anEmptyListAfterTheyArrivedIsEmpty() {
        assertEquals(PickerListState.EMPTY, PickerListState.of(widgetsBound = true, hasEntries = false))
    }

    @Test fun entriesAreAlwaysTheList() {
        assertEquals(PickerListState.LIST, PickerListState.of(widgetsBound = true, hasEntries = true))
        assertEquals(PickerListState.LIST, PickerListState.of(widgetsBound = false, hasEntries = true))
    }

    // --- previews wait for the sheet to be up, then go in a few per frame ---

    @Test fun previewsRunAtOnceWhenNotHeld() {
        val q = PreviewQueue(perFrame = 2)
        var ran = 0
        assertTrue(q.submit { ran++ })
        assertEquals(1, ran)
        assertEquals(0, q.deferredTotal)
    }

    @Test fun previewsWaitWhileTheSheetOpensThenGoTwoPerFrame() {
        val q = PreviewQueue(perFrame = 2)
        val order = mutableListOf<Int>()
        q.hold()
        for (i in 1..5) assertFalse(q.submit { order += i })
        assertTrue(order.isEmpty())
        assertEquals(5, q.deferredTotal)
        q.release()
        assertTrue(q.drainFrame())
        assertEquals(listOf(1, 2), order)
        assertTrue(q.drainFrame())
        assertFalse(q.drainFrame())
        assertEquals(listOf(1, 2, 3, 4, 5), order)
        // after the open, new previews go straight in again
        q.submit { order += 6 }
        assertEquals(6, order.last())
    }

    @Test fun aRecycledCellsHeldPreviewNeverRuns() {
        val q = PreviewQueue()
        var ran = false
        val task = Runnable { ran = true }
        q.hold()
        q.submit(task)
        q.cancel(task)
        q.release()
        assertFalse(q.drainFrame())
        assertFalse(ran)
    }

    @Test fun closingDropsWhatIsHeldAndStopsHolding() {
        val q = PreviewQueue()
        var ran = false
        q.hold()
        q.submit { ran = true }
        q.clear()
        assertFalse(q.holding)
        assertFalse(q.drainFrame())
        assertFalse(ran)
    }

    // --- the FoldWidget open line ---

    @Test fun theOpenLineGivesEachTime() {
        val t = PickerOpenTimeline(startMs = 1_000)
        t.onFirstFrame(1_024)
        t.onFirstFrame(1_040) // only the first counts
        t.onList(1_030, PickerListState.LIST)
        repeat(3) { t.onPreviewRequested() }
        t.onPreviewShown(1_500)
        t.onPreviewShown(1_510)
        t.onPreviewShown(1_520)
        val line = t.line(frames = "40 frames", deferred = 3, from = "the model (60 entries)")
        assertTrue(line, line.startsWith("picker open: first frame 24 ms, list ready 30 ms, previews 3/3 in 520 ms"))
        assertTrue(line, line.contains("3 held until the sheet was up"))
        assertTrue(line, line.contains("frames: 40 frames"))
    }

    @Test fun aPickerStillLoadingSaysSo() {
        val t = PickerOpenTimeline(startMs = 0)
        t.onList(10, PickerListState.LOADING)
        val line = t.line("-", 0, "nowhere yet")
        assertTrue(line, line.contains("list ready not yet (loading)"))
        // the list arriving later sets the time
        t.onList(4_000, PickerListState.LIST)
        assertTrue(t.line("-", 0, "x").contains("list ready 4000 ms"))
    }
}
