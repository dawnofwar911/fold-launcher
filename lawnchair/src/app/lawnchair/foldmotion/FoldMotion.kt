package app.lawnchair.foldmotion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.FrameMetrics
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import app.lawnchair.LawnchairApp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.theme.blur.GlassDrawable
import app.lawnchair.theme.blur.HomeBackdrop
import app.lawnchair.util.getFolderAnimDuration
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.BubbleTextView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.Reorderable
import com.android.launcher3.ShortcutAndWidgetContainer
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.util.MultiTranslateDelegate
import com.android.launcher3.statemanager.StateManager
import com.android.launcher3.widget.LauncherAppWidgetHostView
import com.android.launcher3.widget.NavigableAppWidgetHostView
import java.lang.ref.WeakReference

/**
 * Origami "Fold animations" (Settings > Look > Motion, on by default).
 *
 * 1. Unfold animation ("Unfold animation": [UnfoldStyle]; Paper unfold by default): when the inner
 *    screen comes on after the cover, home's two halves spring flat from a valley fold with real
 *    perspective, a soft crease shadow sweeps off, a paper sheen travels outward and the icons
 *    cascade from the hinge (PaperUnfold, 750 ms, curves in [FoldMotionTimeline]). With
 *    animations removed (animator scale 0) a lighter variant plays only the sheen, no movement.
 * 2. Folders open like a sheet unfolding from its crease ([decorateFolder]); closing reverses it.
 *
 * Stability rules (Alex uses the launcher daily):
 * - Nothing here hides home. No launcher view's alpha or visibility is touched; the shading is
 *   drawn in the root view's overlay (no layout, no touches), and the only changes are transforms
 *   (rotationY, pivots, camera distance, translation, scale). At the end each one it wrote is set
 *   to the value Launcher's own state gives (rotationY 0, the item's translate-delegate sum and
 *   own scale), never a stale start value; a relayout mid-run snaps to rest; and a rest check
 *   (end and +500 ms) logs any view or property still not at rest.
 * - Any touch down or launcher state change snaps everything to rest in the same frame, so a tap
 *   never lands on a moved target; so does a bind (it can add or replace views mid-animation).
 * - It never runs while a per-screen rebuild has home hidden ([ScreenScope.isHiddenForRebuild]),
 *   nor outside the normal home state, with a folder or popup open, or when the switch is off.
 * - Everything is restored on end, on cancel, on pause, and by a hard timeout, and every entry
 *   point is wrapped so an error only skips the animation.
 */
object FoldMotion {

    private const val TAG = "FoldMotion"

    /** Holds and the home check log with the home load (FoldHome). */
    private const val HOME_TAG = "FoldHome"

    /**
     * How long after the screens swap an unfold may still be shown. On the Fold the glass blur
     * recreates the launcher on unfold, and the new Activity's first bind can take well over a
     * second, so the window covers recreate + bind + first drawn frame.
     */
    private const val UNFOLD_WINDOW_MS = 4000L

    /** If the armed frame never draws, check again after this long. */
    private const val DRAW_WAIT_MS = 400L

    /**
     * How long a new launcher Activity is given to finish its first bind (which replaces the
     * workspace pages) before the reveal goes ahead on a real drawn frame alone. A recreate can
     * reuse the bound model without a fresh bind.
     */
    private const val BIND_WAIT_MS = 1500L
    private const val RETRY_MS = 32L

    /** The longest home's frames are held for a rebind during an unfold ([onBindStarted]). */
    private const val BIND_HOLD_MAX_MS = 400L

    /** A rebind this soon after a run ended is held too (its widgets would redraw one by one). */
    private const val RECENT_RUN_MS = 2000L

    /** The second rest check, after the end's layout pass and the held glass have landed. */
    private const val REST_RECHECK_MS = 500L

    /** Restores everything even if the animator never ends (e.g. the window went away). */
    private const val HARD_TIMEOUT_MS = 1800L

    /**
     * The longest home is held in the start pose waiting for the run to start (the display coming
     * on; while it is on the pose is never held visible, see [UnfoldStart]) before it goes to rest
     * without running.
     */
    private const val POSE_HOLD_MAX_MS = 2500L

    /**
     * When home can't be posed yet on a frame about to draw on the inner screen (its first bind
     * still to come), the workspace and dock are hidden instead of drawn flat, for at most this
     * long; after that they are shown at rest.
     */
    private const val HIDE_MAX_MS = UnfoldStart.HIDE_MAX_MS

    /** A pose made again more often than this (home relaying out every frame) stops being made. */
    private const val MAX_POSES = 12

    /** The folder sheet's camera distance (dp). */
    private const val CAMERA_DISTANCE_DP = 10000f

    /** The unfold's camera distance (× density, as the concept: 9000 × density). */
    private const val UNFOLD_CAMERA_DP = 9000f

    /** System › Advanced › Slow unfold animation (5×): how much slower it plays (debug). */
    private const val SLOW_FACTOR = 5L

    /** Progress at which the seam (the halves' inner edges at the hinge) is logged. */
    private val SEAM_SAMPLES = floatArrayOf(0f, 0.15f, 0.3f, 0.5f, 0.75f, 0.95f)

    /**
     * Progress at which the held glass is re-recorded once (see [HomeBackdrop.refreshHeld]):
     * glass slices are recorded with the view's window matrix when drawn, and the hold kept the
     * start pose's slice all the way, so at the end every glass surface jumped to its true one.
     * Re-recorded mid-run (while moving) and again once the motion is within a hair of rest, the
     * end changes nothing that can be seen.
     */
    private val GLASS_REFRESH_AT = floatArrayOf(0.55f, 0.90f)

    /** How much longer than the run the glass hold may last before it lets go by itself. */
    private const val HOLD_MARGIN_MS = 1250L

    /** 5 with the debug option on (and Developer options shown), else 1. */
    private fun slowFactor(context: Context): Long = try {
        val prefs = PreferenceManager.getInstance(context)
        if (prefs.foldSlowUnfold.get() && prefs.enableDebugMenu.get()) SLOW_FACTOR else 1L
    } catch (t: Throwable) {
        1L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val trigger = UnfoldTrigger(UNFOLD_WINDOW_MS)
    private var appContext: Context? = null
    private var displayListenerRegistered = false
    private var pendingLauncher: WeakReference<Launcher>? = null
    private var running: Running? = null

    /** The launcher Activity whose bind last completed (a recreated Activity is not bound yet). */
    private var boundLauncher: WeakReference<Launcher>? = null
    private var seenLauncher: WeakReference<Launcher>? = null
    private var seenAt = 0L

    /** Ready and waiting for one real drawn frame before the reveal starts. */
    private var armed: Armed? = null

    /** When this unfold first saw the glass blur still rendering (0 = not seen; it is never waited for). */
    private var glassWaitSince = 0L

    /**
     * The still start pose as it could be seen ([UnfoldStart]): frames drawn posed with the display
     * on and home shown, the first one's time, frames posed while they couldn't be seen, frames
     * hidden while posed, and what the pose was held for. Logged once the run starts.
     */
    private var visiblePosedFrames = 0
    private var firstVisiblePosedAt = 0L
    private var unseenPosedFrames = 0
    private var hiddenPosedFrames = 0
    private val holdReasons = LinkedHashSet<String>()

    /** The hide budget ran out with no run possible: no new pose this unfold (no pose from rest). */
    private var poseSpent = false

    /** The last reason the reveal was held back (logged once per change, per unfold). */
    private var lastWait: String? = null

    private val retry: Runnable = Runnable { tryPlay() }

    /** When this unfold was first seen (uptime ms, 0 = none), and what was drawn before its pose. */
    private var unfoldSeenAt = 0L
    private var unfoldSeenBy = ""
    private var restFrames = 0
    private var restFramesLit = 0
    private var hiddenFrames = 0
    private var firstPosedAt = 0L
    private var poses = 0

    /** Launcher roots with the pre-draw gate on them ([onHomePreDraw]). */
    private val gated = java.util.WeakHashMap<View, Boolean>()

    /** Workspace and dock hidden (alpha 0) while home can't be posed yet; see [HIDE_MAX_MS]. */
    private var hide: HomeHide? = null
    private var hideSpent = false

    /**
     * Home's reloads and binds around an unfold ([UnfoldBind]): when the last reload was asked
     * for (any thread: LauncherModel.startLoader) and by whom, and when the last bind landed.
     */
    @Volatile private var reloadRequestedAt = 0L
    @Volatile private var reloadBy = ""
    private var lastBoundAt = 0L
    private var reloadWaitSince = 0L

    /** When the display last put the cover in front (0: not seen). */
    private var coverSince = 0L
    private var foldLayoutLogged = false

    /** This unfold's timeline, for placing a bind on it in the log. */
    private var runStartAt = 0L
    private var runEndAt = 0L

    /** A run handed over mid-way (a bind or relayout moved its views), continued on the next frame. */
    private var carry: Carry? = null
    private var continues = 0
    private val carryTimeout = Runnable { carry?.let { dropCarry(it, "no frame to continue on in time") } }

    /** Home's frames held through a rebind during an unfold (see [onBindStarted]). */
    private var bindHold: BindHold? = null

    /**
     * Every hold on home (frames, home hidden, widget updates), each with a time limit and let go
     * on every way out ([HomeHolds]). Build 285: no hold may outlive its reason.
     */
    private val holds = HomeHolds { SystemClock.uptimeMillis() }

    private fun ownerOf(launcher: Launcher?): Int = if (launcher == null) 0 else System.identityHashCode(launcher)

    /** Registers a hold ([HomeHolds.begin]) and lets it go by its limit even if nothing else does. */
    private fun beginHold(kind: HomeHolds.Kind, launcher: Launcher?, maxMs: Long, release: () -> Unit): Long {
        val id = holds.begin(kind, ownerOf(launcher), maxMs, release)
        handler.postDelayed({ sweepHolds() }, maxMs + 50L)
        return id
    }

    private fun sweepHolds() {
        for (r in holds.sweep()) Log.w(HOME_TAG, "hold: ${r.describe()}")
    }

    /** The home check after home is shown ([HomeWatchdog]). */
    private var homeCheckLauncher: WeakReference<Launcher>? = null
    private var homeShownAt = 0L
    private val homeCheck = Runnable { runHomeCheck() }

    /** The switch, and the system's animation setting (scale 0 / remove animations). */
    @JvmStatic
    fun isEnabled(context: Context): Boolean = try {
        ValueAnimator.areAnimatorsEnabled() &&
            PreferenceManager.getInstance(context).foldAnimations.get()
    } catch (t: Throwable) {
        false
    }

    /** The chosen unfold animation (Settings > Look > Motion > Unfold animation). */
    @JvmStatic
    fun unfoldStyle(context: Context): UnfoldStyle = try {
        UnfoldStyle.fromId(PreferenceManager.getInstance(context).foldUnfoldAnimation.get())
    } catch (t: Throwable) {
        UnfoldStyle.DEFAULT
    }

    // ---- Unfold reveal: signals from the launcher ----

    /** A touch went down on home: a running unfold snaps to rest at once. */
    @JvmStatic
    fun onTouchDown() {
        carry?.let { dropCarry(it, "touch") }
        running?.let { r ->
            // A touch while only posed: no run, home goes to rest and this unfold is over
            if (!r.started) {
                trigger.cancel()
                disarm()
            }
            runCatching { r.finish("touch") }
        }
        unhide("touch")
    }

    /** The launcher's device profile changed (Launcher.updateDeviceProfile). */
    @JvmStatic
    fun onDeviceProfile(launcher: Launcher) {
        safely("profile") {
            // A new device profile relays home out: a running reveal snaps to rest first
            carry?.let { dropCarry(it, "profile") }
            running?.let { if (it.launcher.get() === launcher) it.finish("profile") }
            init(launcher)
            gate(launcher)
            noteScreen(launcher, launcher.deviceProfile?.deviceProperties?.isTablet)
            schedule(launcher)
        }
    }

    /**
     * Home is about to be bound again (ModelCallbacks.startBinding: every page, item and widget
     * was just removed and is added back over the next frames). During an unfold (due, posed,
     * running, or just ended) nothing is drawn until the bind completes ([BindHold], at most
     * [BIND_HOLD_MAX_MS]): a half-bound home (items popping in at rest, widgets created and
     * drawn one by one) is never shown. A running unfold is handed over now, at its progress,
     * and continued from the new views once they are all there.
     */
    @JvmStatic
    fun onBindStarted(launcher: Launcher) {
        safely("bind start") {
            val now = SystemClock.uptimeMillis()
            val r = running
            val active = r != null || carry != null || trigger.isDue(now) ||
                (runEndAt > 0L && now - runEndAt < RECENT_RUN_MS)
            if (!active) return@safely
            val where = phase(now)
            if (r is PaperUnfold && r.started && r.launcher.get() === launcher) {
                handOverRun(r, "bind", BIND_HOLD_MAX_MS + UnfoldBind.CARRY_MAX_MS)
            }
            if (bindHold == null) {
                val root = launcher.rootView
                if (root != null) {
                    bindHold = BindHold(root).also {
                        it.start()
                        it.holdId = beginHold(HomeHolds.Kind.FRAMES, launcher, BIND_HOLD_MAX_MS + 100L) {
                            releaseBindHold("hold limit")
                        }
                    }
                }
            }
            Log.d(TAG, "unfold: home rebinding ($where); frames held until the bind completes (at most $BIND_HOLD_MAX_MS ms)")
        }
    }

    /** Lets home draw again after a held rebind (see [onBindStarted]); logs how long it held. */
    private fun releaseBindHold(why: String) {
        val h = bindHold ?: return
        bindHold = null
        holds.end(h.holdId, HomeHolds.Exit.DONE)
        h.release()
        Log.d(TAG, "unfold: frames held ${SystemClock.uptimeMillis() - h.since} ms for the rebind ($why): ${h.skipped} frames not drawn")
    }

    /** Keeps home from drawing (a pre-draw listener that cancels the frame) for at most [BIND_HOLD_MAX_MS]. */
    private class BindHold(val root: View) {
        val since = SystemClock.uptimeMillis()
        var holdId = 0L
        var skipped = 0
            private set
        private val listener = ViewTreeObserver.OnPreDrawListener {
            if (SystemClock.uptimeMillis() - since > BIND_HOLD_MAX_MS) {
                handler.post { if (bindHold === this) releaseBindHold("timed out, bind still running") }
                true
            } else {
                skipped++
                false
            }
        }
        private val timeout = Runnable { if (bindHold === this) releaseBindHold("timed out, bind still running") }

        fun start() {
            runCatching { root.viewTreeObserver.addOnPreDrawListener(listener) }
            handler.postDelayed(timeout, BIND_HOLD_MAX_MS + 20L)
        }

        fun release() {
            handler.removeCallbacks(timeout)
            runCatching { root.viewTreeObserver.removeOnPreDrawListener(listener) }
            runCatching { root.invalidate() }
        }
    }

    /** The launcher finished binding (a fold can rebind the workspace). */
    @JvmStatic
    fun onLauncherBound(launcher: Launcher) {
        safely("bound") {
            val now = SystemClock.uptimeMillis()
            logBind(now)
            lastBoundAt = now
            releaseBindHold("bind complete")
            // A run handed over at the bind's start continues on the next frame (all views there now)
            carry?.let {
                handler.removeCallbacks(carryTimeout)
                handler.postDelayed(carryTimeout, UnfoldBind.CARRY_MAX_MS)
            }
            boundLauncher = WeakReference(launcher)
            gate(launcher)
            // A bind recreates home's widgets: the home check looks again after it
            scheduleHomeCheck(launcher, shown = false)
            // A bind replaces the views being moved. Only posed: put back, and posed again from
            // the new views before the next frame draws (onHomePreDraw). Running: handed over and
            // continued from the new views at the same progress, never snapped to rest.
            running?.let {
                if (it.launcher.get() === launcher) {
                    if (it is PaperUnfold && it.started) handOverRun(it, "bind") else it.finish("bind")
                }
            }
            schedule(launcher)
        }
    }

    /**
     * Home is about to be loaded again from the database (LauncherModel.startLoader posting a
     * loader task; any thread). Its bind replaces every item and widget view: an unfold waits for
     * it while posed ([UnfoldBind.RELOAD_WAIT_MAX_MS]) and the log says who asked and when.
     */
    @JvmStatic
    fun onModelReload() {
        try {
            val now = SystemClock.uptimeMillis()
            val by = callers()
            reloadRequestedAt = now
            reloadBy = by
            handler.post {
                safely("reload") {
                    if (unfoldSeenAt > 0L && now - unfoldSeenAt <= UNFOLD_WINDOW_MS + 2000L) {
                        Log.d(TAG, "unfold: home reload asked for by $by (${phase(now)}); its bind replaces every item and widget")
                    }
                }
            }
        } catch (t: Throwable) {
            // logging only
        }
    }

    /** The first few frames calling into the model, outside this file and the model itself. */
    private fun callers(): String = try {
        Thread.currentThread().stackTrace.asSequence()
            .filter {
                val c = it.className
                !c.startsWith("java.") && !c.startsWith("dalvik.") && !c.startsWith("kotlin.") &&
                    !c.startsWith("app.lawnchair.foldmotion.FoldMotion") && !c.endsWith(".LauncherModel") &&
                    !c.startsWith("com.android.internal.") && !c.startsWith("android.os.")
            }
            .take(4)
            .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }
            .ifEmpty { "?" }
    } catch (t: Throwable) {
        "?"
    }

    /** Where [at] falls on this unfold's timeline (see [UnfoldBind.phase]). */
    private fun phase(at: Long): String {
        val r = running as? PaperUnfold
        val runT = if (r != null && r.started) r.progress else null
        val posedAt = if (r != null) r.posedAt else firstPosedAt
        return UnfoldBind.phase(at, unfoldSeenAt, posedAt, runStartAt, runT, runEndAt)
    }

    private fun logBind(now: Long) {
        if (unfoldSeenAt <= 0L || now - unfoldSeenAt > UNFOLD_WINDOW_MS + 2000L) return
        val asked = if (reloadRequestedAt > lastBoundAt && reloadRequestedAt > 0L) {
            "reload asked ${now - reloadRequestedAt} ms before by $reloadBy"
        } else {
            "no reload seen"
        }
        Log.d(TAG, "unfold: bind landed (${phase(now)}; $asked)")
    }

    @JvmStatic
    fun onLauncherResumed(launcher: Launcher) {
        safely("resumed") {
            init(launcher)
            gate(launcher)
            noteScreen(launcher, null)
            schedule(launcher)
        }
        safely("home check") { scheduleHomeCheck(launcher, shown = true) }
    }

    /** Leaving home stops a running reveal and puts everything back at once. */
    @JvmStatic
    fun onLauncherPaused(launcher: Launcher) {
        safely("paused") {
            releaseBindHold("paused")
            carry?.let { dropCarry(it, "paused") }
            running?.let { if (it.launcher.get().let { l -> l == null || l === launcher }) it.finish("paused") }
            armed?.let { if (it.launcher.get() === launcher) disarm() }
            unhide("paused")
            for (r in holds.endOwner(ownerOf(launcher), HomeHolds.Exit.PAUSE)) Log.d(HOME_TAG, "hold: ${r.describe()}")
            if (homeCheckLauncher?.get() === launcher) handler.removeCallbacks(homeCheck)
        }
    }

    /**
     * The launcher Activity is going away (a recreate, a settings change): everything Origami
     * holds on it is let go now (its frames, home hidden, widget updates; a run or pose on it is
     * put back), never left for a timeout or for a new Activity to inherit.
     */
    @JvmStatic
    fun onLauncherDestroyed(launcher: Launcher) {
        safely("destroyed") {
            carry?.let { if (it.launcher.get().let { l -> l == null || l === launcher }) dropCarry(it, "launcher destroyed") }
            running?.let { if (it.launcher.get().let { l -> l == null || l === launcher }) it.finish("launcher destroyed") }
            armed?.let { if (it.launcher.get().let { l -> l == null || l === launcher }) disarm() }
            if (bindHold?.root === launcher.rootView) releaseBindHold("launcher destroyed")
            unhide("launcher destroyed")
            for (r in holds.endOwner(ownerOf(launcher), HomeHolds.Exit.DESTROY)) Log.d(HOME_TAG, "hold: ${r.describe()}")
            if (homeCheckLauncher?.get().let { it == null || it === launcher }) {
                handler.removeCallbacks(homeCheck)
                homeCheckLauncher = null
            }
        }
    }

    // ---- Home check: widgets and dots there 2 s after home is shown ([HomeWatchdog]) ----

    /**
     * Checks home [HomeWatchdog.CHECK_AFTER_MS] after it was shown ([shown]: resumed now) or
     * after the last bind / run end since, at most 6 s after it was shown.
     */
    private fun scheduleHomeCheck(launcher: Launcher, shown: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (shown || homeCheckLauncher?.get() !== launcher) {
            if (!shown && homeCheckLauncher == null) return
            homeCheckLauncher = WeakReference(launcher)
            if (shown) homeShownAt = now
        }
        if (homeShownAt <= 0L) return
        val latest = homeShownAt + 3 * HomeWatchdog.CHECK_AFTER_MS
        val at = minOf(now + HomeWatchdog.CHECK_AFTER_MS, latest).coerceAtLeast(now)
        handler.removeCallbacks(homeCheck)
        handler.postAtTime(homeCheck, at)
    }

    private fun runHomeCheck() {
        safely("home check") {
            val launcher = homeCheckLauncher?.get() ?: return@safely
            homeCheckLauncher = null
            if (launcher.isDestroyed || launcher.isFinishing || !launcher.hasBeenResumed()) return@safely
            HomeCheck.run(launcher, homeShownAt, holds.active().filter { it.owner == 0 || it.owner == ownerOf(launcher) }
                .map { "${it.kind.label} ${SystemClock.uptimeMillis() - it.since} ms" }) {
                // Heal: every hold on this launcher let go, a run put back
                running?.let { r -> if (r.launcher.get().let { l -> l == null || l === launcher }) r.finish("home check") }
                carry?.let { c -> dropCarry(c, "home check") }
                releaseBindHold("home check")
                unhide("home check")
                holds.endOwner(ownerOf(launcher), HomeHolds.Exit.WATCHDOG).map { it.describe() } +
                    holds.endOwner(0, HomeHolds.Exit.WATCHDOG).map { it.describe() }
            }
        }
    }

    // ---- Home guard: home never stays hidden after a fold change ([HomeGuard]) ----

    /** The screen in front as last seen by the guard (null: not yet). */
    private var guardScreen: ScreenScope.Screen? = null
    private var guardFoldAt = 0L
    private val guardCheck = Runnable { runHomeGuard(verify = false) }
    private val guardVerify = Runnable { runHomeGuard(verify = true) }

    /** The screen in front when the launcher process started (no check for it). */
    @JvmStatic
    fun seedFoldScreen(screen: ScreenScope.Screen) {
        if (guardScreen == null) guardScreen = screen
    }

    /**
     * The display reports [screen] in front: on a change, home is looked at
     * [HomeGuard.CHECK_AFTER_MS] later and put back if anything still hides it. Main thread.
     */
    @JvmStatic
    fun onFoldChanged(screen: ScreenScope.Screen) {
        if (guardScreen == screen) return
        guardScreen = screen
        guardFoldAt = SystemClock.uptimeMillis()
        handler.removeCallbacks(guardCheck)
        handler.removeCallbacks(guardVerify)
        handler.postDelayed(guardCheck, HomeGuard.CHECK_AFTER_MS)
    }

    /** The last home guard line (for the debug report header). */
    @Volatile private var lastGuard = "no fold change seen yet"

    @JvmStatic
    fun lastGuardLine(): String = lastGuard

    private fun runHomeGuard(verify: Boolean) {
        safely("home guard") {
            val now = SystemClock.uptimeMillis()
            val launcher = pickLauncher()
            val r = running?.takeIf { run -> run.launcher.get().let { it == null || it === launcher } }
            val snapshot = HomeGuardCheck.snapshot(
                launcher = launcher,
                sinceFoldMs = now - guardFoldAt,
                screen = guardScreen?.name ?: "?",
                showingHome = launcher != null && UnfoldHome.isShowingHome(homeState(launcher)),
                runPlaying = r != null && r.started,
                posedNotPlaying = r != null && !r.started,
                homeHiddenForPose = hide != null,
                framesHeld = bindHold != null,
            )
            val verdict = HomeGuard.evaluate(snapshot)
            if (verify) {
                // After a fix: what it looks like now, logged only (never fixed again in a loop)
                val line = HomeGuard.logLine(snapshot, verdict, emptyList()) + " (check after the fix)"
                lastGuard = line
                Log.w(HOME_TAG, line)
                return@safely
            }
            verdict.defer?.let { ms ->
                handler.removeCallbacks(guardCheck)
                handler.postDelayed(guardCheck, ms)
                return@safely
            }
            if (verdict.ok) {
                lastGuard = HomeGuard.logLine(snapshot, verdict, emptyList())
                Log.d(HOME_TAG, lastGuard)
                return@safely
            }
            val fixed = HomeGuardCheck.fix(launcher, verdict.fixes) {
                val let = ArrayList<String>()
                running?.let { run ->
                    if (!run.started) {
                        trigger.cancel()
                        disarm()
                    }
                    run.finish("home guard")
                    let += "unfold put back"
                }
                carry?.let { c -> dropCarry(c, "home guard") }
                if (bindHold != null) let += "held frames"
                releaseBindHold("home guard")
                if (hide != null) let += "hidden home"
                unhide("home guard")
                // No new pose for this unfold: home stays at rest from here
                poseSpent = true
                val owner = if (launcher != null) ownerOf(launcher) else 0
                let += holds.endOwner(owner, HomeHolds.Exit.WATCHDOG).map { it.describe() }
                let += holds.endOwner(0, HomeHolds.Exit.WATCHDOG).map { it.describe() }
                let
            }
            lastGuard = HomeGuard.logLine(snapshot, verdict, fixed)
            Log.w(HOME_TAG, lastGuard)
            handler.removeCallbacks(guardVerify)
            handler.postDelayed(guardVerify, HomeGuard.VERIFY_AFTER_MS)
        }
    }

    private fun init(launcher: Launcher) {
        if (appContext == null) appContext = launcher.applicationContext
        val app = appContext ?: return
        if (displayListenerRegistered) return
        runCatching {
            val dm = app.getSystemService(DisplayManager::class.java) ?: return
            dm.registerDisplayListener(object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY) return
                    safely("display") {
                        ScreenScope.physicalScreen(app)?.let { onFoldChanged(it) }
                        noteScreen(app, null)
                        pickLauncher()?.let { schedule(it) }
                    }
                }
            }, handler)
            displayListenerRegistered = true
        }.onFailure { Log.w(TAG, "display listener failed", it) }
    }

    /** Which screen is in front now (from the display, else the profile). */
    private fun noteScreen(context: Context, profileIsTablet: Boolean?) {
        val physical = ScreenScope.physicalScreen(context)
        val screen = when {
            physical != null -> if (physical == ScreenScope.Screen.INNER) UnfoldTrigger.Screen.INNER else UnfoldTrigger.Screen.COVER
            profileIsTablet != null -> if (profileIsTablet) UnfoldTrigger.Screen.INNER else UnfoldTrigger.Screen.COVER
            else -> return
        }
        val now = SystemClock.uptimeMillis()
        if (screen == UnfoldTrigger.Screen.COVER) {
            if (trigger.last != UnfoldTrigger.Screen.COVER) {
                coverSince = now
                foldLayoutLogged = false
            }
            carry?.let { dropCarry(it, "folded") }
            running?.finish("folded")
            disarm()
            unhide("folded")
        }
        if (trigger.onScreen(screen, now)) onUnfoldSeen(now, "display")
    }

    private fun onUnfoldSeen(now: Long, by: String) {
        lastWait = null
        glassWaitSince = 0L
        unfoldSeenAt = now
        unfoldSeenBy = by
        restFrames = 0
        restFramesLit = 0
        hiddenFrames = 0
        firstPosedAt = 0L
        poses = 0
        hideSpent = false
        reloadWaitSince = 0L
        runStartAt = 0L
        runEndAt = 0L
        continues = 0
        visiblePosedFrames = 0
        firstVisiblePosedAt = 0L
        unseenPosedFrames = 0
        hiddenPosedFrames = 0
        holdReasons.clear()
        poseSpent = false
        val reload = if (UnfoldBind.reloadPending(reloadRequestedAt, lastBoundAt, now)) {
            "; home reload in flight (asked ${now - reloadRequestedAt} ms before by $reloadBy)"
        } else {
            ""
        }
        Log.d(TAG, "unfold seen ($by)$reload")
    }

    /** Puts the pre-draw gate on [launcher]'s root (once per root). */
    private fun gate(launcher: Launcher) {
        val root = launcher.rootView ?: return
        if (gated.containsKey(root)) return
        val ref = WeakReference(launcher)
        runCatching {
            root.viewTreeObserver.addOnPreDrawListener {
                ref.get()?.let { onHomePreDraw(it, root) }
                true
            }
            gated[root] = true
        }
    }

    /**
     * Runs before every frame of home draws (after layout). An unfold is never drawn flat first:
     * - The first frame laid out for the inner screen counts as the unfold being seen, even if the
     *   display or profile signal hasn't arrived yet.
     * - As soon as home is laid out for the inner screen and bound, it is put in the start pose
     *   here, before this frame draws, and the run starts on the first frame that can be seen
     *   ([decideStart]); a pose is held only while it can't be seen (display not on yet), or
     *   with home hidden for at most [HIDE_MAX_MS] (a rebind in flight).
     * - A pose that went stale (home laid out again) is put back and made again in the same frame.
     * - If home can't be posed yet (first bind to come), the workspace and dock are hidden for at
     *   most [HIDE_MAX_MS] instead of drawn at rest.
     * Each frame drawn at rest before the pose is counted for the log.
     */
    private fun onHomePreDraw(launcher: Launcher, root: View) {
        safely("predraw") {
            val r = running
            if (r != null && r.started) return@safely
            val w = root.width
            val h = root.height
            if (w <= 0 || h <= 0) return@safely
            val density = root.resources.displayMetrics.density
            val inner = minOf(w, h) / density >= 600f
            val now = SystemClock.uptimeMillis()
            // Mid-rebind: this frame isn't drawn (BindHold); nothing to pose or count yet
            if (bindHold != null) return@safely
            // A run handed over mid-way (its views were replaced or laid out again): continued
            // here, from the views as they are now, before this frame draws
            carry?.let { c ->
                if (c.launcher.get() !== launcher) return@safely
                continueCarry(c, launcher, inner, now)
                return@safely
            }
            if (inner && trigger.last == UnfoldTrigger.Screen.COVER) {
                // The window still has the inner screen's size while the phone folds: not an unfold
                val cover = ScreenScope.physicalScreen(root.context)?.let { it == ScreenScope.Screen.COVER }
                if (UnfoldBind.isFoldInProgress(cover, coverSince, now)) {
                    if (!foldLayoutLogged) {
                        foldLayoutLogged = true
                        Log.d(TAG, "unfold: inner-size layout ${now - coverSince} ms after folding, the cover in front: the old window size, not an unfold")
                    }
                    return@safely
                }
                // Laid out for the inner screen before any other signal said so
                if (trigger.onScreen(UnfoldTrigger.Screen.INNER, now)) {
                    onUnfoldSeen(now, "first inner layout")
                    schedule(launcher)
                }
            }
            if (!trigger.isDue(now)) {
                unhide("no unfold due")
                return@safely
            }
            if (!inner) return@safely
            if (r is PaperUnfold && r.launcher.get() === launcher) {
                if (!r.stale) {
                    decideStart(launcher, root, r, now)
                    return@safely
                }
                r.finish("laid out again; posed again before the next frame")
            } else if (r != null) {
                return@safely
            }
            val block = if (poses >= MAX_POSES) PoseBlock("posed $MAX_POSES times, home keeps relaying out", false) else poseBlock(launcher, now)
            if (block == null) {
                val p = PaperUnfold.pose(launcher)
                if (p != null) {
                    running = p
                    poses++
                    if (firstPosedAt == 0L) {
                        firstPosedAt = now
                        Log.d(
                            TAG,
                            "unfold posed ${now - unfoldSeenAt} ms after unfold seen (${unfoldSeenBy}), before this frame draws; " +
                                "frames drawn at rest before it: $restFrames ($restFramesLit with the display on), hidden: $hiddenFrames",
                        )
                    }
                    decideStart(launcher, root, p, now)
                    return@safely
                }
            }
            // This frame draws home unposed: hidden for a moment if a pose is coming, else at rest
            if (block?.hide == true && !hideSpent) {
                val hd = hide ?: HomeHide(launcher).also {
                    hide = it
                    it.holdId = beginHold(HomeHolds.Kind.HIDDEN, launcher, HIDE_MAX_MS + 200L) { unhide("hold limit") }
                    Log.d(TAG, "unfold: home hidden until it can be posed (${block.reason}), at most $HIDE_MAX_MS ms")
                }
                if (now - hd.since <= HIDE_MAX_MS) {
                    hd.hide()
                    hiddenFrames++
                    return@safely
                }
                hideSpent = true
                unhide("not posed within $HIDE_MAX_MS ms (${block.reason}); shown at rest")
            } else {
                unhide(block?.reason ?: "pose failed")
            }
            restFrames++
            val lit = runCatching { root.display?.state == Display.STATE_ON }.getOrDefault(false)
            if (lit) restFramesLit++
            if (restFrames == 1) Log.d(TAG, "unfold: frame drawn at rest before the pose (${block?.reason ?: "pose failed"}${if (lit) ", display on" else ""})")
        }
    }

    /**
     * A run whose views were replaced (a bind) or laid out again mid-way: handed over at its
     * progress, with its held glass and frame probe, to be continued from the views as they are
     * on the next frame ([continueCarry]).
     */
    private class Carry(
        val launcher: WeakReference<Launcher>,
        val t: Float,
        val why: String,
        val durationMs: Long,
        val backdrop: HomeBackdrop?,
        val probe: FrameProbe?,
        /** The start pose's overlap count, carried into the continued run's log. */
        val startOverlaps: String,
        val root: View,
    ) {
        val at = SystemClock.uptimeMillis()
    }

    /** Hands [r] over (see [Carry]); past [UnfoldBind.MAX_CONTINUES] it snaps to rest as before. */
    private fun handOverRun(r: PaperUnfold, why: String, waitMs: Long = UnfoldBind.CARRY_MAX_MS) {
        if (continues >= UnfoldBind.MAX_CONTINUES) {
            r.finish("$why; continued ${UnfoldBind.MAX_CONTINUES} times already")
            return
        }
        val c = r.handOver(why)
        if (c == null) {
            r.finish(why)
            return
        }
        continues++
        carry = c
        handler.removeCallbacks(carryTimeout)
        handler.postDelayed(carryTimeout, waitMs)
        runCatching { c.root.invalidate() }
    }

    /** Continues [c] from the views as they are now, before this frame draws; drops it if it can't. */
    private fun continueCarry(c: Carry, launcher: Launcher, inner: Boolean, now: Long) {
        // Mid-rebind: the new views aren't all there yet (nothing is drawn meanwhile)
        if (bindHold != null) return
        val block = when {
            !inner -> "not on the inner screen"
            launcher.isDestroyed || launcher.isFinishing -> "launcher going away"
            !launcher.isInState(LauncherState.NORMAL) -> "not on the home state"
            AbstractFloatingView.getTopOpenView(launcher) != null -> "a folder or popup is open"
            (launcher.workspace?.childCount ?: 0) <= 0 -> "workspace empty"
            else -> null
        }
        if (block != null) {
            dropCarry(c, block)
            return
        }
        val p = PaperUnfold.pose(launcher, c.t)
        if (p == null) {
            if (now - maxOf(c.at, lastBoundAt) > UnfoldBind.CARRY_MAX_MS) dropCarry(c, "couldn't pose the new views")
            return
        }
        carry = null
        handler.removeCallbacks(carryTimeout)
        running = p
        p.resume(c)
    }

    /** A handed-over run that can't continue: home stays at rest (what a snap did before). */
    private fun dropCarry(c: Carry, why: String) {
        if (carry !== c) return
        carry = null
        handler.removeCallbacks(carryTimeout)
        runCatching { c.backdrop?.releaseHold() }
        runCatching { c.probe?.stop("${c.why}, not continued") }
        runEndAt = SystemClock.uptimeMillis()
        Log.d(TAG, "unfold snapped to rest (${c.why} at t=${"%.4f".format(java.util.Locale.US, c.t)}; not continued: $why)")
    }

    /** Why home can't be posed on this frame, and whether to hide it meanwhile (null: it can). */
    private class PoseBlock(val reason: String, val hide: Boolean)

    private fun poseBlock(launcher: Launcher, now: Long): PoseBlock? {
        if (!ValueAnimator.areAnimatorsEnabled()) return PoseBlock("reduced motion", false)
        if (poseSpent) return PoseBlock("pose dropped this unfold (no run could start in time)", false)
        // Already seen at rest with the display on: a pose now would pull it in, then move
        if (restFramesLit > 0) return PoseBlock("home already seen at rest on this screen ($restFramesLit frames); not posed from rest", false)
        if (!isEnabled(launcher) || unfoldStyle(launcher) != UnfoldStyle.PAPER) return PoseBlock("off", false)
        if (launcher.isDestroyed || launcher.isFinishing) return PoseBlock("launcher going away", false)
        if (launcher.isChangingConfigurations) return PoseBlock("launcher is being recreated", true)
        if (ScreenScope.isHiddenForRebuild()) return PoseBlock("home hidden for a per-screen rebuild", false)
        if (bindPending(launcher, now)) return PoseBlock("first bind to come", true)
        if (!launcher.isInState(LauncherState.NORMAL)) return PoseBlock("not on the home state", false)
        if (AbstractFloatingView.getTopOpenView(launcher) != null) return PoseBlock("a folder or popup is open", false)
        val ws = launcher.workspace ?: return PoseBlock("no workspace", true)
        if (ws.childCount <= 0 || ws.width <= 0) return PoseBlock("workspace empty", true)
        return null
    }

    /** How [wait] (a [notReadyReason] that holds the pose) can be seen, for [UnfoldStart.decide]. */
    private fun waitKind(wait: String?): UnfoldStart.Wait = when {
        wait == null -> UnfoldStart.Wait.NONE
        wait.startsWith(WAIT_DISPLAY) || wait == WAIT_HOME -> UnfoldStart.Wait.INVISIBLE
        wait == WAIT_RELOAD || wait == WAIT_WIDGETS -> UnfoldStart.Wait.REBIND
        else -> UnfoldStart.Wait.OTHER
    }

    /**
     * Home is posed and this frame is about to draw: start the run on it if it can be seen
     * (display on, nothing to wait for), else keep the pose where it can't be seen, or hide home
     * (at most [HIDE_MAX_MS]) rather than show it still ([UnfoldStart]).
     */
    private fun decideStart(launcher: Launcher, root: View, p: PaperUnfold, now: Long) {
        if (!trigger.isDue(now)) return
        val wait = notReadyReason(launcher)
        if (wait != null && !holdsPose(wait)) {
            // No run is coming (a folder opened, another state): at rest now, not after a still frame
            p.finish("not ready: $wait")
            unhide("not ready: $wait")
            return
        }
        val displayState = runCatching { root.display?.state }.getOrNull()
        val visible = UnfoldStart.displayVisible(displayState)
        val kind = waitKind(wait)
        val hd = hide
        val action = UnfoldStart.decide(kind, visible, hd?.let { now - it.since }, hideSpent)
        when (action) {
            UnfoldStart.Action.HOLD_INVISIBLE -> {
                unseenPosedFrames++
                holdReasons += "unseen: ${wait ?: "display state $displayState"}"
                // Hidden stays hidden; a frame comes again when the display turns on (or tryPlay asks)
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, RETRY_MS)
            }
            UnfoldStart.Action.HIDE -> {
                val h = hd ?: HomeHide(launcher).also {
                    hide = it
                    it.holdId = beginHold(HomeHolds.Kind.HIDDEN, launcher, HIDE_MAX_MS + 200L) { unhide("hold limit") }
                    Log.d(TAG, "unfold: home hidden while posed ($wait), at most $HIDE_MAX_MS ms, not shown still")
                }
                h.hide()
                hiddenPosedFrames++
                holdReasons += "hidden: $wait"
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, RETRY_MS)
            }
            UnfoldStart.Action.DROP -> {
                hideSpent = true
                poseSpent = true
                p.finish("hidden $HIDE_MAX_MS ms, still not ready: $wait")
                unhide("not posed on screen: $wait")
                skip("still not ready after home was hidden $HIDE_MAX_MS ms ($wait); shown at rest, not posed from rest later")
            }
            UnfoldStart.Action.START, UnfoldStart.Action.START_OVERLAPPED -> {
                if (action == UnfoldStart.Action.START_OVERLAPPED) {
                    hideSpent = true
                    Log.d(TAG, "unfold going ahead: home hidden $HIDE_MAX_MS ms and still $wait; started with it overlapped (its bind is taken into the run)")
                    holdReasons += "overlapped: $wait"
                }
                // This frame is drawn posed and seen: the start frame, the only still one
                visiblePosedFrames++
                if (firstVisiblePosedAt == 0L) firstVisiblePosedAt = now
                startFromPose(root, p, now)
            }
        }
    }

    /** Starts [p] on the frame about to draw (see [decideStart]). */
    private fun startFromPose(root: View, p: PaperUnfold, now: Long) {
        disarm()
        if (!trigger.consume(now)) {
            p.finish("unfold window passed")
            unhide("unfold window passed")
            return
        }
        lastWait = null
        handler.removeCallbacks(retry)
        unhide("starting")
        runStartAt = now
        runEndAt = 0L
        Log.d(
            TAG,
            "unfold start: from the pose held ${now - p.posedAt} ms (first posed ${firstPosedAt - unfoldSeenAt} ms after unfold seen, " +
                "$poses poses); frames drawn at rest before it: $restFrames ($restFramesLit with the display on), hidden: $hiddenFrames",
        )
        Log.d(TAG, UnfoldStart.holdLine(firstVisiblePosedAt, visiblePosedFrames, now, unseenPosedFrames, hiddenPosedFrames, holdReasons))
        val hz = runCatching { root.display?.refreshRate }.getOrNull()
        running = p.run(onThisFrame = true, refreshHz = hz)
    }

    /** Whether [launcher] (a new Activity) still waits for its first bind (see [BIND_WAIT_MS]). */
    private fun bindPending(launcher: Launcher, now: Long): Boolean {
        if (boundLauncher?.get() === launcher) return false
        if (seenLauncher?.get() !== launcher) {
            seenLauncher = WeakReference(launcher)
            seenAt = now
        }
        return now - seenAt < BIND_WAIT_MS
    }

    private fun unhide(why: String) {
        val hd = hide ?: return
        hide = null
        holds.end(hd.holdId, HomeHolds.Exit.DONE)
        hd.restore()
        Log.d(TAG, "unfold: home shown again after ${SystemClock.uptimeMillis() - hd.since} ms ($why)")
    }

    /**
     * The workspace and dock hidden (alpha 0) for a moment, never the rest of home (wallpaper,
     * status bar, drag layer). Only a view at full alpha is touched, and only that view's alpha
     * is put back.
     */
    private class HomeHide(launcher: Launcher) {
        val since = SystemClock.uptimeMillis()
        var holdId = 0L
        private val views: List<View> = listOfNotNull(launcher.workspace, launcher.hotseat)
        private val touched = ArrayList<View>()

        fun hide() {
            for (v in views) {
                if (v in touched) continue
                if (v.alpha == 1f) {
                    v.alpha = 0f
                    touched += v
                }
            }
        }

        fun restore() {
            for (v in touched) runCatching { if (v.alpha == 0f) v.alpha = 1f }
            touched.clear()
        }
    }

    private fun schedule(launcher: Launcher) {
        if (!trigger.isDue(SystemClock.uptimeMillis())) return
        pendingLauncher = WeakReference(launcher)
        handler.removeCallbacks(retry)
        handler.post(retry)
    }

    /**
     * Plays the reveal once home is really there on the inner screen and drawing; retries until
     * then. Each reason it waits (or gives up) is logged once.
     */
    private fun tryPlay() {
        safely("play") {
            val now = SystemClock.uptimeMillis()
            if (!trigger.isDue(now)) {
                if (trigger.consume(now).not() && lastWait != null) {
                    Log.d(TAG, "unfold skipped: window passed (${UNFOLD_WINDOW_MS} ms) while waiting: $lastWait")
                    lastWait = null
                }
                disarm()
                running?.let { if (!it.started) it.finish("unfold window passed") }
                unhide("unfold window passed")
                return@safely
            }
            // Re-picked on every retry: the launcher showing home now, not a stale or stopped one
            val launcher = pickLauncher()
            if (launcher == null || launcher.isDestroyed || launcher.isFinishing) {
                waitFor("no live launcher (recreating)")
                return@safely
            }
            val reduced = !ValueAnimator.areAnimatorsEnabled()
            val switchOn = try {
                PreferenceManager.getInstance(launcher).foldAnimations.get()
            } catch (t: Throwable) {
                false
            }
            if (!switchOn) {
                skip("Fold animations switch is off")
                return@safely
            }
            if (unfoldStyle(launcher) == UnfoldStyle.OFF) {
                skip("Unfold animation is Off")
                return@safely
            }
            // Posed: the start is decided on home's own frames ([decideStart], before each draws),
            // so it lands on the first frame that can be seen; here only kept going (a frame asked
            // for while it waits, e.g. after the display turned on) or dropped
            val posedNow = (running as? PaperUnfold)?.takeIf { !it.started && !it.stale && it.launcher.get() === launcher }
            if (posedNow != null && !reduced) {
                disarm()
                val wait = notReadyReason(launcher)
                if (wait != null && !holdsPose(wait)) {
                    posedNow.finish("not ready: $wait")
                    unhide("not ready: $wait")
                    waitFor(wait)
                    return@safely
                }
                if (wait != null) {
                    waitFor(wait)
                } else {
                    handler.removeCallbacks(retry)
                    handler.postDelayed(retry, RETRY_MS)
                }
                runCatching { launcher.rootView?.invalidate() }
                return@safely
            }
            val notReady = notReadyReason(launcher)
            if (notReady != null) {
                // Held posed through the display turning on, the glass copy and the bind; a reason
                // that means no run is coming (a folder opened, another state) puts home at rest
                running?.let { if (!it.started && !holdsPose(notReady)) it.finish("not ready: $notReady") }
                // The frame that starts it must come after everything settled: arm again later
                disarm()
                waitFor(notReady)
                return@safely
            }
            // Ready: start on the frame after the next one that really draws, so the reveal is
            // never spent on frames held back (initial-bind pre-draw hold, recreate, jank).
            val a = armed
            if (a == null || a.launcher.get() !== launcher) {
                disarm()
                Log.d(TAG, "unfold ready; starts on the next drawn frame")
                armed = Armed(launcher)
                return@safely
            }
            if (!a.drawn) {
                if (now - a.since > DRAW_WAIT_MS) {
                    waitFor("no frame drawn yet")
                    disarm()
                    armed = Armed(launcher)
                } else {
                    handler.removeCallbacks(retry)
                    handler.postDelayed(retry, DRAW_WAIT_MS)
                }
                return@safely
            }
            // Drawn (no fixed settle any more: the posed path starts on the first visible frame)
            val posedEarly = (running as? PaperUnfold)?.takeIf { !it.started && !it.stale && it.launcher.get() === launcher }
            if (!reduced && posedEarly == null && restFramesLit > 0) {
                // Posing now would pull home in from rest before the motion (the "suck in")
                skip("home already seen at rest on the inner screen ($restFramesLit frames); not posed from rest")
                return@safely
            }
            disarm()
            if (!trigger.consume(now)) return@safely
            lastWait = null
            glassWaitSince = 0L
            unhide("starting")
            val posed = (running as? PaperUnfold)?.takeIf { !it.started && !it.stale && it.launcher.get() === launcher }
            if (posed == null) running?.finish("restart")
            runStartAt = now
            runEndAt = 0L
            // Reduced motion (animator scale 0 / remove animations): the sheen only, no movement
            running = when {
                reduced -> ReducedSheen.start(launcher)
                posed != null -> {
                    Log.d(
                        TAG,
                        "unfold start: from the pose held ${now - posed.posedAt} ms (first posed ${firstPosedAt - unfoldSeenAt} ms after unfold seen, " +
                            "$poses poses); frames drawn at rest before it: $restFrames ($restFramesLit with the display on), hidden: $hiddenFrames",
                    )
                    posed.run()
                }
                else -> {
                    Log.d(
                        TAG,
                        "unfold start: not posed early, posing now; frames drawn at rest before it: $restFrames " +
                            "($restFramesLit with the display on), hidden: $hiddenFrames",
                    )
                    PaperUnfold.pose(launcher)?.run()
                }
            }
        }
    }

    private fun waitFor(reason: String) {
        if (reason != lastWait) {
            Log.d(TAG, "unfold waiting: $reason")
            lastWait = reason
        }
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, RETRY_MS)
    }

    private fun skip(reason: String) {
        Log.d(TAG, "unfold skipped: $reason")
        lastWait = null
        trigger.cancel()
        disarm()
        running?.let { if (!it.started) it.finish("skipped: $reason") }
        unhide("skipped")
    }

    private fun disarm() {
        armed?.release()
        armed = null
    }

    /** Waits for one real draw of the launcher's root, then asks [tryPlay] again. */
    private class Armed(launcher: Launcher) {
        val launcher = WeakReference(launcher)
        val since = SystemClock.uptimeMillis()
        var drawn = false
            private set

        /** When the first frame after arming drew (uptime ms). */
        var drawnAt = 0L
            private set
        private val root: View? = launcher.rootView
        private val listener = ViewTreeObserver.OnDrawListener {
            if (!drawn) {
                drawn = true
                drawnAt = SystemClock.uptimeMillis()
                // Listeners can't be removed inside onDraw; the next frame starts the reveal.
                handler.post { release() }
                handler.removeCallbacks(retry)
                handler.post(retry)
            }
        }

        init {
            runCatching {
                root?.viewTreeObserver?.addOnDrawListener(listener)
                root?.invalidate()
            }
            handler.removeCallbacks(retry)
            handler.postDelayed(retry, DRAW_WAIT_MS)
        }

        fun release() {
            runCatching { root?.viewTreeObserver?.removeOnDrawListener(listener) }
        }
    }

    /** What [launcher] looks like now, for [UnfoldHome]. */
    private fun homeState(launcher: Launcher): UnfoldHome.State {
        val windowVisible = runCatching {
            val decor = launcher.window?.decorView
            decor != null && decor.isAttachedToWindow && decor.windowVisibility == View.VISIBLE
        }.getOrDefault(false)
        return UnfoldHome.State(
            started = launcher.isStarted,
            resumed = launcher.hasBeenResumed(),
            windowFocused = runCatching { launcher.hasWindowFocus() }.getOrDefault(false),
            windowVisible = windowVisible,
            destroyed = launcher.isDestroyed,
            finishing = launcher.isFinishing,
        )
    }

    /** The live launcher showing home now (see [UnfoldHome.pick]); more than one can be alive. */
    private fun pickLauncher(): Launcher? {
        val signalled = pendingLauncher?.get()
        val all = LinkedHashSet<Launcher>()
        runCatching { all.addAll(LawnchairApp.launchers) }
        (LawnchairLauncher.instance as? Launcher)?.let { all.add(it) }
        signalled?.let { all.add(it) }
        return UnfoldHome.pick(all.map { it to homeState(it) }, signalled)
    }

    /** Why the launcher can't show the reveal yet, or null when it can. */
    private fun notReadyReason(launcher: Launcher): String? {
        if (launcher.isChangingConfigurations) return "launcher is being recreated"
        if (ScreenScope.isHiddenForRebuild()) return "home hidden for a per-screen rebuild"
        if (bindPending(launcher, SystemClock.uptimeMillis())) return WAIT_BIND
        // Resumed, or started with its window focused / visible: with per-screen settings applied
        // live the launcher stays resumed across the unfold and no onResume comes
        if (!UnfoldHome.isShowingHome(homeState(launcher))) return WAIT_HOME
        if (!launcher.isInState(LauncherState.NORMAL)) return "not on the home state"
        if (AbstractFloatingView.getTopOpenView(launcher) != null) return "a folder or popup is open"
        val root = launcher.rootView ?: return "no root view"
        if (!root.isAttachedToWindow || root.width <= 0 || root.height <= 0) return "overlay not attached / root not laid out"
        val density = root.resources.displayMetrics.density
        if (minOf(root.width, root.height) / density < 600f) return "not laid out for the inner screen yet"
        val displayState = runCatching { root.display?.state }.getOrNull()
        if (!UnfoldStart.displayVisible(displayState)) return "$WAIT_DISPLAY (state $displayState)"
        val ws = launcher.workspace ?: return "no workspace"
        if (ws.childCount <= 0 || ws.width <= 0) return "workspace empty"
        // The glass blur rendering its copy for the new screen is not waited for (waiting showed
        // the still pose, build 278): the run holds the glass it has (refreshed at 55% / 90%) and
        // a copy that lands meanwhile is applied at the end
        val settling = runCatching { HomeBackdrop.current()?.isSettling == true }.getOrDefault(false)
        if (settling && glassWaitSince == 0L) {
            glassWaitSince = SystemClock.uptimeMillis()
            Log.d(TAG, "unfold: glass blur still rendering for this screen; not waited for (the run holds the glass it has, the new copy lands at the end)")
        }
        // Home being loaded again (every fold reloads it when the screens' model settings
        // differ): its bind replaces every item and widget. Waited for while posed, so it and the
        // widgets' first content land in the hold instead of mid-run or just after the end.
        val now = SystemClock.uptimeMillis()
        val pending = UnfoldBind.reloadPending(reloadRequestedAt, lastBoundAt, now)
        if (pending) {
            if (UnfoldBind.keepWaiting(true, reloadWaitSince, now)) {
                if (reloadWaitSince == 0L) reloadWaitSince = now
                return WAIT_RELOAD
            }
            if (lastWait != RELOAD_LATE) {
                Log.d(
                    TAG,
                    "unfold going ahead: home reload (asked ${now - reloadRequestedAt} ms ago by $reloadBy) still loading after " +
                        "${UnfoldBind.RELOAD_WAIT_MAX_MS} ms; its bind is taken into the run",
                )
                lastWait = RELOAD_LATE
            }
        }
        if (bindHold != null) return WAIT_RELOAD
        if (UnfoldBind.widgetsSettling(lastBoundAt, unfoldSeenAt, now)) return WAIT_WIDGETS
        return null
    }

    private const val RELOAD_LATE = "reload late"
    private const val WAIT_RELOAD = "home reload in flight (its bind replaces every item and widget)"
    private const val WAIT_WIDGETS = "widgets settling after the bind"
    private const val WAIT_BIND = "waiting for this launcher's first bind"
    private const val WAIT_DISPLAY = "inner display not fully on"
    private const val WAIT_GLASS = "glass blur still rendering for this screen"
    private const val WAIT_HOME = "launcher not showing home (not started / no window)"

    /** Waits a pose is held through (the run starts from it once they pass); any other drops it. */
    private fun holdsPose(reason: String): Boolean =
        reason == WAIT_BIND || reason.startsWith(WAIT_DISPLAY) || reason == WAIT_GLASS || reason == WAIT_HOME ||
            reason == WAIT_RELOAD || reason == WAIT_WIDGETS

    private val boundsRect = Rect()

    /**
     * What can be seen of [v] in its own coordinates, into [out] (left, top, right, bottom): an
     * app icon's icon plus its label's text width (centred, as drawn), a folder's preview plus its
     * label, else the whole view (a widget, the Glance). Falls back to the whole view.
     */
    private fun contentBounds(v: View, out: FloatArray, ws: com.android.launcher3.Workspace<*>? = null) {
        out[0] = 0f
        out[1] = 0f
        out[2] = v.width.toFloat()
        out[3] = v.height.toFloat()
        runCatching {
            when (v) {
                is FolderIcon -> {
                    v.getPreviewBounds(boundsRect)
                    if (boundsRect.width() <= 0 || boundsRect.height() <= 0) return
                    var l = boundsRect.left.toFloat()
                    var t = boundsRect.top.toFloat()
                    var r = boundsRect.right.toFloat()
                    var b = boundsRect.bottom.toFloat()
                    v.folderName?.let { name ->
                        labelSpan(name)?.let { (ll, lt, lr, lb) ->
                            l = minOf(l, name.left + ll)
                            t = minOf(t, name.top + lt)
                            r = maxOf(r, name.left + lr)
                            b = maxOf(b, name.top + lb)
                        }
                    }
                    set(out, l, t, r, b, v)
                }
                is BubbleTextView -> {
                    v.getIconBounds(boundsRect)
                    if (boundsRect.width() <= 0 || boundsRect.height() <= 0) return
                    var l = boundsRect.left.toFloat()
                    var t = boundsRect.top.toFloat()
                    var r = boundsRect.right.toFloat()
                    var b = boundsRect.bottom.toFloat()
                    labelSpan(v)?.let { (ll, lt, lr, lb) ->
                        l = minOf(l, ll)
                        t = minOf(t, lt)
                        r = maxOf(r, lr)
                        b = maxOf(b, lb)
                    }
                    set(out, l, t, r, b, v)
                }
                else -> {
                    // A widget, the Glance (its slot is empty: the Glance is drawn over it from
                    // its overlay) or any other view: what its views inside really draw
                    val src: View = if (ws != null && ws.isFoldGlanceSlot(v)) (ws.foldGlanceView ?: return) else v
                    if (src.width <= 0 || src.height <= 0) return
                    val inner = UnfoldContent.drawnBounds(contentNode(src, 0f, 0f, 0)) ?: return
                    val b = if (src === v) {
                        inner
                    } else {
                        UnfoldContent.scaled(inner, src.width.toFloat(), src.height.toFloat(), v.width.toFloat(), v.height.toFloat())
                    }
                    set(out, b[0], b[1], b[2], b[3], v)
                }
            }
        }
    }

    /** [v] as an [UnfoldContent.Node] at ([x], [y]) in its parent (its children [UnfoldContent.MAX_DEPTH] deep). */
    private fun contentNode(v: View, x: Float, y: Float, depth: Int): UnfoldContent.Node {
        val group = v as? android.view.ViewGroup
        val children = if (group != null && depth < UnfoldContent.MAX_DEPTH) {
            (0 until group.childCount).mapNotNull { i ->
                val c = group.getChildAt(i) ?: return@mapNotNull null
                contentNode(c, (c.left - group.scrollX).toFloat() + c.translationX, (c.top - group.scrollY).toFloat() + c.translationY, depth + 1)
            }
        } else {
            emptyList()
        }
        return UnfoldContent.Node(
            x, y, x + v.width, y + v.height,
            visible = v.visibility == View.VISIBLE && v.alpha > 0f,
            drawsItself = v.background != null || group == null || (group.childCount > 0 && children.isEmpty()),
            children = children,
        )
    }

    /** Within the view, never larger than it. */
    private fun set(out: FloatArray, l: Float, t: Float, r: Float, b: Float, v: View) {
        out[0] = l.coerceIn(0f, v.width.toFloat())
        out[1] = t.coerceIn(0f, v.height.toFloat())
        out[2] = r.coerceIn(out[0], v.width.toFloat())
        out[3] = b.coerceIn(out[1], v.height.toFloat())
    }

    /** A visible label's drawn text (centred in the padded width, below the icon) in [b]'s coordinates. */
    private fun labelSpan(b: BubbleTextView): FloatArray? {
        val text = b.text
        if (text.isNullOrEmpty() || b.visibility != View.VISIBLE || Color.alpha(b.currentTextColor) == 0) return null
        val inner = (b.width - b.paddingLeft - b.paddingRight).toFloat()
        if (inner <= 0f) return null
        val w = minOf(b.paint.measureText(text, 0, text.length), inner)
        val cx = b.paddingLeft + inner / 2f
        val fm = b.paint.fontMetrics
        val bottom = (b.height - b.paddingBottom).toFloat()
        val top = (bottom - (fm.descent - fm.ascent) * b.lineCount.coerceAtLeast(1)).coerceAtLeast(0f)
        return floatArrayOf(cx - w / 2f, top, cx + w / 2f, bottom)
    }

    /** A running unfold; [finish] puts every view back exactly as it found it (idempotent). */
    private abstract class Running(val launcher: WeakReference<Launcher>) {
        abstract fun finish(reason: String)

        /** False while home is only held at the start pose, waiting to run (see [PaperUnfold.pose]). */
        open val started: Boolean get() = true
    }

    /**
     * A view the unfold moves: what it was at the start, which properties the unfold writes, and
     * how it is put back. At the end every property it wrote is set to the value Launcher's own
     * state gives now ([LauncherRest]: the item's translate delegate and reorder/fit/DIY scale),
     * not to a value saved at the start, which can be stale (an animation of Launcher's still
     * running when it was taken, or a relayout since). A property it never wrote is left alone.
     */
    private class Saved(val view: View) {
        private val pivotX = view.pivotX
        private val pivotY = view.pivotY

        /** The pivot it rests with (what a moved pivot's scale shift is measured from). */
        val startPivotX: Float get() = pivotX
        val startPivotY: Float get() = pivotY
        private val camera = view.cameraDistance
        private val translationX = view.translationX
        private val translationY = view.translationY
        private val scaleX = view.scaleX
        private val scaleY = view.scaleY
        private val pivotSet = Build.VERSION.SDK_INT < Build.VERSION_CODES.P || view.isPivotSet
        private val layerType = view.layerType

        /**
         * Launcher's own translation for the item at the start: the base the cascade moves from
         * (worked out once, so a frame allocates nothing).
         */
        val baseTranslationX = LauncherRest.translationX(view, translationX)
        val baseTranslationY = LauncherRest.translationY(view, translationY)

        /** Launcher's own scale for the item at the start (a widget's fit, a DIY folder's size). */
        val baseScaleX = LauncherRest.scaleX(view, scaleX)
        val baseScaleY = LauncherRest.scaleY(view, scaleY)

        /** The pose at the start, and the rest Launcher's state gave then (for the start check). */
        val startPose: UnfoldPose = LauncherRest.pose(view, layered = false, highRate = false)
        val startRest: UnfoldPose = UnfoldPose(
            rotation = view.rotation,
            rotationX = view.rotationX,
            rotationY = 0f,
            scaleX = baseScaleX,
            scaleY = baseScaleY,
            translationX = baseTranslationX,
            translationY = baseTranslationY,
        )

        /** Properties the unfold writes on this view (only these are reset at the end). */
        var writesRotation = false
        var writesTranslation = false
        var writesScale = false
        var writesPivot = false

        /** Whether the unfold gave this view a hardware layer (taken off again in [restore]). */
        var layered = false
            private set

        /** Whether the unfold ever gave it one (a layer still on after the end is reported). */
        private var gaveLayer = false

        /**
         * Renders the view once into a GPU texture for the animation, so each frame only moves
         * that texture (rotation, translation and scale are layer properties and don't redraw
         * it). Only for a view with no layer of its own.
         */
        fun useHardwareLayer(): Boolean {
            if (layered || layerType != View.LAYER_TYPE_NONE) return false
            return runCatching {
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                layered = true
                gaveLayer = true
                true
            }.getOrDefault(false)
        }

        /** Where this view should be at rest now (rotationY 0, Launcher's scale and translation). */
        fun rest(): UnfoldPose = UnfoldPose(
            rotation = view.rotation,
            rotationX = view.rotationX,
            rotationY = if (writesRotation) 0f else view.rotationY,
            scaleX = if (writesScale) LauncherRest.scaleX(view, scaleX) else view.scaleX,
            scaleY = if (writesScale) LauncherRest.scaleY(view, scaleY) else view.scaleY,
            translationX = if (writesTranslation) LauncherRest.translationX(view, translationX) else view.translationX,
            translationY = if (writesTranslation) LauncherRest.translationY(view, translationY) else view.translationY,
        )

        fun pose(highRate: Boolean): UnfoldPose = LauncherRest.pose(view, gaveLayer, highRate)

        /** Puts the view at its true rest (idempotent). */
        fun restore() {
            if (writesRotation) runCatching { view.rotationY = 0f }
            if (writesScale) runCatching { LauncherRest.applyScale(view, scaleX, scaleY) }
            if (writesTranslation) runCatching { LauncherRest.applyTranslation(view, translationX, translationY) }
            if (writesPivot) {
                runCatching {
                    view.cameraDistance = camera
                    if (pivotSet) {
                        view.pivotX = pivotX
                        view.pivotY = pivotY
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        view.resetPivot()
                    }
                }
            }
            if (layered) {
                layered = false
                runCatching { view.setLayerType(View.LAYER_TYPE_NONE, null) }
            }
        }
    }

    /**
     * The transform Launcher's own state gives an item: its translation is the sum of its
     * [MultiTranslateDelegate] parts and its scale the reorder bounce scale times the item's own
     * fit / DIY size. Anything else (the Glance container, a sticker) keeps the value it had
     * when the run started, which Launcher doesn't own.
     */
    private object LauncherRest {
        private fun parts(d: MultiTranslateDelegate, x: Boolean): FloatArray {
            val out = FloatArray(MultiTranslateDelegate.COUNT) { Float.NaN }
            for (i in 0 until MultiTranslateDelegate.COUNT) {
                out[i] = try {
                    (if (x) d.getTranslationX(i) else d.getTranslationY(i)).value
                } catch (t: Throwable) {
                    Float.NaN // a delegate with fewer parts
                }
            }
            return out
        }

        fun translationX(v: View, fallback: Float): Float = (v as? Reorderable)?.translateDelegate
            ?.let { UnfoldRest.translationRest(parts(it, true)) } ?: fallback

        fun translationY(v: View, fallback: Float): Float = (v as? Reorderable)?.translateDelegate
            ?.let { UnfoldRest.translationRest(parts(it, false)) } ?: fallback

        private fun ownScale(v: View): Float? = when (v) {
            is FolderIcon -> v.reorderBounceScale * v.foldScale
            is NavigableAppWidgetHostView -> v.scaleToFit * v.reorderBounceScale
            is Reorderable -> v.reorderBounceScale
            else -> null
        }

        fun scaleX(v: View, fallback: Float): Float = ownScale(v) ?: fallback
        fun scaleY(v: View, fallback: Float): Float = ownScale(v) ?: fallback

        /** Re-applies the item's own scale through its setter (so its composition is kept). */
        fun applyScale(v: View, fallbackX: Float, fallbackY: Float) {
            if (v is Reorderable) {
                v.setReorderBounceScale(v.reorderBounceScale)
            } else {
                v.scaleX = fallbackX
                v.scaleY = fallbackY
            }
        }

        /** Re-applies the delegate's sum to the view (the unfold wrote the view directly). */
        fun applyTranslation(v: View, fallbackX: Float, fallbackY: Float) {
            val d = (v as? Reorderable)?.translateDelegate
            if (d != null) {
                d.getTranslationX(0).let { it.setValue(it.value) }
                d.getTranslationY(0).let { it.setValue(it.value) }
            } else {
                v.translationX = fallbackX
                v.translationY = fallbackY
            }
        }

        fun pose(v: View, layered: Boolean, highRate: Boolean) = UnfoldPose(
            rotation = v.rotation,
            rotationX = v.rotationX,
            rotationY = v.rotationY,
            scaleX = v.scaleX,
            scaleY = v.scaleY,
            translationX = v.translationX,
            translationY = v.translationY,
            hardwareLayer = layered && v.layerType == View.LAYER_TYPE_HARDWARE,
            highFrameRate = highRate,
        )

        /** "Kind[index] Class@id" for a rest-check line. */
        fun name(v: View, label: String): String {
            val id = runCatching {
                if (v.id != View.NO_ID) v.resources.getResourceEntryName(v.id) else null
            }.getOrNull() ?: Integer.toHexString(System.identityHashCode(v))
            return "$label ${v.javaClass.simpleName}@$id"
        }
    }

    /**
     * One moving piece of home: a whole page (two panels), an item on a page, the Glance or a
     * dock icon, with how it moves.
     */
    private class Piece(
        val saved: Saved,
        /** Fold sign: rotationY = sign × angle (0 = it does not fold). */
        val foldSign: Float,
        val kind: Kind,
        /** Columns from the hinge (icons), or 0..1 distance from the hinge (dock). */
        val ring: Float,
        val row: Int,
        /** +1 moves right toward the hinge, -1 left. */
        val towardHinge: Float,
        /** The view's parent's top-left in root coordinates at rest (for the seam log). */
        val parentX: Float = 0f,
        val parentY: Float = 0f,
    ) {
        /**
         * How far the unfold moved the pivot from the one the view rests with: the pivot sits on
         * the shared hinge point so home folds as one sheet, but a scale about that far pivot
         * would also move the view, so apply() takes that shift, (1 - total scale) × this, back
         * out. With the item's own scale (a fitted widget, a DIY folder) not 1 the shift is not
         * 0 even at rest, so it is taken out at rest too, and restoring the pivot at the end moves
         * nothing.
         */
        val pivotDx = saved.view.pivotX - saved.startPivotX
        val pivotDy = saved.view.pivotY - saved.startPivotY

        /**
         * A page's inner edge (its local x: the right edge of the left page, 0 on the right), held
         * where it rests while the page turns about the shared hinge point (see [holdInnerEdge]).
         */
        var innerLocalX = Float.NaN

        /** The x offset the unfold has added to a page's own translationX (taken off again at the end). */
        var edgeOffsetX = 0f

        /**
         * The cascade's pull toward the hinge at the start (px, ≥ 0), capped so the item never
         * reaches the hinge line (see [UnfoldHinge.maxPullPx]).
         */
        var pullPx = 0f

        /**
         * A folding dock icon's sideways offset away from a flat (across the hinge) middle icon
         * while the sheet is folded (px, signed; × the fold's share left), so the two don't
         * touch in the start pose (build 273: dock pairs 3 px over at t=0).
         */
        var outPx = 0f

        /** The half it belongs to (an item, a dock icon); null: not checked against the hinge (a page). */
        var side: UnfoldHinge.Side? = null

        /**
         * What can be seen of it in its own coordinates (left, top, right, bottom): an app icon's
         * icon and label, a folder's preview and label, else the whole view. An icon view fills
         * its cell, so its bounds touch its neighbours' at rest; the hinge and overlap checks use
         * what is drawn ([contentBounds]).
         */
        val content = FloatArray(4)

        /** [content] at rest in root coordinates (minX, minY, maxX, maxY), for the overlap count. */
        val restBox = FloatArray(4)

        /** How far its animated bounds went over the hinge (px) and at what progress (logged). */
        var worstOverPx = 0f
        var worstOverT = 0f

        /** Distance from the shared pivot to the view's farthest point (px), for the landing log. */
        val reach: Float = maxOf(kotlin.math.abs(saved.view.pivotX), kotlin.math.abs(saved.view.pivotX - saved.view.width))
        val reachY: Float = maxOf(kotlin.math.abs(saved.view.pivotY), kotlin.math.abs(saved.view.pivotY - saved.view.height))

        init {
            // What apply() writes, so finish() resets exactly those (pivots: see start())
            when (kind) {
                Kind.PAGE -> {
                    saved.writesRotation = true
                    saved.writesPivot = true
                }
                Kind.ICON, Kind.GLANCE -> {
                    if (foldSign != 0f) saved.writesRotation = true
                    saved.writesTranslation = true
                    saved.writesScale = true
                }
                Kind.DOCK -> {
                    if (foldSign != 0f) saved.writesRotation = true
                    saved.writesTranslation = true
                    saved.writesScale = true
                }
                Kind.STILL -> Unit
            }
        }

        val label: String get() = kind.name.lowercase()

        enum class Kind { PAGE, ICON, GLANCE, DOCK, STILL }
    }

    /**
     * A view's clipping, lifted while the unfold runs and put back at the end. The halves are
     * clipped surfaces whose inner edges sit on the hinge (each page's item container clips to its
     * padding and outline, the workspace clips each page to its bounds), so anything that moved
     * over the hinge mid-run was sliced there. [keepChildClip]: the item container keeps clipping
     * each item to the item's own bounds (as at rest), only the clip to the container goes.
     */
    private class ClipLift(private val view: android.view.ViewGroup, private val label: String, private val keepChildClip: Boolean) {
        private val children = view.clipChildren
        private val padding = view.clipToPadding
        private val outline = view.clipToOutline
        private var lifted = ""

        fun lift() {
            val what = ArrayList<String>(3)
            runCatching {
                if (!keepChildClip && children) {
                    view.clipChildren = false
                    what += "children"
                }
                if (padding) {
                    view.clipToPadding = false
                    what += "padding"
                }
                if (outline) {
                    view.clipToOutline = false
                    what += "outline"
                }
            }
            lifted = what.joinToString("+")
        }

        fun restore() {
            runCatching {
                if (view.clipChildren != children) view.clipChildren = children
                if (view.clipToPadding != padding) view.clipToPadding = padding
                if (view.clipToOutline != outline) view.clipToOutline = outline
            }
        }

        fun describe(): String? = if (lifted.isEmpty()) null else "$label ($lifted)"
    }

    /** The hinge line in root x, and what start() found and changed about it (for the hinge log). */
    private class HingeSetup(
        val hingeX: Float,
        val acrossAtRest: List<String>,
        val byCentre: List<String>,
        val capped: List<String>,
        val clips: List<ClipLift>,
    )

    /**
     * Paper unfold ([UnfoldStyle.PAPER]). Two panels: each visible CellLayout rotates about the
     * hinge (left pivot at its right edge, right pivot at its left edge). One wide page: each item
     * on it gets its own rotation with its pivot on the shared hinge line and page centre, so the
     * page projects as one sheet folding about the hinge; an item across the hinge stays flat.
     * Nothing is ever sliced at the hinge ([UnfoldHinge]): each item belongs wholly to one half,
     * its cascade pull toward the hinge is capped so it never reaches the line, the halves'
     * clips (workspace → page, item container padding/outline) are lifted while it runs, and every
     * frame checks each item's animated bounds against the hinge ("unfold hinge: ..." log line).
     * The fold sign is worked out with the same camera maths the RenderNode uses, so the outer
     * edges always come toward the viewer (a valley fold) whatever the platform's sign.
     *
     * Smoothness (120 Hz on the Fold's inner screen):
     * - Every moving item (icon, folder, widget, Glance, dock icon) is drawn once into its own
     *   hardware layer for the animation (750 ms), so a frame is only textures being moved:
     *   nothing is redrawn, widgets don't re-render, glass paths and their blur masks aren't
     *   re-rasterised. Layers come off in [finish]. One wide page can't be split into two
     *   rotating views without hiding the page itself, so its items fold one by one about the
     *   shared hinge, each as a layer, which costs the same as two halves.
     * - The layers are built on the start frame (the pose, t=0), the first one that can be seen;
     *   the clock is anchored to it so the next frame moves by one frame's worth ([UnfoldStart]).
     * - Glass ([HomeBackdrop]) is held while it runs: no redraw of the glass surfaces that move,
     *   a live-wallpaper stream paused, and a new blurred copy that finishes meanwhile is applied
     *   after the last frame. A copy still rendering for the new screen is not waited for
     *   (that wait showed the still pose, build 278): the run starts with the glass it has.
     * - A view with compositor blur regions inside keeps no layer (the regions follow the view's
     *   own position, which a layer would hide from them).
     * - It asks for the high refresh rate (Android 15+) while it runs, and logs its frame timing.
     */
    private class PaperUnfold(
        launcher: WeakReference<Launcher>,
        private val root: View,
        private val pieces: List<Piece>,
        private val density: Float,
        private val drawable: UnfoldShadeDrawable,
        private val stateManager: StateManager<LauncherState, Launcher>?,
        /**
         * Home's frame: root, drag layer, workspace, hotseat, the pages and their item containers
         * (watched for a relayout mid-run, laid out again at the end, and rest-checked).
         */
        private val structure: List<Pair<View, String>>,
        /** The run's length: [FoldMotionTimeline.UNFOLD_DURATION_MS], × 5 with the slow debug option. */
        private val durationMs: Long,
        /** The camera's focal distance as the RenderNode sees it (px). */
        private val focal: Float,
        /** Measures the halves' inner edges at the hinge at a few frames (null: nothing to pair). */
        private val seam: SeamProbe?,
        /** The hinge line, what sat across it, which pulls were capped, which clips were lifted. */
        private val hinge: HingeSetup,
        /** Each half's spread (pull range, hinge shift, share kept), for the overlap log. */
        private val spreadSummary: String,
        /** Two panels / one page, pieces, layers, dock: the frame log's label (glass added at [run]). */
        private val baseLabel: String,
    ) : Running(launcher) {
        private var animator: ValueAnimator? = null
        private var done = false
        private var layoutSnapPosted = false
        private var backdrop: HomeBackdrop? = null
        private var probe: FrameProbe? = null

        /** The clock was started ([run]); before that home is only held at the start pose. */
        private var clockStarted = false
        override val started: Boolean get() = clockStarted

        /** When the start pose was applied (uptime ms). */
        val posedAt = SystemClock.uptimeMillis()

        /** The progress drawn last (0 while posed; the continued run's start when continued). */
        val progress: Float get() = lastT

        /** Where its clock starts (0, or the progress a run handed over at, see [resume]). */
        private var startT = 0f

        /** Handed over to a continuation: [finish] puts the views back but reports no run. */
        private var handedOver = false

        /** The start pose's overlaps of the run this continues (its own pose is mid-way). */
        private var carriedStartOverlaps: String? = null

        /** Widgets whose provider updates are held while it runs (applied at the end). */
        private val heldWidgets = ArrayList<LauncherAppWidgetHostView>()

        /** The [HomeHolds] entry for [heldWidgets] (0: none). */
        private var widgetHoldId = 0L

        /**
         * Posed but not started, and home was laid out again since (a bind, the Glance landing,
         * the inner screen's final size): the pose is put back and made again from the new layout
         * before the next frame draws ([onHomePreDraw]), never drawn at rest in between.
         */
        var stale = false
            private set

        /**
         * A layout pass that moves or resizes home's frame or a moving item mid-run (inner-screen
         * relayout, a bind or the Glance landing) would leave the start-of-run pivots and bases
         * wrong: everything snaps to its rest at once instead. While only posed it is marked
         * [stale] and posed again from the new layout in the same frame.
         */
        private val layoutListener = View.OnLayoutChangeListener { v, l, t, r, b, ol, ot, or_, ob ->
            if (!done && UnfoldRest.boundsChanged(l, t, r, b, ol, ot, or_, ob)) {
                if (!started) {
                    if (!stale) Log.d(TAG, "unfold pose stale (layout: ${LauncherRest.name(v, "relaid out")} ${or_ - ol}x${ob - ot} -> ${r - l}x${b - t})")
                    stale = true
                } else if (!layoutSnapPosted) {
                    layoutSnapPosted = true
                    val why = "layout: ${LauncherRest.name(v, "relaid out")} ${or_ - ol}x${ob - ot}@$ol,$ot -> ${r - l}x${b - t}@$l,$t"
                    // Continued from the new layout at the same progress (a snap only past
                    // UnfoldBind.MAX_CONTINUES or if it can't be posed again)
                    handler.post { if (!done && running === this) handOverRun(this, why) else finish(why) }
                }
            }
        }
        private val watched = ArrayList<View>()
        /** Views asked for the high refresh rate while it runs, with what they asked before. */
        private val rateViews = ArrayList<View>()
        private var savedRates = FloatArray(0)
        private val hardTimeout = Runnable { finish("timeout") }
        private val poseTimeout = Runnable {
            if (!started) {
                // Not posed again this unfold: build 332 (07:15) posed, dropped after 2.5 s and
                // posed again for another 1.5 s while home wasn't showing; home stays at rest now
                poseSpent = true
                finish("held posed too long ($POSE_HOLD_MAX_MS ms)")
            }
        }
        private val startFrame = Runnable { startClock() }
        private val stateListener = object : StateManager.StateListener<LauncherState> {
            override fun onStateTransitionStart(toState: LauncherState) {
                handler.post { finish("state") }
            }
        }

        fun apply(t: Float) {
            val angle = FoldMotionTimeline.foldAngle(t)
            for (i in pieces.indices) {
                val p = pieces[i]
                val v = p.saved.view
                when (p.kind) {
                    Piece.Kind.PAGE -> {
                        v.rotationY = p.foldSign * angle
                        holdInnerEdge(p)
                    }
                    Piece.Kind.ICON -> {
                        val c = FoldMotionTimeline.iconCascade(t, p.ring, p.row)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = UnfoldSpread.startScaleAt(c, FoldMotionTimeline.ICON_START_SCALE)
                        val sx = s * p.saved.baseScaleX
                        val sy = s * p.saved.baseScaleY
                        v.translationX = p.saved.baseTranslationX + p.towardHinge * p.pullPx * c -
                            (1f - sx) * p.pivotDx
                        v.translationY = p.saved.baseTranslationY - (1f - sy) * p.pivotDy
                        v.scaleX = sx
                        v.scaleY = sy
                    }
                    Piece.Kind.GLANCE -> {
                        val g = FoldMotionTimeline.glance(t)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = UnfoldSpread.startScaleAt(g, FoldMotionTimeline.GLANCE_START_SCALE)
                        val sx = s * p.saved.baseScaleX
                        val sy = s * p.saved.baseScaleY
                        v.translationX = p.saved.baseTranslationX + p.towardHinge * p.pullPx * g -
                            (1f - sx) * p.pivotDx
                        v.translationY = p.saved.baseTranslationY - (1f - sy) * p.pivotDy
                        v.scaleX = sx
                        v.scaleY = sy
                    }
                    Piece.Kind.DOCK -> {
                        val d = FoldMotionTimeline.dock(t, p.ring)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = FoldMotionTimeline.scaleFor(d, FoldMotionTimeline.DOCK_START_SCALE)
                        val sx = s * p.saved.baseScaleX
                        val sy = s * p.saved.baseScaleY
                        // Only a folding dock icon moved its pivot; a flat one keeps Launcher's translationX
                        if (p.pivotDx != 0f) {
                            v.translationX = p.saved.baseTranslationX - (1f - sx) * p.pivotDx +
                                p.outPx * (angle / FoldMotionTimeline.FOLD_START_DEG).coerceIn(0f, 1f)
                        }
                        v.translationY = p.saved.baseTranslationY + FoldMotionTimeline.DOCK_DROP_DP * density * d - (1f - sy) * p.pivotDy
                        v.scaleX = sx
                        v.scaleY = sy
                    }
                    Piece.Kind.STILL -> Unit
                }
            }
            if (t < 1f) runCatching { checkHinge(t) }
            // Only the overlay redraws (a few gradient rects); the views above only move.
            drawable.progress = t
            drawable.invalidateSelf()
            if (t < 1f) {
                lastT = t
                while (glassRefreshes < GLASS_REFRESH_AT.size && t >= GLASS_REFRESH_AT[glassRefreshes]) {
                    glassRefreshes++
                    runCatching { backdrop?.refreshHeld() }
                }
                if (seamNext < SEAM_SAMPLES.size && t >= SEAM_SAMPLES[seamNext]) {
                    while (seamNext < SEAM_SAMPLES.size && t >= SEAM_SAMPLES[seamNext]) seamNext++
                    runCatching { seam?.sample(t, angle, (t * durationMs).toLong()) }
                }
            }
        }

        private val edgePts = FloatArray(2)
        private val cornerPts = FloatArray(8)

        /**
         * Every item's animated bounds this frame, in root coordinates (its own matrix and every
         * parent's up to the root, so the page's turn and the workspace scroll are in), against the
         * hinge line: anything over it from its own half is kept for the hinge log. Four corners
         * through a few matrices per item, no allocation.
         */
        private fun checkHinge(t: Float) {
            for (i in pieces.indices) {
                val p = pieces[i]
                val side = p.side
                if (side == null) {
                    frameBoxes[i * 4] = Float.NaN
                    continue
                }
                val v = p.saved.view
                val c = p.content
                val pts = cornerPts
                pts[0] = c[0]
                pts[1] = c[1]
                pts[2] = c[2]
                pts[3] = c[1]
                pts[4] = c[0]
                pts[5] = c[3]
                pts[6] = c[2]
                pts[7] = c[3]
                if (!mapToRoot(v, pts)) {
                    frameBoxes[i * 4] = Float.NaN
                    continue
                }
                val minX = minOf(minOf(pts[0], pts[2]), minOf(pts[4], pts[6]))
                val maxX = maxOf(maxOf(pts[0], pts[2]), maxOf(pts[4], pts[6]))
                frameBoxes[i * 4] = minX
                frameBoxes[i * 4 + 1] = minOf(minOf(pts[1], pts[3]), minOf(pts[5], pts[7]))
                frameBoxes[i * 4 + 2] = maxX
                frameBoxes[i * 4 + 3] = maxOf(maxOf(pts[1], pts[3]), maxOf(pts[5], pts[7]))
                if (side == UnfoldHinge.Side.ACROSS) continue
                val over = UnfoldHinge.overHingePx(side, minX, maxX, hinge.hingeX)
                if (over > p.worstOverPx) {
                    p.worstOverPx = over
                    p.worstOverT = t
                }
            }
            // Pairs of items whose drawn bounds overlap now but don't at rest
            val n = UnfoldSpread.overlaps(frameBoxes, restBoxes, pieces.size)
            if (t == 0f && !posedCounted) {
                posedCounted = true
                overlapAtStart = n
                if (n > 0) overlapAtStartNames = overlapNames()
            }
            if (n > worstOverlaps) {
                worstOverlaps = n
                worstOverlapT = t
                worstOverlapNames = overlapNames()
            }
        }

        /** The item boxes this frame and at rest (root px, 4 per piece; NaN: not checked). */
        private val frameBoxes = FloatArray(pieces.size * 4)
        private val restBoxes = FloatArray(pieces.size * 4).also { out ->
            for (i in pieces.indices) {
                val p = pieces[i]
                if (p.side == null) {
                    out[i * 4] = Float.NaN
                } else {
                    System.arraycopy(p.restBox, 0, out, i * 4, 4)
                }
            }
        }
        private var posedCounted = false
        private var overlapAtStart = 0
        private var overlapAtStartNames = ""
        private var worstOverlaps = 0
        private var worstOverlapT = 0f
        private var worstOverlapNames = ""

        /** The first few overlapping pairs this frame, by name (for the log; only when there are some). */
        private fun overlapNames(): String {
            val out = ArrayList<String>()
            for (a in pieces.indices) {
                for (b in a + 1 until pieces.size) {
                    if (out.size >= 6) return out.joinToString(", ")
                    val o = UnfoldSpread.overlapPx(frameBoxes, a, b)
                    if (o > 0.5f && UnfoldSpread.overlapPx(restBoxes, a, b) <= 0.5f) {
                        out += "${pieces[a].label}[$a]/${pieces[b].label}[$b] ${"%.1f".format(java.util.Locale.US, o)} px"
                    }
                }
            }
            return out.joinToString(", ")
        }

        /**
         * Folding dock icons that touch the flat middle one in the start pose are moved out by the
         * overlap + 1 dp (while folded, see [Piece.outPx]) and the start is measured again; a line
         * for the pose log (null: nothing to move).
         */
        fun clearDockStart(): String? {
            if (lastT != 0f || !posedCounted || overlapAtStart == 0) return null
            val gap = density
            var moved = 0
            var most = 0f
            for (a in pieces.indices) {
                val pa = pieces[a]
                if (pa.kind != Piece.Kind.DOCK || pa.foldSign == 0f || pa.pivotDx == 0f) continue
                val dir = when (pa.side) {
                    UnfoldHinge.Side.LEFT -> -1f
                    UnfoldHinge.Side.RIGHT -> 1f
                    else -> continue
                }
                var need = 0f
                for (b in pieces.indices) {
                    val pb = pieces[b]
                    if (b == a || pb.kind != Piece.Kind.DOCK || pb.side != UnfoldHinge.Side.ACROSS) continue
                    val o = UnfoldSpread.overlapPx(frameBoxes, a, b)
                    if (o > 0.5f && UnfoldSpread.overlapPx(restBoxes, a, b) <= 0.5f) need = maxOf(need, o + gap)
                }
                if (need > 0f) {
                    pa.outPx += dir * need
                    moved++
                    most = maxOf(most, need)
                }
            }
            if (moved == 0) return null
            posedCounted = false
            worstOverlaps = 0
            worstOverlapT = 0f
            worstOverlapNames = ""
            apply(0f)
            return "dock: $moved icons moved out by up to ${"%.1f".format(java.util.Locale.US, most)} px from the flat middle icon while folded"
        }

        /** Pairs overlapping in the start pose (for the pose log), with names when there are any. */
        fun overlapsAtStart(): String =
            if (!posedCounted) "not measured" else if (overlapAtStart == 0) "none" else "$overlapAtStart pairs ($overlapAtStartNames)"

        /** "unfold overlap: ..." for the end of the run. */
        private fun overlapLine(): String =
            "unfold overlap: at t=0 " +
                (carriedStartOverlaps?.let { "$it (before the hand-over)" } ?: (if (posedCounted) "$overlapAtStart pairs" else "not measured")) +
                (if (carriedStartOverlaps == null && overlapAtStart > 0) " ($overlapAtStartNames)" else "") +
                "; during the run worst $worstOverlaps pairs" +
                (if (worstOverlaps > 0) " at t=${"%.2f".format(java.util.Locale.US, worstOverlapT)} ($worstOverlapNames)" else "") +
                "; spread: ${spreadSummary.ifEmpty { "no items pulled" }}"

        /** Maps [pts] from [v]'s own coordinates to [root]'s (false: not under the root). */
        private fun mapToRoot(v: View, pts: FloatArray): Boolean {
            var cur: View = v
            var guard = 0
            while (cur !== root) {
                if (++guard > 32) return false
                val m = cur.matrix
                if (!m.isIdentity) m.mapPoints(pts)
                val parent = cur.parent as? View ?: return false
                val dx = (cur.left - parent.scrollX).toFloat()
                val dy = (cur.top - parent.scrollY).toFloat()
                var k = 0
                while (k < pts.size) {
                    pts[k] += dx
                    pts[k + 1] += dy
                    k += 2
                }
                cur = parent
            }
            return true
        }

        /**
         * Keeps a page's inner edge exactly where it rests while it turns. Both pages turn about
         * one point on the hinge line with one camera (so they project as one sheet), but their
         * inner edges sit a few px either side of the hinge, and turning moves a point that far
         * from the pivot (foreshortening and perspective) a little toward the hinge: the seam
         * would close by a few px at the start. The page's own RenderNode matrix says by how much
         * this frame, and an x offset on top of the page's own translation takes it back out
         * (translation is applied after the 3D turn, so this is exact). At flat it is 0.
         */
        private fun holdInnerEdge(p: Piece) {
            val x = p.innerLocalX
            if (x.isNaN()) return
            val v = p.saved.view
            val own = v.translationX - p.edgeOffsetX
            if (p.edgeOffsetX != 0f) v.translationX = own
            edgePts[0] = x
            edgePts[1] = v.height / 2f
            v.matrix.mapPoints(edgePts)
            val drift = edgePts[0] - (x + own)
            val offset = if (kotlin.math.abs(drift) < 0.01f) 0f else -drift
            p.edgeOffsetX = offset
            if (offset != 0f) v.translationX = own + offset
        }

        private fun hingeLine(): String {
            val crossed = ArrayList<String>()
            for (i in pieces.indices) {
                val p = pieces[i]
                if (p.worstOverPx > UnfoldHinge.CROSS_TOLERANCE_PX) {
                    crossed += "${LauncherRest.name(p.saved.view, "${p.label}[$i]")} ${p.side?.name?.lowercase()} " +
                        "over ${"%.1f".format(java.util.Locale.US, p.worstOverPx)} px at t=${"%.2f".format(java.util.Locale.US, p.worstOverT)}"
                }
            }
            return UnfoldHinge.summary(pieces.size, hinge.acrossAtRest, hinge.byCentre, hinge.capped, hinge.clips.mapNotNull { it.describe() }, crossed) +
                " (hinge x ${"%.1f".format(java.util.Locale.US, hinge.hingeX)})"
        }

        /** The last progress drawn before the end (the frame the end's reset follows). */
        private var lastT = 0f
        private var glassRefreshes = 0
        private var seamNext = 0

        /**
         * How far the last frame before the end was from rest, worked out from the curves for
         * every piece (fold of its farthest point, its pull and its scale gap), and logged with
         * the bounds: under [UnfoldSeam.LANDING_MAX_PX] px and [UnfoldSeam.LANDING_MAX_DEG]°
         * the end's reset can't be seen.
         */
        private fun landingLine(reason: String): String {
            val t = lastT
            val angle = FoldMotionTimeline.foldAngle(t)
            var worstPx = 0f
            var worstLabel = "-"
            for (i in pieces.indices) {
                val p = pieces[i]
                val v = p.saved.view
                val size = maxOf(v.width, v.height).toFloat()
                val folds = p.foldSign != 0f
                val px = when (p.kind) {
                    Piece.Kind.PAGE -> UnfoldSeam.foldOffsetPx(p.reach, p.reachY, angle, focal)
                    Piece.Kind.ICON -> UnfoldSeam.itemOffsetPx(
                        if (folds) angle else 0f, p.reach, p.reachY, focal,
                        FoldMotionTimeline.iconCascade(t, p.ring, p.row), p.pullPx,
                        FoldMotionTimeline.ICON_START_SCALE, size,
                    )
                    Piece.Kind.GLANCE -> UnfoldSeam.itemOffsetPx(
                        if (folds) angle else 0f, p.reach, p.reachY, focal,
                        FoldMotionTimeline.glance(t), p.pullPx,
                        FoldMotionTimeline.GLANCE_START_SCALE, size,
                    )
                    Piece.Kind.DOCK -> UnfoldSeam.itemOffsetPx(
                        if (folds) angle else 0f, p.reach, p.reachY, focal,
                        FoldMotionTimeline.dock(t, p.ring), FoldMotionTimeline.DOCK_DROP_DP * density,
                        FoldMotionTimeline.DOCK_START_SCALE, size,
                    )
                    Piece.Kind.STILL -> 0f
                }
                if (px > worstPx) {
                    worstPx = px
                    worstLabel = "${p.label}[$i]"
                }
            }
            val ok = UnfoldSeam.landsClean(worstPx, angle)
            return "unfold landing ($reason): last frame t=${"%.4f".format(java.util.Locale.US, t)} " +
                "(${(t * durationMs).toLong()} of $durationMs ms): max ${"%.3f".format(java.util.Locale.US, worstPx)} px ($worstLabel), " +
                "${"%.4f".format(java.util.Locale.US, angle)}° from rest; " +
                (if (ok) "ok" else "OVER") + " (< ${UnfoldSeam.LANDING_MAX_PX} px / ${UnfoldSeam.LANDING_MAX_DEG}°)"
        }

        override fun finish(reason: String) {
            if (done) return
            try {
                finishRun(reason)
            } catch (t: Throwable) {
                // Whatever failed, nothing it holds outlives the run: widgets, glass, overlay
                Log.e(TAG, "unfold finish failed ($reason); its holds let go", t)
                done = true
                runCatching { releaseWidgets() }
                runCatching { backdrop?.releaseHold() }
                runCatching { root.overlay.remove(drawable) }
                runCatching { for (c in hinge.clips) c.restore() }
                if (running === this) running = null
            }
        }

        private fun finishRun(reason: String) {
            if (done) return
            done = true
            handler.removeCallbacks(hardTimeout)
            handler.removeCallbacks(poseTimeout)
            runCatching { root.removeCallbacks(startFrame) }
            animator?.let {
                it.removeAllListeners()
                it.removeAllUpdateListeners()
                runCatching { it.cancel() }
            }
            for (v in watched) runCatching { v.removeOnLayoutChangeListener(layoutListener) }
            watched.clear()
            // A page's inner-edge offset comes off its own translation (never a start copy)
            for (p in pieces) {
                if (p.edgeOffsetX != 0f) {
                    runCatching { p.saved.view.translationX -= p.edgeOffsetX }
                    p.edgeOffsetX = 0f
                }
            }
            // Every property it wrote goes to Launcher's own rest value now, not a start value
            // (one view failing never leaves the rest moved or the widgets held)
            for (p in pieces) runCatching { p.saved.restore() }.onFailure { Log.w(TAG, "unfold: a view's rest failed", it) }
            // The halves' clips go back on (lifted so nothing could be sliced at the hinge)
            for (c in hinge.clips) runCatching { c.restore() }
            runCatching { root.overlay.remove(drawable) }
            runCatching { stateManager?.removeStateListener(stateListener) }
            val rated = rateViews.zip(savedRates.asList())
            restoreFrameRate()
            // One layout pass of home's item containers, so anything Launcher sets at layout time
            // (the dock's bubble adjustment, widget centring) is applied over the final pose
            for ((v, _) in structure) {
                if (v is ShortcutAndWidgetContainer) runCatching { v.requestLayout() }
            }
            // After the views are back at rest, so held glass redraws land on the final layout
            runCatching { backdrop?.releaseHold() }
            runCatching { probe?.stop(reason) }
            val widgetLine = releaseWidgets()
            if (running === this) running = null
            if (handedOver) {
                Log.d(TAG, "unfold handed over at t=${"%.4f".format(java.util.Locale.US, lastT)} (${(lastT * durationMs).toLong()} of $durationMs ms) ($reason): continued from the views as they are on the next frame")
                return
            }
            if (started) runEndAt = SystemClock.uptimeMillis()
            if (!started) {
                // Only posed: nothing ran, so there is no run to report
                Log.d(TAG, "unfold pose dropped after ${SystemClock.uptimeMillis() - posedAt} ms ($reason)")
                return
            }
            if (reason != "end") Log.d(TAG, "unfold snapped to rest ($reason)")
            runCatching { Log.d(TAG, overlapLine()) }
            runCatching { seam?.log() }
            runCatching { Log.d(TAG, hingeLine()) }
            runCatching { Log.d(TAG, landingLine(reason)) }
            if (widgetLine != null) Log.d(TAG, widgetLine)
            // Proof for the next log: anything not at rest now, and again once layout and the
            // held glass have landed (something of Launcher's moving it after the end shows there)
            logRestCheck("end", rated)
            handler.postDelayed({ logRestCheck("+500 ms", rated) }, REST_RECHECK_MS)
        }

        private fun logRestCheck(stage: String, rated: List<Pair<View, Float>>) {
            try {
                Log.d(TAG, restCheck(stage, rated))
            } catch (t: Throwable) {
                Log.w(TAG, "unfold rest check ($stage) failed", t)
            }
        }

        /** Every moving item against its rest, home's frame against identity (see [UnfoldRest]). */
        private fun restCheck(stage: String, rated: List<Pair<View, Float>>): String {
            val off = ArrayList<String>()
            var checked = 0
            val high = HashSet<View>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                for ((v, before) in rated) {
                    val now = runCatching { v.requestedFrameRate }.getOrDefault(before)
                    if (now == View.REQUESTED_FRAME_RATE_CATEGORY_HIGH && before != now) high += v
                }
            }
            for (i in pieces.indices) {
                val p = pieces[i]
                val v = p.saved.view
                checked++
                off += UnfoldRest.deviations(LauncherRest.name(v, "${p.label}[$i]"), p.saved.pose(v in high), p.saved.rest())
            }
            for ((v, label) in structure) {
                checked++
                val rest = UnfoldPose(rotation = v.rotation)
                off += UnfoldRest.deviations(LauncherRest.name(v, label), LauncherRest.pose(v, false, v in high), rest)
            }
            // Developer options › Rest check toast: the settled result (+500 ms), on screen
            if (stage != "end") {
                val ctx = (pieces.firstOrNull()?.saved?.view ?: structure.firstOrNull()?.first)?.context
                if (ctx != null) app.lawnchair.debug.OrigamiDevTools.restCheck(ctx, checked, off.size)
            }
            return UnfoldRest.summary(stage, checked, off)
        }

        /**
         * Android 15+ picks the refresh rate each frame from the views that drew or moved in it,
         * and on the Fold8 it fell from high to normal (60 Hz) 60 ms into the run. Every view that
         * moves, its containers and the root (which redraws the shading every frame) ask for the
         * high category until [finish].
         */
        private fun requestHighFrameRate(extra: List<View?>) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
            val views = LinkedHashSet<View>()
            views += root
            extra.forEach { if (it != null) views += it }
            pieces.forEach { views += it.saved.view }
            val saved = FloatArray(views.size)
            var n = 0
            for (v in views) {
                try {
                    val before = v.requestedFrameRate
                    v.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                    saved[n++] = before
                    rateViews += v
                } catch (t: Throwable) {
                    // left as it was
                }
            }
            savedRates = saved
        }

        private fun restoreFrameRate() {
            if (rateViews.isEmpty()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                for (i in rateViews.indices) runCatching { rateViews[i].requestedFrameRate = savedRates[i] }
            }
            rateViews.clear()
        }

        /**
         * Puts home in the start pose (folded, items pulled in, shading on) and holds it there:
         * nothing moves until [run]. Called before the first frame on the inner screen draws, so
         * home is never seen flat first.
         */
        fun pose(containers: List<View?>, fromT: Float = 0f) {
            runCatching { stateManager?.addStateListener(stateListener) }
            val watch = LinkedHashSet<View>()
            structure.forEach { watch += it.first }
            pieces.forEach { watch += it.saved.view }
            for (v in watch) {
                runCatching {
                    v.addOnLayoutChangeListener(layoutListener)
                    watched += v
                }
            }
            handler.postDelayed(poseTimeout, POSE_HOLD_MAX_MS)
            runCatching { requestHighFrameRate(containers) }
            for (c in hinge.clips) c.lift()
            root.overlay.add(drawable)
            apply(fromT)
            if (fromT > 0f) {
                // apply() keeps the last progress only while running; a continued pose starts here
                lastT = fromT
                startT = fromT
            }
        }

        /**
         * Starts the run from the pose: the glass is held from here (not while posed, so a copy
         * still rendering for the inner screen lands first). [onThisFrame] (the posed path, called
         * before the first visible frame draws): the clock starts now with one frame's head start,
         * so that frame is the only still one; else the clock starts on the next frame.
         */
        fun run(onThisFrame: Boolean = false, refreshHz: Float? = null): PaperUnfold {
            if (done || clockStarted) return this
            clockStarted = true
            handler.removeCallbacks(poseTimeout)
            backdrop = runCatching {
                HomeBackdrop.current()?.takeIf { it.holdForAnimation(durationMs + HOLD_MARGIN_MS) }
            }.getOrNull()
            val label = baseLabel + (if (backdrop != null) ", glass held" else "")
            probe = runCatching { launcher.get()?.let { FrameProbe.start(it, root, label) } }.getOrNull()
            holdWidgets()
            handler.postDelayed(hardTimeout, HARD_TIMEOUT_MS + (durationMs - FoldMotionTimeline.UNFOLD_DURATION_MS).coerceAtLeast(0L))
            Log.d(TAG, "unfold: $label")
            if (onThisFrame) {
                // Called before the start frame draws (it shows the pose, t=0): the clock starts
                // now with one frame's head start, so the very next frame already moves
                startClock(UnfoldStart.headStartFraction(refreshHz, durationMs))
            } else {
                root.postOnAnimation(startFrame)
            }
            return this
        }

        private fun startClock(headStart: Float = 0f) {
            if (done) return
            val a = ValueAnimator.ofFloat(0f, 1f)
            // While the clock is set up on the start frame its synchronous updates are skipped:
            // that frame stays at the pose (t=0) and the first animator frame is at the head start
            var settingUp = headStart > 0f
            // A continued run plays only what is left, at the original speed
            a.duration = if (startT > 0f) UnfoldBind.remainingMs(durationMs, startT) else durationMs
            a.interpolator = LinearInterpolator() // the curves are in FoldMotionTimeline
            a.addUpdateListener { anim ->
                if (done || settingUp) return@addUpdateListener
                try {
                    apply(if (startT > 0f) UnfoldBind.continuedT(startT, anim.animatedFraction) else anim.animatedFraction)
                } catch (t: Throwable) {
                    Log.e(TAG, "unfold frame failed", t)
                    finish("error")
                }
            }
            a.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finish("end")
                override fun onAnimationCancel(animation: Animator) = finish("cancel")
            })
            animator = a
            if (startT <= 0f) runCatching { probe?.startClock(durationMs) }
            if (settingUp) a.setCurrentFraction(headStart)
            a.start()
            settingUp = false
        }

        /**
         * Hands this run over (a bind replaced its views, or home was laid out again): its glass
         * hold and frame probe go to the [Carry], the views are put back at rest, and the next
         * frame poses the views as they are then at the same progress and continues ([resume]).
         * Null when it isn't running (only posed, or done).
         */
        fun handOver(why: String): Carry? {
            if (done || !clockStarted) return null
            val l = launcher.get() ?: return null
            val c = Carry(
                WeakReference(l), lastT, why, durationMs, backdrop, probe,
                if (carriedStartOverlaps != null) carriedStartOverlaps!! else if (posedCounted) "$overlapAtStart pairs" else "not measured",
                root,
            )
            backdrop = null
            probe = null
            handedOver = true
            finish(why)
            return c
        }

        /** Continues the run [c] handed over: posed at its progress already ([pose] fromT), clock on the next frame. */
        fun resume(c: Carry) {
            if (done || clockStarted) return
            clockStarted = true
            handler.removeCallbacks(poseTimeout)
            backdrop = c.backdrop
            probe = c.probe
            carriedStartOverlaps = c.startOverlaps
            // The new views' glass is recorded once now; the refreshes already passed are not repeated
            glassRefreshes = GLASS_REFRESH_AT.count { it <= startT }
            seamNext = SEAM_SAMPLES.count { it <= startT }
            runCatching { backdrop?.refreshHeld() }
            holdWidgets()
            val left = UnfoldBind.remainingMs(durationMs, startT)
            handler.postDelayed(hardTimeout, HARD_TIMEOUT_MS + (left - FoldMotionTimeline.UNFOLD_DURATION_MS).coerceAtLeast(0L))
            Log.d(
                TAG,
                "unfold continued at t=${"%.4f".format(java.util.Locale.US, startT)} after ${c.why} " +
                    "(${SystemClock.uptimeMillis() - c.at} ms after the hand-over): ${pieces.size} pieces from the views as they are now, " +
                    "$left ms left" + (if (backdrop != null) ", glass held" else ""),
            )
            root.postOnAnimation(startFrame)
        }

        /**
         * Provider updates to the widgets that move are held for the run (applied at the end, see
         * [releaseWidgets]): a RemoteViews re-apply mid-run re-inflates and redraws the widget.
         */
        private fun holdWidgets() {
            for (p in pieces) {
                val v = p.saved.view as? LauncherAppWidgetHostView ?: continue
                runCatching {
                    v.beginDeferringUpdates()
                    heldWidgets += v
                }
            }
            if (heldWidgets.isNotEmpty() && widgetHoldId == 0L) {
                // Let go with the run's end, or by this limit whatever happens to the run
                widgetHoldId = beginHold(HomeHolds.Kind.WIDGET_UPDATES, launcher.get(), durationMs + HOLD_MARGIN_MS) {
                    releaseWidgets()?.let { Log.d(TAG, "$it (hold let go)") }
                }
            }
        }

        /** Applies the updates held for the run; a line for the log (null: no widgets moved). */
        private fun releaseWidgets(): String? {
            if (heldWidgets.isEmpty()) return null
            var updated = 0
            for (v in heldWidgets) {
                runCatching {
                    if (v.foldHasDeferredUpdate()) updated++
                    v.endDeferringUpdates()
                }
            }
            val n = heldWidgets.size
            heldWidgets.clear()
            if (widgetHoldId != 0L) {
                val id = widgetHoldId
                widgetHoldId = 0L
                holds.end(id, HomeHolds.Exit.DONE)
            }
            return "unfold widgets: provider updates held for the run on $n widgets; " +
                (if (updated == 0) "none came" else "$updated applied at the end")
        }

        companion object {
            /** Builds the run and puts home in its start pose, held there until [run] (null: can't). */
            fun pose(launcher: Launcher, fromT: Float = 0f): PaperUnfold? {
                val setupStart = SystemClock.uptimeMillis()
                val root = launcher.rootView ?: return null
                val res = root.resources
                val dm = res.displayMetrics
                val density = dm.density
                val ws = launcher.workspace ?: return null
                // Origami separate layouts: the wide inner page is one page across the hinge
                // (its items turn about the hinge each), not two panels (WideHome.unfoldTwoPanels)
                val dpNow = launcher.deviceProfile
                val wideHome = dpNow?.isWideHome == true
                val twoPanel = app.lawnchair.layouts.WideHome.unfoldTwoPanels(
                    dpNow?.deviceProperties?.isTwoPanels == true, wideHome,
                )
                val camera = UNFOLD_CAMERA_DP * density
                val rootLoc = IntArray(2).also { root.getLocationInWindow(it) }
                val hinge = root.width / 2f
                val pieces = ArrayList<Piece>()
                val structure = ArrayList<Pair<View, String>>()
                var layers = 0
                var unlayered = 0
                fun layer(saved: Saved) {
                    // Compositor blur regions follow their view's own position; a layer hides it
                    if (GlassDrawable.hasCompositorBlurWithin(saved.view)) {
                        unlayered++
                    } else if (saved.useHardwareLayer()) {
                        layers++
                    }
                }
                val dpi = dm.densityDpi
                val focal = UnfoldSeam.focalPx(camera, dpi)
                // Valley signs for the two sides of the shared hinge (outer edges come nearer)
                val leftSign = valleySign(-hinge, root.height / 2f, camera, dpi)
                val rightSign = valleySign(root.width - hinge, root.height / 2f, camera, dpi)
                var seamLeft: Piece? = null
                var seamRight: Piece? = null
                var dockLeft: Piece? = null
                var dockRight: Piece? = null
                var dockFolds = false
                val acrossAtRest = ArrayList<String>()
                val byCentre = ArrayList<String>()
                val capped = ArrayList<String>()
                val clips = ArrayList<ClipLift>()
                val marginPx = UnfoldHinge.MARGIN_DP * density
                /**
                 * Which half [piece]'s item belongs to, from what can be seen of it at rest
                 * ([contentBounds], root x; its parent at [parentX], [parentY]), and its rest box
                 * for the overlap count. Its pull toward the hinge is decided per half afterwards
                 * ([UnfoldSpread]: the concept's spread, lowered as one for the hinge, scaled down
                 * as one if neighbours would touch).
                 */
                fun fitSide(piece: Piece, parentX: Float, parentY: Float) {
                    val saved = piece.saved
                    val v = saved.view
                    contentBounds(v, piece.content, ws)
                    val px = saved.startPivotX
                    val py = saved.startPivotY
                    val bx = saved.baseScaleX
                    val by = saved.baseScaleY
                    val ox = parentX + v.left + saved.baseTranslationX + px
                    val oy = parentY + v.top + saved.baseTranslationY + py
                    val l = ox + (piece.content[0] - px) * bx
                    val r = ox + (piece.content[2] - px) * bx
                    val t = oy + (piece.content[1] - py) * by
                    val b = oy + (piece.content[3] - py) * by
                    piece.restBox[0] = minOf(l, r)
                    piece.restBox[1] = minOf(t, b)
                    piece.restBox[2] = maxOf(l, r)
                    piece.restBox[3] = maxOf(t, b)
                    val side = UnfoldHinge.side(piece.restBox[0], piece.restBox[2], hinge)
                    piece.side = side
                    if (piece.restBox[0] < hinge && piece.restBox[2] > hinge && side != UnfoldHinge.Side.ACROSS) {
                        byCentre += "${LauncherRest.name(v, "${piece.label}[${pieces.size}]")} ${side.name.lowercase()}"
                    }
                }
                /** Items that move toward the hinge, with their concept pull, for [UnfoldSpread]. */
                class Spreading(val piece: Piece, val index: Int, val wantedPx: Float, val startScale: Float, val curve: (Float) -> Float)
                val spreading = ArrayList<Spreading>()
                val spreadLines = ArrayList<String>()
                /**
                 * Each half's pulls: the concept's spread (screen-width scaled), all lowered by one
                 * amount so the item nearest the hinge stays clear of it, then all scaled by one
                 * share so no two neighbours come closer than min(rest gap / 2, [UnfoldSpread.MIN_GAP_DP]).
                 */
                fun spread() {
                    for (side in listOf(UnfoldHinge.Side.LEFT, UnfoldHinge.Side.RIGHT)) {
                        val list = spreading.filter { it.piece.side == side }
                        if (list.isEmpty()) continue
                        val left = side == UnfoldHinge.Side.LEFT
                        val wanted = FloatArray(list.size) { list[it].wantedPx }
                        val caps = FloatArray(list.size)
                        val items = ArrayList<UnfoldSpread.Item>(list.size)
                        for ((i, sp) in list.withIndex()) {
                            val p = sp.piece
                            val box = p.restBox
                            val gap = if (left) hinge - box[2] else box[0] - hinge
                            val pivotRootX = box[0] + (p.saved.startPivotX - p.content[0]) * p.saved.baseScaleX
                            val arm = (if (left) box[2] - pivotRootX else pivotRootX - box[0]) / p.saved.baseScaleX.coerceAtLeast(0.01f)
                            caps[i] = UnfoldHinge.maxPullPx(gap, arm, p.saved.baseScaleX, sp.startScale, FoldMotionTimeline.FOLD_START_DEG, marginPx)
                            items += UnfoldSpread.Item(box[0], box[1], box[2], box[3], pivotRootX, if (left) 1f else -1f, sp.startScale, sp.curve)
                        }
                        val shift = UnfoldSpread.hingeShift(wanted, caps)
                        val shifted = FloatArray(list.size) { UnfoldSpread.shifted(wanted[it], shift) }
                        val result = UnfoldSpread.solve(items, shifted, hinge, UnfoldSpread.MIN_GAP_DP * density) { FoldMotionTimeline.foldAngle(it) }
                        var lo = Float.MAX_VALUE
                        var hi = 0f
                        for ((i, sp) in list.withIndex()) {
                            sp.piece.pullPx = result.pullPx[i]
                            lo = minOf(lo, result.pullPx[i])
                            hi = maxOf(hi, result.pullPx[i])
                            if (result.pullPx[i] < wanted[i] - 0.05f) {
                                capped += "${LauncherRest.name(sp.piece.saved.view, "${sp.piece.label}[${sp.index}]")} " +
                                    "${"%.0f".format(java.util.Locale.US, wanted[i])}->${"%.0f".format(java.util.Locale.US, result.pullPx[i])} px"
                            }
                        }
                        spreadLines += "${side.name.lowercase()} ${list.size} items: pull ${"%.0f".format(java.util.Locale.US, lo)}..${"%.0f".format(java.util.Locale.US, hi)} px " +
                            "(concept ${"%.0f".format(java.util.Locale.US, (wanted.minOrNull() ?: 0f))}..${"%.0f".format(java.util.Locale.US, (wanted.maxOrNull() ?: 0f))}), " +
                            "hinge shift ${"%.0f".format(java.util.Locale.US, shift)} px, spread kept ${"%.0f".format(java.util.Locale.US, result.factor * 100f)}% " +
                            "(${result.pairs} neighbour pairs, closest ${"%.1f".format(java.util.Locale.US, result.worstMarginPx)} px over min" +
                            (if (result.tooClose > 0) ", ${result.tooClose} still too close" else "") + ")"
                    }
                }
                try {
                    clips += ClipLift(ws, "workspace", keepChildClip = false)
                    val pageIndices = app.lawnchair.layouts.WideHome.unfoldPages(ws.currentPage, twoPanel)
                    val pages = pageIndices.mapNotNull { i ->
                        val cl = ws.getPageAt(i) as? CellLayout ?: return@mapNotNull null
                        val container = cl.shortcutsAndWidgets ?: return@mapNotNull null
                        if (cl.width <= 0 || container.width <= 0) null else Triple(i, cl, container)
                    }
                    val hotseat = launcher.hotseat
                    val dockItems = hotseat?.shortcutsAndWidgets
                    // The dock folds with the sheet unless it has a background bar of its own,
                    // which stays flat (the icons would slide off it); then it is the spine.
                    dockFolds = hotseat != null && dockItems != null && hotseat.background == null
                    // One pivot for everything that folds: a point on the hinge line, level with
                    // the middle of what folds (pages, and the dock when it folds), in root
                    // coordinates. Same point and same camera distance for every view, so the
                    // halves project as one sheet and meet at the hinge for the whole run.
                    var top = Float.MAX_VALUE
                    var bottom = -Float.MAX_VALUE
                    for ((_, cl, _) in pages) {
                        val l = IntArray(2).also { cl.getLocationInWindow(it) }
                        top = minOf(top, (l[1] - rootLoc[1]).toFloat())
                        bottom = maxOf(bottom, (l[1] - rootLoc[1] + cl.height).toFloat())
                    }
                    if (dockFolds && dockItems != null && dockItems.height > 0) {
                        val l = IntArray(2).also { dockItems.getLocationInWindow(it) }
                        top = minOf(top, (l[1] - rootLoc[1]).toFloat())
                        bottom = maxOf(bottom, (l[1] - rootLoc[1] + dockItems.height).toFloat())
                    }
                    val pivotRootY = if (top <= bottom) (top + bottom) / 2f else root.height / 2f
                    // The pages' parent's origin in root coordinates (for the seam log)
                    val wsLoc = IntArray(2).also { ws.getLocationInWindow(it) }
                    val wsX = (wsLoc[0] - rootLoc[0] - ws.scrollX).toFloat()
                    val wsY = (wsLoc[1] - rootLoc[1] - ws.scrollY).toFloat()
                    for ((i, cl, container) in pages) {
                        structure += cl to "page$i"
                        structure += container to "page$i items"
                        clips += ClipLift(cl, "page$i", keepChildClip = false)
                        clips += ClipLift(container, "page$i items", keepChildClip = true)
                        val loc = IntArray(2).also { container.getLocationInWindow(it) }
                        val cx0 = (loc[0] - rootLoc[0]).toFloat()
                        val cy0 = (loc[1] - rootLoc[1]).toFloat()
                        // The hinge in the container's own coordinates
                        val hingeX = hinge - cx0
                        val cellH = container.height / cl.countY.coerceAtLeast(1).toFloat()
                        if (twoPanel) {
                            val clLoc = IntArray(2).also { cl.getLocationInWindow(it) }
                            val clX = (clLoc[0] - rootLoc[0]).toFloat()
                            val clY = (clLoc[1] - rootLoc[1]).toFloat()
                            val left = clX + cl.width / 2f < hinge
                            val saved = Saved(cl)
                            saved.writesPivot = true
                            // On the shared hinge point, not the page's own inner edge: the two
                            // pages' inner edges sit either side of a gap, and pivoting each on
                            // its own edge gave the halves two cameras and two hinge lines
                            cl.pivotX = hinge - clX
                            cl.pivotY = pivotRootY - clY
                            cl.cameraDistance = camera
                            // The page itself keeps no layer: its items have their own, and a page
                            // layer would be redrawn every frame as they cascade inside it
                            val piece = Piece(
                                saved, if (left) leftSign else rightSign, Piece.Kind.PAGE, 0f, 0, 0f,
                                parentX = wsX, parentY = wsY,
                            )
                            piece.innerLocalX = if (left) cl.width.toFloat() else 0f
                            pieces += piece
                            if (left) seamLeft = piece else seamRight = piece
                        }
                        var nearestLeft = Float.MAX_VALUE
                        var nearestRight = Float.MAX_VALUE
                        for (c in 0 until container.childCount) {
                            val child = container.getChildAt(c) ?: continue
                            if (child.visibility != View.VISIBLE || child.width <= 0) continue
                            val cx = child.left + child.width / 2f
                            val spansHinge = child.left < hingeX && child.right > hingeX
                            val onLeft = cx < hingeX
                            val saved = Saved(child)
                            if (spansHinge && !twoPanel) {
                                // Across the hinge: stays flat as one piece, only the shading shows
                                acrossAtRest += LauncherRest.name(child, "still[${pieces.size}]")
                                pieces += Piece(saved, 0f, Piece.Kind.STILL, 0f, 0, 0f)
                                continue
                            }
                            val sign = if (twoPanel) 0f else if (onLeft) leftSign else rightSign
                            if (!twoPanel) {
                                saved.writesPivot = true
                                child.pivotX = hingeX - child.left
                                child.pivotY = pivotRootY - cy0 - child.top
                                child.cameraDistance = camera
                            }
                            // The concept's ring (0 next to the hinge, 2 at its outer column) from the
                            // distance in screen widths, so it spreads like the mockup on any grid
                            val ring = UnfoldSpread.ring(cx - hingeX, root.width.toFloat())
                            val row = ((child.top + child.height / 2f) / cellH).toInt()
                            val toward = if (onLeft) 1f else -1f
                            val glance = ws.isFoldGlanceSlot(child) ||
                                child.javaClass.name.let { it.contains("Smartspace", true) || it.contains("Glance", true) }
                            layer(saved)
                            val piece = Piece(
                                saved, sign, if (glance) Piece.Kind.GLANCE else Piece.Kind.ICON, ring, row, toward,
                                parentX = cx0, parentY = cy0,
                            )
                            fitSide(piece, cx0, cy0)
                            if (piece.side != UnfoldHinge.Side.ACROSS) {
                                val row0 = row
                                spreading += if (glance) {
                                    Spreading(piece, pieces.size, UnfoldSpread.glancePullPx(root.width.toFloat()), FoldMotionTimeline.GLANCE_START_SCALE) { FoldMotionTimeline.glance(it) }
                                } else {
                                    Spreading(piece, pieces.size, UnfoldSpread.conceptPullPx(ring, root.width.toFloat()), FoldMotionTimeline.ICON_START_SCALE) {
                                        FoldMotionTimeline.iconCascade(it, ring, row0)
                                    }
                                }
                            }
                            pieces += piece
                            if (!twoPanel) {
                                // One page: the seam is between the items nearest the hinge
                                val gap = if (onLeft) hingeX - child.right else child.left - hingeX
                                if (onLeft && gap < nearestLeft) {
                                    nearestLeft = gap
                                    seamLeft = piece
                                } else if (!onLeft && gap < nearestRight) {
                                    nearestRight = gap
                                    seamRight = piece
                                }
                            }
                        }
                    }
                    // The dock: folds with the sheet about the same pivot (see dockFolds), and its
                    // icons settle last
                    dockItems?.let { dock ->
                        structure += dock to "dock items"
                        launcher.hotseat?.let { clips += ClipLift(it, "hotseat", keepChildClip = false) }
                        clips += ClipLift(dock, "dock items", keepChildClip = true)
                        val loc = IntArray(2).also { dock.getLocationInWindow(it) }
                        val dx0 = (loc[0] - rootLoc[0]).toFloat()
                        val dy0 = (loc[1] - rootLoc[1]).toFloat()
                        val hingeX = hinge - dx0
                        val half = (dock.width / 2f).coerceAtLeast(1f)
                        var nearestLeft = Float.MAX_VALUE
                        var nearestRight = Float.MAX_VALUE
                        for (c in 0 until dock.childCount) {
                            val child = dock.getChildAt(c) ?: continue
                            if (child.visibility != View.VISIBLE) continue
                            val cx = child.left + child.width / 2f
                            val saved = Saved(child)
                            val spansHinge = child.left < hingeX && child.right > hingeX
                            val onLeft = cx < hingeX
                            var sign = 0f
                            if (dockFolds && !spansHinge) {
                                sign = if (onLeft) leftSign else rightSign
                                saved.writesPivot = true
                                child.pivotX = hingeX - child.left
                                child.pivotY = pivotRootY - dy0 - child.top
                                child.cameraDistance = camera
                            }
                            layer(saved)
                            val piece = Piece(
                                saved, sign, Piece.Kind.DOCK, (kotlin.math.abs(cx - hingeX) / half).coerceIn(0f, 1f), 0, 0f,
                                parentX = dx0, parentY = dy0,
                            )
                            // No sideways pull on the dock; the side is for the crossing check
                            fitSide(piece, dx0, dy0)
                            if (spansHinge) {
                                piece.side = UnfoldHinge.Side.ACROSS
                                acrossAtRest += LauncherRest.name(child, "dock[${pieces.size}] flat")
                            }
                            pieces += piece
                            if (sign != 0f) {
                                val gap = if (onLeft) hingeX - child.right else child.left - hingeX
                                if (onLeft && gap < nearestLeft) {
                                    nearestLeft = gap
                                    dockLeft = piece
                                } else if (!onLeft && gap < nearestRight) {
                                    nearestRight = gap
                                    dockRight = piece
                                }
                            }
                        }
                    }
                    spread()
                } catch (t: Throwable) {
                    Log.e(TAG, "unfold setup failed", t)
                    for (p in pieces) p.saved.restore()
                    return null
                }

                structure += root to "root"
                launcher.dragLayer?.let { structure += it to "dragLayer" }
                structure += ws to "workspace"
                launcher.hotseat?.let { structure += it to "hotseat" }
                // A piece not at Launcher's own rest when the run starts (an animation of
                // Launcher's still running) shows here; the end puts it at rest regardless
                runCatching {
                    val off = ArrayList<String>()
                    for (i in pieces.indices) {
                        val p = pieces[i]
                        off += UnfoldRest.deviations(LauncherRest.name(p.saved.view, "${p.label}[$i]"), p.saved.startPose, p.saved.startRest)
                    }
                    Log.d(TAG, UnfoldRest.summary("start", pieces.size, off))
                }

                val drawable = UnfoldShadeDrawable(creaseX = hinge, reduced = false)
                drawable.setBounds(0, 0, root.width, root.height)
                val stateManager = runCatching { launcher.stateManager }.getOrNull()
                val durationMs = FoldMotionTimeline.UNFOLD_DURATION_MS * slowFactor(launcher)
                val label = "paper, ${if (twoPanel) "two panels" else "one page"}, ${pieces.size} pieces, " +
                    "$layers layers" + (if (unlayered > 0) ", $unlayered without (compositor blur)" else "") +
                    ", shared hinge pivot" +
                    (if (dockFolds) ", dock folds" else ", dock flat") +
                    (if (durationMs != FoldMotionTimeline.UNFOLD_DURATION_MS) ", slow ${durationMs / FoldMotionTimeline.UNFOLD_DURATION_MS}×" else "")
                val seam = SeamProbe.of(seamLeft, seamRight, dockLeft, dockRight, if (twoPanel) "pages" else "items")
                val r = PaperUnfold(
                    WeakReference(launcher), root, pieces, density, drawable, stateManager, structure,
                    durationMs, focal, seam,
                    HingeSetup(hinge, acrossAtRest, byCentre, capped, clips),
                    spreadLines.joinToString("; "), label,
                )
                try {
                    r.pose(listOf(ws, launcher.hotseat, launcher.dragLayer), fromT)
                    val dockLine = if (fromT == 0f) runCatching { r.clearDockStart() }.getOrNull() else null
                    runCatching {
                        Log.d(TAG, app.lawnchair.layouts.WideHome.unfoldAnimLine(
                            pieces.size, app.lawnchair.layouts.SeparateLayouts.isOn(launcher), wideHome, twoPanel,
                        ))
                    }
                    Log.d(TAG, "unfold pose${if (fromT > 0f) " (continued at t=${"%.4f".format(java.util.Locale.US, fromT)})" else ""}: " +
                        "$label (setup ${SystemClock.uptimeMillis() - setupStart} ms); " +
                        "spread: ${spreadLines.joinToString("; ").ifEmpty { "no items pulled" }}; " +
                        "overlapping at t=0: ${r.overlapsAtStart()}" + (dockLine?.let { " ($it)" } ?: ""))
                    return r
                } catch (t: Throwable) {
                    Log.e(TAG, "unfold failed", t)
                    r.finish("error")
                    return null
                }
            }

            /**
             * The rotationY sign (+1 or -1) that brings a point [outerDx] px from the pivot
             * toward the viewer, worked out with [Camera] (the RenderNode's own 3D transform:
             * camera at z = -distance / dpi, rotateY then project). +1 if it can't be worked out.
             */
            fun valleySign(outerDx: Float, halfHeight: Float, cameraDistancePx: Float, densityDpi: Int): Float = try {
                val cam = Camera()
                val m = Matrix()
                cam.setLocation(0f, 0f, -kotlin.math.abs(cameraDistancePx) / densityDpi.coerceAtLeast(1))
                cam.rotateY(FoldMotionTimeline.FOLD_START_DEG)
                cam.getMatrix(m)
                val pt = floatArrayOf(outerDx, -halfHeight)
                m.mapPoints(pt)
                // Nearer the viewer the edge projects taller than it is
                if (kotlin.math.abs(pt[1]) > halfHeight) 1f else -1f
            } catch (t: Throwable) {
                Log.w(TAG, "fold sign fallback", t)
                1f
            }
        }
    }

    /**
     * The seam: where the two halves' inner edges are at the hinge at a few frames of the run, on
     * screen (each view's own RenderNode matrix, perspective included), against where they rest.
     * "gap" is how far the seam opened (+) or closed / overlapped (-) beyond its gap at rest, "dy"
     * how far the two edges are apart vertically (a step at the hinge). Pairs: the two pages (two
     * panels) or the items nearest the hinge each side (one page), and the dock icons nearest it
     * when the dock folds. Logged once, at the end.
     */
    private class SeamProbe private constructor(
        private val label: String,
        private val left: Piece,
        private val right: Piece,
        private val dockLeft: Piece?,
        private val dockRight: Piece?,
    ) {
        private val samples = StringBuilder()
        private var worstGap = 0f
        private var worstDy = 0f
        private val pts = FloatArray(6)
        private val restGap = restX(right, false) - restX(left, true)
        private val dockRestGap = if (dockLeft != null && dockRight != null) restX(dockRight, false) - restX(dockLeft, true) else Float.NaN
        private val lxs = FloatArray(3)
        private val lys = FloatArray(3)

        /** The inner edge's x at rest in root coordinates (the right edge of a left piece). */
        private fun restX(p: Piece, isLeft: Boolean): Float {
            val v = p.saved.view
            val x = if (isLeft) v.width.toFloat() else 0f
            return p.parentX + v.left + p.saved.baseTranslationX + p.saved.startPivotX + p.saved.baseScaleX * (x - p.saved.startPivotX)
        }

        /** Maps the inner edge (top, middle, bottom) of [p] to root coordinates into [pts]. */
        private fun edge(p: Piece, isLeft: Boolean) {
            val v = p.saved.view
            val x = if (isLeft) v.width.toFloat() else 0f
            val h = v.height.toFloat()
            for (k in 0 until 3) {
                pts[2 * k] = x
                pts[2 * k + 1] = h * k / 2f
            }
            v.matrix.mapPoints(pts)
            for (k in 0 until 3) {
                pts[2 * k] += p.parentX + v.left
                pts[2 * k + 1] += p.parentY + v.top
            }
        }

        private fun pair(l: Piece, r: Piece, rest: Float, name: String) {
            edge(l, true)
            for (k in 0 until 3) {
                lxs[k] = pts[2 * k]
                lys[k] = pts[2 * k + 1]
            }
            edge(r, false)
            // The same heights on both edges only for the pages; items differ, so take the middles
            val sameRows = l.kind == Piece.Kind.PAGE
            var gap = 0f
            var dy = 0f
            for (k in 0 until 3) {
                val g = (pts[2 * k] - lxs[k]) - rest
                if (kotlin.math.abs(g) > kotlin.math.abs(gap)) gap = g
                if (sameRows || k == 1) {
                    val d = pts[2 * k + 1] - lys[k]
                    // Items at different heights: compare their middles' offsets from rest instead
                    val restDy = if (sameRows) 0f else (r.parentY + r.saved.view.top + r.saved.view.height / 2f) - (l.parentY + l.saved.view.top + l.saved.view.height / 2f)
                    if (kotlin.math.abs(d - restDy) > kotlin.math.abs(dy)) dy = d - restDy
                }
            }
            worstGap = maxOf(worstGap, kotlin.math.abs(gap))
            worstDy = maxOf(worstDy, kotlin.math.abs(dy))
            samples.append(" $name gap ").append(fmt(gap, true)).append(" dy ").append(fmt(dy, false))
        }

        fun sample(t: Float, angle: Float, ms: Long) {
            if (samples.isNotEmpty()) samples.append(" |")
            samples.append(" t=").append("%.2f".format(java.util.Locale.US, t)).append(" (").append(ms).append(" ms) ")
                .append("%.1f".format(java.util.Locale.US, angle)).append("°:")
            pair(left, right, restGap, label)
            val dl = dockLeft
            val dr = dockRight
            if (dl != null && dr != null) pair(dl, dr, dockRestGap, "dock")
        }

        fun log() {
            if (samples.isEmpty()) return
            Log.d(
                TAG,
                "unfold seam ($label${if (dockLeft != null) " + dock" else ""}, rest gap ${"%.1f".format(java.util.Locale.US, restGap)} px" +
                    (if (!dockRestGap.isNaN()) ", dock ${"%.1f".format(java.util.Locale.US, dockRestGap)} px" else "") +
                    "):$samples; worst gap ${"%.2f".format(java.util.Locale.US, worstGap)} px, dy ${"%.2f".format(java.util.Locale.US, worstDy)} px",
            )
        }

        private fun fmt(v: Float, signed: Boolean): String =
            (if (signed && v >= 0f) "+" else "") + "%.2f".format(java.util.Locale.US, v)

        companion object {
            fun of(left: Piece?, right: Piece?, dockLeft: Piece?, dockRight: Piece?, label: String): SeamProbe? =
                if (left == null || right == null) null else SeamProbe(label, left, right, dockLeft, dockRight)
        }
    }

    /**
     * Frame timing for one unfold, logged once when it ends (to FoldLog's file too): the UI
     * thread's frame intervals from [Choreographer] (missed vsyncs show as long gaps) and each
     * rendered frame's [FrameMetrics] (total time against its deadline, GPU time), plus the
     * worst frame of the layer-building frame before the clock starts.
     */
    private class FrameProbe private constructor(
        private val window: Window?,
        private val label: String,
        private val refreshHz: Float,
    ) {
        private val vsyncMs = 1000f / refreshHz
        private val ui = UnfoldFrameTiming(vsyncMs)
        private val render = UnfoldRenderTiming(vsyncMs)
        private val prepNanos = System.nanoTime()

        @Volatile private var startNanos = Long.MAX_VALUE

        @Volatile private var stopNanos = Long.MAX_VALUE
        private var lastFrame = 0L
        private var active = false
        private var stopped = false
        private var prepWorstMs = 0f
        private var prepFrames = 0
        private var startUptime = 0L

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!active) return
                if (lastFrame == 0L) {
                    startNanos = frameTimeNanos
                } else {
                    ui.addInterval((frameTimeNanos - lastFrame) / 1_000_000f)
                }
                lastFrame = frameTimeNanos
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        // Runs on the metrics thread; every field it writes is only read there.
        private val metricsListener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            val vsync = m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (vsync < prepNanos || vsync > stopNanos) return@OnFrameMetricsAvailableListener
            val total = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000f
            if (vsync < startNanos) {
                prepFrames++
                prepWorstMs = maxOf(prepWorstMs, total)
                return@OnFrameMetricsAvailableListener
            }
            var deadline = Float.NaN
            var gpu = Float.NaN
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                deadline = m.getMetric(FrameMetrics.DEADLINE) / 1_000_000f
                gpu = m.getMetric(FrameMetrics.GPU_DURATION) / 1_000_000f
            }
            val uiMs = (
                m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) + m.getMetric(FrameMetrics.ANIMATION_DURATION) +
                    m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(FrameMetrics.DRAW_DURATION)
                ) / 1_000_000f
            render.add(
                totalMs = total,
                deadlineMs = deadline,
                gpuMs = gpu,
                uiMs = uiMs,
                syncMs = m.getMetric(FrameMetrics.SYNC_DURATION) / 1_000_000f,
                commandMs = m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / 1_000_000f,
                swapMs = m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) / 1_000_000f,
            )
        }
        private var listening = false

        private fun listen() {
            val w = window ?: return
            val h = metricsHandler() ?: return
            runCatching {
                w.addOnFrameMetricsAvailableListener(metricsListener, h)
                listening = true
            }.onFailure { Log.w(TAG, "frame metrics unavailable", it) }
        }

        /** The animator's clock starts: frame intervals count from its first frame. */
        fun startClock(durationMs: Long) {
            if (stopped || active) return
            active = true
            startUptime = SystemClock.uptimeMillis()
            val slow = if (durationMs != FoldMotionTimeline.UNFOLD_DURATION_MS) ", slow ${durationMs / FoldMotionTimeline.UNFOLD_DURATION_MS}× (debug)" else ""
            Log.d(TAG, "unfold clock start at uptime $startUptime (display ${"%.0f".format(java.util.Locale.US, refreshHz)} Hz, $durationMs ms$slow)")
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }

        fun stop(reason: String) {
            if (stopped) return
            stopped = true
            active = false
            runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
            stopNanos = System.nanoTime()
            val endUptime = SystemClock.uptimeMillis()
            val span = if (startUptime > 0L) "uptime $startUptime to $endUptime (${endUptime - startUptime} ms)" else "clock never started"
            val uiLine = ui.summary()
            // Metrics for the last frames arrive a little later, on the metrics thread
            handler.postDelayed({
                if (listening) runCatching { window?.removeOnFrameMetricsAvailableListener(metricsListener) }
                val post = Runnable {
                    Log.d(
                        TAG,
                        "unfold frames ($label, ended: $reason, $span) display ${"%.0f".format(java.util.Locale.US, refreshHz)} Hz " +
                            "(${"%.1f".format(java.util.Locale.US, vsyncMs)} ms): ui $uiLine; render ${render.summary()}; " +
                            "layer build ${if (prepFrames > 0) "%.1f ms".format(java.util.Locale.US, prepWorstMs) else "n/a"}",
                    )
                    // Developer options › Frame stats toast
                    window?.context?.let {
                        app.lawnchair.debug.OrigamiDevTools.frameStats(it, com.android.launcher3.R.string.origami_dev_frames_unfold, ui.frames, ui.janky, ui.worstMs)
                    }
                }
                val h = if (listening) metricsHandler() else null
                if (h != null) h.post(post) else post.run()
            }, METRICS_FLUSH_MS)
        }

        companion object {
            private const val METRICS_FLUSH_MS = 300L
            private var thread: HandlerThread? = null
            private var threadHandler: Handler? = null

            /** A background thread for frame metrics, made once and kept. Main thread only. */
            fun metricsHandler(): Handler? {
                threadHandler?.let { return it }
                return runCatching {
                    val t = HandlerThread("FoldMotionFrames", android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    t.start()
                    thread = t
                    Handler(t.looper).also { threadHandler = it }
                }.getOrNull()
            }

            fun start(launcher: Launcher, root: View, label: String): FrameProbe {
                val hz = runCatching { root.display?.refreshRate }.getOrNull()?.takeIf { it >= 1f } ?: 60f
                return FrameProbe(launcher.window, label, hz).also { it.listen() }
            }
        }
    }

    /**
     * Reduced motion: no movement at all, only the paper sheen passing outward from the hinge
     * (250 ms). Driven by frame callbacks on the uptime clock (animators are off).
     */
    private class ReducedSheen(
        launcher: WeakReference<Launcher>,
        private val root: View,
        private val drawable: UnfoldShadeDrawable,
    ) : Running(launcher) {
        private var done = false
        private val start = SystemClock.uptimeMillis()
        private val hardTimeout = Runnable { finish("timeout") }
        private val frame = object : Runnable {
            override fun run() {
                if (done) return
                val t = (SystemClock.uptimeMillis() - start) / FoldMotionTimeline.REDUCED_DURATION_MS.toFloat()
                if (t >= 1f) {
                    finish("end")
                    return
                }
                drawable.progress = t
                drawable.invalidateSelf()
                root.postOnAnimation(this)
            }
        }

        override fun finish(reason: String) {
            if (done) return
            done = true
            handler.removeCallbacks(hardTimeout)
            runCatching { root.removeCallbacks(frame) }
            runCatching { root.overlay.remove(drawable) }
            if (running === this) running = null
            if (reason != "end") Log.d(TAG, "reduced unfold stopped ($reason)")
        }

        companion object {
            fun start(launcher: Launcher): Running? {
                val root = launcher.rootView ?: return null
                val drawable = UnfoldShadeDrawable(creaseX = root.width / 2f, reduced = true)
                drawable.setBounds(0, 0, root.width, root.height)
                val r = ReducedSheen(WeakReference(launcher), root, drawable)
                return try {
                    root.overlay.add(drawable)
                    handler.postDelayed(r.hardTimeout, HARD_TIMEOUT_MS)
                    root.postOnAnimation(r.frame)
                    Log.d(TAG, "unfold: reduced (sheen only)")
                    r
                } catch (t: Throwable) {
                    Log.e(TAG, "reduced unfold failed", t)
                    r.finish("error")
                    null
                }
            }
        }
    }

    /**
     * Drawn over home in the root view's overlay: the valley shadow in the crease (a gaussian that
     * widens as it fades, so it sweeps off rather than shrinking to a line) and a broad ramp toward
     * it, a warm persimmon bloom in its core, and the paper sheen travelling from the hinge to the
     * edges (added light). No stroke anywhere. One draw a frame and nothing allocated in it: the
     * gradients are built once (the ramp when the bounds are set) and each band is placed with the
     * canvas matrix, so no shader is changed (a new local matrix rebuilds the native shader).
     */
    private class UnfoldShadeDrawable(
        private val creaseX: Float,
        private val reduced: Boolean,
    ) : Drawable() {
        var progress = 0f
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gaussian(NAVY) }
        /** A broad gaussian hump, not the old linear tent: the tent's peak was a ridge right on the hinge. */
        private val ramp = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gaussian(NAVY) }
        private val bloom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            additive()
            shader = gaussian(PERSIMMON)
        }
        private val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            additive()
            shader = gaussian(PAPER)
        }

        override fun draw(canvas: Canvas) {
            val t = progress
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            val half = maxOf(creaseX, w - creaseX).coerceAtLeast(1f)
            if (reduced) {
                drawSheen(canvas, h, half, FoldMotionTimeline.reducedSheenPosition(t), FoldMotionTimeline.reducedSheenStrength(t))
                return
            }
            // Broad ramp darkening toward the crease (both halves)
            val r = FoldMotionTimeline.creaseRamp(t)
            if (r > 0.004f) drawBand(canvas, ramp, creaseX, FoldMotionTimeline.RAMP_WIDTH * half, r, h)
            // The valley shadow, widening as it fades
            val s = FoldMotionTimeline.creaseShade(t)
            if (s > 0.004f) drawBand(canvas, shade, creaseX, FoldMotionTimeline.creaseWidth(t) * half, s, h)
            // Warm bloom in the crease core
            val bl = FoldMotionTimeline.bloom(t)
            if (bl > 0.004f) drawBand(canvas, bloom, creaseX, FoldMotionTimeline.BLOOM_WIDTH * half, bl, h)
            drawSheen(canvas, h, half, FoldMotionTimeline.sheenPosition(t), FoldMotionTimeline.sheenStrength(t))
        }

        private fun drawSheen(canvas: Canvas, h: Float, half: Float, position: Float, strength: Float) {
            if (strength <= 0.004f) return
            val offset = position * half
            drawBand(canvas, sheen, creaseX - offset, 0.09f * half, strength, h)
            drawBand(canvas, sheen, creaseX + offset, 0.09f * half, strength, h)
        }

        /** A gaussian band centred on [x], [width] px wide (its 1/e half-width), at [alpha]. */
        private fun drawBand(canvas: Canvas, paint: Paint, x: Float, width: Float, alpha: Float, h: Float) {
            if (width <= 0.5f) return
            val reach = GAUSS_REACH * width
            paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
            // The shader spans x = -1..1; the canvas stretches it to the band
            val save = canvas.save()
            canvas.translate(x, 0f)
            canvas.scale(reach, 1f)
            canvas.drawRect(-1f, 0f, 1f, h, paint)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        companion object {
            private const val NAVY = 0xFF080C1A.toInt()
            private const val PERSIMMON = 0xFFE8643C.toInt()
            private const val PAPER = 0xFFECE4D6.toInt()

            /** The band reaches this many half-widths each side (exp(-2.5²) ≈ 0.2%). */
            private const val GAUSS_REACH = 2.5f
            private const val STOPS = 17

            /** exp(-z²) across z = -2.5..2.5, laid out over x = -1..1 (placed by the canvas). */
            fun gaussian(color: Int): Shader {
                val rgb = color and 0x00FFFFFF
                val colors = IntArray(STOPS)
                val positions = FloatArray(STOPS)
                for (i in 0 until STOPS) {
                    val p = i / (STOPS - 1f)
                    val z = GAUSS_REACH * (2f * p - 1f)
                    val a = (kotlin.math.exp(-(z * z)) * 255).toInt().coerceIn(0, 255)
                    colors[i] = (a shl 24) or rgb
                    positions[i] = p
                }
                return LinearGradient(-1f, 0f, 1f, 0f, colors, positions, Shader.TileMode.CLAMP)
            }

            private fun Paint.additive() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    blendMode = BlendMode.PLUS
                } else {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
                }
            }
        }
    }

    // ---- Folders: open like a sheet unfolding ----

    /**
     * Adds the sheet motion to a folder's open or close [set] (FolderAnimationManager's): the
     * folder scales in vertically from its middle (the crease) with a slight tilt; closing runs
     * it backwards. Only the Folder view's scaleY, rotationX, pivot and camera distance are used
     * (the existing animation moves it and scales its content and footer, never the Folder
     * itself), and all four are put back when the set ends or is cancelled.
     */
    @JvmStatic
    fun decorateFolder(folder: View, set: AnimatorSet, opening: Boolean) {
        try {
            addFolderSheet(folder, set, opening)
        } catch (t: Throwable) {
            Log.e(TAG, "skipped (folder)", t)
        }
    }

    private fun addFolderSheet(folder: View, set: AnimatorSet, opening: Boolean) {
        val context = folder.context
        if (!isEnabled(context)) return
        val duration = getFolderAnimDuration(context).toLong()
        if (duration <= 0L) return
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = duration
        a.interpolator = if (opening) DecelerateInterpolator(1.6f) else AccelerateInterpolator(1.6f)
        val density = folder.resources.displayMetrics.density
        val sheet = FolderSheet(folder)
        a.addUpdateListener { anim ->
            if (!sheet.active) return@addUpdateListener
            val p = FoldMotionTimeline.sheetProgress(anim.animatedFraction, opening)
            folder.scaleY = FoldMotionTimeline.sheetScaleY(p)
            folder.rotationX = FoldMotionTimeline.sheetRotationX(p)
        }
        // Set on start (FolderAnimationManager sets the pivot when it builds the set) and put
        // back when the whole set ends, in the same callback pass as the Folder's own end
        // listener, so a closing folder never flashes back to full height before it is removed.
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationStart(animation: Animator) {
                runCatching {
                    sheet.save()
                    folder.pivotX = folder.width / 2f
                    folder.pivotY = folder.height / 2f
                    folder.cameraDistance = CAMERA_DISTANCE_DP * density
                    val p0 = FoldMotionTimeline.sheetProgress(0f, opening)
                    folder.scaleY = FoldMotionTimeline.sheetScaleY(p0)
                    folder.rotationX = FoldMotionTimeline.sheetRotationX(p0)
                }.onFailure {
                    Log.e(TAG, "folder sheet failed", it)
                    sheet.restore()
                }
            }

            override fun onAnimationEnd(animation: Animator) = sheet.restore()
        })
        set.play(a)
    }

    /** The Folder's own transform before the sheet motion, put back once (idempotent). */
    private class FolderSheet(private val folder: View) {
        private var saved: FloatArray? = null
        val active: Boolean get() = saved != null

        fun save() {
            saved = floatArrayOf(folder.scaleY, folder.rotationX, folder.pivotX, folder.pivotY, folder.cameraDistance)
        }

        fun restore() {
            val s = saved ?: return
            saved = null
            runCatching {
                folder.scaleY = s[0]
                folder.rotationX = s[1]
                folder.pivotX = s[2]
                folder.pivotY = s[3]
                folder.cameraDistance = s[4]
            }
        }
    }

    private inline fun safely(where: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.e(TAG, "skipped ($where)", t)
            runCatching { running?.finish("error") }
        }
    }
}
