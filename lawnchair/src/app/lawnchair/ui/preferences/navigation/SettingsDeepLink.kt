package app.lawnchair.ui.preferences.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.destinations.origamiEntryOf
import app.lawnchair.ui.preferences.destinations.origamiPageForOldRoute
import app.lawnchair.ui.preferences.destinations.rootRoute

/**
 * Origami (build 380, inner screen): Settings opened at a page from outside (the search bar's
 * Customise, Glance size, a Glance or feed link) shows that page on the right with its own entry
 * selected in the list on the left, and a sub-page opens on top of its entry's page, so Back goes
 * to that page first, as it does when you tap your way in. The list also follows the page on the
 * right as you go Back or follow a link to another entry's page.
 */
object SettingsDeepLink {

    /** The list entry's page [route] belongs to (About for About & troubleshooting's pages), or null if none. */
    fun topRouteOf(route: PreferenceRoute?): PreferenceRootRoute? = when (route) {
        null, is Root, is Dummy -> null
        is About, is AboutLicenses -> About
        // Option C: About & troubleshooting's pages (Updates, Developer options) keep About lit
        else -> if (underAbout(route)) About else origamiEntryOf(route)?.rootRoute
    }

    private fun underAbout(route: PreferenceRoute): Boolean =
        origamiPageForOldRoute(route)?.let { OrigamiPageId.of(it.id).top == OrigamiPageId.ABOUT } ?: false

    /** The same for a page on the navigation back stack (null: keep the list as it is). */
    fun topRouteOf(entry: NavBackStackEntry): PreferenceRootRoute? {
        val d = entry.destination
        val route: PreferenceRoute = when {
            d.hasRoute(OrigamiPage::class) -> entry.toRoute<OrigamiPage>()
            d.hasRoute(Search::class) -> Search()
            d.hasRoute(About::class) -> About
            d.hasRoute(AboutLicenses::class) -> AboutLicenses
            d.hasRoute(General::class) -> General
            d.hasRoute(HomeScreen::class) -> HomeScreen
            d.hasRoute(Dock::class) -> Dock
            d.hasRoute(AppDrawer::class) -> AppDrawer
            d.hasRoute(Folders::class) -> Folders
            d.hasRoute(GlassBlur::class) -> GlassBlur
            d.hasRoute(Quickstep::class) -> Quickstep
            d.hasRoute(BackupAndRestore::class) -> BackupAndRestore
            d.hasRoute(Gestures::class) -> Gestures
            d.hasRoute(Smartspace::class) -> Smartspace
            d.hasRoute(ExperimentalFeatures::class) -> ExperimentalFeatures
            d.hasRoute(Predictions::class) -> Predictions
            d.hasRoute(DismissedPredictionApps::class) -> DismissedPredictionApps
            d.hasRoute(DebugMenu::class) -> DebugMenu
            d.hasRoute(GeneralIconPack::class) -> GeneralIconPack
            d.hasRoute(GeneralThemedIcons::class) -> GeneralThemedIcons
            d.hasRoute(GeneralAdvancedIcons::class) -> GeneralAdvancedIcons
            d.hasRoute(HomeScreenGrid::class) -> HomeScreenGrid
            d.hasRoute(HomeScreenPopupEditor::class) -> HomeScreenPopupEditor
            d.hasRoute(DockSearchProvider::class) -> DockSearchProvider
            d.hasRoute(AppDrawerHiddenApps::class) -> AppDrawerHiddenApps
            d.hasRoute(AppDrawerFolder::class) -> AppDrawerFolder
            d.hasRoute(SmartspaceWidget::class) -> SmartspaceWidget
            d.hasRoute(GesturesPickApp::class) -> GesturesPickApp
            d.hasRoute(CreateBackup::class) -> CreateBackup
            else -> return null
        }
        return topRouteOf(route)
    }

    /**
     * Whether [route], opened from outside, goes on top of its entry's page [top] (a sub-page or a
     * picker) rather than being that page itself (an entry's page, maybe at a row).
     */
    fun opensAboveTop(route: PreferenceRoute, top: PreferenceRootRoute): Boolean {
        if (route == top) return false
        val pageId = origamiPageForOldRoute(route)?.id
        // About (a route of its own) is the About & troubleshooting page
        val topId = (top as? OrigamiPage)?.id ?: origamiPageForOldRoute(top)?.id
        return opensAboveTop(pageId, topId)
    }

    /** Pure rule: a page opened by id [pageId] (null: a page of its own) under the entry page [topId]. */
    fun opensAboveTop(pageId: String?, topId: String?): Boolean = pageId == null || pageId != topId
}
