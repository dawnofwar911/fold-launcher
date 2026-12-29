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

package app.lawnchair.handover

/**
 * Origami: the pure rules of the one-time hand-over of the removed built-in Glance and feed's
 * settings to Enhanced Glance (EG, launcher API section 12 `import_settings`) and Enhanced Feed
 * (EF, LAUNCHER_INTEGRATION section 6 `import_settings`). No Android types, so it is unit tested
 * (fold/parity/test, HandoverMappingTest); [OrigamiHandover] turns the maps into Bundles.
 *
 * What goes where:
 * - EG: every Glance setting in [EG_PREF_KEYS] that Origami ever wrote (a key never written is
 *   left out, so EG's default stays a default), the decrypted Octopus / Home Assistant / Google
 *   Home credentials, and the GLANCE_POST "allow apps to post" switch and trusted packages.
 * - EF: the built-in feed's whole `fold_feed` store ([EF_FOLD_FEED_KEYS]: sources, learning
 *   weights, hidden and liked stories, strip switches, backdrop opacity) and the glass settings and
 *   followed teams it read ([EF_FEED_PREF_KEYS]).
 * Both are sent with overwrite = false: the receiving app's own values win.
 *
 * What is deleted: only what this run sent and the app reported as applied or unchanged, see
 * [deletableAfter].
 */
object HandoverMapping {

    const val EG_PREFIX = "dev.dawnofwar911.glance.import."
    const val EF_PREFIX = "dev.dawnofwar911.feed.import."
    const val IMPORT_VERSION = 1
    const val EG_ACTION = "import_settings"
    const val EG_TARGET = "__host__"
    const val EF_METHOD = "import_settings"
    const val EF_AUTHORITY_SUFFIX = ".import"

    // EG option names (after EG_PREFIX)
    const val EG_VERSION = "version"
    const val EG_PREFS = "prefs"
    const val EG_OVERWRITE = "overwrite"
    const val EG_RESULT = "result"
    const val EG_OCTOPUS_API_KEY = "octopus_api_key"
    const val EG_OCTOPUS_ACCOUNT = "octopus_account"
    const val EG_HA_URL = "ha_url"
    const val EG_HA_TOKEN = "ha_token"
    const val EG_GOOGLE_HOME_MASTER_TOKEN = "google_home_master_token"
    const val EG_GOOGLE_HOME_ANDROID_ID = "google_home_android_id"
    const val EG_GOOGLE_HOME_EMAIL = "google_home_email"
    const val EG_API_ALLOW_OPEN = "api_allow_open"
    const val EG_API_TRUSTED_PACKAGES = "api_trusted_packages"

    // EG report names for the non-pref parts
    const val NAME_OCTOPUS_API_KEY = "octopus.api_key"
    const val NAME_OCTOPUS_ACCOUNT = "octopus.account"
    const val NAME_HA_URL = "home_assistant.url"
    const val NAME_HA_TOKEN = "home_assistant.token"
    const val NAME_GOOGLE_HOME = "google_home.account"
    const val NAME_API_ALLOW_OPEN = "glance_api.allow_open"
    const val NAME_API_TRUSTED = "glance_api.trusted_packages"

    // EF extras (after EF_PREFIX)
    const val EF_VERSION = "version"
    const val EF_OVERWRITE = "overwrite"
    const val EF_FOLD_FEED = "fold_feed"
    const val EF_FEED_PREFS = "feed_prefs"

    // Reports (both apps)
    const val REPORT_RESULT = "result"
    const val REPORT_APPLIED = "applied"
    const val REPORT_UNCHANGED = "unchanged"
    const val REPORT_KEPT = "kept"
    const val REPORT_UNKNOWN = "unknown"
    const val REPORT_INVALID = "invalid"
    val REPORT_LISTS = listOf(REPORT_APPLIED, REPORT_UNCHANGED, REPORT_KEPT, REPORT_UNKNOWN, REPORT_INVALID)
    const val RESULT_IMPORTED = 1

    /** Origami's PM2 Glance keys whose settings live on in EG only: deleted from Origami after EG imported. */
    val EG_ONLY_PREF_KEYS = listOf(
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
    )

    /** The followed teams: read by both the Glance (EG) and the feed strip (EF). Deleted once both imported. */
    val SHARED_TEAM_KEYS = listOf(
        "smartspace_football_teams",
        "smartspace_football_team_id",
        "smartspace_football_league",
    )

    /**
     * Glance settings Origami still uses itself for its stock (Built-in) Glance and the host
     * layout. Sent to EG so it matches, never deleted.
     */
    val EG_SHARED_HOST_KEYS = listOf(
        "enable_smartspace_battery_status",
        "enable_smartspace_torch",
        "enable_smartspace_now_playing",
        "enable_smartspace_onboarding",
        "pref_hasOpenedSettings",
        "smartspace_show_date",
        "smartspace_show_time",
        "smartspace_time_format",
        "smartspace_calendar",
        "pref_foldGlanceBoldPlate",
    )

    /** Every key EG's GlancePrefs.importable takes (41). */
    val EG_PREF_KEYS: List<String> = EG_ONLY_PREF_KEYS + SHARED_TEAM_KEYS + EG_SHARED_HOST_KEYS

    /** Keys of Origami's `fold_feed` SharedPreferences, sent to EF verbatim. */
    val EF_FOLD_FEED_KEYS = listOf(
        "sources", "known_defaults", "weights", "hidden", "liked",
        "strip_football", "strip_f1", "strip_weather", "background_opacity",
    )
    private val FOLD_FEED_STRING_KEYS = setOf("sources", "weights", "hidden", "liked")
    private val FOLD_FEED_BOOLEAN_KEYS = setOf("strip_football", "strip_f1", "strip_weather")

    /** Origami's glass settings (PreferenceManager, still Origami's own) sent to EF; never deleted. */
    val EF_GLASS_KEYS = listOf(
        "pref_glassBlurEnabled", "pref_glassBlurStyle", "pref_glassBlurRadius",
        "pref_glassLiveWallpaperCapture", "pref_glassLiveWallpaperFps",
    )
    private val GLASS_TYPES = mapOf(
        "pref_glassBlurEnabled" to Kind.BOOLEAN,
        "pref_glassBlurStyle" to Kind.STRING,
        "pref_glassBlurRadius" to Kind.INT,
        "pref_glassLiveWallpaperCapture" to Kind.BOOLEAN,
        "pref_glassLiveWallpaperFps" to Kind.INT,
    )

    /** Every key EF's FeedPrefs.importable takes. */
    val EF_FEED_PREF_KEYS: List<String> = EF_GLASS_KEYS + SHARED_TEAM_KEYS

    /** The inner-screen copy of a per-screen setting (ScreenScope.INNER_SUFFIX). */
    const val INNER_SUFFIX = "__inner"

    private enum class Kind { BOOLEAN, INT, FLOAT, STRING, STRING_SET }

    private val EG_TYPES: Map<String, Kind> = buildMap {
        EG_PREF_KEYS.forEach { put(it, Kind.BOOLEAN) }
        listOf(
            "smartspace_alarm_app", "smartspace_football_team_id", "smartspace_football_league",
            "smartspace_football_teams", "smartspace_weather_warning_region", "smartspace_leave_by_mode",
            "smartspace_time_format", "smartspace_calendar",
        ).forEach { put(it, Kind.STRING) }
        put("smartspace_house_ignored", Kind.STRING_SET)
        put("smartspace_house_allowed", Kind.STRING_SET)
        put("smartspace_octopus_cheap_pence", Kind.FLOAT)
        put("smartspace_octopus_peak_pence", Kind.FLOAT)
        put("smartspace_leave_by_buffer_minutes", Kind.INT)
    }

    /**
     * EG's `prefs` from Origami's stored PM2 values (raw DataStore snapshot by key name): only keys
     * EG imports, only ones Origami wrote, each as the type EG expects (a string set as a sorted
     * ArrayList). A value of the wrong type is left out rather than sent wrong.
     */
    fun glancePrefs(stored: Map<String, Any?>): Map<String, Any> = buildMap {
        for (key in EG_PREF_KEYS) {
            val kind = EG_TYPES[key] ?: continue
            coerce(stored[key], kind)?.let { put(key, it) }
        }
    }

    /** EF's `fold_feed` from Origami's `fold_feed` SharedPreferences (all()), key for key. */
    fun foldFeed(stored: Map<String, Any?>): Map<String, Any> = buildMap {
        for (key in EF_FOLD_FEED_KEYS) {
            val kind = when (key) {
                in FOLD_FEED_STRING_KEYS -> Kind.STRING
                in FOLD_FEED_BOOLEAN_KEYS -> Kind.BOOLEAN
                "known_defaults" -> Kind.STRING_SET
                "background_opacity" -> Kind.INT
                else -> continue
            }
            val value = coerce(stored[key], kind) ?: continue
            // -1 is "never set" for the opacity: leave it out so EF keeps its own.
            if (key == "background_opacity" && (value as Int) < 0) continue
            put(key, value)
        }
    }

    /** EF's `feed_prefs`: Origami's glass settings it wrote, and the followed teams. */
    fun feedPrefs(glass: Map<String, Any?>, stored: Map<String, Any?>): Map<String, Any> = buildMap {
        for (key in EF_GLASS_KEYS) coerce(glass[key], GLASS_TYPES.getValue(key))?.let { put(key, it) }
        for (key in SHARED_TEAM_KEYS) coerce(stored[key], Kind.STRING)?.let { put(key, it) }
    }

    /** The credentials Origami kept for the built-in Glance, decrypted. Never logged. */
    data class Credentials(
        val octopusApiKey: String? = null,
        val octopusAccount: String? = null,
        val haUrl: String? = null,
        val haToken: String? = null,
        val googleHomeMasterToken: String? = null,
        val googleHomeAndroidId: String? = null,
        val googleHomeEmail: String? = null,
    ) {
        override fun toString() = "Credentials(${names(this).joinToString()})"
    }

    /**
     * EG's credential options (names after EG_PREFIX). Blank parts are left out; the Google Home
     * master token and android id are one credential, sent both or neither, with the email only
     * alongside them.
     */
    fun credentialOptions(c: Credentials): Map<String, String> = buildMap {
        c.octopusApiKey.clean()?.let { put(EG_OCTOPUS_API_KEY, it) }
        c.octopusAccount.clean()?.let { put(EG_OCTOPUS_ACCOUNT, it) }
        c.haUrl.clean()?.let { put(EG_HA_URL, it) }
        c.haToken.clean()?.let { put(EG_HA_TOKEN, it) }
        val token = c.googleHomeMasterToken.clean()
        val androidId = c.googleHomeAndroidId.clean()
        if (token != null && androidId != null) {
            put(EG_GOOGLE_HOME_MASTER_TOKEN, token)
            put(EG_GOOGLE_HOME_ANDROID_ID, androidId)
            c.googleHomeEmail.clean()?.let { put(EG_GOOGLE_HOME_EMAIL, it) }
        }
    }

    /** The report names EG uses for the credentials [c] would send. */
    fun names(c: Credentials): List<String> = credentialOptions(c).keys.mapNotNull {
        when (it) {
            EG_OCTOPUS_API_KEY -> NAME_OCTOPUS_API_KEY
            EG_OCTOPUS_ACCOUNT -> NAME_OCTOPUS_ACCOUNT
            EG_HA_URL -> NAME_HA_URL
            EG_HA_TOKEN -> NAME_HA_TOKEN
            EG_GOOGLE_HOME_MASTER_TOKEN -> NAME_GOOGLE_HOME
            else -> null
        }
    }

    /** Which stored credential (by its no-backup folder) each EG report name belongs to. */
    fun credentialStoreOf(name: String): String? = when (name) {
        NAME_OCTOPUS_API_KEY, NAME_OCTOPUS_ACCOUNT -> STORE_OCTOPUS
        NAME_HA_URL, NAME_HA_TOKEN -> STORE_HOME_ASSISTANT
        NAME_GOOGLE_HOME -> STORE_GOOGLE_HOME
        else -> null
    }

    const val STORE_OCTOPUS = "octopus"
    const val STORE_HOME_ASSISTANT = "home_assistant"
    const val STORE_GOOGLE_HOME = "google_home"
    val CREDENTIAL_STORES = listOf(STORE_OCTOPUS, STORE_HOME_ASSISTANT, STORE_GOOGLE_HOME)

    /** Outcome of one app's import, as the report said it. */
    data class Outcome(
        val imported: Boolean,
        val lists: Map<String, List<String>> = emptyMap(),
        val error: String? = null,
        /** Why it didn't go through, for the status (null when imported). */
        val failure: Failure? = null,
    ) {
        val invalid: List<String> get() = lists[REPORT_INVALID].orEmpty()
        fun count(list: String) = lists[list]?.size ?: 0

        /**
         * Whether the app reported [name] as now holding Origami's value (applied, or already the
         * same). "kept" (the app kept a different value of its own), unknown, invalid or missing
         * don't count: Origami's copy then stays.
         */
        fun confirmed(name: String): Boolean = imported &&
            (lists[REPORT_APPLIED].orEmpty().contains(name) || lists[REPORT_UNCHANGED].orEmpty().contains(name))

        fun summary(): String = if (!imported) {
            "not imported (${error ?: "refused"})"
        } else {
            REPORT_LISTS.joinToString(", ") { "$it ${count(it)}" } +
                if (invalid.isNotEmpty()) " [invalid: ${invalid.joinToString()}]" else ""
        }
    }

    /** Why a hand-over didn't go through. */
    enum class Failure { REFUSED, TOO_OLD, TIMEOUT, NO_REPORT, CALL_FAILED }

    /**
     * EG's answer: the ResultReceiver code and report lists ([ran] = performActionWithOptions'
     * return, null when the call threw; [timedOut] = the call itself didn't return in time).
     * EG answers import_settings with code 1 (imported) or 0 (refused: Origami's signing key isn't
     * on its trusted list); an EG without import_settings returns false and sends nothing.
     */
    fun egOutcome(ran: Boolean?, code: Int?, lists: Map<String, List<String>>, timedOut: Boolean = false): Outcome = when {
        code == RESULT_IMPORTED -> Outcome(true, lists)
        code == 0 -> Outcome(false, error = "refused: untrusted launcher (Enhanced Glance doesn't accept this Origami's signing key)", failure = Failure.REFUSED)
        code != null -> Outcome(false, error = "refused (code $code)", failure = Failure.REFUSED)
        timedOut -> Outcome(false, error = "timeout: Enhanced Glance didn't answer in time", failure = Failure.TIMEOUT)
        ran == null -> Outcome(false, error = "call failed", failure = Failure.CALL_FAILED)
        ran == false -> Outcome(false, error = "Enhanced Glance too old (no import_settings; update it)", failure = Failure.TOO_OLD)
        else -> Outcome(false, error = "no report: Enhanced Glance answered but its report never reached Origami; nothing deleted", failure = Failure.NO_REPORT)
    }

    /** EF's answer: the Bundle `call()` returned (null = an EF older than the importer). */
    fun efOutcome(returned: Boolean, result: Int?, lists: Map<String, List<String>>): Outcome = when {
        !returned -> Outcome(false, error = "Enhanced Feed too old (no importer; update it)", failure = Failure.TOO_OLD)
        result == RESULT_IMPORTED -> Outcome(true, lists)
        result == 0 -> Outcome(false, error = "refused: untrusted launcher, or Enhanced Feed's import failed", failure = Failure.REFUSED)
        else -> Outcome(false, error = "refused (result ${result ?: "missing"})", failure = Failure.REFUSED)
    }

    /** A credential store as this run read it. */
    data class StoreRead(
        val name: String,
        /** Its file decrypted (false: unreadable here, so it is kept). */
        val readable: Boolean,
        /** The report names this run sent from it. */
        val sent: Set<String>,
        /** Whether it held anything (a value that wasn't sent, like half a Google Home sign-in, counts). */
        val hasData: Boolean,
    )

    /** What one run sent to Enhanced Glance, by report name. */
    data class GlanceSent(val prefKeys: Set<String>, val stores: List<StoreRead>)

    /** What one run sent to Enhanced Feed: `fold_feed` keys, `feed_prefs` keys, and stored `fold_feed` keys it couldn't send. */
    data class FeedSent(val foldFeedKeys: Set<String>, val feedPrefKeys: Set<String>, val foldFeedUnsent: Set<String> = emptySet())

    /** What may be deleted after one run. */
    data class Deletion(
        /** PM2 keys (and their inner-screen copies). */
        val prefKeys: Set<String>,
        /** Credential stores (no-backup folder + Keystore key). */
        val credentialStores: Set<String>,
        /** The built-in Glance's card cache, network cache and posted cards. */
        val glanceCaches: Boolean,
        /** The `fold_feed` store and the built-in feed's caches. */
        val feedStore: Boolean,
    ) {
        val isEmpty get() = prefKeys.isEmpty() && credentialStores.isEmpty() && !glanceCaches && !feedStore
    }

    /**
     * What this run may delete, from this run's answers only ([eg] / [ef] null when that app
     * wasn't handed anything this run). Something is deleted only when it was sent in this run and
     * the app reported it as applied or unchanged; an earlier success never lets a later run
     * delete data it didn't confirm (a restored backup, say).
     * - A Glance setting: sent and confirmed by EG.
     * - The followed teams (both apps read them): confirmed by both in this run.
     * - A credential store: readable, and every credential it sent confirmed (one that decrypted
     *   to nothing goes once EG imported).
     * - The Glance caches: EG imported this run.
     * - The `fold_feed` store: EF imported this run, something was sent, every sent key confirmed
     *   (`known_defaults` travels with `sources` and only must not be refused), and nothing stored
     *   was left unsent. An empty send never deletes it.
     */
    fun deletableAfter(eg: Outcome?, egSent: GlanceSent?, ef: Outcome?, efSent: FeedSent?): Deletion {
        val egOk = eg?.imported == true && egSent != null
        val efOk = ef?.imported == true && efSent != null
        val prefKeys = buildSet {
            if (egOk) EG_ONLY_PREF_KEYS.filter { it in egSent!!.prefKeys && eg!!.confirmed(it) }.forEach(::add)
            if (egOk && efOk) {
                SHARED_TEAM_KEYS.filter {
                    it in egSent!!.prefKeys && eg!!.confirmed(it) &&
                        it in efSent!!.feedPrefKeys && ef!!.confirmed(EF_PREFIX_FEED_PREFS + it)
                }.forEach(::add)
            }
        }
        val stores = if (egOk) {
            egSent!!.stores.filter { s ->
                s.readable && if (s.sent.isEmpty()) !s.hasData else s.sent.all { eg!!.confirmed(it) }
            }.map { it.name }.toSet()
        } else {
            emptySet()
        }
        val feedStore = efOk && efSent!!.foldFeedKeys.isNotEmpty() && efSent.foldFeedUnsent.isEmpty() &&
            efSent.foldFeedKeys.all { key ->
                val name = EF_PREFIX_FOLD_FEED + key
                if (key == "known_defaults") name !in ef!!.invalid && name !in ef.lists[REPORT_UNKNOWN].orEmpty() else ef!!.confirmed(name)
            }
        return Deletion(prefKeys, stores, glanceCaches = egOk, feedStore = feedStore)
    }

    /** EF's report-name prefixes. */
    const val EF_PREFIX_FOLD_FEED = "fold_feed."
    const val EF_PREFIX_FEED_PREFS = "feed_prefs."

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun coerce(value: Any?, kind: Kind): Any? = when (kind) {
        Kind.BOOLEAN -> value as? Boolean
        Kind.INT -> when (value) {
            is Int -> value
            is Long -> value.toInt()
            else -> null
        }
        Kind.FLOAT -> when (value) {
            is Float -> value.takeIf { !it.isNaN() }
            is Double -> value.toFloat().takeIf { !it.isNaN() }
            else -> null
        }
        Kind.STRING -> value as? String
        Kind.STRING_SET -> (value as? Collection<*>)?.filterIsInstance<String>()?.sorted()?.let { ArrayList(it) }
    }
}
