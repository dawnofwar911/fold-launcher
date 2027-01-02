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
 * sub-pages open above their entry's page (About's above About, build 380's Search bar above Search), and the one Undo row picks the right undo.
 */
class SettingsOptionCRoutesTest {

    private fun resolve(id: String, anchor: String = "") = OrigamiLegacyPages.resolve(OrigamiPage(id, anchor))

    @Test fun oldLinksOpenWhereTheRowIsNow() {
        // (page id, row) -> where it opens now
        val routes = listOf(
            // System's backup rows: Backup & import
            Triple("system", "", OrigamiPage("backup", "")),
            Triple("system", "create_backup", OrigamiPage("backup", "create_backup")),
            Triple("system", "import_layout", OrigamiPage("backup", "import_layout")),
            Triple("system", "restore_nova", OrigamiPage("backup", "restore_nova")),
            Triple("system", "safety_backups", OrigamiPage("backup", "undo_import")),
            Triple("system/safety-backups", "", OrigamiPage("backup/older", "")),
            // System's support rows: About & troubleshooting
            Triple("system", "system/updates", OrigamiPage("about", "updates")),
            Triple("system", "setup_again", OrigamiPage("about", "setup_again")),
            Triple("system/updates", "", OrigamiPage("about/updates", "")),
            Triple("system/updates", "update_channel", OrigamiPage("about/updates", "update_channel")),
            Triple("system/advanced/developer", "", OrigamiPage("about/developer", "")),
            Triple("system/advanced/developer", "log_tags", OrigamiPage("about/developer", "log_tags")),
            Triple("system/advanced/developer", "share_logs", OrigamiPage("about", "share_logs")),
            Triple("system/advanced/developer/tools", "feed_status", OrigamiPage("about/developer/tools", "feed_status")),
            Triple("system/advanced/developer/tools", "reimport", OrigamiPage("backup", "import_layout")),
            // Advanced is gone: its rows went to Developer options and About
            Triple("system/advanced", "", OrigamiPage("about/developer", "gnc")),
            Triple("system/advanced", "gnc", OrigamiPage("about/developer", "gnc")),
            // Use GestureNavContract API left Look › Motion for Developer options (untested, 2 Jan 2027)
            Triple("look", "gnc", OrigamiPage("about/developer", "gnc")),
            Triple("system/advanced", "system/advanced/developer", OrigamiPage("about", "developer")),
            // current pages are left alone
            Triple("backup", "undo_import", OrigamiPage("backup", "undo_import")),
            Triple("about/updates", "check_updates", OrigamiPage("about/updates", "check_updates")),
            Triple("home/dock", "dock_icons", OrigamiPage("home/dock", "dock_icons")),
        )
        for ((id, anchor, page) in routes) assertEquals("$id#$anchor", page, resolve(id, anchor))
        assertNull(OrigamiLegacyPages.redirect("glance", ""))
        assertEquals(OrigamiPageId.BACKUP, OrigamiPageId.of("system"))
        assertEquals(OrigamiPageId.ABOUT_UPDATES, OrigamiPageId.of("system/updates"))
    }

    @Test fun pagesSitUnderTheirEntry() {
        // System is no longer an entry; Backup & import and About are top-level
        assertTrue(OrigamiPageId.entries.none { it.id.startsWith("system") })
        assertNull(OrigamiPageId.BACKUP.parent)
        assertNull(OrigamiPageId.ABOUT.parent)
        assertEquals(OrigamiPageId.ABOUT, OrigamiPageId.ABOUT_UPDATES.top)
        assertEquals(OrigamiPageId.ABOUT, OrigamiPageId.ABOUT_DEVELOPER_TOOLS.top)
        assertEquals(OrigamiPageId.BACKUP, OrigamiPageId.BACKUP_OLDER.top)
        // Settings opened at a sub-page puts it above its entry's page, so Back goes there
        // (page, entry) -> opens above the entry's page
        val deepLinks = listOf(
            Triple("about/updates", "about", true), // the update notification on the inner screen
            Triple("backup/older", "backup", true),
            Triple("search/dock-bar", "search", true), // build 380: the search bar's Customise
            Triple("glance/size", "glance", true),
            Triple(null, "apps", true), // a picker of its own goes above its entry's page
            // an entry's own page (maybe at a row) is opened as it is
            Triple("about", "about", false),
            Triple("search", "search", false),
            Triple("glance", "glance", false),
        )
        for ((page, entry, above) in deepLinks) assertEquals("$page under $entry", above, SettingsDeepLink.opensAboveTop(page, entry))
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
