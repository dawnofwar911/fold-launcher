package app.lawnchair.debug

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.lawnchair.ui.preferences.about.OrigamiVersion
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Origami: a small persistent log, so Alex can share what happened without adb.
 *
 * An app may read its own process's logcat without any permission, but that buffer is lost with
 * the process (a crash, a restart). So on start a background thread runs
 * `logcat -v threadtime --pid=<ours> -s <our tags>` and copies every line into
 * filesDir/logs/fold.log, rotated to fold.log.1 at [MAX_FILE_BYTES] (two files, ~2 MB in total).
 * The reader is restarted if logcat dies. Uncaught exceptions are also written to
 * filesDir/logs/crash.txt before the normal crash handling runs.
 *
 * Nothing here may ever throw into the caller or block the main thread.
 */
object FoldLog {
    const val TAG = "FoldLog"

    /** Tags copied into the file (plus AndroidRuntime errors and System.err warnings). */
    val TAGS = listOf(
        "FoldFeed", "FoldGlance", "FoldDiy", "FoldScreenScope", "FoldGlass", "FoldFolder",
        "FoldLog", "FoldHome", "OrigamiCleanup", "FoldTheme", "FoldMotion",
        "FoldWidget", "OrigamiRestore", "OrigamiSafetyBackup",
        // Glance size changes: every reflow move, its checks, Undo and the copy before a resize
        "GlancePlacement",
        // Origami Dock (app.lawnchair.dock): trigger, reveal, hide reasons, launches, strip bounds
        "OrigamiDock",
        // Origami Dock position changes: the trigger and the open dock, with why (IME, app switch)
        "FoldDock",
        // Whether this device folds: every signal and each change (FoldDevice, FoldHardware)
        "FoldDevice",
    )

    /** Short names for Developer options › Fold log tags ("FoldMotion" is "Motion"). */
    fun label(tag: String): String = when {
        tag == "FoldLog" -> "Log"
        tag == "FoldDock" -> "Dock position"
        tag == "FoldDevice" -> "Foldable"
        tag.startsWith("Fold") -> tag.removePrefix("Fold")
        tag.startsWith("Origami") -> tag.removePrefix("Origami")
        else -> tag
    }

    /** Developer options › Fold log tags: the tags turned off (shared by both screens). */
    const val KEY_TAGS_OFF = "pref_debugFoldLogTagsOff"

    /** Developer options › Fold log tags: verbose lines too (off: debug and up). */
    const val KEY_VERBOSE = "pref_debugFoldLogVerbose"

    private const val MAX_FILE_BYTES = 1024L * 1024L
    private const val MAX_CRASH_BYTES = 256L * 1024L

    @Volatile private var started = false
    private var appContext: Context? = null

    @Volatile private var logcatProcess: java.lang.Process? = null

    @Volatile private var reloadRequested = false

    /** The tags kept and the level, as last read from the settings. */
    private class Filter(val tags: List<String>, val verbose: Boolean)

    private fun filter(context: Context): Filter = try {
        val sp = com.android.launcher3.LauncherPrefs.getPrefs(context)
        val off = sp.getStringSet(KEY_TAGS_OFF, emptySet()).orEmpty()
        Filter(TAGS.filter { it !in off }, sp.getBoolean(KEY_VERBOSE, true))
    } catch (t: Throwable) {
        Filter(TAGS, true)
    }

    /**
     * Developer options changed the tags or the level: the logcat reader restarts with the new
     * filter (it carries on from now, nothing already in fold.log is removed).
     */
    @JvmStatic
    fun reload() {
        if (!started) return
        reloadRequested = true
        runCatching { logcatProcess?.destroy() }
    }

    fun logsDir(context: Context): File = File(context.filesDir, "logs")
    fun logFile(context: Context): File = File(logsDir(context), "fold.log")
    fun oldLogFile(context: Context): File = File(logsDir(context), "fold.log.1")
    fun crashFile(context: Context): File = File(logsDir(context), "crash.txt")

    /** Starts the log reader and the crash hook once per process. Safe to call more than once. */
    @JvmStatic
    fun start(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        try {
            val app = context.applicationContext ?: context
            appContext = app
            installCrashHook(app)
            val thread = Thread({ readLoop(app) }, "FoldLog")
            thread.isDaemon = true
            thread.priority = Thread.MIN_PRIORITY
            thread.start()
        } catch (t: Throwable) {
            Log.w(TAG, "log reader not started", t)
        }
    }

    private fun logcatCommand(first: Boolean, filter: Filter): List<String> {
        val cmd = mutableListOf("logcat", "-v", "threadtime", "--pid=${Process.myPid()}")
        // A restarted reader only needs what comes next; the first one also takes what this
        // process logged before it started.
        if (!first) cmd += listOf("-T", "1")
        cmd += "-s"
        val level = if (filter.verbose) "V" else "D"
        filter.tags.forEach { cmd += "$it:$level" }
        cmd += listOf("AndroidRuntime:E", "System.err:W", "*:S")
        return cmd
    }

    private fun readLoop(context: Context) {
        var first = true
        var backoffMs = 2_000L
        while (true) {
            val startedAt = SystemClock.elapsedRealtime()
            var process: java.lang.Process? = null
            try {
                logsDir(context).mkdirs()
                val filter = filter(context)
                val tagsNote = if (filter.tags.size == TAGS.size) "all tags" else "tags ${filter.tags.joinToString(",").ifEmpty { "none" }}"
                appendLine(context, "===== FoldLog ${if (first) "start" else "restart"} ${now()} pid=${Process.myPid()} " +
                    "version=${OrigamiVersion.debugLine(OrigamiVersion.current)} " +
                    "device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT} " +
                    "($tagsNote, ${if (filter.verbose) "verbose" else "debug and up"})")
                process = ProcessBuilder(logcatCommand(first, filter)).redirectErrorStream(true).start()
                logcatProcess = process
                first = false
                BufferedReader(InputStreamReader(process.inputStream), 8192).use { reader ->
                    var writer = openWriter(context)
                    try {
                        var written = logFile(context).length()
                        val runtimeLimiter = CrashTrim.RuntimeRunLimiter()
                        while (true) {
                            val read = reader.readLine() ?: break
                            for (line in runtimeLimiter.accept(read)) {
                                writer.write(line)
                                writer.write("\n")
                                written += line.length + 1
                            }
                            // Flush when nothing else is waiting, so a crash loses little.
                            if (!reader.ready()) writer.flush()
                            if (written > MAX_FILE_BYTES) {
                                writer.close()
                                rotate(context)
                                writer = openWriter(context)
                                written = 0L
                            }
                        }
                    } finally {
                        runCatching { writer.close() }
                    }
                }
            } catch (t: Throwable) {
                runCatching { Log.w(TAG, "log reader stopped", t) }
            } finally {
                runCatching { process?.destroy() }
            }
            logcatProcess = null
            // Developer options changed the filter: start again with it straight away
            if (reloadRequested) {
                reloadRequested = false
                backoffMs = 2_000L
                continue
            }
            // logcat ended: restart it, backing off if it keeps dying straight away.
            backoffMs = if (SystemClock.elapsedRealtime() - startedAt > 60_000L) 2_000L else (backoffMs * 2).coerceAtMost(5 * 60_000L)
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun openWriter(context: Context): Writer =
        OutputStreamWriter(FileOutputStream(logFile(context), true), Charsets.UTF_8).buffered(8192)

    private fun rotate(context: Context) {
        runCatching {
            val old = oldLogFile(context)
            old.delete()
            logFile(context).renameTo(old)
        }
    }

    private fun appendLine(context: Context, line: String) {
        runCatching {
            val file = logFile(context)
            if (file.length() > MAX_FILE_BYTES) rotate(context)
            file.appendText(line + "\n")
        }
    }

    private fun installCrashHook(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrash(context, thread, throwable)
            } catch (_: Throwable) {
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun writeCrash(context: Context, thread: Thread, throwable: Throwable) {
        val dir = logsDir(context)
        dir.mkdirs()
        val file = crashFile(context)
        // Keep the newest reports: past the cap, start the file again from this one.
        if (file.length() > MAX_CRASH_BYTES) file.delete()
        file.appendText(
            "===== crash ${now()} thread=${thread.name} version=${OrigamiVersion.debugLine(OrigamiVersion.current)}\n" +
                CrashTrim.trimTrace(Log.getStackTraceString(throwable)) + "\n",
        )
    }

    /** This process's whole logcat buffer, now (every tag), for the shared report. */
    fun dumpOwnLogcat(maxBytes: Int = 4 * 1024 * 1024): String = try {
        val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=${Process.myPid()}")
            .redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { reader ->
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
                // Keep the newest part when the buffer is huge.
                if (sb.length > maxBytes * 2) sb.delete(0, sb.length - maxBytes)
            }
            if (sb.length > maxBytes) sb.delete(0, sb.length - maxBytes)
            sb.toString()
        }
        runCatching { process.destroy() }
        text
    } catch (t: Throwable) {
        "logcat dump failed: ${t.javaClass.name}: ${t.message}\n"
    }

    /**
     * Whether this app may read the whole device log (READ_LOGS, granted once over adb:
     * `adb shell pm grant dev.dawnofwar911.foldlauncher android.permission.READ_LOGS`).
     */
    fun canReadSystemLog(context: Context): Boolean = try {
        context.checkSelfPermission("android.permission.READ_LOGS") == android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    /**
     * The whole device's recent log (every process: the system's fold and display-switch
     * transitions, WindowManager, SystemUI), only with READ_LOGS granted; null without it.
     * The newest [maxBytes] are kept.
     */
    fun dumpSystemLogcat(context: Context, maxBytes: Int = 6 * 1024 * 1024): String? {
        if (!canReadSystemLog(context)) return null
        return try {
            val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-b", "main,system,events", "-t", "60000")
                .redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    sb.append(buf, 0, n)
                    if (sb.length > maxBytes * 2) sb.delete(0, sb.length - maxBytes)
                }
                if (sb.length > maxBytes) sb.delete(0, sb.length - maxBytes)
                sb.toString()
            }
            runCatching { process.destroy() }
            text
        } catch (t: Throwable) {
            "system logcat dump failed: ${t.javaClass.name}: ${t.message}\n"
        }
    }

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
}
