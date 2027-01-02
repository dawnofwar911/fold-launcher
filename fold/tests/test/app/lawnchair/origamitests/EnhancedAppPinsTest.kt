package app.lawnchair.origamitests

import app.lawnchair.util.EnhancedAppPins
import app.lawnchair.util.EnhancedAppPins.Pin
import dev.dawnofwar911.core.protocol.SigningPins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pin-matching helper behind every Enhanced Glance / Enhanced Feed trust check (Glance provider,
 * feed picker and overlay bridge, debug report). [EnhancedAppPins.firstMatch] stands in for
 * PackageManager.hasSigningCertificate: each fake below answers true for the certificates a given
 * install's v3 lineage contains.
 */
class EnhancedAppPinsTest {

    private fun bytes(fp: String) = EnhancedAppPins.sha256Bytes(fp).toList()

    /** A fake hasSigningCertificate for an install whose lineage holds [lineage]. */
    private fun install(vararg lineage: String): (ByteArray) -> Boolean {
        val set = lineage.map { bytes(it) }.toSet()
        return { it.toList() in set }
    }

    private val pins = listOf(
        Triple(EnhancedAppPins.ENHANCED_GLANCE, SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256, SigningPins.ENHANCED_GLANCE_LEGACY_CERT_SHA256),
        Triple(EnhancedAppPins.ENHANCED_FEED, SigningPins.ENHANCED_FEED_RELEASE1_CERT_SHA256, SigningPins.ENHANCED_FEED_LEGACY_CERT_SHA256),
    )

    @Test fun pinsAreTheNewRelease2Certs() {
        assertEquals(
            "1D:3E:E5:87:84:24:F6:C7:D0:FD:72:92:B7:DA:20:A0:54:E0:F9:4E:9B:7E:28:EF:9C:71:80:5F:CE:38:DA:40",
            EnhancedAppPins.ENHANCED_GLANCE.sha256,
        )
        assertEquals(
            "E0:F1:B0:4F:5B:C5:EA:D9:39:4D:67:96:3C:63:42:D5:AB:1D:B2:8D:00:21:74:A6:A2:92:E1:BA:77:51:34:C7",
            EnhancedAppPins.ENHANCED_FEED.sha256,
        )
        assertEquals(listOf(SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256), EnhancedAppPins.ENHANCED_GLANCE.alsoAccepted)
        assertEquals(listOf(SigningPins.ENHANCED_FEED_RELEASE1_CERT_SHA256), EnhancedAppPins.ENHANCED_FEED.alsoAccepted)
        assertEquals(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256, EnhancedAppPins.ENHANCED_FEED.sha256)
        assertEquals(EnhancedAppPins.ENHANCED_GLANCE_CERT_SHA256, EnhancedAppPins.ENHANCED_GLANCE.sha256)
        // the fingerprints parse to 32 bytes, differ, and case and separators don't matter
        val feed = EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256)
        val glance = EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_GLANCE_CERT_SHA256)
        assertEquals(32, feed.size)
        assertEquals(32, glance.size)
        assertFalse("pins must differ", feed.contentEquals(glance))
        assertEquals(0xE0.toByte(), feed[0])
        assertEquals(0xC7.toByte(), feed[31])
        assertEquals(0x1D.toByte(), glance[0])
        assertEquals(0x40.toByte(), glance[31])
        assertTrue(feed.contentEquals(EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256.lowercase().replace(":", ""))))
        assertFalse(runCatching { EnhancedAppPins.sha256Bytes("E0:F1") }.isSuccess)
    }

    @Test fun newBuildWithFullLineageMatchesCurrentPinFirst() {
        pins.forEach { (pin, release1, ci) ->
            assertEquals(0, EnhancedAppPins.firstMatch(pin, install(ci, release1, pin.sha256)))
        }
    }

    @Test fun oldRelease1InstallStillTrusted() {
        // Enhanced app not updated yet, Origami already on the new pins: no loss of Glance / Feed.
        pins.forEach { (pin, release1, ci) ->
            assertEquals(1, EnhancedAppPins.firstMatch(pin, install(ci, release1)))
        }
    }

    @Test fun ciOnlyBuildRejected() {
        pins.forEach { (pin, _, ci) ->
            assertEquals(-1, EnhancedAppPins.firstMatch(pin, install(ci)))
        }
        // the retired public CI key is never accepted; the retired release-1 key is
        val trusted = EnhancedAppPins.ENHANCED_FEED.accepted + EnhancedAppPins.ENHANCED_GLANCE.accepted
        assertTrue(SigningPins.ENHANCED_FEED_RELEASE1_CERT_SHA256 in trusted)
        assertTrue(SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256 in trusted)
        assertFalse(SigningPins.ENHANCED_FEED_LEGACY_CERT_SHA256 in trusted)
        assertFalse(SigningPins.ENHANCED_GLANCE_LEGACY_CERT_SHA256 in trusted)
    }

    @Test fun otherSignerRejected() {
        pins.forEach { (pin, _, _) ->
            assertEquals(-1, EnhancedAppPins.firstMatch(pin, install(SigningPins.ORIGAMI_CERT_SHA256)))
            assertEquals(-1, EnhancedAppPins.firstMatch(pin) { false })
        }
        // Glance's keys don't vouch for Feed and vice versa.
        assertEquals(-1, EnhancedAppPins.firstMatch(EnhancedAppPins.ENHANCED_FEED, install(EnhancedAppPins.ENHANCED_GLANCE.sha256, SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256)))
    }

    @Test fun throwingLookupIsNoMatchAndDoesNotHideLaterPin() {
        val pin = EnhancedAppPins.ENHANCED_GLANCE
        val current = bytes(pin.sha256)
        val r1 = bytes(SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256)
        val idx = EnhancedAppPins.firstMatch(pin) {
            when (it.toList()) {
                current -> throw SecurityException("boom")
                r1 -> true
                else -> false
            }
        }
        assertEquals(1, idx)
        assertEquals(-1, EnhancedAppPins.firstMatch(pin) { throw IllegalStateException() })
    }

    @Test fun stopsAtFirstMatch() {
        var asked = 0
        EnhancedAppPins.firstMatch(EnhancedAppPins.ENHANCED_FEED) { asked++; true }
        assertEquals(1, asked)
    }

    @Test fun digestMatchesAnyAcceptedPin() {
        pins.forEach { (pin, release1, ci) ->
            assertTrue(EnhancedAppPins.digestMatches(pin, EnhancedAppPins.sha256Bytes(pin.sha256)))
            assertTrue(EnhancedAppPins.digestMatches(pin, EnhancedAppPins.sha256Bytes(release1)))
            assertFalse(EnhancedAppPins.digestMatches(pin, EnhancedAppPins.sha256Bytes(ci)))
        }
    }

    @Test fun keyLabels() {
        val pin = Pin("X", "x", SigningPins.ENHANCED_GLANCE_CERT_SHA256, listOf(SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256))
        assertEquals("current release key", pin.keyLabel(0))
        assertEquals("retired release-1 key", pin.keyLabel(1))
        assertEquals(2, pin.accepted.size)
    }
}
