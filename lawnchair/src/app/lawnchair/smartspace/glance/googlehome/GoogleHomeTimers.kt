package app.lawnchair.smartspace.glance.googlehome

import android.content.Context
import android.util.Log
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Fold Launcher: reads the running timers of every Google Home / Nest speaker on the home Wi-Fi.
 *
 * master token -> access token (1 h) -> home graph (cached a day: speaker names, local tokens,
 * cloud ids) -> mDNS discovery (cloud id -> LAN IP) -> each speaker's /setup/assistant/alarms.
 *
 * Every failure is swallowed: callers get an empty list and a debug log line with no tokens in it.
 */
class GoogleHomeTimers private constructor(context: Context) {

    data class Timer(
        val speakerName: String,
        val speakerId: String,
        val timer: SpeakerClient.SpeakerTimer,
    )

    private val credentials = GoogleHomeCredentials.get(context)
    private val baseClient = OkHttpClient()
    private val foyer = FoyerClient(baseClient)
    private val speakers = SpeakerClient(baseClient)
    private val discovery = CastDiscovery(context)
    private val lock = Mutex()

    private var accessToken: GoogleAuth.AccessToken? = null
    private var addresses: Map<String, InetAddress> = emptyMap()
    private var addressesAt = 0L

    suspend fun poll(): List<Timer> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching { pollLocked() }
                .onFailure { Log.d(TAG, "Speaker timers unavailable: ${it.javaClass.simpleName}") }
                .getOrDefault(emptyList())
        }
    }

    /** Forget everything held in memory (on sign-out). */
    suspend fun reset() = lock.withLock {
        accessToken = null
        addresses = emptyMap()
        addressesAt = 0L
    }

    /** Called right after sign-in so the first poll doesn't wait on the home graph. */
    suspend fun prefetch() = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching { devices(forceReload = true) }
                .onFailure { Log.d(TAG, "Home graph prefetch failed: ${it.javaClass.simpleName}") }
        }
    }

    private suspend fun pollLocked(): List<Timer> {
        val devices = devices(forceReload = false)
        if (devices.isEmpty()) return emptyList()
        var map = discovered(devices, force = false)
        if (devices.none { it.uniqueId.lowercase() in map }) {
            map = discovered(devices, force = true)
        }
        var tokenRejected = false
        val timers = devices.flatMap { device ->
            val address = map[device.uniqueId.lowercase()] ?: return@flatMap emptyList()
            try {
                speakers.timers(address, device.localAuthToken).map { Timer(device.name, device.uniqueId, it) }
            } catch (e: SpeakerClient.TokenRejectedException) {
                tokenRejected = true
                emptyList()
            } catch (e: Exception) {
                Log.d(TAG, "Speaker ${device.name} unreachable: ${e.javaClass.simpleName}")
                // The speaker may have a new IP; look again next time.
                addressesAt = 0L
                emptyList()
            }
        }
        if (tokenRejected) {
            // Local tokens rotate; the next poll reads a fresh home graph.
            credentials.clearHomeGraph()
        }
        return timers
    }

    private suspend fun discovered(devices: List<HomeGraphDevice>, force: Boolean): Map<String, InetAddress> {
        val now = System.currentTimeMillis()
        if (force || addresses.isEmpty() || now - addressesAt > DISCOVERY_TTL_MS) {
            addresses = discovery.discover()
            addressesAt = now
            val wanted = devices.mapTo(mutableSetOf()) { it.uniqueId.lowercase() }
            speakers.allow(addresses.filterKeys { it in wanted }.values)
        }
        return addresses
    }

    private fun devices(forceReload: Boolean): List<HomeGraphDevice> {
        val now = System.currentTimeMillis()
        if (!forceReload) {
            credentials.cachedHomeGraph()?.let { (fetchedAt, devices) ->
                if (now - fetchedAt in 0..HOME_GRAPH_TTL_MS) return devices
            }
        }
        val account = credentials.account() ?: return emptyList()
        val bytes = try {
            foyer.getHomeGraph(accessToken(account))
        } catch (e: FoyerClient.GrpcException) {
            if (!e.isUnauthenticated) throw e
            accessToken = null
            foyer.getHomeGraph(accessToken(account))
        }
        val devices = HomeGraphParser.parse(bytes)
        credentials.saveHomeGraph(now, devices)
        return devices
    }

    private fun accessToken(account: GoogleHomeCredentials.Account): String {
        accessToken?.takeIf { it.expiresAt - System.currentTimeMillis() > 60_000L }?.let { return it.token }
        val fresh = GoogleAuth.accessToken(account.masterToken, account.androidId, account.email.orEmpty())
        accessToken = fresh
        return fresh.token
    }

    companion object {
        private const val TAG = "GoogleHomeTimers"
        const val HOME_GRAPH_TTL_MS = 24 * 60 * 60 * 1000L
        private const val DISCOVERY_TTL_MS = 10 * 60 * 1000L

        @Volatile private var instance: GoogleHomeTimers? = null

        fun get(context: Context): GoogleHomeTimers = instance ?: synchronized(this) {
            instance ?: GoogleHomeTimers(context.applicationContext).also { instance = it }
        }
    }
}
