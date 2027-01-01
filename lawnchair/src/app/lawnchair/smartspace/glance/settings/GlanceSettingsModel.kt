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

package app.lawnchair.smartspace.glance.settings

import app.lawnchair.smartspace.glance.settings.GlanceSettingsContract as C
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Origami: glance-settings v1, the pure rules (no Android types, unit tested in fold/tests,
 * GlanceSettingsTest). Bundles are read as the plain tree GlanceWideBundles makes.
 *
 * - [parse]: Enhanced Glance's settings schema (what Origami draws on its At a Glance page).
 * - [HOST_SETTINGS]: who owns each Glance setting and the screen it applies to (the tags).
 * - [fit]: whether a layout option fits the Glance's size now, and the smallest bigger size
 *   that would ("Make Glance bigger"), never applied without the user's tap.
 */
object GlanceSettingsModel {

    // ---- schema ----

    data class Requires(val minWidthDp: Float?, val minHeightDp: Float?, val surface: String) {
        val any: Boolean get() = minWidthDp != null || minHeightDp != null
    }

    data class Option(
        val value: String,
        val title: String,
        val summary: String?,
        val requires: Requires?,
        /** The option drawn instead while [requires] isn't met (EG's own fallback, e.g. Dashboard -> tiles). */
        val fallback: String?,
    )

    data class Item(
        val key: String,
        val type: String,
        val title: String,
        val summary: String?,
        val enabled: Boolean,
        /** [C.SCREEN_BOTH] / [C.SCREEN_INNER] / [C.SCREEN_COVER]: the tag Origami shows. */
        val screen: String,
        val value: Any?,
        val options: List<Option>,
        val target: String?,
    ) {
        val selected: Option? get() = options.firstOrNull { it.value == value }
    }

    data class Section(val id: String, val title: String, val summary: String?, val items: List<Item>)

    data class Schema(val revision: Long, val sections: List<Section>) {
        fun item(key: String): Item? = sections.asSequence().flatMap { it.items.asSequence() }.firstOrNull { it.key == key }
    }

    const val MAX_SECTIONS = 6
    const val MAX_ITEMS = 12
    const val MAX_OPTIONS = 6
    const val MAX_TEXT = 80
    const val MAX_SUMMARY = 160

    private val KNOWN_TYPES = setOf(C.TYPE_CHOICE, C.TYPE_SWITCH, C.TYPE_LINK, C.TYPE_INFO)
    private val SCREENS = setOf(C.SCREEN_BOTH, C.SCREEN_INNER, C.SCREEN_COVER)

    /**
     * Enhanced Glance's getSettings (or setSetting) reply as a [Schema], or null when it isn't
     * glance-settings v1 (another contract, another major version, no sections). Unknown item
     * types, malformed items and unknown keys are skipped, texts are cut to the limits, a choice
     * without options or a switch without a boolean is dropped. Never throws.
     */
    fun parse(tree: Map<String, Any?>?): Schema? = runCatching {
        if (tree == null) return null
        if (num(tree[C.KEY_VERSION])?.toInt() != C.VERSION) return null
        val contract = tree[C.KEY_CONTRACT] as? String
        if (contract != null && contract != C.CONTRACT) return null
        val cv = num(tree[C.KEY_CONTRACT_VERSION])?.toInt()
        if (cv != null && cv != C.VERSION) return null
        val sections = list(tree[C.KEY_SECTIONS]).mapNotNull { sectionOf(it) }.take(MAX_SECTIONS)
        if (sections.isEmpty()) return null
        Schema(num(tree[C.KEY_REVISION])?.toLong() ?: 0L, sections)
    }.getOrNull()

    private fun sectionOf(raw: Any?): Section? {
        val m = raw as? Map<*, *> ?: return null
        val id = m[C.KEY_ID] as? String ?: return null
        val title = text(m[C.KEY_TITLE]) ?: return null
        val items = list(m[C.KEY_ITEMS]).mapNotNull { itemOf(it) }.take(MAX_ITEMS)
        if (items.isEmpty()) return null
        return Section(id, title, text(m[C.KEY_SUMMARY], MAX_SUMMARY), items)
    }

    private fun itemOf(raw: Any?): Item? {
        val m = raw as? Map<*, *> ?: return null
        val type = m[C.KEY_TYPE] as? String ?: return null
        if (type !in KNOWN_TYPES) return null
        val key = (m[C.KEY_KEY] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val title = text(m[C.KEY_TITLE]) ?: return null
        val screen = (m[C.KEY_SCREEN] as? String)?.takeIf { it in SCREENS } ?: C.SCREEN_BOTH
        val enabled = m[C.KEY_ENABLED] as? Boolean ?: true
        val summary = text(m[C.KEY_SUMMARY], MAX_SUMMARY)
        return when (type) {
            C.TYPE_CHOICE -> {
                val options = list(m[C.KEY_OPTIONS]).mapNotNull { optionOf(it) }.distinctBy { it.value }.take(MAX_OPTIONS)
                if (options.isEmpty()) return null
                val v = m[C.KEY_VALUE] as? String
                // A value that isn't one of the options reads as the first option
                val value = if (options.any { it.value == v }) v else options.first().value
                Item(key, type, title, summary, enabled, screen, value, options, null)
            }
            C.TYPE_SWITCH -> {
                val v = m[C.KEY_VALUE] as? Boolean ?: return null
                Item(key, type, title, summary, enabled, screen, v, emptyList(), null)
            }
            C.TYPE_LINK -> Item(key, type, title, summary, enabled, screen, null, emptyList(), (m[C.KEY_TARGET] as? String) ?: key)
            else -> Item(key, type, title, summary, enabled, screen, null, emptyList(), null)
        }
    }

    private fun optionOf(raw: Any?): Option? {
        val m = raw as? Map<*, *> ?: return null
        val value = m[C.KEY_VALUE] as? String ?: return null
        val title = text(m[C.KEY_TITLE]) ?: return null
        val req = (m[C.KEY_REQUIRES] as? Map<*, *>)?.let { r ->
            Requires(
                num(r[C.KEY_MIN_WIDTH_DP])?.toFloat()?.takeIf { it > 0f },
                num(r[C.KEY_MIN_HEIGHT_DP])?.toFloat()?.takeIf { it > 0f },
                (r[C.KEY_SURFACE] as? String)?.takeIf { it in SCREENS } ?: C.SCREEN_INNER,
            ).takeIf { it.any }
        }
        return Option(value, title, text(m[C.KEY_SUMMARY], MAX_SUMMARY), req, m[C.KEY_FALLBACK] as? String)
    }

    private fun num(v: Any?): Number? = v as? Number

    private fun list(v: Any?): List<Any?> = (v as? List<*>) ?: emptyList<Any?>()

    private fun text(v: Any?, max: Int = MAX_TEXT): String? {
        val s = (v as? CharSequence)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (s.length > max) s.take(max - 1) + "…" else s
    }

    /** [schema] with [key] set to [value] (shown at once while setSetting is in flight). */
    fun withValue(schema: Schema, key: String, value: Any): Schema = schema.copy(
        sections = schema.sections.map { s ->
            s.copy(items = s.items.map { if (it.key == key) it.copy(value = value) else it })
        },
    )

    // ---- who owns what ----

    enum class Owner { ORIGAMI, ENHANCED_GLANCE }

    /** One Glance setting: [key] as in getHost's hostSettings, the app that owns it, its screen tag. */
    data class HostSetting(val key: String, val pref: String, val owner: Owner, val screen: String)

    /**
     * Origami's host settings (WHERE and HOW BIG), with the screen each applies to. Height and the
     * plate apply on both screens, each screen its own value while Same settings on both screens
     * is off (GlanceHeightSplit, GlancePlateSplit; the host reports the screen in use); width and
     * wide layouts are used on the inner screen only.
     */
    val HOST_SETTINGS: List<HostSetting> = listOf(
        HostSetting(C.KEY_PLACEMENT, "glance_placement", Owner.ORIGAMI, C.SCREEN_BOTH),
        HostSetting(C.KEY_ROWS, "glance_height_rows", Owner.ORIGAMI, C.SCREEN_BOTH),
        HostSetting(C.KEY_WIDTH, "glance_width", Owner.ORIGAMI, C.SCREEN_INNER),
        HostSetting(C.KEY_PLATE, "pref_foldGlanceBoldPlate", Owner.ORIGAMI, C.SCREEN_BOTH),
        HostSetting(C.KEY_PLATE_FROSTED, "pref_foldGlanceBoldPlateFrosted", Owner.ORIGAMI, C.SCREEN_BOTH),
        HostSetting(C.KEY_WIDE_ALLOWED, "glance_wide_inner", Owner.ORIGAMI, C.SCREEN_INNER),
    )

    fun screenOf(hostKey: String): String = HOST_SETTINGS.firstOrNull { it.key == hostKey }?.screen ?: C.SCREEN_BOTH

    /** The current host values, as getHost's hostSettings tree. */
    fun hostSettingsTree(size: HostSize, plate: Boolean, plateFrosted: Boolean, wideAllowed: Boolean, isDefaultHome: Boolean): Map<String, Any?> =
        linkedMapOf(
            C.KEY_VERSION to C.VERSION,
            C.KEY_ROWS to size.rows,
            C.KEY_MAX_ROWS to MAX_ROWS,
            C.KEY_WIDTH to size.width,
            C.KEY_PLACEMENT to size.placement,
            C.KEY_PLATE to plate,
            C.KEY_PLATE_FROSTED to plateFrosted,
            C.KEY_WIDE_ALLOWED to wideAllowed,
            C.KEY_CAN_RESIZE to size.canResize,
            C.KEY_IS_HOME to isDefaultHome,
            C.KEY_SCREENS to HOST_SETTINGS.associate { it.key to it.screen },
        )

    // ---- fit ----

    const val MAX_ROWS = 3
    const val PLACEMENT_FREE = "free"

    /**
     * Height of one Glance row when the Glance hasn't been measured yet (Origami just started, or
     * the inner screen hasn't drawn since): an estimate only, so 250 dp (Dashboard) reads as 3 rows
     * as it measures on a Fold. A measured inner space always wins.
     */
    const val UNMEASURED_ROW_DP = 100f

    /** The Glance's size settings: [rows] 1-3 (both screens), [width] normal / full (inner), [placement]. */
    data class HostSize(val rows: Int, val width: String, val placement: String) {
        /** "Move anywhere" is sized with its widget handles, not these settings. */
        val canResize: Boolean get() = placement != PLACEMENT_FREE
    }

    /** The inner screen's Glance as last measured (glance-wide surface), or null. */
    data class Measured(val widthDp: Float, val heightDp: Float, val rows: Int, val cellHeightDp: Float, val width: String)

    sealed interface Fit {
        /** Fits the Glance as it is. */
        data object Fits : Fit

        /** Fits once the Glance is [to]; [from] is now. */
        data class NeedsBigger(val from: HostSize, val to: HostSize) : Fit {
            val rowsChange: Boolean get() = to.rows != from.rows
            val widthChange: Boolean get() = to.width != from.width
        }

        /** Origami's "Wide layouts on the inner screen" is off, so no wide layout is drawn at all. */
        data object WideOff : Fit

        /** Even the biggest Glance (3 rows, full width) is too small, or it's a "Move anywhere" widget. */
        data class CantFit(val why: String) : Fit
    }

    const val WHY_TOO_BIG = "too_big"
    const val WHY_FREE = "free_placement"

    /** Whether the inner-screen Glance at [size] is at least [minW] x [minH] dp ([m] when measured). */
    fun meets(size: HostSize, m: Measured?, minW: Float?, minH: Float?): Boolean =
        (minW == null || widthDp(size, m) >= minW - 0.5f) && (minH == null || heightDp(size, m) >= minH - 0.5f)

    /**
     * The inner Glance's width at [size]. Measured: as measured for the same width setting, else
     * double it (normal -> full spans both panels) or halve it. Unmeasured: a Fold's panel (~400 dp)
     * is under 600 and both panels are over it, which is all a wide layout asks.
     */
    fun widthDp(size: HostSize, m: Measured?): Float = when {
        m == null -> if (size.width == C.WIDTH_FULL) 820f else 400f
        m.width == size.width -> m.widthDp
        size.width == C.WIDTH_FULL -> m.widthDp * 2f
        else -> m.widthDp / 2f
    }

    /** The inner Glance's height at [size]: measured height + one cell per extra row (or the estimate). */
    fun heightDp(size: HostSize, m: Measured?): Float = when {
        m == null || m.rows <= 0 -> size.rows * UNMEASURED_ROW_DP
        else -> m.heightDp + (size.rows - m.rows) * m.cellHeightDp
    }

    /**
     * Whether [option] fits the Glance at [size] (and [wideAllowed]), else the smallest bigger size
     * that would: first more rows (1 -> 3), then full width, then both. Only ever grows; never
     * changes placement.
     */
    fun fit(option: Option, size: HostSize, m: Measured?, wideAllowed: Boolean): Fit {
        val req = option.requires ?: return Fit.Fits
        if (req.surface == C.SCREEN_INNER && !wideAllowed) return Fit.WideOff
        if (meets(size, m, req.minWidthDp, req.minHeightDp)) return Fit.Fits
        if (!size.canResize) return Fit.CantFit(WHY_FREE)
        val to = grow(size, m, req.minWidthDp, req.minHeightDp) ?: return Fit.CantFit(WHY_TOO_BIG)
        return Fit.NeedsBigger(size, to)
    }

    /** The smallest size from [size] up that meets [minW] x [minH], or null when 3 rows full width doesn't. */
    fun grow(size: HostSize, m: Measured?, minW: Float?, minH: Float?): HostSize? {
        val widths = if (size.width == C.WIDTH_FULL) listOf(C.WIDTH_FULL) else listOf(size.width, C.WIDTH_FULL)
        for (w in widths) {
            for (r in size.rows.coerceIn(1, MAX_ROWS)..MAX_ROWS) {
                val s = size.copy(rows = r, width = w)
                if (meets(s, m, minW, minH)) return s
            }
        }
        return null
    }

    /**
     * What a REQUEST_GLANCE_SIZE asks for, as a size Origami offers: from the min sizes (preferred)
     * or the caller's own rows / width. Null: nothing to do (already that big), or it can't fit
     * (offer nothing). Never smaller than now on either axis.
     */
    fun requested(size: HostSize, m: Measured?, minW: Float?, minH: Float?, rows: Int?, width: String?): HostSize? {
        if (!size.canResize) return null
        val target = if (minW != null || minH != null) {
            if (meets(size, m, minW, minH)) return null
            grow(size, m, minW, minH) ?: return null
        } else {
            val r = (rows ?: size.rows).coerceIn(1, MAX_ROWS).coerceAtLeast(size.rows)
            val w = if (width == C.WIDTH_FULL || size.width == C.WIDTH_FULL) C.WIDTH_FULL else size.width
            size.copy(rows = r, width = w)
        }
        return target.takeIf { it != size }
    }

    /**
     * The option drawn now for [item] (a choice): the chosen one when it fits, else its fallback
     * (when that fits), else null (EG draws today's card). Explains Dashboard drawn as Card + tiles.
     */
    fun shownNow(item: Item, size: HostSize, m: Measured?, wideAllowed: Boolean): Option? {
        val chosen = item.selected ?: return null
        if (fit(chosen, size, m, wideAllowed) == Fit.Fits) return chosen
        val fb = chosen.fallback?.let { v -> item.options.firstOrNull { it.value == v } } ?: return null
        return fb.takeIf { fit(it, size, m, wideAllowed) == Fit.Fits }
    }

    /** Rows needed for [minH] at width [width] (for texts such as "needs 3 rows"). */
    fun rowsFor(minH: Float, m: Measured?): Int = when {
        m == null || m.rows <= 0 || m.cellHeightDp <= 0f -> ceil(minH / UNMEASURED_ROW_DP).roundToInt().coerceIn(1, MAX_ROWS + 1)
        else -> {
            var r = 1
            while (r <= MAX_ROWS && m.heightDp + (r - m.rows) * m.cellHeightDp < minH - 0.5f) r++
            r
        }
    }
}
