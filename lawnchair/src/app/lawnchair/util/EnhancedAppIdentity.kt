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
 * Origami: checks that an installed Enhanced Feed / Enhanced Glance is signed by one of its pinned
 * release keys ([EnhancedAppPins]: the current release-2 key or the retired release-1 key). Android
 * 9+ asks PackageManager.hasSigningCertificate with each SHA-256 in turn (a v3 rotated APK matches
 * every key in its lineage); Android 8 hashes the single v1/v2 signer, which on a rotated build is
 * still the retired CI key, so the apps aren't trusted there. Each decision is logged once per
 * package (and again when it changes) under the caller's tag (FoldFeed / FoldGlance, kept in the
 * shareable log). Never throws.
 */
object EnhancedAppIdentity {

    private val logged = ConcurrentHashMap<String, Int>()

    /** Whether [packageName] is signed by one of [pin]'s accepted release keys. */
    fun isTrusted(context: Context, packageName: String, pin: Pin, tag: String): Boolean {
        val match = runCatching { matchIndex(context.packageManager, packageName, pin) }
            .getOrElse { e ->
                Log.w(tag, "identity: couldn't read $packageName's signing certificate", e)
                -1
            }
        if (logged.put(packageName, match) != match) {
            if (match >= 0) {
                Log.i(tag, "identity: $packageName trusted, signed by the ${pin.name} ${pin.keyLabel(match)}")
            } else {
                Log.w(tag, "identity: $packageName NOT trusted, not signed by a ${pin.name} release key")
            }
        }
        return match >= 0
    }

    /** "trusted (…key)" / "not trusted", for the debug report. */
    fun describe(context: Context, packageName: String, pin: Pin, tag: String): String {
        if (!isTrusted(context, packageName, pin, tag)) return "not trusted"
        val match = logged[packageName] ?: 0
        return "trusted (${pin.keyLabel(match)})"
    }

    private fun matchIndex(pm: PackageManager, packageName: String, pin: Pin): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            // Same rule FeedBridge always had: one signer only.
            if (info.signingInfo?.hasMultipleSigners() != false) return -1
            return EnhancedAppPins.firstMatch(pin) { bytes ->
                pm.hasSigningCertificate(packageName, bytes, PackageManager.CERT_INPUT_SHA256)
            }
        }
        @Suppress("DEPRECATION")
        val signatures = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
            ?: return -1
        if (signatures.size != 1) return -1
        val digest = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray())
        return EnhancedAppPins.firstMatch(pin) { it.contentEquals(digest) }
    }
}
