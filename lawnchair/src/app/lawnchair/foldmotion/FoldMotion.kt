package app.lawnchair.foldmotion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Camera
import android.graphics.Canvas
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
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.Reorderable
import com.android.launcher3.ShortcutAndWidgetContainer
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.util.MultiTranslateDelegate
import com.android.launcher3.widget.NavigableAppWidgetHostView
import com.android.launcher3.statemanager.StateManager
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

    /**
     * How long after the screens swap an unfold may still be shown. On the Fold the glass blur
     * recreates the launcher on unfold, and the new Activity's first bind can take well over a
     * second, so the window covers recreate + bind + first drawn frame.
     */
    private const val UNFOLD_WINDOW_MS = 4000L

    /**
     * How long after home's first drawn frame on the inner screen the reveal starts. On the Fold8
     * the inner panel is still in One UI's own screen-on transition for a moment after the
     * window is resized and drawn (14:40 log: OPENED 17.324, resized 17.365, first frame ~17.48),
     * so a start right on that frame spent the tilt where it couldn't be seen.
     */
    private const val DISPLAY_SETTLE_MS = 140L

    /** If the armed frame never draws, check again after this long. */
    private const val DRAW_WAIT_MS = 400L

    /**
     * How long a new launcher Activity is given to finish its first bind (which replaces the
     * workspace pages) before the reveal goes ahead on a real drawn frame alone. A recreate can
     * reuse the bound model without a fresh bind.
     */
    private const val BIND_WAIT_MS = 1500L
    private const val RETRY_MS = 32L

    /**
     * How long the reveal waits for the glass blur's new copy for the inner screen (rendered on a
     * background thread after the window changes size) before it goes ahead anyway. While it
     * runs it holds the glass, so a copy that lands meanwhile is applied after the last frame.
     */
    private const val GLASS_SETTLE_MAX_MS = 900L

    /** The second rest check, after the end's layout pass and the held glass have landed. */
    private const val REST_RECHECK_MS = 500L

    /** Restores everything even if the animator never ends (e.g. the window went away). */
    private const val HARD_TIMEOUT_MS = 1800L

    /** The folder sheet's camera distance (dp). */
    private const val CAMERA_DISTANCE_DP = 10000f

    /** The unfold's camera distance (× density, as the concept: 9000 × density). */
    private const val UNFOLD_CAMERA_DP = 9000f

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

    /** When the reveal started waiting for the glass blur to settle (0 = not waiting). */
    private var glassWaitSince = 0L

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
        running?.let { r -> runCatching { r.finish("touch") } }
    }

    /** The launcher's device profile changed (Launcher.updateDeviceProfile). */
    @JvmStatic
    fun onDeviceProfile(launcher: Launcher) {
        safely("profile") {
            // A new device profile relays home out: a running reveal snaps to rest first
            running?.let { if (it.launcher.get() === launcher) it.finish("profile") }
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
            // A bind can replace the views being moved: put them back first
            running?.let { if (it.launcher.get() === launcher) it.finish("bind") }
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
        if (screen == UnfoldTrigger.Screen.COVER) {
            running?.finish("folded")
            disarm()
        }
        if (trigger.onScreen(screen, SystemClock.uptimeMillis())) {
            lastWait = null
            glassWaitSince = 0L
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
            val notReady = notReadyReason(launcher)
            if (notReady != null) {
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
            val settledFor = now - a.drawnAt
            if (settledFor < DISPLAY_SETTLE_MS) {
                // Drawn: give the panel's own screen-on transition time to finish
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, DISPLAY_SETTLE_MS - settledFor)
                return@safely
            }
            disarm()
            if (!trigger.consume(now)) return@safely
            lastWait = null
            glassWaitSince = 0L
            running?.finish("restart")
            // Reduced motion (animator scale 0 / remove animations): the sheen only, no movement
            running = if (reduced) ReducedSheen.start(launcher) else PaperUnfold.start(launcher)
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
        if (boundLauncher?.get() !== launcher) {
            val now = SystemClock.uptimeMillis()
            if (seenLauncher?.get() !== launcher) {
                seenLauncher = WeakReference(launcher)
                seenAt = now
            }
            if (now - seenAt < BIND_WAIT_MS) return "waiting for this launcher's first bind"
        }
        // Resumed, or started with its window focused / visible: with per-screen settings applied
        // live the launcher stays resumed across the unfold and no onResume comes
        if (!UnfoldHome.isShowingHome(homeState(launcher))) return "launcher not showing home (not started / no window)"
        if (!launcher.isInState(LauncherState.NORMAL)) return "not on the home state"
        if (AbstractFloatingView.getTopOpenView(launcher) != null) return "a folder or popup is open"
        val root = launcher.rootView ?: return "no root view"
        if (!root.isAttachedToWindow || root.width <= 0 || root.height <= 0) return "overlay not attached / root not laid out"
        val density = root.resources.displayMetrics.density
        if (minOf(root.width, root.height) / density < 600f) return "not laid out for the inner screen yet"
        val displayState = runCatching { root.display?.state }.getOrNull()
        if (displayState != null && displayState != Display.STATE_ON) return "inner display not fully on (state $displayState)"
        val ws = launcher.workspace ?: return "no workspace"
        if (ws.childCount <= 0 || ws.width <= 0) return "workspace empty"
        // Last: the glass blur rendering its copy for the new screen (its redraw of every glass
        // surface and the texture upload would land mid-animation)
        val settling = runCatching { HomeBackdrop.current()?.isSettling == true }.getOrDefault(false)
        if (settling) {
            val now = SystemClock.uptimeMillis()
            if (glassWaitSince == 0L) glassWaitSince = now
            if (now - glassWaitSince < GLASS_SETTLE_MAX_MS) return "glass blur still rendering for this screen"
            if (lastWait != GLASS_LATE) {
                Log.d(TAG, "unfold going ahead: glass blur still rendering after $GLASS_SETTLE_MAX_MS ms (held until the end)")
                lastWait = GLASS_LATE
            }
        }
        return null
    }

    private const val GLASS_LATE = "glass late"

    /** A running unfold; [finish] puts every view back exactly as it found it (idempotent). */
    private abstract class Running(val launcher: WeakReference<Launcher>) {
        abstract fun finish(reason: String)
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
    ) {
        /**
         * The pivot's offset from the view's centre: the pivot sits on the hinge line so the page
         * folds as one sheet, but the cascade's scale must be about the icon's own centre, so the
         * shift the scale would cause about that pivot is taken back out.
         */
        val pivotDx = saved.view.pivotX - saved.view.width / 2f
        val pivotDy = saved.view.pivotY - saved.view.height / 2f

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
     * Paper unfold ([UnfoldStyle.PAPER]). Two panels: each visible CellLayout rotates about the
     * hinge (left pivot at its right edge, right pivot at its left edge). One wide page: each item
     * on it gets its own rotation with its pivot on the shared hinge line and page centre, so the
     * page projects as one sheet folding about the hinge; an item across the hinge stays flat.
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
     * - The layers are built in a frame of their own, at the start pose, before the clock starts.
     * - Glass ([HomeBackdrop]) is held while it runs: no redraw of the glass surfaces that move,
     *   a live-wallpaper stream paused, and a new blurred copy that finishes meanwhile is applied
     *   after the last frame. The reveal also waits (up to [GLASS_SETTLE_MAX_MS]) for a copy
     *   still rendering for the new screen before it starts.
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
        private val backdrop: HomeBackdrop?,
        private val probe: FrameProbe?,
        /**
         * Home's frame: root, drag layer, workspace, hotseat, the pages and their item containers
         * (watched for a relayout mid-run, laid out again at the end, and rest-checked).
         */
        private val structure: List<Pair<View, String>>,
    ) : Running(launcher) {
        private var animator: ValueAnimator? = null
        private var done = false
        private var layoutSnapPosted = false

        /**
         * A layout pass that moves or resizes home's frame or a moving item mid-run (inner-screen
         * relayout, a bind or the Glance landing) would leave the start-of-run pivots and bases
         * wrong: everything snaps to its rest at once instead.
         */
        private val layoutListener = View.OnLayoutChangeListener { v, l, t, r, b, ol, ot, or_, ob ->
            if (!done && !layoutSnapPosted && UnfoldRest.boundsChanged(l, t, r, b, ol, ot, or_, ob)) {
                layoutSnapPosted = true
                val why = "layout: ${LauncherRest.name(v, "relaid out")} ${or_ - ol}x${ob - ot}@$ol,$ot -> ${r - l}x${b - t}@$l,$t"
                handler.post { finish(why) }
            }
        }
        private val watched = ArrayList<View>()
        /** Views asked for the high refresh rate while it runs, with what they asked before. */
        private val rateViews = ArrayList<View>()
        private var savedRates = FloatArray(0)
        private val hardTimeout = Runnable { finish("timeout") }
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
                    Piece.Kind.PAGE -> v.rotationY = p.foldSign * angle
                    Piece.Kind.ICON -> {
                        val c = FoldMotionTimeline.iconCascade(t, p.ring, p.row)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = FoldMotionTimeline.scaleFor(c, FoldMotionTimeline.ICON_START_SCALE)
                        val sx = p.saved.baseScaleX
                        val sy = p.saved.baseScaleY
                        v.translationX = p.saved.baseTranslationX + p.towardHinge * FoldMotionTimeline.iconPullDp(p.ring) * density * c -
                            (1f - s) * sx * p.pivotDx
                        v.translationY = p.saved.baseTranslationY - (1f - s) * sy * p.pivotDy
                        v.scaleX = s * sx
                        v.scaleY = s * sy
                    }
                    Piece.Kind.GLANCE -> {
                        val g = FoldMotionTimeline.glance(t)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = FoldMotionTimeline.scaleFor(g, FoldMotionTimeline.GLANCE_START_SCALE)
                        val sx = p.saved.baseScaleX
                        val sy = p.saved.baseScaleY
                        v.translationX = p.saved.baseTranslationX + p.towardHinge * FoldMotionTimeline.GLANCE_PULL_DP * density * g -
                            (1f - s) * sx * p.pivotDx
                        v.translationY = p.saved.baseTranslationY - (1f - s) * sy * p.pivotDy
                        v.scaleX = s * sx
                        v.scaleY = s * sy
                    }
                    Piece.Kind.DOCK -> {
                        val d = FoldMotionTimeline.dock(t, p.ring)
                        v.translationY = p.saved.baseTranslationY + FoldMotionTimeline.DOCK_DROP_DP * density * d
                        val s = FoldMotionTimeline.scaleFor(d, FoldMotionTimeline.DOCK_START_SCALE)
                        v.scaleX = s * p.saved.baseScaleX
                        v.scaleY = s * p.saved.baseScaleY
                    }
                    Piece.Kind.STILL -> Unit
                }
            }
            // Only the overlay redraws (a few gradient rects); the views above only move.
            drawable.progress = t
            drawable.invalidateSelf()
        }

        override fun finish(reason: String) {
            if (done) return
            done = true
            handler.removeCallbacks(hardTimeout)
            runCatching { root.removeCallbacks(startFrame) }
            animator?.let {
                it.removeAllListeners()
                it.removeAllUpdateListeners()
                runCatching { it.cancel() }
            }
            for (v in watched) runCatching { v.removeOnLayoutChangeListener(layoutListener) }
            watched.clear()
            // Every property it wrote goes to Launcher's own rest value now, not a start value
            for (p in pieces) p.saved.restore()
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
            if (running === this) running = null
            if (reason != "end") Log.d(TAG, "unfold snapped to rest ($reason)")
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

        /** Sets everything up at the start pose; the clock starts on the next frame. */
        fun prepare(containers: List<View?>) {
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
            handler.postDelayed(hardTimeout, HARD_TIMEOUT_MS)
            runCatching { requestHighFrameRate(containers) }
            root.overlay.add(drawable)
            apply(0f)
            // This frame builds the layers (a static pose, so a slow one isn't seen as a stutter);
            // the animator's own first frame is the one after it.
            root.postOnAnimation(startFrame)
        }

        private fun startClock() {
            if (done) return
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = FoldMotionTimeline.UNFOLD_DURATION_MS
            a.interpolator = LinearInterpolator() // the curves are in FoldMotionTimeline
            a.addUpdateListener { anim ->
                if (done) return@addUpdateListener
                try {
                    apply(anim.animatedFraction)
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
            runCatching { probe?.startClock() }
            a.start()
        }

        companion object {
            fun start(launcher: Launcher): Running? {
                val setupStart = SystemClock.uptimeMillis()
                val root = launcher.rootView ?: return null
                val res = root.resources
                val dm = res.displayMetrics
                val density = dm.density
                val ws = launcher.workspace ?: return null
                val twoPanel = launcher.deviceProfile?.deviceProperties?.isTwoPanels == true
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
                try {
                    val pageIndices = if (twoPanel) listOf(ws.currentPage, ws.currentPage + 1) else listOf(ws.currentPage)
                    for (i in pageIndices) {
                        val cl = ws.getPageAt(i) as? CellLayout ?: continue
                        val container = cl.shortcutsAndWidgets ?: continue
                        if (cl.width <= 0 || container.width <= 0) continue
                        structure += cl to "page$i"
                        structure += container to "page$i items"
                        val loc = IntArray(2).also { container.getLocationInWindow(it) }
                        // The hinge in the container's own coordinates
                        val hingeX = hinge - (loc[0] - rootLoc[0])
                        val cellW = container.width / cl.countX.coerceAtLeast(1).toFloat()
                        val cellH = container.height / cl.countY.coerceAtLeast(1).toFloat()
                        if (twoPanel) {
                            val clLoc = IntArray(2).also { cl.getLocationInWindow(it) }
                            val left = (clLoc[0] - rootLoc[0]) + cl.width / 2f < hinge
                            val saved = Saved(cl)
                            saved.writesPivot = true
                            cl.pivotX = if (left) cl.width.toFloat() else 0f
                            cl.pivotY = cl.height / 2f
                            cl.cameraDistance = camera
                            val outer = if (left) -cl.width.toFloat() else cl.width.toFloat()
                            // The page itself keeps no layer: its items have their own, and a page
                            // layer would be redrawn every frame as they cascade inside it
                            pieces += Piece(saved, valleySign(outer, cl.height / 2f, camera, dm.densityDpi), Piece.Kind.PAGE, 0f, 0, 0f)
                        }
                        val leftSign = if (twoPanel) 0f else valleySign(-container.width / 2f, container.height / 2f, camera, dm.densityDpi)
                        val rightSign = if (twoPanel) 0f else valleySign(container.width / 2f, container.height / 2f, camera, dm.densityDpi)
                        for (c in 0 until container.childCount) {
                            val child = container.getChildAt(c) ?: continue
                            if (child.visibility != View.VISIBLE || child.width <= 0) continue
                            val cx = child.left + child.width / 2f
                            val spansHinge = child.left < hingeX && child.right > hingeX
                            val onLeft = cx < hingeX
                            val saved = Saved(child)
                            if (spansHinge && !twoPanel) {
                                // Across the hinge: stays flat, only the shading shows
                                pieces += Piece(saved, 0f, Piece.Kind.STILL, 0f, 0, 0f)
                                continue
                            }
                            val sign = if (twoPanel) 0f else if (onLeft) leftSign else rightSign
                            if (!twoPanel) {
                                saved.writesPivot = true
                                child.pivotX = hingeX - child.left
                                child.pivotY = container.height / 2f - child.top
                                child.cameraDistance = camera
                            }
                            val ring = (kotlin.math.abs(cx - hingeX) / cellW - 0.5f).coerceAtLeast(0f)
                            val row = ((child.top + child.height / 2f) / cellH).toInt()
                            val toward = if (onLeft) 1f else -1f
                            val glance = child.javaClass.name.let { it.contains("Smartspace", true) || it.contains("Glance", true) }
                            layer(saved)
                            pieces += Piece(saved, sign, if (glance) Piece.Kind.GLANCE else Piece.Kind.ICON, ring, row, toward)
                        }
                    }
                    // The dock is the spine: it doesn't fold, its icons settle last
                    launcher.hotseat?.shortcutsAndWidgets?.let { dock ->
                        structure += dock to "dock items"
                        val loc = IntArray(2).also { dock.getLocationInWindow(it) }
                        val hingeX = hinge - (loc[0] - rootLoc[0])
                        val half = (dock.width / 2f).coerceAtLeast(1f)
                        for (c in 0 until dock.childCount) {
                            val child = dock.getChildAt(c) ?: continue
                            if (child.visibility != View.VISIBLE) continue
                            val cx = child.left + child.width / 2f
                            val saved = Saved(child)
                            layer(saved)
                            pieces += Piece(saved, 0f, Piece.Kind.DOCK, (kotlin.math.abs(cx - hingeX) / half).coerceIn(0f, 1f), 0, 0f)
                        }
                    }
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
                // Glass surfaces stop following the moving views until the last frame
                val backdrop = runCatching { HomeBackdrop.current()?.takeIf { it.holdForAnimation() } }.getOrNull()
                val label = "paper, ${if (twoPanel) "two panels" else "one page"}, ${pieces.size} pieces, " +
                    "$layers layers" + (if (unlayered > 0) ", $unlayered without (compositor blur)" else "") +
                    (if (backdrop != null) ", glass held" else "")
                val probe = runCatching { FrameProbe.start(launcher, root, label) }.getOrNull()
                val r = PaperUnfold(WeakReference(launcher), root, pieces, density, drawable, stateManager, backdrop, probe, structure)
                try {
                    r.prepare(listOf(ws, launcher.hotseat, launcher.dragLayer))
                    Log.d(TAG, "unfold: $label (setup ${SystemClock.uptimeMillis() - setupStart} ms)")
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
        fun startClock() {
            if (stopped || active) return
            active = true
            startUptime = SystemClock.uptimeMillis()
            Log.d(TAG, "unfold clock start at uptime $startUptime (display ${"%.0f".format(java.util.Locale.US, refreshHz)} Hz, ${FoldMotionTimeline.UNFOLD_DURATION_MS} ms)")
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
        private val ramp = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bloom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            additive()
            shader = gaussian(PERSIMMON)
        }
        private val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            additive()
            shader = gaussian(PAPER)
        }

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            val w = bounds.width().toFloat()
            if (w <= 0f) return
            val c = NAVY and 0x00FFFFFF
            ramp.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(c, c or 0xFF000000.toInt(), c),
                floatArrayOf(0f, (creaseX / w).coerceIn(0f, 1f), 1f),
                Shader.TileMode.CLAMP,
            )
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
            if (r > 0.004f && ramp.shader != null) {
                ramp.alpha = (r * 255).toInt()
                canvas.drawRect(0f, 0f, w, h, ramp)
            }
            // The valley shadow, widening as it fades
            val s = FoldMotionTimeline.creaseShade(t)
            if (s > 0.004f) drawBand(canvas, shade, creaseX, FoldMotionTimeline.creaseWidth(t) * half, s, h)
            // Warm bloom in the crease core
            val bl = FoldMotionTimeline.bloom(t)
            if (bl > 0.004f) drawBand(canvas, bloom, creaseX, 0.05f * half, bl, h)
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
