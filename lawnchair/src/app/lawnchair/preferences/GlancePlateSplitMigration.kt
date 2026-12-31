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

package app.lawnchair.preferences

import android.content.Context
import android.util.Log
import app.lawnchair.preferences.scope.GlancePlateSplit
import app.lawnchair.preferences.scope.SettingScopes
import com.android.launcher3.LauncherPrefs

/**
 * Origami: the one-time step that makes the Glance backdrop per screen ([GlancePlateSplit],
 * docs/PER_SCREEN_SETTINGS.md "Glance backdrop per screen"). Logged to fold.log (FoldScreenScope).
 *
 * 1. A backup of every settings store (files/settings_backup/, [GlancePlateSplit.BACKUP_NOTE]); if
 *    it fails nothing changes and it is tried again next start.
 * 2. The inner screen's copies take the one value both screens read until now, with the marker in
 *    the same commit. Nothing on either screen changes.
 * 3. The backdrop keys read per screen from then on ([SettingScopes.plateSplitPending] off).
 */
object GlancePlateSplitMigration {

    private const val TAG = "FoldScreenScope"

    /** After the per-screen trim (PreferenceManager2, off the main thread). Never throws. */
    suspend fun run(context: Context) {
        try {
            val app = context.applicationContext ?: context
            val sp = LauncherPrefs.getPrefs(app)
            if (sp.getInt(GlancePlateSplit.KEY_DONE, 0) == GlancePlateSplit.DONE) {
                SettingScopes.plateSplitPending = false
                return
            }
            val file = SettingsBPlusMigration.backupNow(app, GlancePlateSplit.BACKUP_NOTE)
            if (file == null) {
                Log.e(TAG, "Glance backdrop per screen: backup failed, nothing changed (tried again next start)")
                return
            }
            val plan = GlancePlateSplit.plan(sp.all)
            val editor = sp.edit()
            plan.remove.forEach { editor.remove(it) }
            plan.put.forEach { (k, v) -> ScreenScope.putAny(editor, k, v) }
            editor.putInt(GlancePlateSplit.KEY_DONE, GlancePlateSplit.DONE)
            check(editor.commit()) { "couldn't save" }
            Log.d(TAG, "Glance backdrop per screen: inner copies ${plan.put} (removed ${plan.remove}), backup ${file.name}")
            SettingScopes.plateSplitPending = false
            ScreenScope.onScopesChanged(rebuild = false)
        } catch (t: Throwable) {
            Log.e(TAG, "Glance backdrop per screen failed; the backdrop stays one value until next start", t)
        }
    }

    /**
     * Restore settings put back [note]'s backup. The one from before this step gives both screens
     * its one value again (the inner copies seeded from it); later ones carry their own copies.
     */
    fun afterRestore(context: Context, note: String) {
        if (!GlancePlateSplit.isSplitBackup(note)) return
        runCatching {
            val sp = LauncherPrefs.getPrefs(context)
            val plan = GlancePlateSplit.plan(sp.all)
            val editor = sp.edit()
            plan.remove.forEach { editor.remove(it) }
            plan.put.forEach { (k, v) -> ScreenScope.putAny(editor, k, v) }
            editor.commit()
            ScreenScope.onScopesChanged(rebuild = false)
            Log.d(TAG, "Glance backdrop per screen: restored, both screens ${plan.put}")
        }.onFailure { Log.e(TAG, "Glance backdrop restore failed", it) }
    }
}
