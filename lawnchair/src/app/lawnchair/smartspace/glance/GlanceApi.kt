package app.lawnchair.smartspace.glance

import android.content.Context
import android.content.SharedPreferences
import dev.dawnofwar911.core.protocol.GlancePost
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Origami: the open At a Glance cards API. Other apps (Tasker, Home Assistant, …) post
 * and remove cards with a broadcast; see docs/GLANCE_API.md for the contract.
 *
 * Two ways in, each its own receiver:
 * - [GlancePostReceiver] is protected by the launcher's dangerous POST_GLANCE permission. Only an
 *   app that declares it and that the user granted it to can reach it.
 * - [GlanceOpenPostReceiver] is open, but takes a broadcast only when the user turned on
 *   "Allow apps to post" and the broadcast carries the user's key (or, on Android 14+, comes from
 *   an app on the trusted list that shared its identity). This is the one Tasker and Home
 *   Assistant can use, since neither can hold another app's custom permission.
 */
object GlanceApi {
    // Broadcast actions from origami-core (core-protocol GlancePost).
    const val ACTION_POST = GlancePost.ACTION_POST
    const val ACTION_REMOVE = GlancePost.ACTION_REMOVE

    const val EXTRA_KEY = "key"

    const val TAG = "GlanceApi"
}

/**
 * Origami: the open receiver's settings ("Allow apps to post", the user's key, trusted senders),
 * which the receiver must read synchronously. The key is also Enhanced Glance's host key. Posted
 * cards are shown by Enhanced Glance now; Origami only forwards them ([GlancePostReceiver]).
 */
class GlanceCardStore private constructor(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _allowOpen = MutableStateFlow(prefs.getBoolean(KEY_ALLOW_OPEN, false))
    val allowOpen: StateFlow<Boolean> = _allowOpen.asStateFlow()

    private val _trusted = MutableStateFlow(prefs.getString(KEY_TRUSTED, "").orEmpty())
    val trustedPackages: StateFlow<String> = _trusted.asStateFlow()

    private val _key = MutableStateFlow(prefs.getString(KEY_KEY, null) ?: newKey().also { saveKey(it) })
    val key: StateFlow<String> = _key.asStateFlow()

    fun setAllowOpen(allow: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_OPEN, allow).apply()
        _allowOpen.value = allow
    }

    fun setTrustedPackages(value: String) {
        val cleaned = trustedSet(value).joinToString(", ")
        prefs.edit().putString(KEY_TRUSTED, cleaned).apply()
        _trusted.value = cleaned
    }

    fun trustedSet(value: String = _trusted.value): Set<String> = value.split(',', ' ', '\n')
        .map { it.trim() }
        .filter { PACKAGE_NAME.matches(it) }
        .toSet()

    fun regenerateKey() {
        val key = newKey()
        saveKey(key)
        _key.value = key
    }

    private fun saveKey(key: String) {
        prefs.edit().putString(KEY_KEY, key).apply()
    }

    companion object {
        private const val FILE = "fold_glance_api"
        private const val KEY_ALLOW_OPEN = "allow_open"
        private const val KEY_TRUSTED = "trusted_packages"
        private const val KEY_KEY = "key"
        private val PACKAGE_NAME = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")

        @Volatile private var instance: GlanceCardStore? = null

        fun get(context: Context): GlanceCardStore = instance ?: synchronized(this) {
            instance ?: GlanceCardStore(context.applicationContext).also { instance = it }
        }

        /** 20 characters from an unambiguous alphabet, grouped for reading: "k7mq-…". */
        fun newKey(): String {
            val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
            val random = SecureRandom()
            return (1..4).joinToString("-") { buildString { repeat(5) { append(alphabet[random.nextInt(alphabet.length)]) } } }
        }
    }
}
