/*
 * Copyright 2026, Lawnchair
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

package app.lawnchair

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.util.Log
import app.lawnchair.util.isDefaultLauncher

/**
 * Origami: the app's MAIN/LAUNCHER entry point (the app icon, the package installer's "Open"
 * button, `getLaunchIntentForPackage`). It shows nothing and finishes straight away.
 *
 * A MAIN/LAUNCHER launch that reached [LawnchairLauncher] directly got a second, standard-typed
 * launcher instance in its own task beside the home one, because the system only reuses the
 * singleTask home activity for a HOME intent. That stale instance broke the unfold animation.
 *
 * - When Origami is the default home, this routes to the one home instance with a HOME intent.
 * - When it is not, it opens [LawnchairLauncher] the way the icon always did, so Lawnchair's
 *   "set as default home" flow is unchanged.
 */
class LauncherEntryActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { startActivity(routeIntent()) }
            .onFailure { Log.w(TAG, "Couldn't open the launcher", it) }
        finish()
        // No window was shown; don't play an activity transition for it either.
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun routeIntent(): Intent {
        val isHome = runCatching { isDefaultLauncher() }.getOrDefault(false)
        return if (isHome) homeIntent(packageName) else directIntent()
    }

    /** Opens [LawnchairLauncher] itself, as the MAIN/LAUNCHER icon launch did before. */
    private fun directIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName(this, LawnchairLauncher::class.java))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        .also { launch -> intent.extras?.let { launch.putExtras(it) } }

    companion object {
        private const val TAG = "LauncherEntryActivity"

        /** A HOME intent pinned to this package, so it reaches the existing home instance. */
        fun homeIntent(packageName: String): Intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
