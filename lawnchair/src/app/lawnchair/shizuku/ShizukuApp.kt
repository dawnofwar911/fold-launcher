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

package app.lawnchair.shizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log

/** Opens the Shizuku app (to start it again, or grant Origami), else Shizuku's site. */
object ShizukuApp {

    /** Shizuku's own package; forks (Shizuku-Next and the like) are found by their label. */
    const val PACKAGE = "moe.shizuku.privileged.api"

    private const val SITE = "https://shizuku.rikka.app/"

    @JvmStatic
    fun open(context: Context) {
        val pm = context.packageManager
        val intent = pm.getLaunchIntentForPackage(PACKAGE) ?: findFork(pm)
        runCatching {
            context.startActivity(
                (intent ?: Intent(Intent.ACTION_VIEW, Uri.parse(SITE))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { Log.w("FoldGlass", "can't open Shizuku", it) }
    }

    private fun findFork(pm: PackageManager): Intent? = runCatching {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(main, 0)
            .firstOrNull { ri ->
                ri.activityInfo.packageName.contains("shizuku", ignoreCase = true) ||
                    ri.loadLabel(pm).toString().startsWith("Shizuku", ignoreCase = true)
            }
            ?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
    }.getOrNull()
}
