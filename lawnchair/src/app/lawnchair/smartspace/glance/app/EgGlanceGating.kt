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

package app.lawnchair.smartspace.glance.app

/**
 * Origami: the pure rules for Origami's Enhanced Glance hosting settings (where the Glance sits
 * and how big it is: placement, height in rows, the 2-row plate, and the wide-Glance settings to
 * come). Enhanced Glance decides WHAT cards show; Origami decides WHERE and HOW BIG. Those
 * hosting settings only apply while Enhanced Glance is the Glance source ([isActive]); otherwise
 * they are hidden in Settings and the Glance is laid out as upstream Lawnchair 16 does
 * ([hostValue] with the UPSTREAM_* defaults). The user's own values stay stored and come back
 * as soon as Enhanced Glance is the source again.
 *
 * No Android types, so it is unit tested (fold/tests, EgGlanceGatingTest). The live state is
 * [EgGlanceState]; Settings reads it through `rememberEgGlanceActive()` and settings search
 * through `OrigamiRowCondition.EG_GLANCE` (bundle 5).
 */
object EgGlanceGating {

    /** Upstream Lawnchair's placement: fixed in row 0 of the first page (GlancePlacement.PINNED). */
    const val UPSTREAM_PLACEMENT = "pinned"

    /** Upstream Lawnchair's smartspace height: one grid row. */
    const val UPSTREAM_ROWS = 1

    /** Upstream Lawnchair has no plate behind the Glance. */
    const val UPSTREAM_BOLD_PLATE = false

    /**
     * Preference keys of the hosting settings that only apply while Enhanced Glance is the source
     * (hidden otherwise, upstream value used). New EG-only hosting settings add their key here
     * and read their value through [hostValue].
     */
    val EG_ONLY_KEYS: Set<String> = setOf(
        "glance_placement",
        "glance_height_rows",
        "pref_foldGlanceBoldPlate",
        // The plate's look (soft / frosted glass), on the plate's row
        "pref_foldGlanceBoldPlateFrosted",
        // glance-wide v1: "Full width when unfolded" (docs/contracts/glance-wide-v1.md)
        "glance_wide_inner",
        // The built-in Glance's width (Normal / Full across the inner screen)
        "glance_width",
    )

    /** The Settings anchors (OrigamiAnchor keys) of those rows. */
    val EG_ONLY_ANCHORS: Set<String> = setOf(
        "glance_placement",
        // glance-settings v1: the Glance size sheet: height, width, plate, frosted glass
        "glance_size",
        // Settings redesign stage E: Width on Size and position (wide layouts follow it)
        "glance_width",
    )

    /**
     * Whether Enhanced Glance is the Glance source: it is the chosen provider and it is usable
     * (installed, signed by a pinned key, API v1+). Deliberately not "supplying cards right now":
     * a slow or silent app draws the built-in cards in the Enhanced Glance slot, which keeps its
     * hosting (no layout jump while the app starts or reconnects).
     */
    fun isActive(storedMode: String, appUsable: Boolean): Boolean =
        storedMode == GlanceSourceMigration.MODE_ENHANCED_GLANCE && appUsable

    /** The value an EG-only hosting setting has: the user's while [egActive], upstream's otherwise. */
    fun <T> hostValue(egActive: Boolean, userValue: T, upstreamDefault: T): T =
        if (egActive) userValue else upstreamDefault

    /** The placement in effect (GlancePlacement key) for the stored one. */
    fun placement(egActive: Boolean, storedPlacement: String): String =
        hostValue(egActive, storedPlacement, UPSTREAM_PLACEMENT)

    /** The Glance height (1-3 rows) in effect for the stored one. */
    fun rows(egActive: Boolean, storedRows: Int): Int =
        hostValue(egActive, storedRows.coerceIn(1, MAX_ROWS), UPSTREAM_ROWS)

    /** The tallest Glance: 3 rows (room for Enhanced Glance's Dashboard on the inner screen). */
    const val MAX_ROWS = 3

    /** Whether the 2-row plate is drawn / offered: only with Enhanced Glance at 2 rows. */
    fun boldPlate(egActive: Boolean, storedRows: Int, storedPlate: Boolean): Boolean =
        rows(egActive, storedRows) >= 2 && hostValue(egActive, storedPlate, UPSTREAM_BOLD_PLATE)

    /**
     * Whether a drop from active to inactive must be confirmed after a short wait before it is
     * applied: while Enhanced Glance is still the chosen provider the app may only be mid-update
     * (removed then added again), and applying it would move the home layout twice. Switching to
     * another provider, and becoming active, apply at once.
     */
    fun needsSettle(wasActive: Boolean, nowActive: Boolean, storedMode: String): Boolean =
        wasActive && !nowActive && storedMode == GlanceSourceMigration.MODE_ENHANCED_GLANCE
}
