/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.handover

import android.content.Context
import android.util.Log
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/**
 * Origami: reads (only reads) the credentials the removed built-in Glance kept, so they can be
 * handed to Enhanced Glance. Each sits in no-backup storage as `[version 1][iv size][iv][AES-GCM
 * ciphertext + tag]`, sealed with its own Android Keystore key (the format of the old
 * OctopusCredentials, HomeAssistantCredentials and GoogleHomeCredentials). A missing Keystore key
 * is never created here: the file is then unreadable and reported as such. Values are never logged.
 */
internal object LegacyCredentials {
    private const val TAG = OrigamiHandover.TAG
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val FORMAT_VERSION: Byte = 1

    /** One stored credential: its no-backup folder, file and Keystore alias. */
    data class Store(val name: String, val file: String, val alias: String)

    val OCTOPUS = Store(HandoverMapping.STORE_OCTOPUS, "credentials.bin", "fold_octopus_v1")
    val HOME_ASSISTANT = Store(HandoverMapping.STORE_HOME_ASSISTANT, "credentials.bin", "fold_home_assistant_v1")
    val GOOGLE_HOME = Store(HandoverMapping.STORE_GOOGLE_HOME, "account.bin", "fold_google_home_v1")
    val ALL = listOf(OCTOPUS, HOME_ASSISTANT, GOOGLE_HOME)

    fun storeOf(name: String): Store? = ALL.firstOrNull { it.name == name }

    /** Which stores have something on disk (folder present with files, or a Keystore key). */
    fun present(context: Context): List<String> = ALL.filter { s ->
        File(context.noBackupFilesDir, s.name).listFiles()?.isNotEmpty() == true ||
            runCatching { keyStore().containsAlias(s.alias) }.getOrDefault(false)
    }.map { it.name }

    /** Stores that hold a file but couldn't be decrypted, filled by [read]. */
    class ReadResult(val credentials: HandoverMapping.Credentials, val unreadable: List<String>)

    fun read(context: Context): ReadResult {
        val unreadable = mutableListOf<String>()
        fun json(store: Store): JSONObject? {
            val f = File(File(context.noBackupFilesDir, store.name), store.file)
            if (!f.isFile) return null
            return runCatching { JSONObject(String(decrypt(f.readBytes(), store.alias), Charsets.UTF_8)) }
                .onFailure {
                    unreadable += store.name
                    Log.w(TAG, "stored ${store.name} credentials unreadable: ${it.javaClass.simpleName}")
                }
                .getOrNull()
        }
        val octopus = json(OCTOPUS)
        val ha = json(HOME_ASSISTANT)
        val gh = json(GOOGLE_HOME)
        val creds = HandoverMapping.Credentials(
            octopusApiKey = octopus?.optString("apiKey"),
            octopusAccount = octopus?.optString("account"),
            haUrl = ha?.optString("baseUrl"),
            haToken = ha?.optString("token"),
            googleHomeMasterToken = gh?.optString("masterToken"),
            googleHomeAndroidId = gh?.optString("androidId"),
            googleHomeEmail = gh?.optString("email"),
        )
        return ReadResult(creds, unreadable)
    }

    /** Deletes one store's folder and its Keystore key. */
    fun delete(context: Context, store: Store) {
        File(context.noBackupFilesDir, store.name).deleteRecursively()
        runCatching {
            val ks = keyStore()
            if (ks.containsAlias(store.alias)) ks.deleteEntry(store.alias)
        }.onFailure { Log.w(TAG, "couldn't delete the ${store.name} Keystore key", it) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun decrypt(blob: ByteArray, alias: String): ByteArray {
        require(blob.size > 2 && blob[0] == FORMAT_VERSION) { "unknown format" }
        val key = keyStore().getKey(alias, null) as? SecretKey ?: error("no Keystore key")
        val ivSize = blob[1].toInt()
        require(ivSize in 1..32 && blob.size > 2 + ivSize) { "bad iv" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(2, 2 + ivSize)))
        return cipher.doFinal(blob, 2 + ivSize, blob.size - 2 - ivSize)
    }
}
