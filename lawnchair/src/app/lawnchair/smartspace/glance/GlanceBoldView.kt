package app.lawnchair.smartspace.glance

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.util.AttributeSet
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import app.lawnchair.smartspace.BcSmartSpaceUtil
import app.lawnchair.smartspace.IcuDateTextView
import com.android.app.animation.Interpolators
import com.android.launcher3.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fold Launcher: the 2-row At a Glance's bold layout for one card (see [GlanceBold]).
 *
 * The block is always as tall as three lines (eyebrow, headline, supporting line), the progress
 * track and, while any card has them, a row of buttons, so paging between cards or a card
 * changing never moves anything. What a card actually uses is centred vertically in that space.
 */
class GlanceBoldView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private lateinit var eyebrow: TextView
    private lateinit var headline: TextView
    private lateinit var date: IcuDateTextView
    private lateinit var progress: GlanceBoldProgress
    private lateinit var support: TextView
    private lateinit var visual: LinearLayout

    /** The buttons' row, for the card's widened touch targets. */
    lateinit var buttonsGroup: LinearLayout
        private set

    private var content: GlanceBold.Content? = null
    private var buttons: List<GlanceButton> = emptyList()
    private var reserveButtons = false
    private var plate = false

    private var textColor = Color.WHITE
    private var accentColor = Color.WHITE
    private var colorsSet = false

    private var eyebrowIconSource: Icon? = null
    private var eyebrowIcon: Drawable? = null
    private var supportIconSource: Icon? = null
    private var supportIcon: Drawable? = null
    private var visualSources: List<Icon> = emptyList()

    private val eyebrowSlot = resources.getDimensionPixelSize(R.dimen.glance_bold_eyebrow_slot)
    private val headlineGap = resources.getDimensionPixelSize(R.dimen.glance_bold_headline_gap)
    private val headlineSlot = resources.getDimensionPixelSize(R.dimen.glance_bold_headline_slot)
    private val progressSlot = resources.getDimensionPixelSize(R.dimen.glance_bold_progress_height)
    private val supportSlot = resources.getDimensionPixelSize(R.dimen.glance_bold_support_slot)
    private val buttonsSlot = resources.getDimensionPixelSize(R.dimen.glance_bold_buttons_margin_top) +
        resources.getDimensionPixelSize(R.dimen.glance_bold_button_height)
    private val headlineMax = resources.getDimension(R.dimen.glance_bold_headline_size)
    private val headlineTwoLineMax = resources.getDimension(R.dimen.glance_bold_headline_two_line_size)
    private val headlineMin = resources.getDimension(R.dimen.glance_bold_headline_min_size)
    private val visualSize = resources.getDimensionPixelSize(R.dimen.glance_bold_visual_size)
    private val visualPairSize = resources.getDimensionPixelSize(R.dimen.glance_bold_visual_pair_size)
    private val visualGap = resources.getDimensionPixelSize(R.dimen.glance_bold_visual_gap)
    private val tickShift = resources.getDimension(R.dimen.glance_bold_tick_shift)
    private val oneSp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics).coerceAtLeast(1f)

    override fun onFinishInflate() {
        super.onFinishInflate()
        eyebrow = findViewById(R.id.glance_bold_eyebrow)
        headline = findViewById(R.id.glance_bold_headline)
        date = findViewById(R.id.glance_bold_date)
        progress = findViewById(R.id.glance_bold_progress)
        support = findViewById(R.id.glance_bold_support)
        visual = findViewById(R.id.glance_bold_visual)
        buttonsGroup = findViewById(R.id.glance_bold_buttons)
        listOf(headline, date).forEach { it.ellipsize = TextUtils.TruncateAt.END }
    }

    /**
     * Shows [content]. [sameCard] is true when this is an update to the card already shown (a
     * ticking countdown, a new score): changes then animate in place.
     */
    fun bind(content: GlanceBold.Content, buttons: List<GlanceButton>, sameCard: Boolean) {
        val old = this.content
        this.content = content
        val animate = sameCard && old != null && ValueAnimator.areAnimatorsEnabled() && isShown

        // 1. eyebrow
        val eyebrowText = eyebrowText(content)
        eyebrow.isVisible = eyebrowText != null
        if (!TextUtils.equals(eyebrow.text, eyebrowText)) eyebrow.text = eyebrowText
        if (content.eyebrowIcon == null) {
            eyebrowIcon = null
            eyebrowIconSource = null
        } else if (eyebrowIcon == null || !GlanceBoldIcons.same(eyebrowIconSource, content.eyebrowIcon)) {
            eyebrowIcon = GlanceBoldIcons.load(context, content.eyebrowIcon, R.dimen.glance_bold_eyebrow_icon)
            eyebrowIconSource = content.eyebrowIcon
        }
        eyebrow.setCompoundDrawablesRelative(eyebrowIcon, null, null, null)
        eyebrow.contentDescription = content.eyebrow

        // 2. headline (or the live date)
        date.isVisible = content.headlineIsDate
        headline.isVisible = !content.headlineIsDate
        headline.maxLines = content.headlineMaxLines
        date.maxLines = 1
        val headlineChanged = !TextUtils.equals(headline.text?.toString(), content.headline.toString())
        if (!TextUtils.equals(headline.text, content.headline)) headline.text = content.headline
        headline.fontFeatureSettings = if (content.numeric) "tnum" else null
        if (animate && headlineChanged && !content.headlineIsDate) tick(headline)

        // progress
        val p = content.progress
        progress.isVisible = p != null
        if (p != null) progress.setProgress(p, animate && old?.progress != null)

        // 3. supporting line
        val supportText = content.support
        support.isVisible = !supportText.isNullOrEmpty()
        val supportChanged = !TextUtils.equals(support.text, supportText)
        if (supportChanged) support.text = supportText
        if (content.supportIcon == null) {
            supportIcon = null
            supportIconSource = null
        } else if (supportIcon == null || !GlanceBoldIcons.same(supportIconSource, content.supportIcon)) {
            supportIcon = GlanceBoldIcons.load(context, content.supportIcon, R.dimen.glance_bold_support_icon)
            supportIconSource = content.supportIcon
        }
        support.setCompoundDrawablesRelative(supportIcon, null, null, null)
        if (animate && supportChanged && !headlineChanged) fade(support)

        bindVisuals(content)
        setButtons(buttons)
        applyColors()
        requestLayout()
    }

    private fun eyebrowText(content: GlanceBold.Content): CharSequence? {
        val label = content.eyebrow?.takeIf { it.isNotBlank() }
        val sample = content.sample?.takeIf { it.isNotBlank() }
        if (label == null) return sample
        if (sample == null) return label
        val text = SpannableStringBuilder(label).append(GlanceBold.SEPARATOR)
        val start = text.length
        text.append(sample)
        text.setSpan(SampleSpan(), start - GlanceBold.SEPARATOR.length, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return text
    }

    /** The "· Sample" after a preview card's eyebrow, quieter than the label. */
    private inner class SampleSpan :
        CharacterStyle(),
        UpdateAppearance {
        override fun updateDrawState(tp: TextPaint) {
            tp.color = ColorUtils.setAlphaComponent(textColor, (Color.alpha(textColor) * 0.7f).toInt())
        }
    }

    private fun bindVisuals(content: GlanceBold.Content) {
        val icons = content.visuals
        if (icons.isEmpty()) {
            visual.isVisible = false
            visual.removeAllViews()
            visualSources = emptyList()
            return
        }
        visual.isVisible = true
        if (icons.size == visualSources.size && icons.indices.all { GlanceBoldIcons.same(icons[it], visualSources[it]) } &&
            visual.childCount == icons.size
        ) {
            (0 until visual.childCount).forEach { styleVisual(visual.getChildAt(it) as ImageView, content.visualStyle) }
            return
        }
        visualSources = icons
        visual.removeAllViews()
        val size = if (icons.size > 1) visualPairSize else visualSize
        icons.forEachIndexed { i, icon ->
            val view = ImageView(context)
            view.scaleType = if (content.visualStyle == GlanceBold.VisualStyle.ROUNDED) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            view.setImageDrawable(BcSmartSpaceUtil.getIconDrawable(icon, context))
            view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            val lp = LinearLayout.LayoutParams(size, size)
            if (i > 0) lp.marginStart = visualGap / 2
            styleVisual(view, content.visualStyle)
            visual.addView(view, lp)
        }
    }

    private fun styleVisual(view: ImageView, style: GlanceBold.VisualStyle) {
        when (style) {
            GlanceBold.VisualStyle.PLAIN -> {
                view.background = null
                view.imageTintList = null
                view.clipToOutline = false
                view.setPadding(0, 0, 0, 0)
                view.elevation = 0f
            }

            GlanceBold.VisualStyle.ROUNDED -> {
                view.background = null
                view.imageTintList = null
                view.outlineProvider = RoundedOutline(resources.getDimension(R.dimen.glance_bold_visual_corner))
                view.clipToOutline = true
                view.setPadding(0, 0, 0, 0)
            }

            GlanceBold.VisualStyle.TONAL -> {
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(accentColor, TONAL_ALPHA))
                }
                view.imageTintList = ColorStateList.valueOf(accentColor)
                view.clipToOutline = false
                val pad = (visualSize * 0.22f).roundToInt()
                view.setPadding(pad, pad, pad, pad)
            }
        }
    }

    /** Fold: a rounded plate whose edge fades out over [feather] px instead of ending in a line. */
    private class FeatheredPlateDrawable(
        color: Int,
        private val radius: Float,
        private val feather: Float,
    ) : Drawable() {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            if (feather > 0f) {
                maskFilter = android.graphics.BlurMaskFilter(feather, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
        }
        private val rect = android.graphics.RectF()

        override fun draw(canvas: android.graphics.Canvas) {
            val b = bounds
            // The blur spreads ~feather px each side, so inset by it to stay inside the bounds.
            rect.set(b.left + feather, b.top + feather, b.right - feather, b.bottom - feather)
            if (rect.width() <= 0f || rect.height() <= 0f) return
            val r = max(0f, radius - feather)
            canvas.drawRoundRect(rect, r, r, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    private class RoundedOutline(private val radius: Float) : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private fun setButtons(list: List<GlanceButton>) {
        if (list == buttons && buttonsGroup.childCount == list.size) return
        buttons = list
        buttonsGroup.removeAllViews()
        val gap = resources.getDimensionPixelSize(R.dimen.glance_bold_button_gap)
        list.forEachIndexed { i, button ->
            val view = LayoutInflater.from(context).inflate(R.layout.glance_bold_button, buttonsGroup, false) as TextView
            view.text = button.label
            view.contentDescription = button.label
            (view.layoutParams as? MarginLayoutParams)?.marginStart = if (i == 0) 0 else gap
            view.setOnClickListener { GlanceButtons.press(it.context, button) }
            buttonsGroup.addView(view)
        }
        buttonsGroup.isVisible = list.isNotEmpty()
    }

    /** Some card has buttons: every card keeps their row free, so none jumps. */
    fun setReserveButtons(reserve: Boolean) {
        if (reserveButtons == reserve) return
        reserveButtons = reserve
        requestLayout()
    }

    /** A soft translucent plate behind the block (Glass and blur on for widgets). */
    fun setPlate(on: Boolean) {
        if (plate == on) return
        plate = on
        val h = if (on) resources.getDimensionPixelSize(R.dimen.glance_bold_plate_padding_horizontal) else 0
        val v = if (on) resources.getDimensionPixelSize(R.dimen.glance_bold_plate_padding_vertical) else 0
        setPadding(h, v, h, v)
        applyColors()
        requestLayout()
    }

    fun setTextColor(color: Int) {
        if (colorsSet && textColor == color) return
        colorsSet = true
        textColor = color
        accentColor = accentFor(context, color)
        applyColors()
    }

    private fun applyColors() {
        eyebrow.setTextColor(accentColor)
        eyebrowIcon?.setTint(accentColor)
        headline.setTextColor(textColor)
        date.setTextColor(textColor)
        support.setTextColor(ColorUtils.setAlphaComponent(textColor, (Color.alpha(textColor) * SUPPORT_ALPHA).toInt()))
        progress.setColors(accentColor, ColorUtils.setAlphaComponent(textColor, (Color.alpha(textColor) * TRACK_ALPHA).toInt()))
        (0 until buttonsGroup.childCount).forEach { styleButton(buttonsGroup.getChildAt(it) as TextView) }
        content?.let { c -> (0 until visual.childCount).forEach { styleVisual(visual.getChildAt(it) as ImageView, c.visualStyle) } }
        // Fold: feathered plate, no stroke, drawn inside the view so no bound clips it into a line.
        // Dark glass under light text, light glass under dark text.
        background = if (plate) {
            FeatheredPlateDrawable(
                color = if (isLight(textColor)) PLATE_DARK else PLATE_LIGHT,
                radius = resources.getDimension(R.dimen.glance_bold_plate_corner),
                feather = resources.getDimension(R.dimen.glance_bold_plate_feather),
            )
        } else {
            null
        }
    }

    private fun styleButton(view: TextView) {
        view.setTextColor(textColor)
        val radius = resources.getDimension(R.dimen.glance_bold_button_height) / 2f
        val pill = GradientDrawable().apply {
            cornerRadius = radius
            setColor(ColorUtils.setAlphaComponent(accentColor, TONAL_ALPHA))
        }
        val mask = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        view.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(textColor, 0x33)), pill, mask)
    }

    /** A changed number (a countdown, a score) rises into place. */
    private fun tick(view: View) {
        view.animate().cancel()
        view.translationY = tickShift
        view.alpha = TICK_FROM_ALPHA
        view.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(TICK_MS)
            .setInterpolator(Interpolators.EMPHASIZED_DECELERATE)
            .start()
    }

    private fun fade(view: View) {
        view.animate().cancel()
        view.alpha = TICK_FROM_ALPHA
        view.animate().alpha(1f).setDuration(TICK_MS).start()
    }

    /** Three lines, the progress track and any reserved buttons: the same on every card. */
    private fun blockHeight(): Int = eyebrowSlot + headlineGap + headlineSlot + progressSlot + supportSlot +
        (if (reserveButtons) buttonsSlot else 0) + paddingTop + paddingBottom

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val c = content
        var wanted = blockHeight()
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightLimit = MeasureSpec.getSize(heightMeasureSpec)
        // Squeezed (a short 2-row slot): the headline gives up the difference first.
        val deficit = if (heightMode != MeasureSpec.UNSPECIFIED && heightLimit in 1 until wanted) wanted - heightLimit else 0
        if (deficit > 0) wanted = heightLimit
        if (c != null && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val visualWidth = if (visual.isVisible && visual.childCount > 0) {
                val size = if (visual.childCount > 1) visualPairSize else visualSize
                visual.childCount * size + (visual.childCount - 1) * visualGap / 2 + visualGap
            } else {
                0
            }
            val textWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight - visualWidth
            val slot = max(headlineSlot - deficit, (headlineMin * LINE_FACTOR).roundToInt())
            fitHeadline(if (c.headlineIsDate) date else headline, textWidth, if (c.headlineIsDate) 1 else c.headlineMaxLines, slot)
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(wanted, MeasureSpec.EXACTLY))
    }

    /** Largest size from 40sp (30sp on two lines) down to 24sp that fits, then it ellipsizes. */
    private fun fitHeadline(view: TextView, width: Int, lines: Int, slot: Int) {
        if (width <= 0) return
        val available = width - view.compoundPaddingLeft - view.compoundPaddingRight
        if (available <= 0) return
        val cap = min(if (lines > 1) headlineTwoLineMax else headlineMax, slot / LINE_FACTOR)
        val text = view.text ?: ""
        val paint = TextPaint(view.paint)
        var size = max(cap, headlineMin)
        while (size > headlineMin) {
            paint.textSize = size
            if (fits(text, paint, available, lines)) break
            size = max(size - oneSp, headlineMin)
        }
        if (view.textSize != size) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        // One line keeps the fixed slot whatever size it was fitted to; two share it.
        val lineHeight = if (lines > 1) (size * LINE_FACTOR).roundToInt() else slot
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && view.lineHeight != lineHeight) view.lineHeight = lineHeight
        val lp = view.layoutParams
        val height = if (lines > 1) ViewGroup.LayoutParams.WRAP_CONTENT else slot
        // Set directly: this runs inside onMeasure, before the children are measured.
        if (lp.height != height) lp.height = height
    }

    private fun fits(text: CharSequence, paint: TextPaint, width: Int, lines: Int): Boolean {
        if (lines <= 1) return Layout.getDesiredWidth(text, paint) <= width
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setMaxLines(Int.MAX_VALUE)
            .setIncludePad(false)
            .build()
        return layout.lineCount <= lines
    }

    companion object {
        private const val SUPPORT_ALPHA = 0.8f
        private const val TRACK_ALPHA = 0.28f
        private const val TONAL_ALPHA = 0x47
        private const val TICK_FROM_ALPHA = 0.25f
        private const val TICK_MS = 280L
        private const val LINE_FACTOR = 1.2f
        private const val PLATE_DARK = 0x33000000
        private const val PLATE_LIGHT = 0x40FFFFFF

        fun isLight(color: Int) = ColorUtils.calculateLuminance(color) > 0.5

        /**
         * The eyebrow's accent: the wallpaper's accent in a tone that reads over the wallpaper
         * the text is already chosen for (light text gets a light accent, dark text a dark one).
         */
        fun accentFor(context: Context, textColor: Int): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return textColor
            return try {
                context.getColor(if (isLight(textColor)) android.R.color.system_accent1_100 else android.R.color.system_accent1_700)
            } catch (e: Exception) {
                textColor
            }
        }
    }
}

/** Fold: loading and comparing the bold layout's icons. */
internal object GlanceBoldIcons {
    fun load(context: Context, icon: Icon?, sizeRes: Int): Drawable? {
        val drawable = BcSmartSpaceUtil.getIconDrawable(icon, context)?.mutate() ?: return null
        val size = context.resources.getDimensionPixelSize(sizeRes)
        drawable.setBounds(0, 0, size, size)
        return drawable
    }

    /** Icon has no equals(); compare what it points at. */
    fun same(a: Icon?, b: Icon?): Boolean {
        if (a === b) return true
        if (a == null || b == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (a.type != b.type) return false
        return when (a.type) {
            Icon.TYPE_RESOURCE -> a.resPackage == b.resPackage && a.resId == b.resId
            Icon.TYPE_URI, Icon.TYPE_URI_ADAPTIVE_BITMAP -> a.uri == b.uri
            else -> false
        }
    }
}
