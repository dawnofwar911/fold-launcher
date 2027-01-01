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
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingsBPlusPlan
import app.lawnchair.preferences.scope.SettingsBackupCodec
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.LauncherPrefs
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Origami settings B+ (docs/PER_SCREEN_SETTINGS.md, "Moving to B+"): the first start of B+ backs
 * up every settings store, then sets "Same settings on both screens" from the old "Separate
 * settings" switch ([SettingsBPlusPlan]). Logged to fold.log (tag FoldScreenScope).
 *
 * Safety:
 * - The backup is written (to a temp file, read back, then renamed) before anything changes; if
 *   that fails nothing changes and it is tried again next start.
 * - The only value the migration may change is the switch itself ([ScreenScope.KEY_ENABLED]),
 *   and only from on to off when no setting differs, so both screens read what they read before.
 * - [restoreLatest] puts every setting back as it was in the newest backup (Developer options).
 */
object SettingsBPlusMigration {

    private const val TAG = "FoldScreenScope"

    /** Done marker (launcher SharedPreferences; shared, see [SettingScopes.SHARED]). */
    const val KEY_DONE = "fold_settings_bplus_migrated"

    /** The migration's version: bumped only if a later build needs to run it again. */
    const val VERSION = 1

    /**
     * Whether the migration changes the switch (stage 1 ran it dry: backup and plan logged,
     * nothing changed, not marked done).
     */
    const val APPLY = true

    private const val DIR = "settings_backup"
    private const val PREFIX = "settings-before-bplus-"

    fun backupDir(context: Context): File = File(context.filesDir, DIR)

    /** Backups, newest first. */
    fun backups(context: Context): List<File> =
        backupDir(context).listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name }.orEmpty()

    /** Runs once per install of B+. Never throws. [dataStoreDefaults]: the DataStore's stored defaults by key name. */
    suspend fun run(context: Context, raw: DataStore<Preferences>, dataStoreDefaults: Map<String, Any>) {
        try {
            val app = context.applicationContext ?: context
            val sp = LauncherPrefs.getPrefs(app)
            if (sp.getInt(KEY_DONE, 0) >= VERSION) return
            val launcher = sp.all
            val folder = FoldFolderStyle.rawPrefs(app).all
            val ds = raw.data.first().asMap().entries.associate { it.key.name to it.value }
            val separate = launcher[ScreenScope.KEY_ENABLED] == true

            // 1. Backup, before anything changes (dry run: once, while there's none)
            if (APPLY || backups(app).isEmpty()) {
                val file = writeBackup(app, launcher, folder, ds, "before B+ (separate=$separate)")
                if (file == null) {
                    Log.e(TAG, "B+ migration: backup failed, nothing changed (tried again next start)")
                    return
                }
                Log.d(TAG, "B+ migration: backup ${file.name} (${launcher.size}+${folder.size}+${ds.size} values)")
            }

            // 2. The plan, from what each screen reads now (unknown defaults count as differing)
            val differing = if (separate) differing(launcher, folder, ds, dataStoreDefaults) else emptySet()
            val plan = SettingsBPlusPlan.plan(separate, differing)
            Log.d(
                TAG,
                "B+ migration${if (APPLY) "" else " (dry run)"}: ${plan.reason} -> " +
                    "same settings on both screens ${if (plan.sameOnBoth) "on" else "off"}" +
                    if (differing.isEmpty()) "" else " (${differing.take(12).joinToString()}${if (differing.size > 12) ", …" else ""})",
            )
            if (!APPLY) return

            // 3. Apply: only the switch, and only on -> off
            val editor = sp.edit()
            if (separate && !plan.separateAfter) editor.putBoolean(ScreenScope.KEY_ENABLED, false)
            editor.putInt(KEY_DONE, VERSION)
            if (!editor.commit()) Log.e(TAG, "B+ migration: couldn't save")
        } catch (t: Throwable) {
            Log.e(TAG, "B+ migration failed; nothing changed", t)
        }
    }

    /** The per-screen settings that read differently on the two screens in the stored values. */
    internal fun differing(
        launcher: Map<String, Any?>,
        folder: Map<String, Any?>,
        ds: Map<String, Any?>,
        dataStoreDefaults: Map<String, Any>,
    ): Set<String> {
        val out = LinkedHashSet<String>()
        val base = { m: Map<String, Any?> -> m.keys.mapTo(LinkedHashSet()) { ScreenScope.baseKeyOf(it) } }
        out += ScreenEditState.differing(base(launcher), listOf(ScreenEditState.Store(launcher)), ScreenScope::isPerScreen)
        out += FoldFolderStyleValues.differing(folder, FoldFolderStyle.ALL_KEYS, ScreenScope::isPerScreen)
        out += ScreenEditState.differing(base(ds), listOf(ScreenEditState.Store(ds) { dataStoreDefaults[it] }), ScreenScope::isPerScreen)
        return out
    }

    /**
     * A backup of every settings store now (before "Same settings on both screens" copies one
     * screen's values over the other's). Null when it couldn't be written.
     */
    suspend fun backupNow(context: Context, note: String): File? {
        val app = context.applicationContext ?: context
        return runCatching {
            val ds = PreferenceManager2.getInstance(app).rawPreferencesFlow().first()
                .asMap().entries.associate { it.key.name to it.value }
            withContext(Dispatchers.IO) {
                writeBackup(app, LauncherPrefs.getPrefs(app).all, FoldFolderStyle.rawPrefs(app).all, ds, note)
            }
        }.onFailure { Log.e(TAG, "B+ backup failed", it) }.getOrNull()
    }

    internal fun writeBackup(
        app: Context,
        launcher: Map<String, Any?>,
        folder: Map<String, Any?>,
        ds: Map<String, Any?>,
        note: String,
    ): File? = runCatching {
        val dir = backupDir(app).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val text = SettingsBackupCodec.encode(
            mapOf(
                SettingsBackupCodec.STORE_LAUNCHER to launcher,
                SettingsBackupCodec.STORE_FOLDER_STYLE to folder,
                SettingsBackupCodec.STORE_DATASTORE to ds,
            ),
            now,
            note,
        )
        val tmp = File(dir, "$PREFIX$now.json.tmp")
        tmp.writeText(text)
        // Read back before it counts
        val check = SettingsBackupCodec.decode(tmp.readText())
        require(check.stores.size == 3) { "backup read back wrong" }
        val file = File(dir, "$PREFIX$now.json")
        require(tmp.renameTo(file)) { "rename failed" }
        // Keep the newest five, and always the oldest (the copy from before B+ that Restore names)
        backups(app).drop(5).dropLast(1).forEach { it.delete() }
        file
    }.onFailure { Log.e(TAG, "B+ backup failed", it) }.getOrNull()

    /**
     * Whether a stored key belongs to a setting (restored), rather than Launcher3 or layout state
     * (left alone). The done marker stays, so a restore isn't undone by the migration running again.
     */
    private fun isSetting(key: String): Boolean =
        key != KEY_DONE && key != SettingsRedesignMigration.KEY_DONE && key != app.lawnchair.preferences.scope.ScreenPairs.KEY_UNDO &&
            key != app.lawnchair.preferences.scope.PerScreenTrim.KEY_DONE && key != app.lawnchair.preferences.scope.PerScreenTrim.KEY_UNDO &&
            key != app.lawnchair.preferences.scope.GlancePlateSplit.KEY_DONE &&
            key != app.lawnchair.preferences.scope.GlanceHeightSplit.KEY_DONE &&
            (key == ScreenScope.KEY_ENABLED || SettingScopes.declarations(key).isNotEmpty())

    /**
     * Developer options › Restore settings from before B+: every setting back as it was in the
     * newest backup, in all three stores. Returns a line for the user (and the log).
     */
    suspend fun restoreLatest(context: Context, raw: DataStore<Preferences>): String {
        val app = context.applicationContext ?: context
        val file = backups(app).firstOrNull() ?: return "No backup from before B+"
        return try {
            val backup = SettingsBackupCodec.decode(file.readText())
            val sp = LauncherPrefs.getPrefs(app)
            val n1 = restoreSp(sp, backup.stores[SettingsBackupCodec.STORE_LAUNCHER].orEmpty(), ::isSetting)
            val n2 = restoreSp(FoldFolderStyle.rawPrefs(app), backup.stores[SettingsBackupCodec.STORE_FOLDER_STYLE].orEmpty()) { true }
            var n3 = 0
            raw.edit { prefs ->
                val current = prefs.asMap().entries.associate { it.key.name to it.value }
                val plan = SettingsBackupCodec.restorePlan(current, backup.stores[SettingsBackupCodec.STORE_DATASTORE].orEmpty(), ::isSetting)
                for (name in plan.remove) prefs.remove(stringPreferencesKey(name))
                with(ScreenScope) {
                    for ((name, value) in plan.put) {
                        prefs.remove(stringPreferencesKey(name))
                        prefs.putRaw(name, value)
                    }
                }
                n3 = plan.put.size + plan.remove.size
            }
            // The backup from before the per-screen trim: its rows are split again
            PerScreenTrimMigration.afterRestore(app, backup.note)
            // The backup from before the Glance backdrop split: both screens take its one value again
            GlancePlateSplitMigration.afterRestore(app, backup.note)
            // The backup from before the Glance height split: both screens take its one height again
            GlanceHeightSplitMigration.afterRestore(app, raw, backup.note)
            val line = "Restored ${n1 + n2 + n3} settings from ${file.name}"
            Log.d(TAG, "B+ restore: $line")
            line
        } catch (t: Throwable) {
            Log.e(TAG, "B+ restore failed", t)
            "Couldn't restore: ${t.message}"
        }
    }

    private fun restoreSp(sp: SharedPreferences, backup: Map<String, Any>, isSetting: (String) -> Boolean): Int {
        val plan = SettingsBackupCodec.restorePlan(sp.all, backup, isSetting)
        if (plan.isEmpty) return 0
        val editor = sp.edit()
        plan.remove.forEach { editor.remove(it) }
        plan.put.forEach { (k, v) -> ScreenScope.putAny(editor, k, v) }
        editor.commit()
        return plan.put.size + plan.remove.size
    }
}
