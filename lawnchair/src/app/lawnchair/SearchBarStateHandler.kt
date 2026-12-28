package app.lawnchair

import android.os.CancellationSignal
import android.view.WindowInsets
import android.view.animation.Interpolator
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.search.fold.FoldSearch
import com.android.app.animation.Interpolators
import com.android.launcher3.LauncherState
import com.android.launcher3.Utilities
import com.android.launcher3.anim.AnimatedFloat
import com.android.launcher3.anim.AnimatorListeners.forEndCallback
import com.android.launcher3.anim.AnimatorListeners.forSuccessCallback
import com.android.launcher3.anim.PendingAnimation
import com.android.launcher3.statemanager.StateManager
import com.android.launcher3.states.StateAnimationConfig
import com.patrykmichalik.opto.core.onEach

class SearchBarStateHandler(private val launcher: LawnchairLauncher) : StateManager.StateHandler<LauncherState> {

    private val preferenceManager2 = PreferenceManager2.getInstance(launcher)
    private var autoShowKeyboard = false

    init {
        preferenceManager2.autoShowKeyboardInDrawer.onEach(launchIn = launcher.lifecycleScope) {
            autoShowKeyboard = it
        }
    }

    /**
     * Fold: show the keyboard for this drawer open. True when "Automatically show keyboard" is
     * on, or once when the dock search bar asked for it (FoldSearch.keyboardRequestedForNextOpen).
     */
    private fun wantsKeyboard(toState: LauncherState): Boolean {
        if (toState != LauncherState.ALL_APPS) return false
        return autoShowKeyboard || FoldSearch.keyboardRequestedForNextOpen
    }

    override fun setState(state: LauncherState) {
        if (launcher.isInState(LauncherState.NORMAL) && wantsKeyboard(state)) {
            FoldSearch.keyboardRequestedForNextOpen = false
            showKeyboard()
        }
    }

    override fun setStateWithAnimation(
        toState: LauncherState,
        config: StateAnimationConfig,
        animation: PendingAnimation,
    ) {
        if (shouldAnimateKeyboardShow(toState)) {
            FoldSearch.keyboardRequestedForNextOpen = false
            if (Utilities.ATLEAST_R) {
                val editText = launcher.appsView.searchUiManager.editText
                editText?.requestFocus()

                val handler = SearchBarShowInsetsHandler(launcher.allAppsController.shiftRange)
                val cancellationSignal = CancellationSignal()
                val windowInsetsController = launcher.appsView.windowInsetsController
                val interpolator = getKeyboardInterpolator(
                    isUserControlled = config.isUserControlled,
                )
                windowInsetsController?.controlWindowInsetsAnimation(
                    WindowInsets.Type.ime(),
                    -1,
                    interpolator,
                    cancellationSignal,
                    handler,
                )
                animation.setFloat(
                    handler.progress,
                    AnimatedFloat.VALUE,
                    1f,
                    interpolator,
                )
                animation.addListener(
                    forEndCallback(
                        Runnable {
                            handler.onAnimationEnd()
                            cancellationSignal.cancel()
                        },
                    ),
                )
                // Fold: the controlled animation is skipped when the IME is not ready to be
                // controlled yet (the editor only just took focus, or the window had no focus).
                // Then nothing would show the keyboard; ask for it once the drawer has settled.
                animation.addListener(
                    forSuccessCallback {
                        if (!handler.wasControlled) {
                            launcher.appsView.post { if (launcher.isInState(LauncherState.ALL_APPS)) showKeyboard() }
                        }
                    },
                )
            } else {
                animation.addListener(
                    forSuccessCallback {
                        showKeyboard()
                    },
                )
            }
            return
        }

        if (shouldAnimateKeyboardHide(toState)) {
            if (Utilities.ATLEAST_R) {
                val handler = SearchBarInsetsHandler(launcher.allAppsController.shiftRange)
                val cancellationSignal = CancellationSignal()
                val windowInsetsController = launcher.appsView.windowInsetsController
                windowInsetsController?.controlWindowInsetsAnimation(
                    WindowInsets.Type.ime(),
                    -1,
                    Interpolators.LINEAR,
                    cancellationSignal,
                    handler,
                )
                animation.setFloat(
                    handler.progress,
                    AnimatedFloat.VALUE,
                    1f,
                    Interpolators.DECELERATE_1_7,
                )
                animation.addListener(
                    forEndCallback(
                        Runnable {
                            handler.onAnimationEnd()
                            cancellationSignal.cancel()
                        },
                    ),
                )
            } else {
                animation.addListener(
                    forSuccessCallback {
                        launcher.appsView.searchUiManager.editText?.hideKeyboard()
                    },
                )
            }
        }
    }
    private fun shouldAnimateKeyboardShow(toState: LauncherState): Boolean {
        if (!wantsKeyboard(toState) || !Utilities.ATLEAST_R) return false

        // If you are in Workspace and going somewhere that isn't AllApps, then false!
        if (!launcher.isInState(LauncherState.NORMAL) || toState != LauncherState.ALL_APPS) return false

        val insets = launcher.rootView.rootWindowInsets ?: return false
        val isImeVisible = WindowInsetsCompat.toWindowInsetsCompat(insets).isVisible(WindowInsetsCompat.Type.ime())
        return !isImeVisible
    }

    private fun shouldAnimateKeyboardHide(toState: LauncherState): Boolean {
        val windowInsets = launcher.rootView.rootWindowInsets ?: return false
        val rootWindowInsets = WindowInsetsCompat.toWindowInsetsCompat(windowInsets)
        val keyboardVisible = rootWindowInsets.isVisible(WindowInsetsCompat.Type.ime())

        // Keyboard is visible, AND you are in AllApps and going somewhere else that isn't AllApps!
        return keyboardVisible && launcher.isInState(LauncherState.ALL_APPS) && toState != LauncherState.ALL_APPS
    }

    private fun getKeyboardInterpolator(isUserControlled: Boolean): Interpolator {
        // Fold: the keyboard now spans the whole drawer motion (see SearchBarShowInsetsHandler),
        // so it starts rising a little into the swipe and lands with the drawer.
        return if (isUserControlled) {
            Interpolators.clampToProgress(Interpolators.EMPHASIZED_DECELERATE, 0.15f, 1.0f)
        } else {
            Interpolators.EMPHASIZED_DECELERATE
        }
    }

    private fun showKeyboard() {
        val editText = launcher.appsView.searchUiManager.editText ?: return
        editText.showKeyboard()
    }
}
