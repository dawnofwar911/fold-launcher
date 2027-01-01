package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.about.ChangelogState
import app.lawnchair.ui.preferences.about.UpdateChannel
import app.lawnchair.ui.preferences.about.UpdateNotes
import app.lawnchair.ui.preferences.about.UpdateNotesSheet
import app.lawnchair.ui.preferences.about.UpdateNotesSheet.Outcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Updates sheet's notes load before it opens ([UpdateNotesSheet]): the check's own notes, the
 * cache (instant on reopening), a fetch within the timeout, then the channel's last notes for the
 * same installed build, or none.
 */
class UpdateNotesSheetTest {

    private fun key(
        channel: UpdateChannel = UpdateChannel.NIGHTLY,
        fromBuild: Int = 520,
        fromSha: String = "3bfac57",
        toBuild: Int = 530,
        toSha: String = "abc1234",
    ) = UpdateNotesSheet.Key(channel, fromBuild, fromSha, "fold-nightly", toBuild, toSha)

    private fun notes(title: String, latest: Int = 530) = ChangelogState(
        changes = listOf(UpdateNotes.Change(title = title, number = 1, sha = "abc1234", date = "2027-01-01T20:00:00Z")),
        currentBuildNumber = 520,
        latestBuildNumber = latest,
    )

    @Test fun knownNotesAreUsedAndCached() = runBlocking {
        val cache = UpdateNotesSheet.Cache()
        val known = notes("from the check")
        var fetched = 0
        val outcome = UpdateNotesSheet.load(key(), cache, known = known) { fetched++; null }
        assertTrue(outcome is Outcome.Fresh)
        assertSame(known, outcome.notes)
        assertEquals(0, fetched)
        assertSame(known, cache.exact(key()))
    }

    @Test fun fetchedNotesAreCachedSoReopeningIsInstant() = runBlocking {
        val cache = UpdateNotesSheet.Cache()
        val fresh = notes("fetched")
        var fetched = 0
        val first = UpdateNotesSheet.load(key(), cache) { fetched++; fresh }
        assertTrue(first is Outcome.Fresh)
        val second = UpdateNotesSheet.load(key(), cache) { fetched++; error("not fetched again") }
        assertTrue(second is Outcome.Cached)
        assertSame(fresh, second.notes)
        assertEquals(1, fetched)
    }

    @Test fun slowFetchTimesOutToOfflineWhenNothingLoadedBefore() = runBlocking {
        val cache = UpdateNotesSheet.Cache()
        val start = System.nanoTime()
        val outcome = UpdateNotesSheet.load(key(), cache, timeoutMs = 50) {
            delay(5_000)
            notes("too late")
        }
        val tookMs = (System.nanoTime() - start) / 1_000_000
        assertTrue(outcome is Outcome.Fallback)
        assertNull(outcome.notes)
        assertTrue("waited $tookMs ms", tookMs < 2_000)
        assertNull(cache.exact(key()))
    }

    @Test fun failedFetchFallsBackToTheChannelsLastNotesForTheSameInstalledBuild() = runBlocking {
        val cache = UpdateNotesSheet.Cache()
        val older = notes("older offer", latest = 525)
        cache.put(key(toBuild = 525, toSha = "aaa1111"), older)
        val outcome = UpdateNotesSheet.load(key(), cache) { throw java.io.IOException("offline") }
        assertTrue(outcome is Outcome.Fallback)
        assertSame(older, outcome.notes)
    }

    @Test fun nullFetchFallsBackToo() = runBlocking {
        val cache = UpdateNotesSheet.Cache()
        val older = notes("older offer", latest = 525)
        cache.put(key(toBuild = 525, toSha = "aaa1111"), older)
        val outcome = UpdateNotesSheet.load(key(), cache) { null }
        assertTrue(outcome is Outcome.Fallback)
        assertSame(older, outcome.notes)
    }

    @Test fun fallbackNeverUsesAnotherInstalledBuildOrChannel() = runBlocking {
        val cache = UpdateNotesSheet.Cache()
        cache.put(key(fromBuild = 500, fromSha = "0000000"), notes("from an older install"))
        cache.put(key(channel = UpdateChannel.STABLE), notes("stable"))
        val outcome = UpdateNotesSheet.load(key(), cache) { null }
        assertTrue(outcome is Outcome.Fallback)
        assertNull(outcome.notes)
    }

    @Test fun eachChannelKeepsItsOwnLastNotes() {
        val cache = UpdateNotesSheet.Cache()
        val nightly = notes("nightly")
        val stable = notes("stable")
        cache.put(key(), nightly)
        cache.put(key(channel = UpdateChannel.STABLE), stable)
        assertSame(nightly, cache.exact(key()))
        assertSame(stable, cache.exact(key(channel = UpdateChannel.STABLE)))
        // A newer offer on the nightly replaces only the nightly's
        val newer = notes("newer", latest = 540)
        cache.put(key(toBuild = 540, toSha = "bbb2222"), newer)
        assertNull(cache.exact(key()))
        assertSame(newer, cache.exact(key(toBuild = 540, toSha = "bbb2222")))
        assertSame(stable, cache.exact(key(channel = UpdateChannel.STABLE)))
    }

    @Test fun timeoutIsThreeSeconds() {
        assertEquals(3_000L, UpdateNotesSheet.FETCH_TIMEOUT_MS)
    }
}
