package app.lawnchair.foldmotion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.util.getFolderAnimDuration
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.Utilities
import com.android.launcher3.util.Themes
import java.lang.ref.WeakReference

/**
 * Origami "Fold animations" (Settings > General > Motion, on by default).
 *
 * 1. Unfold paper-crease reveal: when the inner screen comes on after the cover, the left half of
 *    home swings in like a turning page with a soft shadow, a thin crease line on the hinge glows
 *    in the accent colour and fades, and the icons settle (about 350 ms, [FoldMotionTimeline]).
 * 2. Folders open like a sheet unfolding from its crease ([decorateFolder]); closing reverses it.
 *
 * Stability rules (Alex uses the launcher daily):
 * - Nothing here hides home. No launcher view's alpha or visibility is touched; the dim and the
 *   crease are drawn in the root view's overlay (no layout, no touches), and the only transforms
 *   are a page's rotationY and the icons' translationY, each saved first and put back.
 * - It never runs while a per-screen rebuild has home hidden ([ScreenScope.isHiddenForRebuild]),
 *   nor outside the normal home state, with a folder or popup open, or when animations are off
 *   (animator duration scale 0 / reduced motion) or the switch is off.
 * - Everything is restored on end, on cancel, on pause, and by a hard timeout, and every entry
 *   point is wrapped so an error only skips the animation.
 */
object FoldMotion {

    private const val TAG = "FoldMotion"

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

    /** Restores everything even if the animator never ends (e.g. the window went away). */
    private const val HARD_TIMEOUT_MS = 1200L

    private const val SETTLE_DP = 10f
    private const val CAMERA_DISTANCE_DP = 10000f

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

    /** The last reason the reveal was held back (logged once per change, per unfold). */
    private var lastWait: String? = null

    private val retry: Runnable = Runnable { tryPlay() }

    /** The switch, and the system's animation setting (scale 0 / remove animations). */
    @JvmStatic
    fun isEnabled(context: Context): Boolean = try {
        ValueAnimator.areAnimatorsEnabled() &&
            PreferenceManager.getInstance(context).foldAnimations.get()
    } catch (t: Throwable) {
        false
    }

    // ---- Unfold reveal: signals from the launcher ----

    /** The launcher's device profile changed (Launcher.updateDeviceProfile). */
    @JvmStatic
    fun onDeviceProfile(launcher: Launcher) {
        safely("profile") {
            init(launcher)
            noteScreen(launcher, launcher.deviceProfile?.deviceProperties?.isTablet)
            schedule(launcher)
        }
    }

    /** The launcher finished binding (a fold can rebind the workspace). */
    @JvmStatic
    fun onLauncherBound(launcher: Launcher) {
        safely("bound") {
            boundLauncher = WeakReference(launcher)
            schedule(launcher)
        }
    }

    @JvmStatic
    fun onLauncherResumed(launcher: Launcher) {
        safely("resumed") {
            init(launcher)
            noteScreen(launcher, null)
            schedule(launcher)
        }
    }

    /** Leaving home stops a running reveal and puts everything back at once. */
    @JvmStatic
    fun onLauncherPaused(launcher: Launcher) {
        safely("paused") {
            running?.let { if (it.launcher.get() === launcher) it.finish("paused") }
            armed?.let { if (it.launcher.get() === launcher) disarm() }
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
                        noteScreen(app, null)
                        LawnchairLauncher.instance?.let { schedule(it) }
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
        if (screen == UnfoldTrigger.Screen.COVER) {
            running?.finish("folded")
            disarm()
        }
        if (trigger.onScreen(screen, SystemClock.uptimeMillis())) {
            lastWait = null
            Log.d(TAG, "unfold seen")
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
                return@safely
            }
            val launcher = (LawnchairLauncher.instance as? Launcher) ?: pendingLauncher?.get()
            if (launcher == null || launcher.isDestroyed || launcher.isFinishing) {
                waitFor("no live launcher (recreating)")
                return@safely
            }
            if (!ValueAnimator.areAnimatorsEnabled()) {
                skip("system animations are off (animator duration scale 0 / remove animations)")
                return@safely
            }
            if (!isEnabled(launcher)) {
                skip("Fold animations switch is off")
                return@safely
            }
            val notReady = notReadyReason(launcher)
            if (notReady != null) {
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
            disarm()
            if (!trigger.consume(now)) return@safely
            lastWait = null
            running?.finish("restart")
            running = Running.start(launcher)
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
        private val root: View? = launcher.rootView
        private val listener = ViewTreeObserver.OnDrawListener {
            if (!drawn) {
                drawn = true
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

    /** Why the launcher can't show the reveal yet, or null when it can. */
    private fun notReadyReason(launcher: Launcher): String? {
        if (launcher.isChangingConfigurations) return "launcher is being recreated"
        if (ScreenScope.isHiddenForRebuild()) return "home hidden for a per-screen rebuild"
        if (boundLauncher?.get() !== launcher) {
            val now = SystemClock.uptimeMillis()
            if (seenLauncher?.get() !== launcher) {
                seenLauncher = WeakReference(launcher)
                seenAt = now
            }
            if (now - seenAt < BIND_WAIT_MS) return "waiting for this launcher's first bind"
        }
        if (!launcher.hasBeenResumed()) return "launcher not resumed"
        if (!launcher.isInState(LauncherState.NORMAL)) return "not on the home state"
        if (AbstractFloatingView.getTopOpenView(launcher) != null) return "a folder or popup is open"
        val root = launcher.rootView ?: return "no root view"
        if (!root.isAttachedToWindow || root.width <= 0 || root.height <= 0) return "overlay not attached / root not laid out"
        val density = root.resources.displayMetrics.density
        if (minOf(root.width, root.height) / density < 600f) return "not laid out for the inner screen yet"
        val ws = launcher.workspace ?: return "no workspace"
        if (ws.childCount <= 0 || ws.width <= 0) return "workspace empty"
        return null
    }

    /** One running reveal; [finish] puts every view back exactly as it found it (idempotent). */
    private class Running(
        val launcher: WeakReference<Launcher>,
        private val root: View,
        private val page: View?,
        private val pageRotationY: Float,
        private val pagePivotX: Float,
        private val pagePivotY: Float,
        private val pageCamera: Float,
        private val settleViews: List<Pair<View, Float>>,
        private val settlePx: Float,
        private val drawable: UnfoldDrawable,
    ) {
        private var animator: ValueAnimator? = null
        private var done = false
        private val hardTimeout = Runnable { finish("timeout") }

        fun apply(t: Float) {
            page?.rotationY = pageRotationY - FoldMotionTimeline.pageAngle(t)
            val offset = FoldMotionTimeline.settle(t) * settlePx
            for ((v, base) in settleViews) v.translationY = base + offset
            drawable.progress = t
            drawable.invalidateSelf()
        }

        fun finish(reason: String) {
            if (done) return
            done = true
            handler.removeCallbacks(hardTimeout)
            animator?.let {
                it.removeAllListeners()
                it.removeAllUpdateListeners()
                runCatching { it.cancel() }
            }
            runCatching {
                page?.let {
                    it.rotationY = pageRotationY
                    it.pivotX = pagePivotX
                    it.pivotY = pagePivotY
                    it.cameraDistance = pageCamera
                }
            }
            for ((v, base) in settleViews) runCatching { v.translationY = base }
            runCatching { root.overlay.remove(drawable) }
            if (running === this) running = null
            if (reason != "end") Log.d(TAG, "reveal stopped ($reason)")
        }

        fun run() {
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = FoldMotionTimeline.UNFOLD_DURATION_MS
            a.interpolator = LinearInterpolator() // the curves are in FoldMotionTimeline
            a.addUpdateListener { anim ->
                if (done) return@addUpdateListener
                try {
                    apply(anim.animatedFraction)
                } catch (t: Throwable) {
                    Log.e(TAG, "reveal frame failed", t)
                    finish("error")
                }
            }
            a.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finish("end")
                override fun onAnimationCancel(animation: Animator) = finish("cancel")
            })
            animator = a
            handler.postDelayed(hardTimeout, HARD_TIMEOUT_MS)
            a.start()
        }

        companion object {
            fun start(launcher: Launcher): Running? {
                val root = launcher.rootView ?: return null
                val res = root.resources
                val density = res.displayMetrics.density
                val rtl = Utilities.isRtl(res)
                val ws = launcher.workspace
                val twoPanel = launcher.deviceProfile?.deviceProperties?.isTwoPanels == true
                // Two panels: the left page is the left half, so it really turns about the hinge.
                // One wide page: the turn is drawn in the overlay only (nothing is rotated).
                val page = if (twoPanel && !rtl) ws.getPageAt(ws.currentPage) as? CellLayout else null
                val settle = ArrayList<Pair<View, Float>>()
                val pages = if (twoPanel) listOf(ws.currentPage, ws.currentPage + 1) else listOf(ws.currentPage)
                for (i in pages) {
                    val cl = ws.getPageAt(i) as? CellLayout ?: continue
                    val c = cl.shortcutsAndWidgets ?: continue
                    settle += c to c.translationY
                }
                launcher.hotseat?.shortcutsAndWidgets?.let { settle += it to it.translationY }

                val crease = root.width / 2f
                val drawable = UnfoldDrawable(
                    accent = runCatching { Themes.getColorAccent(launcher) }.getOrDefault(Color.rgb(0x1C, 0x2B, 0x52)),
                    creaseX = crease,
                    density = density,
                    drawPageSweep = page == null,
                    rtl = rtl,
                )
                drawable.setBounds(0, 0, root.width, root.height)

                val r = Running(
                    launcher = WeakReference(launcher),
                    root = root,
                    page = page,
                    pageRotationY = page?.rotationY ?: 0f,
                    pagePivotX = page?.pivotX ?: 0f,
                    pagePivotY = page?.pivotY ?: 0f,
                    pageCamera = page?.cameraDistance ?: 0f,
                    settleViews = settle,
                    settlePx = SETTLE_DP * density,
                    drawable = drawable,
                )
                try {
                    page?.let {
                        it.pivotX = it.width.toFloat() // the hinge side
                        it.pivotY = it.height / 2f
                        it.cameraDistance = CAMERA_DISTANCE_DP * density
                    }
                    root.overlay.add(drawable)
                    r.apply(0f)
                    r.run()
                    Log.d(TAG, "unfold reveal (${if (page != null) "two panels" else "one page"})")
                    return r
                } catch (t: Throwable) {
                    Log.e(TAG, "unfold reveal failed", t)
                    r.finish("error")
                    return null
                }
            }
        }
    }

    /**
     * Drawn over home in the root view's overlay: the dim, the shadow of the turning page (and,
     * with one wide page, the page sweeping in), and the crease line on the hinge.
     */
    private class UnfoldDrawable(
        accent: Int,
        private val creaseX: Float,
        private val density: Float,
        private val drawPageSweep: Boolean,
        private val rtl: Boolean,
    ) : Drawable() {
        var progress = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowHalf = 10f * density
        private val accentOpaque = accent or 0xFF000000.toInt()

        init {
            glow.shader = LinearGradient(
                creaseX - glowHalf, 0f, creaseX + glowHalf, 0f,
                intArrayOf(Color.TRANSPARENT, (accentOpaque and 0x00FFFFFF) or 0x66000000, Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP,
            )
        }

        override fun draw(canvas: Canvas) {
            val t = progress
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            // Dim over all of home
            val scrim = FoldMotionTimeline.scrim(t)
            if (scrim > 0.005f) canvas.drawColor(Color.argb((scrim * 255).toInt(), 0, 0, 0))
            // Shadow on the turning half (the left; the right with RTL)
            val shadow = FoldMotionTimeline.pageShadow(t)
            if (shadow > 0.005f) {
                val a = (shadow * 255).toInt()
                val farX = if (rtl) w else 0f
                fill.shader = LinearGradient(
                    farX, 0f, creaseX, 0f,
                    Color.argb(a, 0, 0, 0), Color.argb(a / 3, 0, 0, 0), Shader.TileMode.CLAMP,
                )
                if (rtl) canvas.drawRect(creaseX, 0f, w, h, fill) else canvas.drawRect(0f, 0f, creaseX, h, fill)
                fill.shader = null
            }
            // One wide page: the part of the half the page hasn't reached yet stays in shade
            if (drawPageSweep) {
                val p = FoldMotionTimeline.pageProgress(t)
                if (p < 0.999f) {
                    fill.color = Color.argb((0.3f * (1f - p) * 255).toInt(), 0, 0, 0)
                    if (rtl) {
                        val edge = creaseX + (w - creaseX) * p
                        canvas.drawRect(edge, 0f, w, h, fill)
                    } else {
                        val edge = creaseX * (1f - p)
                        canvas.drawRect(0f, 0f, edge, h, fill)
                    }
                }
            }
            // Crease on the hinge
            val c = FoldMotionTimeline.creaseAlpha(t)
            if (c > 0.005f) {
                glow.alpha = (c * 255).toInt()
                canvas.drawRect(creaseX - glowHalf, 0f, creaseX + glowHalf, h, glow)
                line.alpha = (c * 255).toInt()
                val half = 1f * density
                canvas.drawRect(creaseX - half, 0f, creaseX + half, h, line)
            }
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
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
