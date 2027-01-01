package app.lawnchair.backup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Origami: an automatic backup of the current layout and settings, taken before anything replaces
 * them (restoring a backup, importing a layout), so it can be undone from Backup & restore.
 *
 * The newest [RestoreLogic.SAFETY_KEEP] are kept in the app's own storage
 * (files/safety_backups/Origami_Safety_<time>.origamibackup) and are ordinary backups: "Undo
 * last restore" opens the newest in the normal restore screen. The widget ids they refer to are
 * kept alive for a while (see [isReserved]): otherwise the restored layout's clean-up deletes the
 * previous widgets from the launcher's host, and undoing would give them back unconfigured.
 */
object SafetyBackups {

    private const val TAG = "OrigamiSafetyBackup"
    private const val DIR = "safety_backups"
    private const val PREFS = "origami_safety_backups"
    private const val KEY_RESERVED = "reserved_widget_ids"
    private const val KEY_REASON_PREFIX = "reason_"

    const val REASON_RESTORE = "restore"
    const val REASON_IMPORT = "import"
    const val REASON_SEPARATE = "separate layouts" // Origami: separate-layouts plan, M3
    const val REASON_INNER_COPY = "inner copy" // Origami: Home screen › Copy cover home to inner screen
    const val REASON_INNER_FRESH = "inner fresh" // Origami: Home screen › Start inner screen fresh

    fun dir(context: Context) = File(context.filesDir, DIR)

    /** The safety backups, newest first. */
    fun list(context: Context): List<File> =
        dir(context).listFiles { f -> f.name.startsWith(RestoreLogic.SAFETY_PREFIX) && f.name.endsWith(RestoreLogic.SAFETY_SUFFIX) }
            .orEmpty().sortedByDescending { it.name }

    fun latest(context: Context): File? = list(context).firstOrNull()

    /** What the safety backup [file] was taken before ([REASON_RESTORE] or [REASON_IMPORT]). */
    fun reasonOf(context: Context, file: File): String? =
        prefs(context).getString(KEY_REASON_PREFIX + file.name, null)

    /** When [file] was taken, from its name. */
    fun takenAt(file: File): Date? = runCatching {
        SimpleDateFormat(STAMP, Locale.US).parse(
            file.name.removePrefix(RestoreLogic.SAFETY_PREFIX).removeSuffix(RestoreLogic.SAFETY_SUFFIX),
        )
    }.getOrNull()

    /**
     * Takes a safety backup of the current layout and settings (and the wallpaper when
     * [includeWallpaper]). Returns it, or null when it couldn't be made; callers go ahead then
     * (a failed safety net mustn't block the user's own restore), and the failure is logged.
     */
    suspend fun take(context: Context, reason: String, includeWallpaper: Boolean = false): File? {
        val app = context.applicationContext
        return try {
            val folder = dir(app).apply { mkdirs() }
            val file = File(folder, RestoreLogic.SAFETY_PREFIX + SimpleDateFormat(STAMP, Locale.US).format(Date()) + RestoreLogic.SAFETY_SUFFIX)
            val contents = LawnchairBackup.INCLUDE_LAYOUT_AND_SETTINGS or
                (if (includeWallpaper) LawnchairBackup.INCLUDE_WALLPAPER else 0)
            // Read what the launcher has written so far, on the model thread
            val widgetIds = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) { currentWidgetIds(app) }
            LawnchairBackup.create(app, contents, placeholderPreview(), Uri.fromFile(file))
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                // Ids an earlier safety backup still holds stay held too (undoing an undo)
                val held = RestoreLogic.decodeReserved(prefs(app).getString(KEY_RESERVED, null), now)
                prefs(app).edit()
                    .putString(KEY_RESERVED, RestoreLogic.encodeReserved(widgetIds + held, now))
                    .putString(KEY_REASON_PREFIX + file.name, reason)
                    .apply()
                prune(app)
            }
            Log.i(TAG, "Safety backup before $reason: ${file.name} (${file.length() / 1024} KB, widgets $widgetIds)")
            file
        } catch (t: Throwable) {
            Log.e(TAG, "Couldn't take a safety backup before $reason", t)
            null
        }
    }

    /**
     * Whether the launcher should keep the widget id [appWidgetId] even though its layout doesn't
     * use it: the newest safety backup does, for [RestoreLogic.RESERVE_MS] after it was taken.
     */
    @JvmStatic
    fun isReserved(context: Context, appWidgetId: Int): Boolean = runCatching {
        RestoreLogic.decodeReserved(prefs(context).getString(KEY_RESERVED, null), System.currentTimeMillis())
            .contains(appWidgetId)
    }.getOrDefault(false)

    private fun currentWidgetIds(context: Context): List<Int> = runCatching {
        val ids = ArrayList<Int>()
        LauncherAppState.getInstance(context).model.modelDbController.query(
            arrayOf(Favorites.APPWIDGET_ID),
            "${Favorites.ITEM_TYPE} = ${Favorites.ITEM_TYPE_APPWIDGET}",
            null,
            null,
        ).use { c -> while (c.moveToNext()) ids += c.getInt(0) }
        // Origami: the inner screen's own widgets too (separate layouts), so a restore or Undo
        // that replaces the inner layout can give them back set up
        runCatching {
            val db = LauncherAppState.getInstance(context).model.modelDbController.db
            ids += app.lawnchair.layouts.SeparateLayouts.widgetIdsIn(db, app.lawnchair.layouts.HomeLayouts.INNER_TABLE)
        }
        ids.filter { it > 0 }.distinct()
    }.getOrElse {
        Log.w(TAG, "Couldn't read the current widget ids", it)
        emptyList()
    }

    private fun prune(context: Context) {
        val folder = dir(context)
        val names = folder.list().orEmpty().toList()
        val edit = prefs(context).edit()
        RestoreLogic.safetyBackupsToDelete(names).forEach {
            File(folder, it).delete()
            edit.remove(KEY_REASON_PREFIX + it)
        }
        edit.apply()
    }

    // The restore screen shows a backup's screenshot; a safety backup has a plain card instead
    private fun placeholderPreview(): Bitmap =
        Bitmap.createBitmap(108, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(0x11, 0x18, 0x2B)) }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val STAMP = "yyyyMMdd-HHmmss"
}
