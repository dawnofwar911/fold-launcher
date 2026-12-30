package app.lawnchair.foldmotion

import java.util.Locale

/**
 * Home's reload around an unfold (pure, see UnfoldBindTest).
 *
 * Build 273 (Alex, 19:22 log): every fold between the screens reloads home from the database
 * (LauncherModel.forceReload after the device profile's model state changed), and its bind
 * replaces every icon, folder and widget view about a second after the screens swap. When that
 * bind landed mid-run (t=0.79) the run snapped to rest (89 px jump); when it landed just after
 * the run, every widget was created and drawn again at rest ("pop in and redraw of widgets at
 * the end"). Now:
 * - a reload asked for while home waits posed is waited for (at most [RELOAD_WAIT_MAX_MS]), so
 *   its bind and the widgets' first content land in the hold, and the run starts after;
 * - a bind (or a relayout) mid-run no longer snaps: the run hands over and continues from the
 *   new views at the same progress ([continuedT]);
 * - an inner-size layout while the cover is in front (the old window size during a fold) is not
 *   an unfold ([isFoldInProgress]).
 */
object UnfoldBind {

    /** A reload this old with no bind since is not waited for any more. */
    const val RELOAD_FRESH_MS = 3000L

    /** The longest the run waits, posed, for a reload's bind once everything else is ready. */
    const val RELOAD_WAIT_MAX_MS = 700L

    /** After a bind, how long the new widgets get to apply their sized layouts before the run. */
    const val WIDGET_SETTLE_MS = 120L

    /** How long a handed-over run waits for a frame to continue on before it is dropped. */
    const val CARRY_MAX_MS = 250L

    /** How many times one run is continued from new views before a further one snaps. */
    const val MAX_CONTINUES = 4

    /** For this long after the cover came to the front, an inner-size layout is the old window. */
    const val FOLD_SETTLE_MS = 2000L

    /** A reload was asked for ([requestedAt]) after the last bind ([boundAt]) and is still fresh. */
    fun reloadPending(requestedAt: Long, boundAt: Long, now: Long): Boolean =
        requestedAt > 0L && requestedAt > boundAt && now - requestedAt in 0L..RELOAD_FRESH_MS

    /** Whether to keep waiting for a pending reload, having waited since [waitingSince] (0: not yet). */
    fun keepWaiting(pending: Boolean, waitingSince: Long, now: Long): Boolean =
        pending && (waitingSince == 0L || now - waitingSince < RELOAD_WAIT_MAX_MS)

    /** Whether the widgets of a bind at [boundAt] are still settling at [now] (0: no bind this unfold). */
    fun widgetsSettling(boundAt: Long, unfoldSeenAt: Long, now: Long): Boolean =
        boundAt > 0L && boundAt >= unfoldSeenAt && now - boundAt in 0L until WIDGET_SETTLE_MS

    /** Progress of a run continued from [startT] when its new clock reads [fraction] (0..1). */
    fun continuedT(startT: Float, fraction: Float): Float {
        val s = startT.coerceIn(0f, 1f)
        return (s + fraction.coerceIn(0f, 1f) * (1f - s)).coerceIn(0f, 1f)
    }

    /** The clock length for the rest of a run of [durationMs] continued from [startT] (≥ 1 ms). */
    fun remainingMs(durationMs: Long, startT: Float): Long =
        (durationMs * (1f - startT.coerceIn(0f, 1f))).toLong().coerceAtLeast(1L)

    /**
     * An inner-size layout while the display says the cover is in front, within [FOLD_SETTLE_MS]
     * of the cover coming to the front: the window still has the inner screen's size during the
     * fold (19:21:57 log: "unfold seen (first inner layout)" 26 ms after folding, posed on the
     * cover, then dropped and skipped). Not an unfold.
     */
    fun isFoldInProgress(physicalIsCover: Boolean?, coverSince: Long, now: Long): Boolean =
        physicalIsCover == true && coverSince > 0L && now - coverSince in 0L..FOLD_SETTLE_MS

    /** Where a bind (or reload) at [at] fell relative to this unfold, for the log. */
    fun phase(
        at: Long,
        unfoldSeenAt: Long,
        posedAt: Long,
        runStartAt: Long,
        runT: Float?,
        runEndAt: Long,
    ): String {
        val parts = ArrayList<String>()
        if (unfoldSeenAt > 0L) parts += "+${at - unfoldSeenAt} ms after unfold seen"
        parts += when {
            runT != null -> "during the run at t=${"%.2f".format(Locale.US, runT)} (${at - runStartAt} ms in)"
            runEndAt > 0L && at >= runEndAt -> "${at - runEndAt} ms after the run ended"
            posedAt > 0L && at >= posedAt -> "while posed (${at - posedAt} ms)"
            else -> "before the pose"
        }
        return parts.joinToString(", ")
    }
}
