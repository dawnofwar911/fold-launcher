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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Origami settings B+: the copy of every settings store taken before the B+ migration changes
 * anything, and the plans that migrate and restore it. Pure Kotlin (kotlinx.serialization), no
 * Android, so it is unit tested (`SettingsBPlusMigrationTest`).
 *
 * A backup holds each store by name ([STORE_LAUNCHER], [STORE_FOLDER_STYLE], [STORE_DATASTORE])
 * with every stored value and its type, so a restore writes back exactly what was there.
 */
object SettingsBackupCodec {

    const val FORMAT = 1

    const val STORE_LAUNCHER = "launcher"
    const val STORE_FOLDER_STYLE = "folder_style"
    const val STORE_DATASTORE = "datastore"

    data class Backup(
        val format: Int,
        val createdAt: Long,
        val note: String,
        val stores: Map<String, Map<String, Any>>,
    )

    private val json = Json { prettyPrint = false }

    /** [stores] as JSON. Values of a type a store can't hold again are left out. */
    fun encode(stores: Map<String, Map<String, Any?>>, createdAt: Long, note: String): String {
        val root = buildJsonObject {
            put("format", FORMAT)
            put("createdAt", createdAt)
            put("note", note)
            put(
                "stores",
                JsonObject(
                    stores.mapValues { (_, values) ->
                        JsonObject(values.entries.mapNotNull { (k, v) -> typed(v)?.let { k to it } }.toMap())
                    },
                ),
            )
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    private fun typed(value: Any?): JsonElement? {
        val (t, v) = when (value) {
            is Boolean -> "b" to JsonPrimitive(value)
            is Int -> "i" to JsonPrimitive(value)
            is Long -> "l" to JsonPrimitive(value)
            is Float -> "f" to JsonPrimitive(value)
            is Double -> "d" to JsonPrimitive(value)
            is String -> "s" to JsonPrimitive(value)
            is Set<*> -> "set" to JsonArray(value.filterIsInstance<String>().sorted().map { JsonPrimitive(it) })
            else -> return null
        }
        return JsonObject(mapOf("t" to JsonPrimitive(t), "v" to v))
    }

    /** Reads a backup [encode] wrote. Throws on anything else, so a bad file is never restored. */
    fun decode(text: String): Backup {
        val root = json.parseToJsonElement(text).jsonObject
        val format = root.getValue("format").jsonPrimitive.content.toInt()
        require(format == FORMAT) { "unknown backup format $format" }
        val stores = root.getValue("stores").jsonObject.mapValues { (_, store) ->
            store.jsonObject.mapValues { (_, e) -> untyped(e.jsonObject) }
        }
        return Backup(
            format = format,
            createdAt = root.getValue("createdAt").jsonPrimitive.content.toLong(),
            note = root["note"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            stores = stores,
        )
    }

    private fun untyped(e: JsonObject): Any {
        val v = e.getValue("v")
        return when (val t = e.getValue("t").jsonPrimitive.content) {
            "b" -> requireNotNull(v.jsonPrimitive.booleanOrNull)
            "i" -> v.jsonPrimitive.content.toInt()
            "l" -> v.jsonPrimitive.content.toLong()
            "f" -> v.jsonPrimitive.content.toFloat()
            "d" -> v.jsonPrimitive.content.toDouble()
            "s" -> v.jsonPrimitive.content
            "set" -> v.jsonArray.map { it.jsonPrimitive.content }.toSet()
            else -> error("unknown value type $t")
        }
    }

    /** What a restore or migration changes in one store: values to write and keys to remove. */
    data class Plan(val put: Map<String, Any>, val remove: Set<String>) {
        val isEmpty: Boolean get() = put.isEmpty() && remove.isEmpty()
    }

    /**
     * Puts the settings among [current] and [backup] that [isSetting] names (by base key, so a
     * `key__inner` copy goes with its key) back as they were in [backup]: a value that differs
     * is written, one the backup didn't have is removed. Anything else in the store (Launcher3's
     * own state, the home layout) is left alone.
     */
    fun restorePlan(current: Map<String, Any?>, backup: Map<String, Any>, isSetting: (String) -> Boolean): Plan {
        val put = LinkedHashMap<String, Any>()
        val remove = LinkedHashSet<String>()
        for ((key, value) in backup) {
            if (!isSetting(key.removeSuffix(SettingScopes.INNER_SUFFIX))) continue
            if (current[key] != value) put[key] = value
        }
        for (key in current.keys) {
            if (key in backup || !isSetting(key.removeSuffix(SettingScopes.INNER_SUFFIX))) continue
            remove += key
        }
        return Plan(put, remove)
    }
}

/**
 * Origami settings B+: the master switch "Same settings on both screens" replaces "Separate
 * settings for cover and inner screen" (stored inverted under the same key,
 * ScreenScope.KEY_ENABLED, so nothing has to move). What the first start of B+ does:
 *
 * - Separate settings were off: Same settings on both screens is on. Nothing changes.
 * - They were on and no setting differs between the screens: turned on (one value per row);
 *   both screens already read the same values, so nothing changes.
 * - They were on and something differs: stays off, so each screen keeps its own values.
 *
 * Inner copies are never removed: while the switch is on they are not read, and turning it off
 * copies the shared values over them first.
 */
object SettingsBPlusPlan {

    data class Plan(val separateAfter: Boolean, val differing: Set<String>, val reason: String) {
        /** Same settings on both screens after the migration. */
        val sameOnBoth: Boolean get() = !separateAfter
    }

    fun plan(separateNow: Boolean, differing: Set<String>): Plan = when {
        !separateNow -> Plan(false, emptySet(), "separate settings were off")
        differing.isEmpty() -> Plan(false, emptySet(), "separate settings were on, nothing differs")
        else -> Plan(true, differing, "separate settings were on, ${differing.size} settings differ")
    }
}

/**
 * Origami settings B+: how Settings draws one row (docs/PER_SCREEN_SETTINGS.md, "Rows"). Pure, so
 * it is unit tested.
 */
object SplitRowRule {

    enum class Mode {
        /** One value: the row's own control, for the screen you're holding. */
        PLAIN,

        /** Separate screens: label and "Cover x · Inner y"; a tap opens the two-value dialog. */
        DIALOG,

        /**
         * Separate screens, but the row's control can't be drawn for the other screen (it also
         * holds a shared setting, opens a page of its own, or is read outside the preference
         * adapters): the control for the screen you're holding, with both values under it.
         */
        OWN_CONTROL,
    }

    /**
     * Settings redesign P20: every row's control can be drawn for either screen (Folder style and
     * colour rows follow LocalSettingsScreen too), so none keeps its own control for that reason.
     */
    val DRAWN_FOR_EITHER_SCREEN: (String) -> Boolean = { false }

    /** The per-screen keys among [rowKeys] that show split (pairs kept per fold state never do). */
    fun splitKeys(rowKeys: List<String>, isPerScreen: (String) -> Boolean, isPair: (String) -> Boolean): List<String> =
        rowKeys.filter { isPerScreen(it) && !isPair(it) }

    fun mode(
        separate: Boolean,
        splittable: Boolean,
        screenOnly: Boolean,
        rowKeys: List<String>,
        isPerScreen: (String) -> Boolean,
        isPair: (String) -> Boolean,
        ownControl: (String) -> Boolean,
        hasLabel: Boolean,
    ): Mode {
        if (!separate || !splittable || screenOnly) return Mode.PLAIN
        val split = splitKeys(rowKeys, isPerScreen, isPair)
        if (split.isEmpty()) return Mode.PLAIN
        val mixed = rowKeys.any { it !in split }
        return if (mixed || !hasLabel || split.any(ownControl)) Mode.OWN_CONTROL else Mode.DIALOG
    }
}
