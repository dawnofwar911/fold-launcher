package app.lawnchair.preferences

import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * Fold Launcher: [delegate] seen from the current screen (see [ScreenScope]). Each read, write
 * and contains() goes to the key [ScreenScope] resolves for the screen in use at that moment;
 * change listeners are told the preference's own key ("x" for a change to "x__inner").
 * With separate settings off this is [delegate] key for key.
 */
class ScopedSharedPreferences(
    val delegate: SharedPreferences,
    private val perScreen: (String) -> Boolean = ScreenScope::isPerScreen,
) : SharedPreferences {

    private fun k(key: String?): String? {
        if (key == null) return null
        return if (ScreenScope.effective() == ScreenScope.Screen.INNER && perScreen(key)) {
            key + ScreenScope.INNER_SUFFIX
        } else {
            key
        }
    }

    override fun getAll(): MutableMap<String, *> {
        val all = delegate.all
        if (ScreenScope.effective() != ScreenScope.Screen.INNER) return all
        val out = HashMap<String, Any?>()
        for ((key, value) in all) {
            if (key.endsWith(ScreenScope.INNER_SUFFIX)) {
                val base = key.removeSuffix(ScreenScope.INNER_SUFFIX)
                if (perScreen(base)) out[base] = value else out[key] = value
            } else if (!perScreen(key)) {
                out[key] = value
            }
        }
        return out
    }

    override fun getString(key: String?, defValue: String?): String? = delegate.getString(k(key), defValue)
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        delegate.getStringSet(k(key), defValues)
    override fun getInt(key: String?, defValue: Int): Int = delegate.getInt(k(key), defValue)
    override fun getLong(key: String?, defValue: Long): Long = delegate.getLong(k(key), defValue)
    override fun getFloat(key: String?, defValue: Float): Float = delegate.getFloat(k(key), defValue)
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = delegate.getBoolean(k(key), defValue)
    override fun contains(key: String?): Boolean = delegate.contains(k(key))

    override fun edit(): SharedPreferences.Editor = ScopedEditor(delegate.edit())

    private val wrappers = ConcurrentHashMap<SharedPreferences.OnSharedPreferenceChangeListener,
        SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        val wrapper = wrappers.getOrPut(listener) {
            SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                listener.onSharedPreferenceChanged(this@ScopedSharedPreferences, key?.let(ScreenScope::baseKeyOf))
            }
        }
        delegate.registerOnSharedPreferenceChangeListener(wrapper)
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        wrappers.remove(listener)?.let { delegate.unregisterOnSharedPreferenceChangeListener(it) }
    }

    private inner class ScopedEditor(private val editor: SharedPreferences.Editor) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?) = apply { editor.putString(k(key), value) }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { editor.putStringSet(k(key), values) }
        override fun putInt(key: String?, value: Int) = apply { editor.putInt(k(key), value) }
        override fun putLong(key: String?, value: Long) = apply { editor.putLong(k(key), value) }
        override fun putFloat(key: String?, value: Float) = apply { editor.putFloat(k(key), value) }
        override fun putBoolean(key: String?, value: Boolean) = apply { editor.putBoolean(k(key), value) }
        override fun remove(key: String?) = apply { editor.remove(k(key)) }
        override fun clear() = apply { editor.clear() }
        override fun commit(): Boolean = editor.commit()
        override fun apply() = editor.apply()
    }
}
