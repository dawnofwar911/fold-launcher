package app.lawnchair.preferences

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.lawnchair.LawnchairLauncher
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.folderstyle.FoldFolderStyleValues
import app.lawnchair.foldmotion.FoldBindTimer
import app.lawnchair.foldmotion.FoldMotion
import app.lawnchair.preferences.scope.FoldRecreate
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.preferences.scope.GlancePlateSplit
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.util.LawnchairWindowManagerProxy
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Origami: separate settings for the cover and the inner screen.
 *
 * One switch ("Separate settings for cover and inner screen", [KEY_ENABLED], off by default) and
 * one rule, applied in the preference layer rather than at each call site:
 *
 * - The cover screen uses every preference's existing key, so nothing moves and turning the
 *   switch off leaves exactly the settings that were there before.
 * - The inner screen uses the same key with [INNER_SUFFIX] ("folder_columns__inner"), in the same
 *   file (launcher SharedPreferences, the preferences DataStore, Folder style's SharedPreferences),
 *   so backups carry both.
 * - [isPerScreen] decides which keys are split: every key the registry ([SettingScopes]) calls PER_SCREEN, not [GLOBAL_KEYS]
 *   (accounts, API keys and tokens, the home screen grid and dock size that pick the layout
 *   database, icon pack / shape / theme that the shared icon cache is built for, search engines,
 *   feed and Glance data sources, migrations and other internal state) and the settings used on
 *   one screen only ([ScreenOnly]: Origami Dock, unfold motion, the fold-aware drawer).
 *
 * Which screen a read or write goes to is [effective]: the cover when the switch is off;
 * otherwise the screen being edited while Settings is in front ([beginEditing]), else the screen
 * the launcher is on ([onDeviceProfile]). Readers get the right value through
 * [ScopedSharedPreferences], [viewOf] (DataStore) and the listeners added with [addListener],
 * which run on the main thread whenever [effective] changes.
 *
 * When the launcher moves to the other screen and the two screens' settings differ, the device
 * profiles are rebuilt and the launcher recreated ([scheduleReapply]); with identical settings
 * (just after turning it on) a fold does nothing extra.
 */
object ScreenScope {

    enum class Screen { COVER, INNER }

    /** Suffix of the inner screen's copy of a per-screen key. */
    const val INNER_SUFFIX = "__inner"

    /** The switch, in the launcher's SharedPreferences (never per-screen). */
    const val KEY_ENABLED = "pref_foldPerScreenSettings"

    /** Developer options shown (app.lawnchair.debug.DeveloperOptions.KEY_SHOWN). */
    private const val KEY_DEVELOPER_SHOWN = "pref_enableDebugMenu"

    private const val TAG = "FoldScreenScope"

    // Crash-loop guard and touch block (launcher SharedPreferences, never per-screen: "debug"/state)
    private const val KEY_REAPPLY_AT = "fold_screen_scope_reapply_at_debug"
    private const val KEY_CRASHES = "fold_screen_scope_crashes_debug"
    private const val KEY_SUSPENDED = "fold_screen_scope_suspended_debug"
    private const val BLOCK_TOUCHES_MAX_MS = 2500L
    private const val MIN_RECREATE_INTERVAL_MS = FoldRecreate.MIN_INTERVAL_MS

    /** The launcher hidden for a rebuild is always shown again after this, whatever happens. */
    private const val REVEAL_TIMEOUT_MS = 1500L

    /** What readers see: whether per-screen settings are on, and which screen's values. */
    data class Token(val enabled: Boolean, val screen: Screen)

    /**
     * For the Settings UI: the switch, the screen being edited and the screen the phone is using
     * ([physical]); [peeking] when Settings shows the screen that isn't in use.
     */
    data class UiState(val enabled: Boolean, val editing: Screen, val physical: Screen = editing) {
        val peeking: Boolean get() = editing != physical
    }

    /**
     * Keys that stay shared by both screens: the registry's list ([SettingScopes.SHARED]). See
     * docs/PER_SCREEN_SETTINGS.md for why each group is shared.
     */
    @JvmField
    val GLOBAL_KEYS: Set<String> = SettingScopes.SHARED

    /**
     * Whether [key] has a separate value per screen (when the switch is on): its scope in the
     * registry is [SettingScopes.Scope.PER_SCREEN]. Screen-only settings (Origami Dock, unfold
     * motion, the fold-aware drawer...) and shared ones have one value.
     */
    @JvmStatic
    fun isPerScreen(key: String?): Boolean = SettingScopes.isPerScreen(key)

    /** The key [key] is stored under on [screen]. */
    @JvmStatic
    fun keyFor(key: String, screen: Screen): String =
        if (screen == Screen.INNER && isPerScreen(key)) key + INNER_SUFFIX else key

    /** The key [key] is read from and written to now. */
    @JvmStatic
    fun resolve(key: String): String = keyFor(key, effective())

    /** The preference a stored key belongs to ("x__inner" -> "x"). */
    @JvmStatic
    fun baseKeyOf(storedKey: String): String =
        if (storedKey.endsWith(INNER_SUFFIX)) storedKey.removeSuffix(INNER_SUFFIX) else storedKey

    // ---- State ----

    @Volatile private var initialized = false
    @Volatile private var enabled = false
    @Volatile private var displayScreen = Screen.COVER
    /** Settings: which screen it edits (the one in use, or a peek at the other; see [ScreenEditState]). */
    private val editState = ScreenEditState()
    @Volatile private var editing = false

    /** Per-screen rebuilds crashed the launcher; the cover's (shared) settings are used. */
    @Volatile private var suspended = false

    /** Touches are dropped until this uptime while the launcher rebuilds for the other screen. */
    @Volatile private var blockTouchesUntil = 0L
    private var editDiverged = false
    private var appContext: Context? = null
    private var rawSp: SharedPreferences? = null

    private val stateFlow = MutableStateFlow(Token(false, Screen.COVER))
    val state: StateFlow<Token> get() = stateFlow

    /** Bumped when which keys are per screen changes ([onScopesChanged]): DataStore readers read again. */
    private val scopesFlow = MutableStateFlow(0)
    val scopesVersion: StateFlow<Int> get() = scopesFlow

    private val uiFlow = MutableStateFlow(UiState(false, Screen.COVER))
    val uiState: StateFlow<UiState> get() = uiFlow

    private val listeners = CopyOnWriteArrayList<Runnable>()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val enabledListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key == FoldDevice.KEY_ACT_NOT_FOLDABLE || key == KEY_DEVELOPER_SHOWN) {
            val act = readActNotFoldable(sp)
            if (act != FoldDevice.actNotFoldable) onFoldDeviceChanged(act, "act as a phone that doesn't fold: $act")
        }
        if (key == KEY_ENABLED) {
            val on = sp.getBoolean(KEY_ENABLED, false)
            if (on != enabled) {
                enabled = on
                suspended = false
                publish()
            }
        }
    }

    /** Reads the switch. Safe to call more than once; the preference managers call it first. */
    @JvmStatic
    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext ?: context
            appContext = app
            val sp = LauncherPrefs.getPrefs(app)
            rawSp = sp
            enabled = runCatching { sp.getBoolean(KEY_ENABLED, false) }.getOrDefault(false)
            FoldDevice.actNotFoldable = readActNotFoldable(sp)
            // Whether the hardware folds, before Launcher3 has a device type (FoldHardware tells FoldDevice)
            runCatching { LawnchairWindowManagerProxy.isFoldable(app) }
            FoldDevice.addListener { onFoldDeviceChanged(null, "device type") }
            // Per-screen trim: the moved keys read per screen until its migration has run
            SettingScopes.trimPending = runCatching {
                sp.getInt(PerScreenTrim.KEY_DONE, 0) != PerScreenTrim.DONE
            }.getOrDefault(true)
            // Glance backdrop per screen: one shared value until the inner copies are seeded
            SettingScopes.plateSplitPending = runCatching {
                sp.getInt(GlancePlateSplit.KEY_DONE, 0) != GlancePlateSplit.DONE
            }.getOrDefault(true)
            // Glance height per screen: one shared value until the inner copy is seeded
            SettingScopes.heightSplitPending = runCatching {
                sp.getInt(GlanceHeightSplit.KEY_DONE, 0) != GlanceHeightSplit.DONE
            }.getOrDefault(true)
            checkCrashLoop(sp)
            migrateScreenOnly(sp)
            displayScreen = physicalScreen(app) ?: screenOf(app.resources.configuration)
            runCatching { FoldMotion.seedFoldScreen(displayScreen) }
            sp.registerOnSharedPreferenceChangeListener(enabledListener)
            registerDisplayListener(app)
            initialized = true
            val token = computeToken()
            stateFlow.value = token
            uiFlow.value = uiStateNow()
            noteDisplaySize(app)
            Log.d(TAG, "init: enabled=$enabled display=$displayScreen")
        }
    }

    /**
     * Whether the stored switch says separate settings (what migrations and backups go by; a
     * device that doesn't fold keeps it as it was). What is read now: [isSeparate].
     */
    @JvmStatic
    fun isEnabled(): Boolean = enabled

    /**
     * Whether the screens have their own settings now: the switch is on and this is a foldable
     * ([FoldDevice]). A device that doesn't fold is one screen, with the cover's (shared) values.
     */
    @JvmStatic
    fun isSeparate(): Boolean = separate

    /** [enabled] on a device that folds ([isSeparate]). */
    private val separate: Boolean get() = enabled && FoldDevice.isFoldable

    /**
     * Whether this device folds changed (the developer option, [act] when it is that, or Launcher3's
     * device type): every reader takes the new scope, and the launcher is rebuilt if its values changed.
     */
    private fun onFoldDeviceChanged(act: Boolean?, reason: String) {
        val was = effective()
        if (act != null) FoldDevice.actNotFoldable = act
        Log.d(TAG, "foldable ${FoldDevice.isFoldable} ($reason)")
        publish()
        if (enabled && !suspended && !editing && was != effective() && LawnchairLauncher.instance != null) scheduleReapply()
    }

    /** The developer option, counted only while Developer options is shown. */
    private fun readActNotFoldable(sp: SharedPreferences): Boolean = runCatching {
        sp.getBoolean(FoldDevice.KEY_ACT_NOT_FOLDABLE, false) && sp.getBoolean(KEY_DEVELOPER_SHOWN, false)
    }.getOrDefault(false)

    /**
     * Folds per-screen copies of settings used on one screen only into their one value, from the
     * screen they apply to ([ScreenOnly.migration]); the DataStore's are folded by
     * PreferenceManager2. Nothing to do once done.
     */
    private fun migrateScreenOnly(sp: SharedPreferences) {
        runCatching {
            val plan = ScreenOnly.migration(sp.all, enabled)
            if (plan.isEmpty) return
            val editor = sp.edit()
            plan.remove.forEach { editor.remove(it) }
            plan.put.forEach { (key, value) -> putAny(editor, key, value) }
            editor.commit()
            Log.d(TAG, "screen-only settings: one value for ${plan.remove.map(::baseKeyOf)}")
        }.onFailure { Log.e(TAG, "screen-only migration failed", it) }
    }

    /** The screen whose values are read and written now ([Screen.COVER] when the switch is off). */
    @JvmStatic
    fun effective(): Screen {
        val forced = forcedScreen.get() ?: return stateFlow.value.screen
        return if (separate && !suspended) forced else Screen.COVER
    }

    // ---- Building for a screen ----

    private val forcedScreen = ThreadLocal<Screen?>()

    /**
     * While a DeviceProfile (or the grid overrides) is built for one screen, every preference read
     * on this thread resolves to that screen's value, whichever screen is in front. So the
     * launcher's profiles for the cover and the inner screen each carry their own settings, built
     * ahead of time, and a fold just swaps them like Launcher3 always does. Returns the previous
     * value for [endBuilding].
     */
    @JvmStatic
    fun beginBuilding(isTablet: Boolean): Any? {
        val previous = forcedScreen.get()
        forcedScreen.set(if (isTablet) Screen.INNER else Screen.COVER)
        return previous
    }

    @JvmStatic
    fun endBuilding(previous: Any?) {
        forcedScreen.set(previous as? Screen)
    }

    inline fun <T> building(screen: Screen, block: () -> T): T {
        val previous = beginBuilding(screen == Screen.INNER)
        try {
            return block()
        } finally {
            endBuilding(previous)
        }
    }

    /** Whether reads now are for a profile being built (caches of the screen in use are skipped). */
    @JvmStatic
    fun isBuilding(): Boolean = forcedScreen.get() != null

    // ---- Settings that need the launcher recreated ----

    /**
     * Per-screen settings the launcher only reads when it's created (their setting recreates it):
     * when one differs between the screens, a fold still recreates the launcher, hidden (its
     * window is cleared and touches dropped from the moment the system switches screens).
     * Everything else follows the fold live: values in the DeviceProfile are built per screen
     * ahead of time, and the rest is re-read by the fold's own rebind and the preference
     * listeners. The launcher SharedPreferences register theirs from their change listener
     * ([markNeedsRecreate]); the DataStore ones are listed here.
     */
    private val recreateKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply {
        // Only keys that can be per screen (FoldRecreate.DATASTORE_KEYS, FoldRecreateTest)
        addAll(FoldRecreate.DATASTORE_KEYS)
    }

    @JvmStatic
    fun markNeedsRecreate(key: String) {
        recreateKeys.add(key)
    }

    /** The screen the launcher is showing on. */
    @JvmStatic
    fun displayScreen(): Screen = displayScreen

    /** Inner screen (wide, 600dp and up) or cover, from a configuration. */
    @JvmStatic
    fun screenOf(config: Configuration): Screen =
        if (config.smallestScreenWidthDp >= 600) Screen.INNER else Screen.COVER

    private fun computeToken(): Token {
        // A device that doesn't fold is one screen: the cover's (shared) values, whatever is stored
        if (!separate || suspended) return Token(false, Screen.COVER)
        // Developer options › Force screen profile: the forced screen's settings, Settings open or not.
        // B+: Settings never picks a screen of its own (no peek): it shows the screen you're
        // holding, which is the one the launcher is on, so Settings can't change what it reads.
        val screen = editState.forced ?: displayScreen
        return Token(true, screen)
    }

    /** Settings: on a device that doesn't fold, one screen (the cover's values, no split, no hint). */
    private fun uiStateNow() = if (FoldDevice.isFoldable) {
        UiState(enabled, displayScreen, displayScreen)
    } else {
        UiState(false, Screen.COVER, Screen.COVER)
    }

    private fun publish() {
        val old = stateFlow.value
        val token = computeToken()
        uiFlow.value = uiStateNow()
        if (token == old) return
        stateFlow.value = token
        Log.d(TAG, "scope $old -> $token (display=$displayScreen editing=$editing)")
        runOnMain { listeners.forEach { runCatching { it.run() }.onFailure { e -> Log.e(TAG, "listener", e) } } }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }

    /**
     * Which keys are per screen changed (per-screen trim, its Undo or a restore): every preference
     * reads its value again and, when [rebuild] and the screens are separate, the launcher is
     * rebuilt once so settings it only reads at start take the new value.
     */
    @JvmStatic
    fun onScopesChanged(rebuild: Boolean) {
        memoRaw = null
        memoView = null
        scopesFlow.value = scopesFlow.value + 1
        runOnMain {
            uiFlow.value = uiStateNow()
            listeners.forEach { runCatching { it.run() }.onFailure { e -> Log.e(TAG, "listener", e) } }
            if (rebuild && separate && LawnchairLauncher.instance != null) scheduleReapply()
        }
    }

    /** [listener] runs on the main thread each time [effective] changes. */
    @JvmStatic
    fun addListener(listener: Runnable) {
        listeners.addIfAbsent(listener)
    }

    @JvmStatic
    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    // ---- Launcher ----

    /**
     * Called by the launcher with each new device profile: notes which screen it is on. When it
     * moved to the other screen and the two screens' settings differ, the launcher is rebuilt
     * with the new screen's settings.
     */
    @JvmStatic
    fun onDeviceProfile(isTablet: Boolean) {
        if (!initialized) return
        // Fold: the screen comes from the display itself, never from the profile: a launcher
        // created or recreated mid-fold gets a profile for the screen it was started on (and one
        // that's being destroyed still gets profile changes), which made the scope flip between
        // the screens several times a second, each flip rebuilding the launcher.
        val physical = appContext?.let(::physicalScreen)
        val fromProfile = if (isTablet) Screen.INNER else Screen.COVER
        if (physical != null && physical != fromProfile) {
            Log.d(TAG, "profile is for $fromProfile but the display is $physical; using the display")
        }
        moveTo(physical ?: fromProfile, "profile")
    }

    /**
     * The screen in front, from the default display's real size (the panel the system shows):
     * smallest width 600dp and up is the inner screen. Null if it can't be read.
     */
    @JvmStatic
    fun physicalScreen(context: Context): Screen? {
        try {
            val dm = context.getSystemService(DisplayManager::class.java) ?: return null
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0 || metrics.density <= 0f) return null
            val smallestDp = minOf(metrics.widthPixels, metrics.heightPixels) / metrics.density
            return if (smallestDp >= 600f) Screen.INNER else Screen.COVER
        } catch (t: RuntimeException) {
            Log.w(TAG, "can't read the display", t)
            return null
        }
    }

    /**
     * Two panel sizes of the default display seen = a foldable, even if nothing else says so
     * ([app.lawnchair.util.FoldHardware]). Only at start and on a display change.
     */
    private fun noteDisplaySize(context: Context) {
        runCatching {
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            if (metrics.density <= 0f) return
            val smallestDp = (minOf(metrics.widthPixels, metrics.heightPixels) / metrics.density).toInt()
            app.lawnchair.util.FoldHardware.noteDisplaySize(
                context,
                app.lawnchair.util.FoldHardware.DisplaySize(metrics.widthPixels, metrics.heightPixels, smallestDp),
            )
        }.onFailure { Log.w(TAG, "can't note the display size", it) }
    }

    private var displayListenerRegistered = false

    /** The system swapping panels is the moment to switch, before the launcher draws there. */
    private fun registerDisplayListener(app: Context) {
        if (displayListenerRegistered) return
        runCatching {
            val dm = app.getSystemService(DisplayManager::class.java) ?: return
            dm.registerDisplayListener(object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY) return
                    noteDisplaySize(app)
                    physicalScreen(app)?.let {
                        // Home guard: home is looked at 1.5 s after every fold change (HomeGuard)
                        runCatching { FoldMotion.onFoldChanged(it) }
                        moveTo(it, "display")
                    }
                }
            }, handler)
            displayListenerRegistered = true
        }.onFailure { Log.w(TAG, "display listener failed", it) }
    }

    @Volatile private var lastRecreateAt = 0L

    private fun moveTo(screen: Screen, source: String) {
        if (screen == displayScreen) return
        displayScreen = screen
        // Settings follows the hinge: a fold or unfold switches the screen it edits and ends a
        // peek at the other one (settings side only; the launcher handling below is unchanged)
        if (editState.onPhysicalChanged()) Log.d(TAG, "peek ended by the fold ($source)")
        try {
            val wasEffective = effective()
            if (editing && separate && !suspended) noteFoldWhileEditing()
            publish()
            if (separate && !suspended && !editing && wasEffective != effective()) {
                val differing = differingKeys()
                val recreate = differing.filter { it in recreateKeys }
                if (recreate.isEmpty()) {
                    Log.d(TAG, "launcher moved to $screen ($source); ${differing.size} settings differ, applied live")
                } else {
                    Log.d(TAG, "launcher moved to $screen ($source); recreating hidden for $recreate")
                    recreateHidden()
                }
            }
        } catch (t: Throwable) {
            fallBackToShared("switching to $screen failed", t)
        }
    }

    // ---- Safety ----

    /**
     * Whether the launcher should drop touches: a rebuild for the other screen is pending or
     * running (its pages are removed and bound again, which a touch must not land in).
     */
    @JvmStatic
    fun shouldBlockTouches(): Boolean = SystemClock.uptimeMillis() < blockTouchesUntil

    // ---- Hidden rebuild: showing the launcher again ----

    private val revealGate = RevealGate(REVEAL_TIMEOUT_MS)

    /**
     * The window content hidden for the rebuild. Weak: the system may hand this same DecorView to
     * the recreated launcher (a relaunch with preserveWindow=true keeps the window) or drop it.
     */
    private var hiddenDecor: java.lang.ref.WeakReference<android.view.View>? = null

    /** The launcher that was hidden: its own (old) binds and resumes don't show it again. */
    private var hiddenLauncher: java.lang.ref.WeakReference<Any>? = null

    private val revealTimeout = Runnable { reveal("timeout") }

    /** Whether [launcher] is the one being rebuilt (its signals are about the old layout). */
    private fun isHiddenLauncher(launcher: Any?): Boolean =
        launcher != null && hiddenLauncher?.get() === launcher

    /** Hides [launcher]'s window content (the wallpaper shows) until [reveal]; the hard timeout always shows it. */
    private fun hideForRebuild(launcher: LawnchairLauncher) {
        val decor = launcher.window?.decorView ?: return
        decor.alpha = 0f
        hiddenDecor = java.lang.ref.WeakReference(decor)
        hiddenLauncher = java.lang.ref.WeakReference(launcher)
        revealGate.hide(SystemClock.uptimeMillis())
        handler.removeCallbacks(revealTimeout)
        handler.postDelayed(revealTimeout, REVEAL_TIMEOUT_MS)
        Log.d(TAG, "hidden for a rebuild (shown again on bind / first frame, at the latest in $REVEAL_TIMEOUT_MS ms)")
    }

    /**
     * Shows the launcher hidden for a rebuild again, on the main thread: the window content that
     * was hidden and the current launcher's (they're the same view when the system kept the
     * window across the recreate, which is why showing it only from the old launcher, already
     * destroyed by then, left the home screen invisible). Does nothing when nothing is hidden.
     * Logs "revealed after Xms (reason)".
     */
    @JvmStatic
    fun reveal(reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { reveal(reason) }
            return
        }
        val elapsed = revealGate.reveal(SystemClock.uptimeMillis()) ?: return
        handler.removeCallbacks(revealTimeout)
        runCatching { hiddenDecor?.get()?.alpha = 1f }
        hiddenDecor = null
        hiddenLauncher = null
        runCatching { LawnchairLauncher.instance?.window?.peekDecorView()?.alpha = 1f }
        // Nothing to wait for any more: touches go through (after a frame for the first layout)
        if (blockTouchesUntil != 0L) {
            blockTouchesUntil = minOf(blockTouchesUntil, SystemClock.uptimeMillis() + 100)
        }
        Log.d(TAG, "revealed after ${elapsed}ms ($reason)")
    }

    /** Whether the launcher's window content is hidden for a rebuild right now. */
    @JvmStatic
    fun isHiddenForRebuild(): Boolean = revealGate.isHidden

    /** How long it has been hidden for a rebuild (0 when it isn't), for the home guard. */
    @JvmStatic
    fun hiddenForRebuildMs(): Long =
        if (revealGate.isHidden) (SystemClock.uptimeMillis() - revealGate.hiddenAt).coerceAtLeast(0L) else 0L

    /**
     * The (recreated) launcher bound its workspace: show it once that's drawn (next frame), or at
     * the latest by the timeout.
     */
    @JvmStatic
    fun onLauncherBound(launcher: Any?, root: android.view.View?) {
        if (!revealGate.isHidden || isHiddenLauncher(launcher)) return
        if (root == null) {
            reveal("workspace bound")
        } else {
            root.post { reveal("workspace bound") }
        }
    }

    /**
     * The (recreated) launcher resumed: show it after its first frame, in case binding reports
     * nothing (a sync bind before the window was hidden, or no workspace change).
     */
    @JvmStatic
    fun onLauncherResumed(launcher: LawnchairLauncher) {
        if (!revealGate.isHidden || isHiddenLauncher(launcher)) return
        // The recreated launcher's window starts visible unless the system kept the hidden one
        runCatching {
            val decor = launcher.window?.peekDecorView()
            if (decor != null && decor !== hiddenDecor?.get() && decor.alpha == 1f) {
                reveal("new window")
                return
            }
        }
        val root = launcher.window?.peekDecorView()
        if (root == null) {
            reveal("resumed")
            return
        }
        root.viewTreeObserver.addOnDrawListener(
            object : android.view.ViewTreeObserver.OnDrawListener {
                private var done = false
                override fun onDraw() {
                    if (done) return
                    done = true
                    // Listeners can't be removed while the tree is drawing
                    root.post {
                        runCatching { root.viewTreeObserver.removeOnDrawListener(this) }
                        reveal("first frame after resume")
                    }
                }
            },
        )
    }

    /** The rebuilt launcher is showing: touches go through again, and the rebuild didn't crash. */
    @JvmStatic
    fun onLauncherReady() {
        // Settings redesign, dock icons and drawer columns step (once; needs the grid)
        appContext?.let { runCatching { SettingsRedesignMigration.runPairsLater(it) } }
        if (blockTouchesUntil != 0L) {
            // Leave a frame or two for the first page to be bound and laid out
            blockTouchesUntil = minOf(blockTouchesUntil, SystemClock.uptimeMillis() + 250)
        }
        val sp = rawSp ?: return
        if (sp.contains(KEY_REAPPLY_AT) || sp.getInt(KEY_CRASHES, 0) != 0) {
            handler.postDelayed({
                if (!reapplyPending) {
                    runCatching { sp.edit().remove(KEY_REAPPLY_AT).putInt(KEY_CRASHES, 0).apply() }
                }
            }, 3000)
        }
    }

    /**
     * A per-screen rebuild that keeps crashing the launcher would make it unusable. Each rebuild
     * notes when it started and the launcher clears the note once it's showing again; a note
     * found at start-up means the process died during a rebuild. After two, separate settings
     * are suspended (both screens use the cover's, which are the shared ones) until the switch
     * is turned on again.
     */
    private fun checkCrashLoop(sp: SharedPreferences) {
        runCatching {
            suspended = sp.getBoolean(KEY_SUSPENDED, false)
            val at = sp.getLong(KEY_REAPPLY_AT, 0L)
            if (at == 0L) return
            val crashes = sp.getInt(KEY_CRASHES, 0) + 1
            val editor = sp.edit().remove(KEY_REAPPLY_AT).putInt(KEY_CRASHES, crashes)
            Log.w(TAG, "launcher restarted during a per-screen rebuild ($crashes)")
            if (crashes >= 2 && enabled) {
                suspended = true
                editor.putBoolean(KEY_SUSPENDED, true).putInt(KEY_CRASHES, 0)
                Log.e(TAG, "per-screen rebuilds keep crashing; using the cover's (shared) settings on both screens")
            }
            editor.commit()
        }.onFailure { Log.e(TAG, "crash check failed", it) }
    }

    private fun fallBackToShared(reason: String, t: Throwable?) {
        Log.e(TAG, "$reason; using the cover's (shared) settings on both screens", t)
        handler.removeCallbacks(reapplyRunnable)
        handler.removeCallbacks(deferredRecreate)
        reapplyPending = false
        blockTouchesUntil = 0L
        runCatching { reveal("fell back to shared settings") }
        if (suspended) return
        suspended = true
        runCatching { rawSp?.edit()?.putBoolean(KEY_SUSPENDED, true)?.apply() }
        runCatching { publish() }
    }

    // ---- Settings ----

    /**
     * Settings came to the front on a screen that is [current] (its configuration): it edits the
     * screen the phone is using (or keeps a peek at the other one from before a short leave). The
     * display is read again first, in case the panel swapped while nothing was listening.
     */
    @JvmStatic
    fun beginEditing(current: Screen) {
        editing = true
        val physical = appContext?.let(::physicalScreen) ?: current
        if (physical != displayScreen) moveTo(physical, "settings") else publish()
    }

    /**
     * While Settings is in front the launcher isn't rebuilt on a fold (Settings edits that
     * screen's values). When a setting the launcher only reads when created differs between the
     * screens, it's rebuilt for its screen once Settings leaves the front, as after a peek.
     */
    private fun noteFoldWhileEditing() {
        if (editDiverged) return
        if (differingKeys().any { it in recreateKeys }) editDiverged = true
    }

    /**
     * Settings was opened afresh (a fresh start, a new intent, back after more than 10 s away):
     * end a peek, so it edits the screen the phone is using.
     */
    @JvmStatic
    fun resetEditScreen() {
        editState.reset()
        if (initialized) publish()
    }

    /**
     * The Cover / Inner pill in Settings: [screen] is the screen to edit. The other screen than
     * the one in use is a peek, ended by the next fold or unfold ([ScreenEditState]).
     */
    @JvmStatic
    fun setEditScreen(screen: Screen) {
        Log.d(TAG, "setEditScreen($screen) ignored: Settings follows the screen in use")
    }

    /** Developer options › Force screen profile: the forced screen, or null (Automatic). */
    @JvmStatic
    fun forcedProfile(): Screen? = editState.forced

    /**
     * Developer options › Force screen profile: uses [screen]'s settings whichever way the phone
     * is (null: Automatic, follows the hinge). In memory only, so Origami starts on Automatic.
     * The device profiles stay built per screen (grid and sizes follow the real screen); the
     * launcher is rebuilt with the forced screen's other settings once Settings leaves the front.
     */
    @JvmStatic
    fun setForcedProfile(screen: Screen?) {
        if (editState.forced == screen) return
        val was = effective()
        editState.force(screen)
        Log.d(TAG, "forced screen profile: ${screen ?: "automatic"}")
        publish()
        if (separate && !suspended && was != effective()) {
            if (editing) editDiverged = true else scheduleReapply()
        }
    }

    /**
     * Whether any per-screen setting among [keys] (a Settings page's) reads differently on the
     * two screens. Reads the stored values of the launcher SharedPreferences, Folder style and
     * the DataStore ([dataStore]: its stored values, both screens' keys; the cached ones when
     * null); false when they can't be read.
     */
    @JvmStatic
    fun differsBetweenScreens(keys: Collection<String>, dataStore: Preferences? = null): Boolean {
        if (keys.isEmpty()) return false
        val app = appContext ?: return false
        return runCatching { differingAmong(app, keys, dataStore).isNotEmpty() }
            .onFailure { Log.e(TAG, "comparing a page's settings failed", it) }.getOrDefault(false)
    }

    /**
     * Settings left the front. If it edited the screen the launcher isn't on, the launcher
     * (which settings changes may have rebuilt with those values) is rebuilt with its own.
     */
    @JvmStatic
    fun endEditing(finishing: Boolean) {
        editing = false
        if (finishing) editState.reset()
        val diverged = editDiverged
        editDiverged = false
        publish()
        if (diverged && separate) scheduleReapply()
    }

    /**
     * Turns separate settings on or off. Turning it on copies the current values to the inner
     * screen first (the cover keeps them where they are), so nothing changes until a screen's
     * settings are changed. Turning it off goes back to the cover's settings for both screens;
     * the inner screen's copies stay in the files but aren't read (turning it on again copies
     * the current values over them).
     */
    fun setEnabled(context: Context, on: Boolean, onDone: (() -> Unit)? = null) {
        init(context)
        val app = context.applicationContext
        scope.launch {
            val ok = runCatching {
                if (on && !enabled) copyCurrentToInner(app)
                withContext(Dispatchers.IO) {
                    // Same settings on (only called when nothing differs): dock icons and drawer
                    // columns take their one value (ScreenPairs); the per-screen keys stay as they are
                    if (!on) ScreenPairsStore.join(app, keepInner = false, recordUndo = false)
                    rawSp?.edit()?.putBoolean(KEY_ENABLED, on)?.remove(KEY_SUSPENDED)
                        ?.remove(KEY_REAPPLY_AT)?.remove(KEY_CRASHES)?.commit()
                }
            }.onFailure { Log.e(TAG, "setEnabled($on) failed", it) }.isSuccess
            if (ok) {
                val wasInnerDifferent = !on && displayScreen == Screen.INNER && screensDiffer()
                enabled = on
                publish()
                // Dock icons and drawer columns read the switch (ScreenPairs): rebuild the profiles
                reloadProfiles(app)
                if (wasInnerDifferent) scheduleReapply()
            }
            onDone?.invoke()
        }
    }

    /**
     * B+: "Same settings on both screens" turned on while some settings differ, with the screen
     * whose values to keep ([keep], the turn-on dialog's Keep cover / Keep inner). Backs up every
     * store first, copies [keep]'s per-screen values to the other screen, then turns separate
     * settings off. The launcher is rebuilt when the screen it is on takes the other's values.
     * [onDone] runs on the main thread with whether it worked; on failure nothing is turned off.
     */
    fun joinScreens(context: Context, keep: Screen, onDone: ((Boolean) -> Unit)? = null) {
        init(context)
        val app = context.applicationContext
        scope.launch {
            val ok = runCatching {
                val backup = SettingsBPlusMigration.backupNow(app, "before Same settings on both screens, keeping $keep")
                check(backup != null) { "backup failed" }
                // Dock icons and drawer columns: the one value from the kept screen (with an Undo line)
                withContext(Dispatchers.IO) { check(ScreenPairsStore.join(app, keepInner = keep == Screen.INNER)) { "pairs" } }
                if (keep == Screen.COVER) {
                    copyCurrentToInner(app)
                } else {
                    val prefs = PreferenceManager.getInstance(app)
                    withContext(Dispatchers.IO) {
                        copyInnerToBase(LauncherPrefs.getPrefs(app), prefs.prefsMap.keys)
                        copyInnerToBase(FoldFolderStyle.rawPrefs(app), FoldFolderStyle.ALL_KEYS)
                    }
                    PreferenceManager2.getInstance(app).copyInnerToCover()
                }
                withContext(Dispatchers.IO) {
                    rawSp?.edit()?.putBoolean(KEY_ENABLED, false)?.remove(KEY_SUSPENDED)
                        ?.remove(KEY_REAPPLY_AT)?.remove(KEY_CRASHES)?.commit()
                }
            }.onFailure { Log.e(TAG, "joinScreens($keep) failed; screens stay separate", it) }.isSuccess
            if (ok) {
                Log.d(TAG, "same settings on both screens, kept the $keep screen's")
                enabled = false
                publish()
                reloadProfiles(app)
                if (keep != displayScreen) scheduleReapply()
            }
            onDone?.invoke(ok)
        }
    }

    /**
     * Origami: copies every per-screen setting from [from] to the other screen (Settings' per-screen
     * sheet: "Copy Cover → Inner" / "Copy Inner → Cover"), then rebuilds the launcher with the
     * screen it is on. [onDone] runs on the main thread with whether it worked.
     */
    fun copyScreen(context: Context, from: Screen, onDone: ((Boolean) -> Unit)? = null) {
        init(context)
        val app = context.applicationContext
        scope.launch {
            val ok = runCatching {
                if (from == Screen.COVER) {
                    copyCurrentToInner(app)
                } else {
                    val prefs = PreferenceManager.getInstance(app)
                    withContext(Dispatchers.IO) {
                        copyInnerToBase(LauncherPrefs.getPrefs(app), prefs.prefsMap.keys)
                        copyInnerToBase(FoldFolderStyle.rawPrefs(app), FoldFolderStyle.ALL_KEYS)
                    }
                    PreferenceManager2.getInstance(app).copyInnerToCover()
                    Log.d(TAG, "copied the inner screen's settings to the cover")
                }
            }.onFailure { Log.e(TAG, "copyScreen($from) failed", it) }.isSuccess
            if (ok && enabled) {
                publish()
                scheduleReapply()
            }
            onDone?.invoke(ok)
        }
    }

    /**
     * Origami: copies the per-screen settings [keys] (stored keys, as [differingKeys] gives them)
     * from [from] to the other screen (Settings' Match on one setting or one page), then rebuilds
     * the launcher with the screen it is on. [onDone] runs on the main thread with whether it worked.
     */
    fun copyKeys(context: Context, keys: Collection<String>, from: Screen, onDone: ((Boolean) -> Unit)? = null) {
        init(context)
        val app = context.applicationContext
        val perScreen = keys.filter(::isPerScreen)
        scope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    copyBetween(LauncherPrefs.getPrefs(app), perScreen, from)
                    copyBetween(FoldFolderStyle.rawPrefs(app), perScreen.filter { it in FoldFolderStyle.ALL_KEYS }, from)
                }
                PreferenceManager2.getInstance(app).copyKeys(perScreen, coverToInner = from == Screen.COVER)
                Log.d(TAG, "copied ${perScreen.size} settings from $from")
            }.onFailure { Log.e(TAG, "copyKeys($from) failed", it) }.isSuccess
            if (ok && enabled) {
                publish()
                scheduleReapply()
            }
            onDone?.invoke(ok)
        }
    }

    /** Copies each of [keys] that [sp] holds from [from]'s key to the other screen's. */
    private fun copyBetween(sp: SharedPreferences, keys: Collection<String>, from: Screen) {
        val all = sp.all
        val editor = sp.edit()
        var changed = false
        for (key in keys) {
            val inner = key + INNER_SUFFIX
            if (!all.containsKey(key) && !all.containsKey(inner)) continue
            val source = if (from == Screen.COVER) key else inner
            val target = if (from == Screen.COVER) inner else key
            val value = all[source]
            if (value == null) editor.remove(target) else putAny(editor, target, value)
            changed = true
        }
        if (changed) editor.commit()
    }

    /** Copies each per-screen key's inner value in [keys] to the key itself (or removes it when unset). */
    private fun copyInnerToBase(sp: SharedPreferences, keys: Collection<String>) {
        val all = sp.all
        val editor = sp.edit()
        for (key in keys) {
            if (!isPerScreen(key)) continue
            val value = all[key + INNER_SUFFIX]
            if (value == null) editor.remove(key) else putAny(editor, key, value)
        }
        editor.commit()
    }

    private suspend fun copyCurrentToInner(app: Context) {
        val prefs = PreferenceManager.getInstance(app)
        withContext(Dispatchers.IO) {
            copySharedPreferences(LauncherPrefs.getPrefs(app), prefs.prefsMap.keys)
            copySharedPreferences(FoldFolderStyle.rawPrefs(app), FoldFolderStyle.ALL_KEYS)
        }
        PreferenceManager2.getInstance(app).copyCoverToInner()
        Log.d(TAG, "copied current settings to the inner screen")
    }

    /** Copies each per-screen key in [keys] to its inner key (or removes the inner key when unset). */
    private fun copySharedPreferences(sp: SharedPreferences, keys: Collection<String>) {
        val all = sp.all
        val editor = sp.edit()
        for (key in keys) {
            if (!isPerScreen(key)) continue
            val inner = key + INNER_SUFFIX
            val value = all[key]
            if (value == null) editor.remove(inner) else putAny(editor, inner, value)
        }
        editor.commit()
    }

    @Suppress("UNCHECKED_CAST")
    internal fun putAny(editor: SharedPreferences.Editor, key: String, value: Any) {
        when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value as Set<String>)
            else -> Log.w(TAG, "can't copy $key (${value.javaClass.simpleName})")
        }
    }

    /**
     * The per-screen settings that read differently on the two screens (see [differingAmong]);
     * [dataStore]: the DataStore's stored values to compare (the cached ones when null).
     */
    @JvmStatic
    @JvmOverloads
    fun differingKeys(dataStore: Preferences? = null): Set<String> {
        val app = appContext ?: return emptySet()
        return runCatching { differingAmong(app, null, dataStore) }
            .onFailure { Log.e(TAG, "comparing screens failed", it) }.getOrDefault(emptySet())
    }

    /** Whether any per-screen setting reads differently on the two screens. */
    @JvmStatic
    fun screensDiffer(): Boolean {
        val app = appContext ?: return false
        return runCatching { differingAmong(app, null, null).isNotEmpty() }.getOrDefault(true)
    }

    /**
     * The per-screen settings among [keys] (every one when null) whose value reads differently on
     * the two screens: what each screen reads, with a key that isn't set on a screen read as its
     * default there ([ScreenEditState.differing]), not whether the inner screen has a key of its
     * own. A setting changed and changed back, or set to the other screen's value, no longer
     * differs. Folder style compares what its getters read ([FoldFolderStyleValues]).
     */
    private fun differingAmong(app: Context, keys: Collection<String>?, dataStore: Preferences?): Set<String> {
        val out = LinkedHashSet<String>()
        val prefsMap = PreferenceManager.getInstance(app).prefsMap
        val main = ScreenEditState.Store(LauncherPrefs.getPrefs(app).all) { key ->
            prefsMap[key]?.let { pref -> runCatching { pref.storedDefault() }.getOrNull() }
        }
        out += ScreenEditState.differing(keys ?: prefsMap.keys, listOf(main), ::isPerScreen)

        val folderKeys = keys?.filter { it in FoldFolderStyle.ALL_KEYS } ?: FoldFolderStyle.ALL_KEYS
        if (folderKeys.isNotEmpty()) {
            out += FoldFolderStyleValues.differing(FoldFolderStyle.rawPrefs(app).all, folderKeys, ::isPerScreen)
        }

        val prefs2 = PreferenceManager2.getInstance(app)
        val raw = (dataStore ?: prefs2.getRawCachedPreferences()).asMap()
        val byName = raw.entries.associate { it.key.name to it.value }
        val defaults = prefs2.storedDefaultsByKeyName
        val dataStoreKeys = keys ?: byName.keys.mapTo(LinkedHashSet()) { baseKeyOf(it) }
        out += ScreenEditState.differing(dataStoreKeys, listOf(ScreenEditState.Store(byName) { defaults[it] }), ::isPerScreen)
        return out
    }

    /** Exactly the same stored value (an edit to write back, not a comparison of the screens). */
    private fun sameValue(a: Any?, b: Any?): Boolean = when {
        a is ByteArray && b is ByteArray -> a.contentEquals(b)
        else -> a == b
    }

    @Volatile private var reapplyPending = false

    private val reapplyRunnable = Runnable {
        reapplyPending = false
        val app = appContext ?: return@Runnable
        lastRecreateAt = SystemClock.uptimeMillis()
        Log.d(TAG, "reapply for ${effective()}")
        blockTouchesUntil = SystemClock.uptimeMillis() + BLOCK_TOUCHES_MAX_MS
        runCatching { rawSp?.edit()?.putLong(KEY_REAPPLY_AT, System.currentTimeMillis())?.commit() }
        try {
            InvariantDeviceProfile.INSTANCE.get(app).onPreferencesChanged(app)
            LawnchairLauncher.instance?.recreateIfNotScheduled()
        } catch (t: Throwable) {
            fallBackToShared("rebuild for ${effective()} failed", t)
        }
    }

    /**
     * The last resort on a fold: a setting the launcher only reads when created differs between
     * the screens. Runs straight after the fold's configuration change, before the launcher draws
     * on the new screen: its window content is hidden (the wallpaper shows) and touches are
     * dropped until the recreated launcher has bound and drawn ([onLauncherBound],
     * [onLauncherResumed]), and never longer than [REVEAL_TIMEOUT_MS] ([reveal]). The profiles
     * are already built per screen, so there's no grid reload.
     */
    private fun recreateHidden() {
        val now = SystemClock.uptimeMillis()
        // At most one rebuild per MIN_RECREATE_INTERVAL_MS. A second request soon after is a fold
        // back (or a bounce): it waits for the end of the window and is done then only if the
        // launcher in front was created for the other screen (AI review 31 Dec 2026, item 4;
        // before, it was dropped and the cover kept the inner screen's create-only settings).
        when (val decision = FoldRecreate.decide(now, lastRecreateAt, reapplyPending, MIN_RECREATE_INTERVAL_MS)) {
            FoldRecreate.Decision.AlreadyQueued -> {
                Log.d(TAG, "rebuild already queued; not again")
                return
            }
            is FoldRecreate.Decision.Defer -> {
                Log.d(TAG, "rebuild done ${now - lastRecreateAt} ms ago; checking again in ${decision.delayMs} ms")
                handler.removeCallbacks(deferredRecreate)
                handler.postDelayed(deferredRecreate, decision.delayMs)
                return
            }
            FoldRecreate.Decision.Now -> Unit
        }
        handler.removeCallbacks(deferredRecreate)
        lastRecreateAt = now
        blockTouchesUntil = now + BLOCK_TOUCHES_MAX_MS
        val launcher = LawnchairLauncher.instance ?: return
        runCatching { rawSp?.edit()?.putLong(KEY_REAPPLY_AT, System.currentTimeMillis())?.commit() }
        try {
            // Shown again by the recreated launcher (bound / first frame), or by the timeout
            // whatever happens: not recreated after all, the window kept across the recreate,
            // a bind that never reports. Never depends on this (soon destroyed) launcher.
            // Origami: the rebuild's own "fold timing:" line (measures only)
            FoldBindTimer.onRebuildStart("hidden rebuild: a create-only setting differs between the screens")
            hideForRebuild(launcher)
            handler.postAtFrontOfQueue {
                try {
                    if (!launcher.isDestroyed && !launcher.isFinishing) {
                        launcher.recreateIfNotScheduled()
                    } else {
                        reveal("launcher gone before recreate")
                    }
                } catch (t: Throwable) {
                    reveal("recreate failed")
                    fallBackToShared("hidden recreate failed", t)
                }
            }
        } catch (t: Throwable) {
            reveal("hide failed")
            fallBackToShared("hidden recreate failed", t)
        }
    }

    /** The screen whose settings the launcher in front was created with (null before the first). */
    @Volatile private var launcherBuiltFor: Screen? = null

    /**
     * The launcher is being created: it reads its create-only settings ([recreateKeys]) for the
     * screen in use now. Called first thing in LawnchairLauncher.onCreate.
     */
    @JvmStatic
    fun onLauncherCreated(context: Context) {
        init(context)
        launcherBuiltFor = effective()
    }

    /** A rebuild that came inside the cooldown, checked again once it has passed. */
    private val deferredRecreate = Runnable {
        try {
            if (!separate || suspended || editing || LawnchairLauncher.instance == null) return@Runnable
            val current = effective()
            val differs = differingKeys().any { it in recreateKeys }
            if (FoldRecreate.needsCatchUp(launcherBuiltFor, current, differs)) {
                Log.d(TAG, "launcher was created for $launcherBuiltFor, now on $current; rebuilding hidden")
                recreateHidden()
            } else {
                Log.d(TAG, "deferred rebuild not needed (created for $launcherBuiltFor, on $current)")
            }
        } catch (t: Throwable) {
            fallBackToShared("deferred rebuild failed", t)
        }
    }

    /** Rebuilds the device profiles (a grid reload when they changed), as a setting change does. */
    private fun reloadProfiles(app: Context) {
        handler.post {
            runCatching { InvariantDeviceProfile.INSTANCE.get(app).onPreferencesChanged(app) }
                .onFailure { Log.e(TAG, "profile reload failed", it) }
        }
    }

    /** Rebuilds the device profiles and recreates the launcher with the current screen's settings. */
    @JvmStatic
    fun scheduleReapply() {
        if (suspended) return
        // No touches from now until the rebuilt launcher is showing (or the safety timeout)
        blockTouchesUntil = SystemClock.uptimeMillis() + BLOCK_TOUCHES_MAX_MS
        handler.removeCallbacks(reapplyRunnable)
        reapplyPending = true
        handler.postDelayed(reapplyRunnable, 300)
    }

    // ---- DataStore ----

    @Volatile private var memoRaw: Preferences? = null
    @Volatile private var memoView: Preferences? = null

    /**
     * What DataStore readers see on the current screen: [raw] itself on the cover (or with the
     * switch off); on the inner screen, each per-screen key holds its inner value (or is absent,
     * meaning the default) and the inner keys are hidden.
     */
    @JvmStatic
    fun viewOf(raw: Preferences): Preferences {
        if (effective() != Screen.INNER) return raw
        if (memoRaw === raw) memoView?.let { return it }
        val view = innerView(raw)
        memoView = view
        memoRaw = raw
        return view
    }

    private fun innerView(raw: Preferences): Preferences {
        val out = raw.toMutablePreferences()
        val inner = ArrayList<Pair<String, Any>>()
        for ((key, value) in raw.asMap()) {
            val name = key.name
            if (name.endsWith(INNER_SUFFIX)) {
                val base = name.removeSuffix(INNER_SUFFIX)
                if (isPerScreen(base)) {
                    out.remove(key)
                    inner += base to value
                }
            } else if (isPerScreen(name)) {
                out.remove(key)
            }
        }
        for ((name, value) in inner) out.putRaw(name, value)
        return out.toPreferences()
    }

    /**
     * Applies an edit made on the inner screen's view ([view] -> [edited]) to [raw]: per-screen
     * keys are written to their inner keys, shared keys as they are.
     */
    @Suppress("UNCHECKED_CAST")
    internal fun writeBackInner(raw: Preferences, view: Preferences, edited: Preferences): Preferences {
        val out = raw.toMutablePreferences()
        val before = view.asMap()
        val after = edited.asMap()
        for ((key, value) in after) {
            if (sameValue(before[key], value)) continue
            if (isPerScreen(key.name)) {
                out.removeByName(key.name + INNER_SUFFIX)
                if (!out.putRaw(key.name + INNER_SUFFIX, value)) {
                    Log.w(TAG, "can't store ${key.name} for the inner screen")
                }
            } else {
                out[key as Preferences.Key<Any>] = value
            }
        }
        for (key in before.keys) {
            if (key in after) continue
            out.removeByName(if (isPerScreen(key.name)) key.name + INNER_SUFFIX else key.name)
        }
        return out.toPreferences()
    }

    private fun MutablePreferences.removeByName(name: String) {
        remove(stringPreferencesKey(name)) // keys are equal by name, whatever their type
    }

    /** Stores [value] under [name] with a key of the value's type. */
    @Suppress("UNCHECKED_CAST")
    internal fun MutablePreferences.putRaw(name: String, value: Any): Boolean {
        when (value) {
            is Boolean -> this[booleanPreferencesKey(name)] = value
            is Int -> this[intPreferencesKey(name)] = value
            is Long -> this[longPreferencesKey(name)] = value
            is Float -> this[floatPreferencesKey(name)] = value
            is Double -> this[doublePreferencesKey(name)] = value
            is String -> this[stringPreferencesKey(name)] = value
            is Set<*> -> this[stringSetPreferencesKey(name)] = value as Set<String>
            else -> return false
        }
        return true
    }
}
