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
 * pins are unit tested (fold/parity/test); [EnhancedAppIdentity] asks PackageManager.
 *
 * Both apps sign with a private release key, rotated from a retired public CI key with an APK v3
 * lineage. Only the release key is trusted: on Android 9+ PackageManager.hasSigningCertificate
 * matches a rotated build by its release key. A build signed only with the retired key is rejected.
 */
object EnhancedAppPins {

    // Packages and SHA-256 pins from origami-core (core-protocol).
    const val ENHANCED_FEED_PACKAGE = Packages.ENHANCED_FEED
    const val ENHANCED_GLANCE_PACKAGE = Packages.ENHANCED_GLANCE

    /**
     * Enhanced Feed's release key (feed-release.p12, CN=Enhanced Feed). origami-core v0.2.1 moved
     * SigningPins' current pin to feed-release-2 and kept this one as RELEASE1; Origami keeps trusting
     * RELEASE1 for now (unchanged behaviour): its lineage is part of every feed-release-2 build, so
     * hasSigningCertificate matches old and new installs. Moving the pin is a separate change.
     */
    const val ENHANCED_FEED_CERT_SHA256 = SigningPins.ENHANCED_FEED_RELEASE1_CERT_SHA256

    /** Enhanced Glance's release key (glance-release.p12); as above, SigningPins' RELEASE1 since core v0.2.1. */
    const val ENHANCED_GLANCE_CERT_SHA256 = SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256

    data class Pin(
        val name: String,
        val packageName: String,
        val sha256: String,
    )

    val ENHANCED_FEED = Pin("Enhanced Feed", ENHANCED_FEED_PACKAGE, ENHANCED_FEED_CERT_SHA256)

    val ENHANCED_GLANCE = Pin("Enhanced Glance", ENHANCED_GLANCE_PACKAGE, ENHANCED_GLANCE_CERT_SHA256)

    /** "AB:CD:…" (colons, spaces or none; any case) to its 32 bytes. */
    fun sha256Bytes(fingerprint: String): ByteArray {
        val hex = fingerprint.filter { it.isLetterOrDigit() }
        require(hex.length == 64 && hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) {
            "not a SHA-256 fingerprint: $fingerprint"
        }
        return ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
