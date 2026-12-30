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

import android.os.Bundle
import android.os.Parcelable

/**
 * Origami: glance-wide v1 Bundles <-> the plain tree GlanceWideModel reads and writes
 * (Map / List / values). Kept apart from the model so the model stays JVM-testable.
 */
object GlanceWideBundles {

    /** How deep a wide Bundle may nest (feed > layouts > layout > room is 4); anything deeper is ignored. */
    private const val MAX_DEPTH = 6

    /** [bundle] as a tree; Parcelables (Icons) are kept as they are. Never throws. */
    fun tree(bundle: Bundle?, classLoader: ClassLoader): Map<String, Any?>? = try {
        bundle?.let { toMap(it, classLoader, 0) }
    } catch (e: RuntimeException) {
        android.util.Log.w("FoldGlance", "wide: couldn't read a wide Bundle", e)
        null
    }

    @Suppress("DEPRECATION")
    private fun toMap(b: Bundle, classLoader: ClassLoader, depth: Int): Map<String, Any?> {
        b.classLoader = classLoader
        val out = LinkedHashMap<String, Any?>()
        for (key in b.keySet()) {
            out[key] = convert(runCatching { b.get(key) }.getOrNull(), classLoader, depth + 1)
        }
        return out
    }

    private fun convert(v: Any?, classLoader: ClassLoader, depth: Int): Any? = when {
        depth > MAX_DEPTH -> null
        v is Bundle -> toMap(v, classLoader, depth)
        v is List<*> -> v.map { convert(it, classLoader, depth + 1) }
        v is Array<*> -> v.map { convert(it, classLoader, depth + 1) }
        else -> v
    }

    /** A tree (from GlanceWideModel.spaceTree) as a Bundle. */
    @Suppress("UNCHECKED_CAST")
    fun bundle(tree: Map<String, Any?>): Bundle {
        val b = Bundle()
        for ((key, v) in tree) {
            when (v) {
                null -> Unit
                is Boolean -> b.putBoolean(key, v)
                is Int -> b.putInt(key, v)
                is Long -> b.putLong(key, v)
                is Float -> b.putFloat(key, v)
                is Double -> b.putDouble(key, v)
                is String -> b.putString(key, v)
                is CharSequence -> b.putCharSequence(key, v)
                is Map<*, *> -> b.putBundle(key, bundle(v as Map<String, Any?>))
                is List<*> -> {
                    when {
                        v.all { it is Map<*, *> } -> b.putParcelableArrayList(key, ArrayList(v.map { bundle(it as Map<String, Any?>) }))
                        v.all { it is String } -> b.putStringArrayList(key, ArrayList(v.map { it as String }))
                        v.all { it is Parcelable } -> b.putParcelableArrayList(key, ArrayList(v.map { it as Parcelable }))
                    }
                }
                is Parcelable -> b.putParcelable(key, v)
            }
        }
        return b
    }
}
