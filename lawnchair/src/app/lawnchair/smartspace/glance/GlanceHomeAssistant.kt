package app.lawnchair.smartspace.glance

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import android.widget.Toast
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: house-wide Now Playing from Home Assistant. Every `media_player.*` entity that is
 * playing (or paused in the last [PAUSED_KEEP_MS]) becomes a Now Playing card under the phone's
 * own, with play/pause and next buttons that call the media_player services.
 *
 * The connection is the user's own Home Assistant URL and long-lived access token, kept encrypted
 * by [HomeAssistantCredentials]; the token only ever goes to that Home Assistant, never in a log
 * line. Polls only while the home screen is visible: every [ACTIVE_POLL_MS] while something plays,
 * backing off to [IDLE_POLL_MAX_MS] when nothing does and further when Home Assistant can't be
 * reached. Everything fails quietly (logged under [TAG]): no card is better than a crash.
 */
object GlanceHomeAssistant {
    const val TAG = "FoldGlance"

    const val ACTIVE_POLL_MS = 15_000L
    private const val IDLE_POLL_MAX_MS = 60_000L
    private const val FAIL_POLL_BASE_MS = 30_000L
    private const val FAIL_POLL_MAX_MS = 5 * 60_000L
    const val PAUSED_KEEP_MS = 10 * 60_000L
    private const val MAX_CARDS = 3
    private const val TIMEOUT_MS = 10_000
    private const val MAX_BODY_BYTES = 8 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 1024 * 1024
    private const val IMAGE_TARGET_PX = 192
    private const val IMAGE_RETRY_MS = 5 * 60_000L
    private const val MAX_IMAGES = 12
    private const val PRESS_DEBOUNCE_MS = 800L

    /** media_player supported_features bits (homeassistant.components.media_player.MediaPlayerEntityFeature). */
    const val FEATURE_PAUSE = 1
    const val FEATURE_NEXT_TRACK = 32
    const val FEATURE_PLAY = 16384

    const val HA_APP_PACKAGE = "io.homeassistant.companion.android"

    /**
     * Only the attributes the cards need, for every media player, in one small answer instead of
     * every entity in the house. /api/template needs an admin token; without one we fall back to
     * /api/states.
     */
    private const val MEDIA_TEMPLATE =
        "{%- set ns = namespace(o=[]) -%}" +
            "{%- for s in states.media_player -%}{%- set a = s.attributes -%}" +
            "{%- set ns.o = ns.o + [{\"entity_id\": s.entity_id, \"state\": s.state, " +
            "\"last_changed\": s.last_changed.isoformat(), \"attributes\": {" +
            "\"friendly_name\": a.friendly_name | default(none), " +
            "\"media_title\": a.media_title | default(none), " +
            "\"media_artist\": a.media_artist | default(none), " +
            "\"app_name\": a.app_name | default(none), " +
            "\"entity_picture\": a.entity_picture | default(none), " +
            "\"supported_features\": a.supported_features | default(0), " +
            "\"group_members\": (a.group_members | default([])) | list}}] -%}" +
            "{%- endfor -%}{{ ns.o | tojson }}"

    /** Words in a speaker group's name; a group playing something beats its members playing the same. */
    private val GROUP_WORDS = listOf("group", "everywhere", "upstairs", "downstairs", "whole", "all ", "house", "speakers", "tvs", "tv's")

    data class Player(
        val entityId: String,
        val name: String,
        val state: String,
        val title: String?,
        val artist: String?,
        val app: String?,
        val picture: String?,
        val features: Int,
        val groupMembers: List<String>,
        val lastChanged: Long?,
    ) {
        val playing get() = state == "playing"
        val paused get() = state == "paused"

        /** What the card's headline shows: the track, else the app (Netflix on a TV). */
        val displayTitle: String? get() = title ?: app

        val canPause get() = features and FEATURE_PAUSE != 0
        val canPlay get() = features and FEATURE_PLAY != 0
        val canNext get() = features and FEATURE_NEXT_TRACK != 0
    }

    /** A media_player service a Glance button calls for [entityId]. */
    data class Call(val entityId: String, val service: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Nudged after a button press so the cards catch up straight away instead of at the next poll. */
    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Every media player seen in the last answer (entity id to name), for "Devices to ignore". */
    private val _discovered = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val discovered: StateFlow<List<Pair<String, String>>> = _discovered.asStateFlow()

    /** Last connection check for settings: null unknown, true reached, false couldn't. */
    private val _reachable = MutableStateFlow<Boolean?>(null)
    val reachable: StateFlow<Boolean?> = _reachable.asStateFlow()

    /** Whether /api/template works with this token (null until tried). */
    @Volatile private var templateWorks: Boolean? = null

    /** When we first saw each player paused, for players whose last_changed can't be read. */
    private val pausedSeenAt = ConcurrentHashMap<String, Long>()

    // --- settings ---

    data class Settings(
        val config: HomeAssistantCredentials.Config?,
        val include: Boolean,
        val ignored: Set<String>,
        val allowed: Set<String>,
    ) {
        fun isIgnored(p: Player): Boolean = p.entityId in ignored || (isYoto(p) && p.entityId !in allowed)
    }

    /** Clara's Yoto and any other Yoto player are left out until the user un-ignores them. */
    fun isYoto(p: Player): Boolean = isYoto(p.entityId, p.name)

    fun isYoto(entityId: String, name: String): Boolean =
        "yoto" in name.lowercase(Locale.ROOT) || "yoto" in entityId.lowercase(Locale.ROOT)

    // --- the live cards ---

    /**
     * The house's players to show (already filtered, deduped and sorted, artwork not loaded),
     * updated while the home screen is visible. Emits an empty list when HA isn't set up or the
     * setting is off; keeps its last answer while the home screen is hidden.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun players(context: Context): Flow<List<Player>> {
        val app = context.applicationContext
        val prefs = PreferenceManager2.getInstance(app)
        val credentials = HomeAssistantCredentials.get(app)
        return combine(
            credentials.config,
            prefs.smartspaceHouseNowPlaying.get(),
            prefs.smartspaceHouseHomeAssistant.get(),
            prefs.smartspaceHouseIgnored.get(),
            prefs.smartspaceHouseAllowed.get(),
        ) { config, include, source, ignored, allowed -> Settings(config, include && source, ignored, allowed) }
            .distinctUntilChanged()
            .flatMapLatest { settings ->
                if (settings.config == null || !settings.config.complete || !settings.include) {
                    flowOf(emptyList<Player>())
                } else {
                    LauncherVisibility.visible.flatMapLatest { visible ->
                        if (visible) poll(app, settings) else emptyFlow<List<Player>>()
                    }
                }
            }
            .catch {
                Log.w(TAG, "House Now Playing stopped: ${it.javaClass.simpleName}")
                emit(emptyList())
            }
    }

    private fun poll(context: Context, settings: Settings): Flow<List<Player>> = flow {
        val config = settings.config ?: return@flow
        var idlePolls = 0
        var failures = 0
        var last: List<Player> = emptyList()
        while (true) {
            val wait: Long
            val players = try {
                fetchPlayers(context, config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Home Assistant unavailable: ${describe(e)}")
                null
            }
            if (players != null) {
                failures = 0
                val shown = select(players, settings::isIgnored, System.currentTimeMillis())
                last = shown
                emit(shown)
                if (shown.isNotEmpty()) {
                    idlePolls = 0
                    wait = ACTIVE_POLL_MS
                } else {
                    idlePolls++
                    wait = min(IDLE_POLL_MAX_MS, ACTIVE_POLL_MS shl min(idlePolls - 1, 3))
                }
            } else {
                failures++
                // One missed answer keeps the cards; after that they go rather than go stale.
                if (failures >= 2 && last.isNotEmpty()) {
                    last = emptyList()
                    emit(emptyList())
                }
                wait = min(FAIL_POLL_MAX_MS, FAIL_POLL_BASE_MS shl min(failures - 1, 4))
            }
            withTimeoutOrNull(wait) { refresh.first() }
        }
    }

    /** One look at Home Assistant for settings: fills [discovered] and [reachable]. */
    suspend fun check(context: Context) {
        val config = HomeAssistantCredentials.get(context).config.value?.takeIf { it.complete } ?: run {
            _reachable.value = null
            return
        }
        try {
            fetchPlayers(context.applicationContext, config)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Home Assistant check failed: ${describe(e)}")
        }
    }

    // --- network ---

    private suspend fun fetchPlayers(context: Context, config: HomeAssistantCredentials.Config): List<Player> =
        withContext(Dispatchers.IO) {
            val players = try {
                if (templateWorks != false) {
                    try {
                        parse(request(config, "POST", "/api/template", JSONObject().put("template", MEDIA_TEMPLATE).toString()))
                            .also { templateWorks = true }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // 401 is a bad token and anything else not HTTP is the network: /api/states fares no
                        // better. 400/403/404 (no template API for this token) or an odd answer: use /api/states.
                        if (e is HttpException && e.code !in setOf(400, 403, 404)) throw e
                        if (e is IOException && e !is HttpException) throw e
                        Log.d(TAG, "Template API unusable (${describe(e)}); using /api/states")
                        templateWorks = false
                        parse(request(config, "GET", "/api/states", null))
                    }
                } else {
                    parse(request(config, "GET", "/api/states", null))
                }
            } catch (e: Exception) {
                if (e !is CancellationException) _reachable.value = false
                throw e
            }
            _reachable.value = true
            _discovered.value = players
                .map { it.entityId to it.name }
                .sortedBy { it.second.lowercase(Locale.ROOT) }
            players
        }

    class HttpException(val code: Int) : IOException("HTTP $code")

    private fun request(config: HomeAssistantCredentials.Config, method: String, path: String, body: String?): String {
        val connection = URL(config.baseUrl + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            // A redirect could carry the token to another host; Home Assistant doesn't redirect its API.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer ${config.token}")
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw HttpException(code)
            return connection.inputStream.use { readCapped(it, MAX_BODY_BYTES) }?.toString(Charsets.UTF_8)
                ?: throw IOException("answer too large")
        } finally {
            connection.disconnect()
        }
    }

    private fun readCapped(input: java.io.InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > max) return null
        }
        return out.toByteArray()
    }

    private fun describe(e: Exception): String =
        if (e is HttpException) "HTTP ${e.code}" else e.javaClass.simpleName

    /** Media players from /api/states (every entity) or the template answer (media players only). */
    fun parse(json: String): List<Player> {
        val array = JSONArray(json)
        val out = ArrayList<Player>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("entity_id")
            if (!id.startsWith("media_player.")) continue
            val a = o.optJSONObject("attributes") ?: JSONObject()
            val members = a.optJSONArray("group_members")?.let { m ->
                (0 until m.length()).mapNotNull { j -> m.optString(j).takeIf { it.isNotBlank() && it != "null" } }
            } ?: emptyList()
            out += Player(
                entityId = id,
                name = a.text("friendly_name") ?: id.removePrefix("media_player."),
                state = o.optString("state"),
                title = a.text("media_title"),
                artist = a.text("media_artist"),
                app = a.text("app_name"),
                picture = a.text("entity_picture"),
                features = a.optInt("supported_features", 0),
                groupMembers = members,
                lastChanged = GlanceNet.parseInstant(o.optString("last_changed")),
            )
        }
        return out
    }

    private fun JSONObject.text(key: String): String? =
        if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }

    // --- choosing what to show ---

    /**
     * Playing players, and paused ones for [PAUSED_KEEP_MS], minus ignored ones; one card per TV
     * when several integrations expose it, one per track when a speaker group and its members play
     * the same thing (the group wins); playing first, most recent first.
     */
    fun select(players: List<Player>, ignored: (Player) -> Boolean, now: Long): List<Player> {
        val pausedIds = players.filter { it.paused }.map { it.entityId }.toSet()
        pausedSeenAt.keys.retainAll(pausedIds)
        val live = players.filter { p ->
            when {
                p.displayTitle == null || ignored(p) -> false
                p.playing -> true
                p.paused -> {
                    val since = p.lastChanged ?: pausedSeenAt.getOrPut(p.entityId) { now }
                    now - since <= PAUSED_KEEP_MS
                }
                else -> false
            }
        }
        // The same device through several integrations (Sony K-55XR80 as three entities).
        val perDevice = live.groupBy { deviceKey(it.name) }.values.map { same -> same.maxBy { richness(it) } }
        // The same track on a group and its members.
        val withTitle = perDevice.filter { it.title != null }.groupBy { contentKey(it) }.values.map { pickGroup(it) }
        val appOnly = perDevice.filter { it.title == null }
        return (withTitle + appOnly)
            .sortedWith(compareByDescending<Player> { it.playing }.thenByDescending { it.lastChanged ?: 0L })
            .take(MAX_CARDS)
    }

    /** "Living Room TV Television", "Living Room TV 3" and "Living Room TV" are one TV. */
    fun deviceKey(name: String): String {
        var key = name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == ' ' }.trim()
        repeat(3) {
            key = key.removeSuffix(" television").trimEnd().replace(Regex("\\s+\\d+$"), "").trimEnd()
        }
        return key.replace(" ", "")
    }

    private fun contentKey(p: Player) = normalize(p.title) + "\u0000" + normalize(p.artist)

    private fun richness(p: Player): Int =
        (if (p.playing) 8 else 0) + (if (p.title != null) 4 else 0) + (if (p.picture != null) 2 else 0) +
            (if (p.canNext) 1 else 0)

    private fun pickGroup(same: List<Player>): Player {
        if (same.size == 1) return same[0]
        val ids = same.map { it.entityId }.toSet()
        return same.maxWith(
            compareBy<Player> { it.playing }
                .thenBy { p -> p.groupMembers.count { it in ids && it != p.entityId } }
                .thenBy { p -> GROUP_WORDS.any { it in p.name.lowercase(Locale.ROOT) + " " } }
                .thenBy { it.groupMembers.size }
                .thenByDescending { it.name.length },
        )
    }

    fun normalize(text: CharSequence?): String =
        text?.toString()?.lowercase(Locale.ROOT)?.filter { it.isLetterOrDigit() }.orEmpty()

    /** True when [p] shows the same track as the phone's own media session. */
    fun sameAsPhone(p: Player, phoneTitle: CharSequence?, phoneArtist: CharSequence?): Boolean {
        val t = normalize(phoneTitle)
        if (t.isEmpty() || normalize(p.title) != t) return false
        val a = normalize(phoneArtist)
        val pa = normalize(p.artist)
        return a.isEmpty() || pa.isEmpty() || a == pa || a.contains(pa) || pa.contains(a)
    }

    // --- buttons ---

    private var lastPressKey: Call? = null
    private var lastPressAt = 0L

    /** A tap on a play/pause or next button. Main thread. */
    fun press(context: Context, call: Call) {
        val now = SystemClock.elapsedRealtime()
        if (call == lastPressKey && now - lastPressAt < PRESS_DEBOUNCE_MS) return
        lastPressKey = call
        lastPressAt = now
        val app = context.applicationContext
        val config = HomeAssistantCredentials.get(app).config.value?.takeIf { it.complete } ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    request(
                        config,
                        "POST",
                        "/api/services/media_player/${call.service}",
                        JSONObject().put("entity_id", call.entityId).toString(),
                    )
                    true
                } catch (e: Exception) {
                    Log.w(TAG, "media_player.${call.service} failed: ${describe(e)}")
                    false
                }
            }
            if (ok) {
                refresh.tryEmit(Unit)
            } else {
                runCatching { Toast.makeText(app, R.string.glance_button_failed_home_assistant, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    // --- artwork ---

    private val images = object : LinkedHashMap<String, Icon>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Icon>?) = size > MAX_IMAGES
    }
    private val imageFailedAt = ConcurrentHashMap<String, Long>()

    /** Artwork already loaded for [picture], without touching the network. */
    fun cachedArt(config: HomeAssistantCredentials.Config?, picture: String?): Icon? {
        val url = config?.let { artUrl(it, picture) } ?: return null
        return synchronized(images) { images[url] }
    }

    /** The player's artwork, fetched with the token only from the user's own Home Assistant. */
    suspend fun art(config: HomeAssistantCredentials.Config?, picture: String?): Icon? {
        if (config == null) return null
        val url = artUrl(config, picture) ?: return null
        synchronized(images) { images[url] }?.let { return it }
        imageFailedAt[url]?.let { if (System.currentTimeMillis() - it < IMAGE_RETRY_MS) return null }
        return withContext(Dispatchers.IO) {
            try {
                val token = config.token.takeIf { sameOrigin(config.baseUrl, url) }
                val bitmap = downloadImage(url, token)?.let { decode(it) }
                if (bitmap == null) {
                    imageFailedAt[url] = System.currentTimeMillis()
                    null
                } else {
                    Icon.createWithBitmap(bitmap).also { icon -> synchronized(images) { images[url] = icon } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Artwork unavailable: ${describe(e)}")
                imageFailedAt[url] = System.currentTimeMillis()
                null
            }
        }
    }

    private fun artUrl(config: HomeAssistantCredentials.Config, picture: String?): String? {
        val p = picture?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            p.startsWith("https://") || p.startsWith("http://") -> p
            p.startsWith("/") -> config.baseUrl + p
            else -> null
        }
    }

    private fun sameOrigin(base: String, url: String): Boolean {
        val a = runCatching { Uri.parse(base) }.getOrNull() ?: return false
        val b = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && a.port == b.port
    }

    private fun downloadImage(url: String, token: String?): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            // Never follow a redirect carrying the token; public artwork may redirect freely.
            connection.instanceFollowRedirects = token == null
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { readCapped(it, MAX_IMAGE_BYTES) }
        } finally {
            connection.disconnect()
        }
    }

    internal fun configChanged(config: HomeAssistantCredentials.Config?) {
        templateWorks = null
        _reachable.value = null
        if (config == null) _discovered.value = emptyList()
        synchronized(images) { images.clear() }
        imageFailedAt.clear()
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= IMAGE_TARGET_PX && bounds.outHeight / (sample * 2) >= IMAGE_TARGET_PX) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

/**
 * Fold Launcher: the user's Home Assistant URL and long-lived access token (Profile → Security →
 * Long-lived access tokens), encrypted with a Keystore key in no-backup storage.
 */
class HomeAssistantCredentials private constructor(context: Context) {

    data class Config(val baseUrl: String, val token: String) {
        val complete get() = baseUrl.isNotEmpty() && token.isNotEmpty()
        override fun toString() = "Config(complete=$complete)"
    }

    private val dir = File(context.noBackupFilesDir, "home_assistant").apply { mkdirs() }
    private val file = File(dir, "credentials.bin")

    private val _config = MutableStateFlow(load())
    val config: StateFlow<Config?> = _config.asStateFlow()

    init {
        GlanceHomeAssistant.configChanged(_config.value)
    }

    /** "••••abcd" for settings; never the whole token. */
    fun maskedToken(): String? = _config.value?.token?.takeIf { it.isNotEmpty() }?.let { "••••" + it.takeLast(4) }

    @Synchronized
    fun save(baseUrl: String?, token: String?) {
        val current = _config.value
        val url = baseUrl?.let { cleanUrl(it) } ?: current?.baseUrl.orEmpty()
        val tok = token?.trim()?.takeIf { it.isNotEmpty() } ?: current?.token.orEmpty()
        val json = JSONObject().put("baseUrl", url).put("token", tok)
        runCatching { file.writeBytes(encrypt(json.toString().toByteArray(Charsets.UTF_8))) }
            .onFailure { Log.d(GlanceHomeAssistant.TAG, "Couldn't save Home Assistant settings: ${it.javaClass.simpleName}") }
        val config = Config(url, tok).takeIf { it.baseUrl.isNotEmpty() || it.token.isNotEmpty() }
        GlanceHomeAssistant.configChanged(config)
        _config.value = config
    }

    @Synchronized
    fun clear() {
        file.delete()
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        GlanceHomeAssistant.configChanged(null)
        _config.value = null
    }

    private fun load(): Config? {
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(String(decrypt(file.readBytes()), Charsets.UTF_8))
            Config(json.optString("baseUrl"), json.optString("token"))
        }.onFailure { Log.d(GlanceHomeAssistant.TAG, "Stored Home Assistant settings unreadable: ${it.javaClass.simpleName}") }
            .getOrNull()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun key(): SecretKey {
        val keyStore = keyStore()
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        return byteArrayOf(FORMAT_VERSION, iv.size.toByte()) + iv + cipher.doFinal(plain)
    }

    private fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 2 && blob[0] == FORMAT_VERSION)
        val ivSize = blob[1].toInt()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob.copyOfRange(2, 2 + ivSize)))
        return cipher.doFinal(blob, 2 + ivSize, blob.size - 2 - ivSize)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "fold_home_assistant_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1

        /**
         * "homeassistant.local:8123/" → "https://homeassistant.local:8123"; "http://…" is kept for a
         * local address. Paths after the host are dropped (the API lives at the root). Blank clears.
         */
        fun cleanUrl(raw: String): String {
            val text = raw.trim()
            if (text.isEmpty()) return ""
            val withScheme = if (text.contains("://")) text else "https://$text"
            val uri = runCatching { Uri.parse(withScheme) }.getOrNull() ?: return ""
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host
            if ((scheme != "https" && scheme != "http") || host.isNullOrBlank()) return ""
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return "$scheme://$host$port"
        }

        @Volatile private var instance: HomeAssistantCredentials? = null

        fun get(context: Context): HomeAssistantCredentials = instance ?: synchronized(this) {
            instance ?: HomeAssistantCredentials(context.applicationContext).also { instance = it }
        }
    }
}
