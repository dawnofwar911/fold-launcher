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
import app.lawnchair.util.EnhancedAppPins.Verdict
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Origami: checks that an installed Enhanced Feed / Enhanced Glance is signed by its pinned
 * certificate ([EnhancedAppPins]). Android 9+ asks PackageManager.hasSigningCertificate with the
 * SHA-256 (a v3 rotated APK matches its release key and, through its lineage, the retired key);
 * Android 8 hashes the v1/v2 signer. Each decision is logged once per package under the caller's tag
 * (FoldFeed / FoldGlance, kept in the shareable log). Never throws.
 */
object EnhancedAppIdentity {

    private val logged = ConcurrentHashMap<String, Verdict>()

    fun check(context: Context, packageName: String, pin: Pin, tag: String): Verdict {
        val verdict = runCatching {
            val pm = context.packageManager
            val current = matches(pm, packageName, pin.currentSha256)
            val legacy = !current && matches(pm, packageName, pin.legacySha256)
            EnhancedAppPins.verdict(current, legacy, pin.acceptLegacy)
        }.getOrElse { e ->
            Log.w(tag, "identity: couldn't read $packageName's signing certificate", e)
            Verdict.REJECTED
        }
        if (logged.put(packageName, verdict) != verdict) {
            val why = when (verdict) {
                Verdict.CURRENT -> "trusted, signed by the ${pin.name} release key"
                Verdict.LEGACY -> "trusted for now, signed by the retired ${pin.name} CI key (legacy accepted)"
                Verdict.REJECTED -> "NOT trusted, signing certificate isn't pinned" +
                    if (!pin.acceptLegacy) " (retired CI key no longer accepted)" else ""
            }
            val level = if (verdict == Verdict.REJECTED) Log.WARN else Log.INFO
            Log.println(level, tag, "identity: $packageName $why")
        }
        return verdict
    }

    fun isTrusted(context: Context, packageName: String, pin: Pin, tag: String): Boolean =
        check(context, packageName, pin, tag) != Verdict.REJECTED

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
