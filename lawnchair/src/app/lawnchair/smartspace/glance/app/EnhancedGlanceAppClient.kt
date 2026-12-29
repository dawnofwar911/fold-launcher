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

package app.lawnchair.smartspace.glance.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import androidx.core.content.ContextCompat
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.LauncherVisibility
import app.lawnchair.smartspace.glance.PermissionRequestActivity
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import app.lawnchair.smartspace.model.LawnchairSmartspace
import app.lawnchair.smartspace.model.SmartspaceMode
import app.lawnchair.smartspace.model.SmartspaceTarget
import dev.dawnofwar911.enhancedglance.api.IGlanceListener
import dev.dawnofwar911.enhancedglance.api.IGlanceProvider
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Origami: reads the standalone Enhanced Glance app's cards through its launcher API (v1,
 * docs/LAUNCHER_API.md in the enhanced-glance repo) for the "Enhanced Glance app" Glance provider.
 *
 * [targets] is the app's cards while they can be used, or null when Origami should draw its own
 * built-in Glance instead: the app is missing or was uninstalled, the permission isn't granted, the
 * bind fails, the app died and didn't come back, or it has sent no cards for a while. It recovers
 * by itself when the app is (re)installed (package broadcasts), comes back (the system rebinds), or
 * the permission is granted (checked again whenever home comes into view).
 *
 * Bound only while home is in view ([LauncherVisibility]), as the API asks; the last cards stay up
 * while it is away. Every binder call runs on one background thread.
 */
class EnhancedGlanceAppClient private constructor(context: Context) {

    enum class Status {
        /** The provider isn't chosen; nothing is bound. */
        IDLE,
        NOT_INSTALLED,

        /** Installed, but its API version is older than the one Origami speaks. */
        UNSUPPORTED,
        NO_PERMISSION,
        CONNECTING,
        CONNECTED,

        /** Connected, but the app has sent no cards. */
        EMPTY,
        FAILED,
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val ioDispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "EnhancedGlanceApp") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _installed = MutableStateFlow(false)

    /** Whether an Enhanced Glance app that speaks this API is installed (the provider is offered). */
    val installed: StateFlow<Boolean> = _installed.asStateFlow()

    private val _targets = MutableStateFlow<List<SmartspaceTarget>?>(null)

    /** The app's cards, front card first; null = use the built-in Glance. */
    val targets: StateFlow<List<SmartspaceTarget>?> = _targets.asStateFlow()

    // All of this is only touched on ioDispatcher (ServiceConnection callbacks hop there).
    private var wanted = false
    private var visible = false
    private var bound = false
    private var provider: IGlanceProvider? = null
    private var providerVersion = 0
    private var binder: IBinder? = null
    private var lastGeneration = Long.MIN_VALUE
    private var lastCards: List<SmartspaceTarget> = emptyList()
    private var fallbackJob: Job? = null
    private var unbindJob: Job? = null
    private var rebindJob: Job? = null
    private var rebindAttempts = 0

    private val listener = object : IGlanceListener.Stub() {
        override fun onTargetsChanged(generation: Long) {
            scope.launch {
                if (generation != lastGeneration) load("changed gen=$generation")
            }
        }
    }

    private val deathRecipient = IBinder.DeathRecipient {
        scope.launch {
            Log.w(TAG, "enhanced-app: binderDied")
            onLost("binder died")
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            scope.launch { onConnected(service) }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            // The binding stays; Android reconnects when the app's process comes back.
            scope.launch { onLost("disconnected") }
        }

        override fun onBindingDied(name: ComponentName) {
            scope.launch {
                Log.w(TAG, "enhanced-app: binding died, rebinding")
                unbind()
                scheduleRebind()
            }
        }

        override fun onNullBinding(name: ComponentName) {
            scope.launch {
                Log.w(TAG, "enhanced-app: null binding")
                unbind()
                setStatus(Status.FAILED)
                fallBackNow("null binding")
            }
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.data?.schemeSpecificPart != PACKAGE) return
            Log.i(TAG, "enhanced-app: package ${intent.action?.substringAfterLast('.')}")
            scope.launch {
                if (intent.action == Intent.ACTION_PACKAGE_REMOVED &&
                    !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                ) {
                    unbind()
                }
                // A reinstall or update: start the version check and the bind afresh.
                if (intent.action == Intent.ACTION_PACKAGE_ADDED || intent.action == Intent.ACTION_PACKAGE_REPLACED) {
                    rebindAttempts = 0
                    if (bound && provider == null) unbind()
                }
                evaluate()
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        runCatching {
            // Package broadcasts come from the system and are protected; exported so every Android version delivers them.
            ContextCompat.registerReceiver(appContext, packageReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }.onFailure { Log.w(TAG, "enhanced-app: couldn't watch package changes", it) }

        val prefs2 = PreferenceManager2.getInstance(appContext)
        scope.launch {
            combine(prefs2.smartspaceMode.get(), LauncherVisibility.visible) { mode, isVisible -> mode to isVisible }
                .distinctUntilChanged()
                .collect { (mode, isVisible) ->
                    val becameVisible = isVisible && !visible
                    wanted = mode == EnhancedGlanceAppSmartspace
                    visible = isVisible
                    evaluate()
                    if (becameVisible) {
                        maybeAutoSelect(mode)
                        requestUpdate()
                    }
                }
        }
    }

    /** Re-checks install, permission and binding now (after the permission dialog, from settings). */
    fun refresh() {
        scope.launch {
            rebindAttempts = 0
            evaluate()
            requestUpdate()
        }
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The system dialog for the permission (or the app's settings page once Android stops asking). */
    fun permissionIntent(context: Context): Intent = PermissionRequestActivity.intent(context, PERMISSION)

    /** Enhanced Glance's own settings, to choose what its cards show. */
    fun appLaunchIntent(): Intent? = runCatching {
        appContext.packageManager.getLaunchIntentForPackage(PACKAGE)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }.getOrNull()

    var offerDismissed: Boolean
        get() = prefs.getBoolean(KEY_OFFER_DISMISSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OFFER_DISMISSED, value).apply()
        }

    /** Resolves the app's provider service; null when it isn't installed or speaks no usable version. */
    private fun resolve(): ServiceInfo? {
        val pm = appContext.packageManager
        val infos = runCatching {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(Intent(ACTION).setPackage(PACKAGE), PackageManager.GET_META_DATA)
        }.getOrNull().orEmpty()
        val info = infos.firstOrNull()?.serviceInfo ?: return null
        if (!info.applicationInfo.enabled) return null
        return info
    }

    private fun metaVersion(info: ServiceInfo): Int =
        info.metaData?.let { meta ->
            // An integer in the manifest; tolerate it arriving as a string.
            meta.getInt(META_API_VERSION, 0).takeIf { it > 0 }
                ?: meta.getString(META_API_VERSION)?.toIntOrNull()
        } ?: 0

    private suspend fun evaluate() {
        val info = resolve()
        val version = info?.let(::metaVersion) ?: 0
        // Version 1 or later: later versions only add methods and keys, so v1 calls keep working.
        val usable = info != null && version >= API_VERSION
        _installed.value = usable

        if (info == null) {
            unbind()
            setStatus(if (wanted) Status.NOT_INSTALLED else Status.IDLE)
            fallBackNow("not installed")
            return
        }
        if (!usable) {
            unbind()
            setStatus(if (wanted) Status.UNSUPPORTED else Status.IDLE)
            fallBackNow("API version $version")
            return
        }
        if (!wanted) {
            unbind()
            setStatus(Status.IDLE)
            fallBackNow("provider not chosen")
            return
        }
        if (!hasPermission()) {
            unbind()
            setStatus(Status.NO_PERMISSION)
            fallBackNow("no permission")
            maybeAskPermission()
            return
        }
        if (!visible) {
            // Keep the last cards up while home is away; let go of the app after a short while.
            if (bound && unbindJob?.isActive != true) {
                unbindJob = scope.launch {
                    delay(UNBIND_DELAY_MS)
                    if (!visible) {
                        Log.i(TAG, "enhanced-app: home out of view, unbinding")
                        unbind()
                    }
                }
            }
            return
        }
        unbindJob?.cancel()
        if (!bound) bind(ComponentName(info.packageName, info.name))
    }

    private fun bind(component: ComponentName) {
        setStatus(Status.CONNECTING)
        val intent = Intent(ACTION).setComponent(component)
        val ok = try {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE or Context.BIND_NOT_FOREGROUND)
        } catch (e: SecurityException) {
            Log.w(TAG, "enhanced-app: bind refused (permission)", e)
            setStatus(Status.NO_PERMISSION)
            fallBackNow("bind refused")
            return
        } catch (e: RuntimeException) {
            Log.w(TAG, "enhanced-app: bind failed", e)
            false
        }
        if (!ok) {
            Log.w(TAG, "enhanced-app: bindService returned false")
            runCatching { appContext.unbindService(connection) }
            setStatus(Status.FAILED)
            fallBackNow("bind failed")
            scheduleRebind()
            return
        }
        bound = true
        Log.i(TAG, "enhanced-app: binding ${component.flattenToShortString()}")
        // No answer at all within the grace period: draw the built-in Glance meanwhile.
        scheduleFallback("connect timeout", CONNECT_GRACE_MS)
    }

    private fun onConnected(service: IBinder) {
        if (!bound) return
        rebindAttempts = 0
        binder?.let { old -> runCatching { old.unlinkToDeath(deathRecipient, 0) } }
        binder = service
        runCatching { service.linkToDeath(deathRecipient, 0) }
        val p = IGlanceProvider.Stub.asInterface(service)
        provider = p
        providerVersion = call("getVersion") { p.version } ?: 0
        Log.i(TAG, "enhanced-app: connected, API v$providerVersion")
        if (providerVersion in 1 until API_VERSION) {
            setStatus(Status.UNSUPPORTED)
            fallBackNow("app speaks v$providerVersion")
            return
        }
        call("registerListener") { p.registerListener(listener) }
        load("connected")
        requestUpdate()
    }

    private fun onLost(reason: String) {
        binder?.let { runCatching { it.unlinkToDeath(deathRecipient, 0) } }
        binder = null
        provider = null
        lastGeneration = Long.MIN_VALUE
        if (!bound) return
        setStatus(Status.FAILED)
        // The system rebinds when the app's process restarts; keep the cards up briefly meanwhile.
        scheduleFallback(reason, LOST_GRACE_MS)
    }

    private fun load(reason: String) {
        val p = provider ?: return
        val feed = call("getTargets") { p.targets } ?: return
        val parsed = runCatching {
            EnhancedGlanceAppCards.parse(feed, appContext.classLoader, ::performActionAsync)
        }.onFailure { Log.w(TAG, "enhanced-app: couldn't read the cards", it) }.getOrNull() ?: return
        lastGeneration = parsed.generation
        Log.d(
            TAG,
            "enhanced-app: $reason: ${parsed.targets.size} cards (gen=${parsed.generation}, v${parsed.version}" +
                (if (parsed.skipped > 0) ", ${parsed.skipped} skipped" else "") + ")",
        )
        if (parsed.targets.isEmpty()) {
            setStatus(Status.EMPTY)
            // The app always has at least its date card; nothing for a while means it's stuck.
            scheduleFallback("no cards", EMPTY_GRACE_MS)
            return
        }
        fallbackJob?.cancel()
        fallbackJob = null
        lastCards = parsed.targets
        setStatus(Status.CONNECTED)
        _targets.value = parsed.targets
    }

    private fun requestUpdate() {
        val p = provider ?: return
        call("requestUpdate") { p.requestUpdate() }
    }

    private fun performActionAsync(targetId: String, actionId: String) {
        scope.launch {
            val p = provider ?: return@launch
            val ok = call("performAction") { p.performAction(targetId, actionId) }
            if (ok == false) Log.w(TAG, "enhanced-app: performAction($targetId, $actionId): card or action gone")
        }
    }

    private fun unbind() {
        unbindJob?.cancel()
        rebindJob?.cancel()
        val p = provider
        if (p != null) call("unregisterListener") { p.unregisterListener(listener) }
        binder?.let { runCatching { it.unlinkToDeath(deathRecipient, 0) } }
        binder = null
        provider = null
        lastGeneration = Long.MIN_VALUE
        if (bound) {
            runCatching { appContext.unbindService(connection) }
            bound = false
            Log.i(TAG, "enhanced-app: unbound")
        }
    }

    private fun scheduleRebind() {
        if (rebindAttempts >= MAX_REBIND_ATTEMPTS) {
            Log.w(TAG, "enhanced-app: giving up rebinding until the app changes or home returns")
            return
        }
        val wait = REBIND_BASE_MS shl rebindAttempts
        rebindAttempts++
        rebindJob?.cancel()
        rebindJob = scope.launch {
            delay(wait)
            evaluate()
        }
    }

    private fun scheduleFallback(reason: String, afterMs: Long) {
        if (fallbackJob?.isActive == true) return
        fallbackJob = scope.launch {
            delay(afterMs)
            fallBackNow(reason)
        }
    }

    private fun fallBackNow(reason: String) {
        fallbackJob?.cancel()
        fallbackJob = null
        if (_targets.value != null) {
            Log.i(TAG, "enhanced-app: falling back to the built-in Glance ($reason)")
        }
        _targets.value = null
    }

    private fun setStatus(status: Status) {
        if (_status.value != status) Log.d(TAG, "enhanced-app: status $status")
        _status.value = status
    }

    /** A binder call that never throws: RemoteException, SecurityException, a dead binder all give null. */
    private inline fun <T> call(name: String, block: () -> T): T? = try {
        block()
    } catch (e: RemoteException) {
        Log.w(TAG, "enhanced-app: $name failed", e)
        null
    } catch (e: SecurityException) {
        Log.w(TAG, "enhanced-app: $name refused (permission revoked?)", e)
        null
    } catch (e: RuntimeException) {
        Log.w(TAG, "enhanced-app: $name threw", e)
        null
    }

    /**
     * Once, the first time Origami sees the app: choose it as the Glance provider if the user is
     * still on the built-in one. Anyone who picked another provider keeps it and sees an offer in
     * the Glance settings instead.
     */
    private suspend fun maybeAutoSelect(mode: SmartspaceMode) {
        if (!_installed.value || prefs.getBoolean(KEY_AUTO_SELECTED, false)) return
        prefs.edit().putBoolean(KEY_AUTO_SELECTED, true).apply()
        if (mode != LawnchairSmartspace) {
            Log.i(TAG, "enhanced-app: app found, keeping the chosen provider $mode (offered in settings)")
            return
        }
        Log.i(TAG, "enhanced-app: app found, choosing it as the Glance provider")
        runCatching { PreferenceManager2.getInstance(appContext).smartspaceMode.set(EnhancedGlanceAppSmartspace) }
            .onFailure { Log.w(TAG, "enhanced-app: couldn't choose the provider", it) }
    }

    /** Asks for the permission by itself only once, when the provider is chosen and home is in view. */
    private suspend fun maybeAskPermission() {
        if (!wanted || !visible || prefs.getBoolean(KEY_PERMISSION_ASKED, false)) return
        prefs.edit().putBoolean(KEY_PERMISSION_ASKED, true).apply()
        delay(PERMISSION_ASK_DELAY_MS)
        if (!visible || hasPermission()) return
        Log.i(TAG, "enhanced-app: asking for the read permission")
        withContext(Dispatchers.Main) {
            runCatching { appContext.startActivity(permissionIntent(appContext).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Log.w(TAG, "enhanced-app: couldn't ask for the permission", it) }
        }
    }

    companion object {
        const val TAG = "FoldGlance"

        const val ACTION = "dev.dawnofwar911.enhancedglance.action.GLANCE_PROVIDER"
        const val PACKAGE = "dev.dawnofwar911.enhancedglance"
        const val PERMISSION = "dev.dawnofwar911.enhancedglance.permission.READ_GLANCE"
        const val META_API_VERSION = "dev.dawnofwar911.enhancedglance.API_VERSION"
        const val API_VERSION = 1

        private const val PREFS_NAME = "origami_enhanced_glance_app"
        private const val KEY_AUTO_SELECTED = "auto_selected"
        private const val KEY_PERMISSION_ASKED = "permission_asked"
        private const val KEY_OFFER_DISMISSED = "offer_dismissed"

        // getTargets() can take ~4 s while the app's process starts, so wait a little longer.
        private const val CONNECT_GRACE_MS = 8_000L
        private const val LOST_GRACE_MS = 15_000L
        private const val EMPTY_GRACE_MS = 90_000L
        private const val UNBIND_DELAY_MS = 30_000L
        private const val REBIND_BASE_MS = 2_000L
        private const val MAX_REBIND_ATTEMPTS = 5
        private const val PERMISSION_ASK_DELAY_MS = 1_500L

        @Volatile private var instance: EnhancedGlanceAppClient? = null

        @JvmStatic
        fun get(context: Context): EnhancedGlanceAppClient =
            instance ?: synchronized(this) {
                instance ?: EnhancedGlanceAppClient(context).also { instance = it }
            }
    }
}
