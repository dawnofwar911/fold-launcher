package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.destinations.OrigamiRowCondition
import app.lawnchair.ui.preferences.destinations.OrigamiSettingsIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings search (`OrigamiSettingsIndex.visible`): a row hidden while it doesn't apply (DESIGN.md
 * 4.7, drift D12) isn't offered either and comes back when it applies; a row blocked by something
 * off its own page stays visible with a grey reason, so it is always found; hidden Developer
 * options aren't searched at all, nor fold options on a device that doesn't fold.
 */
class OrigamiSettingsIndexTest {

    /** Every condition holds except [off] (none when null). */
    private fun shown(off: OrigamiRowCondition?) =
        OrigamiSettingsIndex.visible(OrigamiSettingsIndex.all, OrigamiRowCondition.entries.associateWith { it != off })

    private class Row(val off: OrigamiRowCondition?, val page: OrigamiPageId, val anchor: String, val found: Boolean)

    @Test fun searchFindsOnlyRowsThatApply() {
        val rows = listOf(
            // hidden on their own page while they don't apply
            Row(OrigamiRowCondition.DOCK_HIDE_KEYBOARD, OrigamiPageId.DOCK, "dock_keyboard_mode", false),
            Row(null, OrigamiPageId.DOCK, "dock_keyboard_mode", true),
            Row(OrigamiRowCondition.HOME_UNLOCKED, OrigamiPageId.HOME, "add_to_home", false),
            Row(null, OrigamiPageId.HOME, "add_to_home", true),
            // blocked by something off their page: grey reason and a fix, so found
            Row(OrigamiRowCondition.FEED_ON, OrigamiPageId.GLANCE, "feed", true),
            // a device that doesn't fold (FoldDevice, Alex 2 Jan 2027): every fold option is left
            // out, and Origami Dock's page and rows on a phone-sized screen; the rest is found
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.ABOUT_DEVELOPER, "force_profile", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.APPS, "fold_aware", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.APPS, "compact_cover", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.HOME_DOCK, "dock_style", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.GLANCE_SIZE, "glance_width", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.LOOK, "unfold_animation", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.LOOK_UNFOLD, "", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.ABOUT_DEVELOPER, "slow_unfold", false),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.ABOUT_DEVELOPER, "act_not_foldable", true),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.LOOK, "fold_animations", true),
            Row(OrigamiRowCondition.FOLDABLE, OrigamiPageId.HOME, "home_icon_size", true),
            Row(OrigamiRowCondition.HARDWARE_FOLDS, OrigamiPageId.ABOUT_DEVELOPER, "act_not_foldable", false),
            Row(OrigamiRowCondition.INNER_SCREEN, OrigamiPageId.DOCK, "", false),
            Row(OrigamiRowCondition.INNER_SCREEN, OrigamiPageId.DOCK, "dock_trigger", false),
            Row(OrigamiRowCondition.INNER_SCREEN, OrigamiPageId.DOCK_PINNED, "", false),
            Row(null, OrigamiPageId.DOCK, "dock_trigger", true),
            // Developer options hidden: the rest of About is still found (Share debug logs stays there)
            Row(OrigamiRowCondition.DEVELOPER, OrigamiPageId.ABOUT, "share_logs", true),
            // Developer options shown: its entry, its page and its rows are found
            Row(null, OrigamiPageId.ABOUT_DEVELOPER, "log_tags", true),
            Row(null, OrigamiPageId.ABOUT, "developer", true),
            Row(null, OrigamiPageId.ABOUT_DEVELOPER, "", true),
        )
        for (r in rows) {
            assertEquals("${r.page}/${r.anchor} with ${r.off ?: "nothing"} off", r.found, shown(r.off).any { it.page == r.page && it.anchor == r.anchor })
        }
        // Developer options hidden: nothing on its pages, no row shown only with it
        val hidden = shown(OrigamiRowCondition.DEVELOPER)
        assertTrue(hidden.none { it.page in setOf(OrigamiPageId.ABOUT_DEVELOPER, OrigamiPageId.ABOUT_DEVELOPER_TOOLS) })
        assertTrue(hidden.none { it.shownWhen == OrigamiRowCondition.DEVELOPER })
    }
}
