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
            if (binder != null && binder.pingBinder()) service = IDockShell.Stub.asInterface(binder)
            latch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            binding = false
            service = null
        }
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

    /** Starts the shell service (main thread). */
    fun connect() {
        if (service != null || binding || !available()) return
        binding = true
        latch = CountDownLatch(1)
        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            binding = false
            latch.countDown()
            Log.w(OrigamiDock.TAG, "dock shell: Shizuku bind failed", t)
        }
    }

    fun disconnect() {
        if (service == null) return
        service = null
        runCatching { Shizuku.unbindUserService(args, connection, true) }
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
            Log.w(OrigamiDock.TAG, "dock shell: execMax unavailable (${t.javaClass.simpleName}), plain exec")
            exec(argv, timeoutMs)
        }
    }

    /** Output room for task lists: about 200 root tasks on One UI. */
    const val LONG_OUTPUT = 192 * 1024
}
