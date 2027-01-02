package app.lawnchair.origamitests

import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.ScreenScope.Screen
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.ScreenPairs
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingScopes.Scope
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami settings B+: one scope registry (SettingScopes). Every key the preference managers
 * declare has exactly one scope, named in the registry, so a new setting can't pass the build
 * without one; and every key keeps the scope it had before B+ (docs/PER_SCREEN_SETTINGS.md).
 */
class SettingScopeRegistryTest {

    private fun source(path: String): String {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val f = File(dir, path)
            if (f.isFile) return f.readText()
            dir = dir.parentFile
        }
        error("source not found: $path")
    }

    private val pm by lazy { source("lawnchair/src/app/lawnchair/preferences/PreferenceManager.kt") }
    private val pm2 by lazy { source("lawnchair/src/app/lawnchair/preferences2/PreferenceManager2.kt") }
    private val folderStyle by lazy { source("lawnchair/src/app/lawnchair/folderstyle/FoldFolderStyle.kt") }

    /** Every literal key: PreferenceManager's XxxPref("key"), PreferenceManager2's xxxPreferencesKey("key"), Folder style's ALL_KEYS. */
    private val declaredKeys: Set<String> by lazy {
        val out = LinkedHashSet<String>()
        Regex("""Pref(?:<[^(]*?>)?\(\s*"([^"]+)"""").findAll(pm).forEach { out += it.groupValues[1] }
        Regex("""PreferencesKey\(\s*(?:name\s*=\s*)?"([^"]+)"\s*\)""").findAll(pm2).forEach { out += it.groupValues[1] }
        val consts = Regex("""const val (KEY_\w+) = "(\w+)"""").findAll(folderStyle).associate { it.groupValues[1] to it.groupValues[2] }
        val all = Regex("""val ALL_KEYS: List<String> = listOf\((.*?)\)""", RegexOption.DOT_MATCHES_ALL).find(folderStyle)!!.groupValues[1]
        Regex("""KEY_\w+""").findAll(all).forEach { out += consts.getValue(it.value) }
        // Keys built at run time ("$cmp:${gesture}") belong to a family rule, not the lists
        out.filterNotTo(LinkedHashSet()) { '$' in it }
    }

    @Test fun scrapesTheRealSources() {
        assertTrue("found ${declaredKeys.size} keys", declaredKeys.size > 250)
        for (k in listOf("home_icon_size_factor", "drawer_columns", "panel_width", "pref_origamiDockSplitCover")) {
            assertTrue(k, k in declaredKeys)
        }
    }

    @Test fun everySettingHasExactlyOneScope() {
        val missing = declaredKeys.filter { SettingScopes.declarations(it).isEmpty() }
        val twice = declaredKeys.filter { SettingScopes.declarations(it).size > 1 }
        assertEquals("settings with no scope: add each to SettingScopes (SHARED, PER_SCREEN, INNER_ONLY or COVER_ONLY)", emptyList<String>(), missing)
        assertEquals("settings in two scope lists", emptyList<String>(), twice)
    }

    @Test fun noKeyInTwoLists() {
        val lists = listOf(SettingScopes.SHARED, SettingScopes.PER_SCREEN, SettingScopes.INNER_ONLY, SettingScopes.COVER_ONLY)
        val all = lists.flatten()
        assertEquals(all.groupBy { it }.filter { it.value.size > 1 }.keys, emptySet<String>())
    }

    @Test fun aPerScreenSettingIsNeverAlsoInASharedFamily() {
        val clash = SettingScopes.PER_SCREEN.filter {
            SettingScopes.inSharedFamily(it) || ':' in it || '/' in it || SettingScopes.screenOnlyOf(it) != null
        }
        assertEquals(emptyList<String>(), clash)
        for (k in SettingScopes.PER_SCREEN) assertEquals(k, Scope.PER_SCREEN, SettingScopes.scopeOf(k))
        for (k in SettingScopes.SHARED) assertEquals(k, Scope.SHARED, SettingScopes.scopeOf(k))
        for (k in SettingScopes.INNER_ONLY) assertEquals(k, Scope.INNER_ONLY, SettingScopes.scopeOf(k))
        for (k in SettingScopes.COVER_ONLY) assertEquals(k, Scope.COVER_ONLY, SettingScopes.scopeOf(k))
    }

    /** The rule before B+ (ScreenScope.isPerScreen at build 331): everything not shared by name, screen-only, an id or a family. */
    private fun legacyIsPerScreen(key: String): Boolean {
        if (key.isEmpty() || key.endsWith("__inner")) return false
        if (key in SettingScopes.SHARED || ScreenOnly.isScreenOnly(key) || ':' in key || '/' in key) return false
        val lower = key.lowercase()
        val prefixes = listOf(
            "pref_searchresult", "enable_smartspace_", "smartspace_house_", "smartspace_football_", "smartspace_octopus_",
            "smartspace_weather_warning", "smartspace_leave_by", "smartspace_alarm_app", "feed_", "fold_feed",
        )
        val parts = listOf(
            "token", "api_key", "apikey", "secret", "password", "home_assistant", "homeassistant",
            "backup", "debug", "migrat", "notification_access", "onboarding",
        )
        return prefixes.none { lower.startsWith(it) } && parts.none { lower.contains(it) }
    }

    @Test fun everyKeyKeepsTheScopeItHadBeforeBPlus() {
        val changed = declaredKeys.filter { SettingScopes.isPerScreen(it) != legacyIsPerScreen(it) }
        assertEquals(emptyList<String>(), changed)
        // Run-time keys keep their families
        for (k in listOf("com.foo/.Bar:SWIPE_UP", "smartspace_football_teams", "smartspace_octopus_account", "feed_x", "pref_debugSomething")) {
            assertEquals(k, legacyIsPerScreen(k), SettingScopes.isPerScreen(k))
            assertFalse(k, SettingScopes.isPerScreen(k))
        }
    }

    /**
     * The scope of each setting, asserted here and nowhere else: registry scope, the one screen a
     * screen-only setting applies to (`ScreenOnly` reads the registry), and the key each screen
     * reads (`ScreenScope.keyFor`). A scope change edits one row.
     */
    @Test fun everyKeyHasItsScope() {
        val scopes = linkedMapOf(
            "pref_origamiDockSplitCover" to Scope.INNER_ONLY,
            "pref_origamiDockShellSplit" to Scope.INNER_ONLY,
            "pref_origamiDockSomethingNew" to Scope.INNER_ONLY,
            "fold_drawer_compact_cover" to Scope.COVER_ONLY,
            "home_icon_size_factor__inner" to Scope.SHARED,
            "home_icon_size_factor" to Scope.PER_SCREEN,
            "pref_foldPerScreenSettings" to Scope.SHARED,
            "fold_settings_bplus_migrated" to Scope.SHARED,
            // Dock width and Search bar position: split, but the inner screen doesn't use them (FoldRecreate, 31 Dec)
            "fold_dock_width_factor" to Scope.PER_SCREEN,
            "dock_search_above_dock" to Scope.PER_SCREEN,
            // drawer columns / dock columns: the cover's key of a pair is shared, like pref_hotseatColumns (P2)
            "drawer_columns" to Scope.SHARED,
            "drawer_columns_unfolded" to Scope.SHARED,
            "pref_hotseatColumns" to Scope.SHARED,
            "pref_hotseatColumnsUnfolded" to Scope.SHARED,
            ScreenPairs.DOCK_SAME to Scope.SHARED,
            ScreenPairs.DRAWER_SAME to Scope.SHARED,
        )
        for ((k, scope) in scopes) assertEquals(k, scope, SettingScopes.scopeOf(k))
        for (k in ScreenOnly.NOW_SHARED) assertEquals(k, Scope.SHARED, SettingScopes.scopeOf(k))
        for (k in SettingScopes.NO_EFFECT_ON_INNER) assertEquals(k, Scope.PER_SCREEN, SettingScopes.scopeOf(k))
        assertEquals(setOf("fold_dock_width_factor", "dock_search_above_dock"), SettingScopes.NO_EFFECT_ON_INNER)
        // Search bar width does apply on two panels (DeviceProfile.isFoldQsbWidthApplied)
        assertFalse("fold_dock_search_width_factor" in SettingScopes.NO_EFFECT_ON_INNER)
        assertEquals(ScreenPairs.DOCK, ScreenPairs.of("pref_hotseatColumnsUnfolded"))
        assertEquals(ScreenPairs.DRAWER, ScreenPairs.of("drawer_columns"))
        assertNull(ScreenPairs.of("home_icon_size_factor"))

        // ScreenOnly reads the registry
        assertTrue(ScreenOnly.INNER === SettingScopes.INNER_ONLY)
        assertTrue(ScreenOnly.COVER === SettingScopes.COVER_ONLY)
        // The one screen a screen-only setting applies to (null: both screens)
        val dockStyleOptions = listOf(
            HomeDockStyle.KEY, "pref_foldHomeDockInlineSearch", "pref_foldHomeDockRestOneRow", "pref_foldHomeDockTrayApps",
            "pref_foldHomeDockTrayRecents", "pref_foldHomeDockTrayFolders", "pref_foldHomeDockSplitRecents",
        )
        val screens = linkedMapOf<String, Screen?>(
            "pref_foldUnfoldAnimation" to Screen.INNER,
            "pref_foldSlowUnfold" to Screen.INNER,
            "pref_debugRestCheckToast" to Screen.INNER,
            "fold_drawer_fold_aware" to Screen.INNER,
            "fold_drawer_fold_aware" + ScreenScope.INNER_SUFFIX to Screen.INNER, // an inner copy names the same setting
            "fold_drawer_compact_cover" to Screen.COVER,
            "glance_wide_inner" to Screen.INNER,
            "glance_width" to Screen.INNER,
            "glance_height_rows" to null,
        )
        // The whole of Origami Dock, by prefix, today's keys and any added later
        for (k in listOf("pref_origamiDockEnabled", "pref_origamiDockTrigger", "pref_origamiDockShellSplit", "pref_origamiDockDebugStrip", "pref_origamiDockSomethingNew")) screens[k] = Screen.INNER
        for (k in dockStyleOptions) screens[k] = Screen.INNER
        for ((k, screen) in screens) assertEquals(k, screen, ScreenOnly.screenOf(k))
        for (k in dockStyleOptions) assertTrue(k, k in ScreenOnly.INNER)
        // Used on both screens: not screen-only
        for (k in listOf(
            "pref_foldAnimations", "pref_debugFrameStatsToast", "fold_paper_page_dots", "drawer_columns",
            "pref_hotseatColumnsUnfolded", "drawer_columns_unfolded", "home_icon_size_factor", "folder_animation_speed",
            "pref_allowRotation", "enable_taskbar_on_phone", "", "glance_placement", ScreenOnly.KEY_COMPACT_COVER_MIGRATED,
        )) {
            if (k != ScreenOnly.KEY_COMPACT_COVER_MIGRATED) assertNull(k, ScreenOnly.screenOf(k))
            assertFalse(k, ScreenOnly.isScreenOnly(k))
        }
        assertNull(ScreenOnly.screenOf(null))
        // Screen-only: one value, never split, so a change on either screen is the value both read
        for (k in listOf("pref_origamiDockTrigger", "pref_foldHomeDockStyle", "pref_foldHomeDockTrayApps", "fold_drawer_fold_aware", "fold_drawer_compact_cover", "pref_foldUnfoldAnimation")) {
            assertTrue(k, ScreenOnly.isScreenOnly(k))
            assertFalse(k, ScreenScope.isPerScreen(k))
        }

        // The key each screen reads. Glass & blur is shared since the per-screen trim
        val sharedGlass = listOf(
            "pref_glassBlurEnabled", "pref_glassBlurStyle", "pref_glassBlurRadius", "pref_glassMaxOpacity",
            "pref_glassTextureEnabled", "pref_glassTextureIntensity", "pref_glassTextureStyle",
            "pref_glassSurfaceWallpaper", "pref_glassSurfaceDock", "pref_glassSurfaceSearch",
            "pref_glassSurfaceFolders", "pref_glassSurfacePopups", "pref_glassSurfaceWidgets",
            "pref_glassSurfaceDrawer", "pref_glassSurfaceSheets",
        )
        for (k in sharedGlass) {
            assertFalse(k, SettingScopes.isPerScreen(k))
            assertTrue(k, k in PerScreenTrim.MOVED_GLASS)
            assertEquals(k, k, ScreenScope.keyFor(k, Screen.COVER))
            assertEquals(k, k, ScreenScope.keyFor(k, Screen.INNER))
        }
        // One value for both screens: the live wallpaper capture itself
        for (k in listOf("pref_glassLiveWallpaperCapture", "pref_glassLiveWallpaperFps")) {
            assertFalse(k, SettingScopes.isPerScreen(k))
            assertEquals(k, k, ScreenScope.keyFor(k, Screen.INNER))
        }
        // The Glance plate is per screen (Alex, 31 Dec 2026: on for the inner screen, off for the cover)
        for (k in listOf("pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted")) {
            assertTrue(k, SettingScopes.isPerScreen(k))
            assertEquals(k, k + SettingScopes.INNER_SUFFIX, ScreenScope.keyFor(k, Screen.INNER))
            assertEquals(k, k, ScreenScope.keyFor(k, Screen.COVER))
        }
    }
}
