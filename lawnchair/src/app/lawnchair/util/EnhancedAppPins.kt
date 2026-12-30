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

import dev.dawnofwar911.core.protocol.Packages
import dev.dawnofwar911.core.protocol.SigningPins

/**
 * Origami: who Enhanced Feed and Enhanced Glance must be signed by. Pure (no Android types), so the
 * pins are unit tested (fold/tests); [EnhancedAppIdentity] asks PackageManager.
 *
 * Both apps sign with a private release key, rotated with an APK v3 lineage
 * (ci -> X-release -> X-release-2, since 30 Dec 2026). An app is trusted when it is signed by its
 * current release-2 key OR its retired release-1 key: on Android 9+ PackageManager.hasSigningCertificate
 * honours the lineage, so a release-2 build matches both pins and a release-1 build (not updated yet)
 * matches the release-1 pin. A build signed only with the retired public CI key matches neither and
 * is rejected, as before.
 */
object EnhancedAppPins {

    // Packages and SHA-256 pins from origami-core (core-protocol).
    const val ENHANCED_FEED_PACKAGE = Packages.ENHANCED_FEED
    const val ENHANCED_GLANCE_PACKAGE = Packages.ENHANCED_GLANCE

    /** Enhanced Feed's current release key (feed-release-2, CN=Enhanced Feed). */
    const val ENHANCED_FEED_CERT_SHA256 = SigningPins.ENHANCED_FEED_CERT_SHA256

    /** Enhanced Feed's retired release key (feed-release), accepted for installs not updated yet. */
    const val ENHANCED_FEED_RELEASE1_CERT_SHA256 = SigningPins.ENHANCED_FEED_RELEASE1_CERT_SHA256

    /** Enhanced Glance's current release key (glance-release-2, CN=Enhanced Glance). */
    const val ENHANCED_GLANCE_CERT_SHA256 = SigningPins.ENHANCED_GLANCE_CERT_SHA256

    /** Enhanced Glance's retired release key (glance-release), accepted for installs not updated yet. */
    const val ENHANCED_GLANCE_RELEASE1_CERT_SHA256 = SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256

    /**
     * An app and the SHA-256 certificate pins it may be signed by, in order of preference: [sha256]
     * (the current release key) first, then [alsoAccepted] (retired release keys).
     */
    data class Pin(
        val name: String,
        val packageName: String,
        val sha256: String,
        val alsoAccepted: List<String> = emptyList(),
    ) {
        /** Every accepted pin, current first. */
        val accepted: List<String> get() = listOf(sha256) + alsoAccepted

        /** A label for the pin at [index] of [accepted], for the log. */
        fun keyLabel(index: Int): String = if (index == 0) "current release key" else "retired release-$index key"
    }

    val ENHANCED_FEED = Pin(
        "Enhanced Feed",
        ENHANCED_FEED_PACKAGE,
        ENHANCED_FEED_CERT_SHA256,
        listOf(ENHANCED_FEED_RELEASE1_CERT_SHA256),
    )

    val ENHANCED_GLANCE = Pin(
        "Enhanced Glance",
        ENHANCED_GLANCE_PACKAGE,
        ENHANCED_GLANCE_CERT_SHA256,
        listOf(ENHANCED_GLANCE_RELEASE1_CERT_SHA256),
    )

    /**
     * The index in [Pin.accepted] of the first pin [hasCert] says the package is signed by, or -1.
     * [hasCert] is asked with each pin's 32 bytes in order and stops at the first match; a pin that
     * makes it throw counts as no match, so one bad lookup can't hide a pin that would match.
     */
    fun firstMatch(pin: Pin, hasCert: (ByteArray) -> Boolean): Int {
        pin.accepted.forEachIndexed { i, fp ->
            val ok = runCatching { hasCert(sha256Bytes(fp)) }.getOrDefault(false)
            if (ok) return i
        }
        return -1
    }

    /** Whether a single signer's SHA-256 [digest] equals any of [pin]'s accepted pins. */
    fun digestMatches(pin: Pin, digest: ByteArray): Boolean =
        firstMatch(pin) { it.contentEquals(digest) } >= 0

    /** "AB:CD:…" (colons, spaces or none; any case) to its 32 bytes. */
    fun sha256Bytes(fingerprint: String): ByteArray {
        val hex = fingerprint.filter { it.isLetterOrDigit() }
        require(hex.length == 64 && hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) {
            "not a SHA-256 fingerprint: $fingerprint"
        }
        return ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
