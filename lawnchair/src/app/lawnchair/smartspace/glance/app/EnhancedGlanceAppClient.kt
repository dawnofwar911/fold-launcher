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

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.os.BundleCompat
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceCardStore
import app.lawnchair.smartspace.glance.LauncherVisibility
import app.lawnchair.smartspace.glance.PermissionRequestActivity
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import app.lawnchair.smartspace.model.LawnchairSmartspace
import app.lawnchair.smartspace.model.SmartspaceMode
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.util.EnhancedAppIdentity
import app.lawnchair.util.EnhancedAppPins
import com.android.launcher3.BuildConfig
import dev.dawnofwar911.core.protocol.HostKey
import dev.dawnofwar911.core.protocol.LauncherApi
import dev.dawnofwar911.core.protocol.Packages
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

    /** The provider found by discovery (any package exposing the action; release preferred). */
    @Volatile private var current: Provider? = null
    private var fallbackJob: Job? = null
    private var unbindJob: Job? = null
    private var rebindJob: Job? = null
    private var rebindAttempts = 0

    // Origami: the last cards on disk, drawn (untappable) on a cold start until the app answers.
    private val cardCache = EnhancedGlanceCardCache(appContext)
    private var lastCachedGeneration = Long.MIN_VALUE

    /** Whether the cards shown are the cached ones from before this start. */
    @Volatile var showingCachedCards = false
        private set

    // Set once the chosen provider has been read, so nothing is decided (or the cache dropped) before.
    private var modeKnown = false

    // Until then a bind is allowed while home isn't in view yet (launcher onCreate, see prewarm).
    private var prewarmUntil = 0L

    /**
     * The key to share with the app (launcher API v1 additive "set_host_key"); empty = clear.
     * Null until the key flow has emitted, so connecting early never clears the app's stored key.
     */
    private var hostKey: String? = null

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
            val pkg = intent.data?.schemeSpecificPart ?: return
            scope.launch {
                // Any package may expose the provider action (release, debug and test builds), so
                // re-query by action rather than checking one fixed package.
                val boundPkg = current?.component?.packageName
                val nowProviding = discover().any { it.component.packageName == pkg }
                if (pkg != boundPkg && !nowProviding) return@launch
                Log.i(TAG, "enhanced-app: package ${intent.action?.substringAfterLast('.')} $pkg")
                if (pkg == boundPkg && intent.action == Intent.ACTION_PACKAGE_REMOVED &&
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
        // Cached cards first (same single thread, so before the provider is evaluated).
        scope.launch {
            val cached = cardCache.load()
            if (cached != null && _targets.value == null) {
                showingCachedCards = true
                _targets.value = cached
                Log.i(TAG, "enhanced-app: drawing ${cached.size} cached cards until the app answers")
            }
        }
        scope.launch {
            combine(prefs2.smartspaceMode.get(), LauncherVisibility.visible) { mode, isVisible -> mode to isVisible }
                .distinctUntilChanged()
                .collect { (mode, isVisible) ->
                    val becameVisible = isVisible && !visible
                    wanted = mode == EnhancedGlanceAppSmartspace
                    visible = isVisible
                    modeKnown = true
                    evaluate()
                    if (becameVisible) {
                        maybeAutoSelect(mode)
                        requestUpdate()
                    }
                }
        }
        // Origami's Glance API key, shared with the app so one key posts to either. It only works
        // while "Allow apps to post" is on, so the app is told to clear it while that is off.
        val store = GlanceCardStore.get(appContext)
        scope.launch {
            combine(store.key, store.allowOpen) { key, allow -> if (allow) key.trim() else "" }
                .distinctUntilChanged()
                .collect { key ->
                    hostKey = key
                    pushHostKey("key changed")
                }
        }
    }

    /**
     * Origami: from the launcher's onCreate. Binds now (if Enhanced Glance is the provider and
     * allowed) instead of when home first comes into view, so its cards are there sooner; let go of
     * again after the usual delay if home doesn't show.
     */
    fun prewarm() {
        scope.launch {
            prewarmUntil = System.currentTimeMillis() + PREWARM_MS
            if (modeKnown) evaluate()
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

    /**
     * The permission to hold: the one the provider's meta-data names (`<applicationId>.permission
     * .READ_GLANCE`). Android only grants a permission Origami lists in its manifest, so a name that
     * isn't listed there (a test build's applicationId) is logged and the release name is used.
     */
    private fun permissionName(): String {
        val wanted = (current ?: discover().firstOrNull())?.permission ?: return PERMISSION
        if (wanted == PERMISSION || wanted in declaredPermissions) return wanted
        if (loggedUndeclared != wanted) {
            loggedUndeclared = wanted
            Log.w(TAG, "enhanced-app: provider wants $wanted, which Origami doesn't declare; using $PERMISSION")
        }
        return PERMISSION
    }

    @Volatile private var loggedUndeclared: String? = null

    private val declaredPermissions: Set<String> by lazy {
        runCatching {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(appContext.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.toSet()
        }.getOrNull().orEmpty()
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, permissionName()) == PackageManager.PERMISSION_GRANTED

    /** The system dialog for the permission (or the app's settings page once Android stops asking). */
    fun permissionIntent(context: Context): Intent = PermissionRequestActivity.intent(context, permissionName())

    /**
     * Enhanced Glance's own settings (its launch activity, the settings screen), where its card
     * order, priorities and sources are chosen while it is the provider (API section 6).
     */
    fun appLaunchIntent(): Intent? = runCatching {
        val pkg = (current ?: discover().firstOrNull())?.component?.packageName ?: PACKAGE
        appContext.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }.getOrNull()

    /** A button on one of the app's cards (id routed, launcher API v1 final section 5). */
    fun pressButton(targetId: String, buttonId: String) {
        scope.launch {
            val p = provider ?: return@launch
            val ok = call("performAction") { p.performAction(targetId, buttonId) }
            Log.d(TAG, "enhanced-app: button $targetId/$buttonId -> $ok")
            if (ok == false) load("button gone")
        }
    }

    var offerDismissed: Boolean
        get() = prefs.getBoolean(KEY_OFFER_DISMISSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OFFER_DISMISSED, value).apply()
        }

    /** One installed provider, from its service meta-data (API section 1). */
    data class Provider(val component: ComponentName, val permission: String, val info: ServiceInfo)

    /**
     * Every enabled package exposing the provider action (release, debug, test applicationIds),
     * release package first. PACKAGE / PERMISSION meta-data, falling back to the service's own
     * package and android:permission for a build from before v1 final.
     */
    private fun discover(): List<Provider> {
        val pm = appContext.packageManager
        val infos = runCatching {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(Intent(ACTION), PackageManager.GET_META_DATA)
        }.getOrNull().orEmpty()
        return infos.mapNotNull { it.serviceInfo }
            .filter { it.applicationInfo?.enabled != false }
            .filter(::isTrustedProvider)
            .map { si ->
                val meta = si.metaData
                val pkg = meta?.getString(META_PACKAGE)?.takeIf { it.isNotBlank() } ?: si.packageName
                val permission = meta?.getString(META_PERMISSION)?.takeIf { it.isNotBlank() }
                    ?: si.permission
                    ?: "$pkg.permission.READ_GLANCE"
                Provider(ComponentName(pkg, si.name), permission, si)
            }
            .sortedByDescending { it.component.packageName == PACKAGE }
    }

    /**
     * Whether the package serving this provider is signed by Enhanced Glance's pinned certificate
     * (EnhancedAppPins: the release key, or the retired public CI key while
     * ACCEPT_LEGACY_ENHANCED_GLANCE_CERT is on, so today's unrotated builds keep binding). An
     * unpinned package exposing the action is ignored, as if it weren't installed. Debug builds of
     * Origami trust any signer, like FeedBridge. Each decision is logged once under FoldGlance.
     */
    private fun isTrustedProvider(si: ServiceInfo): Boolean =
        BuildConfig.DEBUG ||
            EnhancedAppIdentity.isTrusted(appContext, si.packageName, EnhancedAppPins.ENHANCED_GLANCE, TAG)

    /**
     * Origami: whether an Enhanced Glance that is installed, signed by a pinned key and speaks API
     * v1+ is there right now, read straight from the package manager (for the provider picker,
     * which enables the "Enhanced Glance" choice only then). Never throws.
     */
    fun isUsableNow(): Boolean = runCatching {
        discover().firstOrNull()?.info?.let { metaVersion(it) >= API_VERSION } == true
    }.getOrDefault(false)

    /** The provider to use; null when none is installed. */
    private fun resolve(): Provider? {
        val all = discover()
        if (all.size > 1) Log.d(TAG, "enhanced-app: ${all.size} providers, using ${all.first().component.packageName}")
        return all.firstOrNull().also { current = it }
    }

    private fun metaVersion(info: ServiceInfo): Int =
        info.metaData?.let { meta ->
            // An integer in the manifest; tolerate it arriving as a string.
            meta.getInt(META_API_VERSION, 0).takeIf { it > 0 }
                ?: meta.getString(META_API_VERSION)?.toIntOrNull()
        } ?: 0

    private suspend fun evaluate() {
        if (!modeKnown) return
        val found = resolve()
        val info = found?.info
        val version = info?.let(::metaVersion) ?: 0
        // Version 1 or later: later versions only add methods and keys, so v1 calls keep working.
        val usable = info != null && version >= API_VERSION
        _installed.value = usable

        if (found == null || info == null) {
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
        if (!visible && System.currentTimeMillis() < prewarmUntil) {
            // Launcher starting: bind before home is in view (prewarm).
            unbindJob?.cancel()
            if (!bound) bind(found.component)
            if (unbindJob?.isActive != true) {
                unbindJob = scope.launch {
                    delay(UNBIND_DELAY_MS)
                    if (!visible) unbind()
                }
            }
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
        if (!bound) bind(found.component)
    }

    private fun bind(component: ComponentName) {
        setStatus(Status.CONNECTING)
        val intent = Intent(ACTION).setComponent(component)
        var flags = Context.BIND_AUTO_CREATE or Context.BIND_NOT_FOREGROUND
        // Lends the launcher's right to start activities to the app, for the performAction tap fallback.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) flags = flags or Context.BIND_ALLOW_ACTIVITY_STARTS
        val ok = try {
            appContext.bindService(intent, connection, flags)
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
        val version = call("getVersion") { p.version }
        if (version == null) {
            // The very first call failed: the app isn't usable; don't go on as if it were.
            Log.w(TAG, "enhanced-app: getVersion failed, unbinding and using the built-in Glance")
            providerVersion = 0
            unbind()
            setStatus(Status.FAILED)
            fallBackNow("getVersion failed")
            scheduleRebind()
            return
        }
        providerVersion = version
        Log.i(TAG, "enhanced-app: connected, API v$providerVersion")
        // Version 1 or later works (later versions only add); anything below what Origami speaks
        // (0 included) is rejected.
        if (providerVersion < API_VERSION) {
            Log.w(TAG, "enhanced-app: app speaks v$providerVersion, need v$API_VERSION+; using the built-in Glance")
            unbind()
            setStatus(Status.UNSUPPORTED)
            fallBackNow("app speaks v$providerVersion")
            return
        }
        call("registerListener") { p.registerListener(listener) }
        pushHostKey("connected")
        // Origami: hand the removed built-in Glance's settings over, if not done yet.
        runCatching { app.lawnchair.handover.OrigamiHandover.onGlanceConnected(appContext) }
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
            EnhancedGlanceAppCards.parse(feed, appContext.classLoader, ::tap)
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
        showingCachedCards = false
        _targets.value = parsed.targets
        if (parsed.generation != lastCachedGeneration) {
            lastCachedGeneration = parsed.generation
            cardCache.save(parsed.targets)
        }
    }

    /**
     * Hands the app Origami's Glance API key (launcher API v1, additive host action: target
     * "__host__", action "set_host_key"), so a Tasker or Home Assistant broadcast carrying that one
     * key is accepted by both. True = stored; false or an exception = an older app that doesn't
     * know the action, which is fine. The key itself is never logged.
     */
    private fun pushHostKey(reason: String) {
        val p = provider ?: return
        val key = hostKey ?: run {
            Log.d(TAG, "enhanced-app: host key not read yet, not sharing ($reason)")
            return
        }
        val options = Bundle().apply {
            putString(EXTRA_HOST_KEY, key)
            putString(EXTRA_HOST_NAME, HOST_NAME)
        }
        val stored = try {
            p.performActionWithOptions(HOST_TARGET_ID, HOST_ACTION_SET_KEY, options)
        } catch (e: RemoteException) {
            Log.d(TAG, "enhanced-app: host key not shared ($reason): ${e.javaClass.simpleName}")
            null
        } catch (e: RuntimeException) {
            Log.d(TAG, "enhanced-app: host key not shared ($reason): ${e.javaClass.simpleName}")
            null
        }
        val what = if (key.isEmpty()) "cleared" else "shared"
        Log.i(TAG, "enhanced-app: host key $what ($reason) -> ${stored ?: "unsupported"}")
    }

    private fun requestUpdate() {
        val p = provider ?: return
        call("requestUpdate") { p.requestUpdate() }
    }

    /** The launcher's own options for sending a card's PendingIntent, with the BAL opt-in (section 5). */
    private fun tapOptions(): ActivityOptions = ActivityOptions.makeBasic().apply {
        if (Build.VERSION.SDK_INT >= 36) {
            setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
    }

    private fun send(pi: PendingIntent, options: ActivityOptions): Result<Unit> = runCatching {
        pi.send(appContext, 0, null, null, null, null, options.toBundle())
    }

    /**
     * A card's header/base tap (section 5): send the card's PendingIntent ourselves (we are in
     * front). If that fails (the card changed), ask the app for a fresh one (getActionIntent) and
     * send that, else let the app start it with our options (performActionWithOptions, which
     * works thanks to BIND_ALLOW_ACTIVITY_STARTS), else plain performAction for a pre-final build.
     */
    private fun tap(targetId: String, actionId: String, pendingIntent: PendingIntent?) {
        val first = pendingIntent?.let { send(it, tapOptions()) }
        if (first?.isSuccess == true) return
        Log.w(TAG, "enhanced-app: tap PendingIntent failed, asking the app ($targetId/$actionId)", first?.exceptionOrNull())
        scope.launch {
            val p = provider ?: return@launch
            val fresh = call("getActionIntent") { p.getActionIntent(targetId, actionId) }
                ?.also { it.classLoader = appContext.classLoader }
                ?.let { runCatching { BundleCompat.getParcelable(it, KEY_PENDING_INTENT, PendingIntent::class.java) }.getOrNull() }
            if (fresh != null && send(fresh, tapOptions()).isSuccess) return@launch
            val withOptions = call("performActionWithOptions") {
                p.performActionWithOptions(targetId, actionId, tapOptions().toBundle())
            }
            if (withOptions == true) return@launch
            val ok = call("performAction") { p.performAction(targetId, actionId) }
            if (ok != true) {
                Log.w(TAG, "enhanced-app: tap $targetId/$actionId: card or action gone")
                load("tap gone")
            }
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
        showingCachedCards = false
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
     * Once, the first time Origami sees a usable app after Origami's own Glance sources were
     * removed: choose it as the Glance provider if the user is on the built-in one (Origami's old
     * built-in Glance, now upstream's stock sources). Anyone who picked Google, Google Search or
     * Smartspacer keeps it and sees an offer in the Glance settings instead. Keyed separately from
     * the first auto-select, so users who had gone back to the old built-in Glance are moved too.
     */
    private suspend fun maybeAutoSelect(mode: SmartspaceMode) {
        if (!_installed.value || prefs.getBoolean(KEY_AUTO_SELECTED_BUILTIN_REMOVED, false)) return
        prefs.edit().putBoolean(KEY_AUTO_SELECTED_BUILTIN_REMOVED, true).putBoolean(KEY_AUTO_SELECTED, true).apply()
        if (!GlanceSourceMigration.shouldAutoSelect(mode.toString(), appUsable = true)) {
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

        const val ACTION = LauncherApi.ACTION_GLANCE_PROVIDER
        /** The release build's package, preferred when several providers are installed. */
        const val PACKAGE = Packages.ENHANCED_GLANCE

        /** The release build's permission, the one Origami's manifest lists. */
        const val PERMISSION = LauncherApi.PERMISSION_READ_GLANCE
        const val META_API_VERSION = LauncherApi.META_API_VERSION
        const val META_PERMISSION = LauncherApi.META_PERMISSION
        const val META_PACKAGE = LauncherApi.META_PACKAGE
        private const val KEY_PENDING_INTENT = "pendingIntent"

        // Additive v1 host action (no AIDL change): performActionWithOptions on this target/action.
        // Wire values from origami-core (core-protocol); HOST_NAME stays Origami's own.
        const val HOST_TARGET_ID = HostKey.TARGET_ID
        const val HOST_ACTION_SET_KEY = HostKey.ACTION_SET_KEY
        const val EXTRA_HOST_KEY = HostKey.EXTRA_HOST_KEY
        const val EXTRA_HOST_NAME = HostKey.EXTRA_HOST_NAME
        const val HOST_NAME = "Origami"
        const val API_VERSION = LauncherApi.VERSION

        private const val PREFS_NAME = "origami_enhanced_glance_app"
        private const val KEY_AUTO_SELECTED = "auto_selected"
        private const val KEY_AUTO_SELECTED_BUILTIN_REMOVED = "auto_selected_builtin_removed"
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
        private const val PREWARM_MS = 10_000L

        @Volatile private var instance: EnhancedGlanceAppClient? = null

        @JvmStatic
        fun get(context: Context): EnhancedGlanceAppClient =
            instance ?: synchronized(this) {
                instance ?: EnhancedGlanceAppClient(context).also { instance = it }
            }
    }
}
