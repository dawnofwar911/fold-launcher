/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.smartspace.glance

import android.content.Context
import android.util.Log
import androidx.annotation.WorkerThread
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.preferences2.PreferenceManager2
import kotlinx.coroutines.runBlocking

/**
 * Origami (1 Jan 2027): writes each screen's Glance height ([GlanceHeightSplit]) whichever screen
 * is in use, for Undo, a size home couldn't take, Restore home from before the Glance resize and
 * the Glance size page. Reading a screen's height is [GlancePlacement.storedRowsOn].
 */
object GlanceHeights {

    private const val TAG = "GlancePlacement"

    /**
     * Whether the two screens keep a height each now ("Same settings on both screens" off, on a
     * device that folds: [ScreenScope.isSeparate], not the stored switch).
     */
    @JvmStatic
    fun separate(): Boolean = ScreenScope.isSeparate() && ScreenScope.isPerScreen(GlanceHeightSplit.KEY)

    /**
     * Stores [cover] on the cover and [inner] on the inner screen (null leaves that screen as it
     * is; with one value for both screens the cover's wins, else the inner's), then reloads home
     * so each layout is laid out for it. Blocking: call off the main thread.
     */
    @WorkerThread
    @JvmStatic
    fun writeBlocking(context: Context, cover: Int?, inner: Int?, why: String) {
        runBlocking { write(context, cover, inner, why) }
    }

    /** [writeBlocking] from a coroutine. */
    suspend fun write(context: Context, cover: Int?, inner: Int?, why: String) {
        val app = context.applicationContext
        val prefs2 = PreferenceManager2.getInstance(app)
        val separate = separate()
        val writes = LinkedHashMap<String, Int>()
        if (separate) {
            cover?.let { writes[GlanceHeightSplit.storedKey(innerScreen = false, separateSettings = true)] = it }
            inner?.let { writes[GlanceHeightSplit.storedKey(innerScreen = true, separateSettings = true)] = it }
        } else {
            (cover ?: inner)?.let { writes[GlanceHeightSplit.KEY] = it }
        }
        if (writes.isEmpty()) return
        writes.forEach { (key, value) -> prefs2.writeRawValue(key, value) }
        Log.i(TAG, "Glance height ($why): ${if (separate) "per screen" else "both screens"} $writes")
        prefs2.reloadWorkspace()
    }
}
