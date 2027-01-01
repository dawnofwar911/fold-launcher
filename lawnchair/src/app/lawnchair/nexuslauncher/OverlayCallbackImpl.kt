package app.lawnchair.nexuslauncher

import android.app.Activity
import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import app.lawnchair.FeedBridge
import app.lawnchair.LawnchairLauncher
import app.lawnchair.feed.FeedGlassExtras
import app.lawnchair.feed.OverlayScrollFrames
import app.lawnchair.preferences.PreferenceChangeListener
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherPrefs
import com.android.systemui.plugins.shared.LauncherOverlayManager
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlay
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlayCallbacks
import com.google.android.libraries.launcherclient.ISerializableScrollCallback
import com.google.android.libraries.launcherclient.LauncherClient
import com.google.android.libraries.launcherclient.LauncherClientCallbacks
import com.google.android.libraries.launcherclient.LauncherClientService
import com.google.android.libraries.launcherclient.StaticInteger

/**
 * Implements [LauncherOverlay] and passes all the corresponding events to [LauncherClient],
 * see [LauncherClientService.setClient].
 *
 * Implements [LauncherClientCallbacks] and sends all the corresponding callbacks to [Launcher].
 */
class OverlayCallbackImpl(private val mLauncher: LawnchairLauncher) :
    LauncherOverlay,
    LauncherClientCallbacks,
    LauncherOverlayManager,
    ISerializableScrollCallback {
    private val mClient: LauncherClient
    private var mFlagsChanged = false
    private var mLauncherOverlayCallbacks: LauncherOverlayCallbacks? = null
    private var mWasOverlayAttached = false
    private var mFlags = 0

    // Origami: home at the full refresh rate while the feed slides, and a log line per slide.
    private val scrollFrames = OverlayScrollFrames(mLauncher)

    // Origami: Glass & blur settings for an overlay feed (FeedGlassExtras), re-sent on change.
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastGlass: String? = null
    private val resendGlass = Runnable {
        val now = FeedGlassExtras.describe(FeedGlassExtras.build(mLauncher))
        if (now != lastGlass) mClient.resendAttach()
    }
    private val glassChanged = PreferenceChangeListener { scheduleGlassResend() }
    private val screenChanged = Runnable { scheduleGlassResend() }
    private val glassPrefs = PreferenceManager.getInstance(mLauncher).let { p ->
        // launcherTheme: the feed's dark/light (glass.dark) follows Origami's theme setting.
        // Texture (GlassKeys v2): glass.texture / glass.texture_intensity.
        listOf(
            p.glassBlurEnabled, p.glassBlurStyle, p.glassBlurRadius, p.launcherTheme,
            p.glassTextureEnabled, p.glassTextureStyle, p.glassTextureIntensity,
        )
    }

    // Origami: glass.dark follows the system night mode when the theme follows the system.
    private val configChanged = object : ComponentCallbacks {
        private var lastNight = mLauncher.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK

        override fun onConfigurationChanged(newConfig: Configuration) {
            val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
            if (night != lastNight) {
                lastNight = night
                scheduleGlassResend()
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    init {
        val prefs = PreferenceManager2.getInstance(mLauncher)
        val enableFeed = prefs.enableFeed.firstCached()
        mClient = LauncherClient(
            mLauncher,
            this,
            StaticInteger((if (enableFeed) 1 else 0) or 2 or 4 or 8),
        )
        mClient.setAttachExtras {
            FeedGlassExtras.build(mLauncher).also { extras ->
                val line = FeedGlassExtras.describe(extras)
                FeedGlassExtras.log(extras, if (lastGlass == null) "attach" else "update")
                lastGlass = line
            }
        }
        // The constructor may already have attached (before the extras were set): send them now.
        mClient.resendAttach()
        glassPrefs.forEach { it.addListener(glassChanged) }
        ScreenScope.addListener(screenChanged)
        mLauncher.registerComponentCallbacks(configChanged)
    }

    /** Origami: coalesces setting changes and the screen switching on fold into one re-send. */
    private fun scheduleGlassResend() {
        mainHandler.removeCallbacks(resendGlass)
        mainHandler.postDelayed(resendGlass, GLASS_RESEND_DELAY_MS)
    }

    fun reconnect() {
        mClient.reconnect()
    }

    fun setEnableFeed(enable: Boolean) {
        // Origami: the flow emits the current value on every create; the client was built with it,
        // so only a real change unbinds and rebinds (each rebind re-attaches the overlay window).
        if (mClient.setEnableFeed(enable)) reconnect()
    }

    override fun onDeviceProvideChanged() {
        mClient.redraw()
        // Origami: a new device profile can mean the other screen (fold), with its own glass values.
        scheduleGlassResend()
    }

    override fun onAttachedToWindow() {
        mClient.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        mClient.onDetachedFromWindow()
    }

    override fun openOverlay() {
        mClient.showOverlay(true)
    }

    override fun hideOverlay(animate: Boolean) {
        mClient.hideOverlay(animate)
    }

    override fun hideOverlay(duration: Int) {
        mClient.hideOverlay(duration)
    }

    fun onActivityCreated(activity: Activity, bundle: Bundle?) = Unit

    override fun onActivityStarted() {
        mClient.onStart()
    }

    override fun onActivityResumed() {
        mClient.onResume()
    }

    override fun onActivityPaused() {
        mClient.onPause()
    }

    override fun onActivityStopped() {
        mClient.onStop()
    }

    fun onActivitySaveInstanceState(activity: Activity, bundle: Bundle) = Unit

    override fun onActivityDestroyed() {
        mainHandler.removeCallbacks(resendGlass)
        glassPrefs.forEach { it.removeListener(glassChanged) }
        ScreenScope.removeListener(screenChanged)
        mLauncher.unregisterComponentCallbacks(configChanged)
        scrollFrames.release()
        mClient.onDestroy()
    }

    override fun onOverlayScrollChanged(progress: Float) {
        lastScrollUptime = android.os.SystemClock.uptimeMillis()
        scrollFrames.onProgress(progress)
        mLauncherOverlayCallbacks?.onOverlayScrollChanged(progress)
    }

    override fun onServiceStateChanged(overlayAttached: Boolean, hotwordActive: Boolean) {
        onServiceStateChanged(overlayAttached)
    }

    override fun onServiceStateChanged(overlayAttached: Boolean) {
        Companion.overlayAttached = overlayAttached
        if (overlayAttached != mWasOverlayAttached) {
            mWasOverlayAttached = overlayAttached
            mLauncher.setLauncherOverlay(if (overlayAttached) this else null)
        }
    }

    override fun onScrollInteractionBegin() {
        mClient.startScroll()
    }

    override fun onScrollInteractionEnd() {
        mClient.endScroll()
    }

    override fun onScrollChange(progress: Float, rtl: Boolean) {
        mClient.setScroll(progress)
    }

    override fun setOverlayCallbacks(callbacks: LauncherOverlayCallbacks?) {
        mLauncherOverlayCallbacks = callbacks
    }

    override fun setPersistentFlags(flags: Int) {
        val newFlags = flags and (8 or 16)
        if (newFlags != mFlags) {
            mFlagsChanged = true
            mFlags = newFlags
            LauncherPrefs.getDevicePrefs(mLauncher).edit().putInt(PREF_PERSIST_FLAGS, newFlags).apply()
        }
    }

    companion object {
        private const val PREF_PERSIST_FLAGS = "pref_persistent_flags"
        private const val GLASS_RESEND_DELAY_MS = 300L

        /** Origami (Developer options › Feed and overlay): whether the feed overlay is bound now. */
        @Volatile
        @JvmStatic
        var overlayAttached = false

        /** Origami (Developer options › Feed and overlay): uptime of the last overlay progress. */
        @Volatile
        @JvmStatic
        var lastScrollUptime = 0L

        fun minusOneAvailable(context: Context): Boolean {
            return FeedBridge.useBridge(context) ||
                context.applicationInfo.flags and
                (ApplicationInfo.FLAG_DEBUGGABLE or ApplicationInfo.FLAG_SYSTEM) != 0
        }
    }
}
