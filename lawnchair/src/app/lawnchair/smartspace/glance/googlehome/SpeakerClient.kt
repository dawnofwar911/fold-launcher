package app.lawnchair.smartspace.glance.googlehome

import android.annotation.SuppressLint
import java.io.IOException
import java.net.InetAddress
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Fold Launcher: the speaker's local API on port 8443 (as ghome-local-api uses it):
 * `GET https://<ip>:8443/setup/assistant/alarms` with `cast-local-authorization-token`.
 *
 * Speakers serve a self-signed certificate. This client accepts it only for the LAN addresses
 * discovery just found ([allow]); a request to any other host is refused before it is sent,
 * so the relaxed trust can never apply to anything on the internet.
 */
class SpeakerClient(baseClient: OkHttpClient) {

    data class SpeakerTimer(
        val id: String,
        val label: String?,
        /** Epoch ms; null while paused. */
        val fireTime: Long?,
        val remainingMs: Long?,
        val status: Int,
    ) {
        val isRunning get() = status == STATUS_SET
        val isPaused get() = status == STATUS_PAUSED
        val isRinging get() = status == STATUS_RINGING
    }

    class TokenRejectedException : IOException("local auth token rejected")

    private val allowedHosts = ConcurrentHashMap.newKeySet<String>()

    private val client: OkHttpClient = run {
        val trustManager = LanTrustManager()
        val sslContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        baseClient.newBuilder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier { hostname, _ -> hostname in allowedHosts }
            .addInterceptor(
                Interceptor { chain ->
                    val host = chain.request().url.host
                    if (host !in allowedHosts) throw IOException("host not a discovered speaker")
                    chain.proceed(chain.request())
                },
            )
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun allow(addresses: Collection<InetAddress>) {
        allowedHosts.clear()
        addresses.filter { CastDiscovery.isLan(it) }.forEach { allowedHosts.add(it.hostAddress ?: return@forEach) }
    }

    fun timers(address: InetAddress, localAuthToken: String): List<SpeakerTimer> {
        val host = address.hostAddress ?: throw IOException("no address")
        val hostPart = if (host.contains(':')) "[$host]" else host
        val request = Request.Builder()
            .url("https://$hostPart:$PORT/$ALARMS_PATH")
            .header(HEADER_TOKEN, localAuthToken)
            .header("content-type", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403) throw TokenRejectedException()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return parseTimers(response.body.string())
        }
    }

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private class LanTrustManager : X509TrustManager {
        // Only reachable for hosts the interceptor and hostname verifier already limited to discovered speakers.
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        const val PORT = 8443
        private const val ALARMS_PATH = "setup/assistant/alarms"
        private const val HEADER_TOKEN = "cast-local-authorization-token"

        // ghome-local-api TimerStatus
        const val STATUS_SET = 1
        const val STATUS_PAUSED = 2
        const val STATUS_RINGING = 3

        /** `{"alarm": [...], "timer": [{"id", "fire_time", "original_duration", "remaining_duration", "status", "label"}]}` */
        fun parseTimers(body: String): List<SpeakerTimer> {
            val json = JSONObject(body)
            val timers = json.optJSONArray("timer") ?: return emptyList()
            return List(timers.length()) { i -> timers.optJSONObject(i) }
                .filterNotNull()
                .mapNotNull { item ->
                    val id = item.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val status = item.optInt("status", -1)
                    SpeakerTimer(
                        id = id,
                        label = item.optString("label").takeIf { it.isNotBlank() && it != "null" },
                        fireTime = item.optLong("fire_time", 0L).takeIf { it > 0 && !item.isNull("fire_time") },
                        remainingMs = item.optLong("remaining_duration", -1L).takeIf { it >= 0 && !item.isNull("remaining_duration") },
                        status = status,
                    )
                }
        }
    }
}
