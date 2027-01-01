/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.origamitests

import app.lawnchair.backup.ui.UndoChoice
import app.lawnchair.ui.preferences.destinations.OrigamiLegacyPages
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.navigation.OrigamiPage
import app.lawnchair.ui.preferences.navigation.SettingsDeepLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings Option C (Alex, 1 Jan 2027): System split into Backup & import and About &
 * troubleshooting. Links made before the move (old page ids and rows) open where the row is now,
 * About's pages open above About, and the one Undo row picks the right undo.
 */
class SettingsOptionCRoutesTest {

    private fun resolve(id: String, anchor: String = "") = OrigamiLegacyPages.resolve(OrigamiPage(id, anchor))

    @Test fun systemIsNoLongerAnEntry() {
        assertTrue(OrigamiPageId.entries.none { it.id.startsWith("system") })
        assertNull(OrigamiPageId.BACKUP.parent)
        assertNull(OrigamiPageId.ABOUT.parent)
    }

    @Test fun backupRowsOpenBackupAndImport() {
        assertEquals(OrigamiPage("backup", ""), resolve("system"))
        assertEquals(OrigamiPage("backup", "create_backup"), resolve("system", "create_backup"))
        assertEquals(OrigamiPage("backup", "import_layout"), resolve("system", "import_layout"))
        assertEquals(OrigamiPage("backup", "restore_nova"), resolve("system", "restore_nova"))
        assertEquals(OrigamiPage("backup", "undo_import"), resolve("system", "safety_backups"))
        assertEquals(OrigamiPage("backup/older", ""), resolve("system/safety-backups"))
        assertEquals(OrigamiPageId.BACKUP, OrigamiPageId.of("system"))
    }

    @Test fun supportRowsOpenAbout() {
        assertEquals(OrigamiPage("about", "updates"), resolve("system", "system/updates"))
        assertEquals(OrigamiPage("about", "setup_again"), resolve("system", "setup_again"))
        assertEquals(OrigamiPage("about/updates", ""), resolve("system/updates"))
        assertEquals(OrigamiPage("about/updates", "update_channel"), resolve("system/updates", "update_channel"))
        assertEquals(OrigamiPage("about/developer", ""), resolve("system/advanced/developer"))
        assertEquals(OrigamiPage("about/developer", "log_tags"), resolve("system/advanced/developer", "log_tags"))
        assertEquals(OrigamiPage("about", "share_logs"), resolve("system/advanced/developer", "share_logs"))
        assertEquals(OrigamiPage("about/developer/tools", "feed_status"), resolve("system/advanced/developer/tools", "feed_status"))
        assertEquals(OrigamiPage("backup", "import_layout"), resolve("system/advanced/developer/tools", "reimport"))
        assertEquals(OrigamiPageId.ABOUT_UPDATES, OrigamiPageId.of("system/updates"))
    }

    @Test fun advancedIsGone() {
        assertEquals(OrigamiPage("look", "gnc"), resolve("system/advanced"))
        assertEquals(OrigamiPage("look", "gnc"), resolve("system/advanced", "gnc"))
        assertEquals(OrigamiPage("about", "developer"), resolve("system/advanced", "system/advanced/developer"))
    }

    @Test fun currentPagesAreLeftAlone() {
        assertEquals(OrigamiPage("backup", "undo_import"), resolve("backup", "undo_import"))
        assertEquals(OrigamiPage("about/updates", "check_updates"), resolve("about/updates", "check_updates"))
        assertEquals(OrigamiPage("home/dock", "dock_icons"), resolve("home/dock", "dock_icons"))
        assertNull(OrigamiLegacyPages.redirect("glance", ""))
    }

    @Test fun aboutsPagesSitUnderAbout() {
        assertEquals(OrigamiPageId.ABOUT, OrigamiPageId.ABOUT_UPDATES.top)
        assertEquals(OrigamiPageId.ABOUT, OrigamiPageId.ABOUT_DEVELOPER_TOOLS.top)
        assertEquals(OrigamiPageId.BACKUP, OrigamiPageId.BACKUP_OLDER.top)
        // The update notification on the inner screen: Updates opens above About, so Back goes there
        assertTrue(SettingsDeepLink.opensAboveTop("about/updates", "about"))
        assertFalse(SettingsDeepLink.opensAboveTop("about", "about"))
        assertTrue(SettingsDeepLink.opensAboveTop("backup/older", "backup"))
    }

    @Test fun oneUndoRowPicksTheNewest() {
        assertEquals(UndoChoice.NOTHING, UndoChoice.of(null, null))
        assertEquals(UndoChoice.SAFETY_BACKUP, UndoChoice.of(1_000L, null))
        assertEquals(UndoChoice.LAYOUT_SNAPSHOT, UndoChoice.of(null, 1_000L))
        // An import writes both within moments: the full safety backup wins
        assertEquals(UndoChoice.SAFETY_BACKUP, UndoChoice.of(1_000_000L, 1_002_000L))
        // The import's safety backup failed (the newest one is older): the layout snapshot
        assertEquals(UndoChoice.LAYOUT_SNAPSHOT, UndoChoice.of(1_000_000L, 1_000_000L + UndoChoice.SAME_IMPORT_MS + 1))
    }
}
