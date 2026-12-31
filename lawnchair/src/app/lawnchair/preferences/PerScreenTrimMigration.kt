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
import android.content.SharedPreferences
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.folderstyle.FoldFolderStyleValues
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingsBackupCodec
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.LauncherPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Origami per-screen trim ([PerScreenTrim], docs/PER_SCREEN_SETTINGS.md "Per-screen trim"): the
 * one-time step that gives each setting that is no longer split one value for both screens.
 * Logged to fold.log (tag FoldScreenScope), one line per choice.
 *
 * 1. A backup of every settings store (files/settings_backup/, "before per-screen trim"); if it
 *    fails nothing changes and it is tried again next start.
 * 2. One value per moved key ([PerScreenTrim.plan]), written to the DataStore, Folder style and
 *    the launcher's preferences (the done marker and the Undo line in the same commit, last).
 * 3. The moved keys read as shared from then on ([SettingScopes.trimPending] off) and the launcher
 *    is rebuilt once if a value the screen in use reads changed.
 */
object PerScreenTrimMigration {

    private const val TAG = "FoldScreenScope"

    /** After the B+ and redesign steps (PreferenceManager2, off the main thread). Never throws. */
    suspend fun run(context: Context, raw: DataStore<Preferences>, dataStoreDefaults: Map<String, Any>) {
        try {
            val app = context.applicationContext ?: context
            val sp = LauncherPrefs.getPrefs(app)
            val state = sp.getInt(PerScreenTrim.KEY_DONE, PerScreenTrim.PENDING)
            if (state != PerScreenTrim.PENDING && state != PerScreenTrim.IN_PROGRESS) return
            val decoded = SettingsBPlusMigration.backups(app).asSequence()
                .mapNotNull { f -> runCatching { f.name to SettingsBackupCodec.decode(f.readText()) }.getOrNull() }
                .toList()
            // The newest backup from before this step (rule 2 compares against it)
            val earlier = decoded.firstOrNull { !PerScreenTrim.isTrimBackup(it.second.note) }?.second
            val folderSp = FoldFolderStyle.rawPrefs(app)
            val launcher: Map<String, Any?>
            val folder: Map<String, Any?>
            val ds: Map<String, Any?>
            val fileName: String
            val resumed = if (state == PerScreenTrim.IN_PROGRESS) decoded.firstOrNull { PerScreenTrim.isTrimBackup(it.second.note) } else null
            if (resumed != null) {
                // Stopped part way last time: the same plan again, from the values before it
                launcher = resumed.second.stores[SettingsBackupCodec.STORE_LAUNCHER].orEmpty()
                folder = resumed.second.stores[SettingsBackupCodec.STORE_FOLDER_STYLE].orEmpty()
                ds = resumed.second.stores[SettingsBackupCodec.STORE_DATASTORE].orEmpty()
                fileName = resumed.first
                Log.d(TAG, "per-screen trim: resuming from ${resumed.first}")
            } else {
                launcher = sp.all
                folder = folderSp.all
                ds = raw.data.first().asMap().entries.associate { it.key.name to it.value }
                val file = SettingsBPlusMigration.writeBackup(app, launcher, folder, ds, PerScreenTrim.BACKUP_NOTE)
                if (file == null) {
                    Log.e(TAG, "per-screen trim: backup failed, nothing changed (tried again next start)")
                    return
                }
                fileName = file.name
                check(sp.edit().putInt(PerScreenTrim.KEY_DONE, PerScreenTrim.IN_PROGRESS).commit()) { "couldn't save the marker" }
            }
            val separate = ScreenScope.isEnabled()
            val prefsMap = runCatching { PreferenceManager.getInstance(app).prefsMap }.getOrNull()
            val plan = PerScreenTrim.plan(
                separate = separate,
                stores = mapOf(
                    SettingsBackupCodec.STORE_LAUNCHER to launcher,
                    SettingsBackupCodec.STORE_FOLDER_STYLE to folder,
                    SettingsBackupCodec.STORE_DATASTORE to ds,
                ),
                backup = earlier?.stores,
                default = { store, key ->
                    when (store) {
                        SettingsBackupCodec.STORE_LAUNCHER -> prefsMap?.get(key)?.let { runCatching { it.storedDefault() }.getOrNull() }
                        SettingsBackupCodec.STORE_FOLDER_STYLE -> FoldFolderStyleValues.effective(emptyMap(), key)
                        else -> dataStoreDefaults[key]
                    }
                },
            )

            plan.edits[SettingsBackupCodec.STORE_DATASTORE]?.let { edit ->
                raw.edit { prefs ->
                    for (name in edit.remove) prefs.remove(stringPreferencesKey(name))
                    with(ScreenScope) {
                        for ((name, value) in edit.put) {
                            prefs.remove(stringPreferencesKey(name))
                            prefs.putRaw(name, value)
                        }
                    }
                }
            }
            plan.edits[SettingsBackupCodec.STORE_FOLDER_STYLE]?.let { edit ->
                check(write(folderSp.edit(), edit).commit()) { "couldn't save Folder style" }
            }
            val editor = write(sp.edit(), plan.edits[SettingsBackupCodec.STORE_LAUNCHER])
            editor.putInt(PerScreenTrim.KEY_DONE, PerScreenTrim.DONE)
            PerScreenTrim.undoLine(plan, System.currentTimeMillis())?.let { editor.putString(PerScreenTrim.KEY_UNDO, it) }
            check(editor.commit()) { "couldn't save" }

            Log.d(
                TAG,
                "per-screen trim (${if (separate) "separate screens" else "same settings on both screens"}): " +
                    "${PerScreenTrim.MOVED.size} keys shared now, ${plan.choices.size} differed (${plan.rows} rows), " +
                    "${plan.dropped} inner copies dropped, backup $fileName",
            )
            for (c in plan.choices) {
                Log.d(TAG, "per-screen trim: ${c.key} cover ${c.cover ?: "unset"} inner ${c.inner ?: "unset"} -> kept ${if (c.keptInner) "inner" else "cover"} (${c.reason.text})")
            }
            SettingScopes.trimPending = false
            ScreenScope.onScopesChanged(rebuild = plan.choices.isNotEmpty())
        } catch (t: Throwable) {
            Log.e(TAG, "per-screen trim failed; nothing more changes until next start", t)
        }
    }

    private fun write(editor: SharedPreferences.Editor, edit: PerScreenTrim.StoreEdit?): SharedPreferences.Editor {
        if (edit == null) return editor
        edit.remove.forEach { editor.remove(it) }
        edit.put.forEach { (k, v) -> ScreenScope.putAny(editor, k, v) }
        return editor
    }

    /** Rows the Undo line would put back, 0 when there is none. */
    fun pendingUndoRows(context: Context): Int = runCatching {
        PerScreenTrim.undoRows(LauncherPrefs.getPrefs(context).getString(PerScreenTrim.KEY_UNDO, null))
    }.getOrDefault(0)

    /** Keeps the values the trim chose and drops its Undo line. */
    fun dismissUndo(context: Context) {
        LauncherPrefs.getPrefs(context).edit().remove(PerScreenTrim.KEY_UNDO).apply()
    }

    /**
     * Undo: every row where the trim chose a screen takes the other screen's value (the rows stay
     * shared; Developer options › Restore settings splits them again). A backup first.
     */
    fun undo(context: Context) {
        val app = context.applicationContext ?: context
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val sp = LauncherPrefs.getPrefs(app)
                val line = sp.getString(PerScreenTrim.KEY_UNDO, null) ?: return@launch
                val edits = PerScreenTrim.undoEdits(line)
                SettingsBPlusMigration.backupNow(app, "before per-screen trim undo")
                    ?: Log.w(TAG, "per-screen trim undo: backup failed, undoing anyway (the trim's own backup is kept)")
                edits[SettingsBackupCodec.STORE_DATASTORE]?.let { edit ->
                    val prefs2 = PreferenceManager2.getInstance(app)
                    edit.remove.forEach { prefs2.writeRawValue(it, null) }
                    edit.put.forEach { (k, v) -> prefs2.writeRawValue(k, v) }
                }
                edits[SettingsBackupCodec.STORE_FOLDER_STYLE]?.let { edit ->
                    write(FoldFolderStyle.rawPrefs(app).edit(), edit).commit()
                }
                write(sp.edit(), edits[SettingsBackupCodec.STORE_LAUNCHER]).remove(PerScreenTrim.KEY_UNDO).commit()
                Log.d(TAG, "per-screen trim undone: " + edits.entries.joinToString { (s, e) -> "$s ${e.put.keys + e.remove}" })
                ScreenScope.onScopesChanged(rebuild = true)
            } catch (t: Throwable) {
                Log.e(TAG, "per-screen trim undo failed", t)
            }
        }
    }

    /**
     * Restore settings put back [note]'s backup. The one from before the trim splits the moved
     * rows again ([PerScreenTrim.REVERTED]: the step doesn't run again); a later one keeps them shared.
     */
    fun afterRestore(context: Context, note: String) {
        if (!PerScreenTrim.isTrimBackup(note)) return
        runCatching {
            LauncherPrefs.getPrefs(context).edit()
                .putInt(PerScreenTrim.KEY_DONE, PerScreenTrim.REVERTED)
                .remove(PerScreenTrim.KEY_UNDO)
                .commit()
            SettingScopes.trimPending = true
            ScreenScope.onScopesChanged(rebuild = true)
            Log.d(TAG, "per-screen trim reverted by Restore settings: the moved rows are per screen again")
        }.onFailure { Log.e(TAG, "per-screen trim revert failed", it) }
    }
}
