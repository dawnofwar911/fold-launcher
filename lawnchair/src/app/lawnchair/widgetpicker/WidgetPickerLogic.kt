package app.lawnchair.widgetpicker

import java.util.Locale

/**
 * Origami: the widget picker's and the icon cache's pure rules, unit-tested in
 * `WidgetPickerLoadTest` (fold/tests).
 */

/** The icon size (px) and dpi the launcher's icon database is built for. */
data class IconParams(val dpi: Int, val sizePx: Int) {
    fun describe(): String = "${sizePx}px @${dpi}dpi"

    companion object {
        /**
         * Whether an IDP (grid / device profile) change has to wipe the icon database. Only a new
         * icon size or dpi does: the database stores bitmaps at that size, and its version is
         * keyed on it. Any other model change (columns, rows, the search bar's columns, hotseat
         * count) keeps every cached icon. Wiping it made the next load draw all ~470 icons from
         * their packages again (build 292: 14.8 s, "Database bulk icon loading failed").
         */
        @JvmStatic
        fun needsIconDbReset(before: IconParams?, now: IconParams): Boolean =
            before == null || before != now
    }
}

/** What the widget picker's list area shows. */
enum class PickerListState {
    /** The widget list arrived and has entries for this tab: the list. */
    LIST,

    /** The widget list hasn't arrived from the model yet: "Loading widgets…". */
    LOADING,

    /** The widget list arrived and has nothing for this tab: "Widgets and shortcuts aren't available". */
    EMPTY,
    ;

    companion object {
        /**
         * [widgetsBound]: the launcher has been given the widget list at least once (a list
         * from the last completed load counts). Until then an empty list means "not read yet",
         * not "none installed" (build 292, 23:16: the picker opened 7 s before the load bound
         * widgets and said none were available).
         */
        @JvmStatic
        fun of(widgetsBound: Boolean, hasEntries: Boolean): PickerListState = when {
            hasEntries -> LIST
            !widgetsBound -> LOADING
            else -> EMPTY
        }
    }
}

/**
 * Previews the picker holds back while its open animation runs, then lets go a few per frame,
 * so inflating widget previews (RemoteViews layouts on the main thread) never lands in the
 * sheet's slide-up. Single-threaded (main thread); pure, so it is unit-tested.
 */
class PreviewQueue(private val perFrame: Int = 2) {
    private val pending = ArrayDeque<Runnable>()

    /** True while the sheet is opening: new previews wait. */
    var holding = false
        private set

    var deferredTotal = 0
        private set

    val size: Int get() = pending.size

    fun hold() {
        holding = true
    }

    /** Runs [task] now, or queues it while [holding]. Returns whether it ran now. */
    fun submit(task: Runnable): Boolean {
        if (!holding) {
            task.run()
            return true
        }
        pending.addLast(task)
        deferredTotal++
        return false
    }

    /** Removes a queued task (its cell was recycled or detached). */
    fun cancel(task: Runnable) {
        pending.remove(task)
    }

    /** The open animation ended: no more holding; queued previews go out with [drainFrame]. */
    fun release() {
        holding = false
    }

    /** Runs up to [perFrame] queued previews. Returns whether some are still queued. */
    fun drainFrame(): Boolean {
        var n = 0
        while (n < perFrame && pending.isNotEmpty()) {
            pending.removeFirst().run()
            n++
        }
        return pending.isNotEmpty()
    }

    /** Drops everything queued (the sheet closed). */
    fun clear() {
        pending.clear()
        holding = false
    }
}

/**
 * The FoldWidget "picker open: first frame N ms, list ready N ms, previews N/N in N ms, janky
 * frames" line. Times are ms after the open was asked for; pure, so it is unit-tested.
 */
class PickerOpenTimeline(private val startMs: Long) {
    var firstFrameMs = -1L
        private set
    var listReadyMs = -1L
        private set
    var previewsDoneMs = -1L
        private set
    var previewsShown = 0
        private set
    var previewsTotal = 0
        private set
    var listState: PickerListState? = null
        private set

    fun onFirstFrame(nowMs: Long) {
        if (firstFrameMs < 0) firstFrameMs = (nowMs - startMs).coerceAtLeast(0)
    }

    fun onList(nowMs: Long, state: PickerListState) {
        listState = state
        if (state != PickerListState.LOADING && listReadyMs < 0) {
            listReadyMs = (nowMs - startMs).coerceAtLeast(0)
        }
    }

    fun onPreviewRequested() {
        previewsTotal++
    }

    fun onPreviewShown(nowMs: Long) {
        previewsShown++
        if (previewsShown >= previewsTotal) previewsDoneMs = (nowMs - startMs).coerceAtLeast(0)
    }

    fun line(frames: String, deferred: Int, from: String): String {
        val sb = StringBuilder("picker open: ")
        sb.append("first frame ").append(ms(firstFrameMs))
        sb.append(", list ready ").append(
            if (listReadyMs >= 0) "${listReadyMs} ms" else "not yet (${listState?.name?.lowercase(Locale.US) ?: "?"})",
        )
        sb.append(", previews ").append(previewsShown).append('/').append(previewsTotal)
        if (previewsTotal > 0) {
            sb.append(" in ").append(
                if (previewsDoneMs >= 0 && previewsShown >= previewsTotal) "${previewsDoneMs} ms" else "(still loading)",
            )
        }
        if (deferred > 0) sb.append(" (").append(deferred).append(" held until the sheet was up)")
        sb.append(", widgets from ").append(from)
        sb.append(", frames: ").append(frames)
        return sb.toString()
    }

    private fun ms(v: Long) = if (v >= 0) "$v ms" else "-"
}
