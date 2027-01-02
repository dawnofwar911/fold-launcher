/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.preferences

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.SettingScopes
import com.android.launcher3.LauncherPrefs
import kotlinx.coroutines.flow.first

/**
 * Origami: the one-time step that makes the Glance height per screen ([GlanceHeightSplit],
 * docs/PER_SCREEN_SETTINGS.md "Glance height per screen"), modelled on GlancePlateSplitMigration.
 * Logged to fold.log (FoldScreenScope).
 *
 * 1. A backup of every settings store (files/settings_backup/, [GlanceHeightSplit.BACKUP_NOTE]); if
 *    it fails nothing changes and it is tried again next start.
 * 2. The inner screen's copy (DataStore `glance_height_rows__inner`) takes the one height both
 *    screens read until now; an unset height stays the default on both. Then the marker. Nothing
 *    on either screen changes, so no home item moves (each layout's Glance rows are what they were).
 * 3. The height reads per screen from then on ([SettingScopes.heightSplitPending] off).
 */
object GlanceHeightSplitMigration {

    private const val TAG = "FoldScreenScope"

    /** After the Glance backdrop step (PreferenceManager2, off the main thread). Never throws. */
    suspend fun run(context: Context, raw: DataStore<Preferences>) {
        try {
            val app = context.applicationContext ?: context
            val sp = LauncherPrefs.getPrefs(app)
            if (sp.getInt(GlanceHeightSplit.KEY_DONE, 0) == GlanceHeightSplit.DONE) {
                SettingScopes.heightSplitPending = false
                return
            }
            val file = SettingsBPlusMigration.backupNow(app, GlanceHeightSplit.BACKUP_NOTE)
            if (file == null) {
                Log.e(TAG, "Glance height per screen: backup failed, nothing changed (tried again next start)")
                return
            }
            val plan = seed(raw)
            check(sp.edit().putInt(GlanceHeightSplit.KEY_DONE, GlanceHeightSplit.DONE).commit()) { "couldn't save the marker" }
            Log.d(TAG, "Glance height per screen: inner copy ${plan.put} (removed ${plan.remove}), backup ${file.name}")
            SettingScopes.heightSplitPending = false
            ScreenScope.onScopesChanged(rebuild = false)
        } catch (t: Throwable) {
            Log.e(TAG, "Glance height per screen failed; the height stays one value until next start", t)
        }
    }

    /** Copies the one height to the inner screen's key (idempotent). */
    private suspend fun seed(raw: DataStore<Preferences>): PerScreenTrim.StoreEdit {
        val values = raw.data.first().asMap().entries.associate { it.key.name to it.value }
        val plan = GlanceHeightSplit.plan(values)
        if (plan.isEmpty) return plan
        raw.edit { prefs ->
            for (name in plan.remove) prefs.remove(stringPreferencesKey(name))
            with(ScreenScope) {
                for ((name, value) in plan.put) {
                    prefs.remove(stringPreferencesKey(name))
                    prefs.putRaw(name, value)
                }
            }
        }
        return plan
    }

    /**
     * Restore settings put back [note]'s backup. The one from before this step gives both screens
     * its one height again (the inner copy seeded from it); later ones carry their own copies.
     */
    suspend fun afterRestore(context: Context, raw: DataStore<Preferences>, note: String) {
        if (!GlanceHeightSplit.isSplitBackup(note)) return
        runCatching {
            val plan = seed(raw)
            ScreenScope.onScopesChanged(rebuild = false)
            Log.d(TAG, "Glance height per screen: restored, both screens ${plan.put}")
        }.onFailure { Log.e(TAG, "Glance height restore failed", it) }
    }
}
