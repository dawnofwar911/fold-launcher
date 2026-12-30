package app.lawnchair.theme

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import dev.dawnofwar911.core.protocol.LauncherColors

/**
 * Origami: the read-only "Use launcher's colours" provider (origami-core [LauncherColors]).
 * Exported with no permission: it holds the theme colours only, no personal data.
 * Only `call(content://<authority>, "getScheme")` is answered; query/insert/update/delete are not
 * supported. The authority is `${applicationId}.colors`, which for Origami is
 * [LauncherColors.AUTHORITY].
 */
class LauncherColorsProvider : ContentProvider() {

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != LauncherColors.METHOD_GET_SCHEME) return null
        val ctx = context ?: return null
        return try {
            ThemeProvider.INSTANCE.get(ctx).launcherColors.currentBundle()
        } catch (e: Exception) {
            Log.w("FoldTheme", "getScheme failed", e)
            null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
