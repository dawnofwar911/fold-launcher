package app.lawnchair.parity

import app.lawnchair.handover.HandoverMapping
import app.lawnchair.handover.HandoverMapping.Credentials
import app.lawnchair.handover.HandoverMapping.Failure
import app.lawnchair.handover.HandoverMapping.FeedSent
import app.lawnchair.handover.HandoverMapping.GlanceSent
import app.lawnchair.handover.HandoverMapping.Outcome
import app.lawnchair.handover.HandoverMapping.StoreRead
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
        // Each failure says why, for the status line.
        assertEquals(Failure.REFUSED, HandoverMapping.egOutcome(false, 0, emptyMap()).failure) // EG refuses with code 0 and returns false
        assertTrue(HandoverMapping.egOutcome(false, 0, emptyMap()).error!!.startsWith("refused: untrusted launcher"))
        assertEquals(Failure.TOO_OLD, HandoverMapping.egOutcome(false, null, emptyMap()).failure)
        assertEquals(Failure.NO_REPORT, HandoverMapping.egOutcome(true, null, emptyMap()).failure)
        assertEquals(Failure.TIMEOUT, HandoverMapping.egOutcome(null, null, emptyMap(), timedOut = true).failure)
        assertEquals(Failure.CALL_FAILED, HandoverMapping.egOutcome(null, null, emptyMap()).failure)
        // A report that arrived wins over a slow return.
        assertTrue(HandoverMapping.egOutcome(null, 1, emptyMap(), timedOut = true).imported)
        assertEquals(Failure.TOO_OLD, HandoverMapping.efOutcome(false, null, emptyMap()).failure)
        assertEquals(Failure.REFUSED, HandoverMapping.efOutcome(true, 0, emptyMap()).failure)
    }

    private fun report(applied: List<String> = emptyList(), unchanged: List<String> = emptyList(), kept: List<String> = emptyList(), invalid: List<String> = emptyList(), unknown: List<String> = emptyList()) =
        Outcome(
            true,
            mapOf(
                HandoverMapping.REPORT_APPLIED to applied,
                HandoverMapping.REPORT_UNCHANGED to unchanged,
                HandoverMapping.REPORT_KEPT to kept,
                HandoverMapping.REPORT_INVALID to invalid,
                HandoverMapping.REPORT_UNKNOWN to unknown,
            ),
        )

    private val allStores = HandoverMapping.CREDENTIAL_STORES

    private fun glanceSent(prefs: Collection<String>, stores: List<StoreRead> = emptyList()) = GlanceSent(prefs.toSet(), stores)

    private val octopusSent = StoreRead(HandoverMapping.STORE_OCTOPUS, true, setOf("octopus.api_key", "octopus.account"), true)
    private val haSent = StoreRead(HandoverMapping.STORE_HOME_ASSISTANT, true, setOf("home_assistant.url", "home_assistant.token"), true)
    private val ghSent = StoreRead(HandoverMapping.STORE_GOOGLE_HOME, true, setOf("google_home.account"), true)

    @Test fun nothingDeletedBeforeAnImport() {
        assertTrue(HandoverMapping.deletableAfter(null, null, null, null).isEmpty)
        val failed = HandoverMapping.deletableAfter(
            Outcome(false, error = "x"), glanceSent(HandoverMapping.EG_ONLY_PREF_KEYS, listOf(octopusSent)),
            Outcome(false, error = "y"), FeedSent(setOf("sources"), emptySet()),
        )
        assertTrue(failed.isEmpty)
        // "imported" without anything sent this run (an earlier run's success): nothing.
        assertTrue(HandoverMapping.deletableAfter(Outcome(true), null, Outcome(true), null).isEmpty)
    }

    @Test fun deletionPerApp() {
        val egKeys = HandoverMapping.EG_ONLY_PREF_KEYS + HandoverMapping.SHARED_TEAM_KEYS
        val credNames = listOf(octopusSent, haSent, ghSent).flatMap { it.sent }
        val eg = report(applied = egKeys + credNames)
        val egSent = glanceSent(egKeys, listOf(octopusSent, haSent, ghSent))
        val feedKeys = HandoverMapping.EF_FOLD_FEED_KEYS.toSet()
        val ef = report(
            applied = feedKeys.filter { it != "known_defaults" }.map { "fold_feed.$it" },
            unchanged = HandoverMapping.SHARED_TEAM_KEYS.map { "feed_prefs.$it" },
        )
        val efSent = FeedSent(feedKeys, HandoverMapping.SHARED_TEAM_KEYS.toSet())
        // EG only: its settings, credentials and caches; the feed store and the shared teams stay.
        val egOnly = HandoverMapping.deletableAfter(eg, egSent, null, null)
        assertEquals(HandoverMapping.EG_ONLY_PREF_KEYS.toSet(), egOnly.prefKeys)
        assertEquals(allStores.toSet(), egOnly.credentialStores)
        assertTrue(egOnly.glanceCaches)
        assertFalse(egOnly.feedStore)
        HandoverMapping.SHARED_TEAM_KEYS.forEach { assertFalse(it, it in egOnly.prefKeys) }
        // EF only: the feed store; nothing of the Glance.
        val efOnly = HandoverMapping.deletableAfter(null, null, ef, efSent)
        assertTrue(efOnly.feedStore)
        assertTrue(efOnly.prefKeys.isEmpty())
        assertTrue(efOnly.credentialStores.isEmpty())
        assertFalse(efOnly.glanceCaches)
        // Both: the teams too. Host keys never.
        val both = HandoverMapping.deletableAfter(eg, egSent, ef, efSent)
        HandoverMapping.SHARED_TEAM_KEYS.forEach { assertTrue(it, it in both.prefKeys) }
        HandoverMapping.EG_SHARED_HOST_KEYS.forEach { assertFalse(it, it in both.prefKeys) }
    }

    @Test fun onlyWhatWasSentAndConfirmedIsDeleted() {
        // A setting not sent this run stays, even with EG "imported".
        val d = HandoverMapping.deletableAfter(report(applied = listOf("enable_smartspace_f1")), glanceSent(listOf("enable_smartspace_f1")), null, null)
        assertEquals(setOf("enable_smartspace_f1"), d.prefKeys)
        // Sent but missing from the report, or kept (EG kept its own different value), or invalid: stays.
        val eg = report(applied = listOf("enable_smartspace_f1"), kept = listOf("enable_smartspace_rain"), invalid = listOf("smartspace_leave_by_mode"))
        val sent = glanceSent(listOf("enable_smartspace_f1", "enable_smartspace_rain", "smartspace_leave_by_mode", "enable_smartspace_octopus"))
        assertEquals(setOf("enable_smartspace_f1"), HandoverMapping.deletableAfter(eg, sent, null, null).prefKeys)
        // "unchanged" counts: EG already holds the same value.
        assertEquals(
            setOf("enable_smartspace_octopus"),
            HandoverMapping.deletableAfter(report(unchanged = listOf("enable_smartspace_octopus")), glanceSent(listOf("enable_smartspace_octopus")), null, null).prefKeys,
        )
    }

    @Test fun credentialStores() {
        // Every credential of a store confirmed: deleted. One kept or invalid: the store stays.
        val eg = report(applied = listOf("octopus.api_key", "octopus.account", "home_assistant.token"), invalid = listOf("home_assistant.url"))
        val d = HandoverMapping.deletableAfter(eg, glanceSent(emptyList(), listOf(octopusSent, haSent)), null, null)
        assertEquals(setOf(HandoverMapping.STORE_OCTOPUS), d.credentialStores)
        // Unreadable here: kept. Decrypted to nothing: goes. Half a Google Home sign-in (not sent): kept.
        val unreadable = StoreRead(HandoverMapping.STORE_OCTOPUS, false, emptySet(), true)
        val empty = StoreRead(HandoverMapping.STORE_HOME_ASSISTANT, true, emptySet(), false)
        val half = StoreRead(HandoverMapping.STORE_GOOGLE_HOME, true, emptySet(), true)
        val d2 = HandoverMapping.deletableAfter(report(), glanceSent(emptyList(), listOf(unreadable, empty, half)), null, null)
        assertEquals(setOf(HandoverMapping.STORE_HOME_ASSISTANT), d2.credentialStores)
        // EG refused: nothing.
        assertTrue(HandoverMapping.deletableAfter(Outcome(false), glanceSent(emptyList(), listOf(empty)), null, null).credentialStores.isEmpty())
        assertEquals(HandoverMapping.STORE_GOOGLE_HOME, HandoverMapping.credentialStoreOf("google_home.account"))
        assertNull(HandoverMapping.credentialStoreOf("glance_api.allow_open"))
    }

    @Test fun feedStoreNeedsANonEmptyConfirmedSend() {
        val glass = setOf("pref_glassBlurEnabled", "pref_glassBlurStyle", "pref_glassBlurRadius", "pref_glassLiveWallpaperCapture", "pref_glassLiveWallpaperFps")
        // The phone's report: EF "imported" 5 glass settings, no fold_feed sent: the store is never deleted.
        val glassOnly = report(unchanged = glass.map { "feed_prefs.$it" })
        assertFalse(HandoverMapping.deletableAfter(null, null, glassOnly, FeedSent(emptySet(), glass)).feedStore)
        // Sent and every key confirmed (known_defaults has no entry of its own): deleted.
        val keys = setOf("sources", "known_defaults", "weights", "hidden", "liked")
        val ok = report(applied = listOf("fold_feed.sources", "fold_feed.weights"), unchanged = listOf("fold_feed.hidden", "fold_feed.liked"))
        assertTrue(HandoverMapping.deletableAfter(null, null, ok, FeedSent(keys, emptySet())).feedStore)
        // A key EF didn't report, kept its own of, or refused: the store stays.
        val missing = report(applied = listOf("fold_feed.sources", "fold_feed.weights"), unchanged = listOf("fold_feed.hidden"))
        assertFalse(HandoverMapping.deletableAfter(null, null, missing, FeedSent(keys, emptySet())).feedStore)
        val kept = report(applied = listOf("fold_feed.weights", "fold_feed.hidden", "fold_feed.liked"), kept = listOf("fold_feed.sources"))
        assertFalse(HandoverMapping.deletableAfter(null, null, kept, FeedSent(keys, emptySet())).feedStore)
        val badKnown = report(applied = listOf("fold_feed.sources", "fold_feed.weights", "fold_feed.hidden", "fold_feed.liked"), invalid = listOf("fold_feed.known_defaults"))
        assertFalse(HandoverMapping.deletableAfter(null, null, badKnown, FeedSent(keys, emptySet())).feedStore)
        // A stored value that couldn't be sent (wrong type): the store stays.
        assertFalse(HandoverMapping.deletableAfter(null, null, ok, FeedSent(keys, emptySet(), foldFeedUnsent = setOf("strip_f1"))).feedStore)
    }

    @Test fun teamsNeedBoth() {
        val teams = HandoverMapping.SHARED_TEAM_KEYS
        val eg = report(applied = teams)
        val ef = report(applied = teams.filter { it != "smartspace_football_league" }.map { "feed_prefs.$it" }, invalid = listOf("feed_prefs.smartspace_football_league"))
        val d = HandoverMapping.deletableAfter(eg, glanceSent(teams), ef, FeedSent(emptySet(), teams.toSet()))
        assertTrue("smartspace_football_teams" in d.prefKeys)
        assertFalse("smartspace_football_league" in d.prefKeys)
        assertFalse(d.feedStore)
    }

    @Test fun summaryHasNoValues() {
        val o = Outcome(true, mapOf(HandoverMapping.REPORT_APPLIED to listOf("octopus.api_key"), HandoverMapping.REPORT_KEPT to listOf("a", "b")))
        assertEquals("applied 1, unchanged 0, kept 2, unknown 0, invalid 0", o.summary())
        assertTrue(HandoverMapping.egOutcome(true, 0, emptyMap()).summary().startsWith("not imported (refused: untrusted launcher"))
        assertTrue(HandoverMapping.egOutcome(true, null, emptyMap()).summary().startsWith("not imported (no report"))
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
