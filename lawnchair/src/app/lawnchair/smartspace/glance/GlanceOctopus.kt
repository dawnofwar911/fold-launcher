package app.lawnchair.smartspace.glance

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyStore
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: Octopus Energy on At a Glance. Saving Sessions you can join or have joined, and
 * cheap / peak electricity prices on time-of-use tariffs (Agile, Go, Intelligent Go, Flux…).
 *
 * The user's own API key and account number (octopus.energy → Personal details → API access)
 * are kept encrypted by [OctopusCredentials] and only ever sent to Octopus. Rates come from the
 * public REST API; Saving Sessions from the Kraken GraphQL API (the same calls the Home
 * Assistant Octopus Energy integration makes).
 */
object GlanceOctopus {
    private const val REST = "https://api.octopus.energy/v1"
    /** Issues the Kraken token for an API key. */
    private const val GRAPHQL_TOKEN = "https://api.oegb-kraken.energy/v1/graphql/"
    /** Serves savingSessions (Octoplus). */
    private const val GRAPHQL_BACKEND = "https://api.backend.octopus.energy/v1/graphql/"
    const val DASHBOARD_URL = "https://octopus.energy/dashboard/"

    const val REFRESH_MS = 30 * 60_000L
    private const val ACCOUNT_MAX_AGE_MS = 12 * 60 * 60_000L
    private const val TOKEN_MAX_AGE_MS = 50 * 60_000L
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE

    const val SAVING_LEAD_MS = 3 * HOUR
    const val SCORE_SAVING_DURING = 9.6f
    const val SCORE_SAVING_LAST_HOUR = 9f
    const val SCORE_SAVING_LATER = 6f
    const val SCORE_CHEAP = 4f
    const val SCORE_PEAK = 3f
    const val PEAK_LEAD_MS = 3 * HOUR
    /** A "peak" longer than this is just an expensive flat tariff, not something to plan around. */
    private const val PEAK_MAX_MS = 8 * HOUR

    const val DEFAULT_CHEAP_PENCE = 10f
    const val DEFAULT_PEAK_PENCE = 30f

    data class Tariff(val product: String, val code: String)
    data class Rate(val from: Long, val to: Long?, val pence: Double)
    data class SavingSession(val id: String, val start: Long, val end: Long, val joined: Boolean)
    data class Span(val from: Long, val to: Long, val pence: Double)

    // --- network ---

    private data class CachedTariff(val account: String, val fetchedAt: Long, val tariff: Tariff?)
    private data class CachedToken(val forKeyHash: Int, val fetchedAt: Long, val token: String)

    @Volatile private var tariffCache: CachedTariff? = null
    @Volatile private var tokenCache: CachedToken? = null

    /** The electricity import tariff in force now, from the account endpoint (Basic auth with the key). */
    suspend fun tariff(context: Context, creds: OctopusCredentials.Config, now: Long): Tariff? {
        tariffCache?.takeIf { it.account == creds.account && now - it.fetchedAt < ACCOUNT_MAX_AGE_MS }?.let { return it.tariff }
        val auth = "Basic " + Base64.encodeToString("${creds.apiKey}:".toByteArray(), Base64.NO_WRAP)
        val json = GlanceNet.get(
            context,
            "$REST/accounts/${creds.account}/",
            maxAgeMs = 0L,
            headers = mapOf("Authorization" to auth),
            diskCache = false,
            staleOk = false,
        )
        return parseTariff(json, now).also { tariffCache = CachedTariff(creds.account, now, it) }
    }

    fun parseTariff(json: String, now: Long): Tariff? {
        val points = JSONObject(json).optJSONArray("properties").objects()
            .flatMap { it.optJSONArray("electricity_meter_points").objects() }
            .filter { !it.optBoolean("is_export", false) }
        val agreement = points.flatMap { it.optJSONArray("agreements").objects() }.firstOrNull { a ->
            val from = GlanceNet.parseInstant(a.optString("valid_from")) ?: Long.MIN_VALUE
            val to = if (a.isNull("valid_to")) null else GlanceNet.parseInstant(a.optString("valid_to"))
            from <= now && (to == null || now < to)
        } ?: return null
        val code = agreement.optString("tariff_code").takeIf { it.isNotBlank() } ?: return null
        return tariffFromCode(code)
    }

    /** "E-1R-AGILE-24-10-01-H" → product "AGILE-24-10-01". Two-rate (E-2R, Economy 7) meters have no standard rates. */
    fun tariffFromCode(code: String): Tariff? {
        val parts = code.split('-')
        if (parts.size < 4 || parts[0] != "E" || parts[1] != "1R") return null
        return Tariff(parts.subList(2, parts.size - 1).joinToString("-"), code)
    }

    /** Unit rates (p/kWh inc. VAT) from the last half hour to 24 h ahead; public, so disk-cached for 30 min. */
    suspend fun rates(context: Context, tariff: Tariff, now: Long): List<Rate> {
        val from = Instant.ofEpochMilli(now).truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS)
        val to = from.plus(26, ChronoUnit.HOURS)
        val url = "$REST/products/${tariff.product}/electricity-tariffs/${tariff.code}/standard-unit-rates/" +
            "?period_from=$from&period_to=$to&page_size=200"
        return parseRates(GlanceNet.get(context, url, REFRESH_MS))
    }

    fun parseRates(json: String): List<Rate> {
        val results = JSONObject(json).optJSONArray("results").objects()
        // Fixed tariffs list a direct debit and a non direct debit price for each period; take direct debit.
        val hasDirectDebit = results.any { it.optString("payment_method") == "DIRECT_DEBIT" }
        return results
            .filter { !hasDirectDebit || it.optString("payment_method") != "NON_DIRECT_DEBIT" }
            .mapNotNull { r ->
                val from = GlanceNet.parseInstant(r.optString("valid_from")) ?: return@mapNotNull null
                val to = if (r.isNull("valid_to")) null else GlanceNet.parseInstant(r.optString("valid_to"))
                Rate(from, to, r.optDouble("value_inc_vat", Double.NaN).takeIf { !it.isNaN() } ?: return@mapNotNull null)
            }
            .sortedBy { it.from }
    }

    /** Saving Sessions (TURN_DOWN events) still to come or under way, marked joined or not. */
    suspend fun savingSessions(creds: OctopusCredentials.Config, now: Long): List<SavingSession> {
        val token = token(creds, now)
        val query = """
            query FoldSavingSessions(${'$'}account: String!) {
              savingSessions {
                events(includeDev: false) { id code startAt endAt eventType }
                account(accountNumber: ${'$'}account) { joinedEvents { eventId startAt endAt eventType } }
              }
            }
        """.trimIndent()
        val body = JSONObject()
            .put("query", query)
            .put("variables", JSONObject().put("account", creds.account))
        val json = GlanceNet.postJson(GRAPHQL_BACKEND, body.toString(), mapOf("Authorization" to token))
        return parseSavingSessions(json, now)
    }

    fun parseSavingSessions(json: String, now: Long): List<SavingSession> {
        val root = JSONObject(json)
        val data = root.optJSONObject("data")?.optJSONObject("savingSessions")
        if (data == null) {
            val error = root.optJSONArray("errors")?.optJSONObject(0)?.optJSONObject("extensions")?.optString("errorCode")
            Log.d(TAG, "savingSessions unavailable (${error ?: "no data"})")
            if (root.has("errors")) tokenCache = null
            return emptyList()
        }
        val joined = data.optJSONObject("account")?.optJSONArray("joinedEvents").objects()
        val joinedIds = joined.map { it.optString("eventId") }.toSet()
        fun session(id: String, o: JSONObject, isJoined: Boolean): SavingSession? {
            if (o.optString("eventType").let { it.isNotBlank() && it != "TURN_DOWN" }) return null
            val start = GlanceNet.parseInstant(o.optString("startAt")) ?: return null
            val end = GlanceNet.parseInstant(o.optString("endAt")) ?: return null
            return SavingSession(id, start, end, isJoined).takeIf { end > now }
        }
        val events = data.optJSONArray("events").objects().mapNotNull { e ->
            val id = e.optString("id")
            session(id, e, id in joinedIds)
        }
        val joinedOnly = joined.mapNotNull { j ->
            val id = j.optString("eventId")
            if (events.any { it.id == id }) null else session(id, j, true)
        }
        return (events + joinedOnly).sortedBy { it.start }
    }

    private suspend fun token(creds: OctopusCredentials.Config, now: Long): String {
        tokenCache?.takeIf { it.forKeyHash == creds.apiKey.hashCode() && now - it.fetchedAt < TOKEN_MAX_AGE_MS }?.let { return it.token }
        val body = JSONObject()
            .put("query", "mutation FoldToken(${'$'}key: String!) { obtainKrakenToken(input: {APIKey: ${'$'}key}) { token } }")
            .put("variables", JSONObject().put("key", creds.apiKey))
        val json = JSONObject(GlanceNet.postJson(GRAPHQL_TOKEN, body.toString()))
        val token = json.optJSONObject("data")?.optJSONObject("obtainKrakenToken")?.optString("token")
            ?.takeIf { it.isNotBlank() }
            ?: throw java.io.IOException("No Kraken token")
        tokenCache = CachedToken(creds.apiKey.hashCode(), now, token)
        return token
    }

    fun forgetCaches() {
        tariffCache = null
        tokenCache = null
    }

    // --- what to show ---

    fun currentRate(rates: List<Rate>, now: Long): Rate? = rates.lastOrNull { it.from <= now && (it.to == null || now < it.to) }

    /** The run of rates below [threshold] starting now, or null when power isn't cheap now. */
    fun cheapNow(rates: List<Rate>, thresholdPence: Float, now: Long): Span? {
        val current = currentRate(rates, now) ?: return null
        if (current.pence >= thresholdPence) return null
        val end = runEnd(rates, current) { it.pence < thresholdPence } ?: return null
        return Span(current.from, end, current.pence)
    }

    /** The next run at or above [thresholdPence], if it is under way or starts within 3 h. */
    fun peak(rates: List<Rate>, thresholdPence: Float, now: Long): Span? {
        val first = rates.firstOrNull { it.pence >= thresholdPence && (it.to ?: Long.MAX_VALUE) > now } ?: return null
        if (first.from - now > PEAK_LEAD_MS) return null
        val end = runEnd(rates, first) { it.pence >= thresholdPence } ?: return null
        if (end - first.from > PEAK_MAX_MS) return null
        val highest = rates.filter { it.from >= first.from && it.from < end }.maxOfOrNull { it.pence } ?: first.pence
        return Span(first.from, end, highest)
    }

    /** End of the contiguous run of rates matching [keep] that contains [start]; null if open-ended. */
    private fun runEnd(rates: List<Rate>, start: Rate, keep: (Rate) -> Boolean): Long? {
        var end = start.to ?: return null
        for (r in rates) {
            if (r.from < end) continue
            if (r.from != end || !keep(r)) break
            end = r.to ?: return null
        }
        return end
    }

    sealed interface SavingPhase {
        val session: SavingSession
        data class Before(override val session: SavingSession, val minutesUntil: Long) : SavingPhase
        data class During(override val session: SavingSession, val minutesLeft: Long) : SavingPhase
    }

    fun savingPhase(sessions: List<SavingSession>, now: Long): SavingPhase? {
        val s = sessions.firstOrNull { it.end > now && it.start - now <= SAVING_LEAD_MS } ?: return null
        return if (now >= s.start) {
            SavingPhase.During(s, ((s.end - now + MINUTE - 1) / MINUTE).coerceAtLeast(1))
        } else {
            SavingPhase.Before(s, ((s.start - now + MINUTE - 1) / MINUTE).coerceAtLeast(1))
        }
    }

    fun score(phase: SavingPhase): Float = when (phase) {
        is SavingPhase.During -> SCORE_SAVING_DURING
        is SavingPhase.Before -> if (phase.minutesUntil <= 60) SCORE_SAVING_LAST_HOUR else SCORE_SAVING_LATER
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private const val TAG = "GlanceOctopus"
}

/**
 * Fold Launcher: the user's Octopus API key and account number, in no-backup storage, encrypted
 * with an AES-GCM key that never leaves the Android Keystore. Never logged.
 */
class OctopusCredentials private constructor(context: Context) {

    data class Config(val apiKey: String, val account: String) {
        override fun toString() = "Config(account=$account)"
    }

    private val dir = File(context.noBackupFilesDir, "octopus").apply { mkdirs() }
    private val file = File(dir, "credentials.bin")

    private val _config = MutableStateFlow(load())
    val config: StateFlow<Config?> = _config.asStateFlow()

    /** "••••abcd" for settings; never the whole key. */
    fun maskedKey(): String? = _config.value?.apiKey?.takeIf { it.isNotEmpty() }?.let { "••••" + it.takeLast(4) }

    @Synchronized
    fun save(apiKey: String?, account: String?) {
        val current = _config.value
        val key = apiKey?.trim()?.takeIf { it.isNotEmpty() } ?: current?.apiKey.orEmpty()
        val acct = account?.let { cleanAccount(it) } ?: current?.account.orEmpty()
        val json = JSONObject().put("apiKey", key).put("account", acct)
        runCatching { file.writeBytes(encrypt(json.toString().toByteArray(Charsets.UTF_8))) }
            .onFailure { Log.d(TAG, "Couldn't save Octopus settings: ${it.javaClass.simpleName}") }
        GlanceOctopus.forgetCaches()
        _config.value = Config(key, acct).takeIf { it.apiKey.isNotEmpty() || it.account.isNotEmpty() }
    }

    @Synchronized
    fun clear() {
        file.delete()
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        GlanceOctopus.forgetCaches()
        _config.value = null
    }

    /** Both parts entered. */
    val complete get() = _config.value?.let { it.apiKey.isNotEmpty() && it.account.isNotEmpty() } == true

    private fun load(): Config? {
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(String(decrypt(file.readBytes()), Charsets.UTF_8))
            Config(json.optString("apiKey"), json.optString("account"))
        }.onFailure { Log.d(TAG, "Stored Octopus settings unreadable: ${it.javaClass.simpleName}") }.getOrNull()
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
        private const val TAG = "OctopusCredentials"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "fold_octopus_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1

        /** "a-1234abcd " → "A-1234ABCD"; only letters, digits and dashes reach the URL. */
        fun cleanAccount(raw: String): String = raw.trim().uppercase().filter { it.isLetterOrDigit() || it == '-' }

        @Volatile private var instance: OctopusCredentials? = null

        fun get(context: Context): OctopusCredentials = instance ?: synchronized(this) {
            instance ?: OctopusCredentials(context.applicationContext).also { instance = it }
        }
    }
}
