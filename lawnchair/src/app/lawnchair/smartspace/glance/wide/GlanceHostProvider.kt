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

package app.lawnchair.smartspace.glance.wide

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import com.patrykmichalik.opto.core.firstBlocking
import dev.dawnofwar911.core.protocol.GlanceHost

/**
 * Origami: glance-wide v1 "hosted by Origami" (origami-core GlanceHost). Exported, read-only, no
 * permission: it says only whether Origami draws Enhanced Glance's cards, whether wide is allowed
 * and the size it draws them at, plus (glance-settings v1) Origami's Glance size / look settings
 * with the screen each applies to. Only ContentResolver.call(getHost / getHostSettings) is answered.
 */
class GlanceHostProvider : ContentProvider() {

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        // glance-settings v1: Origami's host settings alone (rows, width, placement, plate, screens)
        if (method == app.lawnchair.smartspace.glance.settings.GlanceSettingsContract.METHOD_GET_HOST_SETTINGS) {
            return runCatching { app.lawnchair.smartspace.glance.settings.GlanceHostSettings.bundle(ctx) }
                .onFailure { Log.w("FoldGlance", "settings: getHostSettings failed", it) }
                .getOrNull()
        }
        if (method != GlanceHost.METHOD_GET_HOST) return null
        return try {
            // A cold process (the app asked before home drew): read the state from the settings.
            if (GlanceHostSpace.snapshot.value.generation == 0L) {
                val prefs = PreferenceManager2.getInstance(ctx)
                val hosting = prefs.enableSmartspace.firstBlocking() &&
                    prefs.smartspaceMode.firstBlocking() == EnhancedGlanceAppSmartspace
                GlanceHostSpace.setHostState(ctx, hosting, prefs.glanceWideInner.firstBlocking())
            }
            GlanceHostSpace.hostBundle().apply {
                // glance-settings v1 (additive): the host-owned values EG shows read-only
                putInt(
                    app.lawnchair.smartspace.glance.settings.GlanceSettingsContract.KEY_SETTINGS_VERSION,
                    app.lawnchair.smartspace.glance.settings.GlanceSettingsContract.VERSION,
                )
                runCatching { app.lawnchair.smartspace.glance.settings.GlanceHostSettings.bundle(ctx) }
                    .getOrNull()
                    ?.let { putBundle(app.lawnchair.smartspace.glance.settings.GlanceSettingsContract.KEY_HOST_SETTINGS, it) }
            }
        } catch (e: Exception) {
            Log.w("FoldGlance", "wide: getHost failed", e)
            null
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
