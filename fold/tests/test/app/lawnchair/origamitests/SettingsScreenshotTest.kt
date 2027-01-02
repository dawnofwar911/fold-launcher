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

@file:OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)

package app.lawnchair.origamitests

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.preferences.FoldDevice
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.preferences.scope.GlancePlateSplit
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.about.OrigamiVersion
import app.lawnchair.ui.preferences.destinations.OrigamiSetupGate
import app.lawnchair.ui.preferences.navigation.OrigamiPage
import app.lawnchair.ui.preferences.navigation.PreferenceRoute
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.Duration
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment

/**
 * Stage G (work/settings-full-review/REVIEW.md): screenshots of the real Settings pages, rendered by
 * Robolectric and compared by Roborazzi with the images in fold/tests/screenshots. A page that
 * changes, or text that overlaps or is clipped, shows up as a failed test with the new image
 * (`*_actual.png`) and a side-by-side diff (`*_compare.png`) in the unit test results.
 *
 * Sizes are the Galaxy Z Fold8 Ultra's (Origami's debug log): cover 411x960 dp, inner 859x954 dp
 * (smallest width ≥ 600 dp, so Settings edits the inner screen and shows two panes). Drawn at
 * xhdpi to keep the images small. Fixed: English (UK), font scale 1.0, UTC, Robolectric's clock
 * (frames and animations advance only in the settle steps), light unless the test
 * says night. Every test starts from a fresh install (Robolectric clears the app's data), with
 * Origami's one-time migrations marked done and the device treated as a foldable.
 *
 * New or changed pages: run `./gradlew testLawnWithQuickstepFoldReleaseUnitTest
 * --tests '*SettingsScreenshotTest*' -PorigamiRecordScreenshots` and commit the images, or take the
 * `*_actual.png` files from CI's unit-test-report artifact.
 */
@RunWith(OrigamiRobolectricRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = SettingsScreenshotTest.COVER, shadows = [OrigamiShadowLauncherApps::class])
class SettingsScreenshotTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun fixEnvironment() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        RuntimeEnvironment.setFontScale(1.0f)
    }

    @After
    fun forgetTestDevice() {
        FoldDevice.testDevice = null
    }

    // Settings home

    @Test
    fun home_cover() = shoot("settings_home_cover", route = null)

    @Test
    @Config(qualifiers = COVER_NIGHT)
    fun home_cover_dark() = shoot("settings_home_cover_dark", route = null)

    /**
     * A phone that doesn't fold (FoldDevice, Alex 2 Jan 2027): no Same settings switch, no screens
     * caption, no Origami Dock entry (inner screen only), no empty card.
     */
    @Test
    fun home_phoneThatDoesNotFold() = shoot("settings_home_phone", route = null, foldable = false)

    @Test
    @Config(qualifiers = INNER)
    fun home_inner_twoPane() = shoot("settings_home_inner", route = null)

    @Test
    @Config(qualifiers = INNER)
    fun home_inner_sameSettingsOff() = shoot("settings_home_inner_same_off", route = null, sameSettings = false)

    // Home screen: "Foldable screens" group (Same settings / Same home screen) at the top (1 Jan)

    @Test
    fun homeScreen_cover() = shoot("home_screen_cover", page("home"))

    @Test
    fun homeScreen_cover_sameSettingsOff() = shoot("home_screen_cover_same_off", page("home"), sameSettings = false)

    // Home screen on the inner screen: the same image as settings_home_inner (Settings home opens
    // at Home screen in the two panes), so that golden covers it

    // Home screen › Dock

    @Test
    fun dock_cover() = shoot("dock_cover", page("home/dock"))

    @Test
    @Config(qualifiers = INNER)
    fun dock_inner() = shoot("dock_inner", page("home/dock"))

    /** A row kept per screen with Same settings off: Dock icons reads "Cover 5 · Inner 7". */
    @Test
    @Config(qualifiers = INNER)
    fun dock_inner_splitRow() = shoot(
        "dock_inner_split_cover5_inner7",
        page("home/dock"),
        sameSettings = false,
        prefs = mapOf("pref_hotseatColumns" to 5, "pref_hotseatColumnsUnfolded" to 7),
    )

    @Test
    @Config(qualifiers = INNER_NIGHT)
    fun dock_inner_dark() = shoot("dock_inner_dark", page("home/dock"))

    // App drawer, with its preview at the top (placeholders: Robolectric has no launcher model)

    @Test
    fun apps_cover() = shoot("apps_cover", page("apps"))

    @Test
    @Config(qualifiers = INNER)
    fun apps_inner() = shoot("apps_inner", page("apps"))

    // Search › Search bar

    @Test
    fun searchBar_cover() = shoot("search_bar_cover", page("search/dock-bar"))

    @Test
    @Config(qualifiers = INNER)
    fun searchBar_inner() = shoot("search_bar_inner", page("search/dock-bar"))

    // Glance & Feed › Size and position

    @Test
    fun glanceSize_cover() = shoot("glance_size_cover", page("glance/size"))

    @Test
    @Config(qualifiers = INNER)
    fun glanceSize_inner() = shoot("glance_size_inner", page("glance/size"))

    // Look › Glass & blur

    @Test
    @Config(qualifiers = INNER)
    fun glassBlur_inner() = shoot("glass_blur_inner", page("look/glass"))

    // Origami Dock (inner screen only; shown on the cover too, with a grey subtitle)

    /** On the cover: its settings shown and editable, under "Applies to the inner screen" (1 Jan 2027). */
    @Test
    fun origamiDock_cover() = shoot("origami_dock_cover", page("dock"))

    // Backup & import, About & troubleshooting and its Updates page (Option C). About doesn't check
    // for updates when it opens, so its Updates row reads the installed build offline.

    @Test
    fun backupImport_cover() = shoot("backup_import_cover", page("backup"))

    /** The version shows three times here (fixed by [shoot], like every page). */
    @Test
    fun about_cover() = shoot("about_cover", page("about"))

    @Test
    fun updates_cover() = shoot("updates_cover", page("about/updates"))

    @Test
    @Config(qualifiers = INNER)
    fun updates_inner() = shoot("updates_inner", page("about/updates"))

    private fun page(id: String): PreferenceRoute = OrigamiPage(id)

    /**
     * Opens Settings (at [route], or as from the launcher) on a fresh install and saves the whole
     * window as fold/tests/screenshots/[name].png (verify: compares it with the saved image).
     *
     * Every page is drawn as [FIXED_BUILD], whatever build runs the tests: the Settings home About
     * row ("<version> · updates, debug logs", also in the inner screen's left pane), About and
     * Updates show the installed version, and fold-release.yml runs these tests with
     * ORIGAMI_RELEASE_VERSION / ORIGAMI_BUILD_NUMBER set (v1.0.0 run 53310055258: "1.0.0" instead of
     * "0.1.0-<sha> (N)" failed 10 inner goldens).
     */
    private fun shoot(
        name: String,
        route: PreferenceRoute?,
        sameSettings: Boolean = true,
        prefs: Map<String, Any> = emptyMap(),
        foldable: Boolean = true,
    ) {
        OrigamiVersion.currentForTests = FIXED_BUILD
        try {
            shootFixedBuild(name, route, sameSettings, prefs, foldable)
        } finally {
            OrigamiVersion.currentForTests = null
        }
    }

    private fun shootFixedBuild(
        name: String,
        route: PreferenceRoute?,
        sameSettings: Boolean,
        prefs: Map<String, Any>,
        foldable: Boolean,
    ) {
        val app = context
        @Suppress("DEPRECATION")
        val sp = LauncherPrefs.getPrefs(app)
        sp.edit().apply {
            // A fresh install as the launcher leaves it after its first start
            putBoolean(OrigamiSetupGate.PREF_SETUP_DONE, true)
            putInt(PerScreenTrim.KEY_DONE, PerScreenTrim.DONE)
            putInt(GlancePlateSplit.KEY_DONE, GlancePlateSplit.DONE)
            putInt(GlanceHeightSplit.KEY_DONE, GlanceHeightSplit.DONE)
            putBoolean(ScreenScope.KEY_ENABLED, !sameSettings)
            for ((key, value) in prefs) {
                when (value) {
                    is Int -> putInt(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Float -> putFloat(key, value)
                    is String -> putString(key, value)
                    else -> error("unsupported value for $key")
                }
            }
        }.commit()

        // ScreenScope is a process-wide object and Robolectric keeps it between tests: start it
        // again on this test's app and display (and device: it reads whether it folds at start).
        actAsFoldable(app, foldable)
        resetScreenScope()
        ScreenScope.init(app)
        // Robolectric starts with no external storage dirs, so Environment.isExternalStorageManager()
        // (read by the Dock page's wallpaper preview via FileAccessManager) indexes an empty array.
        ShadowEnvironment.addExternalDir("origami-external")
        actAsFoldable(app, foldable)

        val intent = if (route != null) {
            PreferenceActivity.createIntent(app, route)
        } else {
            Intent(app, PreferenceActivity::class.java)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        ActivityScenario.launch<PreferenceActivity>(intent).use {
            actAsFoldable(app, foldable)
            // Let the page settle on Robolectric's clock (paused looper: frames run only as it
            // advances): first frames, state read from storage, entry animations
            val looper = shadowOf(Looper.getMainLooper())
            repeat(SETTLE_STEPS) {
                looper.idleFor(Duration.ofMillis(SETTLE_STEP_MS))
                Thread.sleep(SETTLE_WAIT_MS)
                looper.idle()
            }
            // The page read the fixed build, not this build's BuildConfig (see [shoot])
            check(OrigamiVersion.current == FIXED_BUILD) { "screenshot $name not drawn with FIXED_BUILD" }
            captureScreenRoboImage(
                file = File(screenshotsDir(), "$name.png"),
                roborazziOptions = OPTIONS,
            )
        }
    }

    /** Origami's foldable rows (Cover | Inner pill, dock style, pair rows) are only on a foldable ([foldable]); else a phone. */
    private fun actAsFoldable(app: Context, foldable: Boolean) {
        InvariantDeviceProfile.INSTANCE.get(app)
        InvariantDeviceProfile.deviceType = if (foldable) InvariantDeviceProfile.TYPE_MULTI_DISPLAY else InvariantDeviceProfile.TYPE_PHONE
        // Robolectric's display isn't a foldable: a profile rebuilt while the page settles (a
        // migration reloading profiles) sets Launcher3's device type back, so FoldDevice is told
        // what to be for the whole test instead
        FoldDevice.testDevice = FoldDevice.TestDevice(foldable = foldable, oneScreen = ScreenScope.Screen.COVER)
    }

    private fun resetScreenScope() {
        val cls = ScreenScope::class.java
        val values = mapOf(
            "initialized" to false,
            "displayListenerRegistered" to false,
            "editing" to false,
            "editDiverged" to false,
            "suspended" to false,
            "blockTouchesUntil" to 0L,
            "appContext" to null,
            "rawSp" to null,
            "memoRaw" to null,
            "memoView" to null,
            "launcherBuiltFor" to null,
        )
        for ((field, value) in values) {
            runCatching {
                cls.getDeclaredField(field).apply { isAccessible = true }.set(null, value)
            }
        }
    }

    private fun screenshotsDir(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "fold/tests/README.md").isFile) return File(dir, "fold/tests/screenshots")
            dir = dir.parentFile
        }
        error("fold/tests not found from ${File("").absolutePath}")
    }

    companion object {
        const val COVER = "en-rGB-w411dp-h960dp-port-xhdpi"
        const val COVER_NIGHT = "en-rGB-w411dp-h960dp-port-night-xhdpi"
        const val INNER = "en-rGB-w859dp-h954dp-port-xhdpi"
        const val INNER_NIGHT = "en-rGB-w859dp-h954dp-port-night-xhdpi"

        /** The build every screenshot shows (a nightly-style version, so the goldens don't follow CI's build). */
        val FIXED_BUILD = OrigamiVersion.Build("0.1.0-0000000", 100, "0000000", isStable = false)

        private const val SETTLE_STEPS = 12
        private const val SETTLE_STEP_MS = 250L

        /** Real time for DataStore / background loads between steps. */
        private const val SETTLE_WAIT_MS = 50L

        /** Up to 0.5 % of pixels may differ (anti-aliasing), so a moved or clipped line still fails. */
        private val OPTIONS = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f),
        )
    }
}
