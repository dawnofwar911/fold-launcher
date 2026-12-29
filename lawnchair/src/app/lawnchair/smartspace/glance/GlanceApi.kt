package app.lawnchair.smartspace.glance

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import dev.dawnofwar911.core.protocol.GlancePost
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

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
    // Broadcast actions and permission suffix from origami-core (core-protocol GlancePost);
    // the extras keys below stay Origami's own.
    const val ACTION_POST = GlancePost.ACTION_POST
    const val ACTION_REMOVE = GlancePost.ACTION_REMOVE
    const val PERMISSION_SUFFIX = GlancePost.PERMISSION_SUFFIX

    const val EXTRA_ID = "id"
    const val EXTRA_TITLE = "title"
    const val EXTRA_SUBTITLE = "subtitle"
    const val EXTRA_ICON = "icon"
    const val EXTRA_PRIORITY = "priority"
    const val EXTRA_EXPIRES_IN_S = "expires_in_s"
    const val EXTRA_TAP_URI = "tap_uri"
    const val EXTRA_KEY = "key"

    const val SCORE_LOW = 2f
    const val SCORE_NORMAL = 6f
    const val SCORE_HIGH = 10.3f

    const val MAX_CARDS = 10
    const val MAX_ID = 64
    const val MAX_TITLE = 60
    const val MAX_SUBTITLE = 80
    const val MAX_EXPIRES_S = 7L * 24 * 60 * 60

    /** Icon names a sender may use; anything else gets the generic card icon. */
    val ICON_NAMES = listOf("info", "event", "timer", "flight", "parcel", "alarm", "headphones", "ticket", "home", "bell")

    data class Card(
        val id: String,
        val title: String,
        val subtitle: String?,
        val icon: String?,
        val score: Float,
        /** Epoch millis, or null to stay until removed. */
        val expiresAt: Long?,
        val tapUri: String?,
        val postedAt: Long,
        /** Up to two buttons (action1_* / action2_*) that POST to an https url. */
        val buttons: List<GlanceButton> = emptyList(),
    )

    fun scoreFor(priority: String?): Float = when (priority?.trim()?.lowercase()) {
        "low" -> SCORE_LOW
        "high" -> SCORE_HIGH
        else -> SCORE_NORMAL
    }

    /** Reads a card from a GLANCE_POST broadcast's extras, or null with the reason logged. */
    fun cardFrom(extras: Bundle?, now: Long): Card? {
        if (extras == null) return null
        val id = extras.text(EXTRA_ID)?.take(MAX_ID)
        val title = extras.text(EXTRA_TITLE)?.take(MAX_TITLE)
        if (id.isNullOrBlank() || title.isNullOrBlank()) {
            Log.d(TAG, "GLANCE_POST needs both id and title")
            return null
        }
        val expiresIn = extras.number(EXTRA_EXPIRES_IN_S)?.coerceIn(1, MAX_EXPIRES_S)
        return Card(
            id = id,
            title = title,
            subtitle = extras.text(EXTRA_SUBTITLE)?.take(MAX_SUBTITLE)?.takeIf { it.isNotBlank() },
            icon = extras.text(EXTRA_ICON)?.lowercase()?.takeIf { it in ICON_NAMES },
            score = scoreFor(extras.text(EXTRA_PRIORITY)),
            expiresAt = expiresIn?.let { now + it * 1000 },
            tapUri = extras.text(EXTRA_TAP_URI)?.takeIf { it.isNotBlank() },
            postedAt = now,
            buttons = GlanceButtons.from(extras),
        )
    }

    // Tasker and Home Assistant send numbers as Int, Long or String; accept them all.
    @Suppress("DEPRECATION")
    private fun Bundle.text(key: String): String? = get(key)?.toString()?.trim()

    @Suppress("DEPRECATION")
    private fun Bundle.number(key: String): Long? = when (val v = get(key)) {
        is Number -> v.toLong()
        is String -> v.trim().toDoubleOrNull()?.toLong()
        else -> null
    }

    const val TAG = "GlanceApi"
}

/**
 * Origami: the cards other apps posted, kept in SharedPreferences so they survive a
 * restart until they expire or are removed. Also holds the open receiver's settings, which the
 * receiver must read synchronously.
 */
class GlanceCardStore private constructor(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _cards = MutableStateFlow(load())
    val cards: StateFlow<List<GlanceApi.Card>> = _cards.asStateFlow()

    private val _allowOpen = MutableStateFlow(prefs.getBoolean(KEY_ALLOW_OPEN, false))
    val allowOpen: StateFlow<Boolean> = _allowOpen.asStateFlow()

    private val _trusted = MutableStateFlow(prefs.getString(KEY_TRUSTED, "").orEmpty())
    val trustedPackages: StateFlow<String> = _trusted.asStateFlow()

    private val _key = MutableStateFlow(prefs.getString(KEY_KEY, null) ?: newKey().also { saveKey(it) })
    val key: StateFlow<String> = _key.asStateFlow()

    @Synchronized
    fun post(card: GlanceApi.Card) {
        val kept = _cards.value.filter { it.id != card.id && !it.expired(card.postedAt) }
        // Newest wins when full.
        save((kept + card).takeLast(GlanceApi.MAX_CARDS))
    }

    @Synchronized
    fun remove(id: String) {
        save(_cards.value.filter { it.id != id })
    }

    @Synchronized
    fun clear() = save(emptyList())

    @Synchronized
    fun pruneExpired(now: Long) {
        val live = _cards.value.filter { !it.expired(now) }
        if (live.size != _cards.value.size) save(live)
    }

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

    private fun GlanceApi.Card.expired(now: Long) = expiresAt != null && expiresAt <= now

    private fun save(cards: List<GlanceApi.Card>) {
        val array = JSONArray()
        cards.forEach { c ->
            array.put(
                JSONObject()
                    .put("id", c.id)
                    .put("title", c.title)
                    .putOpt("subtitle", c.subtitle)
                    .putOpt("icon", c.icon)
                    .put("score", c.score.toDouble())
                    .putOpt("expiresAt", c.expiresAt)
                    .putOpt("tapUri", c.tapUri)
                    .put("postedAt", c.postedAt)
                    .apply { if (c.buttons.isNotEmpty()) put("buttons", GlanceButtons.toJson(c.buttons)) },
            )
        }
        prefs.edit().putString(KEY_CARDS, array.toString()).apply()
        _cards.value = cards
    }

    private fun load(): List<GlanceApi.Card> = runCatching {
        val array = JSONArray(prefs.getString(KEY_CARDS, "[]"))
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            GlanceApi.Card(
                id = o.getString("id"),
                title = o.getString("title"),
                subtitle = o.optString("subtitle").takeIf { o.has("subtitle") },
                icon = o.optString("icon").takeIf { o.has("icon") },
                score = o.getDouble("score").toFloat(),
                expiresAt = if (o.has("expiresAt")) o.getLong("expiresAt") else null,
                tapUri = o.optString("tapUri").takeIf { o.has("tapUri") },
                postedAt = o.getLong("postedAt"),
                buttons = GlanceButtons.fromJson(o.optJSONArray("buttons")),
            )
        }
    }.getOrElse {
        Log.w(GlanceApi.TAG, "Dropping unreadable posted cards", it)
        emptyList()
    }

    companion object {
        private const val FILE = "fold_glance_api"
        private const val KEY_CARDS = "cards"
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
