package app.lawnchair.smartspace.glance.googlehome

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Fold Launcher: the two Google Play Services auth calls glocaltokens makes through gpsoauth,
 * ported to plain HttpURLConnection (form POST to android.clients.google.com/auth).
 *
 * - [exchangeToken]: the `oauth_token` cookie from accounts.google.com/EmbeddedSetup -> master token (aas_et/...).
 * - [accessToken]: master token -> short-lived OAuth access token for the Google Home app's scope.
 *
 * Nothing here logs a request or a response: both carry credentials.
 */
object GoogleAuth {
    private const val AUTH_URL = "https://android.clients.google.com/auth"
    private const val USER_AGENT = "GoogleAuth/1.4"
    private const val TIMEOUT_MS = 10_000

    // gpsoauth defaults
    private const val GPSOAUTH_CLIENT_SIG = "38918a453d07199354f8b19af05ec6562ced5788"
    private const val PLAY_SERVICES_VERSION = "240913000"
    private const val SDK_VERSION = "17"

    // glocaltokens const.py
    private const val ACCESS_TOKEN_APP_NAME = "com.google.android.apps.chromecast.app"
    private const val ACCESS_TOKEN_CLIENT_SIGNATURE = "24bb24c05e47e0aefa68a58a766179d9b613a600"
    private const val ACCESS_TOKEN_SERVICE = "oauth2:https://www.google.com/accounts/OAuthLogin"
    private const val ACCESS_TOKEN_DURATION_MS = 60 * 60 * 1000L

    class AuthException(message: String) : IOException(message)

    data class MasterToken(val token: String, val email: String?) {
        override fun toString() = "MasterToken(email=$email)"
    }

    data class AccessToken(val token: String, val expiresAt: Long) {
        override fun toString() = "AccessToken(expiresAt=$expiresAt)"
    }

    /** gpsoauth.exchange_token */
    fun exchangeToken(oauthToken: String, androidId: String, email: String = ""): MasterToken {
        val res = post(
            linkedMapOf(
                "accountType" to "HOSTED_OR_GOOGLE",
                "Email" to email.replace("+", "%2B"),
                "has_permission" to "1",
                "add_account" to "1",
                "ACCESS_TOKEN" to "1",
                "Token" to oauthToken,
                "service" to "ac2dm",
                "source" to "android",
                "androidId" to androidId,
                "device_country" to "us",
                "operatorCountry" to "us",
                "lang" to "en",
                "sdk_version" to SDK_VERSION,
                "google_play_services_version" to PLAY_SERVICES_VERSION,
                "client_sig" to GPSOAUTH_CLIENT_SIG,
                "callerSig" to GPSOAUTH_CLIENT_SIG,
                "droidguard_results" to "dummy123",
            ),
        )
        val token = res["Token"]?.trim()
        if (token.isNullOrEmpty() || !isMasterToken(token)) {
            throw AuthException("No master token (${res["Error"] ?: "no reason given"})")
        }
        return MasterToken(token, res["Email"]?.takeIf { it.isNotEmpty() })
    }

    /** gpsoauth.perform_oauth with glocaltokens' Google Home app, scope and signature. */
    fun accessToken(masterToken: String, androidId: String, email: String = ""): AccessToken {
        val res = post(
            linkedMapOf(
                "accountType" to "HOSTED_OR_GOOGLE",
                "Email" to email.replace("+", "%2B"),
                "has_permission" to "1",
                "EncryptedPasswd" to masterToken,
                "service" to ACCESS_TOKEN_SERVICE,
                "source" to "android",
                "androidId" to androidId,
                "app" to ACCESS_TOKEN_APP_NAME,
                "client_sig" to ACCESS_TOKEN_CLIENT_SIGNATURE,
                "device_country" to "us",
                "operatorCountry" to "us",
                "lang" to "en",
                "sdk_version" to SDK_VERSION,
                "google_play_services_version" to PLAY_SERVICES_VERSION,
            ),
        )
        val auth = res["Auth"]
        if (auth.isNullOrEmpty()) {
            throw AuthException("No access token (${res["Error"] ?: "no reason given"})")
        }
        val expiry = res["Expiry"]?.toLongOrNull()?.times(1000)
        val now = System.currentTimeMillis()
        val expiresAt = expiry?.takeIf { it > now } ?: (now + ACCESS_TOKEN_DURATION_MS)
        return AccessToken(auth, expiresAt)
    }

    /** True when Google rejected the master token itself, so the user must sign in again. */
    fun isBadAuthentication(e: Throwable) = e is AuthException &&
        (e.message?.contains("BadAuthentication") == true || e.message?.contains("NeedsBrowser") == true)

    fun isMasterToken(token: String) =
        token.length >= 200 && token.startsWith("aas_et/") && token.all { it in '!'..'~' }

    private fun post(fields: Map<String, String>): Map<String, String> {
        val body = fields.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }.toByteArray(Charsets.UTF_8)
        val connection = URL(AUTH_URL).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.doOutput = true
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (code >= 500 || code == 429) throw IOException("Google auth busy: HTTP $code")
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { String(it.readBytes(), Charsets.UTF_8) }.orEmpty()
            return parse(text)
        } finally {
            connection.disconnect()
        }
    }

    /** gpsoauth.google.parse_auth_response: one key=value per line. */
    fun parse(text: String): Map<String, String> = text.lineSequence()
        .filter { it.isNotEmpty() }
        .associate { line ->
            val i = line.indexOf('=')
            if (i < 0) line to "" else line.substring(0, i) to line.substring(i + 1)
        }
}
