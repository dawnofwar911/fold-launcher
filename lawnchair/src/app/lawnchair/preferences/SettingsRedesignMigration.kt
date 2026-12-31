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
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.preferences.scope.ScreenPairs
import app.lawnchair.preferences.scope.SettingsBackupCodec
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceWideFollowsWidth
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Origami settings redesign (docs/PER_SCREEN_SETTINGS.md, "Moving to the redesign"): carries every
 * current value into the new structure, once, in steps. Logged to fold.log (tag FoldScreenScope).
 *
 * 1. Backup of every settings store (files/settings_backup/, the same files Developer options ›
 *    Restore settings puts back), before anything changes. If it fails nothing changes and it is
 *    tried again on the next start.
 * 2. Dock icons and drawer columns ([ScreenPairs]): while "Same settings on both screens" is on,
 *    each takes one value for both screens. Equal values stay as they are; differing ones keep the
 *    screen the last turn-on kept (its backup note), else the inner screen's. The per-screen keys
 *    keep their values (turning Same settings off gives them back), and the Settings page shows an
 *    Undo line. Runs once the launcher is up (the drawer's defaults come from the grid).
 * 3. Glance wide layouts ([app.lawnchair.smartspace.glance.GlanceWideFollowsWidth], stage E):
 *    "Wide layouts on the inner screen" merged into Width, so `glance_wide_inner` takes the value
 *    Width gives it (Full width on, Normal off; Move anywhere keeps it). A fresh backup first; the
 *    old value is kept in [KEY_GLANCE_WIDE_UNDO]; Developer options › Restore settings puts the
 *    backup back. No home item moves (the Glance's size isn't touched).
 *
 * Nothing is reset: no key is removed, renamed or set to a default by any step.
 */
object SettingsRedesignMigration {

    private const val TAG = "FoldScreenScope"

    /** Done marker (launcher SharedPreferences): the last step done ([STEP_BACKUP], [STEP_PAIRS]). */
    const val KEY_DONE = "fold_settings_redesign_migrated"

    const val STEP_BACKUP = 1
    const val STEP_PAIRS = 2
    const val STEP_GLANCE_WIDE = 3

    /** Step 3's record of `glance_wide_inner` before it followed Width ("true" / "false" / "unset"). */
    const val KEY_GLANCE_WIDE_UNDO = "fold_redesign_glance_wide_undo"

    /** Step 1, right after the B+ migration (PreferenceManager2, off the main thread). Never throws. */
    suspend fun runBackup(context: Context, raw: DataStore<Preferences>) {
        try {
            val app = context.applicationContext ?: context
            val sp = LauncherPrefs.getPrefs(app)
            if (sp.getInt(KEY_DONE, 0) >= STEP_BACKUP) return
            val ds = raw.data.first().asMap().entries.associate { it.key.name to it.value }
            val file = SettingsBPlusMigration.writeBackup(app, sp.all, FoldFolderStyle.rawPrefs(app).all, ds, "before settings redesign")
            if (file == null) {
                Log.e(TAG, "redesign migration: backup failed, nothing changed (tried again next start)")
                return
            }
            sp.edit().putInt(KEY_DONE, STEP_BACKUP).commit()
            Log.d(TAG, "redesign migration: backup ${file.name}")
        } catch (t: Throwable) {
            Log.e(TAG, "redesign migration backup failed; nothing changed", t)
        }
    }

    /** Step 2, once the launcher is ready (ScreenScope.onLauncherReady). Off the main thread, never throws. */
    fun runPairsLater(context: Context) {
        val app = context.applicationContext ?: context
        val done = runCatching { LauncherPrefs.getPrefs(app).getInt(KEY_DONE, 0) }.getOrDefault(0)
        if (done < STEP_BACKUP || done >= STEP_GLANCE_WIDE) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runPairs(app)
            runGlanceWide(app)
        }
    }

    /** Step 3 (after step 2). Never throws; a failed step changes nothing and is tried next start. */
    private suspend fun runGlanceWide(app: Context) {
        try {
            val sp = LauncherPrefs.getPrefs(app)
            if (sp.getInt(KEY_DONE, 0) != STEP_PAIRS) return
            val prefs2 = PreferenceManager2.getInstance(app)
            val ds = prefs2.rawPreferencesFlow().first().asMap().entries.associate { it.key.name to it.value }
            val wide = ds["glance_wide_inner"] as? Boolean
            val target = GlanceWideFollowsWidth.target(
                ds["glance_width"] as? String,
                ds["glance_placement"] as? String,
                wide,
            )
            if (target != null) {
                val file = SettingsBPlusMigration.writeBackup(
                    app,
                    sp.all,
                    FoldFolderStyle.rawPrefs(app).all,
                    ds,
                    "before Glance wide layouts follow Width",
                )
                if (file == null) {
                    Log.e(TAG, "redesign migration: glance wide backup failed, nothing changed (next start)")
                    return
                }
                sp.edit().putString(KEY_GLANCE_WIDE_UNDO, wide?.toString() ?: "unset").commit()
                prefs2.glanceWideInner.set(target)
                Log.d(TAG, "redesign migration: glance wide ${wide ?: "unset"} -> $target (width ${ds["glance_width"]}, placement ${ds["glance_placement"]}), backup ${file.name}")
            } else {
                Log.d(TAG, "redesign migration: glance wide already follows width (${ds["glance_width"]}, ${ds["glance_placement"]}, $wide)")
            }
            sp.edit().putInt(KEY_DONE, STEP_GLANCE_WIDE).commit()
        } catch (t: Throwable) {
            Log.e(TAG, "redesign migration (glance wide) failed; nothing changed", t)
        }
    }

    private fun runPairs(app: Context) {
        try {
            val sp = LauncherPrefs.getPrefs(app)
            if (sp.getInt(KEY_DONE, 0) != STEP_BACKUP) return
            if (InvariantDeviceProfile.deviceType != InvariantDeviceProfile.TYPE_MULTI_DISPLAY) {
                sp.edit().putInt(KEY_DONE, STEP_PAIRS).commit()
                return
            }
            val values = ScreenPairsStore.values(app)
            if (values[ScreenPairs.DRAWER.cover] == null || values[ScreenPairs.DRAWER.inner] == null) {
                Log.d(TAG, "redesign migration: drawer columns not readable yet, next start")
                return
            }
            val notes = SettingsBPlusMigration.backups(app).mapNotNull { f ->
                runCatching { SettingsBackupCodec.decode(f.readText()).note }.getOrNull()
            }
            val plan = ScreenPairs.plan(ScreenScope.isEnabled(), values, ScreenPairs.keptInnerFromNotes(notes))
            val editor = sp.edit()
            plan.put.forEach { (k, v) -> editor.putInt(k, v) }
            plan.undo?.let { editor.putString(ScreenPairs.KEY_UNDO, it) }
            editor.putInt(KEY_DONE, STEP_PAIRS)
            if (!editor.commit()) {
                Log.e(TAG, "redesign migration: couldn't save the pairs")
                return
            }
            Log.d(
                TAG,
                "redesign migration: ${plan.reason}: " + plan.decisions.joinToString { d ->
                    "${d.pair.id} cover ${d.cover} inner ${d.inner} -> ${d.value}"
                },
            )
        } catch (t: Throwable) {
            Log.e(TAG, "redesign migration (pairs) failed; nothing changed", t)
        }
    }
}
