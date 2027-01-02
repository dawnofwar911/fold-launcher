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

package app.lawnchair.preferences.scope

/**
 * Origami (Alex, 31 Dec 2026): the At a Glance backdrop (Glance & Feed › Glance size › Background
 * plate and Frosted glass) is kept per screen, so the inner screen can have it and the cover not.
 * Pure Kotlin, unit tested (PerScreenTrimTest).
 *
 * The keys were one value for both screens. A one-time step (GlancePlateSplitMigration, after the
 * per-screen trim) writes a backup ([BACKUP_NOTE]) and then seeds the inner screen's copy from that
 * one value ([plan]), so nothing changes on either screen; until then the keys still read shared
 * ([SettingScopes.plateSplitPending]). Nothing is flipped: each screen is set in Settings after.
 */
object GlancePlateSplit {

    /** Launcher SharedPreferences: [DONE] once the inner copies are seeded. */
    const val KEY_DONE = "fold_glance_plate_split_migrated"

    const val DONE = 1

    /** The note of the backup written first (Restore settings with it seeds both screens again). */
    const val BACKUP_NOTE = "before Glance backdrop per screen"

    @JvmField
    val KEYS: Set<String> = setOf("pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted")

    /**
     * The inner screen's copy of each backdrop key in [values] (one store, both screens' keys) set
     * to the key's own value, the one both screens read until now; an unset key (its default on
     * both screens) leaves no inner copy. Running it again changes nothing.
     */
    @JvmStatic
    fun plan(values: Map<String, Any?>): PerScreenTrim.StoreEdit = seedInner(KEYS, values)

    /**
     * For each of [keys]: the inner screen's copy set to the key's own value in [values] (the one
     * both screens read until now); an unset key leaves no inner copy (a stale one is removed).
     * Shared by the Glance height split ([GlanceHeightSplit]).
     */
    @JvmStatic
    fun seedInner(keys: Set<String>, values: Map<String, Any?>): PerScreenTrim.StoreEdit {
        val put = LinkedHashMap<String, Any>()
        val remove = LinkedHashSet<String>()
        for (key in keys) {
            val inner = key + SettingScopes.INNER_SUFFIX
            val shared = values[key]
            if (shared != null) {
                if (!PerScreenTrim.same(values[inner], shared)) put[inner] = shared
            } else if (values.containsKey(inner)) {
                remove += inner
            }
        }
        return PerScreenTrim.StoreEdit(put, remove)
    }

    @JvmStatic
    fun isSplitBackup(note: String?): Boolean = note == BACKUP_NOTE
}
