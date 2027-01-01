package app.lawnchair.foldmotion

import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.SparseLongArray

/**
 * Widget content from the provider: keeping it, and asking for it again (see WidgetContentTest).
 *
 * 1 Jan 2027 11:19 (Alex, nightly 479, cover): the Health (Fitbit) widget went blank. The widget
 * host's startListening runs on the UiThreadHelper thread (Launcher3 keeps the binder call off the
 * main thread), and AppWidgetHost hands each pending update it gets back from the system straight
 * to the widget's view on that thread. One of them was "provider changed" (the Health app's widget
 * info changed while home was in the background): AppWidgetHostView.onUpdateProviderInfo clears
 * the view to its loading layout (no content) and re-lays it out, which Android 17 refuses off the
 * main thread (CalledFromWrongThreadException, "LauncherWidgetHolder: RuntimeException 1"). That
 * threw out of startListening, so the views update queued after it (the new content) was never
 * applied, and the host never marked itself listening. The widget stayed blank until the provider
 * happened to send again; the home check could only say "2 of 6 widgets without content".
 *
 * Now every widget update that arrives off the main thread is moved onto it, in the order it came
 * ([postIfOffMain]), a failure while applying one no longer counts as "not listening"
 * ([failedWhileApplying]), and the home check asks the system again for the content it holds for a
 * widget that has none ([RefetchLimiter]), nudging the provider when the system holds none.
 */
object WidgetContent {

    const val TAG = "FoldWidget"

    /** A widget without content is asked for it again at most this often. */
    const val REFETCH_EVERY_MS = 30_000L

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Runs nothing and returns false on the main thread (the caller goes on); elsewhere posts [r]
     * to the main thread (after every update posted before it) and returns true: the caller
     * returns without touching the view.
     */
    @JvmStatic
    fun postIfOffMain(r: Runnable): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return false
        main.post(r)
        return true
    }

    /**
     * Whether [e], thrown by AppWidgetHost.startListening, came from applying an update to a view
     * (the system call itself succeeded, so the host is listening) rather than from the system call.
     */
    @JvmStatic
    fun failedWhileApplying(e: Throwable?): Boolean {
        var t = e
        var depth = 0
        while (t != null && depth < 8) {
            if (t.javaClass.name.endsWith("CalledFromWrongThreadException")) return true
            for (f in t.stackTrace) {
                val c = f.className
                if (c.startsWith("android.view.") || c.startsWith("android.widget.") ||
                    c == "android.appwidget.AppWidgetHostView" ||
                    c.startsWith("com.android.launcher3.widget.") && c.endsWith("HostView")
                ) {
                    return true
                }
            }
            t = t.cause
            depth++
        }
        return false
    }

    /** The widget as the log names it: "id 139 com.fitbit.FitbitMobile/.Widget". */
    @JvmStatic
    fun name(appWidgetId: Int, provider: ComponentName?): String =
        "id $appWidgetId " + (provider?.flattenToShortString() ?: "(no provider)")

    /** What the system gave back when asked again for a widget's content. */
    enum class Refetch(val label: String) {
        GOT_CONTENT("content applied again"),
        SYSTEM_HAS_NONE("the system holds none for it; provider asked to update"),
        NOT_REGISTERED("view not the one the host updates; left alone"),
        TOO_SOON("asked less than 30 s ago; waits"),
        FAILED("asking failed"),
    }

    /** The "widget content:" FoldWidget line. */
    @JvmStatic
    fun line(name: String, state: String): String = "widget content: $name: $state"

    /** Lets each widget be asked again at most every [everyMs] (main thread only). */
    class RefetchLimiter(private val everyMs: Long = REFETCH_EVERY_MS) {
        private val last = SparseLongArray()

        /** Whether [appWidgetId] may be asked now ([now] uptime ms); records the ask when it may. */
        fun tryAsk(appWidgetId: Int, now: Long = SystemClock.uptimeMillis()): Boolean {
            val at = last.get(appWidgetId, Long.MIN_VALUE)
            if (at != Long.MIN_VALUE && now - at < everyMs) return false
            last.put(appWidgetId, now)
            return true
        }
    }

    /**
     * Whether a touch at ([x], [y]) in a widget resize frame of [w] x [h] px is on one of its
     * handles (the same regions AppWidgetResizeFrame.beginResizeIfPointInRegion grabs); anywhere
     * else a touch down closes the frame (1 Jan 2027: the frame was left on home after a resize).
     */
    @JvmStatic
    fun onResizeHandle(
        x: Int, y: Int, w: Int, h: Int, target: Int, topAdjust: Int, bottomAdjust: Int,
        horizontal: Boolean, vertical: Boolean,
    ): Boolean {
        if (x < 0 || y < 0 || x > w || y > h) return false
        val onSide = horizontal && (x < target || x > w - target)
        val onEnd = vertical && (y < target + topAdjust || y > h - target + bottomAdjust)
        return onSide || onEnd
    }

    /**
     * The uniform draw scale (at most 1) that lets a widget whose cells are [cellW] x [cellH] px be
     * laid out at no less than its provider's minimum [minW] x [minH] px and drawn to fit its cells
     * (1 when it already fits or a minimum is unknown). 1 Jan 2027: DIY resizing let the Health
     * widget's cells go below its minimum size, and Health draws only its loading layout there.
     */
    @JvmStatic
    fun minFitScale(cellW: Float, cellH: Float, minW: Int, minH: Int): Float {
        if (cellW <= 0f || cellH <= 0f) return 1f
        val sx = if (minW > 0 && cellW < minW) cellW / minW else 1f
        val sy = if (minH > 0 && cellH < minH) cellH / minH else 1f
        return minOf(sx, sy, 1f).coerceAtLeast(0.25f)
    }

    /** The provider's smallest size in px: its resize minimum when it resizes that way, else its minimum. */
    @JvmStatic
    fun providerMinPx(minPx: Int, minResizePx: Int, resizes: Boolean): Int =
        if (resizes && minResizePx in 1..minPx) minResizePx else minPx

    /**
     * Each size sent to a provider, raised to its minimum ([minWdp] x [minHdp] dp; 0 = unknown),
     * so it is never told a size it only draws a loading layout for.
     */
    @JvmStatic
    fun atLeastMinimum(sizes: List<android.util.SizeF>, minWdp: Float, minHdp: Float): ArrayList<android.util.SizeF> =
        sizes.mapTo(ArrayList(sizes.size)) {
            android.util.SizeF(maxOf(it.width, minWdp), maxOf(it.height, minHdp))
        }

    /** The one limiter the home check uses. */
    @JvmStatic
    val limiter = RefetchLimiter()
}
