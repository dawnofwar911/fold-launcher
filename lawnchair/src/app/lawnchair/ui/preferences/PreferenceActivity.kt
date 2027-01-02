/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.core.content.edit
import androidx.window.layout.FoldingFeature
import app.lawnchair.smartspace.provider.OnboardingProvider
import app.lawnchair.ui.preferences.navigation.PreferenceRoute
import app.lawnchair.ui.theme.EdgeToEdge
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.util.FoldHardware
import com.android.launcher3.LauncherPrefs
import com.google.accompanist.adaptive.calculateDisplayFeatures
import kotlinx.serialization.json.Json

class PreferenceActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Fold: a fresh Settings edits the screen the phone is using (no peek from before)
        if (savedInstanceState == null) app.lawnchair.preferences.ScreenScope.resetEditScreen()
        enableEdgeToEdge()

        val initialRoute: PreferenceRoute? = intent.getStringExtra(EXTRA_DESTINATION_ROUTE)?.let { routeString ->
            try {
                Json.decodeFromString<PreferenceRoute>(routeString)
            } catch (e: Exception) {
                null // Fallback to default if deserialization fails
            }
        }

        setContent {
            LawnchairTheme(origami = true) {
                EdgeToEdge()
                val displayFeatures = calculateDisplayFeatures(this)
                // Origami: a folding feature means the hardware folds, whatever else said (FoldHardware)
                LaunchedEffect(displayFeatures) {
                    if (displayFeatures.any { it is FoldingFeature }) FoldHardware.noteFoldingFeature(this@PreferenceActivity)
                }
                Preferences(
                    windowSizeClass = calculateWindowSizeClass(this),
                    displayFeatures = displayFeatures,
                    startDestination = initialRoute,
                    intent = intent,
                )
            }
        }
        LauncherPrefs.getPrefs(this).edit {
            putBoolean(
                OnboardingProvider.PREF_HAS_OPENED_SETTINGS,
                true,
            )
        }
    }

    // Fold: Settings opened again (from the launcher or a shortcut) while it was in the background
    // starts on the screen the phone is using, like a fresh one.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        app.lawnchair.preferences.ScreenScope.resetEditScreen()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) stoppedAt = SystemClock.elapsedRealtime()
    }

    override fun onRestart() {
        super.onRestart()
        // Back after leaving Settings (not just a quick picker or permission screen): start on the
        // screen the phone is using again.
        if (stoppedAt != 0L && SystemClock.elapsedRealtime() - stoppedAt > REOPEN_RESET_MS) {
            app.lawnchair.preferences.ScreenScope.resetEditScreen()
        }
        stoppedAt = 0L
    }

    private var stoppedAt = 0L

    // Fold: with separate settings for the cover and the inner screen, Settings edits the screen
    // the phone is using while it's in front, following the hinge, or the other one while the
    // Cover / Inner pill peeks at it (until the next fold or unfold).
    override fun onResume() {
        super.onResume()
        app.lawnchair.preferences.ScreenScope.init(this)
        app.lawnchair.preferences.ScreenScope.beginEditing(
            app.lawnchair.preferences.ScreenScope.screenOf(resources.configuration),
        )
    }

    override fun onPause() {
        app.lawnchair.preferences.ScreenScope.endEditing(finishing = isFinishing)
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) app.lawnchair.preferences.ScreenScope.endEditing(finishing = true)
        super.onDestroy()
    }

    companion object {

        private const val REOPEN_RESET_MS = 10_000L

        private const val EXTRA_DESTINATION_ROUTE = "app.lawnchair.ui.preferences.DESTINATION_ROUTE"

        @JvmStatic
        fun createIntent(context: Context, destination: PreferenceRoute): Intent {
            val intent = Intent(context, PreferenceActivity::class.java)
            val routeString = Json.encodeToString(destination)
            intent.putExtra(EXTRA_DESTINATION_ROUTE, routeString)
            return intent
        }
    }
}
