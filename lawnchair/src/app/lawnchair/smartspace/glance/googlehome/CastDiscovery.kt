package app.lawnchair.smartspace.glance.googlehome

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.getSystemService
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fold Launcher: finds Google Cast speakers on the Wi-Fi with NsdManager (`_googlecast._tcp`)
 * and maps each one's cloud id (the `cd` TXT record, which is the home graph's
 * `agent_info.unique_id`) to its LAN address.
 */
class CastDiscovery(context: Context) {

    private val nsd = context.getSystemService<NsdManager>()
    private val executor: Executor = Executors.newSingleThreadExecutor()
    private val resolveLock = Mutex()

    /** One Google Cast receiver on the Wi-Fi as its mDNS record describes it. */
    data class CastService(
        /** The `id` TXT record (or the service name), stable per device. */
        val id: String,
        /** The `cd` TXT record (lower case): the home graph's unique id, when present. */
        val cloudId: String?,
        /** The `fn` TXT record: the name set in the Google Home app. */
        val friendlyName: String,
        /** The `md` TXT record: "Google Nest Mini", "Google Cast Group", "BRAVIA 4K VH2"… */
        val model: String?,
        val address: InetAddress,
        val port: Int,
    ) {
        val isGroup get() = model.equals("Google Cast Group", ignoreCase = true)
    }

    /** cd (unique id, lower case) -> IPv4 address, for every speaker that answered within [windowMs]. */
    suspend fun discover(windowMs: Long = 3_000L): Map<String, InetAddress> {
        val result = mutableMapOf<String, InetAddress>()
        for (service in discoverServices(windowMs)) {
            val cd = service.cloudId ?: continue
            result[cd] = service.address
        }
        return result
    }

    /**
     * Every Cast receiver (speakers, displays, TVs, speaker groups) that answered within [windowMs],
     * with its name, port and LAN address. Empty when mDNS is blocked or unavailable; never throws
     * for a network problem.
     */
    suspend fun discoverServices(windowMs: Long = 3_000L): List<CastService> {
        val nsd = nsd ?: return emptyList()
        val found = mutableListOf<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.d(TAG, "Cast discovery failed to start: $errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(found) { found.add(serviceInfo) }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        }
        var started = false
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            started = true
            delay(windowMs)
        } catch (e: IllegalArgumentException) {
            Log.d(TAG, "Cast discovery refused: ${e.javaClass.simpleName}")
        } catch (e: SecurityException) {
            Log.d(TAG, "Cast discovery not permitted")
        } finally {
            if (started) runCatching { nsd.stopServiceDiscovery(listener) }
        }
        val services = synchronized(found) { found.distinctBy { it.serviceName } }
        val result = mutableListOf<CastService>()
        for (service in services) {
            val resolved = runCatching { resolve(nsd, service) }.getOrNull() ?: continue
            val attributes = runCatching { resolved.attributes }.getOrNull() ?: emptyMap()
            fun txt(key: String) = attributes[key]?.let { String(it, Charsets.UTF_8) }?.trim()?.takeIf { it.isNotEmpty() }
            val address = addressOf(resolved) ?: continue
            val port = resolved.port.takeIf { it in 1..65535 } ?: continue
            val cd = txt("cd")?.lowercase()
            result += CastService(
                id = (txt("id") ?: cd ?: resolved.serviceName ?: service.serviceName).lowercase(),
                cloudId = cd,
                friendlyName = txt("fn") ?: service.serviceName.orEmpty(),
                model = txt("md"),
                address = address,
                port = port,
            )
        }
        return result.distinctBy { it.id }
    }

    private fun addressOf(info: NsdServiceInfo): InetAddress? {
        val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses
        } else {
            @Suppress("DEPRECATION")
            listOfNotNull(info.host)
        }
        return addresses.firstOrNull { it is Inet4Address && isLan(it) }
            ?: addresses.firstOrNull { isLan(it) }
    }

    private suspend fun resolve(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? =
        resolveLock.withLock {
            withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    resolveWithCallback(nsd, service)
                } else {
                    resolveLegacy(nsd, service)
                }
            }
        }

    @Suppress("DEPRECATION")
    private suspend fun resolveLegacy(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? =
        suspendCancellableCoroutine { cont ->
            nsd.resolveService(
                service,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        if (cont.isActive) cont.resume(serviceInfo)
                    }
                },
            )
        }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun resolveWithCallback(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? =
        suspendCancellableCoroutine { cont ->
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                    if (cont.isActive) cont.resume(serviceInfo)
                    runCatching { nsd.unregisterServiceInfoCallback(this) }
                }

                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() {}
            }
            nsd.registerServiceInfoCallback(service, executor, callback)
            cont.invokeOnCancellation { runCatching { nsd.unregisterServiceInfoCallback(callback) } }
        }

    companion object {
        private const val TAG = "CastDiscovery"
        private const val SERVICE_TYPE = "_googlecast._tcp"
        private const val RESOLVE_TIMEOUT_MS = 2_000L

        /** Private, link-local or unique-local addresses only: never trust a public host's self-signed cert. */
        fun isLan(address: InetAddress) =
            address.isSiteLocalAddress || address.isLinkLocalAddress ||
                (address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc)
    }
}
