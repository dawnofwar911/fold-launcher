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

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.lawnchair.smartspace.BcSmartSpaceUtil
import app.lawnchair.smartspace.glance.GlanceSubtitle
import app.lawnchair.smartspace.glance.wide.GlanceWideModel.ChartKind
import app.lawnchair.smartspace.glance.wide.GlanceWideModel.Detail
import app.lawnchair.smartspace.glance.wide.GlanceWideModel.Tone
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.smartspace.model.hasIntent
import app.lawnchair.theme.blur.BlurTokens
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Origami: glance-wide colours and text, from the Glance's own text colour (so they read over the wallpaper). */
/**
 * [look]: how the small cards are backed (GlanceWideTileLook): [GlanceWideTileLook.Look.NONE] no
 * background at all with Background plate off (text only, like the top text area);
 * [GlanceWideTileLook.Look.TINT] a light tint, no blur (Frosted glass off, or the wide Glance's one
 * plate behind is the frosted layer, never a second blur); [GlanceWideTileLook.Look.FROSTED] their own glass.
 */
internal class GlanceWideStyle(
    val context: Context,
    val text: Int,
    val look: GlanceWideTileLook.Look = GlanceWideTileLook.Look.FROSTED,
) {
    val light = ColorUtils.calculateLuminance(text) > 0.5
    val secondary = ColorUtils.setAlphaComponent(text, 0xC0)
    val faint = ColorUtils.setAlphaComponent(text, 0x40)
    val accent = app.lawnchair.smartspace.glance.GlanceBoldView.accentFor(context, text)
    private val density = context.resources.displayMetrics.density

    fun dp(v: Float) = (v * density).roundToInt()

    fun tone(t: Tone): Int = when (t) {
        Tone.GOOD -> if (light) 0xFF96D8A0.toInt() else 0xFF2E7D32.toInt()
        Tone.MID -> if (light) 0xFFF7B986.toInt() else 0xFFD84315.toInt()
        Tone.BAD -> if (light) 0xFFFF8074.toInt() else 0xFFC62828.toInt()
        Tone.BELOW_ZERO -> if (light) 0xFFB4C0FF.toInt() else 0xFF3949AB.toInt()
        Tone.ON -> accent
        Tone.DIM -> faint
    }

    /**
     * A plate behind a tile or a boxed figure: the system neutral tone that backs the text; frosted
     * glass only with [GlanceWideTileLook.Look.FROSTED]; nothing (transparent) with [GlanceWideTileLook.Look.NONE].
     */
    fun plate(radiusDp: Float, strong: Boolean = true): android.graphics.drawable.Drawable {
        if (look == GlanceWideTileLook.Look.NONE) return android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { context.getColor(if (light) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_50) }
                .getOrDefault(if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        } else {
            if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val color = ColorUtils.setAlphaComponent(base, if (strong) 0x5C else 0x33)
        val d = if (look != GlanceWideTileLook.Look.FROSTED) {
            GradientDrawable()
        } else {
            runCatching { BlurTokens.GlanceWideTileBackground.resolve(context) }.getOrNull() ?: GradientDrawable()
        }
        d.cornerRadius = radiusDp * density
        d.setColor(color)
        return d
    }

    fun text(size: Float, color: Int = text, bold: Boolean = false, tabular: Boolean = false, fitted: Boolean = false): TextView =
        // Origami's launcher font (CustomTextView), with a soft shadow under light text like the Glance's own;
        // [fitted]: a line fitted from whole parts ([app.lawnchair.smartspace.glance.GlanceFitPlainTextView])
        (if (fitted) app.lawnchair.smartspace.glance.GlanceFitPlainTextView(context) else object : app.lawnchair.views.CustomTextView(context) {}).apply {
            if (light) setShadowLayer(dp(2f).toFloat(), 0f, dp(0.5f).toFloat(), 0x66000000)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(color)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (tabular) fontFeatureSettings = "tnum"
        }
}

/**
 * A column that lays out only the children that fit its height, whole (a row is never cut in
 * half), centred as one block. The rest are laid out empty, so nothing spills over the home screen.
 */
internal class FitColumn(context: Context) : ViewGroup(context) {
    var gap = 0
    private var fit = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val bounded = MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED
        var used = 0
        fit = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val add = c.measuredHeight + if (fit > 0) gap else 0
            if (bounded && used + add > h) break
            used += add
            fit = i + 1
        }
        setMeasuredDimension(w, if (bounded) h else used)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var used = 0
        for (i in 0 until fit) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            used += c.measuredHeight + if (used > 0) gap else 0
        }
        var y = max(0, (height - used) / 2)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (i < fit && c.visibility != GONE) {
                c.layout(0, y, c.measuredWidth, y + c.measuredHeight)
                y += c.measuredHeight + gap
            } else {
                c.layout(0, 0, 0, 0)
            }
        }
    }
}

/** A small level bar (pollen, a row's fraction). */
internal class FractionBar(context: Context, private val fraction: Float, private val fill: Int, private val track: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        paint.color = track
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, r, r, paint)
        paint.color = fill
        rect.set(0f, 0f, width * fraction.coerceIn(0f, 1f), height.toFloat())
        if (rect.width() > 0f) canvas.drawRoundRect(rect, r, r, paint)
    }
}

/** A chart panel's chart, drawn on a canvas in Origami's Glance colours (bars, a scale, the day's arc, a ring). */
internal class GlanceWideChartView(
    context: Context,
    private val chart: GlanceWideModel.ChartData,
    private val ws: GlanceWideStyle,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ws.secondary
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, context.resources.displayMetrics)
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        when (chart.kind) {
            ChartKind.LEVEL_BARS, ChartKind.BARS -> drawBars(canvas)
            ChartKind.SCALE -> drawScale(canvas)
            ChartKind.ARC -> drawTimeline(canvas)
            ChartKind.RING -> drawRing(canvas)
        }
    }

    private fun drawBars(canvas: Canvas) {
        val n = chart.values.size
        if (n == 0) return
        val labelH = if (chart.labels.isEmpty()) 0f else label.textSize + ws.dp(4f)
        val top = ws.dp(6f).toFloat()
        val bottom = height - labelH
        val slot = width.toFloat() / n
        val barW = max(1f, slot * 0.7f)
        val r = min(barW / 2f, ws.dp(2f).toFloat())
        for ((i, v) in chart.values.withIndex()) {
            val share = GlanceWideModel.barShare(v, chart)
            val x = i * slot + (slot - barW) / 2f
            rect.set(x, bottom - (bottom - top) * share, x + barW, bottom)
            paint.color = ws.tone(GlanceWideModel.barTone(chart, v))
            if (chart.highlight != null && i !in chart.highlight) paint.alpha = (paint.alpha * 0.55f).toInt()
            canvas.drawRoundRect(rect, r, r, paint)
        }
        chart.highlight?.let { h ->
            paint.color = ws.text
            val y = bottom + ws.dp(1.5f)
            canvas.drawRect(h.first * slot, y, (h.last + 1) * slot, y + ws.dp(1.5f), paint)
        }
        chart.marker?.let { m ->
            paint.color = ws.text
            canvas.drawCircle(m * slot + slot / 2f, top - ws.dp(2f), ws.dp(2.5f).toFloat(), paint)
        }
        for ((i, text) in chart.labels) {
            canvas.drawText(text, i * slot, height - ws.dp(1f).toFloat(), label)
        }
    }

    private fun drawScale(canvas: Canvas) {
        val lo = chart.min
        val hi = chart.max ?: (lo + 11f)
        val cells = (hi - lo).toInt().coerceAtLeast(0) + 1
        val value = chart.values.firstOrNull() ?: return
        val at = (value - lo).toInt().coerceIn(0, cells - 1)
        val gap = ws.dp(2f)
        val cellW = (width - gap * (cells - 1)).toFloat() / cells
        val h = ws.dp(10f).toFloat()
        val y = (height - h) / 2f
        for (i in 0 until cells) {
            val v = lo + i
            val t = when {
                chart.low != null && v < chart.low -> Tone.GOOD
                chart.high != null && v >= chart.high -> Tone.BAD
                else -> Tone.MID
            }
            paint.color = ws.tone(t)
            if (i != at) paint.alpha = 0x70
            val x = i * (cellW + gap)
            rect.set(x, if (i == at) y - ws.dp(3f) else y, x + cellW, if (i == at) y + h + ws.dp(3f) else y + h)
            canvas.drawRoundRect(rect, h / 2f, h / 2f, paint)
        }
    }

    private fun drawTimeline(canvas: Canvas) {
        if (chart.values.size < 2) return
        val golden = chart.values[0].coerceIn(0f, 1f)
        val now = chart.values[1].coerceIn(0f, 1f)
        val y = height / 2f
        val h = ws.dp(4f).toFloat()
        paint.color = ws.faint
        rect.set(0f, y - h / 2f, width.toFloat(), y + h / 2f)
        canvas.drawRoundRect(rect, h, h, paint)
        paint.color = ws.tone(Tone.MID)
        rect.set(width * golden, y - h / 2f, width.toFloat(), y + h / 2f)
        canvas.drawRoundRect(rect, h, h, paint)
        paint.color = ws.text
        canvas.drawCircle(width * now, y, ws.dp(4f).toFloat(), paint)
    }

    private fun drawRing(canvas: Canvas) {
        val pct = (chart.values.firstOrNull() ?: 0f).coerceIn(0f, 100f)
        val stroke = ws.dp(5f).toFloat()
        val size = min(width, height) - stroke
        val left = (width - size) / 2f
        val top = (height - size) / 2f
        rect.set(left, top, left + size, top + size)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = ws.faint
        canvas.drawArc(rect, 0f, 360f, false, paint)
        paint.color = if (pct <= 15f) ws.tone(Tone.BAD) else ws.accent
        canvas.drawArc(rect, -90f, 360f * pct / 100f, false, paint)
        paint.style = Paint.Style.FILL
    }
}

/**
 * Origami: the detail panel beside the card in front (glance-wide v1). Built from the panel's
 * plain data with framework views, in the Glance's text colour; a type Origami doesn't know never
 * reaches here (the model drops it and the card takes the space).
 */
class GlanceWidePanelView(context: Context) : LinearLayout(context) {

    private var bound: Detail? = null
    private var boundColor = 0

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    private var boundLook = GlanceWideTileLook.Look.FROSTED

    fun bind(detail: Detail?, textColor: Int, look: GlanceWideTileLook.Look = GlanceWideTileLook.Look.FROSTED) {
        if (detail == bound && textColor == boundColor && look == boundLook && childCount > 0) return
        bound = detail
        boundColor = textColor
        boundLook = look
        removeAllViews()
        detail ?: return
        val s = GlanceWideStyle(context, textColor, look)
        detail.caption?.let { addView(s.text(12f, s.secondary).apply { text = it }, lp(bottom = s.dp(6f))) }
        when (detail) {
            is Detail.Rows -> addRows(detail, s)
            is Detail.Stats -> addStats(detail, s)
            is Detail.Hourly -> addHourly(detail, s)
            is Detail.Steps -> addSteps(detail, s)
            is Detail.Note -> addNote(detail, s)
            is Detail.Chart -> addChart(detail, s)
        }
        contentDescription = describe(detail)
    }

    private fun lp(w: Int = LayoutParams.MATCH_PARENT, h: Int = LayoutParams.WRAP_CONTENT, weight: Float = 0f, bottom: Int = 0, top: Int = 0) =
        LayoutParams(w, h, weight).apply {
            bottomMargin = bottom
            topMargin = top
        }

    private fun addRows(d: Detail.Rows, s: GlanceWideStyle) {
        val column = FitColumn(context).apply { gap = s.dp(6f) }
        for (row in d.rows) {
            val line = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.stripe?.let { color ->
                line.addView(
                    View(context).apply { background = GradientDrawable().apply { cornerRadius = s.dp(2f).toFloat(); setColor(color) } },
                    LayoutParams(s.dp(3f), s.dp(if (row.sub.isNullOrEmpty()) 16f else 30f)).apply { marginEnd = s.dp(8f) },
                )
            }
            row.lead?.let { lead ->
                line.addView(
                    s.text(14f, if (row.accent) s.accent else s.secondary, tabular = true).apply { text = lead; minWidth = s.dp(40f) },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = s.dp(8f) },
                )
            }
            val texts = LinearLayout(context).apply { orientation = VERTICAL }
            val title = if (row.check) "\u2610  ${row.title}" else row.title
            texts.addView(s.text(15f, if (row.accent) s.accent else s.text, bold = row.accent).apply { text = title })
            row.sub?.takeIf { it.isNotEmpty() }?.let { sub -> texts.addView(s.text(13f, s.secondary).apply { text = sub }) }
            row.fraction?.let { f ->
                texts.addView(FractionBar(context, f, s.accent, s.faint), LayoutParams(LayoutParams.MATCH_PARENT, s.dp(4f)).apply { topMargin = s.dp(3f) })
            }
            line.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val trailingColor = if (row.trailingAccent || row.accent) s.accent else s.secondary
            if (row.endsAt != null && row.endsAt > System.currentTimeMillis()) {
                line.addView(
                    Chronometer(context).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(trailingColor)
                        fontFeatureSettings = "tnum"
                        isCountDown = true
                        base = SystemClock.elapsedRealtime() + (row.endsAt - System.currentTimeMillis())
                        start()
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = s.dp(8f) },
                )
            } else {
                row.trailing?.let { t ->
                    line.addView(
                        s.text(14f, trailingColor, tabular = true).apply { text = t },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = s.dp(8f) },
                    )
                }
            }
            column.addView(line)
        }
        addView(column, lp(h = 0, weight = 1f))
    }

    private fun figures(stats: List<GlanceWideModel.Stat>, s: GlanceWideStyle, boxed: Boolean): LinearLayout {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for ((i, stat) in stats.withIndex()) {
            val col = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                if (boxed) {
                    background = s.plate(16f, strong = false)
                    setPadding(s.dp(10f), s.dp(8f), s.dp(10f), s.dp(8f))
                }
            }
            stat.label?.let { col.addView(s.text(12f, s.secondary).apply { text = it }) }
            col.addView(s.text(22f, if (stat.accent) s.accent else s.text, bold = true, tabular = true).apply { text = stat.value })
            stat.sub?.let { col.addView(s.text(12f, s.secondary).apply { text = it }) }
            row.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = s.dp(8f) })
        }
        return row
    }

    private fun chips(chips: List<CharSequence>, s: GlanceWideStyle): View {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for ((i, chip) in chips.withIndex()) {
            row.addView(
                s.text(12f).apply {
                    text = chip
                    background = s.plate(10f, strong = false)
                    setPadding(s.dp(8f), s.dp(3f), s.dp(8f), s.dp(3f))
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = s.dp(6f) },
            )
        }
        return row
    }

    private fun addStats(d: Detail.Stats, s: GlanceWideStyle) {
        addView(figures(d.stats, s, d.boxed), lp())
        if (d.chips.isNotEmpty()) addView(chips(d.chips, s), lp(top = s.dp(8f)))
    }

    private fun addHourly(d: Detail.Hourly, s: GlanceWideStyle) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for (hour in d.hours) {
            val col = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            col.addView(s.text(12f, if (hour.now) s.accent else s.secondary, bold = hour.now).apply { text = hour.label; gravity = Gravity.CENTER })
            val icon = (hour.icon as? Icon)?.let { BcSmartSpaceUtil.getIconDrawable(it, context) }
            if (icon != null) {
                col.addView(ImageView(context).apply { setImageDrawable(icon) }, LayoutParams(s.dp(24f), s.dp(24f)).apply { topMargin = s.dp(4f); bottomMargin = s.dp(4f) })
            }
            col.addView(s.text(15f, tabular = true).apply { text = hour.temp; gravity = Gravity.CENTER })
            hour.extra?.let { col.addView(s.text(11f, s.secondary).apply { text = it; gravity = Gravity.CENTER }) }
            row.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(row, lp())
    }

    private fun addSteps(d: Detail.Steps, s: GlanceWideStyle) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        for ((i, step) in d.steps.withIndex()) {
            val col = LinearLayout(context).apply { orientation = VERTICAL }
            val done = i <= d.current
            col.addView(FractionBar(context, if (done) 1f else 0f, if (i == d.current) s.accent else s.text, s.faint), LayoutParams(LayoutParams.MATCH_PARENT, s.dp(4f)))
            col.addView(
                s.text(12f, if (i == d.current) s.accent else if (done) s.text else s.secondary, bold = i == d.current).apply { text = step; maxLines = 2 },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = s.dp(6f) },
            )
            row.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = s.dp(4f) })
        }
        addView(row, lp())
    }

    private fun addNote(d: Detail.Note, s: GlanceWideStyle) {
        d.title?.let { addView(s.text(15f, bold = true).apply { text = it }, lp()) }
        d.body?.let { addView(s.text(13f, s.secondary).apply { text = it; maxLines = 3 }, lp(top = s.dp(4f))) }
        if (d.chips.isNotEmpty()) addView(chips(d.chips, s), lp(top = s.dp(8f)))
    }

    private fun addChart(d: Detail.Chart, s: GlanceWideStyle) {
        if (d.chart.kind == ChartKind.RING) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(GlanceWideChartView(context, d.chart, s), LayoutParams(s.dp(56f), s.dp(56f)).apply { marginEnd = s.dp(12f) })
            if (d.stats.isNotEmpty()) row.addView(figures(d.stats, s, boxed = false), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(row, lp())
            return
        }
        if (d.stats.isNotEmpty()) addView(figures(d.stats, s, boxed = false), lp(bottom = s.dp(6f)))
        val h = if (d.chart.kind == ChartKind.SCALE || d.chart.kind == ChartKind.ARC) s.dp(24f) else 0
        addView(GlanceWideChartView(context, d.chart, s), if (h > 0) lp(h = h) else lp(h = 0, weight = 1f))
    }

    private fun describe(d: Detail): CharSequence = when (d) {
        is Detail.Rows -> d.rows.joinToString(". ") { listOfNotNull(it.lead, it.title, it.sub, it.trailing).joinToString(" ") }
        is Detail.Stats -> d.stats.joinToString(". ") { listOfNotNull(it.label, it.value, it.sub).joinToString(" ") }
        is Detail.Hourly -> d.hours.joinToString(". ") { "${it.label} ${it.temp}" }
        is Detail.Steps -> d.steps.getOrNull(d.current) ?: ""
        is Detail.Note -> listOfNotNull(d.title, d.body).joinToString(". ")
        is Detail.Chart -> listOfNotNull(d.caption).joinToString() + d.stats.joinToString(". ") { "${it.label ?: ""} ${it.value}" }
    }
}

/**
 * Origami: the tiles beside or under the card in front (glance-wide v1): one line each from the
 * card (or the app's tile text), on Origami's glass plate. A tap opens the card's own target.
 */
class GlanceWideTilesView(context: Context) : ViewGroup(context) {

    private var boxes: List<GlanceWideModel.Box> = emptyList()
    private var originX = 0
    private var originY = 0

    private var tiles: List<SmartspaceTarget> = emptyList()
    private var color = 0

    /** The cards the tiles show, in order (rebuilt only when they or the text colour change). */
    private var look = GlanceWideTileLook.Look.FROSTED

    fun setTiles(tiles: List<SmartspaceTarget>, textColor: Int, look: GlanceWideTileLook.Look = GlanceWideTileLook.Look.FROSTED) {
        if (tiles == this.tiles && textColor == color && look == this.look && childCount == tiles.size) return
        this.tiles = tiles
        color = textColor
        this.look = look
        val s = GlanceWideStyle(context, textColor, look)
        removeAllViews()
        for (target in tiles) addView(tile(target, s))
    }

    /** Where each tile goes, in the parent's coordinates; this view's own origin is [x], [y]. */
    fun setBoxes(boxes: List<GlanceWideModel.Box>, x: Int, y: Int) {
        this.boxes = boxes
        originX = x
        originY = y
    }

    private fun tile(target: SmartspaceTarget, s: GlanceWideStyle): View {
        val header = target.headerAction
        val wide = target.wide
        val title = wide?.tileTitle?.takeIf { it.isNotBlank() }
            ?: header?.title?.takeIf { it.isNotBlank() }
            ?: if (target.featureType == SmartspaceTarget.FeatureType.FEATURE_WEATHER) dateText() else ""
        val headerSubtitle = header?.subtitle?.takeIf { it.isNotBlank() && it.toString() != title.toString() }
        val subtitle = wide?.tileSubtitle?.takeIf { it.isNotBlank() }
            ?: headerSubtitle
            ?: target.baseAction?.subtitle
        // Origami: the card's subtitle parts (Enhanced Glance subtitleParts), fitted to the tile's width
        val subtitleParts = when {
            wide?.tileSubtitle?.isNotBlank() == true -> null
            headerSubtitle != null -> GlanceSubtitle.partsFor(headerSubtitle, header?.subtitleParts)
            else -> GlanceSubtitle.partsFor(target.baseAction?.subtitle, target.baseAction?.subtitleParts)
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = s.plate(20f)
            setPadding(s.dp(14f), s.dp(6f), s.dp(14f), s.dp(6f))
            isClickable = true
            contentDescription = listOfNotNull(title, subtitle).joinToString(", ")
        }
        (header?.icon ?: target.baseAction?.icon)?.let { icon ->
            BcSmartSpaceUtil.getIconDrawable(icon, context)?.let { d ->
                if (target.featureType != SmartspaceTarget.FeatureType.FEATURE_WEATHER) d.setTint(s.accent)
                row.addView(ImageView(context).apply { setImageDrawable(d) }, LinearLayout.LayoutParams(s.dp(20f), s.dp(20f)).apply { marginEnd = s.dp(10f) })
            }
        }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(s.text(15f, bold = true).apply { text = title })
        subtitle?.let {
            if (subtitleParts != null) {
                val line = s.text(13f, s.secondary, fitted = true) as app.lawnchair.smartspace.glance.GlanceFitPlainTextView
                line.fit.set(it, subtitleParts)
                // The tile's full width, so the fit is against the real room (refitted when it changes)
                texts.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            } else {
                texts.addView(s.text(13f, s.secondary).apply { text = it })
            }
        }
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val action: SmartspaceAction? = header?.takeIf { it.hasIntent } ?: target.baseAction?.takeIf { it.hasIntent }
        BcSmartSpaceUtil.setOnClickListener(row, action, null, "FoldGlance")
        return row
    }

    private fun dateText(): CharSequence {
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "EEEMMMd")
        return android.text.format.DateFormat.format(pattern, System.currentTimeMillis())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        for (i in 0 until childCount) {
            val b = boxes.getOrNull(i) ?: run {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY))
                null
            } ?: continue
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(b.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b.height, MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val box = boxes.getOrNull(i) ?: run {
                getChildAt(i).layout(0, 0, 0, 0)
                null
            } ?: continue
            getChildAt(i).layout(box.left - originX, box.top - originY, box.right - originX, box.bottom - originY)
        }
    }
}
