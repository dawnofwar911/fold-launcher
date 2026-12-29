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

package app.lawnchair.util

/**
 * Origami: what the removed built-in Glance and -1 feed left on the phone, by name, and the one
 * rule for a feed provider still saved as the built-in feed. Pure (no Android types), so it is unit
 * tested (fold/parity/test, OrigamiLogicTest); [LegacyGlanceFeedCleanup] deletes it.
 *
 * Their settings, sign-ins and feed learning were handed to Enhanced Glance and Enhanced Feed
 * (Origami 2026-12, the one-time hand-over), so nothing here is read any more.
 */
object LegacyGlanceFeedData {

    /** What pref_feedProvider held when Origami's built-in feed was chosen. Not a real package. */
    const val LEGACY_BUILT_IN_FEED_ID = "dev.dawnofwar911.foldlauncher.feed"

    /**
     * The feed provider to save instead of [stored], or null to leave it: the built-in feed's id
     * moves to Enhanced Feed when it is usable (installed and trusted), else to blank (upstream's
     * stock default). Every other provider stays.
     */
    fun feedProviderFor(stored: String?, enhancedFeedUsable: Boolean): String? {
        if (stored?.trim() != LEGACY_BUILT_IN_FEED_ID) return null
        return if (enhancedFeedUsable) EnhancedAppPins.ENHANCED_FEED_PACKAGE else ""
    }

    /**
     * PreferenceManager2 keys of the built-in Glance sources (and their inner-screen copies). The
     * stock Lawnchair keys Origami still uses (battery, torch, Now Playing, date/time, calendar,
     * the Glance plate) are not in this list.
     */
    val PREF_KEYS = listOf(
        "enable_smartspace_house_now_playing",
        "smartspace_house_source_cast",
        "smartspace_house_source_home_assistant",
        "smartspace_house_ignored",
        "smartspace_house_allowed",
        "enable_smartspace_calendar_events",
        "enable_smartspace_phone_timers",
        "enable_smartspace_google_home_timers",
        "enable_smartspace_flights",
        "enable_smartspace_wallet_passes",
        "enable_smartspace_parcels",
        "enable_smartspace_next_alarm",
        "smartspace_alarm_app",
        "enable_smartspace_headphone_battery",
        "enable_smartspace_app_cards",
        "enable_smartspace_f1",
        "enable_smartspace_football",
        "enable_smartspace_octopus",
        "smartspace_octopus_cheap_pence",
        "smartspace_octopus_peak_pence",
        "enable_smartspace_birthdays",
        "enable_smartspace_weather_warnings",
        "smartspace_weather_warning_region",
        "enable_smartspace_rain",
        "enable_smartspace_leave_by",
        "smartspace_leave_by_buffer_minutes",
        "smartspace_leave_by_mode",
        "smartspace_single_line",
        "smartspace_football_teams",
        "smartspace_football_team_id",
        "smartspace_football_league",
    )

    /** SharedPreferences files deleted whole: the feed store, Glance caches, and the hand-over's own state. */
    val PREFS_FILES = listOf(
        "fold_feed",
        "fold_glance_leave_by_places",
        "fold_glance_weather_warnings",
        "origami_handover",
        "origami_feed_migration",
    )

    /**
     * fold_glance_api, the removed Glance API's settings. Its posted cards ([GLANCE_API_CARDS_KEY])
     * and the GLANCE_POST relay's settings ([GLANCE_API_RELAY_KEYS]) are deleted; only the key
     * ([GLANCE_API_HOST_KEY]) stays, as the host key handed to Enhanced Glance.
     */
    const val GLANCE_API_PREFS = "fold_glance_api"
    const val GLANCE_API_CARDS_KEY = "cards"
    const val GLANCE_API_HOST_KEY = "key"
    const val GLANCE_API_ALLOW_KEY = "allow_open"
    val GLANCE_API_RELAY_KEYS = listOf(GLANCE_API_ALLOW_KEY, "trusted_packages")

    /** Encrypted sign-ins: the no-backup folder of each and its Android Keystore alias. */
    val CREDENTIAL_STORES = mapOf(
        "octopus" to "fold_octopus_v1",
        "home_assistant" to "fold_home_assistant_v1",
        "google_home" to "fold_google_home_v1",
    )

    val NO_BACKUP_FILES = listOf("fold_glance_cards_v1.json", "fold_glance_cards_v1.json.tmp")
    val FILES = listOf("fold_feed_cache.json", "fold_feed_cache.json.tmp", "fold_feed_strip.json", "fold_feed_strip.json.tmp")
    val CACHE_FILES = listOf("fold_feed_images_v2.json", "glance_net", "glance_images")
}
