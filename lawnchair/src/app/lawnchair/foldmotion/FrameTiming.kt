package app.lawnchair.foldmotion

import java.util.Locale

/**
 * The unfold's UI-thread frame intervals (Choreographer frame times, ms apart), for its debug
 * log line. A gap of more than 1.5 vsyncs is a janky frame; how many vsyncs it spanned beyond
 * one are the missed ones. The mean interval gives the refresh rate actually used (a 120 Hz
 * panel that dropped to 60 shows ~16.7 ms). Pure, so it is unit-tested.
 */
class UnfoldFrameTiming(private val vsyncMs: Float) {
    var frames = 0
        private set
    var janky = 0
        private set
    var missedVsyncs = 0
        private set
    var worstMs = 0f
        private set
    var totalMs = 0f
        private set

    val meanMs: Float get() = if (frames == 0) 0f else totalMs / frames

    /** The refresh rate the frames really came at, from the mean interval. */
    val effectiveHz: Float get() = if (meanMs <= 0f) 0f else 1000f / meanMs

    fun addInterval(ms: Float) {
        if (ms.isNaN() || ms <= 0f || ms > 5_000f) return
        frames++
        totalMs += ms
        if (ms > worstMs) worstMs = ms
        if (vsyncMs > 0f && ms > 1.5f * vsyncMs) {
            janky++
            missedVsyncs += (kotlin.math.round(ms / vsyncMs).toInt() - 1).coerceAtLeast(1)
        }
    }

    fun summary(): String = if (frames == 0) {
        "no frames"
    } else {
        String.format(
            Locale.US,
            "%d frames over %.0f ms, mean %.1f ms (%.0f Hz used), janky %d (>%.1f ms), missed vsyncs %d, worst %.1f ms",
            frames, totalMs, meanMs, effectiveHz, janky, 1.5f * vsyncMs, missedVsyncs, worstMs,
        )
    }
}

/**
 * The unfold's rendered frames (FrameMetrics), for its debug log line: how many went over their
 * deadline (the vsync budget when the platform gives none) and the worst one with where its time
 * went. Pure, so it is unit-tested.
 */
class UnfoldRenderTiming(private val vsyncMs: Float) {
    var frames = 0
        private set
    var overDeadline = 0
        private set
    var worstTotalMs = 0f
        private set
    var worstGpuMs = 0f
        private set
    private var worstBreakdown = ""

    fun add(
        totalMs: Float,
        deadlineMs: Float,
        gpuMs: Float,
        uiMs: Float,
        syncMs: Float,
        commandMs: Float,
        swapMs: Float,
    ) {
        if (totalMs.isNaN() || totalMs < 0f) return
        frames++
        val budget = if (deadlineMs.isNaN() || deadlineMs <= 0f) vsyncMs else deadlineMs
        if (budget > 0f && totalMs > budget) overDeadline++
        if (!gpuMs.isNaN() && gpuMs > worstGpuMs) worstGpuMs = gpuMs
        if (totalMs > worstTotalMs) {
            worstTotalMs = totalMs
            worstBreakdown = String.format(
                Locale.US,
                "ui %.1f, sync %.1f, cmd %.1f, swap %.1f%s",
                uiMs, syncMs, commandMs, swapMs,
                if (gpuMs.isNaN()) "" else String.format(Locale.US, ", gpu %.1f", gpuMs),
            )
        }
    }

    fun summary(): String = if (frames == 0) {
        "no frame metrics"
    } else {
        String.format(
            Locale.US,
            "%d frames, over deadline %d, worst %.1f ms (%s), worst gpu %.1f ms",
            frames, overDeadline, worstTotalMs, worstBreakdown, worstGpuMs,
        )
    }
}
