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
 * decision is unit tested (fold/parity/test); [EnhancedAppIdentity] asks PackageManager.
 *
 * Both apps rotated from a committed (public) CI key to a private release key with an APK v3
 * lineage. A rotated build carries the old key in its lineage, so it matches both pins; a build from
 * before the rotation matches only the legacy pin, which is still accepted so nothing breaks while
 * those builds are installed.
 */
object EnhancedAppPins {

    // Packages and SHA-256 pins from origami-core (core-protocol); the ACCEPT_LEGACY_* policy and the
    // verdict stay Origami's own.
    const val ENHANCED_FEED_PACKAGE = Packages.ENHANCED_FEED
    const val ENHANCED_GLANCE_PACKAGE = Packages.ENHANCED_GLANCE

    /** Enhanced Feed's release key (feed-release.p12, CN=Enhanced Feed). */
    const val ENHANCED_FEED_CERT_SHA256 = SigningPins.ENHANCED_FEED_CERT_SHA256

    /**
     * Enhanced Feed's retired public CI key (signing/ci.p12, CN=Enhanced Feed CI), the one
     * FeedBridge used to match as Signature.hashCode() 0xa5fc8e14.
     */
    const val ENHANCED_FEED_LEGACY_CERT_SHA256 = SigningPins.ENHANCED_FEED_LEGACY_CERT_SHA256

    /** Enhanced Glance's release key. */
    const val ENHANCED_GLANCE_CERT_SHA256 = SigningPins.ENHANCED_GLANCE_CERT_SHA256

    /** Enhanced Glance's retired public CI key (signing/ci.p12, CN=Enhanced Glance CI; hashCode 0x2ff34788). */
    const val ENHANCED_GLANCE_LEGACY_CERT_SHA256 = SigningPins.ENHANCED_GLANCE_LEGACY_CERT_SHA256

    /**
     * Still trust an Enhanced Feed build signed only with the retired public CI key.
     * TODO(origami): set to false (then delete the legacy pin) one release after Enhanced Feed's
     *  rotated build (v3 lineage to feed-release) ships. Anyone holding the public key can sign a
     *  fake dev.dawnofwar911.enhancedfeed while this is true.
     */
    const val ACCEPT_LEGACY_ENHANCED_FEED_CERT = true

    /**
     * Still trust an Enhanced Glance build signed only with the retired public CI key (the build
     * most phones have today). TODO(origami): set to false one release after Enhanced Glance's
     * rotated build ships.
     */
    const val ACCEPT_LEGACY_ENHANCED_GLANCE_CERT = true

    data class Pin(
        val name: String,
        val packageName: String,
        val currentSha256: String,
        val legacySha256: String,
        val acceptLegacy: Boolean,
    )

    val ENHANCED_FEED = Pin(
        "Enhanced Feed",
        ENHANCED_FEED_PACKAGE,
        ENHANCED_FEED_CERT_SHA256,
        ENHANCED_FEED_LEGACY_CERT_SHA256,
        ACCEPT_LEGACY_ENHANCED_FEED_CERT,
    )

    val ENHANCED_GLANCE = Pin(
        "Enhanced Glance",
        ENHANCED_GLANCE_PACKAGE,
        ENHANCED_GLANCE_CERT_SHA256,
        ENHANCED_GLANCE_LEGACY_CERT_SHA256,
        ACCEPT_LEGACY_ENHANCED_GLANCE_CERT,
    )

    enum class Verdict {
        /** Signed by (or rotated to) the release key. */
        CURRENT,

        /** Signed only by the retired public key, accepted while the legacy flag is on. */
        LEGACY,

        /** Neither, or legacy only with the flag off. */
        REJECTED,
    }

    /** The decision from what the package's signing certificates matched. */
    fun verdict(matchesCurrent: Boolean, matchesLegacy: Boolean, acceptLegacy: Boolean): Verdict = when {
        matchesCurrent -> Verdict.CURRENT
        matchesLegacy && acceptLegacy -> Verdict.LEGACY
        else -> Verdict.REJECTED
    }

    /** "AB:CD:…" (colons, spaces or none; any case) to its 32 bytes. */
    fun sha256Bytes(fingerprint: String): ByteArray {
        val hex = fingerprint.filter { it.isLetterOrDigit() }
        require(hex.length == 64 && hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) {
            "not a SHA-256 fingerprint: $fingerprint"
        }
        return ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
