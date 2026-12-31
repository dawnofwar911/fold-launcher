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

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import app.lawnchair.shizuku.ShizukuRebind
import com.android.launcher3.BuildConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

/**
 * Shizuku, when Origami already has it (Glass & blur's live wallpaper capture asks for it): the
 * shell user can put a running task into split view (WMShell's own command) and start an app in
 * a pop-up window (am start --windowingMode 5), which no app can do from its own process.
 * The service ([DockShellService]) starts on first use and stays while the dock runs.
 */
object DockShell {
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var service: IDockShell? = null

    @Volatile
    private var latch = CountDownLatch(1)

    @Volatile
    private var binding = false

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, DockShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("dock_shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
            binding = false
            main.removeCallbacks(bindTimeout)
            if (binder != null && binder.pingBinder()) {
                service = IDockShell.Stub.asInterface(binder)
                // The shell service's own process can die (Auto Blocker, low memory) without
                // Shizuku going: noticed here at once, not at the next drop
                runCatching { binder.linkToDeath({ onShellGone("dock shell process died") }, 0) }
                if (rebind.attempts > 0) Log.d(OrigamiDock.TAG, "dock shell: connected again after ${rebind.attempts} tries")
                rebind.onConnected()
            } else {
                scheduleRebind("dock shell bound with no live binder")
            }
            latch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            onShellGone("dock shell disconnected")
        }
    }

    /**
     * Whether the dock wants the shell service (set by [connect], cleared by [disconnect]): only
     * then is it bound again by itself when Shizuku comes back or the service dies.
     */
    @Volatile
    private var wanted = false

    /** Rebinding after a drop: backoff, attempts, reset when Shizuku comes back ([ShizukuRebind]). */
    private val rebind = ShizukuRebind()

    private var listenersAdded = false

    private val rebindRunnable = Runnable {
        if (!wanted || service != null) return@Runnable
        if (!refreshAvailable()) {
            // Shizuku itself is gone: its binder-received listener binds again when it returns
            Log.d(OrigamiDock.TAG, "dock shell: rebind waits for Shizuku (${state()})")
            return@Runnable
        }
        bind()
    }

    /** A bind that never answers (Shizuku died mid-bind) would block every later [connect]. */
    private val bindTimeout = Runnable {
        if (binding && service == null) {
            binding = false
            latch.countDown()
            scheduleRebind("dock shell bind timed out")
        }
    }

    private fun onShellGone(why: String) {
        main.post {
            val had = service != null || binding
            binding = false
            service = null
            main.removeCallbacks(bindTimeout)
            latch.countDown()
            if (had) scheduleRebind(why)
        }
    }

    /** Binds again after the backoff, while the dock wants it (main thread). */
    private fun scheduleRebind(why: String) {
        if (!wanted) return
        val delay = rebind.nextDelay()
        if (delay == null) {
            // Quiet: one line, then it waits for Shizuku to come back or the next dock use
            if (rebind.takeGaveUp()) Log.w(OrigamiDock.TAG, "dock shell: $why; stopped retrying until Shizuku comes back or the dock is used")
            return
        }
        Log.d(OrigamiDock.TAG, "dock shell: $why; binding again in $delay ms (try ${rebind.attempts})")
        main.removeCallbacks(rebindRunnable)
        main.postDelayed(rebindRunnable, delay)
    }

    private fun addListeners() {
        if (listenersAdded) return
        listenersAdded = true
        runCatching {
            Shizuku.addBinderDeadListener {
                availableCache = false
                availableAt = android.os.SystemClock.uptimeMillis()
                main.post {
                    if (service != null || binding) Log.d(OrigamiDock.TAG, "dock shell: Shizuku stopped; the dock binds again when it is back")
                    binding = false
                    service = null
                    main.removeCallbacks(bindTimeout)
                    main.removeCallbacks(rebindRunnable)
                    latch.countDown()
                }
            }
            // Not sticky: the binder at start-up is the first connect's business
            Shizuku.addBinderReceivedListener {
                availableCache = null
                main.post {
                    rebind.reset()
                    if (wanted && service == null) {
                        Log.d(OrigamiDock.TAG, "dock shell: Shizuku is back; binding again")
                        main.removeCallbacks(rebindRunnable)
                        // A moment for Shizuku to finish starting before the bind
                        main.postDelayed(rebindRunnable, ShizukuRebind.AFTER_RETURN_MS)
                    }
                }
            }
        }.onFailure { Log.w(OrigamiDock.TAG, "dock shell: Shizuku listeners failed", it) }
    }

    /** Shizuku is running and Origami holds its permission. */
    fun available(): Boolean = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    @Volatile
    private var availableCache: Boolean? = null

    @Volatile
    private var availableAt = 0L
    private val background by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "OrigamiDockShizuku") } }

    /**
     * [available] for the main thread (drag start, drop, menu): the last reading when it is under
     * [AVAILABLE_TTL_MS] old, refreshed in the background; three Shizuku binder calls otherwise
     * ran on the launcher's main thread at every drag (build 313 lag pass).
     */
    fun availableCached(): Boolean {
        val c = availableCache
        if (c == null) return refreshAvailable()
        if (android.os.SystemClock.uptimeMillis() - availableAt > AVAILABLE_TTL_MS) refreshAvailableAsync()
        return c
    }

    fun refreshAvailable(): Boolean {
        val v = available()
        availableCache = v
        availableAt = android.os.SystemClock.uptimeMillis()
        return v
    }

    fun refreshAvailableAsync() {
        runCatching { background.execute { refreshAvailable() } }
    }

    private const val AVAILABLE_TTL_MS = 10_000L

    /** A word for the log: why Shizuku can't be used. */
    fun state(): String = try {
        when {
            !Shizuku.pingBinder() -> "Shizuku not running"
            Shizuku.isPreV11() -> "Shizuku too old"
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "Shizuku permission not granted"
            service != null -> "Shizuku ready (dock shell connected)"
            else -> "Shizuku ready"
        }
    } catch (t: Throwable) {
        "Shizuku unavailable (${t.javaClass.simpleName})"
    }

    /** Starts the shell service (main thread); kept bound (and bound again after a drop) until [disconnect]. */
    fun connect() {
        wanted = true
        addListeners()
        // A use of the dock: a fresh set of tries after earlier ones ran out
        if (service == null && !binding) rebind.reset()
        bind()
    }

    private fun bind() {
        if (service != null || binding || !available()) return
        binding = true
        latch = CountDownLatch(1)
        main.removeCallbacks(bindTimeout)
        main.postDelayed(bindTimeout, ShizukuRebind.BIND_TIMEOUT_MS)
        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            binding = false
            main.removeCallbacks(bindTimeout)
            latch.countDown()
            Log.w(OrigamiDock.TAG, "dock shell: Shizuku bind failed (${t.javaClass.simpleName})")
            scheduleRebind("dock shell bind failed")
        }
    }

    fun disconnect() {
        wanted = false
        main.removeCallbacks(rebindRunnable)
        main.removeCallbacks(bindTimeout)
        rebind.reset()
        if (service == null) return
        service = null
        runCatching { Shizuku.unbindUserService(args, connection, true) }
    }

    /** A call on the service failed with its process gone: forget it and bind again. */
    private fun noteCallFailure(t: Throwable) {
        if (t is android.os.DeadObjectException) onShellGone("dock shell call hit a dead service")
    }

    /**
     * Runs [argv] as the shell user. Blocks (never the main thread): waits up to 3 s for the
     * service to start. Returns the exit code (-1 not run, -2 timed out) and the output.
     */
    fun exec(argv: List<String>, timeoutMs: Long = 3000L): Pair<Int, String> {
        if (service == null) {
            main.post { connect() }
            runCatching { latch.await(3000, TimeUnit.MILLISECONDS) }
        }
        val s = service ?: return -1 to "dock shell not connected (${state()})"
        return try {
            DockShellCommands.parseResult(s.exec(argv.toTypedArray(), timeoutMs))
        } catch (t: Throwable) {
            noteCallFailure(t)
            -1 to "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /**
     * [exec] with room for [maxBytes] of output (task lists; build 385's `am stack list` was cut
     * at 16 KB = 20 tasks). A shell service from an older Origami without the call falls back to
     * [exec]. A cut output ends with [DockShellCommands.TRUNCATED_MARK].
     */
    fun execLong(argv: List<String>, timeoutMs: Long = 3000L, maxBytes: Int = LONG_OUTPUT): Pair<Int, String> {
        if (service == null) {
            main.post { connect() }
            runCatching { latch.await(3000, TimeUnit.MILLISECONDS) }
        }
        val s = service ?: return -1 to "dock shell not connected (${state()})"
        return try {
            DockShellCommands.parseResult(s.execMax(argv.toTypedArray(), timeoutMs, maxBytes))
        } catch (t: Throwable) {
            if (t is android.os.DeadObjectException) {
                noteCallFailure(t)
                return -1 to "DeadObjectException: dock shell died"
            }
            Log.w(OrigamiDock.TAG, "dock shell: execMax unavailable (${t.javaClass.simpleName}), plain exec")
            exec(argv, timeoutMs)
        }
    }

    /** Output room for task lists: about 200 root tasks on One UI. */
    const val LONG_OUTPUT = 192 * 1024
}
