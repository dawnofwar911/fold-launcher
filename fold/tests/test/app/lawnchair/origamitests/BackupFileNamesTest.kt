package app.lawnchair.origamitests

import app.lawnchair.backup.BackupFileNames
import java.util.Date
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backup file names: new backups end in .origamibackup, old .lawnchairbackup ones still restore. */
class BackupFileNamesTest {

    @Test fun newBackupsUseOrigamiExtension() {
        val name = BackupFileNames.generate(Date(0))
        assertTrue(name, name.startsWith("Origami_Backup "))
        assertTrue(name, name.endsWith(".origamibackup"))
        assertFalse(name, name.contains("lawnchair", ignoreCase = true))
    }

    @Test fun oldAndNewBackupsAreRestorable() {
        listOf(
            "Origami_Backup 30 Dec 2026, 08:30:00.origamibackup",
            "Lawnchair_Backup 1 Nov 2026, 10:00:00.lawnchairbackup",
            "Origami_Backup 12 Dec 2026, 21:15:00.lawnchairbackup",
            "OLD.LAWNCHAIRBACKUP",
            "backup.zip",
        ).forEach { assertTrue(it, BackupFileNames.isRestorable(it)) }
        listOf("notes.txt", "noextension", "layout.json").forEach {
            assertFalse(it, BackupFileNames.isRestorable(it))
        }
        println("tests: backup file names 8 cases")
    }
}
