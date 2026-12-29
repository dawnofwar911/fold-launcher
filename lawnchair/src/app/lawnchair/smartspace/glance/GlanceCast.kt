package app.lawnchair.smartspace.glance

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.googlehome.CastChannel
import app.lawnchair.smartspace.glance.googlehome.CastDiscovery
import app.lawnchair.smartspace.glance.googlehome.GoogleHomeCredentials
import app.lawnchair.smartspace.provider.GoogleHomeTimerProvider
import com.android.launcher3.R
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: house-wide Now Playing straight from Google Cast receivers on the home Wi-Fi
 * (Nest speakers and displays, Chromecast / Google TV / TVs with Chromecast built in, speaker
 * groups). No sign-in and no Home Assistant: receivers are found with mDNS (`_googlecast._tcp`,
 * [CastDiscovery]) and each one gets a local Cast v2 connection ([CastChannel]) that follows its
 * running app and media status, pushed by the receiver as it changes.
 *
 * Connections are only open while the home screen is visible ([LauncherVisibility]) and are closed
 * within about a second of it being hidden; they reconnect with backoff. Names come from the
 * Google Home sign-in's home graph when there is one, else the receiver's own mDNS name. Every
 * failure is logged under [TAG] and swallowed: no card is better than a crash.
 */
object GlanceCast {
    const val TAG = "FoldGlance"

    private const val SENDER_ID = "sender-0"
    private const val READ_TICK_MS = 1_000
    private const val PING_EVERY_MS = 5_000L
    private const val DEAD_AFTER_MS = 20_000L
    private const val DISCOVERY_WINDOW_MS = 3_000L
    private const val REDISCOVER_MS = 5 * 60_000L
    private const val EMPTY_RETRY_BASE_MS = 30_000L
    private const val EMPTY_RETRY_MAX_MS = 10 * 60_000L
    private const val NO_PERMISSION_RETRY_MS = 60_000L
    private const val RECONNECT_BASE_MS = 5_000L
    private const val RECONNECT_MAX_MS = 2 * 60_000L
    private const val STABLE_CONNECTION_MS = 30_000L
    private const val MISSED_ROUNDS_BEFORE_DROP = 3
    private const val HIDDEN_FORGET_MS = 10 * 60_000L
    private const val TICK_MS = 30_000L
    private const val PRESS_DEBOUNCE_MS = 800L
    const val PAUSED_KEEP_MS = 10 * 60_000L
    const val MAX_CARDS = 3

    /** Cast media commands bitmask (chrome.cast.media / supportedMediaCommands). */
    private const val CMD_PAUSE = 1L
    private const val CMD_QUEUE_NEXT = 64L

    /** The idle "Backdrop" / ambient screen of a Chromecast or Nest Hub isn't something playing. */
    private val IDLE_APPS = setOf("E8C28D3C", "00000000-0000-0000-0000-000000000000")

    /** Prefix on Cast device ids in "Devices to ignore", next to Home Assistant entity ids. */
    const val ID_PREFIX = "cast:"

    data class Player(
        /** "cast:<mDNS id>" */
        val id: String,
        val deviceName: String,
        val isGroup: Boolean,
        val app: String?,
        val statusText: String?,
        /** Null when the running app has no media namespace (shown by app name only). */
        val playerState: String?,
        val title: String?,
        val artist: String?,
        val imageUrl: String?,
        val mediaSessionId: Int?,
        val transportId: String?,
        val commands: Long,
        /** Wall clock time it was first seen paused, while paused. */
        val pausedSince: Long?,
        val updatedAt: Long,
    ) {
        val hasMedia get() = playerState != null
        val playing get() = playerState == "PLAYING" || playerState == "BUFFERING" || (!hasMedia && app != null)
        val paused get() = playerState == "PAUSED"

        /** What the card's headline shows: the track, else the app (Netflix on a TV). */
        val displayTitle: String? get() = title ?: app

        val canPause get() = hasMedia && mediaSessionId != null && commands and CMD_PAUSE != 0L
        val canPlay get() = hasMedia && mediaSessionId != null
        val canNext get() = hasMedia && mediaSessionId != null && commands and CMD_QUEUE_NEXT != 0L
    }

    enum class Command { PLAY, PAUSE, NEXT }

    /** A Glance button press for one receiver. */
    data class Call(val id: String, val command: Command)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requestIds = AtomicInteger(1)

    /** What each connected receiver is doing now, by [Player.id]; only receivers running an app. */
    private val states = MutableStateFlow<Map<String, Player>>(emptyMap())

    /** Open connections by [Player.id], for the buttons. */
    private val channels = ConcurrentHashMap<String, CastChannel>()

    /** Every Cast receiver seen (id to name), for "Devices to ignore". */
    private val _discovered = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val discovered: StateFlow<List<Pair<String, String>>> = _discovered.asStateFlow()

    @Volatile private var hiddenAt = 0L

    @Volatile private var shared: Flow<List<Player>>? = null

    /** One discovery helper for the process (it owns a thread). */
    @Volatile private var discoveryInstance: CastDiscovery? = null

    private fun discovery(app: Context): CastDiscovery = discoveryInstance ?: synchronized(this) {
        discoveryInstance ?: CastDiscovery(app.applicationContext).also { discoveryInstance = it }
    }

    // --- settings ---

    private data class Settings(
        val include: Boolean,
        val cast: Boolean,
        val ignored: Set<String>,
        val allowed: Set<String>,
    ) {
        fun isIgnored(p: Player): Boolean =
            p.id in ignored || (GlanceHomeAssistant.isYoto(p.id, p.deviceName) && p.id !in allowed)
    }

    // --- the live cards ---

    /**
     * The house's Cast receivers to show (filtered, deduped, sorted, at most [MAX_CARDS]), updated
     * while the home screen is visible; one engine however many collectors. Empty when the setting
     * is off; keeps its last answer while the home screen is hidden.
     */
    fun players(context: Context): Flow<List<Player>> = shared ?: synchronized(this) {
        shared ?: build(context.applicationContext).also { shared = it }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun build(app: Context): Flow<List<Player>> {
        val prefs = PreferenceManager2.getInstance(app)
        return combine(
            prefs.smartspaceHouseNowPlaying.get(),
            prefs.smartspaceHouseCast.get(),
            prefs.smartspaceHouseIgnored.get(),
            prefs.smartspaceHouseAllowed.get(),
        ) { include, cast, ignored, allowed -> Settings(include, cast, ignored, allowed) }
            .distinctUntilChanged()
            .flatMapLatest { settings ->
                if (!settings.include || !settings.cast) {
                    flowOf(emptyList<Player>())
                } else {
                    LauncherVisibility.visible.flatMapLatest { visible ->
                        if (visible) live(app, settings) else hidden()
                    }
                }
            }
            .catch {
                if (it is CancellationException) throw it
                Log.w(TAG, "Cast Now Playing stopped: ${it.javaClass.simpleName}")
                emit(emptyList())
            }
            .distinctUntilChanged()
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    }

    private fun hidden(): Flow<List<Player>> = flow {
        hiddenAt = SystemClock.elapsedRealtime()
    }

    private fun live(app: Context, settings: Settings): Flow<List<Player>> = channelFlow {
        // Long gone from the home screen: what was playing then says nothing about now.
        if (hiddenAt != 0L && SystemClock.elapsedRealtime() - hiddenAt > HIDDEN_FORGET_MS) states.value = emptyMap()
        launch(Dispatchers.IO) {
            try {
                engine(app)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cast engine stopped: ${e.javaClass.simpleName}")
            }
        }
        val ticker = flow {
            while (true) {
                emit(Unit)
                delay(TICK_MS)
            }
        }
        combine(states, ticker) { map, _ -> select(map.values.toList(), settings::isIgnored, System.currentTimeMillis()) }
            .collect { send(it) }
    }

    /** Discovery and one connection per receiver, until cancelled (home screen hidden or setting off). */
    private suspend fun engine(app: Context) = coroutineScope {
        val discovery = discovery(app)
        val sessions = HashMap<String, Pair<CastDiscovery.CastService, Job>>()
        val missed = HashMap<String, Int>()
        var emptyRounds = 0
        try {
            while (isActive) {
                if (!GoogleHomeTimerProvider.hasLocalNetworkPermission(app)) {
                    Log.d(TAG, "Cast: no local network permission")
                    delay(NO_PERMISSION_RETRY_MS)
                    continue
                }
                val services = try {
                    discovery.discoverServices(DISCOVERY_WINDOW_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Cast discovery failed: ${e.javaClass.simpleName}")
                    emptyList()
                }
                val names = homeGraphNames(app)
                fun nameOf(s: CastDiscovery.CastService) =
                    s.cloudId?.let { names[it] } ?: s.friendlyName.ifBlank { s.model ?: s.id }
                if (services.isNotEmpty()) {
                    val seen = services.associate { ID_PREFIX + it.id to nameOf(it) }
                    _discovered.update { old ->
                        (old.toMap() + seen).toList().sortedBy { it.second.lowercase(Locale.ROOT) }
                    }
                }
                val foundIds = services.map { ID_PREFIX + it.id }.toSet()
                for (service in services) {
                    val id = ID_PREFIX + service.id
                    missed.remove(id)
                    val current = sessions[id]
                    val same = current != null && current.second.isActive &&
                        current.first.address == service.address && current.first.port == service.port
                    if (!same) {
                        current?.second?.cancel()
                        val name = nameOf(service)
                        sessions[id] = service to launch { session(id, service, name) }
                    }
                }
                for (id in sessions.keys.toList()) {
                    if (id in foundIds) continue
                    val count = (missed[id] ?: 0) + 1
                    missed[id] = count
                    if (count >= MISSED_ROUNDS_BEFORE_DROP) {
                        sessions.remove(id)?.second?.cancel()
                        missed.remove(id)
                        forget(id)
                    }
                }
                val wait = if (services.isEmpty()) {
                    emptyRounds++
                    if (emptyRounds == 1) Log.d(TAG, "Cast: no receivers found (mDNS blocked or none on this network)")
                    min(EMPTY_RETRY_MAX_MS, EMPTY_RETRY_BASE_MS shl min(emptyRounds - 1, 5))
                } else {
                    emptyRounds = 0
                    REDISCOVER_MS
                }
                delay(wait)
            }
        } finally {
            sessions.values.forEach { it.second.cancel() }
            channels.values.forEach { it.close() }
        }
    }

    private fun homeGraphNames(app: Context): Map<String, String> = runCatching {
        GoogleHomeCredentials.get(app).cachedHomeGraph()?.second
            ?.associate { it.uniqueId.lowercase(Locale.ROOT) to it.name }
    }.getOrNull().orEmpty()

    /** One receiver's connection, reconnecting with backoff, until cancelled. */
    private suspend fun session(id: String, service: CastDiscovery.CastService, name: String) {
        var backoff = RECONNECT_BASE_MS
        var failures = 0
        try {
            while (true) {
                val started = SystemClock.elapsedRealtime()
                try {
                    connection(id, service, name)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures++
                    if (failures <= 2 || failures % 10 == 0) {
                        Log.d(TAG, "Cast $name unavailable: ${e.javaClass.simpleName}")
                    }
                }
                forget(id)
                if (SystemClock.elapsedRealtime() - started > STABLE_CONNECTION_MS) {
                    backoff = RECONNECT_BASE_MS
                    failures = 0
                }
                delay(backoff)
                backoff = min(RECONNECT_MAX_MS, backoff * 2)
            }
        } finally {
            forget(id)
        }
    }

    private fun forget(id: String) {
        channels.remove(id)?.close()
        states.update { if (id in it) it - id else it }
    }

    private fun json(vararg pairs: Pair<String, Any>): String {
        val o = JSONObject()
        pairs.forEach { (k, v) -> o.put(k, v) }
        return o.toString()
    }

    /** One connection: runs until it drops (IOException) or the coroutine is cancelled. */
    private suspend fun connection(id: String, service: CastDiscovery.CastService, name: String) =
        withContext(Dispatchers.IO) {
            val channel = CastChannel.open(service.address, service.port, READ_TICK_MS)
            channels.put(id, channel)?.close()
            try {
                channel.send(SENDER_ID, CastChannel.RECEIVER_ID, CastChannel.NS_CONNECTION, json("type" to "CONNECT"))
                channel.send(
                    SENDER_ID,
                    CastChannel.RECEIVER_ID,
                    CastChannel.NS_RECEIVER,
                    json("type" to "GET_STATUS", "requestId" to requestIds.getAndIncrement()),
                )
                val state = SessionState(id, name, service.isGroup)
                var lastReceived = SystemClock.elapsedRealtime()
                var lastPing = lastReceived
                while (true) {
                    ensureActive()
                    if (channel.closed) throw IOException("closed")
                    val message = channel.receive()
                    val now = SystemClock.elapsedRealtime()
                    if (message != null) {
                        lastReceived = now
                        handle(channel, state, message)
                    }
                    if (now - lastPing >= PING_EVERY_MS) {
                        channel.send(SENDER_ID, CastChannel.RECEIVER_ID, CastChannel.NS_HEARTBEAT, json("type" to "PING"))
                        lastPing = now
                    }
                    if (now - lastReceived > DEAD_AFTER_MS) throw IOException("no heartbeat")
                }
            } finally {
                channel.close()
                channels.remove(id, channel)
            }
        }

    /** What one connection knows about its receiver. */
    private class SessionState(val id: String, val name: String, val isGroup: Boolean) {
        var app: String? = null
        var appId: String? = null
        var statusText: String? = null
        var transportId: String? = null
        var hasMediaNamespace = false
        var mediaSessionId: Int? = null
        var playerState: String? = null
        var commands = 0L
        var title: String? = null
        var artist: String? = null
        var imageUrl: String? = null
        var pausedSince: Long? = null

        fun clearMedia() {
            mediaSessionId = null
            playerState = null
            commands = 0L
            title = null
            artist = null
            imageUrl = null
            pausedSince = null
        }
    }

    private fun handle(channel: CastChannel, state: SessionState, message: CastChannel.Message) {
        val payload = message.payload ?: return
        val body = runCatching { JSONObject(payload) }.getOrNull() ?: return
        val type = body.optString("type")
        when (message.namespace) {
            CastChannel.NS_HEARTBEAT -> if (type == "PING") {
                channel.send(SENDER_ID, message.sourceId, CastChannel.NS_HEARTBEAT, json("type" to "PONG"))
            }
            CastChannel.NS_CONNECTION -> if (type == "CLOSE" && message.sourceId != CastChannel.RECEIVER_ID) {
                // The app's session went away; ask the receiver what runs now.
                if (message.sourceId == state.transportId) {
                    state.transportId = null
                    state.clearMedia()
                    publish(state)
                }
                channel.send(
                    SENDER_ID,
                    CastChannel.RECEIVER_ID,
                    CastChannel.NS_RECEIVER,
                    json("type" to "GET_STATUS", "requestId" to requestIds.getAndIncrement()),
                )
            } else if (type == "CLOSE") {
                throw IOException("receiver closed the connection")
            }
            CastChannel.NS_RECEIVER -> if (type == "RECEIVER_STATUS") receiverStatus(channel, state, body)
            CastChannel.NS_MEDIA -> if (type == "MEDIA_STATUS" && message.sourceId == state.transportId) {
                mediaStatus(state, body)
            }
        }
    }

    private fun receiverStatus(channel: CastChannel, state: SessionState, body: JSONObject) {
        val status = body.optJSONObject("status") ?: return
        // No "applications" (or only the idle backdrop) means nothing is running.
        val apps = status.optJSONArray("applications") ?: JSONArray()
        val app = (0 until apps.length()).mapNotNull { apps.optJSONObject(it) }.firstOrNull { a ->
            !a.optBoolean("isIdleScreen", false) && a.optString("appId") !in IDLE_APPS
        }
        if (app == null) {
            state.app = null
            state.appId = null
            state.statusText = null
            state.transportId = null
            state.hasMediaNamespace = false
            state.clearMedia()
            publish(state)
            return
        }
        val appId = app.optString("appId")
        if (appId != state.appId) state.clearMedia()
        state.appId = appId
        state.app = app.text("displayName")
        state.statusText = app.text("statusText")
        val namespaces = app.optJSONArray("namespaces")
        state.hasMediaNamespace = namespaces != null &&
            (0 until namespaces.length()).any { namespaces.optJSONObject(it)?.optString("name") == CastChannel.NS_MEDIA }
        val transport = app.text("transportId")
        if (state.hasMediaNamespace && transport != null) {
            if (transport != state.transportId) {
                state.transportId = transport
                state.clearMedia()
                channel.send(SENDER_ID, transport, CastChannel.NS_CONNECTION, json("type" to "CONNECT"))
                channel.send(
                    SENDER_ID,
                    transport,
                    CastChannel.NS_MEDIA,
                    json("type" to "GET_STATUS", "requestId" to requestIds.getAndIncrement()),
                )
            }
        } else {
            state.transportId = null
            state.clearMedia()
        }
        publish(state)
    }

    private fun mediaStatus(state: SessionState, body: JSONObject) {
        val list = body.optJSONArray("status") ?: return
        val entry = list.optJSONObject(0)
        if (entry == null) {
            state.clearMedia()
            publish(state)
            return
        }
        val session = entry.optInt("mediaSessionId", -1).takeIf { it >= 0 }
        if (session != state.mediaSessionId) {
            state.title = null
            state.artist = null
            state.imageUrl = null
        }
        state.mediaSessionId = session
        val playerState = entry.optString("playerState").takeIf { it.isNotEmpty() } ?: state.playerState
        if (playerState == "PAUSED" && state.playerState != "PAUSED") state.pausedSince = System.currentTimeMillis()
        if (playerState != "PAUSED") state.pausedSince = null
        state.playerState = playerState
        if (entry.has("supportedMediaCommands")) state.commands = entry.optLong("supportedMediaCommands", 0L)
        // Pushes after the first often leave "media" out; keep what the session already said.
        entry.optJSONObject("media")?.optJSONObject("metadata")?.let { meta ->
            val title = meta.text("title")
            val series = meta.text("seriesTitle")
            state.title = title ?: series
            state.artist = meta.text("artist") ?: meta.text("albumArtist")
                ?: series?.takeIf { title != null } ?: meta.text("subtitle") ?: meta.text("albumName")
            state.imageUrl = meta.optJSONArray("images")?.let { images ->
                (0 until images.length()).firstNotNullOfOrNull { images.optJSONObject(it)?.text("url") }
            }
        }
        publish(state)
    }

    private fun publish(state: SessionState) {
        val player = when {
            state.app == null -> null
            state.hasMediaNamespace -> state.playerState?.takeIf { it != "IDLE" }?.let { playerState ->
                Player(
                    id = state.id,
                    deviceName = state.name,
                    isGroup = state.isGroup,
                    app = state.app,
                    statusText = state.statusText,
                    playerState = playerState,
                    title = state.title,
                    artist = state.artist,
                    imageUrl = state.imageUrl,
                    mediaSessionId = state.mediaSessionId,
                    transportId = state.transportId,
                    commands = state.commands,
                    pausedSince = state.pausedSince,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            // An app with no media namespace: shown by name only, and only when it says something.
            state.statusText != null -> Player(
                id = state.id,
                deviceName = state.name,
                isGroup = state.isGroup,
                app = state.app,
                statusText = state.statusText,
                playerState = null,
                title = null,
                artist = null,
                imageUrl = null,
                mediaSessionId = null,
                transportId = null,
                commands = 0L,
                pausedSince = null,
                updatedAt = System.currentTimeMillis(),
            )
            else -> null
        }
        states.update { map ->
            val old = map[state.id]
            when {
                player == null -> if (old != null) map - state.id else map
                // Same thing as before: keep the old timestamp so the order doesn't churn.
                old != null && old.copy(updatedAt = 0L) == player.copy(updatedAt = 0L) -> map
                else -> map + (state.id to player)
            }
        }
    }

    private fun JSONObject.text(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }

    // --- choosing what to show ---

    /**
     * Playing receivers, and paused ones for [PAUSED_KEEP_MS], minus ignored ones; a speaker group
     * beats its members playing the same; playing first, most recently changed first.
     */
    private fun select(players: List<Player>, ignored: (Player) -> Boolean, now: Long): List<Player> {
        val live = players.filter { p ->
            when {
                p.displayTitle == null || ignored(p) -> false
                p.paused -> now - (p.pausedSince ?: now) <= PAUSED_KEEP_MS
                else -> p.playing
            }
        }
        val withMedia = live.filter { it.title != null }
            .groupBy { contentKey(it) }.values
            .map { same -> same.maxWith(compareBy<Player> { it.isGroup }.thenBy { it.playing }.thenBy { it.updatedAt }) }
        // App-only receivers (members of a group showing just the app's name) when a group plays that app.
        val groupApps = withMedia.filter { it.isGroup }.mapNotNull { p -> p.app?.let { GlanceHomeAssistant.normalize(it) } }.toSet()
        val appOnly = live.filter { it.title == null }
            .filterNot { p -> p.app?.let { GlanceHomeAssistant.normalize(it) }?.let { it in groupApps } == true }
            .groupBy { GlanceHomeAssistant.normalize(it.app) + "\u0000" + it.id }.values.map { it.first() }
        return (withMedia + appOnly)
            .sortedWith(compareByDescending<Player> { it.playing }.thenByDescending { it.updatedAt })
            .take(MAX_CARDS)
    }

    private fun contentKey(p: Player) = GlanceHomeAssistant.normalize(p.title) + "\u0000" + GlanceHomeAssistant.normalize(p.artist)

    /** True when [p] shows the same track as the phone's own media session. */
    fun sameAsPhone(p: Player, phoneTitle: CharSequence?, phoneArtist: CharSequence?): Boolean {
        val t = GlanceHomeAssistant.normalize(phoneTitle)
        if (t.isEmpty() || GlanceHomeAssistant.normalize(p.title) != t) return false
        val a = GlanceHomeAssistant.normalize(phoneArtist)
        val pa = GlanceHomeAssistant.normalize(p.artist)
        return a.isEmpty() || pa.isEmpty() || a == pa || a.contains(pa) || pa.contains(a)
    }

    /** True when Home Assistant's [ha] is a device or track a Cast card already shows. */
    fun coveredByCast(ha: GlanceHomeAssistant.Player, cast: List<Player>): Boolean {
        val device = GlanceHomeAssistant.deviceKey(ha.name)
        val title = GlanceHomeAssistant.normalize(ha.title)
        return cast.any { c ->
            GlanceHomeAssistant.deviceKey(c.deviceName) == device ||
                (title.isNotEmpty() && GlanceHomeAssistant.normalize(c.title) == title)
        }
    }

    // --- settings helpers ---

    /** One discovery round for settings, so "Devices to ignore" lists receivers without the home screen. */
    suspend fun scan(context: Context) {
        val app = context.applicationContext
        if (!GoogleHomeTimerProvider.hasLocalNetworkPermission(app)) return
        try {
            val services = withContext(Dispatchers.IO) { discovery(app).discoverServices(DISCOVERY_WINDOW_MS) }
            if (services.isEmpty()) return
            val names = withContext(Dispatchers.IO) { homeGraphNames(app) }
            val seen = services.associate { s ->
                ID_PREFIX + s.id to (s.cloudId?.let { names[it] } ?: s.friendlyName.ifBlank { s.model ?: s.id })
            }
            _discovered.update { old -> (old.toMap() + seen).toList().sortedBy { it.second.lowercase(Locale.ROOT) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Cast scan failed: ${e.javaClass.simpleName}")
        }
    }

    // --- buttons ---

    private var lastPress: Call? = null
    private var lastPressAt = 0L

    /** A tap on a play/pause or next button. Main thread. */
    fun press(context: Context, call: Call) {
        val now = SystemClock.elapsedRealtime()
        if (call == lastPress && now - lastPressAt < PRESS_DEBOUNCE_MS) return
        lastPress = call
        lastPressAt = now
        val app = context.applicationContext
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val player = states.value[call.id] ?: throw IOException("not playing any more")
                    val channel = channels[call.id] ?: throw IOException("not connected")
                    val transport = player.transportId ?: throw IOException("no media session")
                    val session = player.mediaSessionId ?: throw IOException("no media session")
                    val request = requestIds.getAndIncrement()
                    val payload = when (call.command) {
                        Command.PLAY -> json("type" to "PLAY", "mediaSessionId" to session, "requestId" to request)
                        Command.PAUSE -> json("type" to "PAUSE", "mediaSessionId" to session, "requestId" to request)
                        Command.NEXT -> json("type" to "QUEUE_UPDATE", "jump" to 1, "mediaSessionId" to session, "requestId" to request)
                    }
                    channel.send(SENDER_ID, transport, CastChannel.NS_MEDIA, payload)
                    true
                } catch (e: Exception) {
                    Log.w(TAG, "Cast ${call.command} failed: ${e.javaClass.simpleName}")
                    false
                }
            }
            if (!ok) runCatching { Toast.makeText(app, R.string.glance_button_failed_cast, Toast.LENGTH_SHORT).show() }
        }
    }
}
