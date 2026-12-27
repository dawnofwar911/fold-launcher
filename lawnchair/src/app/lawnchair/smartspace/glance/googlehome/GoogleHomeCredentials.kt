package app.lawnchair.smartspace.glance.googlehome

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Fold Launcher: the Google account master token (and the android_id it was issued to) that
 * lets the launcher read the user's Google Home speakers.
 *
 * Stored only in the app's no-backup storage, encrypted with an AES-GCM key that never leaves
 * the Android Keystore. Never logged. [signOut] deletes the file, the key and every cache.
 */
class GoogleHomeCredentials private constructor(context: Context) {

    data class Account(val masterToken: String, val androidId: String, val email: String?) {
        // Never print the token.
        override fun toString() = "Account(email=$email)"
    }

    private val dir = File(context.noBackupFilesDir, "google_home").apply { mkdirs() }
    private val accountFile = File(dir, "account.bin")
    private val homeGraphFile = File(dir, "homegraph.bin")

    private val _signedIn = MutableStateFlow(accountFile.exists())
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    @Volatile private var cachedAccount: Account? = null

    @Synchronized
    fun account(): Account? {
        cachedAccount?.let { return it }
        if (!accountFile.exists()) return null
        return runCatching {
            val json = JSONObject(String(decrypt(accountFile.readBytes()), Charsets.UTF_8))
            Account(
                masterToken = json.getString("masterToken"),
                androidId = json.getString("androidId"),
                email = json.optString("email").takeIf { it.isNotEmpty() },
            )
        }.onFailure {
            Log.d(TAG, "Stored Google Home account unreadable: ${it.javaClass.simpleName}")
        }.getOrNull()?.also { cachedAccount = it }
    }

    @Synchronized
    fun save(account: Account) {
        val json = JSONObject()
            .put("masterToken", account.masterToken)
            .put("androidId", account.androidId)
            .put("email", account.email ?: "")
        writeAtomically(accountFile, encrypt(json.toString().toByteArray(Charsets.UTF_8)))
        cachedAccount = account
        homeGraphFile.delete()
        _signedIn.value = true
    }

    /** The home graph's speakers and when they were read; their local tokens are secrets too. */
    @Synchronized
    fun cachedHomeGraph(): Pair<Long, List<HomeGraphDevice>>? {
        if (!homeGraphFile.exists()) return null
        return runCatching {
            val json = JSONObject(String(decrypt(homeGraphFile.readBytes()), Charsets.UTF_8))
            val items = json.getJSONArray("devices")
            json.getLong("fetchedAt") to List(items.length()) { i ->
                val item = items.getJSONObject(i)
                HomeGraphDevice(
                    name = item.getString("name"),
                    localAuthToken = item.getString("token"),
                    uniqueId = item.getString("uniqueId"),
                )
            }
        }.getOrNull()
    }

    @Synchronized
    fun saveHomeGraph(fetchedAt: Long, devices: List<HomeGraphDevice>) {
        if (!accountFile.exists()) return
        val items = org.json.JSONArray()
        devices.forEach {
            items.put(
                JSONObject()
                    .put("name", it.name)
                    .put("token", it.localAuthToken)
                    .put("uniqueId", it.uniqueId),
            )
        }
        val json = JSONObject().put("fetchedAt", fetchedAt).put("devices", items)
        writeAtomically(homeGraphFile, encrypt(json.toString().toByteArray(Charsets.UTF_8)))
    }

    @Synchronized
    fun clearHomeGraph() {
        homeGraphFile.delete()
    }

    @Synchronized
    fun signOut() {
        cachedAccount = null
        dir.listFiles()?.forEach { it.delete() }
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        _signedIn.value = false
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun key(): SecretKey {
        val keyStore = keyStore()
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    /** [version byte][12-byte IV][ciphertext + tag] */
    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain)
        return byteArrayOf(FORMAT_VERSION) + byteArrayOf(iv.size.toByte()) + iv + sealed
    }

    private fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 2 && blob[0] == FORMAT_VERSION)
        val ivSize = blob[1].toInt()
        val iv = blob.copyOfRange(2, 2 + ivSize)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return cipher.doFinal(blob, 2 + ivSize, blob.size - 2 - ivSize)
    }

    companion object {
        private const val TAG = "GoogleHomeCredentials"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "fold_google_home_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1

        @Volatile private var instance: GoogleHomeCredentials? = null

        fun get(context: Context): GoogleHomeCredentials = instance ?: synchronized(this) {
            instance ?: GoogleHomeCredentials(context.applicationContext).also { instance = it }
        }

        /** A random 16-hex-digit android_id, as glocaltokens generates. */
        fun newAndroidId(): String {
            val random = SecureRandom()
            return buildString { repeat(16) { append("0123456789abcdef"[random.nextInt(16)]) } }
        }
    }
}

/** One Google Cast speaker from the account's home graph. */
data class HomeGraphDevice(
    val name: String,
    val localAuthToken: String,
    val uniqueId: String,
) {
    // Never print the token.
    override fun toString() = "HomeGraphDevice(name=$name)"
}
