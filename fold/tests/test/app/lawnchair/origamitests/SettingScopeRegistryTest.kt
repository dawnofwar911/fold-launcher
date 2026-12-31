package app.lawnchair.origamitests

import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingScopes.Scope
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        for (k in listOf("pref_foldPerScreenSettings", "home_icon_size_factor", "drawer_columns", "panel_width", "pref_origamiDockSplitCover")) {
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

    @Test fun screenOnlyAndStoredCopies() {
        assertEquals(Scope.INNER_ONLY, SettingScopes.scopeOf("pref_origamiDockSplitCover"))
        assertEquals(Scope.INNER_ONLY, SettingScopes.scopeOf("pref_origamiDockShellSplit"))
        assertEquals(Scope.INNER_ONLY, SettingScopes.scopeOf("pref_origamiDockSomethingNew"))
        assertEquals(Scope.COVER_ONLY, SettingScopes.scopeOf("fold_drawer_compact_cover"))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf("home_icon_size_factor__inner"))
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("home_icon_size_factor"))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf("pref_foldPerScreenSettings"))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf("fold_settings_bplus_migrated"))
        // ScreenOnly reads the registry
        assertTrue(ScreenOnly.INNER === SettingScopes.INNER_ONLY)
        assertTrue(ScreenOnly.COVER === SettingScopes.COVER_ONLY)
        // Now-shared keys are shared by name
        for (k in ScreenOnly.NOW_SHARED) assertEquals(k, Scope.SHARED, SettingScopes.scopeOf(k))
    }
}
