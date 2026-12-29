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

package app.lawnchair.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import app.lawnchair.util.EnhancedAppPins.Pin
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Origami: checks that an installed Enhanced Feed / Enhanced Glance is signed by its pinned release
 * key ([EnhancedAppPins]). Android 9+ asks PackageManager.hasSigningCertificate with the SHA-256 (a
 * v3 rotated APK matches its release key through its lineage); Android 8 hashes the v1/v2 signer,
 * which on a rotated build is still the retired key, so the apps aren't trusted there. Each
 * decision is logged once per package under the caller's tag (FoldFeed / FoldGlance, kept in the
 * shareable log). Never throws.
 */
object EnhancedAppIdentity {

    private val logged = ConcurrentHashMap<String, Boolean>()

    /** Whether [packageName] is signed by [pin]'s release key. */
    fun isTrusted(context: Context, packageName: String, pin: Pin, tag: String): Boolean {
        val trusted = runCatching { matches(context.packageManager, packageName, pin.sha256) }
            .getOrElse { e ->
                Log.w(tag, "identity: couldn't read $packageName's signing certificate", e)
                false
            }
        if (logged.put(packageName, trusted) != trusted) {
            if (trusted) {
                Log.i(tag, "identity: $packageName trusted, signed by the ${pin.name} release key")
            } else {
                Log.w(tag, "identity: $packageName NOT trusted, not signed by the ${pin.name} release key")
            }
        }
        return trusted
    }

    /** "trusted" / "not trusted", for the debug report. */
    fun describe(context: Context, packageName: String, pin: Pin, tag: String): String =
        if (isTrusted(context, packageName, pin, tag)) "trusted (release key)" else "not trusted"

    private fun matches(pm: PackageManager, packageName: String, sha256: String): Boolean {
        val bytes = EnhancedAppPins.sha256Bytes(sha256)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            // Same rule FeedBridge always had: one signer only.
            if (info.signingInfo?.hasMultipleSigners() != false) return false
            return pm.hasSigningCertificate(packageName, bytes, PackageManager.CERT_INPUT_SHA256)
        }
        @Suppress("DEPRECATION")
        val signatures = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
            ?: return false
        if (signatures.size != 1) return false
        val digest = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray())
        return digest.contentEquals(bytes)
    }
}
