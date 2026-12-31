/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair

import android.animation.AnimatorSet
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.Log
import android.util.Pair
import android.view.Display
import android.view.View
import android.view.ViewTreeObserver
import android.window.SplashScreen
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import app.lawnchair.LawnchairApp.Companion.showQuickstepWarningIfNecessary
import app.lawnchair.blur.FoldScreenWallpapers
import app.lawnchair.blur.LiveWallpaperCapture
import app.lawnchair.blur.canBlurLauncherSurfaces
import app.lawnchair.blur.isLiveWallpaper
import app.lawnchair.compat.LawnchairQuickstepCompat
import app.lawnchair.data.AppDatabase
import app.lawnchair.data.wallpaper.service.WallpaperService
import app.lawnchair.gestures.GestureController
import app.lawnchair.gestures.VerticalSwipeTouchController
import app.lawnchair.gestures.config.GestureHandlerConfig
import app.lawnchair.gestures.ui.LawnchairShortcutActivity
import app.lawnchair.nexuslauncher.OverlayCallbackImpl
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.root.RootHelperManager
import app.lawnchair.root.RootNotAvailableException
import app.lawnchair.smartspace.glance.LauncherVisibility
import app.lawnchair.theme.ThemeProvider
import app.lawnchair.theme.blur.ContentBackdrop
import app.lawnchair.theme.blur.HomeBackdrop
import app.lawnchair.ui.popup.LauncherOptionsPopup
import app.lawnchair.ui.popup.LawnchairShortcut
import app.lawnchair.util.FileAccessManager
import app.lawnchair.util.getThemedIconPacksInstalled
import app.lawnchair.util.restartLauncher
import app.lawnchair.util.unsafeLazy
import app.lawnchair.views.HomeBackdropView
import app.lawnchair.views.LawnchairFloatingSurfaceView
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.BaseActivity
import com.android.launcher3.BubbleTextView
import com.android.launcher3.GestureNavContract
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_ALL_APPS_PREDICTION
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_HOTSEAT_PREDICTION
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_WIDGETS_PREDICTION
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.PredictedContainerInfo
import com.android.launcher3.popup.SystemShortcut
import com.android.launcher3.shortcuts.DeepShortcutView
import com.android.launcher3.statemanager.StateManager
import com.android.launcher3.statemanager.StateManager.StateHandler
import com.android.launcher3.uioverrides.QuickstepLauncher
import com.android.launcher3.uioverrides.states.AllAppsState
import com.android.launcher3.uioverrides.states.BackgroundAppState
import com.android.launcher3.uioverrides.states.OverviewState
import com.android.launcher3.util.ActivityOptionsWrapper
import com.android.launcher3.util.Executors
import com.android.launcher3.util.RunnableList
import com.android.launcher3.util.SystemUiController.UI_STATE_BASE_WINDOW
import com.android.launcher3.util.Themes
import com.android.launcher3.util.TouchController
import com.android.launcher3.views.ActivityContext
import com.android.launcher3.views.OptionsPopupView
import com.android.launcher3.views.OptionsPopupView.OptionItem
import com.android.launcher3.widget.LauncherWidgetHolder
import com.android.systemui.plugins.shared.LauncherOverlayManager
import com.android.systemui.shared.system.QuickStepContract
import com.kieronquinn.app.smartspacer.sdk.client.SmartspacerClient
import com.patrykmichalik.opto.core.onEach
import dev.kdrag0n.monet.theme.ColorScheme
import java.util.stream.Stream
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

class LawnchairLauncher : QuickstepLauncher() {
    private val defaultOverlay by unsafeLazy { OverlayCallbackImpl(this) }

    private val prefs by unsafeLazy { PreferenceManager.getInstance(this) }
    private val preferenceManager2 by unsafeLazy { PreferenceManager2.getInstance(this) }
    private val insetsController: WindowInsetsControllerCompat by lazy {
        val window = launcher.window
            ?: throw Exception("WindowInsetsControllerCompat not available.")
        WindowInsetsControllerCompat(window, rootView)
    }
    private val themeProvider by unsafeLazy { ThemeProvider.INSTANCE.get(this) }
    private val noStatusBarStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            if (toState is OverviewState) {
                insetsController.show(WindowInsetsCompat.Type.statusBars())
            }
        }
        override fun onStateTransitionComplete(finalState: LauncherState) {
            if (finalState !is OverviewState) {
                insetsController.hide(WindowInsetsCompat.Type.statusBars())
            }
        }
    }
    private val rememberPositionStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            if (toState is AllAppsState) {
                mAppsView.activeRecyclerView.restoreScrollPosition()
            }
        }
        override fun onStateTransitionComplete(finalState: LauncherState) {}
    }
    private val statusBarClockListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            when (toState) {
                is BackgroundAppState,
                is OverviewState,
                is AllAppsState,
                -> {
                    lawnchairApp?.restoreClockInStatusBar()
                }

                else -> {
                    workspace.updateStatusbarClock()
                }
            }
        }
        override fun onStateTransitionComplete(finalState: LauncherState) {}
    }
    private var homeBackdrop: HomeBackdrop? = null

    /** Whether launcher glass could blur when this launcher was created; see onResume. */
    private val glassBlurAtCreate = canBlurLauncherSurfaces()

    /** Recents can show an app behind the launcher, which the opaque backdrop would hide. */
    private val homeBackdropStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            if (toState.isRecentsViewVisible) {
                findViewById<HomeBackdropView>(R.id.home_backdrop)?.setShown(false, animate = false)
                // Recents needs the compositor blur again.
                depthController.reapplyBlur()
            }
        }

        override fun onStateTransitionComplete(finalState: LauncherState) {
            findViewById<HomeBackdropView>(R.id.home_backdrop)
                ?.setShown(!finalState.isRecentsViewVisible, animate = true)
            depthController.reapplyBlur()
        }
    }

    private val clearSearchStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionComplete(finalState: LauncherState) {
            if (finalState == LauncherState.NORMAL && mAppsView != null && mAppsView.isSearching) {
                mAppsView?.post {
                    mAppsView.reset(false, true)
                }
            }
        }
    }

    private lateinit var colorScheme: ColorScheme
    private var hasBackGesture = false

    val gestureController by unsafeLazy { GestureController(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Fold: note which screen's create-only settings this launcher reads (ScreenScope)
        runCatching { app.lawnchair.preferences.ScreenScope.onLauncherCreated(this) }
        // Origami: a feed provider still saved as the removed built-in feed moves to Enhanced Feed
        // (or the stock default) before the overlay client reads it; never throws
        app.lawnchair.util.LegacyGlanceFeedCleanup.fixFeedProvider(this)
        layoutInflater.factory2 = LawnchairLayoutFactory(this)
        super.onCreate(savedInstanceState)
        // Origami: bind Enhanced Glance now rather than when its view attaches (cards sooner)
        runCatching { app.lawnchair.smartspace.provider.SmartspaceProvider.INSTANCE.get(this).prewarm() }
        // Origami: once, delete what the removed built-in Glance and feed left behind (their
        // settings, sign-ins and stores now live in Enhanced Glance / Enhanced Feed)
        app.lawnchair.util.LegacyGlanceFeedCleanup.runOnce(this)

        prefs.launcherTheme.subscribeChanges(this, ::updateTheme)
        prefs.feedProvider.subscribeChanges(this, defaultOverlay::reconnect)
        preferenceManager2.enableFeed.get().distinctUntilChanged().onEach { enable ->
            defaultOverlay.setEnableFeed(enable)
        }.launchIn(scope = lifecycleScope)
        launcher.stateManager.addStateListener(clearSearchStateListener)

        LiveWallpaperCapture.addListener(liveCaptureListener)
        // Glass & blur: the launcher blurs the static wallpaper itself, see HomeBackdrop.
        homeBackdrop = HomeBackdrop.start(this, depthController.depthBlurRadiusPx)?.also { backdrop ->
            val backdropView = findViewById<HomeBackdropView>(R.id.home_backdrop)
            backdrop.onDepth = { backdropView?.setDepth(it) }
            backdrop.onChanged = Runnable {
                findViewById<HomeBackdropView>(R.id.home_backdrop)?.refresh()
                // The compositor no longer needs to blur the home wallpaper, or needs to again.
                depthController.reapplyBlur()
            }
            launcher.stateManager.addStateListener(homeBackdropStateListener)
            // A state restored in super.onCreate() (such as recents) wasn't seen by the listener.
            backdropView?.setShown(!launcher.stateManager.state.isRecentsViewVisible, animate = false)
        }

        if (prefs.autoLaunchRoot.get()) {
            lifecycleScope.launch {
                try {
                    RootHelperManager.INSTANCE.get(this@LawnchairLauncher)
                } catch (_: RootNotAvailableException) {
                }
            }
        }

        preferenceManager2.showStatusBar.get().distinctUntilChanged().onEach {
            with(insetsController) {
                if (it) {
                    show(WindowInsetsCompat.Type.statusBars())
                } else {
                    hide(WindowInsetsCompat.Type.statusBars())
                }
            }
            with(launcher.stateManager) {
                if (it) {
                    removeStateListener(noStatusBarStateListener)
                } else {
                    addStateListener(noStatusBarStateListener)
                }
            }
        }.launchIn(scope = lifecycleScope)

        preferenceManager2.statusBarClock.get().distinctUntilChanged().onEach {
            with(launcher.stateManager) {
                if (it) {
                    addStateListener(statusBarClockListener)
                } else {
                    removeStateListener(statusBarClockListener)
                    // Make sure status bar clock is restored when the preference is toggled off
                    lawnchairApp?.restoreClockInStatusBar()
                }
            }
        }.launchIn(scope = lifecycleScope)
        preferenceManager2.rememberPosition.get().onEach {
            with(launcher.stateManager) {
                if (it) {
                    addStateListener(rememberPositionStateListener)
                } else {
                    removeStateListener(rememberPositionStateListener)
                }
            }
        }.launchIn(scope = lifecycleScope)

        prefs.overrideWindowCornerRadius.subscribeValues(this) {
            QuickStepContract.sHasCustomCornerRadius = it
        }
        prefs.windowCornerRadius.subscribeValues(this) {
            QuickStepContract.sCustomCornerRadius = it.toFloat()
        }
        val isWorkspaceDarkText = Themes.getAttrBoolean(this, R.attr.isWorkspaceDarkText)
        preferenceManager2.darkStatusBar.onEach(launchIn = lifecycleScope) { darkStatusBar ->
            systemUiController?.updateUiState(UI_STATE_BASE_WINDOW, isWorkspaceDarkText || darkStatusBar)
        }
        preferenceManager2.backPressGestureHandler.onEach(launchIn = lifecycleScope) { handler ->
            hasBackGesture = handler !is GestureHandlerConfig.NoOp
        }

        lifecycleScope.launch {
            LauncherOptionsPopup.restoreMissingPopupOptions(launcher)
            LauncherOptionsPopup.migrateLegacyPreferences(launcher)
        }

        // Handle update from version 12 Alpha 4 to version 12 Alpha 5.
        if (
            prefs.themedIcons.get() &&
            packageManager.getThemedIconPacksInstalled(this).isEmpty()
        ) {
            prefs.themedIcons.set(newValue = false)
        }

        // Origami: accent System reads this window's palette, not the application context's
        themeProvider.refreshSystemColors(this)
        colorScheme = themeProvider.colorScheme

        showQuickstepWarningIfNecessary()

        reloadIconsIfNeeded()

        AppDatabase.INSTANCE.get(this).checkpointSync()
    }

    override fun onNewIntent(intent: Intent?) {
        if (intent != null && intent.action == LawnchairShortcutActivity.START_ACTION) {
            val handlerString = intent.getStringExtra(LawnchairShortcutActivity.EXTRA_HANDLER)
            val config = handlerString?.let { GestureHandlerConfig.fromString(it) }
            if (config != null && config.isExternallyInvokable()) {
                gestureController.handle(config)
            }
        }

        super.onNewIntent(intent)
    }

    override fun collectStateHandlers(out: MutableList<StateHandler<LauncherState>>) {
        super.collectStateHandlers(out)
        out.add(SearchBarStateHandler(this))
    }

    override fun getAllAppsItemLongClickListener(): View.OnLongClickListener {
        return View.OnLongClickListener { view ->
            if (view is FolderIcon && view.mInfo.id != ItemInfo.NO_ID) {
                LawnchairShortcut.showAppDrawerFolderPopup(this, view)
            } else {
                super.getAllAppsItemLongClickListener().onLongClick(view)
            }
        }
    }

    override fun getSupportedShortcuts(container: Int): Stream<SystemShortcut.Factory<*>> = Stream.concat(
        super.getSupportedShortcuts(container),
        Stream.concat(
            Stream.of(LawnchairShortcut.UNINSTALL, LawnchairShortcut.CUSTOMIZE, LawnchairShortcut.OPEN_IN_STORE),
            // Fold: DIY grid per-item size
            Stream.of(
                LawnchairShortcut.PAUSE_APPS,
                app.lawnchair.diy.ItemResizeSheet.RESIZE,
                // Fold: DIY free canvas z order
                app.lawnchair.diy.FoldZOrderShortcut.BRING_TO_FRONT,
                app.lawnchair.diy.FoldZOrderShortcut.SEND_TO_BACK,
                // Fold: DIY Home editor with this item selected
                app.lawnchair.diy.FoldDiyHomeShortcut.DIY_HOME,
                // Origami: Dock style with a tray
                app.lawnchair.hotseat.HomeDockTrayShortcut.ADD_TO_TRAY,
            ),
        ),
    )

    // Origami: fold/unfold, a display move or night mode keep this activity; read the palette of
    // the screen it is on now (accent System), so ColorTokens and icons follow it.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        themeProvider.refreshSystemColors(this)
    }

    fun updateTheme() {
        if (themeProvider.colorScheme != colorScheme) {
            recreate()
        } else {
            mWallpaperThemeManager.updateTheme()
        }
    }

    override fun onStateBack() {
        val searchInput = mAppsView?.searchUiManager?.editText
        val isSearching = mAppsView?.isSearching == true || searchInput?.hasFocus() == true
        if (isSearching) {
            mAppsView?.searchUiManager?.resetSearch()
            allAppsController.animateAllAppsToNoScale()
        } else {
            super.onStateBack()
        }
    }

    override fun createTouchControllers(): Array<TouchController> {
        val verticalSwipeController = VerticalSwipeTouchController(this, gestureController)
        // Origami: the home dock's tray (Dock style), before the drawer's swipe-up
        val dockTray = app.lawnchair.hotseat.HomeDockTrayTouchController(this)
        return arrayOf<TouchController>(dockTray, verticalSwipeController) + super.createTouchControllers()
    }

    override fun handleHomeTap() {
        gestureController.onHomePressed()
    }

    fun bindItems(items: List<ItemInfo>, forceAnimateIcons: Boolean) {
        // pE-TODO(QPR1): Note: null is modelWriter + bindItems override something
        val inflatedItems = items.map { i ->
            Pair.create(
                i,
                itemInflater?.inflateItem(
                    i,
                    null,
                ),
            )
        }.toList()
        bindInflatedItems(inflatedItems, if (forceAnimateIcons) AnimatorSet() else null)
    }

    override fun handleGestureContract(intent: Intent) {
        if (!LawnchairApp.isRecentsEnabled && prefs.enableGnc.get()) {
            val gnc = GestureNavContract.fromIntent(intent)
            if (gnc != null) {
                AbstractFloatingView.closeOpenViews(
                    this,
                    false,
                    AbstractFloatingView.TYPE_ICON_SURFACE,
                )
                LawnchairFloatingSurfaceView.show(this, gnc)
            }
        }
    }

    override fun onUiChangedWhileSleeping() {
        if (Utilities.ATLEAST_S) {
            super.onUiChangedWhileSleeping()
        }
    }

    override fun showDefaultOptions(x: Float, y: Float) {
        val showWallpaperCarousel = "+carousel" in preferenceManager2.launcherPopupOrder.firstCached()

        if (showWallpaperCarousel) {
            show<LawnchairLauncher>(
                this,
                getPopupTarget(x, y),
                OptionsPopupView.getOptions(this),
            )
        } else {
            super.showDefaultOptions(x, y)
        }
    }

    private fun <T> show(
        activityContext: ActivityContext?,
        targetRect: RectF,
        items: List<OptionItem>,
        shouldAddArrow: Boolean = false,
        width: Int = 0,
    ): OptionsPopupView<T>? where T : Context?, T : ActivityContext? {
        if (activityContext == null) return null

        val isEmpty = WallpaperService.INSTANCE.get(this).getTopWallpapers().isEmpty()
        val layout = if (isEmpty) R.layout.longpress_options_menu else R.layout.wallpaper_options_popup

        val popup = activityContext.layoutInflater.inflate(layout, activityContext.dragLayer, false) as OptionsPopupView<T>
        popup.setTargetRect(targetRect)
        popup.setShouldAddArrow(shouldAddArrow)

        for (item in items) {
            val deepLayout = if (isEmpty) R.layout.system_shortcut else R.layout.wallpaper_options_popup_item

            val view = popup.inflateAndAdd<DeepShortcutView>(deepLayout, popup)
            if (width > 0) view.layoutParams.width = width
            view.iconView.setBackgroundDrawable(item.icon)
            view.bubbleText.text = item.label
            view.setOnClickListener(popup)
            view.setOnLongClickListener(popup)
            popup.mItemMap[view] = item
        }

        popup.show()
        return popup
    }

    fun createAppWidgetHolder(): LauncherWidgetHolder {
        val holder = LauncherWidgetHolder.newInstance(this)
        holder.setAppWidgetRemovedCallback { appWidgetId ->
            workspace.removeWidget(appWidgetId)
        }
        return holder
    }

    override fun makeDefaultActivityOptions(splashScreenStyle: Int): ActivityOptionsWrapper {
        val callbacks = RunnableList()
        val options = if (Utilities.ATLEAST_Q) {
            LawnchairQuickstepCompat.activityOptionsCompat.makeCustomAnimation(
                this,
                0,
                0,
                Executors.MAIN_EXECUTOR.handler,
                null,
            ) {
                callbacks.executeAllAndDestroy()
            }
        } else {
            ActivityOptions.makeBasic()
        }
        if (Utilities.ATLEAST_T) {
            options.splashScreenStyle = splashScreenStyle
        }

        Utilities.allowBGLaunch(options)
        return ActivityOptionsWrapper(options, callbacks)
    }

    override fun getActivityLaunchOptions(v: View?, item: ItemInfo?): ActivityOptionsWrapper {
        return runCatching {
            super.getActivityLaunchOptions(v, item)
        }.getOrElse {
            getActivityLaunchOptionsDefault(v)
        }
    }

    private fun getActivityLaunchOptionsDefault(v: View?): ActivityOptionsWrapper {
        var left = 0
        var top = 0
        var width = v!!.measuredWidth
        var height = v.measuredHeight
        if (v is BubbleTextView) {
            // Launch from center of icon, not entire view
            val icon: Drawable? = v.icon
            if (icon != null) {
                val bounds = icon.bounds
                left = (width - bounds.width()) / 2
                top = v.paddingTop
                width = bounds.width()
                height = bounds.height()
            }
        }
        val options = Utilities.allowBGLaunch(
            ActivityOptions.makeClipRevealAnimation(
                v,
                left,
                top,
                width,
                height,
            ),
        )
        if (Utilities.ATLEAST_T) {
            options.splashScreenStyle = SplashScreen.SPLASH_SCREEN_STYLE_ICON
        }
        options.launchDisplayId = if (v.display != null) v.display.displayId else Display.DEFAULT_DISPLAY
        val callback = RunnableList()
        // Nothing reports the end of this animation, so the callbacks run when the launcher is back.
        addEventCallback(EVENT_RESUMED, callback::executeAllAndDestroy)
        return ActivityOptionsWrapper(options, callback)
    }

    override fun onResume() {
        super.onResume()
        LauncherVisibility.setVisible(true)
        // Origami: the system palette may have changed while away (wallpaper, palette, other screen)
        themeProvider.refreshSystemColors(this)
        // Fold: a rebuild for the other screen (separate settings) is done; touches go through,
        // and a launcher hidden for it is shown after this first frame (or by its timeout)
        app.lawnchair.preferences.ScreenScope.onLauncherReady()
        app.lawnchair.preferences.ScreenScope.onLauncherResumed(this)
        // Fold animations: an unfold seen while home was away plays once home is back and drawn
        app.lawnchair.foldmotion.FoldMotion.onLauncherResumed(this)
        restartIfPending()
        refreshPredictionContainersFromModel()
        // Wallpaper access may have been granted in settings since.
        homeBackdrop?.onResume()
        recheckGlassBlur()
        // Origami: at most one update check a day (returns at once otherwise; never throws)
        app.lawnchair.ui.preferences.about.OrigamiUpdater.maybeAutoCheck(this)
        // Origami: first-run setup, once, for a fresh install only (never throws)
        app.lawnchair.ui.preferences.destinations.OrigamiSetupGate.maybeStart(this)

        dragLayer.viewTreeObserver.addOnDrawListener(
            object : ViewTreeObserver.OnDrawListener {
                private var handled = false

                override fun onDraw() {
                    if (handled) {
                        return
                    }
                    handled = true

                    dragLayer.post {
                        dragLayer.viewTreeObserver.removeOnDrawListener(this)
                        // Drop stuck All Apps RenderEffect on icons after returning home.
                        depthController.clearStuckBlurOnResumeIfHome()
                    }
                }
            },
        )
    }

    override fun onStateSetEnd(state: LauncherState) {
        super.onStateSetEnd(state)
        refreshPredictionContainersFromModel()
    }

    override fun onPause() {
        super.onPause()
        LauncherVisibility.setVisible(false)
        homeBackdrop?.onPause()
        app.lawnchair.foldmotion.FoldMotion.onLauncherPaused(this)
    }

    /**
     * Access, the wallpaper (live or static) or the Shizuku capture may have changed since this
     * launcher was created, which decides whether glass can blur here: resolve the surfaces
     * again when it flipped.
     */
    private fun recheckGlassBlur(reason: String = "resume") {
        if (!prefs.glassBlurEnabled.get()) return
        FileAccessManager.getInstance(this).refresh()
        val live = isLiveWallpaper(refresh = true)
        // Fold: the cover and inner screens can have different wallpapers; settings read this.
        FoldScreenWallpapers.note(this, live)
        val canBlur = canBlurLauncherSurfaces()
        if (canBlur != glassBlurAtCreate) {
            Log.i("FoldGlass", "glass can${if (canBlur) "" else "'t"} blur now ($reason, live=$live, screen=${FoldScreenWallpapers.screenOf(this)}); recreating")
            recreateIfNotScheduled()
        }
    }

    /**
     * Fold/unfold doesn't recreate the launcher, but the other screen can have another wallpaper
     * (a live one inside, a static one on the cover) and so another answer to whether glass can
     * blur. Decided again for the new screen once the switch has been dispatched, not kept from
     * the screen the launcher started on.
     */
    override fun dispatchDeviceProfileChanged() {
        super.dispatchDeviceProfileChanged()
        window?.decorView?.post {
            if (!isDestroyed && !isFinishing) recheckGlassBlur("display change")
        }
    }

    private val mainHandlerForGlass by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    // Shizuku can come up after the launcher, or stop.
    private val liveCaptureRecheck = Runnable {
        if (!isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) recheckGlassBlur()
    }

    // Origami: Shizuku over wireless debugging can drop and come back within a second (Wi-Fi,
    // Auto Blocker); one recheck once it has settled, so a flap never rebuilds home twice
    private val liveCaptureListener = Runnable {
        mainHandlerForGlass.removeCallbacks(liveCaptureRecheck)
        mainHandlerForGlass.postDelayed(liveCaptureRecheck, 1500L)
    }

    override fun onDestroy() {
        // Origami: nothing held on this Activity (frames, home hidden, widget updates) outlives it
        app.lawnchair.foldmotion.FoldMotion.onLauncherDestroyed(this)
        super.onDestroy()
        LiveWallpaperCapture.removeListener(liveCaptureListener)
        mainHandlerForGlass.removeCallbacks(liveCaptureRecheck)
        // Only actually closes if required, safe to call if not enabled
        SmartspacerClient.close()
        HomeBackdrop.stop(homeBackdrop)
        homeBackdrop = null
        ContentBackdrop.releaseAll()
    }

    override fun getDefaultOverlay(): LauncherOverlayManager = defaultOverlay

    fun recreateIfNotScheduled() {
        if (sRestartFlags == 0) {
            recreate()
        }
    }

    private fun restartIfPending() {
        when {
            sRestartFlags and FLAG_RESTART != 0 -> restartLauncher(this)

            sRestartFlags and FLAG_RECREATE != 0 -> {
                sRestartFlags = 0
                recreate()
            }
        }
    }

    private fun refreshPredictionContainersFromModel() {
        LauncherAppState.getInstance(this).model.loadAsync { dataModel ->
            if (dataModel == null || isDestroyed) return@loadAsync

            val predictedContainers = synchronized(dataModel) {
                listOf(
                    dataModel.itemsIdMap[CONTAINER_ALL_APPS_PREDICTION] as? PredictedContainerInfo,
                    dataModel.itemsIdMap[CONTAINER_HOTSEAT_PREDICTION] as? PredictedContainerInfo,
                    dataModel.itemsIdMap[CONTAINER_WIDGETS_PREDICTION] as? PredictedContainerInfo,
                ).filterNotNull()
            }

            Executors.MAIN_EXECUTOR.execute {
                if (isDestroyed) return@execute
                predictedContainers.forEach(::bindPredictedContainerInfo)
            }
        }
    }

    /**
     * Reloads app icons if there is an active icon pack & [PreferenceManager2.alwaysReloadIcons] is enabled.
     */
    private fun reloadIconsIfNeeded() {
        if (
            preferenceManager2.alwaysReloadIcons.firstCached()
        ) {
            val model = LauncherAppState.getInstance(this).model
            // Fold: a home load already running is reading every icon now; a reload would stop it
            // and read home again (22:01 log: the recreated launcher waited 2.4 s for that)
            val startedAt = model.runningLoadStartedAt()
            if (model.isLoadRunning()) {
                android.util.Log.d(
                    "FoldHome",
                    "always reload icons: not reloaded, a home load is running" +
                        (if (startedAt > 0L) " (${android.os.SystemClock.uptimeMillis() - startedAt} ms in)" else "") +
                        " and reads every icon",
                )
                return
            }
            model.reloadIfActive()
        }
    }

    companion object {
        private const val FLAG_RECREATE = 1 shl 0
        private const val FLAG_RESTART = 1 shl 1

        var sRestartFlags = 0

        val instance get() = LawnchairApp.launcher
    }
}

val Context.launcher: LawnchairLauncher
    get() = BaseActivity.fromContext(this)

val Context.launcherNullable: LawnchairLauncher? get() = try {
    launcher
} catch (_: IllegalArgumentException) {
    null
}
