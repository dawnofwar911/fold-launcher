package app.lawnchair.origamitests

import app.lawnchair.backup.RestoreLogic
import app.lawnchair.backup.RestoreLogic.BoundWidget
import app.lawnchair.backup.RestoreLogic.WidgetRow
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Restoring a backup (or importing a layout) without losing widgets, folders or per-screen
 * settings; the cases come from Alex's Fold8 Ultra logs of 30 Dec 2026 (bundle 5, build 244).
 */
class RestoreLogicTest {

    // ---- Grid migration: widget minimum sizes in sub-cells ----

    @Test fun fineGridMinSpansAreWholeCellsInAMigration() {
        // x24 fine grid on a 5 x 7 grid: Sleep as Android 16 x 24, Material You clock 38 x 57,
        // Samsung weather 35 x 20 sub-cells. The migration deleted all three (minSpan > grid).
        assertEquals(1, RestoreLogic.minSpanInCells(16, 24))
        assertEquals(1, RestoreLogic.minSpanInCells(24, 24))
        assertEquals(2, RestoreLogic.minSpanInCells(38, 24))
        assertEquals(3, RestoreLogic.minSpanInCells(57, 24))
        assertEquals(2, RestoreLogic.minSpanInCells(35, 24))
        // Without the fine grid nothing changes
        assertEquals(4, RestoreLogic.minSpanInCells(4, 1))
        assertEquals(-1, RestoreLogic.minSpanInCells(-1, 24)) // not resizable: keep "use span"
        assertEquals(3, RestoreLogic.minSpanInCells(3, 0))
    }

    @Test fun aWidgetLargerThanTheGridIsShrunkNotDeleted() {
        assertEquals(5, RestoreLogic.minSpanThatFits(16, 5))
        assertEquals(7, RestoreLogic.minSpanThatFits(57, 7))
        assertEquals(2, RestoreLogic.minSpanThatFits(2, 5))
        assertEquals(1, RestoreLogic.minSpanThatFits(0, 5))
    }

    // ---- Restore: grid preferences ----

    @Test fun backupsOwnGridPrefsWinOverTheGridState() {
        // The Fold's grid state says 6 dock icons (two-panel database count) while the dock
        // setting is 5: restoring wrote 6 and renamed launcher_7_5_5.db to launcher_7_5_6.db.
        val add = RestoreLogic.gridPrefsToAdd(
            dbFile = "launcher_7_5_5.db",
            gridSize = "5,7",
            hotseatCount = 6,
            keysInBackup = setOf(RestoreLogic.HOTSEAT_COLUMNS_PREF, RestoreLogic.WORKSPACE_ROWS_PREF, RestoreLogic.WORKSPACE_COLUMNS_PREF),
        )
        assertTrue(add.toString(), add.isEmpty())
    }

    @Test fun missingGridPrefsComeFromTheDatabaseName() {
        val add = RestoreLogic.gridPrefsToAdd("launcher_7_5_5.db", "5,7", 6, emptySet())
        assertEquals(mapOf("pref_workspaceRows" to 7, "pref_workspaceColumns" to 5, "pref_hotseatColumns" to 5), add)
        val some = RestoreLogic.gridPrefsToAdd("launcher_7_5_5.db", "5,7", 6, setOf("pref_workspaceRows"))
        assertEquals(mapOf("pref_workspaceColumns" to 5, "pref_hotseatColumns" to 5), some)
    }

    @Test fun withoutADatabaseNameTheGridStateIsUsed() {
        val add = RestoreLogic.gridPrefsToAdd(null, "4,6", 4, emptySet())
        assertEquals(mapOf("pref_workspaceColumns" to 4, "pref_workspaceRows" to 6, "pref_hotseatColumns" to 4), add)
        assertTrue(RestoreLogic.gridPrefsToAdd("launcher.db", "bad", 4, emptySet()).isEmpty())
        assertNull(RestoreLogic.gridOfDbFile("launcher_4_by_4.db"))
        assertEquals(Triple(7, 5, 6), RestoreLogic.gridOfDbFile("launcher_7_5_6.db"))
    }

    // ---- Restore: widget ids ----

    @Test fun widgetsStillBoundKeepTheirIdAndSettings() {
        // Before the restore the launcher still had 99, 101, 103, 106 (Box Box x2, FotMob,
        // Photos); 98 (Sleep) was gone. Those four kept their ids; 98 is bound again.
        val rows = listOf(
            WidgetRow(10, 98, "com.urbandroid.sleep/com.urbandroid.sleep.appwidget.AlarmWidget", 0),
            WidgetRow(11, 106, "com.google.android.apps.photos/com.google.android.apps.photos.widget.people.WidgetProviderPeoplePets", 0),
            WidgetRow(64, 99, "club.boxbox.android/club.boxbox.android.widgets.ui.countdown.CountdownWidgetReceiver", 0),
            WidgetRow(65, 101, "club.boxbox.android/.widgets.ui.schedule.ScheduleWidgetReceiver", 0),
            WidgetRow(66, 103, "com.mobilefootie.wc2010/no.norsebit.fotmobwidget.FotMobWidget", 0),
        )
        val bound = mapOf(
            99 to BoundWidget("club.boxbox.android/club.boxbox.android.widgets.ui.countdown.CountdownWidgetReceiver", 0),
            101 to BoundWidget("club.boxbox.android/club.boxbox.android.widgets.ui.schedule.ScheduleWidgetReceiver", 0),
            103 to BoundWidget("com.mobilefootie.wc2010/no.norsebit.fotmobwidget.FotMobWidget", 0),
            106 to BoundWidget("com.google.android.apps.photos/com.google.android.apps.photos.widget.people.WidgetProviderPeoplePets", 0),
        )
        assertEquals(setOf(11, 64, 65, 66), RestoreLogic.rowsKeepingTheirWidgetId(rows, bound))
    }

    @Test fun aReusedIdShowingAnotherWidgetIsNotKept() {
        val rows = listOf(
            WidgetRow(1, 50, "a.b/.Clock", 0),
            WidgetRow(2, 51, "a.b/.Clock", 0),
            WidgetRow(3, 51, "a.b/.Clock", 0), // same id twice: only the first row keeps it
            WidgetRow(4, 52, "a.b/.Clock", 10),
        )
        val bound = mapOf(
            50 to BoundWidget("x.y/.Weather", 0),
            51 to BoundWidget("a.b/a.b.Clock", 0),
            52 to BoundWidget("a.b/.Clock", 0), // other profile
        )
        assertEquals(setOf(2), RestoreLogic.rowsKeepingTheirWidgetId(rows, bound))
        assertTrue(RestoreLogic.sameComponent("a.b/.C", "a.b/a.b.C"))
        assertFalse(RestoreLogic.sameComponent("a.b/.C", "a.c/a.b.C"))
    }

    // ---- Restore: work profile ----

    @Test fun anInAppRestoreKeepsAWorkProfileThatIsStillOnThePhone() {
        // The Work folder's 13 apps were in profile 10, which is still on the phone
        assertEquals(10L, RestoreLogic.localProfileFor(10, listOf(0L, 10L)))
        assertNull(RestoreLogic.localProfileFor(11, listOf(0L, 10L)))
    }

    // ---- Restore: per-screen settings in the DataStore file ----

    private fun varint(out: ByteArrayOutputStream, v: Int) {
        var x = v
        while (x >= 0x80) {
            out.write((x and 0x7f) or 0x80)
            x = x ushr 7
        }
        out.write(x)
    }

    private fun bytesField(out: ByteArrayOutputStream, field: Int, body: ByteArray) {
        varint(out, (field shl 3) or 2)
        varint(out, body.size)
        out.write(body)
    }

    /** A PreferenceMap entry: key (field 1) -> Value { integer (field 3) }. */
    private fun entry(key: String, int: Int): ByteArray {
        val value = ByteArrayOutputStream().apply { varint(this, (3 shl 3) or 0); varint(this, int) }.toByteArray()
        val e = ByteArrayOutputStream()
        bytesField(e, 1, key.toByteArray())
        bytesField(e, 2, value)
        val top = ByteArrayOutputStream()
        bytesField(top, 1, e.toByteArray())
        return top.toByteArray()
    }

    @Test fun innerScreenEntriesAreCopiedFromTheDataStoreFile() {
        val file = entry("folder_columns", 4) + entry("folder_columns__inner", 5) +
            entry("a".repeat(200) + "__inner", 300) + entry("drawer_columns", 5)
        assertEquals(
            listOf("folder_columns", "folder_columns__inner", "a".repeat(200) + "__inner", "drawer_columns"),
            RestoreLogic.pbKeys(file),
        )
        val inner = RestoreLogic.pbEntries(file) { it.endsWith("__inner") }
        assertEquals(listOf("folder_columns__inner", "a".repeat(200) + "__inner"), RestoreLogic.pbKeys(inner))
        // Appended to a backup's file, the result is still a valid preferences file
        val merged = entry("folder_columns", 3) + inner
        assertEquals(listOf("folder_columns", "folder_columns__inner", "a".repeat(200) + "__inner"), RestoreLogic.pbKeys(merged))
        assertTrue(RestoreLogic.pbKeys(ByteArray(0)).isEmpty())
    }

    @Test fun perScreenSettingsAreKeptOnlyWhenTheBackupHasNone() {
        assertTrue(RestoreLogic.keepCurrentPerScreen(listOf("folder_columns", "pref_foldPerScreenSettings"), currentPerScreenOn = true))
        assertFalse(RestoreLogic.keepCurrentPerScreen(listOf("folder_columns", "folder_columns__inner"), currentPerScreenOn = true))
        assertFalse(RestoreLogic.keepCurrentPerScreen(listOf("folder_columns"), currentPerScreenOn = false))
    }

    // ---- Safety backups ----

    @Test fun theNewestThreeSafetyBackupsAreKept() {
        val names = listOf(
            "Origami_Safety_20261230-142000.origamibackup",
            "Origami_Safety_20261229-090000.origamibackup",
            "Origami_Safety_20261230-150000.origamibackup",
            "Origami_Safety_20261228-120000.origamibackup",
            "other.txt",
        )
        assertEquals(listOf("Origami_Safety_20261228-120000.origamibackup"), RestoreLogic.safetyBackupsToDelete(names))
        assertTrue(RestoreLogic.safetyBackupsToDelete(names.take(2)).isEmpty())
    }

    @Test fun reservedWidgetIdsExpire() {
        val now = 1_767_100_000_000L
        val encoded = RestoreLogic.encodeReserved(listOf(103, 99, 99, 101), now)
        assertEquals(setOf(99, 101, 103), RestoreLogic.decodeReserved(encoded, now + 1000))
        assertTrue(RestoreLogic.decodeReserved(encoded, now + RestoreLogic.RESERVE_MS + 1).isEmpty())
        assertTrue(RestoreLogic.decodeReserved("garbage", now).isEmpty())
        assertTrue(RestoreLogic.decodeReserved(null, now).isEmpty())
        println("tests: restore logic (widgets, grid, profiles, per-screen, safety backups)")
    }
}
