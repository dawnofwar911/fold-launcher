/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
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
import androidx.core.content.edit
import app.lawnchair.font.FontCache
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import java.util.concurrent.CopyOnWriteArraySet
import org.json.JSONObject

sealed class BasePreferenceManager(private val context: Context) : SharedPreferences.OnSharedPreferenceChangeListener {
    val sp: SharedPreferences = LauncherPrefs.getPrefs(context)
    val prefsMap = mutableMapOf<String, BasePref<*>>()

    // Fold: the preferences read and write [sp] through this, so the cover and the inner screen
    // each get their own value when separate settings are on (see ScreenScope). [sp] itself
    // stays the plain file for code that reads it directly.
    private val scopedSp: SharedPreferences = run {
        ScreenScope.init(context)
        ScopedSharedPreferences(sp)
    }

    // Fold: when the screen in use changes, every preference re-reads its value and the settings
    // screens showing it refresh (the launcher itself is rebuilt by ScreenScope when needed).
    private val scopeListener = Runnable {
        prefsMap.values.toList().forEach { it.onScopeChanged() }
    }

    init {
        ScreenScope.addListener(scopeListener)
    }

    /**
     * Fold: whether a preference with this change listener only takes effect when the launcher is
     * recreated (so a fold between screens with different values must recreate it).
     */
    protected open fun needsRecreate(listener: ChangeListener?): Boolean = false

    private var changedPrefs: MutableSet<BasePref<*>>? = null
    private var editor: SharedPreferences.Editor? = null
    private var inBatchMode = false
        set(value) {
            if (field != value) {
                if (field) {
                    editor!!.apply()
                    editor = null
                    val tmp = changedPrefs?.let { HashSet(it) }
                    changedPrefs = null
                    if (tmp != null) {
                        tmp.forEach { it.invalidate() }
                        tmp.forEach { it.onSharedPreferenceChange() }
                    }
                }
                field = value
                if (field) {
                    editor = scopedSp.edit()
                    changedPrefs = mutableSetOf()
                }
            }
        }
    private var activeBatchCount = 0
        set(value) {
            field = value
            inBatchMode = value > 0
        }

    fun migratePrefs(currentVersion: Int, block: (oldVersion: Int) -> Unit) {
        val oldVersion = sp.getInt("version", 9999)
        block(oldVersion)
        sp.edit {
            putInt("version", currentVersion)
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        // Fold: a change to a screen's own copy ("x__inner") is a change to "x", but only for
        // the screen in use; a change to the other screen's copy doesn't change what's read here.
        if (key == null) return
        val baseKey = ScreenScope.baseKeyOf(key)
        val pref = prefsMap[baseKey] ?: return
        if (ScreenScope.resolve(baseKey) != key) return
        val changedSet = changedPrefs
        if (changedSet != null) {
            changedSet.add(pref)
        } else {
            pref.invalidate()
            pref.onSharedPreferenceChange()
        }
    }

    fun batchEdit(block: () -> Unit) {
        try {
            activeBatchCount++
            block()
        } finally {
            activeBatchCount--
        }
    }

    private inline fun editSp(crossinline block: SharedPreferences.Editor.() -> Unit) {
        if (inBatchMode) {
            block(editor!!)
        } else {
            scopedSp.edit { block(this) }
        }
    }

    abstract inner class BasePref<T>(override val key: String, private val primaryListener: ChangeListener?) : PrefEntry<T> {
        protected var loaded = false
        private val listeners = CopyOnWriteArraySet<PreferenceChangeListener>()

        init {
            // Fold: settings the launcher only reads when created (see ScreenScope.markNeedsRecreate)
            @Suppress("LeakingThis")
            if (needsRecreate(primaryListener)) ScreenScope.markNeedsRecreate(key)
        }

        fun invalidate() {
            loaded = false
        }

        /**
         * Fold: the default as it would be stored (what a screen that doesn't set this key
         * reads), or null when it can't be told; Settings compares the screens with it.
         */
        open fun storedDefault(): Any? = null

        /** Fold: the screen in use changed; re-read on next get and refresh the settings UI. */
        fun onScopeChanged() {
            loaded = false
            listeners.forEach { listener ->
                listener.onPreferenceChange()
            }
        }

        fun onSharedPreferenceChange() {
            loaded = false
            primaryListener?.invoke()
            listeners.forEach { listener ->
                listener.onPreferenceChange()
            }
        }

        override fun addListener(listener: PreferenceChangeListener) {
            listeners.add(listener)
        }

        override fun removeListener(listener: PreferenceChangeListener) {
            listeners.remove(listener)
        }
    }

    abstract inner class StringBasedPref<T>(
        key: String,
        override val defaultValue: T,
        primaryListener: ChangeListener? = null,
    ) : BasePref<T>(key, primaryListener) {
        private var currentValue: T? = null

        init {
            @Suppress("LeakingThis")
            prefsMap[key] = this
        }

        @Suppress("UNCHECKED_CAST")
        override fun get(): T {
            // Fold: a profile being built for the other screen reads that screen's value, uncached
            val building = ScreenScope.isBuilding()
            if (!loaded || building) {
                currentValue = if (scopedSp.contains(key)) {
                    parse(scopedSp.getString(key, null)!!)
                } else {
                    defaultValue
                }
                loaded = !building
            }
            return currentValue as T
        }

        override fun set(newValue: T) {
            currentValue = newValue
            editSp { putString(key, stringify(newValue)) }
        }

        protected abstract fun parse(stringValue: String): T
        protected abstract fun stringify(value: T): String

        override fun storedDefault(): Any? = runCatching { stringify(defaultValue) }.getOrNull()
    }

    inner class StringPref(
        key: String,
        defaultValue: String,
        primaryListener: ChangeListener? = null,
    ) : StringBasedPref<String>(key, defaultValue, primaryListener) {
        override fun parse(stringValue: String) = stringValue
        override fun stringify(value: String) = value
    }

    inner class BoolPref(
        key: String,
        override val defaultValue: Boolean,
        primaryListener: ChangeListener? = null,
    ) : BasePref<Boolean>(key, primaryListener) {
        private var currentValue = false

        init {
            prefsMap[key] = this
        }

        override fun get(): Boolean {
            // Fold: a profile being built for the other screen reads that screen's value, uncached
            val building = ScreenScope.isBuilding()
            if (!loaded || building) {
                currentValue = scopedSp.getBoolean(key, defaultValue)
                loaded = !building
            }
            return currentValue
        }

        override fun set(newValue: Boolean) {
            currentValue = newValue
            editSp { putBoolean(key, newValue) }
        }

        override fun storedDefault(): Any = defaultValue
    }

    open inner class IntPref(
        key: String,
        private val defaultValueInternal: Int,
        primaryListener: ChangeListener? = null,
    ) : BasePref<Int>(key, primaryListener) {
        override val defaultValue = defaultValueInternal
        private var currentValue = 0

        init {
            @Suppress("LeakingThis")
            prefsMap[key] = this
        }

        override fun get(): Int {
            // Fold: a profile being built for the other screen reads that screen's value, uncached
            val building = ScreenScope.isBuilding()
            if (!loaded || building) {
                currentValue = try {
                    scopedSp.getInt(key, defaultValueInternal)
                } catch (_: ClassCastException) {
                    scopedSp.getFloat(key, defaultValueInternal.toFloat()).toInt()
                }
                loaded = !building
            }
            return currentValue
        }

        override fun set(newValue: Int) {
            currentValue = newValue
            editSp { putInt(key, newValue) }
        }

        // IdpIntPref: -1, stored for "the grid's own"
        override fun storedDefault(): Any = defaultValueInternal
    }

    inner class IdpIntPref(
        key: String,
        private val selectDefaultValue: InvariantDeviceProfile.GridOption.() -> Int,
        primaryListener: ChangeListener? = null,
    ) : IntPref(key, -1, primaryListener) {
        override val defaultValue: Int
            get() = error("unsupported")

        override fun get(): Int {
            error("unsupported")
        }

        override fun set(newValue: Int) {
            error("unsupported")
        }

        fun defaultValue(defaultGrid: InvariantDeviceProfile.GridOption): Int {
            return selectDefaultValue(defaultGrid)
        }

        fun get(defaultGrid: InvariantDeviceProfile.GridOption): Int {
            val value = super.get()
            return if (value == -1) {
                selectDefaultValue(defaultGrid)
            } else {
                value
            }
        }

        fun set(newValue: Int, defaultGrid: InvariantDeviceProfile.GridOption) {
            if (newValue == selectDefaultValue(defaultGrid)) {
                super.set(-1)
            } else {
                super.set(newValue)
            }
        }
    }

    inner class FloatPref(
        key: String,
        override val defaultValue: Float,
        primaryListener: ChangeListener? = null,
    ) : BasePref<Float>(key, primaryListener) {
        private var currentValue = 0f

        init {
            prefsMap[key] = this
        }

        override fun get(): Float {
            // Fold: a profile being built for the other screen reads that screen's value, uncached
            val building = ScreenScope.isBuilding()
            if (!loaded || building) {
                currentValue = scopedSp.getFloat(key, defaultValue)
                loaded = !building
            }
            return currentValue
        }

        override fun set(newValue: Float) {
            currentValue = newValue
            editSp { putFloat(key, newValue) }
        }

        override fun storedDefault(): Any = defaultValue
    }

    inner class StringSetPref(
        key: String,
        override val defaultValue: Set<String>,
        primaryListener: ChangeListener? = null,
    ) : BasePref<Set<String>>(key, primaryListener) {
        private var currentValue = setOf<String>()

        init {
            prefsMap[key] = this
        }

        override fun get(): Set<String> {
            // Fold: a profile being built for the other screen reads that screen's value, uncached
            val building = ScreenScope.isBuilding()
            if (!loaded || building) {
                currentValue = scopedSp.getStringSet(key, defaultValue)!!
                loaded = !building
            }
            return currentValue
        }

        override fun set(newValue: Set<String>) {
            currentValue = newValue
            editSp { putStringSet(key, newValue) }
        }

        override fun storedDefault(): Any = defaultValue
    }

    inner class FontPref(
        key: String,
        defaultValue: FontCache.Font,
        primaryListener: ChangeListener? = null,
    ) : StringBasedPref<FontCache.Font>(key, defaultValue, primaryListener) {

        override fun parse(stringValue: String): FontCache.Font = runCatching {
            FontCache.Font.fromJsonString(context, stringValue)
        }.getOrDefault(defaultValue)

        override fun stringify(value: FontCache.Font) = value.toJsonString()
    }

    inner class ObjectPref<T>(
        key: String,
        defaultValue: T,
        private val parseFunc: (stringValue: String) -> T,
        private val stringifyFunc: (value: T) -> String,
        primaryListener: ChangeListener? = null,
    ) : StringBasedPref<T>(key, defaultValue, primaryListener) {

        override fun parse(stringValue: String) = parseFunc(stringValue)

        override fun stringify(value: T) = stringifyFunc(value)
    }

    abstract inner class MutableMapPref<K, V>(
        key: String,
        primaryListener: ChangeListener? = null,
    ) : BasePref<Map<K, V>>(key, primaryListener) {

        override val defaultValue = mapOf<K, V>()
        private val valueMap = mutableMapOf<K, V>()

        init {
            val obj = JSONObject(scopedSp.getString(key, "{}")!!)
            obj.keys().forEach {
                valueMap[unflattenKey(it)] = unflattenValue(obj.getString(it))
            }
            @Suppress("LeakingThis")
            prefsMap[key] = this
        }

        override fun get() = HashMap(valueMap)

        override fun set(newValue: Map<K, V>) {
            throw NotImplementedError()
        }

        open fun flattenKey(key: K) = key.toString()
        abstract fun unflattenKey(key: String): K

        open fun flattenValue(value: V) = value.toString()
        abstract fun unflattenValue(value: String): V

        operator fun set(key: K, value: V?) {
            if (value != null) {
                valueMap[key] = value
            } else {
                valueMap.remove(key)
            }
            saveChanges()
        }

        private fun saveChanges() {
            val obj = JSONObject()
            valueMap.entries.forEach { obj.put(flattenKey(it.key), flattenValue(it.value)) }
            editSp { putString(key, obj.toString()) }
        }

        operator fun get(key: K): V? {
            return valueMap[key]
        }

        fun clear() {
            valueMap.clear()
            saveChanges()
        }
    }
}
