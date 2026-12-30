package app.lawnchair.debug

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.android.launcher3.BuildConfig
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
    )

    private const val MAX_FILE_BYTES = 1024L * 1024L
    private const val MAX_CRASH_BYTES = 256L * 1024L

    @Volatile private var started = false
    private var appContext: Context? = null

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

    private fun logcatCommand(first: Boolean): List<String> {
        val cmd = mutableListOf("logcat", "-v", "threadtime", "--pid=${Process.myPid()}")
        // A restarted reader only needs what comes next; the first one also takes what this
        // process logged before it started.
        if (!first) cmd += listOf("-T", "1")
        cmd += "-s"
        TAGS.forEach { cmd += "$it:V" }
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
                appendLine(context, "===== FoldLog ${if (first) "start" else "restart"} ${now()} pid=${Process.myPid()} " +
                    "version=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) commit=${BuildConfig.COMMIT_HASH} " +
                    "device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT}")
                process = ProcessBuilder(logcatCommand(first)).redirectErrorStream(true).start()
                first = false
                BufferedReader(InputStreamReader(process.inputStream), 8192).use { reader ->
                    var writer = openWriter(context)
                    try {
                        var written = logFile(context).length()
                        while (true) {
                            val line = reader.readLine() ?: break
                            writer.write(line)
                            writer.write("\n")
                            written += line.length + 1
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
            "===== crash ${now()} thread=${thread.name} version=${BuildConfig.VERSION_NAME} commit=${BuildConfig.COMMIT_HASH}\n" +
                Log.getStackTraceString(throwable) + "\n",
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

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
}
