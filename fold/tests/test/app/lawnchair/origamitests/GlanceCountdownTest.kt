package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.GlanceCountdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Glance timer countdown (`GlanceCountdown`): remaining time rounds down like
 * android.widget.Chronometer (Enhanced Glance docs/LAUNCHER_API.md), the 1-row title ticks just
 * past each second, and the 2-row bold countdown shows half a roll ahead so its roll is half done
 * on the second.
 */
class GlanceCountdownTest {

    @Test fun countdownRoundsDownLikeChronometer() {
        // Enhanced Glance docs/LAUNCHER_API.md: remaining time rounds down (android.widget.Chronometer, Samsung's Now Bar).
        assertEquals("0:00", GlanceCountdown.formatRemaining(1))
        assertEquals("0:00", GlanceCountdown.formatRemaining(999))
        assertEquals("0:01", GlanceCountdown.formatRemaining(1000))
        assertEquals("0:01", GlanceCountdown.formatRemaining(1999))
        assertEquals("0:00", GlanceCountdown.formatRemaining(0))
        assertEquals("0:00", GlanceCountdown.formatRemaining(-500))
        assertEquals("4:32", GlanceCountdown.formatRemaining(272_999))
        assertEquals("59:59", GlanceCountdown.formatRemaining(3_599_999))
        assertEquals("1:00:00", GlanceCountdown.formatRemaining(3_600_000))
        assertEquals("1:02:03", GlanceCountdown.formatRemaining(3_723_400))
        assertEquals("Timer 0:00", GlanceCountdown.title("Timer %s", endsAt = 1_000L, now = 1L))
        assertNull(GlanceCountdown.title("Timer %s", endsAt = 1_000L, now = 1_000L))
    }

    @Test fun oneRowTickLandsJustPastTheSecond() {
        // 5300 ms left reads 0:05 and turns 0:04 once under 5000 ms: 301 ms away.
        assertEquals(301L, GlanceCountdown.nextTickDelay(endsAt = 5_300L, now = 0L))
        assertEquals(1000L, GlanceCountdown.nextTickDelay(endsAt = 5_999L, now = 0L))
        assertEquals(16L, GlanceCountdown.nextTickDelay(endsAt = 5_000L, now = 0L))
        assertEquals(0L, GlanceCountdown.nextTickDelay(endsAt = 5_000L, now = 5_000L))
    }

    @Test fun boldCountdownRollIsHalfDoneOnTheSecond() {
        val roll = 240L
        val late = 8L
        // Shown half a roll ahead.
        assertEquals(4_880L, GlanceCountdown.rollingRemaining(endsAt = 5_000L, now = 0L, rollMs = roll))
        // 5500 ms left: ticks at 5119 left (120 ms before 0:05 -> 0:04), which already reads 0:04.
        val d = GlanceCountdown.rollingTickDelay(endsAt = 5_500L, now = 0L, rollMs = roll, lateMs = late)
        assertEquals(381L, d)
        assertEquals("0:04", GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(5_500L, d, roll)))
        assertEquals("0:05", GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(5_500L, d - 1, roll)))
        // Just after a roll started (5119 left): the next one is a whole second later.
        assertEquals(1000L, GlanceCountdown.rollingTickDelay(endsAt = 5_119L, now = 0L, rollMs = roll, lateMs = late))
        // Under 16 ms to the shifted second: fall back to the old tick, 8 ms past the real second.
        assertEquals(128L, GlanceCountdown.rollingTickDelay(endsAt = 5_120L, now = 0L, rollMs = roll, lateMs = late))
        assertEquals(141L, GlanceCountdown.rollingTickDelay(endsAt = 5_133L, now = 0L, rollMs = roll, lateMs = late))
        assertEquals(16L, GlanceCountdown.rollingTickDelay(endsAt = 5_135L, now = 0L, rollMs = roll, lateMs = late))
        // Last 120 ms (already 0:00): only the fallback tick, then nothing.
        assertEquals(108L, GlanceCountdown.rollingTickDelay(endsAt = 100L, now = 0L, rollMs = roll, lateMs = late))
        assertEquals(0L, GlanceCountdown.rollingTickDelay(endsAt = 100L, now = 100L, rollMs = roll, lateMs = late))
        // Ticking through 20 s (with late ticks): every second shown once, each change 1-120 ms before the real second.
        var now = 0L
        val endsAt = 20_350L
        var shown = GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(endsAt, now, roll))
        val seen = mutableListOf(shown)
        var i = 0
        while (endsAt - now > 0) {
            now += GlanceCountdown.rollingTickDelay(endsAt, now, roll, late) + (i++ % 3)
            val text = GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(endsAt, now, roll))
            if (text != shown) {
                val leftAfterChange = endsAt - now
                val secondsShown = text.substringAfter(':').toLong()
                assertTrue("changed at $leftAfterChange to $text", leftAfterChange - (secondsShown + 1) * 1000 in 1..120)
                seen += text
                shown = text
            }
        }
        assertEquals((20 downTo 0).map { GlanceCountdown.formatRemaining(it * 1000L) }, seen)
    }
}
