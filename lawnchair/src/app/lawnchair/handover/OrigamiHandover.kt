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

package app.lawnchair.handover

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.ResultReceiver
import android.util.Log
import androidx.core.content.ContextCompat
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.util.EnhancedAppIdentity
import app.lawnchair.util.EnhancedAppPins
import com.android.launcher3.LauncherPrefs
import dev.dawnofwar911.core.protocol.LauncherApi
import dev.dawnofwar911.enhancedglance.api.IGlanceProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking

/**
 * Origami: the one-time hand-over of the removed built-in Glance and feed to Enhanced Glance and
 * Enhanced Feed, so nothing has to be entered again ([HandoverMapping] says what goes where).
 *
 * - Runs on launch, when either app is installed or updated, when Origami connects to Enhanced
 *   Glance (for instance right after its read permission was granted), and from Settings → About →
 *   Debug ("Hand over settings again"). Each app is handed over on its own.
 * - Only to an app signed by its pinned key (EnhancedAppPins), even in debug builds, since the
 *   Glance hand-over carries decrypted credentials. Enhanced Glance also needs Origami to hold
 *   its READ_GLANCE permission, as for every call of its launcher API.
 * - Always overwrite = false: what the user already set in the app wins.
 * - Origami's copy of something is deleted only when this run sent it and the app reported it as
 *   applied or unchanged ([HandoverMapping.deletableAfter]); a failure, a refusal, a missing app,
 *   an empty send or an earlier run's success deletes nothing, and the data stays (encrypted, for
 *   the credentials) until a later attempt confirms it.
 *
 * Logged under FoldHandover: what was sent by name and the answer per outcome; never a value.
 */
object OrigamiHandover {
    const val TAG = "FoldHandover"

    enum class AppState { NOTHING_TO_MOVE, NOT_INSTALLED, NOT_TRUSTED, NEEDS_ACCESS, TOO_OLD, REFUSED, FAILED, DONE }

    data class Status(
        val glance: AppState?,
        val feed: AppState?,
        val glanceLast: String?,
        val feedLast: String?,
        val running: Boolean = false,
    )

    private const val STATE = "origami_handover"
    private const val K_EG_DONE = "eg_done"
    private const val K_EF_DONE = "ef_done"
    private const val K_EG_STATE = "eg_state"
    private const val K_EF_STATE = "ef_state"
    private const val K_EG_LAST = "eg_last"
    private const val K_EF_LAST = "ef_last"
    /** Report names Origami keeps its copy of (sent but not confirmed); not retried automatically. */
    private const val K_EG_INVALID = "eg_invalid"
    private const val K_EF_INVALID = "ef_invalid"
    private const val K_LAST_AUTO = "last_auto_at"

    /** After both are done, legacy data that came back (a restored backup) is handed over again, at most this often. */
    private const val AUTO_RETRY_AFTER_DONE_MS = 6 * 60 * 60_000L
    private const val BIND_TIMEOUT_S = 10L
    /** The import call itself (a synchronous binder call into EG). */
    private const val CALL_TIMEOUT_S = 20L
    private const val RESULT_TIMEOUT_S = 15L
    /** Enhanced Feed's import call. */
    private const val EF_CALL_TIMEOUT_S = 20L
    /** Automatic runs (launch, connect, install) at most this often; the button always runs. */
    private const val AUTO_MIN_INTERVAL_MS = 60_000L

    private const val EF_AUTHORITY = EnhancedAppPins.ENHANCED_FEED_PACKAGE + HandoverMapping.EF_AUTHORITY_SUFFIX
    private const val FOLD_FEED_PREFS = "fold_feed"
    private const val GLANCE_API_PREFS = "fold_glance_api"

    /** SharedPreferences (PreferenceManager) keys EG imports. The rest of its keys are in PM2. */
    private val SP_GLANCE_KEYS = setOf("pref_hasOpenedSettings", "pref_foldGlanceBoldPlate")

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "OrigamiHandover") }
    /** Runs the cross-process calls, so a call that never returns can't hold the hand-over. */
    private val callers = Executors.newCachedThreadPool { r -> Thread(r, "OrigamiHandoverCall").apply { isDaemon = true } }
    /** Queued or running hand-overs: "Handing over…" shows while this is above 0. */
    private val pending = AtomicInteger(0)
    /** A forced run (the button) already queued and not started: another tap adds nothing. */
    private val forcedQueued = AtomicBoolean(false)
    private val lastAutoRun = AtomicLong(0L)
    @Volatile private var started = false
    @Volatile private var ranThisProcess = false

    private val _status = MutableStateFlow(Status(null, null, null, null))
    val status: StateFlow<Status> = _status.asStateFlow()

    /** From the launcher's onCreate: watches for the apps and hands over what is pending. Never throws. */
    @JvmStatic
    fun start(context: Context) {
        val app = context.applicationContext
        if (!started) {
            started = true
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addDataScheme("package")
                }
                ContextCompat.registerReceiver(app, packageReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            }.onFailure { Log.w(TAG, "couldn't watch for Enhanced Glance / Enhanced Feed installs", it) }
            publish(app)
        }
        if (!ranThisProcess) {
            ranThisProcess = true
            run(app, "launch", force = false)
        }
    }

    /** Origami connected to Enhanced Glance's launcher API (e.g. just after access was granted). */
    fun onGlanceConnected(context: Context) {
        // Whether anything is left is checked on the hand-over thread (runNow), not on the caller's.
        run(context.applicationContext, "glance connected", force = false, onlyGlance = true, throttle = true)
    }

    /** "Hand over settings again" (overwrite stays false). */
    fun runAgain(context: Context) = run(context.applicationContext, "debug button", force = true)

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkg = intent.data?.schemeSpecificPart ?: return
            if (pkg != EnhancedAppPins.ENHANCED_GLANCE_PACKAGE && pkg != EnhancedAppPins.ENHANCED_FEED_PACKAGE) return
            Log.i(TAG, "$pkg ${intent.action?.substringAfterLast('.')}: checking the hand-over")
            // The -1 page moves to Enhanced Feed once it is installed (if that switch is pending).
            if (pkg == EnhancedAppPins.ENHANCED_FEED_PACKAGE) app.lawnchair.feed.FeedMigration.run(context)
            run(context.applicationContext, "package ${intent.action?.substringAfterLast('.')}", force = false)
        }
    }

    private fun run(context: Context, reason: String, force: Boolean, onlyGlance: Boolean = false, throttle: Boolean = false) {
        if (force) {
            if (!forcedQueued.compareAndSet(false, true)) return
        } else if (throttle) {
            // Automatic triggers can come in bursts (launch, connect, package broadcasts).
            val now = System.currentTimeMillis()
            val last = lastAutoRun.get()
            if (now - last < AUTO_MIN_INTERVAL_MS || !lastAutoRun.compareAndSet(last, now)) return
        }
        pending.incrementAndGet()
        _status.value = _status.value.copy(running = true)
        try {
            executor.execute {
                if (force) forcedQueued.set(false)
                try {
                    runCatching { runNow(context, reason, force, onlyGlance) }
                        .onFailure { Log.w(TAG, "hand-over ($reason) failed; nothing deleted", it) }
                } finally {
                    pending.decrementAndGet()
                    runCatching { publish(context) }.onFailure {
                        _status.value = _status.value.copy(running = pending.get() > 0)
                    }
                }
            }
        } catch (t: Throwable) {
            if (force) forcedQueued.set(false)
            pending.decrementAndGet()
            _status.value = _status.value.copy(running = pending.get() > 0)
        }
    }

    private fun runNow(context: Context, reason: String, force: Boolean, onlyGlance: Boolean) {
        val st = state(context)
        val now = System.currentTimeMillis()
        val egDone = st.getBoolean(K_EG_DONE, false)
        val efDone = st.getBoolean(K_EF_DONE, false)
        val egLeft = glanceDataLeft(context)
        val efLeft = feedDataLeft(context)
        val recentAuto = now - st.getLong(K_LAST_AUTO, 0L) < AUTO_RETRY_AFTER_DONE_MS
        val doEg = force || !egDone || (egLeft && !recentAuto)
        val doEf = !onlyGlance && (force || !efDone || (efLeft && !recentAuto))
        if (!doEg && !doEf) return
        Log.i(TAG, "hand-over ($reason): glance ${if (doEg) "now" else "done"} (left=$egLeft), feed ${if (doEf) "now" else "done"} (left=$efLeft)")
        if (!force && (egDone || efDone)) st.edit().putLong(K_LAST_AUTO, now).apply()

        val eg = if (doEg) handOverGlance(context, st, force) else null
        val ef = if (doEf) handOverFeed(context, st, force) else null
        deleteWhatWasImported(context, eg, ef)
    }

    /** One app's answer in this run, with what was sent: the only basis for deleting anything. */
    private class Ran<S>(val outcome: HandoverMapping.Outcome, val sent: S)

    // --- Enhanced Glance ---------------------------------------------------------------------

    private fun handOverGlance(context: Context, st: SharedPreferences, force: Boolean): Ran<HandoverMapping.GlanceSent>? {
        val pkg = EnhancedAppPins.ENHANCED_GLANCE_PACKAGE
        val pm2Raw = PreferenceManager2.getInstance(context).rawSnapshot()
        val sp = runCatching { LauncherPrefs.getPrefs(context).all }.getOrNull().orEmpty()
        val stored = pm2Raw + sp.filterKeys { it in SP_GLANCE_KEYS }
        val prefs = HandoverMapping.glancePrefs(stored)
        val read = LegacyCredentials.read(context)
        val credOptions = HandoverMapping.credentialOptions(read.credentials)
        val api = context.getSharedPreferences(GLANCE_API_PREFS, Context.MODE_PRIVATE)
        val allowOpen = if (api.contains("allow_open")) api.getBoolean("allow_open", false) else null
        val trusted = api.getString("trusted_packages", null)?.trim()?.takeIf { it.isNotEmpty() }

        if (!force && prefs.isEmpty() && credOptions.isEmpty() && read.unreadable.isEmpty() && allowOpen == null && trusted == null &&
            LegacyCredentials.present(context).isEmpty()
        ) {
            record(st, glance = true, AppState.NOTHING_TO_MOVE, "nothing to hand over", done = true, invalid = emptyList())
            return null
        }
        val gate = gate(context, pkg, EnhancedAppPins.ENHANCED_GLANCE)
        if (gate != null) {
            record(st, glance = true, gate, gateText(gate, "Enhanced Glance"), done = false, invalid = null)
            return null
        }
        if (!EnhancedGlanceAppClient.get(context).hasPermission()) {
            record(st, glance = true, AppState.NEEDS_ACCESS, "waiting: Origami isn't allowed to read Enhanced Glance yet", done = false, invalid = null)
            return null
        }
        val options = Bundle().apply {
            putInt(HandoverMapping.EG_PREFIX + HandoverMapping.EG_VERSION, HandoverMapping.IMPORT_VERSION)
            putBoolean(HandoverMapping.EG_PREFIX + HandoverMapping.EG_OVERWRITE, false)
            if (prefs.isNotEmpty()) putBundle(HandoverMapping.EG_PREFIX + HandoverMapping.EG_PREFS, toBundle(prefs))
            credOptions.forEach { (k, v) -> putString(HandoverMapping.EG_PREFIX + k, v) }
            allowOpen?.let { putBoolean(HandoverMapping.EG_PREFIX + HandoverMapping.EG_API_ALLOW_OPEN, it) }
            trusted?.let { putString(HandoverMapping.EG_PREFIX + HandoverMapping.EG_API_TRUSTED_PACKAGES, it) }
        }
        val sent = HandoverMapping.GlanceSent(prefs.keys, storeReads(context, read))
        Log.i(
            TAG,
            "glance: sending ${prefs.size} settings, credentials [${HandoverMapping.names(read.credentials).joinToString()}]" +
                (if (read.unreadable.isNotEmpty()) " (unreadable, kept: ${read.unreadable.joinToString()})" else "") +
                ", allow_open=${allowOpen != null}, trusted_packages=${trusted != null}, overwrite=false",
        )
        val outcome = callGlanceImport(context, pkg, options)
        Log.i(TAG, "glance: ${outcome.summary()}")
        val text = describe(outcome) + if (read.unreadable.isNotEmpty()) "; unreadable here: ${read.unreadable.joinToString()}" else ""
        val stateNow = stateFor(outcome)
        // Sent but not confirmed (kept by EG, invalid, unknown, missing) and unreadable stores: kept here.
        val held = if (outcome.imported) {
            (prefs.keys + sent.stores.flatMap { it.sent }).filterNot { outcome.confirmed(it) } + read.unreadable.map { "store:$it" }
        } else {
            null
        }
        record(st, glance = true, stateNow, text, done = outcome.imported || st.getBoolean(K_EG_DONE, false), invalid = held)
        return Ran(outcome, sent)
    }

    /** Each credential store as read now: readable, what it sent, whether it held anything. */
    private fun storeReads(context: Context, read: LegacyCredentials.ReadResult): List<HandoverMapping.StoreRead> {
        val present = LegacyCredentials.present(context)
        val sentNames = HandoverMapping.names(read.credentials)
        val c = read.credentials
        return LegacyCredentials.ALL.filter { it.name in present }.map { store ->
            val raw = when (store.name) {
                HandoverMapping.STORE_OCTOPUS -> listOf(c.octopusApiKey, c.octopusAccount)
                HandoverMapping.STORE_HOME_ASSISTANT -> listOf(c.haUrl, c.haToken)
                else -> listOf(c.googleHomeMasterToken, c.googleHomeAndroidId, c.googleHomeEmail)
            }
            HandoverMapping.StoreRead(
                name = store.name,
                readable = store.name !in read.unreadable,
                sent = sentNames.filter { HandoverMapping.credentialStoreOf(it) == store.name }.toSet(),
                hasData = raw.any { !it.isNullOrBlank() },
            )
        }
    }

    private fun stateFor(outcome: HandoverMapping.Outcome): AppState = when {
        outcome.imported -> AppState.DONE
        outcome.failure == HandoverMapping.Failure.TOO_OLD -> AppState.TOO_OLD
        outcome.failure == HandoverMapping.Failure.REFUSED -> AppState.REFUSED
        else -> AppState.FAILED
    }

    private fun callGlanceImport(context: Context, pkg: String, options: Bundle): HandoverMapping.Outcome {
        val component = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentServices(Intent(LauncherApi.ACTION_GLANCE_PROVIDER).setPackage(pkg), 0)
                .firstOrNull()?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
        }.getOrNull() ?: return HandoverMapping.Outcome(false, error = "Enhanced Glance has no launcher API service (too old?)", failure = HandoverMapping.Failure.TOO_OLD)

        val binderRef = AtomicReference<IBinder?>()
        val connected = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                binderRef.set(service)
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
            override fun onNullBinding(name: ComponentName) {
                connected.countDown()
            }
        }
        val bound = runCatching {
            context.bindService(Intent(LauncherApi.ACTION_GLANCE_PROVIDER).setComponent(component), connection, Context.BIND_AUTO_CREATE)
        }.onFailure { Log.w(TAG, "glance: bind failed", it) }.getOrDefault(false)
        if (!bound) {
            runCatching { context.unbindService(connection) }
            return HandoverMapping.Outcome(false, error = "couldn't bind Enhanced Glance's launcher API", failure = HandoverMapping.Failure.CALL_FAILED)
        }
        try {
            if (!connected.await(BIND_TIMEOUT_S, TimeUnit.SECONDS)) {
                return HandoverMapping.Outcome(false, error = "timeout: Enhanced Glance didn't connect in ${BIND_TIMEOUT_S}s", failure = HandoverMapping.Failure.TIMEOUT)
            }
            val binder = binderRef.get()
                ?: return HandoverMapping.Outcome(false, error = "Enhanced Glance's launcher API gave no connection", failure = HandoverMapping.Failure.CALL_FAILED)
            val provider = IGlanceProvider.Stub.asInterface(binder)
            val code = AtomicReference<Int?>()
            val report = AtomicReference<Bundle?>()
            val answered = CountDownLatch(1)
            val receiver = object : ResultReceiver(null) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    code.set(resultCode)
                    report.set(resultData)
                    answered.countDown()
                }
            }
            // A plain ResultReceiver: in a Bundle, a Parcelable is written with its class name, and
            // Enhanced Glance can't load this subclass, so it couldn't read the receiver (and its
            // report never came back: "no report"). The round trip keeps the binder, so the
            // answer still reaches onReceiveResult above.
            options.putParcelable(HandoverMapping.EG_PREFIX + HandoverMapping.EG_RESULT, plainReceiver(receiver))
            var timedOut = false
            val ran: Boolean? = try {
                callers.submit<Boolean> {
                    provider.performActionWithOptions(HandoverMapping.EG_TARGET, HandoverMapping.EG_ACTION, options)
                }.get(CALL_TIMEOUT_S, TimeUnit.SECONDS)
            } catch (e: TimeoutException) {
                timedOut = true
                Log.w(TAG, "glance: import call didn't return in ${CALL_TIMEOUT_S}s")
                null
            } catch (t: Throwable) {
                Log.w(TAG, "glance: import call failed: ${(t.cause ?: t).javaClass.simpleName}")
                null
            }
            // EG sends the report before returning; wait briefly in case it is still in flight.
            if (ran != null && code.get() == null) answered.await(if (ran) RESULT_TIMEOUT_S else 2L, TimeUnit.SECONDS)
            return HandoverMapping.egOutcome(ran, code.get(), lists(report.get()), timedOut = timedOut && code.get() == null)
        } finally {
            runCatching { context.unbindService(connection) }
        }
    }

    /** [r] as a plain [ResultReceiver] that forwards to it (the documented way to send one to another app). */
    private fun plainReceiver(r: ResultReceiver): ResultReceiver {
        val parcel = Parcel.obtain()
        try {
            r.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    // --- Enhanced Feed -----------------------------------------------------------------------

    private fun handOverFeed(context: Context, st: SharedPreferences, force: Boolean): Ran<HandoverMapping.FeedSent>? {
        val pkg = EnhancedAppPins.ENHANCED_FEED_PACKAGE
        val storedFeed = runCatching { context.getSharedPreferences(FOLD_FEED_PREFS, Context.MODE_PRIVATE).all }.getOrNull().orEmpty()
        val foldFeed = HandoverMapping.foldFeed(storedFeed)
        val glass = runCatching { LauncherPrefs.getPrefs(context).all }.getOrNull().orEmpty()
        val feedPrefs = HandoverMapping.feedPrefs(glass, PreferenceManager2.getInstance(context).rawSnapshot())
        if (!force && foldFeed.isEmpty() && HandoverMapping.SHARED_TEAM_KEYS.none { it in feedPrefs }) {
            record(st, glance = false, AppState.NOTHING_TO_MOVE, "nothing to hand over", done = true, invalid = emptyList())
            return null
        }
        val gate = gate(context, pkg, EnhancedAppPins.ENHANCED_FEED)
        if (gate != null) {
            record(st, glance = false, gate, gateText(gate, "Enhanced Feed"), done = false, invalid = null)
            return null
        }
        val owner = runCatching { context.packageManager.resolveContentProvider(EF_AUTHORITY, 0)?.packageName }.getOrNull()
        if (owner != pkg) {
            record(st, glance = false, AppState.TOO_OLD, "waiting: Enhanced Feed too old (no importer; update it)", done = false, invalid = null)
            return null
        }
        val extras = Bundle().apply {
            putInt(HandoverMapping.EF_PREFIX + HandoverMapping.EF_VERSION, HandoverMapping.IMPORT_VERSION)
            putBoolean(HandoverMapping.EF_PREFIX + HandoverMapping.EF_OVERWRITE, false)
            if (foldFeed.isNotEmpty()) putBundle(HandoverMapping.EF_PREFIX + HandoverMapping.EF_FOLD_FEED, toBundle(foldFeed))
            if (feedPrefs.isNotEmpty()) putBundle(HandoverMapping.EF_PREFIX + HandoverMapping.EF_FEED_PREFS, toBundle(feedPrefs))
        }
        // Stored fold_feed values that couldn't be sent (wrong type): the store is then kept whole.
        val unsent = storedFeed.keys.filter { it in HandoverMapping.EF_FOLD_FEED_KEYS && it !in foldFeed }
            .filterNot { it == "background_opacity" && (storedFeed[it] as? Int ?: 0) < 0 }
            .toSet()
        val sent = HandoverMapping.FeedSent(foldFeed.keys, feedPrefs.keys, unsent)
        Log.i(
            TAG,
            "feed: sending fold_feed [${foldFeed.keys.joinToString()}] (store has ${storedFeed.size} entries" +
                (if (unsent.isNotEmpty()) ", unsendable kept: ${unsent.joinToString()}" else "") +
                "), feed_prefs [${feedPrefs.keys.joinToString()}], overwrite=false",
        )
        var timedOut = false
        val returned: Result<Bundle?> = try {
            Result.success(
                callers.submit<Bundle?> {
                    context.contentResolver.call(Uri.parse("content://$EF_AUTHORITY"), HandoverMapping.EF_METHOD, null, extras)
                }.get(EF_CALL_TIMEOUT_S, TimeUnit.SECONDS),
            )
        } catch (e: TimeoutException) {
            timedOut = true
            Result.failure(e)
        } catch (t: Throwable) {
            Log.w(TAG, "feed: import call failed: ${(t.cause ?: t).javaClass.simpleName}")
            Result.failure(t.cause ?: t)
        }
        val bundle = returned.getOrNull()
        val outcome = when {
            timedOut -> HandoverMapping.Outcome(false, error = "timeout: Enhanced Feed didn't answer in ${EF_CALL_TIMEOUT_S}s", failure = HandoverMapping.Failure.TIMEOUT)
            returned.isFailure -> HandoverMapping.Outcome(
                false,
                error = "call failed (${returned.exceptionOrNull()?.javaClass?.simpleName})",
                failure = HandoverMapping.Failure.CALL_FAILED,
            )
            else -> HandoverMapping.efOutcome(
                bundle != null,
                bundle?.takeIf { it.containsKey(HandoverMapping.REPORT_RESULT) }?.getInt(HandoverMapping.REPORT_RESULT),
                lists(bundle),
            )
        }
        val counts = bundle?.getBundle("counts")?.let { c -> c.keySet().sorted().joinToString { "$it=${c.getInt(it)}" } }
        Log.i(TAG, "feed: ${outcome.summary()}" + (counts?.let { " ($it)" } ?: ""))
        val sentText = if (outcome.imported) {
            "; sent fold_feed ${foldFeed.size}, feed_prefs ${feedPrefs.size}" + if (foldFeed.isEmpty()) " (no built-in feed store here)" else ""
        } else {
            ""
        }
        val held = if (outcome.imported) {
            (foldFeed.keys.filter { it != "known_defaults" }.map { HandoverMapping.EF_PREFIX_FOLD_FEED + it } +
                feedPrefs.keys.map { HandoverMapping.EF_PREFIX_FEED_PREFS + it }).filterNot { outcome.confirmed(it) } +
                unsent.map { HandoverMapping.EF_PREFIX_FOLD_FEED + it }
        } else {
            null
        }
        record(
            st, glance = false,
            stateFor(outcome),
            describe(outcome) + sentText + (counts?.let { "; $it" } ?: ""),
            done = outcome.imported || st.getBoolean(K_EF_DONE, false),
            invalid = held,
        )
        return Ran(outcome, sent)
    }

    // --- Deleting what was imported ----------------------------------------------------------

    private fun deleteWhatWasImported(context: Context, eg: Ran<HandoverMapping.GlanceSent>?, ef: Ran<HandoverMapping.FeedSent>?) {
        val deletion = HandoverMapping.deletableAfter(eg?.outcome, eg?.sent, ef?.outcome, ef?.sent)
        if (deletion.isEmpty) {
            if (eg != null || ef != null) Log.i(TAG, "nothing deleted this run")
            return
        }

        val pm2 = PreferenceManager2.getInstance(context)
        val present = pm2.rawSnapshot().keys
        val keys = deletion.prefKeys.flatMap { listOf(it, it + HandoverMapping.INNER_SUFFIX) }.filter { it in present }
        if (keys.isNotEmpty()) {
            runCatching { runBlocking { pm2.removeRawKeys(keys.toSet()) } }
                .onSuccess { Log.i(TAG, "deleted ${keys.size} Glance settings now kept by Enhanced Glance/Feed") }
                .onFailure { Log.w(TAG, "couldn't delete the old Glance settings", it) }
        }
        deletion.credentialStores.mapNotNull(LegacyCredentials::storeOf)
            .filter { it.name in LegacyCredentials.present(context) }
            .forEach { store ->
                runCatching { LegacyCredentials.delete(context, store) }
                    .onSuccess { Log.i(TAG, "deleted Origami's ${store.name} credentials (now in Enhanced Glance)") }
                    .onFailure { Log.w(TAG, "couldn't delete the ${store.name} credentials", it) }
            }
        if (deletion.glanceCaches) {
            runCatching {
                listOf(
                    File(context.noBackupFilesDir, "fold_glance_cards_v1.json"),
                    File(context.noBackupFilesDir, "fold_glance_cards_v1.json.tmp"),
                ).forEach { if (it.exists()) it.delete() }
                File(context.cacheDir, "glance_net").deleteRecursively()
                // Posted cards are no longer drawn by Origami; the key and the open-receiver
                // settings stay, since the GLANCE_POST relay still uses them.
                val api = context.getSharedPreferences(GLANCE_API_PREFS, Context.MODE_PRIVATE)
                if (api.contains("cards")) api.edit().remove("cards").apply()
            }.onFailure { Log.w(TAG, "couldn't delete the old Glance caches", it) }
        }
        if (deletion.feedStore) {
            runCatching {
                val prefs = context.getSharedPreferences(FOLD_FEED_PREFS, Context.MODE_PRIVATE)
                if (prefs.all.isNotEmpty()) {
                    prefs.edit().clear().apply()
                    Log.i(TAG, "deleted Origami's built-in feed store (Enhanced Feed confirmed every key)")
                }
                listOf(
                    File(context.filesDir, "fold_feed_cache.json"),
                    File(context.filesDir, "fold_feed_cache.json.tmp"),
                    File(context.filesDir, "fold_feed_strip.json"),
                    File(context.filesDir, "fold_feed_strip.json.tmp"),
                    File(context.cacheDir, "fold_feed_images_v2.json"),
                ).forEach { if (it.exists()) it.delete() }
            }.onFailure { Log.w(TAG, "couldn't delete the old feed store", it) }
        }
    }

    // --- State -------------------------------------------------------------------------------

    /** Whether Origami still holds Glance data only Enhanced Glance uses now (settings or credentials) that isn't held back on purpose. */
    private fun glanceDataLeft(context: Context): Boolean = runCatching {
        val sendable = HandoverMapping.glancePrefs(PreferenceManager2.getInstance(context).rawSnapshot()).keys
        val kept = state(context).getStringSet(K_EG_INVALID, emptySet()).orEmpty()
        val keptStores = kept.mapNotNull { k -> if (k.startsWith("store:")) k.removePrefix("store:") else HandoverMapping.credentialStoreOf(k) }
        HandoverMapping.EG_ONLY_PREF_KEYS.any { it in sendable && it !in kept } ||
            LegacyCredentials.present(context).any { it !in keptStores }
    }.getOrDefault(false)

    private fun feedDataLeft(context: Context): Boolean = runCatching {
        val feed = HandoverMapping.foldFeed(context.getSharedPreferences(FOLD_FEED_PREFS, Context.MODE_PRIVATE).all)
        val kept = state(context).getStringSet(K_EF_INVALID, emptySet()).orEmpty()
        feed.keys.any { it != "known_defaults" && HandoverMapping.EF_PREFIX_FOLD_FEED + it !in kept }
    }.getOrDefault(false)

    /** Null when the app may be called; otherwise why not. */
    private fun gate(context: Context, pkg: String, pin: EnhancedAppPins.Pin): AppState? {
        val installed = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        if (!installed) return AppState.NOT_INSTALLED
        // Pinned key required, debug builds included: this carries the user's data and credentials.
        if (!EnhancedAppIdentity.isTrusted(context, pkg, pin, TAG)) return AppState.NOT_TRUSTED
        return null
    }

    private fun gateText(state: AppState, app: String) = when (state) {
        AppState.NOT_INSTALLED -> "waiting: $app isn't installed (Origami keeps its copy until it is)"
        AppState.NOT_TRUSTED -> "waiting: $app isn't signed by its pinned key (not sent)"
        else -> state.name
    }

    private fun describe(o: HandoverMapping.Outcome): String = o.summary()

    private fun record(st: SharedPreferences, glance: Boolean, state: AppState, text: String, done: Boolean, invalid: List<String>?) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        st.edit().apply {
            putString(if (glance) K_EG_STATE else K_EF_STATE, state.name)
            putString(if (glance) K_EG_LAST else K_EF_LAST, "$stamp: $text")
            putBoolean(if (glance) K_EG_DONE else K_EF_DONE, done)
            if (invalid != null) putStringSet(if (glance) K_EG_INVALID else K_EF_INVALID, invalid.toSet())
        }.commit()
        Log.i(TAG, "${if (glance) "glance" else "feed"}: ${state.name}: $text")
    }

    private fun publish(context: Context) {
        val st = state(context)
        fun app(k: String) = st.getString(k, null)?.let { runCatching { AppState.valueOf(it) }.getOrNull() }
        _status.value = Status(
            glance = app(K_EG_STATE),
            feed = app(K_EF_STATE),
            glanceLast = st.getString(K_EG_LAST, null),
            feedLast = st.getString(K_EF_LAST, null),
            running = pending.get() > 0,
        )
    }

    /** Lines for the debug report. */
    fun describeForReport(context: Context): String = buildString {
        val st = state(context)
        appendLine("glance hand-over: ${st.getString(K_EG_STATE, "not run")} done=${st.getBoolean(K_EG_DONE, false)} | ${st.getString(K_EG_LAST, "-")}")
        appendLine("feed hand-over: ${st.getString(K_EF_STATE, "not run")} done=${st.getBoolean(K_EF_DONE, false)} | ${st.getString(K_EF_LAST, "-")}")
        appendLine("legacy glance data left: ${glanceDataLeft(context)}; legacy feed data left: ${feedDataLeft(context)}")
    }

    private fun state(context: Context): SharedPreferences = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)

    private fun lists(b: Bundle?): Map<String, List<String>> {
        if (b == null) return emptyMap()
        return HandoverMapping.REPORT_LISTS.associateWith { runCatching { b.getStringArrayList(it) }.getOrNull().orEmpty() }
    }

    private fun toBundle(map: Map<String, Any>): Bundle = Bundle().apply {
        map.forEach { (k, v) ->
            when (v) {
                is Boolean -> putBoolean(k, v)
                is Int -> putInt(k, v)
                is Float -> putFloat(k, v)
                is String -> putString(k, v)
                is ArrayList<*> -> putStringArrayList(k, ArrayList(v.filterIsInstance<String>()))
            }
        }
    }
}
