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

package app.lawnchair.util

import android.content.Context

/**
 * Origami's own look: the palette taken from the crane icon, and whether this install takes
 * Origami's defaults (palette, icon shape, font, fold-aware drawer, folded-paper page dots).
 *
 * Only fresh installs of the Origami build take the new defaults. An install that is updated in
 * place keeps every default it had before, so nobody's launcher changes look on an update; each
 * piece is still there to pick in Settings. The answer is worked out once, on the first launch of
 * a build that has this, and kept, so it never changes later (see [OrigamiLookRules]).
 */
object OrigamiLook {
    /** Deep indigo of the crane icon's background. */
    const val NAVY = 0xFF1C2A50.toInt()

    /** Warm paper of the crane. */
    const val PAPER = 0xFFECE4D6.toInt()

    /** A warmer, more saturated paper tone, used as the seed for the paper neutrals. */
    const val PAPER_SEED = 0xFFA9855A.toInt()

    /** Persimmon accent (a red paper crane). */
    const val PERSIMMON = 0xFFD2603A.toInt()

    private const val PREFS_FILE = "origami_look"
    private const val KEY_FRESH = "fresh_install_defaults"

    @Volatile
    private var cached: Boolean? = null

    /**
     * Whether this install takes Origami's look defaults. False for every install that existed
     * before this build (updated in place) and outside the Origami build.
     */
    @JvmStatic
    fun usesOrigamiDefaults(context: Context): Boolean {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val app = context.applicationContext ?: context
            val value = runCatching {
                val sp = app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
                if (sp.contains(KEY_FRESH)) {
                    sp.getBoolean(KEY_FRESH, false)
                } else {
                    val info = app.packageManager.getPackageInfo(app.packageName, 0)
                    val fresh = OrigamiLookRules.takesNewDefaults(
                        isOrigamiBuild = OrigamiBuild.isOrigami(app),
                        firstInstallTime = info.firstInstallTime,
                        lastUpdateTime = info.lastUpdateTime,
                    )
                    sp.edit().putBoolean(KEY_FRESH, fresh).apply()
                    fresh
                }
            }.getOrDefault(false)
            cached = value
            return value
        }
    }
}

/** Pure rules behind Origami's look, kept free of Android so they are unit tested. */
object OrigamiLookRules {

    /**
     * A fresh install (installed, never updated) of the Origami build takes the new defaults.
     * Android sets both times to the install time on a fresh install; an update in place moves
     * [lastUpdateTime] on, so an existing launcher keeps its old defaults.
     */
    @JvmStatic
    fun takesNewDefaults(isOrigamiBuild: Boolean, firstInstallTime: Long, lastUpdateTime: Long): Boolean =
        isOrigamiBuild && firstInstallTime > 0L && firstInstallTime == lastUpdateTime

    /**
     * Fold-aware drawer on the inner screen: the app grid splits into two panes either side of the
     * hinge. Returns the horizontal insets (left, right) for an icon in [column] of [columns], so
     * the two middle columns move apart by [gutterPx] in total and each pane stays evenly spaced.
     * Odd column counts (a column would sit on the hinge) and fewer than four columns are left as
     * they are. Left and right are for a left-to-right layout; mirror them for right-to-left.
     */
    @JvmStatic
    fun hingeGutterInsets(column: Int, columns: Int, gutterPx: Int): IntArray {
        if (columns < 4 || columns % 2 != 0 || gutterPx <= 0 || column !in 0 until columns) {
            return intArrayOf(0, 0)
        }
        val half = columns / 2
        // Column k of the left pane moves left by k * step: inset on its right of 2 * k * step.
        // The right pane mirrors it. The middle columns then move apart by 2 * (half - 1) * step.
        val step = gutterPx.toFloat() / (2 * (half - 1))
        return if (column < half) {
            intArrayOf(0, Math.round(2 * column * step))
        } else {
            val fromRight = columns - 1 - column
            intArrayOf(Math.round(2 * fromRight * step), 0)
        }
    }
}
