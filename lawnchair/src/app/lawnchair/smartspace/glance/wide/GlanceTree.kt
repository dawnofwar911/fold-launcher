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

package app.lawnchair.smartspace.glance.wide

/**
 * Origami: a Bundle (or anything Bundle-like) as the plain tree the glance-wide and
 * glance-settings models read (Map / List / values). Pure, so the depth rule is unit tested
 * (GlanceSettingsTest): [nodeOf] answers a node's entries, or null for a plain value.
 *
 * Depth counts every Bundle and every list on the way down. A wide feed is 4 deep; glance-settings
 * v1's schema is 9 (reply > sections > section > items > item > options > option > requires >
 * minWidthDp). Build 328 cut at 6, which turned every schema option into an empty map, so Enhanced
 * Glance's Wide layout / Tiles show choices were dropped and never drawn in Origami.
 */
object GlanceTree {

    /** How deep a tree may nest; anything deeper is read as null (a loop or a hostile Bundle). */
    const val MAX_DEPTH = 16

    /** [root]'s entries as a tree. [onTooDeep] is told (once per cut) when something was cut. */
    fun toTree(root: Any, nodeOf: (Any) -> Map<String, Any?>?, onTooDeep: (String) -> Unit = {}): Map<String, Any?>? {
        val entries = nodeOf(root) ?: return null
        return node(entries, nodeOf, onTooDeep, 0, "")
    }

    private fun node(entries: Map<String, Any?>, nodeOf: (Any) -> Map<String, Any?>?, onTooDeep: (String) -> Unit, depth: Int, path: String): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((key, v) in entries) out[key] = convert(v, nodeOf, onTooDeep, depth + 1, if (path.isEmpty()) key else "$path.$key")
        return out
    }

    private fun convert(v: Any?, nodeOf: (Any) -> Map<String, Any?>?, onTooDeep: (String) -> Unit, depth: Int, path: String): Any? {
        if (v == null) return null
        val entries = nodeOf(v)
        val isList = v is List<*> || v is Array<*>
        if ((entries != null || isList) && depth > MAX_DEPTH) {
            onTooDeep(path)
            return null
        }
        return when {
            entries != null -> node(entries, nodeOf, onTooDeep, depth, path)
            v is List<*> -> v.mapIndexed { i, it -> convert(it, nodeOf, onTooDeep, depth + 1, "$path[$i]") }
            v is Array<*> -> v.mapIndexed { i, it -> convert(it, nodeOf, onTooDeep, depth + 1, "$path[$i]") }
            else -> v
        }
    }
}
