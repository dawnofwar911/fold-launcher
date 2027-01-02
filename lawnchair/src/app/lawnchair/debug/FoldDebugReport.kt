package app.lawnchair.debug

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import app.lawnchair.blur.FoldScreenWallpapers
import app.lawnchair.blur.LiveWallpaperCapture
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.preferences.about.OrigamiVersion
import com.android.launcher3.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Origami: Settings > About > Debug. Builds a zip of the persistent log ([FoldLog]), this
 * process's logcat now, the latest crash and bug reports and a short header, and opens the share
 * sheet for it through the app's existing FileProvider (`<package>.fileprovider`, cache-path
 * "logs"). Every step is guarded: a missing piece is noted in the zip, never a crash.
 */
object FoldDebugReport {
    private const val TAG = FoldLog.TAG

    /** Zip and share. Call from a coroutine; the work runs on the IO dispatcher. */
    suspend fun share(context: Context) {
        val file = try {
            withContext(Dispatchers.IO) { buildZip(context) }
        } catch (t: Throwable) {
            Log.e(TAG, "debug report failed", t)
            null
        }
        if (file == null) {
            toast(context, "Couldn't create the debug logs")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Origami debug logs ${BuildConfig.VERSION_NAME}")
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Share Origami debug logs").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (t: Throwable) {
            Log.e(TAG, "debug report share failed", t)
            toast(context, "Couldn't open the share sheet")
        }
    }

    /** Copies the feed status lines (provider, Enhanced Feed trust, glass keys) to the clipboard. */
    fun copyFeedDiagnostics(context: Context) {
        try {
            val text = feedStatus(context)
            Log.i("FoldFeed", "diagnostics copied:\n$text")
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("Enhanced Feed diagnostics", text))
            toast(context, "Feed diagnostics copied")
        } catch (t: Throwable) {
            Log.w(TAG, "copy feed diagnostics failed", t)
            toast(context, "Couldn't copy the diagnostics")
        }
    }

    private fun toast(context: Context, text: String) {
        runCatching { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }

    private fun buildZip(context: Context): File {
        // cache/logs is the FileProvider's "log_files" path.
        val dir = File(context.cacheDir, "logs/debug")
        dir.mkdirs()
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val out = File(dir, "origami-debug-$stamp.zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun text(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            fun file(name: String, f: File) {
                if (!f.isFile) return
                runCatching {
                    zip.putNextEntry(ZipEntry(name))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }.onFailure { runCatching { zip.closeEntry() } }
            }
            text("header.txt", safe { header(context) })
            text("feed-diagnostics.txt", safe { feedStatus(context) })
            file("fold.log.1", FoldLog.oldLogFile(context))
            file("fold.log", FoldLog.logFile(context))
            file("crash.txt", FoldLog.crashFile(context))
            text("logcat-now.txt", FoldLog.dumpOwnLogcat())
            // The whole device's log (the system's own fold transition), with READ_LOGS granted over adb
            FoldLog.dumpSystemLogcat(context)?.let { text("logcat-system.txt", it) }
            // Lawnchair's crash bug reports (cache/logs/<id>/*.txt), newest five.
            val reports = File(context.cacheDir, "logs").listFiles().orEmpty()
                .filter { it.isDirectory && it.name != "debug" }
                .flatMap { it.listFiles().orEmpty().filter { f -> f.isFile && f.name.endsWith(".txt") } }
                .sortedByDescending { it.lastModified() }
                .take(5)
            reports.forEachIndexed { i, f -> file("bugreports/${i + 1}-${f.name.replace('/', '_')}", f) }
        }
        Log.i(TAG, "debug report ${out.name}: ${out.length() / 1024} KB")
        return out
    }

    private inline fun safe(block: () -> String): String = try {
        block()
    } catch (t: Throwable) {
        "failed: ${t.javaClass.name}: ${t.message}\n"
    }

    /**
     * Origami: the -1 feed is an overlay app (Enhanced Feed, Google...) since the built-in feed was
     * removed: which one is chosen, whether Enhanced Feed is installed and trusted, and the glass
     * keys sent to it. Safe from any thread; never throws.
     */
    private fun feedStatus(context: Context): String = buildString {
        fun line(key: String, value: () -> Any?) {
            appendLine("$key: ${try { value() } catch (t: Throwable) { "? (${t.javaClass.simpleName})" }}")
        }
        appendLine("Feed status ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        line("feed provider") { PreferenceManager.getInstance(context).feedProvider.get().ifEmpty { "(blank = stock default)" } }
        line("feed enabled") { PreferenceManager2.getInstance(context).enableFeed.firstCached() }
        val ef = app.lawnchair.util.EnhancedAppPins.ENHANCED_FEED_PACKAGE
        line("enhanced feed installed") { runCatching { context.packageManager.getPackageInfo(ef, 0) }.isSuccess }
        line("enhanced feed version") { packageVersion(context, ef) }
        line("enhanced feed trust") {
            app.lawnchair.util.EnhancedAppIdentity.describe(context, ef, app.lawnchair.util.EnhancedAppPins.ENHANCED_FEED, "FoldFeed")
        }
        line("glass keys") { app.lawnchair.feed.FeedGlassExtras.describe(app.lawnchair.feed.FeedGlassExtras.build(context)) }
    }

    private fun packageVersion(context: Context, pkg: String): String = runCatching {
        val info = context.packageManager.getPackageInfo(pkg, 0)
        "${info.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
    }.getOrDefault("not installed")

    private fun header(context: Context): String = buildString {
        val prefs = PreferenceManager.getInstance(context)
        val prefs2 = PreferenceManager2.getInstance(context)
        fun line(key: String, value: () -> Any?) {
            appendLine("$key: ${try { value() } catch (t: Throwable) { "? (${t.javaClass.simpleName})" }}")
        }
        appendLine("Origami debug report ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
        // Origami: a stable release shows its version and build only, no commit
        val origamiBuild = OrigamiVersion.current
        line("version") { "${OrigamiVersion.debugLine(origamiBuild)} (${BuildConfig.VERSION_CODE})" }
        if (OrigamiVersion.showsCommit(origamiBuild)) line("commit") { BuildConfig.COMMIT_HASH }
        line("package") { context.packageName }
        line("system log") {
            if (FoldLog.canReadSystemLog(context)) {
                "included (logcat-system.txt)"
            } else {
                "not included (adb shell pm grant ${context.packageName} android.permission.READ_LOGS)"
            }
        }
        line("device") { "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) Android ${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} ${Build.DISPLAY}" }
        line("display") {
            val c = context.resources.configuration
            "${FoldScreenWallpapers.screenOf(context)} (smallestWidthDp=${c.smallestScreenWidthDp}, ${c.screenWidthDp}x${c.screenHeightDp}dp, dpi=${context.resources.displayMetrics.densityDpi})"
        }
        // Origami: accent / colour style, and the system palette as this screen reads it
        line("accent color") { prefs2.accentColor.firstCached() }
        line("color style") { "${prefs2.colorStyle.firstCached()} (applies to Wallpaper/Custom accents only)" }
        line("system palette") { app.lawnchair.theme.color.SystemColorScheme.readOrNull(context) ?: "unavailable" }
        line("theme scheme") {
            val scheme = app.lawnchair.theme.ThemeProvider.INSTANCE.get(context).colorSchemeFor(context)
            scheme as? app.lawnchair.theme.color.SystemColorScheme ?: scheme.javaClass.simpleName
        }
        line("feed provider") { prefs.feedProvider.get().ifEmpty { "(blank)" } }
        line("feed enabled") { prefs2.enableFeed.firstCached() }
        // Origami: the Enhanced apps that replaced the built-in Glance and feed
        val eg = app.lawnchair.util.EnhancedAppPins.ENHANCED_GLANCE_PACKAGE
        val egClient = app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient.get(context)
        line("glance provider") { prefs2.smartspaceMode.firstCached() }
        line("enhanced glance installed") { packageVersion(context, eg) }
        line("enhanced glance trust") { app.lawnchair.util.EnhancedAppIdentity.describe(context, eg, app.lawnchair.util.EnhancedAppPins.ENHANCED_GLANCE, "FoldGlance") }
        line("enhanced glance status") { "${egClient.status.value} usable=${egClient.isUsableNow()} read permission=${egClient.hasPermission()} cached cards shown=${egClient.showingCachedCards}" }
        line("enhanced feed installed") { packageVersion(context, app.lawnchair.util.EnhancedAppPins.ENHANCED_FEED_PACKAGE) }
        line("foldable") { "${app.lawnchair.preferences.FoldDevice.isFoldable} (device type ${com.android.launcher3.InvariantDeviceProfile.deviceType}, act as not foldable ${app.lawnchair.preferences.FoldDevice.actNotFoldable})" }
        line("per-screen settings") { "${ScreenScope.isEnabled()} separate=${ScreenScope.isSeparate()} (using ${ScreenScope.effective()})" }
        line("glass enabled") { prefs.glassBlurEnabled.get() }
        line("glass style") { prefs.glassBlurStyle.get() }
        line("live wallpaper capture") { LiveWallpaperCapture.canCapture(context) }
        // Shizuku drops on wireless debugging: whether it is there now, and the dock's shell service
        line("shizuku") {
            "running=${LiveWallpaperCapture.isShizukuRunning()} permission=${LiveWallpaperCapture.hasPermission()} " +
                "capture service=${LiveWallpaperCapture.isConnected}; dock: ${app.lawnchair.dock.DockShell.state()}"
        }
        // The home guard after the last fold change (FoldHome "home guard" lines have the rest)
        line("home guard") { app.lawnchair.foldmotion.FoldMotion.lastGuardLine() }
        line("log file") { "${FoldLog.logFile(context).length() / 1024} KB + ${FoldLog.oldLogFile(context).length() / 1024} KB" }
    }
}
