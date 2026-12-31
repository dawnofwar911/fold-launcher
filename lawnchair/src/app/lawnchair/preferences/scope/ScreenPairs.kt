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
 * Origami settings redesign (docs/PER_SCREEN_SETTINGS.md, "Dock icons and drawer columns"): the
 * two settings kept as a cover key and an inner key of their own (dock icons, drawer columns)
 * follow "Same settings on both screens" like One UI's Cover screen mirroring:
 *
 * - **Same settings on**: one value ([Pair.same]) for both screens. The inner screen shows the
 *   same counts, larger. The two per-screen keys are left exactly as they were (backed up, never
 *   overwritten), so turning Same settings off gives each screen its own values back, as One UI
 *   restores the main screen's layout when mirroring is turned off.
 * - **Same settings off**: each screen's own key, as before ("Cover 5 · Inner 10").
 *
 * The one value lives in a key of its own so that the cover's dock key, which names the layout
 * database (`launcher_<rows>_<cols>_<hotseat>.db`), is never written by a migration or by turning
 * the switch on: changing it would switch the home database. Pure Kotlin, unit tested
 * (SettingsRedesignMigrationTest).
 */
object ScreenPairs {

    /** The one dock icon count while Same settings is on (-1: not set yet, the per-screen keys are used). */
    const val DOCK_SAME = "pref_foldDockIconsSame"

    /** The one drawer column count while Same settings is on (-1: not set yet). */
    const val DRAWER_SAME = "pref_foldDrawerColumnsSame"

    /**
     * What the last automatic join of these values replaced, for its Undo line ("dock=-1;drawer=-1"),
     * removed once it is undone or dismissed.
     */
    const val KEY_UNDO = "fold_redesign_pairs_undo"

    data class Pair(val id: String, val cover: String, val inner: String, val same: String)

    @JvmField
    val DOCK = Pair("dock", "pref_hotseatColumns", "pref_hotseatColumnsUnfolded", DOCK_SAME)

    @JvmField
    val DRAWER = Pair("drawer", "drawer_columns", "drawer_columns_unfolded", DRAWER_SAME)

    @JvmField
    val ALL: List<Pair> = listOf(DOCK, DRAWER)

    /** The pair whose cover or inner key is [key], or null. */
    @JvmStatic
    fun of(key: String?): Pair? = ALL.firstOrNull { it.cover == key || it.inner == key || it.same == key }

    /** What each screen shows. */
    data class Counts(val cover: Int, val inner: Int)

    /**
     * Dock icons each screen shows. Separate (or Same on with no one value yet): the cover shows at
     * most the inner screen's count, as before (the inner screen's dock is the database's size).
     */
    @JvmStatic
    fun dockIcons(separate: Boolean, cover: Int, inner: Int, same: Int): Counts =
        if (!separate && same > 0) Counts(same, same) else Counts(minOf(cover, inner), inner)

    /** Drawer columns each screen shows; separate: the inner screen at least the cover's, as before. */
    @JvmStatic
    fun drawerColumns(separate: Boolean, cover: Int, inner: Int, same: Int): Counts =
        if (!separate && same > 0) Counts(same, same) else Counts(cover, maxOf(cover, inner))

    /**
     * The screen an earlier "Same settings on both screens" turn-on kept, from the newest backup
     * note that names one (ScreenScope.joinScreens writes "…, keeping COVER" / "…, keeping INNER").
     * True for inner, false for cover, null when no note says.
     */
    @JvmStatic
    fun keptInnerFromNotes(notesNewestFirst: List<String>): Boolean? {
        for (note in notesNewestFirst) {
            val m = Regex("keeping (COVER|INNER)").find(note) ?: continue
            return m.groupValues[1] == "INNER"
        }
        return null
    }

    /** What [plan] decided for one pair. */
    data class Decision(val pair: Pair, val cover: Int, val inner: Int, val value: Int, val differed: Boolean)

    /** What the one-time migration writes: the one values, and the Undo line's previous values. */
    data class Plan(
        val put: Map<String, Int>,
        val undo: String?,
        val decisions: List<Decision>,
        val keptInner: Boolean,
        val keptFromNote: Boolean,
        val reason: String,
    ) {
        val isEmpty: Boolean get() = put.isEmpty()
    }

    /**
     * The one-time migration of the pairs into the one value. Only while Same settings is on
     * ([separate] false): each pair with no one value yet takes its value from [values] (each
     * pair's cover and inner count as the screens read them now, defaults included): the same
     * number when equal; when they differ, the screen the last turn-on kept ([keptInnerNote]),
     * else the inner screen's. Nothing else is written; the per-screen keys keep their values.
     */
    @JvmStatic
    fun plan(separate: Boolean, values: Map<String, Int?>, keptInnerNote: Boolean?): Plan {
        val keptInner = keptInnerNote ?: true
        if (separate) return Plan(emptyMap(), null, emptyList(), keptInner, keptInnerNote != null, "screens are separate: each keeps its own values")
        val put = LinkedHashMap<String, Int>()
        val decisions = ArrayList<Decision>()
        val undo = ArrayList<String>()
        for (pair in ALL) {
            val current = values[pair.same] ?: -1
            if (current > 0) continue
            val cover = values[pair.cover] ?: continue
            val inner = values[pair.inner] ?: continue
            val differed = cover != inner
            val value = if (!differed) cover else if (keptInner) inner else cover
            if (value <= 0) continue
            put[pair.same] = value
            decisions += Decision(pair, cover, inner, value, differed)
            if (differed) undo += "${pair.id}=$current"
        }
        val reason = when {
            put.isEmpty() -> "nothing to join"
            keptInnerNote != null -> "same settings on: kept the ${if (keptInner) "inner" else "cover"} screen's (as the last turn-on did)"
            else -> "same settings on: no earlier choice found, kept the inner screen's"
        }
        return Plan(put, if (undo.isEmpty()) null else undo.joinToString(";"), decisions, keptInner, keptInnerNote != null, reason)
    }

    /** The previous one values in an Undo line ("dock=-1;drawer=-1"), by one-value key. */
    @JvmStatic
    fun parseUndo(line: String?): Map<String, Int> {
        if (line.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        for (part in line.split(';')) {
            val (id, value) = part.split('=').takeIf { it.size == 2 } ?: continue
            val pair = ALL.firstOrNull { it.id == id } ?: continue
            out[pair.same] = value.toIntOrNull() ?: -1
        }
        return out
    }
}
