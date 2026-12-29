package app.lawnchair.parity

import app.lawnchair.handover.HandoverMapping
import app.lawnchair.handover.HandoverMapping.Credentials
import app.lawnchair.handover.HandoverMapping.Outcome
import app.lawnchair.smartspace.glance.GlanceCountdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami's hand-over of the removed built-in Glance and feed to Enhanced Glance / Enhanced Feed
 * (HandoverMapping), and the 1-row timer ticker (GlanceCountdown).
 */
class HandoverMappingTest {

    @Test fun glanceKeysMatchEnhancedGlanceImportable() {
        // EG GlancePrefs.importable: 41 keys (LAUNCHER_API section 12), no duplicates.
        assertEquals(41, HandoverMapping.EG_PREF_KEYS.size)
        assertEquals(41, HandoverMapping.EG_PREF_KEYS.toSet().size)
        listOf(
            "enable_smartspace_f1", "smartspace_football_teams", "smartspace_house_ignored",
            "smartspace_octopus_cheap_pence", "smartspace_leave_by_buffer_minutes", "pref_foldGlanceBoldPlate",
            "pref_hasOpenedSettings", "smartspace_weather_warning_region", "enable_smartspace_google_home_timers",
        ).forEach { assertTrue(it, it in HandoverMapping.EG_PREF_KEYS) }
        // Launcher-only and EG-own keys are never sent.
        listOf("enable_smartspace", "smartspace_mode", "glance_placement", "glance_height_rows", "enable_smartspace_weather")
            .forEach { assertFalse(it, it in HandoverMapping.EG_PREF_KEYS) }
        // Keys Origami still uses itself are never deleted.
        HandoverMapping.EG_SHARED_HOST_KEYS.forEach { assertFalse(it, it in HandoverMapping.EG_ONLY_PREF_KEYS) }
    }

    @Test fun glancePrefsOnlyWrittenKeysWithEgTypes() {
        val stored = mapOf<String, Any?>(
            "enable_smartspace_f1" to false,
            "smartspace_football_teams" to "[{\"id\":\"73\"}]",
            "smartspace_house_ignored" to setOf("media_player.yoto", "media_player.b"),
            "smartspace_octopus_cheap_pence" to 12.5f,
            "smartspace_leave_by_buffer_minutes" to 15,
            "smartspace_show_date" to true,
            "enable_smartspace" to true, // launcher-only
            "enable_smartspace_rain" to "yes", // wrong type: left out
            "unrelated" to 3,
        )
        val prefs = HandoverMapping.glancePrefs(stored)
        assertEquals(false, prefs["enable_smartspace_f1"])
        assertEquals("[{\"id\":\"73\"}]", prefs["smartspace_football_teams"])
        assertEquals(arrayListOf("media_player.b", "media_player.yoto"), prefs["smartspace_house_ignored"])
        assertEquals(12.5f, prefs["smartspace_octopus_cheap_pence"])
        assertEquals(15, prefs["smartspace_leave_by_buffer_minutes"])
        assertEquals(true, prefs["smartspace_show_date"])
        assertFalse("enable_smartspace" in prefs)
        assertFalse("enable_smartspace_rain" in prefs)
        assertFalse("unrelated" in prefs)
        // Never written: not sent, so EG's default stays a default.
        assertFalse("enable_smartspace_football" in prefs)
        assertEquals(6, prefs.size)
        // A double pence (JSON) still arrives as a float.
        assertEquals(30f, HandoverMapping.glancePrefs(mapOf("smartspace_octopus_peak_pence" to 30.0))["smartspace_octopus_peak_pence"])
    }

    @Test fun foldFeedVerbatim() {
        val stored = mapOf<String, Any?>(
            "sources" to "[{\"id\":\"bbc\"}]",
            "known_defaults" to setOf("bbc", "guardian"),
            "weights" to "{\"t:football\":1.6,\"s:bbc\":0}",
            "hidden" to "[\"a\"]",
            "liked" to "[\"b\"]",
            "strip_football" to false,
            "strip_f1" to true,
            "background_opacity" to 72,
            "other" to "x",
        )
        val feed = HandoverMapping.foldFeed(stored)
        assertEquals(8, feed.size)
        assertEquals(arrayListOf("bbc", "guardian"), feed["known_defaults"])
        assertEquals("{\"t:football\":1.6,\"s:bbc\":0}", feed["weights"])
        assertEquals(false, feed["strip_football"])
        assertEquals(72, feed["background_opacity"])
        assertFalse("strip_weather" in feed)
        assertFalse("other" in feed)
        // -1 = never set: EF keeps its own opacity.
        assertFalse("background_opacity" in HandoverMapping.foldFeed(mapOf("background_opacity" to -1)))
        assertTrue(HandoverMapping.foldFeed(emptyMap()).isEmpty())
    }

    @Test fun feedPrefsGlassAndTeams() {
        val glass = mapOf<String, Any?>(
            "pref_glassBlurEnabled" to true,
            "pref_glassBlurStyle" to "liquid",
            "pref_glassBlurRadius" to 30,
            "pref_glassMaxOpacity" to 80, // not EF's
        )
        val pm2 = mapOf<String, Any?>("smartspace_football_teams" to "[]", "smartspace_football_league" to "eng.1")
        val prefs = HandoverMapping.feedPrefs(glass, pm2)
        assertEquals(setOf("pref_glassBlurEnabled", "pref_glassBlurStyle", "pref_glassBlurRadius", "smartspace_football_teams", "smartspace_football_league"), prefs.keys)
        assertEquals(30, prefs["pref_glassBlurRadius"])
    }

    @Test fun credentials() {
        val all = Credentials("key123", "A-1234", "https://ha.local:8123", "secretQ9", "aas_et/xyz", "0123456789abcdef", "a@b.c")
        val opts = HandoverMapping.credentialOptions(all)
        assertEquals(7, opts.size)
        assertEquals("key123", opts[HandoverMapping.EG_OCTOPUS_API_KEY])
        assertEquals("https://ha.local:8123", opts[HandoverMapping.EG_HA_URL])
        assertEquals(
            listOf("octopus.api_key", "octopus.account", "home_assistant.url", "home_assistant.token", "google_home.account"),
            HandoverMapping.names(all),
        )
        // Google Home: token and android id both or neither; email only with them.
        val half = HandoverMapping.credentialOptions(Credentials(googleHomeMasterToken = "aas", googleHomeEmail = "a@b.c"))
        assertTrue(half.isEmpty())
        // Blank parts are left out (EG keeps its own); values trimmed.
        val blank = HandoverMapping.credentialOptions(Credentials(octopusApiKey = "  ", octopusAccount = " A-9 ", haUrl = ""))
        assertEquals(mapOf(HandoverMapping.EG_OCTOPUS_ACCOUNT to "A-9"), blank)
        // Never printed.
        assertFalse(all.toString().contains("key123"))
        assertFalse(all.toString().contains("secretQ9"))
    }

    @Test fun outcomes() {
        assertTrue(HandoverMapping.egOutcome(true, 1, emptyMap()).imported)
        assertFalse(HandoverMapping.egOutcome(true, 0, emptyMap()).imported)
        assertFalse(HandoverMapping.egOutcome(false, null, emptyMap()).imported)
        assertFalse(HandoverMapping.egOutcome(null, null, emptyMap()).imported)
        assertFalse(HandoverMapping.egOutcome(true, null, emptyMap()).imported) // no report in time
        assertTrue(HandoverMapping.efOutcome(true, 1, emptyMap()).imported)
        assertFalse(HandoverMapping.efOutcome(true, 0, emptyMap()).imported)
        assertFalse(HandoverMapping.efOutcome(false, null, emptyMap()).imported) // older EF: null bundle
        assertFalse(HandoverMapping.efOutcome(true, null, emptyMap()).imported)
    }

    @Test fun nothingDeletedBeforeAnImport() {
        val none = HandoverMapping.deletableAfter(null, null)
        assertTrue(none.isEmpty)
        val failed = HandoverMapping.deletableAfter(Outcome(false, error = "x"), Outcome(false, error = "y"))
        assertTrue(failed.isEmpty)
    }

    @Test fun deletionPerApp() {
        val eg = Outcome(true)
        val ef = Outcome(true)
        // EG only: its settings, credentials and caches; the feed store and the shared teams stay.
        val egOnly = HandoverMapping.deletableAfter(eg, null)
        assertEquals(HandoverMapping.EG_ONLY_PREF_KEYS.toSet(), egOnly.prefKeys)
        assertEquals(HandoverMapping.CREDENTIAL_STORES.toSet(), egOnly.credentialStores)
        assertTrue(egOnly.glanceCaches)
        assertFalse(egOnly.feedStore)
        HandoverMapping.SHARED_TEAM_KEYS.forEach { assertFalse(it, it in egOnly.prefKeys) }
        // EF only: the feed store; nothing of the Glance.
        val efOnly = HandoverMapping.deletableAfter(null, ef)
        assertTrue(efOnly.feedStore)
        assertTrue(efOnly.prefKeys.isEmpty())
        assertTrue(efOnly.credentialStores.isEmpty())
        assertFalse(efOnly.glanceCaches)
        // Both: the teams too. Host keys never.
        val both = HandoverMapping.deletableAfter(eg, ef)
        HandoverMapping.SHARED_TEAM_KEYS.forEach { assertTrue(it, it in both.prefKeys) }
        HandoverMapping.EG_SHARED_HOST_KEYS.forEach { assertFalse(it, it in both.prefKeys) }
    }

    @Test fun invalidItemsAreKept() {
        val eg = Outcome(true, mapOf(HandoverMapping.REPORT_INVALID to listOf("home_assistant.url", "smartspace_leave_by_mode", "smartspace_football_teams")))
        val ef = Outcome(true, mapOf(HandoverMapping.REPORT_INVALID to listOf("feed_prefs.smartspace_football_league")))
        val d = HandoverMapping.deletableAfter(eg, ef)
        assertFalse(HandoverMapping.STORE_HOME_ASSISTANT in d.credentialStores)
        assertTrue(HandoverMapping.STORE_OCTOPUS in d.credentialStores)
        assertFalse("smartspace_leave_by_mode" in d.prefKeys)
        assertFalse("smartspace_football_teams" in d.prefKeys)
        assertFalse("smartspace_football_league" in d.prefKeys)
        assertTrue("smartspace_football_team_id" in d.prefKeys)
        assertEquals(HandoverMapping.STORE_GOOGLE_HOME, HandoverMapping.credentialStoreOf("google_home.account"))
        assertNull(HandoverMapping.credentialStoreOf("glance_api.allow_open"))
    }

    @Test fun summaryHasNoValues() {
        val o = Outcome(true, mapOf(HandoverMapping.REPORT_APPLIED to listOf("octopus.api_key"), HandoverMapping.REPORT_KEPT to listOf("a", "b")))
        assertEquals("applied 1, unchanged 0, kept 2, unknown 0, invalid 0", o.summary())
        assertEquals("not imported (refused (code 0))", HandoverMapping.egOutcome(true, 0, emptyMap()).summary())
    }

    @Test fun countdownTicker() {
        assertEquals("4:32", GlanceCountdown.formatRemaining(272_000))
        assertEquals("0:01", GlanceCountdown.formatRemaining(1))
        assertEquals("0:00", GlanceCountdown.formatRemaining(-5))
        assertEquals("1:02:03", GlanceCountdown.formatRemaining(3_723_000))
        assertTrue(GlanceCountdown.isValidFormat("Timer · %s left"))
        assertTrue(GlanceCountdown.isValidFormat("100%% · %s"))
        assertFalse(GlanceCountdown.isValidFormat("%s and %s"))
        assertFalse(GlanceCountdown.isValidFormat("50% %s"))
        assertFalse(GlanceCountdown.isValidFormat("%d left"))
        assertFalse(GlanceCountdown.isValidFormat("no placeholder"))
        assertFalse(GlanceCountdown.isValidFormat(null))
        assertEquals("Timer · 4:32 left", GlanceCountdown.title("Timer · %s left", 1_272_000, 1_000_000))
        assertEquals("100% · 0:05", GlanceCountdown.title("100%% · %s", 1_005_000, 1_000_000))
        assertNull(GlanceCountdown.title("Timer · %s left", 1_000_000, 1_000_000)) // ended: plain title
        assertNull(GlanceCountdown.title("bad %d", 2_000_000, 1_000_000))
        assertNull(GlanceCountdown.title("Timer · %s left", null, 1_000_000))
        assertEquals(500L, GlanceCountdown.nextTickDelay(1_002_500, 1_000_000))
        assertEquals(1000L, GlanceCountdown.nextTickDelay(1_003_000, 1_000_000))
        assertEquals(0L, GlanceCountdown.nextTickDelay(1_000_000, 1_000_000))
        println("parity: handover + countdown")
    }
}
