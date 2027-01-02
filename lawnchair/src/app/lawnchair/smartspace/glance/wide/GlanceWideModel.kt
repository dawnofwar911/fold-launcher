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

import dev.dawnofwar911.core.protocol.GlanceWide as W

/**
 * Origami: glance-wide v1 (docs/contracts/glance-wide-v1.md), the pure part. Enhanced Glance
 * decides WHAT (layout, tiles, panels); Origami decides WHERE and HOW BIG and only draws what it is
 * given for the space it reported. Everything here is plain Kotlin over a "tree" (a Bundle turned
 * into Map / List / values by GlanceWideBundles, or a JSON fixture in the unit tests), so the
 * parsing and every layout decision are JVM-tested (GlanceWideTest).
 *
 * Parsing is lenient: unknown keys are ignored, a wrong type reads as absent, numbers of any
 * numeric type are accepted, lists and text over the contract's limits are cut (never rejected).
 */
object GlanceWideModel {

    enum class Kind { NONE, CARD, TILES, DASHBOARD }

    /** The most a detail panel shows. */
    data class Room(val rows: Int, val stats: Int, val hours: Int, val chips: Int, val bars: Int, val chartStats: Int)

    /** As Enhanced Glance's GlanceWide.ROOM_FULL / ROOM_COMPACT: A and C full, B compact. */
    val ROOM_FULL = Room(rows = 5, stats = 4, hours = 7, chips = 3, bars = 48, chartStats = 2)
    val ROOM_COMPACT = Room(rows = 4, stats = 3, hours = 4, chips = 2, bars = 24, chartStats = 0)

    /** Two-line rows take twice the height: at most this many when any row has a second line. */
    const val ROWS_WITH_SUB = 3

    const val DEFAULT_TILES_SHARE = 0.6f
    const val DEFAULT_DASHBOARD_SHARE = 0.625f

    data class Layout(
        val surface: String,
        val layout: String,
        val forWidthDp: Float,
        val forHeightDp: Float,
        val tileCount: Int?,
        val tileMode: String,
        val heroShare: Float?,
        val room: Room?,
    )

    /** The feed-level wide Bundle. */
    data class Feed(val version: Int, val spaceGeneration: Long, val layouts: List<Layout>) {
        fun layoutFor(surface: String): Layout? = layouts.firstOrNull { it.surface == surface }
    }

    /** A target's wide Bundle. */
    data class CardWide(
        val detail: Detail?,
        val pinned: Boolean,
        val tileTitle: CharSequence?,
        val tileSubtitle: CharSequence?,
        val tileIds: List<String>,
        val panel: String?,
    )

    sealed class Detail {
        abstract val caption: CharSequence?

        data class Rows(val rows: List<Row>, override val caption: CharSequence? = null) : Detail()
        data class Stats(
            val stats: List<Stat>,
            override val caption: CharSequence? = null,
            val chips: List<CharSequence> = emptyList(),
            val boxed: Boolean = false,
        ) : Detail()

        data class Hourly(val hours: List<Hour>, override val caption: CharSequence? = null) : Detail()
        data class Steps(val steps: List<CharSequence>, val current: Int, override val caption: CharSequence? = null) : Detail()
        data class Note(val title: CharSequence?, val body: CharSequence?, val chips: List<CharSequence> = emptyList()) : Detail() {
            override val caption: CharSequence? get() = null
        }

        data class Chart(val chart: ChartData, override val caption: CharSequence? = null, val stats: List<Stat> = emptyList()) : Detail()

        /**
         * Origami only, never on the wire (2 Jan 2027): a player card's art (its bold visuals),
         * title, artist and buttons, drawn in the panel area of the wide Glance when the app sent
         * no panel for it ([GlanceWideSpace.nowPlayingPanel]). The card then leaves them out.
         */
        data class NowPlaying(
            val art: Any?,
            val title: CharSequence?,
            val artist: CharSequence?,
            val buttons: List<app.lawnchair.smartspace.glance.GlanceButton>,
        ) : Detail() {
            override val caption: CharSequence? get() = null
        }
    }

    data class Row(
        val title: CharSequence,
        val sub: CharSequence? = null,
        val lead: CharSequence? = null,
        val trailing: CharSequence? = null,
        val stripe: Int? = null,
        val accent: Boolean = false,
        val trailingAccent: Boolean = false,
        val endsAt: Long? = null,
        val fraction: Float? = null,
        val check: Boolean = false,
    )

    data class Stat(val value: CharSequence, val label: CharSequence? = null, val sub: CharSequence? = null, val accent: Boolean = false)

    /** [icon] is an android.graphics.drawable.Icon on the device (opaque here). */
    data class Hour(
        val label: CharSequence,
        val temp: CharSequence,
        val icon: Any? = null,
        val iconName: String? = null,
        val extra: CharSequence? = null,
        val now: Boolean = false,
    )

    enum class ChartKind(val wire: String) {
        LEVEL_BARS(W.CHART_LEVEL_BARS),
        BARS(W.CHART_BARS),
        SCALE(W.CHART_SCALE),
        ARC(W.CHART_ARC),
        RING(W.CHART_RING),
        ;

        companion object {
            fun of(value: String?): ChartKind? = entries.firstOrNull { it.wire == value }
        }
    }

    data class ChartData(
        val kind: ChartKind,
        val values: List<Float>,
        val labels: Map<Int, String> = emptyMap(),
        val highlight: IntRange? = null,
        val marker: Int? = null,
        val low: Float? = null,
        val high: Float? = null,
        val min: Float = 0f,
        val max: Float? = null,
    )

    /** One surface of the host space (what Origami reports in setHostSpace). */
    data class Space(
        val surface: String,
        val active: Boolean,
        val widthDp: Float,
        val heightDp: Float,
        val rows: Int,
        val columns: Int,
        val cellWidthDp: Float,
        val cellHeightDp: Float,
        val densityDpi: Int,
        val fontScale: Float,
        val posture: String,
        val displayId: Int,
    ) {
        /** Same space for the contract: sizes compared to the whole dp, so sub-pixel jitter is no change. */
        fun sameAs(o: Space): Boolean = surface == o.surface && active == o.active &&
            Math.round(widthDp) == Math.round(o.widthDp) && Math.round(heightDp) == Math.round(o.heightDp) &&
            rows == o.rows && columns == o.columns && densityDpi == o.densityDpi &&
            Math.round(fontScale * 100) == Math.round(o.fontScale * 100) && posture == o.posture
    }

    data class Decision(
        val kind: Kind,
        val reason: String,
        val layout: Layout? = null,
        val tileCount: Int = 0,
        val tileMode: String = W.TILES_NEXT,
        val heroShare: Float = 1f,
        val room: Room = ROOM_FULL,
        val sizeMismatch: Boolean = false,
    )

    // -----------------------------------------------------------------------------------------
    // Decisions

    /**
     * What the Glance on [space] is drawn as. [settingOn] is Origami's "Wide when unfolded" switch
     * (follow Enhanced Glance), [providerVersion] the app's launcher API version, [feed] the
     * feed-level wide payload. Anything missing or unknown: [Kind.NONE], today's card.
     */
    fun decide(settingOn: Boolean, providerVersion: Int, feed: Feed?, space: Space?): Decision {
        if (!settingOn) return Decision(Kind.NONE, "off in Origami")
        if (providerVersion < 2) return Decision(Kind.NONE, "app speaks v$providerVersion")
        if (space == null) return Decision(Kind.NONE, "no space yet")
        if (space.surface == W.SURFACE_COVER) return Decision(Kind.NONE, "cover screen")
        if (space.widthDp < W.MIN_WIDTH_DP) {
            return Decision(
                Kind.NONE,
                "narrow: ${Math.round(space.widthDp)} dp, wide needs the Glance at least ${Math.round(W.MIN_WIDTH_DP)} dp wide " +
                    "(Glance width: Full width, or stretch the widget)",
            )
        }
        if (feed == null) return Decision(Kind.NONE, "no wide payload")
        val layout = feed.layoutFor(space.surface) ?: return Decision(Kind.NONE, "no layout for ${space.surface}")
        val mismatch = mismatch(layout.forWidthDp, space.widthDp) || mismatch(layout.forHeightDp, space.heightDp)
        val wanted = when (layout.layout) {
            W.LAYOUT_CARD -> Kind.CARD
            W.LAYOUT_TILES -> Kind.TILES
            W.LAYOUT_DASHBOARD -> Kind.DASHBOARD
            // A layout newer than this contract: the nearest Origami knows
            else -> if ((layout.tileCount ?: 0) > 0) Kind.TILES else Kind.CARD
        }
        val shortDashboard = wanted == Kind.DASHBOARD && space.heightDp < W.DASHBOARD_MIN_HEIGHT_DP
        val kind = if (shortDashboard) Kind.TILES else wanted
        val tiles = when (kind) {
            Kind.TILES -> (layout.tileCount ?: 3).coerceIn(1, 3)
            Kind.DASHBOARD -> (layout.tileCount ?: 4).coerceIn(1, W.MAX_TILES)
            else -> 0
        }
        val share = when (kind) {
            Kind.TILES -> (layout.heroShare?.takeIf { !shortDashboard } ?: DEFAULT_TILES_SHARE).coerceIn(0.4f, 0.8f)
            Kind.DASHBOARD -> (layout.heroShare ?: DEFAULT_DASHBOARD_SHARE).coerceIn(0.4f, 0.8f)
            else -> 1f
        }
        val room = when {
            shortDashboard -> ROOM_COMPACT
            layout.room != null -> layout.room
            kind == Kind.TILES -> ROOM_COMPACT
            else -> ROOM_FULL
        }
        val reason = when {
            shortDashboard -> "dashboard needs ${W.DASHBOARD_MIN_HEIGHT_DP.toInt()} dp, drawn as tiles"
            mismatch -> "size mismatch (built for ${Math.round(layout.forWidthDp)}x${Math.round(layout.forHeightDp)} dp)"
            else -> "app layout ${layout.layout}"
        }
        return Decision(kind, reason, layout, tiles, layout.tileMode, share, room, mismatch)
    }

    private fun mismatch(built: Float, now: Float): Boolean =
        built > 0f && now > 0f && Math.abs(built - now) / now > W.SIZE_TOLERANCE

    /**
     * Which cards fill the tiles, as indices into [ids] (front card first, the app's order), for the
     * card at [front]. [override] (the front card's tileIds) wins, filtered to cards that exist,
     * then [mode]: next = the cards after the front one, wrapping; pinned = the pinned cards in
     * order, then the next. The front card is never a tile and no card shows twice.
     */
    fun tiles(ids: List<String>, pinned: List<Boolean>, override: List<String>, front: Int, count: Int, mode: String): List<Int> {
        val n = ids.size
        if (n <= 1 || count <= 0) return emptyList()
        val f = front.coerceIn(0, n - 1)
        val next = (1 until n).map { (f + it) % n }
        val ordered = if (mode == W.TILES_PINNED && pinned.any { it }) {
            next.filter { pinned.getOrElse(it) { false } }.sorted() + next.filter { !pinned.getOrElse(it) { false } }
        } else {
            next
        }
        val result = mutableListOf<Int>()
        for (id in override) {
            val i = ids.indexOf(id)
            if (i >= 0 && i != f && i !in result) result += i
            if (result.size >= count) return result
        }
        for (i in ordered) {
            if (i !in result) result += i
            if (result.size >= count) break
        }
        return result
    }

    /** [detail] cut down to what [room] holds; null when nothing is left to show. */
    fun capped(detail: Detail?, room: Room): Detail? = when (detail) {
        null -> null
        is Detail.Rows -> {
            val max = if (detail.rows.any { !it.sub.isNullOrEmpty() }) minOf(room.rows, ROWS_WITH_SUB) else room.rows
            detail.copy(rows = detail.rows.take(max)).takeIf { it.rows.isNotEmpty() }
        }
        is Detail.Stats -> detail.copy(stats = detail.stats.take(room.stats), chips = detail.chips.take(room.chips))
            .takeIf { it.stats.isNotEmpty() }
        is Detail.Hourly -> detail.copy(hours = detail.hours.take(room.hours)).takeIf { it.hours.size >= 2 }
        is Detail.Steps -> detail.takeIf { it.steps.size >= 2 }
        is Detail.Note -> detail.copy(chips = detail.chips.take(room.chips))
            .takeIf { !it.title.isNullOrBlank() || !it.body.isNullOrBlank() }
        is Detail.Chart -> when (detail.chart.kind) {
            ChartKind.RING -> detail.copy(stats = detail.stats.take((room.stats - 1).coerceAtLeast(0))).takeIf { it.chart.values.isNotEmpty() }
            ChartKind.SCALE, ChartKind.ARC -> detail.copy(stats = detail.stats.take(room.chartStats)).takeIf { it.chart.values.isNotEmpty() }
            else -> detail.copy(chart = cappedChart(detail.chart, room.bars), stats = detail.stats.take(room.chartStats))
                .takeIf { it.chart.values.size >= 2 }
        }
        is Detail.NowPlaying -> detail
    }

    /** A bar chart cut to [bars] bars, its labels, highlight and marker kept inside. */
    fun cappedChart(chart: ChartData, bars: Int): ChartData {
        if (chart.values.size <= bars) return chart
        val n = bars.coerceAtLeast(0)
        val highlight = chart.highlight?.let { r -> if (r.first >= n) null else r.first..minOf(r.last, n - 1) }
        return chart.copy(
            values = chart.values.take(n),
            labels = chart.labels.filterKeys { it < n },
            highlight = highlight,
            marker = chart.marker?.takeIf { it < n },
        )
    }

    /** A bar's height as a share of the chart (0..1), at least [minShare] so a zero still shows. */
    fun barShare(value: Float, chart: ChartData, minShare: Float = 0.03f): Float {
        val top = chart.max ?: run {
            val highest = chart.values.maxOrNull() ?: 0f
            if (highest > chart.min) chart.min + (highest - chart.min) * 1.05f else chart.min + 1f
        }
        if (top <= chart.min) return minShare
        return ((value - chart.min) / (top - chart.min)).coerceIn(0f, 1f).coerceAtLeast(minShare)
    }

    /** How a bar is coloured: level bars by the low / high bands, plain bars when above zero. */
    enum class Tone { GOOD, MID, BAD, BELOW_ZERO, ON, DIM }

    fun barTone(chart: ChartData, value: Float): Tone = when (chart.kind) {
        ChartKind.LEVEL_BARS -> when {
            value < 0f -> Tone.BELOW_ZERO
            chart.low != null && value <= chart.low -> Tone.GOOD
            chart.high != null && value >= chart.high -> Tone.BAD
            else -> Tone.MID
        }
        else -> if (value > 0.01f) Tone.ON else Tone.DIM
    }

    // -----------------------------------------------------------------------------------------
    // Geometry (px): where the card, its panel and the tiles go inside the Glance.

    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }

    data class Geometry(val card: Box, val detail: Box?, val tiles: List<Box>)

    /** Share of the hero the card's own text takes when it has a panel beside it. */
    fun cardShare(kind: Kind): Float = when (kind) {
        Kind.TILES -> 0.55f
        else -> 0.5f
    }

    fun geometry(kind: Kind, width: Int, height: Int, gap: Int, heroShare: Float, tileCount: Int, hasDetail: Boolean): Geometry {
        val w = width.coerceAtLeast(0)
        val h = height.coerceAtLeast(0)
        val n = tileCount.coerceAtLeast(0)
        val hero: Box
        val tiles = mutableListOf<Box>()
        when {
            kind == Kind.TILES && n > 0 -> {
                val heroW = ((w - gap) * heroShare).toInt()
                hero = Box(0, 0, heroW, h)
                val x = heroW + gap
                val each = (h - gap * (n - 1)) / n
                for (i in 0 until n) {
                    val top = i * (each + gap)
                    tiles += Box(x, top, w, if (i == n - 1) h else top + each)
                }
            }
            kind == Kind.DASHBOARD && n > 0 -> {
                val heroH = ((h - gap) * heroShare).toInt()
                hero = Box(0, 0, w, heroH)
                val y = heroH + gap
                val each = (w - gap * (n - 1)) / n
                for (i in 0 until n) {
                    val left = i * (each + gap)
                    tiles += Box(left, y, if (i == n - 1) w else left + each, h)
                }
            }
            else -> hero = Box(0, 0, w, h)
        }
        if (kind == Kind.NONE || !hasDetail) return Geometry(hero, null, tiles)
        val cardW = (hero.width * cardShare(kind)).toInt()
        return Geometry(
            card = Box(hero.left, hero.top, hero.left + cardW, hero.bottom),
            detail = Box(hero.left + cardW + gap, hero.top, hero.right, hero.bottom),
            tiles = tiles,
        )
    }

    // -----------------------------------------------------------------------------------------
    // Parsing (tree: Map<String, Any?> / List<*> / values)

    fun parseFeed(tree: Any?): Feed? {
        val m = tree.map() ?: return null
        val layouts = m.list(W.KEY_LAYOUTS).mapNotNull { parseLayout(it) }.take(W.MAX_SURFACES)
        return Feed(
            version = m.int(W.KEY_VERSION) ?: 0,
            spaceGeneration = m.long(W.KEY_SPACE_GENERATION) ?: -1L,
            layouts = layouts,
        )
    }

    private fun parseLayout(tree: Any?): Layout? {
        val m = tree.map() ?: return null
        val surface = m.str(W.KEY_SURFACE) ?: return null
        val layout = m.str(W.KEY_LAYOUT) ?: return null
        return Layout(
            surface = surface,
            layout = layout,
            forWidthDp = m.float(W.KEY_FOR_WIDTH_DP) ?: 0f,
            forHeightDp = m.float(W.KEY_FOR_HEIGHT_DP) ?: 0f,
            tileCount = m.int(W.KEY_TILE_COUNT)?.coerceIn(0, W.MAX_TILES),
            tileMode = m.str(W.KEY_TILE_MODE)?.takeIf { it == W.TILES_PINNED } ?: W.TILES_NEXT,
            heroShare = m.float(W.KEY_HERO_SHARE)?.takeIf { it > 0f && it < 1f },
            room = m.map(W.KEY_ROOM)?.let(::parseRoom),
        )
    }

    private fun parseRoom(m: Map<String, Any?>): Room {
        fun v(key: String, def: Int, max: Int) = (m.int(key) ?: def).coerceIn(0, max)
        return Room(
            rows = v(W.ROOM_ROWS, ROOM_FULL.rows, W.MAX_ROWS),
            stats = v(W.ROOM_STATS, ROOM_FULL.stats, W.MAX_STATS),
            hours = v(W.ROOM_HOURS, ROOM_FULL.hours, W.MAX_HOURS),
            chips = v(W.ROOM_CHIPS, ROOM_FULL.chips, W.MAX_CHIPS),
            bars = v(W.ROOM_BARS, ROOM_FULL.bars, W.MAX_BARS),
            chartStats = v(W.ROOM_CHART_STATS, ROOM_FULL.chartStats, W.MAX_STATS),
        )
    }

    fun parseCard(tree: Any?): CardWide? {
        val m = tree.map() ?: return null
        return CardWide(
            detail = parseDetail(m.map(W.KEY_DETAIL)),
            pinned = m.bool(W.KEY_PINNED) ?: false,
            tileTitle = m.text(W.KEY_TILE_TITLE),
            tileSubtitle = m.text(W.KEY_TILE_SUBTITLE),
            tileIds = m.list(W.KEY_TILE_IDS).mapNotNull { (it as? CharSequence)?.toString()?.takeIf { s -> s.isNotEmpty() } }
                .take(W.MAX_TILE_IDS),
            panel = m.str(W.KEY_PANEL),
        )
    }

    /** A detail panel, or null for none / an unknown type / nothing readable. */
    fun parseDetail(m: Map<String, Any?>?): Detail? {
        m ?: return null
        val caption = m.text(W.DETAIL_CAPTION)
        return when (m.str(W.DETAIL_TYPE)) {
            W.TYPE_ROWS -> Detail.Rows(m.list(W.DETAIL_ROWS).mapNotNull(::parseRow).take(W.MAX_ROWS), caption)
            W.TYPE_STATS -> Detail.Stats(
                stats = m.list(W.DETAIL_STATS).mapNotNull(::parseStat).take(W.MAX_STATS),
                caption = caption,
                chips = m.texts(W.DETAIL_CHIPS).take(W.MAX_CHIPS),
                boxed = m.bool(W.DETAIL_BOXED) ?: false,
            )
            W.TYPE_HOURLY -> Detail.Hourly(m.list(W.DETAIL_HOURS).mapNotNull(::parseHour).take(W.MAX_HOURS), caption)
            W.TYPE_STEPS -> {
                val steps = m.texts(W.DETAIL_STEPS).take(W.MAX_STEPS)
                Detail.Steps(steps, (m.int(W.DETAIL_CURRENT) ?: 0).coerceIn(0, (steps.size - 1).coerceAtLeast(0)), caption)
            }
            W.TYPE_NOTE -> Detail.Note(m.text(W.DETAIL_TITLE), m.text(W.DETAIL_BODY), m.texts(W.DETAIL_CHIPS).take(W.MAX_CHIPS))
            W.TYPE_CHART -> {
                val chart = m.map(W.DETAIL_CHART)?.let(::parseChart) ?: return null
                Detail.Chart(chart, caption, m.list(W.DETAIL_STATS).mapNotNull(::parseStat).take(W.MAX_STATS))
            }
            else -> null
        }
    }

    private fun parseRow(tree: Any?): Row? {
        val m = tree.map() ?: return null
        val title = m.text(W.ROW_TITLE)?.takeIf { it.isNotBlank() } ?: return null
        return Row(
            title = title,
            sub = m.text(W.ROW_SUB),
            lead = m.text(W.ROW_LEAD),
            trailing = m.text(W.ROW_TRAILING),
            stripe = m.int(W.ROW_STRIPE),
            accent = m.bool(W.ROW_ACCENT) ?: false,
            trailingAccent = m.bool(W.ROW_TRAILING_ACCENT) ?: false,
            endsAt = m.long(W.ROW_ENDS_AT)?.takeIf { it > 0L },
            fraction = m.float(W.ROW_FRACTION)?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f),
            check = m.bool(W.ROW_CHECK) ?: false,
        )
    }

    private fun parseStat(tree: Any?): Stat? {
        val m = tree.map() ?: return null
        val value = m.text(W.STAT_VALUE)?.takeIf { it.isNotBlank() } ?: return null
        return Stat(value, m.text(W.STAT_LABEL), m.text(W.STAT_SUB), m.bool(W.STAT_ACCENT) ?: false)
    }

    private fun parseHour(tree: Any?): Hour? {
        val m = tree.map() ?: return null
        val label = m.text(W.HOUR_LABEL) ?: return null
        val temp = m.text(W.HOUR_TEMP) ?: return null
        return Hour(
            label = label,
            temp = temp,
            icon = m[W.HOUR_ICON]?.takeIf { it !is CharSequence && it !is Number && it !is Boolean && it !is Map<*, *> && it !is List<*> },
            iconName = m.str(W.HOUR_ICON_NAME),
            extra = m.text(W.HOUR_EXTRA),
            now = m.bool(W.HOUR_NOW) ?: false,
        )
    }

    private fun parseChart(m: Map<String, Any?>): ChartData? {
        val kind = ChartKind.of(m.str(W.CHART_KIND)) ?: return null
        val values = m.floats(W.CHART_VALUES).filter { !it.isNaN() && !it.isInfinite() }.take(W.MAX_BARS)
        val indices = m.ints(W.CHART_LABEL_INDICES)
        val texts = m.texts(W.CHART_LABEL_TEXTS)
        val labels = LinkedHashMap<Int, String>()
        for (i in 0 until minOf(indices.size, texts.size)) {
            if (labels.size >= W.MAX_LABELS) break
            val at = indices[i]
            if (at in values.indices) labels[at] = texts[i].toString()
        }
        val from = m.int(W.CHART_HIGHLIGHT_FROM)
        val to = m.int(W.CHART_HIGHLIGHT_TO)
        val highlight = if (from != null && to != null && from <= to && from in values.indices) from..minOf(to, values.size - 1) else null
        return ChartData(
            kind = kind,
            values = values,
            labels = labels,
            highlight = highlight,
            marker = m.int(W.CHART_MARKER)?.takeIf { it in values.indices },
            low = m.float(W.CHART_LOW),
            high = m.float(W.CHART_HIGH),
            min = m.float(W.CHART_MIN) ?: 0f,
            max = m.float(W.CHART_MAX),
        )
    }

    fun parseSpace(tree: Any?): Space? {
        val m = tree.map() ?: return null
        return Space(
            surface = m.str(W.KEY_SURFACE) ?: return null,
            active = m.bool(W.KEY_ACTIVE) ?: false,
            widthDp = m.float(W.KEY_WIDTH_DP) ?: return null,
            heightDp = m.float(W.KEY_HEIGHT_DP) ?: return null,
            rows = m.int(W.KEY_ROWS) ?: 1,
            columns = m.int(W.KEY_COLUMNS) ?: 0,
            cellWidthDp = m.float(W.KEY_CELL_WIDTH_DP) ?: 0f,
            cellHeightDp = m.float(W.KEY_CELL_HEIGHT_DP) ?: 0f,
            densityDpi = m.int(W.KEY_DENSITY_DPI) ?: 0,
            fontScale = m.float(W.KEY_FONT_SCALE) ?: 1f,
            posture = m.str(W.KEY_POSTURE) ?: W.POSTURE_UNKNOWN,
            displayId = m.int(W.KEY_DISPLAY_ID) ?: 0,
        )
    }

    /** The setHostSpace Bundle as a tree (GlanceWideBundles turns it into a Bundle). */
    fun spaceTree(host: String, hosting: Boolean, wideAllowed: Boolean, generation: Long, surfaces: List<Space>): Map<String, Any?> = linkedMapOf(
        W.KEY_VERSION to W.VERSION,
        W.KEY_HOST to host,
        W.KEY_HOSTING to hosting,
        W.KEY_WIDE_ALLOWED to wideAllowed,
        W.KEY_SPACE_GENERATION to generation,
        W.KEY_SURFACES to surfaces.take(W.MAX_SURFACES).map(::surfaceTree),
    )

    fun surfaceTree(s: Space): Map<String, Any?> = linkedMapOf(
        W.KEY_SURFACE to s.surface,
        W.KEY_ACTIVE to s.active,
        W.KEY_WIDTH_DP to s.widthDp,
        W.KEY_HEIGHT_DP to s.heightDp,
        W.KEY_ROWS to s.rows,
        W.KEY_COLUMNS to s.columns,
        W.KEY_CELL_WIDTH_DP to s.cellWidthDp,
        W.KEY_CELL_HEIGHT_DP to s.cellHeightDp,
        W.KEY_DENSITY_DPI to s.densityDpi,
        W.KEY_FONT_SCALE to s.fontScale,
        W.KEY_POSTURE to s.posture,
        W.KEY_DISPLAY_ID to s.displayId,
    )

    /** Text over [W.MAX_TEXT] characters is cut with an ellipsis. */
    fun clip(text: CharSequence): CharSequence =
        if (text.length <= W.MAX_TEXT) text else text.subSequence(0, W.MAX_TEXT - 1).toString() + "\u2026"

    // Tree helpers -----------------------------------------------------------------------------

    @Suppress("UNCHECKED_CAST")
    private fun Any?.map(): Map<String, Any?>? = this as? Map<String, Any?>

    private fun Map<String, Any?>.map(key: String): Map<String, Any?>? = this[key].map()
    private fun Map<String, Any?>.str(key: String): String? = (this[key] as? CharSequence)?.toString()
    private fun Map<String, Any?>.text(key: String): CharSequence? = (this[key] as? CharSequence)?.let(::clip)
    private fun Map<String, Any?>.bool(key: String): Boolean? = this[key] as? Boolean
    private fun Map<String, Any?>.int(key: String): Int? = (this[key] as? Number)?.toInt()
    private fun Map<String, Any?>.long(key: String): Long? = (this[key] as? Number)?.toLong()
    private fun Map<String, Any?>.float(key: String): Float? = (this[key] as? Number)?.toFloat()?.takeIf { !it.isNaN() }

    private fun Map<String, Any?>.list(key: String): List<Any?> = when (val v = this[key]) {
        is List<*> -> v
        is Array<*> -> v.toList()
        else -> emptyList()
    }

    private fun Map<String, Any?>.texts(key: String): List<CharSequence> =
        list(key).mapNotNull { (it as? CharSequence)?.takeIf { s -> s.isNotBlank() }?.let(::clip) }

    private fun Map<String, Any?>.floats(key: String): List<Float> = when (val v = this[key]) {
        is FloatArray -> v.toList()
        is DoubleArray -> v.map { it.toFloat() }
        is IntArray -> v.map { it.toFloat() }
        else -> list(key).mapNotNull { (it as? Number)?.toFloat() }
    }

    private fun Map<String, Any?>.ints(key: String): List<Int> = when (val v = this[key]) {
        is IntArray -> v.toList()
        else -> list(key).mapNotNull { (it as? Number)?.toInt() }
    }
}
