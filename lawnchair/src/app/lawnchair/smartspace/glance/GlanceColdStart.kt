package app.lawnchair.smartspace.glance

import android.os.SystemClock
import android.util.Log

/**
 * Fold Launcher: timing of At a Glance on a cold start, from Launcher onCreate to the first card.
 *
 * Read it with `adb logcat -s FoldGlance`. Lines:
 * - `cold start: cache N card(s) ready after X ms`: the stored cards were read.
 * - `cold start: <Source> first report after X ms`: each data source's first answer (the slow ones
 *   are the ones that used to hold every card back).
 * - `cold start: first card after X ms (N from cache, k/n sources reported)`: what the Glance
 *   got first.
 * - `cold start: all n sources reported after X ms`.
 */
object GlanceColdStart {

    private const val TAG = "FoldGlance"

    @Volatile
    private var createdAt = 0L
    private val reported = HashSet<String>()

    @Volatile
    private var firstCardLogged = false

    @Volatile
    private var allLogged = false

    /** Launcher onCreate: starts a new measurement. */
    @JvmStatic
    fun markLauncherCreate() {
        createdAt = SystemClock.elapsedRealtime()
        synchronized(reported) { reported.clear() }
        firstCardLogged = false
        allLogged = false
    }

    private fun sinceCreate(): Long = if (createdAt == 0L) -1L else SystemClock.elapsedRealtime() - createdAt

    fun cacheLoaded(count: Int) {
        if (createdAt == 0L) return
        Log.i(TAG, "cold start: cache $count card(s) ready after ${sinceCreate()} ms")
    }

    fun sourceReported(source: String) {
        if (createdAt == 0L || allLogged) return
        val first = synchronized(reported) { reported.add(source) }
        if (first) Log.i(TAG, "cold start: $source first report after ${sinceCreate()} ms")
    }

    fun allReported(total: Int) {
        if (createdAt == 0L || allLogged) return
        allLogged = true
        Log.i(TAG, "cold start: all $total sources reported after ${sinceCreate()} ms")
    }

    fun firstCard(count: Int, fromCache: Int, reportedSources: Int, totalSources: Int) {
        if (createdAt == 0L || firstCardLogged || count == 0) return
        firstCardLogged = true
        Log.i(
            TAG,
            "cold start: first card after ${sinceCreate()} ms " +
                "($count card(s), $fromCache from cache, $reportedSources/$totalSources sources reported)",
        )
    }
}
