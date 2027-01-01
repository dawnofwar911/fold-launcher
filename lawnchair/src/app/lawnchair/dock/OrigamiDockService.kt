/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.dock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.lawnchair.LawnchairLauncher
import app.lawnchair.debug.FoldLog
import app.lawnchair.gestures.config.GestureHandlerConfig
import app.lawnchair.gestures.ui.LawnchairShortcutActivity
import com.android.launcher3.util.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Origami Dock (work/dock-design/DESIGN.md, v1): a transient dock over apps on the inner screen,
 * revealed by a short swipe up from a thin strip just above the gesture bar (or from an edge
 * handle). One accessibility service, because only an accessibility service lets a launcher draw
 * over other apps (TYPE_ACCESSIBILITY_OVERLAY, C4) and see app switches.
 *
 * What it uses, and nothing more (C5, C10, §10):
 * - TYPE_WINDOW_STATE_CHANGED package names: the app in front, for Recents and the hide rules
 *   (class names only to tell Origami's own home from its other screens and its overlays).
 * - The window list (getWindows(), FLAG_RETRIEVE_INTERACTIVE_WINDOWS) for window types and bounds
 *   only: keyboard, picture-in-picture, the shade. Never getRoot(), getSource() or
 *   getRootInActiveWindow(): no screen content. Settings › Hide over the keyboard turns it off.
 * No network, no polling, no foreground service, no wakelocks; the dock window exists only while
 * it is open. Logs go to FoldLog under tag OrigamiDock.
 *
 * v2 (build 282, Alex on 281): with the keyboard up the strip becomes a side handle above it
 * (Settings › With the keyboard up); overlays other apps draw are not app switches; the drawer
 * button opens the dock's own drawer ([DockDrawerPanel]); icons drag to board 04's targets
 * ([DockDragView]); split view and pop-up windows go through [DockSplitter] (Shizuku's WMShell
 * command when Origami has Shizuku, launch adjacent, a pop-up when no split appears), each
 * checked on the window list. A touch on the strip that isn't the dock's is replayed in the app
 * underneath ([onTriggerPassThrough], dispatchGesture: the one gesture capability, own touches only).
 */
class OrigamiDockService :
    AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener,
    DockTriggerView.Callbacks,
    DockOverlay.Callbacks,
    DockSplitter.Host {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var sp: SharedPreferences
    private lateinit var overlay: DockOverlay
    private var settings: OrigamiDock.DockSettings? = null
    private var connected = false

    private var trigger: DockTriggerView? = null
    private var triggerRect: DockRect? = null
    private var triggerType: DockTrigger? = null
    private var triggerParams: WindowManager.LayoutParams? = null

    /** A pass-through replay is running: the strip is untouchable until it ends. */
    private var replaying = 0
    private val restoreTrigger = Runnable { setTriggerTouchable(true, "timeout") }

    private var apps = DockAppsSnapshot.EMPTY
    private var mru: List<MruEntry> = emptyList()
    private var foregroundPkg: String? = null
    private var foreground = DockForeground.UNKNOWN

    private var innerScreen = false
    private var screenOn = true
    private var keyguardLocked = false
    private var touchExploration = false
    private var shadeOpen = false
    private var keyboardUp = false
    private var pipUp = false

    /** The keyboard window's top edge (px) while it's up, for the side handle and the dock above it. */
    private var keyboardTop = 0

    /** The last non-zero gesture inset (an immersive app can make it read 0). */
    private var rememberedInset = 0
    private var insetZeroLogged = false
    private var ignoredOverlayLogs = 0
    private lateinit var splitter: DockSplitter
    private lateinit var cover: DockSplitCover
    private var lastReason: DockHideReason? = DockHideReason.DISABLED
    private var imePackages: Set<String> = emptySet()
    private var feedPackage: String? = null
    private val gameCache = HashMap<String, Boolean>()
    private val launchableCache = HashMap<String, Boolean>()

    private var pendingLaunch: String? = null
    private var pendingLaunchAt = 0L
    private val launchCheck = Runnable {
        pendingLaunch?.let { log("launch not confirmed: $it hasn't come to the front after 1.5 s (background start refused?)") }
        pendingLaunch = null
    }
    private val showTrigger = Runnable { ensureTrigger() }

    /** Stage 1: a pair waiting for its first app to come to the front before its split. */
    private var pendingPair: DockPairOpen.Step.Split? = null
    private var pendingPairAt = 0L
    private val pendingPairTimeout = Runnable {
        pendingPair?.let { log("pair: ${it.beside} didn't come to the front in ${DockPairOpen.FIRST_APP_TIMEOUT_MS} ms; ${it.pkg} not opened beside it") }
        pendingPair = null
    }
    private var imeLiveLogged = false
    private val windowRect = Rect()

    private var windowsScanPending = false
    private val windowsScan = Runnable {
        windowsScanPending = false
        if (!connected || settings?.useWindowList != true) return@Runnable
        scanWindows()
        refresh("windows")
    }

    private var toggleListedCache: Boolean? = null
    private var toggleListedAt = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    splitter.cancel("screen off")
                    cover.removeNow("screen off")
                    overlay.removeNow("screen off")
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    keyguardLocked = isKeyguardLocked()
                }
                Intent.ACTION_USER_PRESENT -> keyguardLocked = false
            }
            refresh(intent.action?.substringAfterLast('.')?.lowercase() ?: "screen")
        }
    }

    private val touchExplorationListener = AccessibilityManager.TouchExplorationStateChangeListener { enabled ->
        touchExploration = enabled
        if (enabled) overlay.removeNow("TalkBack on")
        refresh("TalkBack ${if (enabled) "on" else "off"}")
    }

    // ---- lifecycle ----

    override fun onServiceConnected() {
        super.onServiceConnected()
        FoldLog.start(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        sp = OrigamiDock.prefs(this)
        overlay = DockOverlay(this, wm, this)
        splitter = DockSplitter(this)
        cover = DockSplitCover(this, wm) { log(it) }
        settings = OrigamiDock.settings(this)
        sp.registerOnSharedPreferenceChangeListener(this)
        mru = DockRecents.decode(getSharedPreferences(OrigamiDock.MRU_FILE, MODE_PRIVATE).getString(OrigamiDock.MRU_KEY, ""))
        innerScreen = DockHideRules.isInnerScreen(resources.configuration.smallestScreenWidthDp)
        keyguardLocked = isKeyguardLocked()
        screenOn = (getSystemService(POWER_SERVICE) as? android.os.PowerManager)?.isInteractive ?: true
        imePackages = runCatching {
            getSystemService(InputMethodManager::class.java)?.inputMethodList?.map { it.packageName }?.toSet()
        }.getOrNull().orEmpty()
        feedPackage = resolveFeedPackage()
        val am = getSystemService(AccessibilityManager::class.java)
        touchExploration = am?.isTouchExplorationEnabled == true
        am?.addTouchExplorationStateChangeListener(touchExplorationListener)
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        connected = true
        applyServiceInfo()
        val s = settings
        log(
            "service connected: inner=$innerScreen sw=${resources.configuration.smallestScreenWidthDp}dp enabled=${s?.enabled} " +
                "trigger=${s?.trigger?.id} strip=${s?.stripHeightDp}dp/${s?.stripWidthPercent}% hold=${s?.holdToOpen} debugStrip=${s?.debugStrip} " +
                "windowList=${s?.useWindowList} feed=$feedPackage " +
                "recents=${s?.recents} autoHide=${s?.autoHideSeconds}s mru=${mru.size}",
        )
        if (s?.enabled == true) {
            DockApps.load(this) { apps = it }
            seedFromUsage()
        }
        // Shizuku (if Origami has it): start the dock's shell service now, so split view is quick
        log(
            "split/pop-up: ${DockShell.state()}, split with Shizuku ${if (s?.shellSplit == true) "on" else "off (setting)"}${DockSplitter.guard.disabledReason?.let { " but paused: $it" } ?: ""}, " +
                "toggle split ${if (toggleSplitListed()) "listed" else "not listed"} (system actions: ${systemActionIds()}), keyboard: ${s?.keyboardMode?.id}",
        )
        DockSplitter.noTaskMemory.attach(DockNoTask.PrefsStore(this))
        if (s?.enabled == true && DockShell.refreshAvailable()) {
            DockShell.connect()
            runCatching { splitter.prewarmShell() }
        }
        refresh("connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown("service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown("service destroyed")
        super.onDestroy()
    }

    private fun teardown(why: String) {
        if (!connected) return
        connected = false
        log(why)
        runCatching { splitter.cancel(why) }
        main.removeCallbacksAndMessages(null)
        runCatching { overlay.removeNow(why) }
        runCatching { cover.removeNow(why) }
        removeTrigger()
        runCatching { sp.unregisterOnSharedPreferenceChangeListener(this) }
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { getSystemService(AccessibilityManager::class.java)?.removeTouchExplorationStateChangeListener(touchExplorationListener) }
        runCatching { DockShell.disconnect() }
    }

    override fun onInterrupt() = Unit

    /** Events only while the dock is on; the window list only while Hide over the keyboard is on. */
    private fun applyServiceInfo() {
        val s = settings ?: return
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes = when {
            !s.enabled -> 0
            s.useWindowList -> AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
            else -> AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        }
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.notificationTimeout = 100
        info.flags = if (s.enabled && s.useWindowList) AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS else AccessibilityServiceInfo.DEFAULT
        serviceInfo = info
    }

    // ---- settings ----

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (key == null || key == OrigamiDock.KEY_CONSENT) return
        // Developer options shown or hidden switches the trigger strip's debug tint (OrigamiDock.settings)
        if (!key.startsWith("pref_origamiDock") && key != app.lawnchair.debug.DeveloperOptions.KEY_SHOWN) return
        val old = settings
        val s = OrigamiDock.settings(this)
        settings = s
        if (old == null || old.enabled != s.enabled || old.useWindowList != s.useWindowList) {
            applyServiceInfo()
            if (!s.useWindowList || !s.enabled) {
                keyboardUp = false
                pipUp = false
                shadeOpen = false
            }
        }
        if (old?.enabled == true && !s.enabled) {
            // Turned off: forget what it remembered (§10)
            mru = emptyList()
            OrigamiDock.clearRecents(this)
            overlay.removeNow("dock turned off")
            log("dock turned off: recents cleared")
        } else if (old?.enabled != true && s.enabled) {
            log("dock turned on")
            DockApps.load(this) { apps = it }
            seedFromUsage()
        }
        if (old == null || old.trigger != s.trigger || old.stripHeightDp != s.stripHeightDp || old.stripWidthPercent != s.stripWidthPercent ||
            old.debugStrip != s.debugStrip
        ) {
            // A new place or size, or the debug strip (its window watches outside touches): add it again
            removeTrigger()
        }
        trigger?.holdToOpen = DockGesture.holdToOpen(triggerType ?: s.trigger, s.holdToOpen)
        log("setting changed: ${key.removePrefix("pref_origamiDock")}")
        refresh("settings")
    }

    // ---- events ----

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (settings?.enabled != true) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onWindowState(event.packageName?.toString(), event.className?.toString(), event.windowId)
            // Coalesced (build 313 lag pass): One UI sends dozens while a split or launch animates and
            // each scan is a window-list IPC on the launcher's main thread
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> if (settings?.useWindowList == true && !windowsScanPending) {
                windowsScanPending = true
                main.postDelayed(windowsScan, WINDOWS_SCAN_COALESCE_MS)
            }
        }
    }

    private fun onWindowState(pkg: String?, cls: String?, windowId: Int = -1) {
        if (pkg.isNullOrEmpty()) return
        // An overlay another app draws (a Dynamic Island app, Samsung's screen recorder toolbar,
        // another accessibility service) is not an app coming to the front (build 281 logs)
        if (pkg != packageName && pkg != OrigamiDock.SYSTEM_UI && pkg !in OrigamiDock.ONE_UI_HOME && settings?.useWindowList == true) {
            val type = windowTypeOf(windowId)
            if (!DockForegroundRules.countsAsFront(type)) {
                if (ignoredOverlayLogs++ < 40) log("not an app switch: $pkg (window type $type, an overlay); front stays ${foregroundPkg ?: "?"}")
                return
            }
        }
        val kind = when {
            pkg == packageName -> {
                // Origami's own overlays (this dock) and popups are not a screen
                if (cls == null || cls.startsWith("android.widget.") || cls.startsWith("android.view.") || cls.startsWith("app.lawnchair.dock.")) return
                if (isLauncherClass(cls)) DockForeground.ORIGAMI_HOME else DockForeground.ORIGAMI_OTHER
            }
            pkg in OrigamiDock.ONE_UI_HOME -> DockForeground.SYSTEM_RECENTS
            // The feed (Enhanced Feed, Discover) is a window over Origami home: still home
            DockForegroundRules.feedOverHome(pkg, feedPackage, foreground) -> DockForeground.ORIGAMI_HOME
            pkg == OrigamiDock.SYSTEM_UI -> {
                // The shade, the lock screen, volume…: with the window list the scan decides
                if (settings?.useWindowList == true) scanWindows() else shadeOpen = true
                keyguardLocked = isKeyguardLocked()
                refresh("system ui")
                return
            }
            pkg in imePackages -> return
            else -> DockForeground.APP
        }
        if (settings?.useWindowList != true) shadeOpen = false
        keyguardLocked = isKeyguardLocked()
        val changed = pkg != foregroundPkg || kind != foreground
        foregroundPkg = pkg
        foreground = kind
        if (pkg == pendingLaunch) {
            log("launch confirmed: $pkg in front after ${SystemClock.uptimeMillis() - pendingLaunchAt} ms")
            pendingLaunch = null
            main.removeCallbacks(launchCheck)
        }
        if (kind == DockForeground.APP && pkg !in excluded() && isLaunchable(pkg) && mru.firstOrNull()?.pkg != pkg) {
            mru = DockRecents.record(mru, pkg, System.currentTimeMillis())
            saveMru()
        }
        if (changed) splitter.onFrontChanged(pkg, kind == DockForeground.APP, kind == DockForeground.ORIGAMI_HOME)
        if (changed && kind == DockForeground.APP) onPairFront(pkg)
        if (changed) {
            if (kind == DockForeground.ORIGAMI_HOME) feedPackage = resolveFeedPackage()
            log("front: $pkg (${kind.name.lowercase()})")
            if (overlay.isShowing) overlay.hide("app switch to $pkg")
        }
        refresh("app switch")
        if (changed && kind == DockForeground.APP && settings?.handleHint == true) {
            trigger?.flashHint(DockStyle.isReducedMotion(this))
        }
    }

    /** Window types and bounds only (C5): keyboard, picture-in-picture, the shade. */
    private fun scanWindows() {
        val list: List<AccessibilityWindowInfo> = try {
            windows
        } catch (t: Throwable) {
            emptyList()
        }
        val h = screen().height
        var kb = false
        var pip = false
        var shade = false
        var kbTop = 0
        for (w in list) {
            when (w.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> {
                    kb = true
                    w.getBoundsInScreen(windowRect)
                    kbTop = DockKeyboardPlacement.keyboardTop(windowRect.top, windowRect.bottom, h)
                }
                AccessibilityWindowInfo.TYPE_SYSTEM -> {
                    w.getBoundsInScreen(windowRect)
                    if (DockHideRules.looksLikeShade(true, windowRect.height(), h)) shade = true
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && w.isInPictureInPictureMode) pip = true
        }
        if (kb != keyboardUp) log("keyboard ${if (kb) "up (top at $kbTop px)" else "down"}${if (overlay.drawerOpen) " (the dock's drawer search)" else ""}")
        if (pip != pipUp) log("picture-in-picture ${if (pip) "up" else "gone"}")
        if (shade != shadeOpen) log("shade / full-height system window ${if (shade) "open" else "closed"} (${list.size} windows)")
        // The keyboard hides an open dock only when it isn't the dock's own (drawer search) and the
        // strip hides with it (With the keyboard up › Hide)
        if (kb && !keyboardUp && overlay.isShowing && !overlay.drawerOpen && settings?.keyboardMode == DockKeyboardMode.HIDE) overlay.hide("keyboard appeared")
        val keyboardMoved = kb != keyboardUp || (kb && kbTop != keyboardTop)
        keyboardUp = kb
        keyboardTop = if (kb) kbTop else 0
        pipUp = pip
        shadeOpen = shade
        // Stage 1: an open dock follows the keyboard (up with it, back down when it closes)
        if (keyboardMoved && overlay.isShowing) overlay.followKeyboard(dockScreen(), if (kb) "keyboard up, top at $kbTop px" else "keyboard closed")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!connected) return
        val inner = DockHideRules.isInnerScreen(newConfig.smallestScreenWidthDp)
        if (inner != innerScreen) log("screen: ${if (inner) "inner" else "cover"} (sw=${newConfig.smallestScreenWidthDp}dp)")
        innerScreen = inner
        if (!inner) {
            overlay.removeNow("folded")
            removeTrigger()
        } else {
            // Rotation or a size change: place the trigger again, lay an open dock out again
            removeTrigger()
            if (overlay.isOpen) overlay.relayout(content(), dockScreen(), DockStyle.from(this))
        }
        refresh("configuration")
    }

    // ---- hide rules and the trigger ----

    private fun refresh(why: String) {
        if (!connected) return
        val s = settings ?: return
        val game = foreground == DockForeground.APP && s.hideFullscreen && foregroundPkg?.let { isGame(it) } == true
        val signals = DockSignals(
            enabled = s.enabled,
            innerScreen = innerScreen,
            screenOn = screenOn,
            keyguardLocked = keyguardLocked,
            touchExploration = touchExploration,
            foreground = foreground,
            shadeOpen = shadeOpen,
            keyboardUp = keyboardUp,
            pipUp = pipUp,
            useWindowList = s.useWindowList,
            hideInGames = s.hideFullscreen,
            foregroundIsGame = game,
            keyboardHandle = s.keyboardMode == DockKeyboardMode.HANDLE,
            drawerOpen = overlay.drawerOpen,
        )
        val reason = DockHideRules.reason(signals)
        if (reason == lastReason) {
            // Still showing: the keyboard may have moved the trigger (side handle) or let it back
            if (reason == null) ensureTrigger()
            return
        }
        val delay = DockHideRules.showDelayMs(lastReason, reason)
        log(if (reason == null) "show strip ($why${if (delay > 0) ", in $delay ms" else ""})" else "hide strip: ${reason.log} ($why)")
        lastReason = reason
        main.removeCallbacks(showTrigger)
        if (reason != null) {
            removeTrigger()
            if (overlay.isShowing) {
                when (reason) {
                    DockHideReason.DISABLED, DockHideReason.FOLDED, DockHideReason.SCREEN_OFF, DockHideReason.TALKBACK -> overlay.removeNow(reason.log)
                    else -> overlay.hide(reason.log)
                }
            }
        } else if (delay > 0) {
            main.postDelayed(showTrigger, delay)
        } else {
            ensureTrigger()
        }
    }

    /** The screen the trigger and dock are placed on, with the gesture inset read live (C1). */
    private fun screen(): DockScreen {
        val density = resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val m = wm.currentWindowMetrics
            val b = m.bounds
            val insets = m.windowInsets
            val gestures = insets.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom
            val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            val read = max(gestures, nav)
            if (read > 0) {
                rememberedInset = read
                insetZeroLogged = false
            } else if (!insetZeroLogged) {
                insetZeroLogged = true
                log("gesture inset reads 0 (bars hidden by an immersive app?): keeping $rememberedInset px")
            }
            return DockScreen(b.width(), b.height(), density, DockInsets.effective(read, rememberedInset))
        }
        val dm = resources.displayMetrics
        return DockScreen(dm.widthPixels, dm.heightPixels, density, (48 * density).roundToInt())
    }

    /** Where the dock opens: above the keyboard while it's up with the side handle, else above the gesture bar. */
    private fun dockScreen(): DockScreen {
        val sc = screen()
        val s = settings ?: return sc
        val inset = DockImeFollow.inset(keyboardUp, keyboardTop, sc.height, sc.gestureInsetPx, s.keyboardMode == DockKeyboardMode.HANDLE, overlay.drawerOpen)
        return if (inset == sc.gestureInsetPx) sc else sc.copy(gestureInsetPx = inset)
    }

    /** The trigger in use now: the side handle above the keyboard, or the one in Settings. */
    private fun effectiveTrigger(s: OrigamiDock.DockSettings): DockTrigger =
        if (keyboardUp && keyboardTop > 0 && s.keyboardMode == DockKeyboardMode.HANDLE && s.useWindowList) DockKeyboardPlacement.handleTrigger(s.trigger) else s.trigger

    private fun ensureTrigger() {
        val s = settings ?: return
        if (!connected || DockHideRules.reason(currentSignalsForShow()) != null) return
        val sc = screen()
        val type = effectiveTrigger(s)
        val overKeyboard = type != s.trigger
        val rect = if (overKeyboard) {
            DockKeyboardPlacement.handleRect(s.trigger, sc.width, sc.density, keyboardTop)
        } else {
            DockGeometry.triggerRect(s.trigger, sc.width, sc.height, sc.density, sc.gestureInsetPx, s.stripHeightDp, s.stripWidthPercent)
        }
        val existing = trigger
        val how = DockTriggerMove.how(if (existing != null) triggerRect else null, if (existing != null) triggerType else null, rect, type)
        if (how == DockTriggerMove.How.SAME) return
        if (how != DockTriggerMove.How.ADD) {
            DockPositionLog.d(DockTriggerMove.describe(how, triggerRect, triggerType, rect, type, DockTriggerMove.reason(triggerType, type, overKeyboard, keyboardTop)))
        }
        // A new kind of place (bottom strip <-> side handle) or a sideways move: off and on again,
        // never moved, so Android's window move animation can't slide it across the screen (the
        // hint pill floated diagonally over the keyboard right after an app switch)
        if (how == DockTriggerMove.How.READD && existing != null) {
            existing.cancelHint()
            runCatching { wm.removeViewImmediate(existing) }
        }
        val view = existing ?: DockTriggerView(this, this)
        view.trigger = type
        view.hintColor = DockStyle.from(this).hint
        view.holdToOpen = DockGesture.holdToOpen(type, s.holdToOpen)
        view.debugTint = s.debugStrip
        val params = DockOverlay.overlayParams(rect.width, rect.height, touchable = true).apply {
            // The trigger takes no outside touches (only the dock watches them), except with
            // Developer options › Show trigger strip: then it counts them, to tell a finger that
            // missed the strip from a strip that gets nothing
            if (!s.debugStrip) flags = flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
            // A pass-through replay is landing on the app: stay untouchable until it ends
            if (replaying > 0) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = rect.left
            y = rect.top
            title = "OrigamiDockTrigger"
        }
        try {
            if (existing == null || how == DockTriggerMove.How.READD) wm.addView(view, params) else wm.updateViewLayout(view, params)
            trigger = view
            triggerRect = rect
            triggerType = type
            triggerParams = params
            val insetDp = sc.gestureInsetPx / sc.density
            log(
                "strip ${type.id}${if (overKeyboard) " (side handle above the keyboard, top at $keyboardTop px)" else ""}: [${rect.left},${rect.top}][${rect.right},${rect.bottom}] px (${rect.width}×${rect.height}), " +
                    "gesture inset ${sc.gestureInsetPx} px = ${"%.1f".format(insetDp)} dp, screen ${sc.width}×${sc.height} px @${sc.density}, " +
                    "flags=0x${Integer.toHexString(params.flags)} hold=${view.holdToOpen} debug=${s.debugStrip}",
            )
            view.post {
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                val placed = loc[0] == rect.left && loc[1] == rect.top && view.width == rect.width && view.height == rect.height
                log(
                    "strip laid out ${view.width}×${view.height} at ${loc[0]},${loc[1]}" +
                        (if (placed) "" else " (asked ${rect.width}×${rect.height} at ${rect.left},${rect.top})"),
                )
            }
        } catch (t: Throwable) {
            Log.w(OrigamiDock.TAG, "trigger window not added", t)
            trigger = null
        }
    }

    /** The current signals (ensureTrigger re-checks them; the delayed keyboard return may be stale). */
    private fun currentSignalsForShow(): DockSignals {
        val s = settings!!
        return DockSignals(
            enabled = s.enabled, innerScreen = innerScreen, screenOn = screenOn, keyguardLocked = keyguardLocked,
            touchExploration = touchExploration, foreground = foreground, shadeOpen = shadeOpen, keyboardUp = keyboardUp,
            pipUp = pipUp, useWindowList = s.useWindowList, hideInGames = s.hideFullscreen,
            foregroundIsGame = foreground == DockForeground.APP && s.hideFullscreen && foregroundPkg?.let { isGame(it) } == true,
            keyboardHandle = s.keyboardMode == DockKeyboardMode.HANDLE, drawerOpen = overlay.drawerOpen,
        )
    }

    private fun removeTrigger() {
        val t = trigger ?: return
        trigger = null
        triggerRect = null
        triggerType = null
        triggerParams = null
        replaying = 0
        main.removeCallbacks(restoreTrigger)
        log("strip removed: touches ${t.touchSummary()}${if (settings?.debugStrip == true) "" else " (outside touches counted only with Show trigger strip)"}")
        runCatching { wm.removeViewImmediate(t) }
    }

    // ---- trigger callbacks ----

    override fun onTriggerDown() {
        // Read the dock's apps fresh for this reveal (model thread; the reveal uses the last copy
        // if this one isn't back yet)
        DockApps.load(this) { apps = it }
    }

    override fun onRevealStart() {
        log("trigger: reveal (${settings?.trigger?.id})")
        splitter.cancel("dock opened again")
        overlay.begin(content(), dockScreen(), DockStyle.from(this))
        refreshRunning()
        // Split with Shizuku: shell service and WMShell's help ready before the drop
        runCatching { splitter.warmUp() }
    }

    override fun onRevealFollow(travelDp: Float) = overlay.follow(travelDp)

    override fun onRevealEnd(commit: Boolean, velocityDpPerS: Float, travelDp: Float) {
        log("trigger: release ${"%.0f".format(travelDp)} dp, ${"%.0f".format(velocityDpPerS)} dp/s -> ${if (commit) "open" else "cancel"}")
        overlay.release(commit, velocityDpPerS)
    }

    override fun onTriggerHold(heldMs: Long) {
        log("trigger: hold ${heldMs} ms -> open (${settings?.trigger?.id})")
        overlay.begin(content(), dockScreen(), DockStyle.from(this))
        refreshRunning()
        overlay.release(true, 0f)
    }

    /**
     * Tap pass-through (Alex, build 281: the strip sat over Hark's "Message Hark" box and swallowed
     * taps). The touch is replayed in the app with dispatchGesture at the same place, for the same
     * time (a long-press when the finger stayed still that long), or along the same path (a
     * sideways or downward move). The strip is made untouchable while the replay runs so the
     * injected touch lands on the app, then made touchable again.
     */
    override fun onTriggerPassThrough(kind: DockTriggerGesture.PassKind, path: FloatArray, durationMs: Long) {
        if (path.size < 2) return
        val t = trigger ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val longPress = android.view.ViewConfiguration.getLongPressTimeout().toLong()
        val ms = DockPassThrough.replayMs(kind, durationMs, longPress)
        val x = path[0]
        val y = path[1]
        val stroke = android.graphics.Path().apply {
            moveTo(x, y)
            if (kind == DockTriggerGesture.PassKind.STROKE) {
                val pts = DockPassThrough.thin((0 until path.size / 2).toList())
                pts.drop(1).forEach { i -> lineTo(path[2 * i], path[2 * i + 1]) }
            }
        }
        setTriggerTouchable(false, "replay")
        // One frame or two for the window change to reach input before the replayed touch
        main.postDelayed({
            if (trigger !== t) return@postDelayed
            val gesture = android.accessibilityservice.GestureDescription.Builder()
                .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(stroke, 0L, ms))
                .build()
            val ok = runCatching {
                dispatchGesture(
                    gesture,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                            setTriggerTouchable(true, "done")
                        }

                        override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                            log("pass-through ${kind.name.lowercase()} at ${x.roundToInt()},${y.roundToInt()} cancelled by the system")
                            setTriggerTouchable(true, "cancelled")
                        }
                    },
                    main,
                )
            }.getOrElse {
                log("pass-through refused: ${it.javaClass.simpleName}: ${it.message}")
                false
            }
            if (ok) {
                val what = when (kind) {
                    DockTriggerGesture.PassKind.TAP -> "tap"
                    DockTriggerGesture.PassKind.LONG_PRESS -> "long-press"
                    DockTriggerGesture.PassKind.STROKE -> "swipe (${path.size / 2} points)"
                }
                log("$what passed through at ${x.roundToInt()},${y.roundToInt()} px (${ms} ms, finger ${durationMs} ms)")
            } else {
                log("pass-through not dispatched (no gesture capability? turn Origami Dock off and on in Accessibility once)")
                setTriggerTouchable(true, "not dispatched")
            }
        }, 34L)
        // Never leave the strip untouchable
        main.removeCallbacks(restoreTrigger)
        main.postDelayed(restoreTrigger, ms + 1500L)
    }

    /** The strip's FLAG_NOT_TOUCHABLE while a pass-through replays (counted: replays can overlap). */
    private fun setTriggerTouchable(touchable: Boolean, why: String) {
        replaying = if (touchable) 0 else replaying + 1
        val t = trigger ?: return
        val p = triggerParams ?: return
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val want = if (touchable) p.flags and flag.inv() else p.flags or flag
        if (want == p.flags) return
        p.flags = want
        runCatching { wm.updateViewLayout(t, p) }.onFailure { log("strip touchable=$touchable not applied ($why): ${it.javaClass.simpleName}") }
        if (touchable) main.removeCallbacks(restoreTrigger)
    }

    override fun onTriggerAbandon(why: String) = log("trigger: not the reveal: $why")

    private fun excluded(): Set<String> = buildSet {
        add(packageName)
        addAll(OrigamiDock.ONE_UI_HOME)
        add(OrigamiDock.SYSTEM_UI)
        addAll(imePackages)
    }

    private fun content(): DockContent {
        val s = settings!!
        val sc = screen()
        val snapshot = apps
        val visible = DockRecents.visible(mru, currentPackage(), snapshot.pinnedPackages, excluded(), { it in snapshot.apps }, s.recents)
        // Stage 1: saved pairs sit after the pinned apps (same group, same slot size)
        val pairs = OrigamiDock.pairs(this).mapNotNull { p ->
            val l = snapshot.apps[p.left] ?: return@mapNotNull null
            val r = snapshot.apps[p.right] ?: return@mapNotNull null
            DockPairEntry(p, l, r)
        }
        val layout = DockLayout.fit(sc.widthDp, s.drawerButton, snapshot.pinned.size + pairs.size, s.recents, visible.size)
        if (layout.pinnedDropped > 0) log("${layout.pinnedDropped} pinned apps or pairs don't fit on a ${"%.0f".format(sc.widthDp)} dp screen")
        val pinned = snapshot.pinned.take(layout.pinned)
        return DockContent(
            drawerButton = layout.drawerButton,
            pinned = pinned,
            recents = visible.take(layout.recents).mapNotNull { snapshot.apps[it] },
            recentsPlaceholder = layout.recentsPlaceholder,
            widthDp = layout.widthDp,
            pairs = pairs.take(maxOf(0, layout.pinned - pinned.size)),
        )
    }

    // ---- dock callbacks ----

    override fun onLaunch(app: DockApp) {
        val la = getSystemService(LauncherApps::class.java)
        try {
            checkNotNull(la) { "no LauncherApps" }
            // NEW_TASK | RESET_TASK_IF_NEEDED: a running app's task comes to the front (§6.1)
            la.startMainActivity(app.component, app.user, null, null)
            log("launch ${app.pkg} (${if (app.user == Process.myUserHandle()) "main" else "other"} profile)")
        } catch (t: Throwable) {
            log("launch ${app.pkg} through LauncherApps failed (${t.javaClass.simpleName}), trying startActivity")
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                )
            }.onFailure { log("launch ${app.pkg} refused: ${it.javaClass.simpleName}: ${it.message}") }
        }
        pendingLaunch = app.pkg
        pendingLaunchAt = SystemClock.uptimeMillis()
        main.removeCallbacks(launchCheck)
        main.postDelayed(launchCheck, 1500)
    }

    override fun onOpenDrawer() {
        // v1 (Q4): Origami's home comes to the front with its drawer open
        runCatching {
            startActivity(
                Intent(this, LawnchairLauncher::class.java)
                    .setAction(LawnchairShortcutActivity.START_ACTION)
                    .putExtra(LawnchairShortcutActivity.EXTRA_HANDLER, GestureHandlerConfig.toString(GestureHandlerConfig.OpenAppDrawer))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }.onFailure { log("drawer button: launcher not started (${it.javaClass.simpleName})") }
    }

    /** Menu › Open in split view: the right half (C7), through [DockSplitter]. */
    override fun onSplit(app: DockApp) = splitter.split(app, DockSplitSide.RIGHT, splitOnScreen())

    override fun onPopup(app: DockApp) = splitter.popup(app)

    override fun onDrop(app: DockApp, target: DockDropTarget) {
        when (target) {
            DockDropTarget.FULL_SCREEN -> onLaunch(app)
            DockDropTarget.LEFT, DockDropTarget.RIGHT -> splitter.split(app, DockDragRules.sideOf(target)!!, splitOnScreen())
            DockDropTarget.POPUP -> splitter.popup(app)
            DockDropTarget.CANCEL -> Unit
        }
    }

    override fun drawerApps(): List<DockApp> = apps.drawer

    override fun onDrawerChanged(open: Boolean) {
        // Posted: the overlay is in the middle of opening or removing its windows
        main.post {
            refresh(if (open) "drawer open" else "drawer closed")
            // The drawer takes the keyboard from the app (it's focusable): the dock drops back down
            if (overlay.isShowing) overlay.followKeyboard(dockScreen(), if (open) "drawer open" else "drawer closed")
        }
    }

    override fun popupAvailable(): Boolean = DockShell.availableCached()

    override fun coverOn(): Boolean = settings?.splitCover != false

    override fun showCover(app: DockApp, keepPkg: String, side: DockSplitSide, onShown: (Boolean) -> Unit) {
        if (!connected || !screenOn) return onShown(false)
        val dropped = DockSplitCover.Half(copyOf(app.icon), app.label, dropped = true)
        val kept = apps.apps[keepPkg]?.let { DockSplitCover.Half(copyOf(it.icon), it.label, dropped = false) } ?: runCatching {
            val info = packageManager.getApplicationInfo(keepPkg, 0)
            DockSplitCover.Half(packageManager.getApplicationIcon(info), packageManager.getApplicationLabel(info), dropped = false)
        }.getOrElse { DockSplitCover.Half(null, keepPkg, dropped = false) }
        val (left, right) = if (side == DockSplitSide.LEFT) dropped to kept else kept to dropped
        val sc = screen()
        cover.show(left, right, sc.width, sc.height, DockStyle.from(this), "${app.pkg} to the ${side.name.lowercase()} of $keepPkg", onShown)
    }

    override fun liftCover(why: String) = cover.lift(why)

    /** A drawable of its own for the cover (the dock's icons share theirs with its views). */
    private fun copyOf(d: android.graphics.drawable.Drawable?): android.graphics.drawable.Drawable? =
        d?.constantState?.newDrawable(resources)?.mutate() ?: d

    override fun onDragStarted(app: DockApp) = splitter.prefetch("drag of ${app.pkg}")

    override fun onDragRefused(app: DockApp, why: String) {
        log("drag refused: ${app.pkg}: $why")
        toast(why)
    }

    /** The left half is only reliable with Split with Shizuku (moveToSideStage takes the side); adjacent opens on the right (C7). */
    override fun leftReliable(): Boolean = shellSplitAllowed() && DockSplitter.guard.disabledReason == null

    // ---- DockSplitter.Host ----

    override fun windowBoxes(packages: Boolean): List<DockWindowBox> {
        if (settings?.useWindowList != true) return emptyList()
        return try {
            windows.map { w ->
                w.getBoundsInScreen(windowRect)
                val pkg = if (packages && w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    runCatching { w.root?.packageName?.toString() }.getOrNull()
                } else {
                    null
                }
                DockWindowBox(w.type, DockRect(windowRect.left, windowRect.top, windowRect.right, windowRect.bottom), pkg)
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    override fun windowListOn(): Boolean = settings?.useWindowList == true

    override fun screenWidth(): Int = screen().width

    override fun screenHeight(): Int = screen().height

    override fun frontPackage(): String? = foregroundPkg

    override fun startActivityFromService(intent: Intent, options: Bundle?) {
        if (options != null) startActivity(intent, options) else startActivity(intent)
    }

    override fun launchNormally(app: DockApp) = onLaunch(app)

    override fun launchIntentFor(pkg: String): Intent? = runCatching { packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()

    override fun shellSplitAllowed(): Boolean = settings?.shellSplit == true && DockShell.availableCached()

    override fun shellSplitOn(): Boolean = settings?.shellSplit == true

    /** Cached for a minute (a binder call; the system's action list doesn't change mid-drag). */
    override fun toggleSplitListed(): Boolean {
        val now = SystemClock.uptimeMillis()
        toggleListedCache?.takeIf { now - toggleListedAt < 60_000L }?.let { return it }
        val v = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { systemActions.any { it.id == DockSplitPlan.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN } }.getOrDefault(false)
        toggleListedCache = v
        toggleListedAt = now
        return v
    }

    override fun performToggleSplit(): Boolean = performGlobalAction(DockSplitPlan.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)

    /** The ids of the system actions the system offers right now, for the log. */
    private fun systemActionIds(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { systemActions.map { it.id }.sorted().joinToString(",") }.getOrDefault("?")
    } else {
        "n/a"
    }

    override fun toast(message: String) {
        main.post { runCatching { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() } }
    }

    override fun onAppInfo(app: DockApp) {
        runCatching { getSystemService(LauncherApps::class.java)!!.startAppDetailsActivity(app.component, app.user, null, null) }
            .onFailure { log("app info: ${app.pkg} not opened (${it.javaClass.simpleName})") }
    }

    override fun currentPackage(): String? = foregroundPkg.takeIf { foreground == DockForeground.APP }

    /**
     * The app a split goes beside: any app, and Origami's own Settings too (build 307 split
     * Settings | Spark, but logged "to the right of ?" and once found no task to move).
     */
    private fun splitOnScreen(): String? = foregroundPkg.takeIf { foreground == DockForeground.APP || foreground == DockForeground.ORIGAMI_OTHER }

    /** Origami Dock › Haptics and Android's touch feedback setting (Settings › Sounds and vibration). */
    override fun hapticsOn(): Boolean {
        val system = runCatching { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED) }.getOrNull()
        return DockHaptics.allowed(settings?.haptics != false, system)
    }

    // ---- stage 1: pairs, running dots, keyboard ----

    override fun showMessage(message: String) = toast(message)

    override fun onImeProgress(imeBottomPx: Int) {
        val s = settings ?: return
        if (!imeLiveLogged) {
            imeLiveLogged = true
            log("keyboard: the dock window gets the keyboard's animation (IME insets), following it live")
        }
        val sc = screen()
        overlay.followKeyboardLive(DockImeFollow.liveInset(imeBottomPx, sc.gestureInsetPx, s.keyboardMode == DockKeyboardMode.HANDLE, overlay.drawerOpen))
    }

    /** The two halves of the split on screen, by package (window list; null when it isn't a split). */
    private fun splitHalves(): Pair<String?, String?>? {
        val boxes = windowBoxes(packages = true)
        val w = screen().width
        val h = screen().height
        if (DockSplitCheck.result(boxes, w, h) != DockWindowsResult.SPLIT) return null
        return DockSplitCheck.packageOnSide(boxes, DockSplitSide.LEFT, w, h) to DockSplitCheck.packageOnSide(boxes, DockSplitSide.RIGHT, w, h)
    }

    private fun pairOnScreen(): DockPair? {
        val (l, r) = splitHalves() ?: return null
        return DockPairs.fromSplit(l, r, excluded())?.takeIf { it.left in apps.apps && it.right in apps.apps }
    }

    override fun canSavePair(): Boolean = pairOnScreen() != null

    override fun onSavePair(): String {
        val pair = pairOnScreen() ?: return getString(com.android.launcher3.R.string.origami_dock_save_pair_none)
        val next = DockPairs.add(OrigamiDock.pairs(this), pair) ?: return getString(com.android.launcher3.R.string.origami_dock_save_pair_none)
        OrigamiDock.setPairs(this, next)
        log("pair saved: ${pair.id} (${next.size} pairs)")
        // Posted: this runs inside a touch on the dock's own window
        main.post {
            if (overlay.isOpen) overlay.relayout(content(), dockScreen(), DockStyle.from(this))
            refreshRunning()
        }
        val l = apps.apps[pair.left]?.label ?: pair.left
        val r = apps.apps[pair.right]?.label ?: pair.right
        return getString(com.android.launcher3.R.string.origami_dock_pair_saved, l, r)
    }

    override fun onRemovePair(pair: DockPair) {
        OrigamiDock.setPairs(this, DockPairs.remove(OrigamiDock.pairs(this), pair.id))
        log("pair removed: ${pair.id}")
        // Posted: this runs inside a touch on the dock's own window
        main.post {
            if (overlay.isOpen) overlay.relayout(content(), dockScreen(), DockStyle.from(this))
            refreshRunning()
        }
    }

    /** Opens a pair through the existing split route (Shizuku's WMShell way, or its fallbacks). */
    override fun onOpenPair(pair: DockPair) {
        val l = apps.apps[pair.left]
        val r = apps.apps[pair.right]
        if (l == null || r == null) {
            log("pair: ${pair.id}: an app isn't installed any more")
            toast(getString(com.android.launcher3.R.string.origami_dock_pair_missing))
            return
        }
        val halves = splitHalves()
        val step = DockPairOpen.plan(pair, splitOnScreen(), halves?.first, halves?.second)
        log("pair: ${pair.id}: front ${splitOnScreen() ?: "?"}, split ${halves?.let { "${it.first} | ${it.second}" } ?: "none"} -> $step")
        when (step) {
            is DockPairOpen.Step.AlreadyOpen -> Unit
            is DockPairOpen.Step.Split -> runPairSplit(step)
            is DockPairOpen.Step.LaunchThenSplit -> {
                pendingPair = step.then
                pendingPairAt = SystemClock.uptimeMillis()
                main.removeCallbacks(pendingPairTimeout)
                main.postDelayed(pendingPairTimeout, DockPairOpen.FIRST_APP_TIMEOUT_MS)
                onLaunch(l.takeIf { it.pkg == step.first } ?: r)
            }
        }
    }

    private fun runPairSplit(step: DockPairOpen.Step.Split) {
        val app = apps.apps[step.pkg] ?: return
        splitter.split(app, step.side, step.beside)
    }

    /** The first app of a pair came to the front: the second follows into the split. */
    private fun onPairFront(pkg: String) {
        val step = pendingPair ?: return
        if (pkg != step.beside) return
        pendingPair = null
        main.removeCallbacks(pendingPairTimeout)
        log("pair: ${step.beside} in front after ${SystemClock.uptimeMillis() - pendingPairAt} ms; ${step.pkg} to the ${step.side.name.lowercase()} in ${DockPairOpen.SETTLE_MS} ms")
        main.postDelayed({ if (foregroundPkg == step.beside) runPairSplit(step) }, DockPairOpen.SETTLE_MS)
    }

    /**
     * Running dots: the app in front at once; with Shizuku, the task list (read-only, off the
     * split worker) adds every app that has a task and the visible ones (both halves of a split).
     */
    private fun refreshRunning() {
        if (!overlay.isShowing) return
        val homes = OrigamiDock.ONE_UI_HOME + packageName
        val front = setOfNotNull(currentPackage())
        val pkgs = HashSet<String>().apply {
            apps.pinned.forEach { add(it.pkg) }
            mru.forEach { add(it.pkg) }
            OrigamiDock.pairs(this@OrigamiDockService).forEach { add(it.left); add(it.right) }
        }
        overlay.setRunning(DockRunning.states(pkgs, emptyList(), front, homes))
        splitter.readTasksForDots { tasks ->
            main.post {
                if (!overlay.isShowing) return@post
                overlay.setRunning(DockRunning.states(pkgs, tasks, front, homes))
            }
        }
    }

    override fun autoHideMs(): Long? = DockAutoHide.delayMs(settings?.autoHideSeconds ?: DockAutoHide.DEFAULT_SECONDS)

    override fun log(message: String) {
        Log.d(OrigamiDock.TAG, message)
    }

    // ---- helpers ----

    /** The type of the window with [id] in the window list, or null when it isn't there (yet). */
    private fun windowTypeOf(id: Int): Int? {
        if (id < 0) return null
        return try {
            windows.firstOrNull { it.id == id }?.type
        } catch (t: Throwable) {
            null
        }
    }

    private fun isLauncherClass(cls: String): Boolean =
        cls == LawnchairLauncher::class.java.name || cls.endsWith(".LauncherEntryActivity") || cls.endsWith("Launcher")

    private fun resolveFeedPackage(): String? = runCatching {
        app.lawnchair.FeedBridge.getInstance(this).resolveBridge()?.packageName
    }.getOrNull()

    private fun isKeyguardLocked(): Boolean = runCatching { getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true }.getOrDefault(false)

    private fun isGame(pkg: String): Boolean = gameCache.getOrPut(pkg) {
        runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            @Suppress("DEPRECATION")
            val flagged = info.flags and ApplicationInfo.FLAG_IS_GAME != 0
            flagged || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.category == ApplicationInfo.CATEGORY_GAME)
        }.getOrDefault(false)
    }

    private fun isLaunchable(pkg: String): Boolean = launchableCache.getOrPut(pkg) {
        runCatching { getSystemService(LauncherApps::class.java)!!.getActivityList(pkg, Process.myUserHandle()).isNotEmpty() }.getOrDefault(false)
    }

    private fun saveMru() {
        getSharedPreferences(OrigamiDock.MRU_FILE, MODE_PRIVATE).edit().putString(OrigamiDock.MRU_KEY, DockRecents.encode(mru)).apply()
    }

    /** Usage access (optional): the last 24 h of resumed apps, read once per connect (§10). */
    private fun seedFromUsage() {
        if (!OrigamiDock.hasUsageAccess(this)) return
        val excluded = excluded()
        Executors.THREAD_POOL_EXECUTOR.execute {
            val found = runCatching {
                val usm = getSystemService(UsageStatsManager::class.java) ?: return@runCatching emptyList<MruEntry>()
                val now = System.currentTimeMillis()
                val events = usm.queryEvents(now - 24L * 60 * 60 * 1000, now)
                val e = UsageEvents.Event()
                val last = HashMap<String, Long>()
                val resumed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) UsageEvents.Event.ACTIVITY_RESUMED else 1
                while (events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.eventType == resumed) last[e.packageName] = max(last[e.packageName] ?: 0L, e.timeStamp)
                }
                last.filterKeys { it !in excluded }.map { MruEntry(it.key, it.value) }
            }.getOrDefault(emptyList())
            main.post {
                if (!connected || settings?.enabled != true) return@post
                val launchable = found.filter { isLaunchable(it.pkg) }
                mru = DockRecents.seed(mru, launchable)
                saveMru()
                log("recents seeded from Usage access: ${launchable.size} apps in 24 h, list now ${mru.size}")
            }
        }
    }
}

/** TYPE_WINDOWS_CHANGED events within this long are read as one scan. */
private const val WINDOWS_SCAN_COALESCE_MS = 32L
