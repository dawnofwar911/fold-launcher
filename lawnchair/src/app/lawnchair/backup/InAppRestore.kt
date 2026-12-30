package app.lawnchair.backup

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.UserHandle
import android.os.UserManager
import android.provider.BaseColumns
import android.util.Log
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.logging.FileLog
import com.android.launcher3.widget.LauncherWidgetHolder

/**
 * Origami: the parts of Launcher3's restore that assume a new phone, adjusted for a backup
 * restored from Origami's settings (see RestoreDbTask.performRestore(context, controller, true)).
 */
object InAppRestore {

    private const val TAG = "OrigamiRestore"

    /**
     * Widgets of the restored layout whose id is still bound to the launcher and still shows the
     * same widget keep that id (restored = 0, a normal widget), instead of the new id Launcher3
     * would give them: most widget apps keep their settings per id, so a new id is a new,
     * unconfigured widget. The rest keep Launcher3's restore flags and are bound again by the
     * loader, which asks for the bind permission or opens the widget's settings ("tap to set up")
     * where it needs to, as Import layout does.
     */
    @JvmStatic
    fun keepBoundWidgetIds(context: Context, db: SQLiteDatabase) {
        try {
            val rows = ArrayList<RestoreLogic.WidgetRow>()
            db.query(
                Favorites.TABLE_NAME,
                arrayOf(BaseColumns._ID, Favorites.APPWIDGET_ID, Favorites.APPWIDGET_PROVIDER, Favorites.PROFILE_ID),
                "${Favorites.ITEM_TYPE} = ?",
                arrayOf(Favorites.ITEM_TYPE_APPWIDGET.toString()),
                null,
                null,
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    rows += RestoreLogic.WidgetRow(c.getInt(0), c.getInt(1), c.getString(2), c.getLong(3))
                }
            }
            if (rows.isEmpty()) return
            val bound = boundWidgets(context)
            val keep = RestoreLogic.rowsKeepingTheirWidgetId(rows, bound)
            val values = ContentValues().apply { put(Favorites.RESTORED, 0) }
            keep.forEach { id ->
                db.update(Favorites.TABLE_NAME, values, "${BaseColumns._ID} = ?", arrayOf(id.toString()))
            }
            FileLog.d(
                TAG,
                "Restore: ${keep.size} of ${rows.size} widgets keep their id (and their settings); " +
                    "the launcher has ${bound.keys.sorted()}, the backup ${rows.map { it.appWidgetId }}",
            )
        } catch (e: Exception) {
            // Not fatal: the widgets are then bound again like after a restore to a new phone.
            FileLog.e(TAG, "Restore: couldn't check the widgets' ids", e)
        }
    }

    /** The launcher's widget ids and what each shows now. */
    private fun boundWidgets(context: Context): Map<Int, RestoreLogic.BoundWidget> {
        val ids = runCatching { AppWidgetHost(context, LauncherWidgetHolder.APPWIDGET_HOST_ID).appWidgetIds }
            .getOrNull() ?: return emptyMap()
        val manager = AppWidgetManager.getInstance(context)
        val users = context.getSystemService(UserManager::class.java)
        val out = HashMap<Int, RestoreLogic.BoundWidget>()
        for (id in ids) {
            val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull() ?: continue
            val provider = info.provider ?: continue
            val serial = runCatching { users.getSerialNumberForUser(info.profile) }.getOrDefault(-1L)
            out[id] = RestoreLogic.BoundWidget(provider.flattenToString(), serial)
        }
        return out
    }

    /** A profile of this user that is still on the phone with the serial number [serial], or null. */
    @JvmStatic
    fun localProfileForSerial(context: Context, serial: Long): UserHandle? = try {
        val users = context.getSystemService(UserManager::class.java)
        val profiles = users.userProfiles
        val serials = profiles.associateBy { users.getSerialNumberForUser(it) }
        RestoreLogic.localProfileFor(serial, serials.keys)?.let { serials[it] }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't look up profile $serial", e)
        null
    }
}
