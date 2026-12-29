package app.lawnchair.parity

import app.lawnchair.feed.FeedClock
import app.lawnchair.util.EnhancedAppPins
import app.lawnchair.util.EnhancedAppPins.Verdict
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami-only pure logic that sits beside the shared fixtures: the feed header's wall clock
 * (Enhanced Feed's FeedClock follows the same rule) and the Enhanced Feed / Enhanced Glance
 * signing pins.
 */
class OrigamiLogicTest {

    private fun at(h: Int, m: Int, s: Int = 0, nanos: Int = 0) = LocalDateTime.of(2026, 12, 29, h, m, s, nanos)

    @Test fun clockTicksJustAfterEveryGreetingBoundary() {
        // 04:59:30 -> 30 s to 05:00 (morning) + slack
        assertEquals(30_000L + FeedClock.SLACK_MS, FeedClock.millisUntilNextHour(at(4, 59, 30)))
        assertEquals(500L + FeedClock.SLACK_MS, FeedClock.millisUntilNextHour(at(11, 59, 59, 500_000_000)))
        assertEquals(60_000L + FeedClock.SLACK_MS, FeedClock.millisUntilNextHour(at(17, 59)))
        // exactly on the hour waits the full next hour
        assertEquals(3_600_000L + FeedClock.SLACK_MS, FeedClock.millisUntilNextHour(at(12, 0)))
        // 23:30 -> midnight (the date) is 30 min away
        assertEquals(1_800_000L + FeedClock.SLACK_MS, FeedClock.millisUntilNextHour(at(23, 30)))
        // never more than an hour, so 05:00 / 12:00 / 18:00 / 00:00 are each caught within the slack
        for (h in 0..23) for (m in listOf(0, 1, 29, 59)) {
            val wait = FeedClock.millisUntilNextHour(at(h, m))
            assertTrue("wait at $h:$m = $wait", wait in 1..3_600_000L + FeedClock.SLACK_MS)
        }
    }

    @Test fun greetingBoundaries() {
        val expected = mapOf(
            0 to FeedClock.Greeting.EVENING, 4 to FeedClock.Greeting.EVENING,
            5 to FeedClock.Greeting.MORNING, 11 to FeedClock.Greeting.MORNING,
            12 to FeedClock.Greeting.AFTERNOON, 17 to FeedClock.Greeting.AFTERNOON,
            18 to FeedClock.Greeting.EVENING, 23 to FeedClock.Greeting.EVENING,
        )
        expected.forEach { (hour, greeting) -> assertEquals("hour $hour", greeting, FeedClock.greeting(hour)) }
    }

    @Test fun signingPinsParse() {
        val pins = listOf(
            EnhancedAppPins.ENHANCED_FEED_CERT_SHA256,
            EnhancedAppPins.ENHANCED_FEED_LEGACY_CERT_SHA256,
            EnhancedAppPins.ENHANCED_GLANCE_CERT_SHA256,
            EnhancedAppPins.ENHANCED_GLANCE_LEGACY_CERT_SHA256,
        ).map { EnhancedAppPins.sha256Bytes(it) }
        pins.forEach { assertEquals(32, it.size) }
        assertEquals("pins must all differ", 4, pins.map { it.toList() }.toSet().size)
        val feed = EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256)
        assertEquals(0x51.toByte(), feed[0])
        assertEquals(0x8C.toByte(), feed[31])
        // case and separators don't matter
        assertTrue(feed.contentEquals(EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256.lowercase().replace(":", ""))))
        assertFalse(runCatching { EnhancedAppPins.sha256Bytes("51:D5") }.isSuccess)
    }

    @Test fun signingVerdict() {
        assertEquals(Verdict.CURRENT, EnhancedAppPins.verdict(matchesCurrent = true, matchesLegacy = true, acceptLegacy = false))
        assertEquals(Verdict.CURRENT, EnhancedAppPins.verdict(matchesCurrent = true, matchesLegacy = false, acceptLegacy = false))
        assertEquals(Verdict.LEGACY, EnhancedAppPins.verdict(matchesCurrent = false, matchesLegacy = true, acceptLegacy = true))
        assertEquals(Verdict.REJECTED, EnhancedAppPins.verdict(matchesCurrent = false, matchesLegacy = true, acceptLegacy = false))
        assertEquals(Verdict.REJECTED, EnhancedAppPins.verdict(matchesCurrent = false, matchesLegacy = false, acceptLegacy = true))
        // Until the rotated builds have shipped, today's unrotated builds must keep working.
        assertTrue(EnhancedAppPins.ENHANCED_FEED.acceptLegacy)
        assertTrue(EnhancedAppPins.ENHANCED_GLANCE.acceptLegacy)
    }
}
