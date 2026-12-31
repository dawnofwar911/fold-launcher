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
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.android.launcher3.LauncherPrefs
import kotlinx.coroutines.flow.first

/** What the one-time step does with the stored "Taskbar on the phone" value (pure, tested). */
object TaskbarOff {
    const val KEY = "enable_taskbar_on_phone"
    const val KEY_DONE = "fold_taskbar_off_migrated"
    const val DONE = 1
    const val BACKUP_NOTE = "before Taskbar on the phone off"

    enum class Plan { NOTHING, BACKUP_AND_TURN_OFF }

    /** Only a stored true is changed; missing or false (the default) is left alone. */
    fun plan(stored: Any?, done: Int): Plan = when {
        done == DONE -> Plan.NOTHING
        stored == true -> Plan.BACKUP_AND_TURN_OFF
        else -> Plan.NOTHING
    }
}

/**
 * Origami Dock stage 1 (Alex, 31 Dec 2026): System › Advanced › Experimental › "Taskbar on the
 * phone" is gone (it fights Origami Dock). Once: when the stored value is on, every settings
 * store is backed up first (files/settings_backup/, [TaskbarOff.BACKUP_NOTE]; nothing changes if
 * that fails) and the value is set off. Developer options › Restore settings puts the backup back
 * (on again) and the step doesn't run a second time. Logged to fold.log (FoldScreenScope).
 */
object TaskbarOffMigration {
    private const val TAG = "FoldScreenScope"

    suspend fun run(context: Context, raw: DataStore<Preferences>) {
        try {
            val app = context.applicationContext ?: context
            val sp = LauncherPrefs.getPrefs(app)
            val done = sp.getInt(TaskbarOff.KEY_DONE, 0)
            val key = booleanPreferencesKey(TaskbarOff.KEY)
            val stored = raw.data.first()[key]
            when (TaskbarOff.plan(stored, done)) {
                TaskbarOff.Plan.NOTHING -> Unit
                TaskbarOff.Plan.BACKUP_AND_TURN_OFF -> {
                    val file = SettingsBPlusMigration.backupNow(app, TaskbarOff.BACKUP_NOTE)
                    if (file == null) {
                        Log.e(TAG, "Taskbar on the phone off: backup failed, nothing changed (tried again next start)")
                        return
                    }
                    raw.edit { it[key] = false }
                    Log.d(TAG, "Taskbar on the phone: was on, now off (backup ${file.name}; Developer options › Restore settings puts it back)")
                }
            }
            if (done != TaskbarOff.DONE) sp.edit().putInt(TaskbarOff.KEY_DONE, TaskbarOff.DONE).commit()
        } catch (t: Throwable) {
            Log.e(TAG, "Taskbar on the phone off failed; left as it was", t)
        }
    }
}
